#include "wayland/data_control.hpp"
#include "wlr-data-control-unstable-v1-client-protocol.h"

#include <algorithm>
#include <cerrno>
#include <csignal>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <unordered_map>
#include <wayland-client.h>

namespace miquclip {

namespace {

constexpr size_t kMaxReadBytes = 32 * 1024 * 1024;

struct OfferInfo {
    zwlr_data_control_offer_v1* offer = nullptr;
    std::vector<std::string> mimes;
};

struct ServedSource {
    zwlr_data_control_source_v1* source = nullptr;
    std::string mime;
    std::vector<uint8_t> data;
    bool is_primary = false;
    void* owner = nullptr;
};

void offer_handle_offer(void* data, zwlr_data_control_offer_v1* offer, const char* mime_type) {
    auto* offers = static_cast<std::unordered_map<zwlr_data_control_offer_v1*, OfferInfo>*>(data);
    auto it = offers->find(offer);
    if (it != offers->end() && mime_type) {
        it->second.mimes.emplace_back(mime_type);
    }
}

const zwlr_data_control_offer_v1_listener kOfferListener = {
    .offer = offer_handle_offer,
};

bool write_all_fd(int fd, const uint8_t* buf, size_t len) {
    size_t written = 0;
    while (written < len) {
        ssize_t n = write(fd, buf + written, len - written);
        if (n < 0) {
            if (errno == EINTR) continue;
            if (errno == EAGAIN || errno == EWOULDBLOCK) {
                pollfd pfd{fd, POLLOUT, 0};
                if (poll(&pfd, 1, 1000) <= 0) return false;
                continue;
            }
            return false;
        }
        written += static_cast<size_t>(n);
    }
    return true;
}

std::string pick_best_mime(const std::vector<std::string>& mimes, const std::string& preferred) {
    auto has_mime = [&](const std::string& m) {
        return std::find(mimes.begin(), mimes.end(), m) != mimes.end();
    };

    if (!preferred.empty() && has_mime(preferred)) return preferred;

    // Sensitive / password manager hints: skip storing
    if (has_mime("x-kde-passwordManagerHint")) return "";

    static const char* kImagePrefs[] = {
        "image/png",
        "image/jpeg",
    };
    for (const char* m : kImagePrefs) {
        if (has_mime(m)) return m;
    }

    static const char* kTextPrefs[] = {
        "text/plain;charset=utf-8",
        "text/plain;charset=UTF-8",
        "UTF8_STRING",
        "text/plain",
        "STRING",
        "TEXT",
    };
    for (const char* m : kTextPrefs) {
        if (has_mime(m)) return m;
    }

    if (!preferred.empty()) {
        for (const auto& m : mimes) {
            if (m.rfind(preferred, 0) == 0) return m;
        }
    }
    return "";
}

bool read_offer_bytes(wl_display* display, zwlr_data_control_offer_v1* offer,
                      const std::string& mime, std::vector<uint8_t>& out_data, size_t max_bytes) {
    int fds[2];
    if (pipe2(fds, O_CLOEXEC) < 0) return false;

    zwlr_data_control_offer_v1_receive(offer, mime.c_str(), fds[1]);
    close(fds[1]);
    wl_display_flush(display);

    int flags = fcntl(fds[0], F_GETFL, 0);
    if (flags >= 0) fcntl(fds[0], F_SETFL, flags | O_NONBLOCK);

    out_data.clear();
    uint8_t buf[16384];
    bool ok = true;

    while (true) {
        pollfd pfd{fds[0], POLLIN, 0};
        int pr = poll(&pfd, 1, 2000);
        if (pr <= 0) {
            if (pr < 0 && errno == EINTR) continue;
            break;
        }
        ssize_t n = read(fds[0], buf, sizeof(buf));
        if (n > 0) {
            if (out_data.size() + static_cast<size_t>(n) > max_bytes) {
                ok = false;
                break;
            }
            out_data.insert(out_data.end(), buf, buf + n);
        } else if (n == 0) {
            break;
        } else {
            if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) continue;
            ok = false;
            break;
        }
    }

    close(fds[0]);
    return ok;
}

void add_text_aliases_if_needed(zwlr_data_control_source_v1* source, const std::string& mime) {
    zwlr_data_control_source_v1_offer(source, mime.c_str());
    if (mime == "text/plain;charset=utf-8" || mime == "text/plain") {
        if (mime != "text/plain;charset=utf-8") zwlr_data_control_source_v1_offer(source, "text/plain;charset=utf-8");
        if (mime != "text/plain") zwlr_data_control_source_v1_offer(source, "text/plain");
        zwlr_data_control_source_v1_offer(source, "UTF8_STRING");
        zwlr_data_control_source_v1_offer(source, "STRING");
        zwlr_data_control_source_v1_offer(source, "TEXT");
    }
}

// ============================================================================
// One-shot Reader (miquclip paste)
// ============================================================================

struct OneShotReadState {
    wl_display* display = nullptr;
    wl_seat* seat = nullptr;
    zwlr_data_control_manager_v1* manager = nullptr;
    zwlr_data_control_device_v1* device = nullptr;
    uint32_t manager_version = 1;
    std::unordered_map<zwlr_data_control_offer_v1*, OfferInfo> offers;
    zwlr_data_control_offer_v1* target_offer = nullptr;
    bool primary = false;
    bool got_selection = false;
};

void oneshot_reg_global(void* data, wl_registry* reg, uint32_t name,
                        const char* iface, uint32_t version) {
    auto* st = static_cast<OneShotReadState*>(data);
    if (std::strcmp(iface, wl_seat_interface.name) == 0 && !st->seat) {
        st->seat = static_cast<wl_seat*>(wl_registry_bind(reg, name, &wl_seat_interface, 1));
    } else if (std::strcmp(iface, zwlr_data_control_manager_v1_interface.name) == 0 && !st->manager) {
        st->manager_version = std::min<uint32_t>(version, 2);
        st->manager = static_cast<zwlr_data_control_manager_v1*>(
            wl_registry_bind(reg, name, &zwlr_data_control_manager_v1_interface, st->manager_version));
    }
}

void oneshot_reg_remove(void*, wl_registry*, uint32_t) {}

const wl_registry_listener kOneShotRegListener = {
    .global = oneshot_reg_global,
    .global_remove = oneshot_reg_remove,
};

void oneshot_data_offer(void* data, zwlr_data_control_device_v1*, zwlr_data_control_offer_v1* id) {
    auto* st = static_cast<OneShotReadState*>(data);
    st->offers[id] = OfferInfo{id, {}};
    zwlr_data_control_offer_v1_add_listener(id, &kOfferListener, &st->offers);
}

void oneshot_selection(void* data, zwlr_data_control_device_v1*, zwlr_data_control_offer_v1* id) {
    auto* st = static_cast<OneShotReadState*>(data);
    if (!st->primary) {
        st->target_offer = id;
        st->got_selection = true;
    } else if (id) {
        st->offers.erase(id);
        zwlr_data_control_offer_v1_destroy(id);
    }
}

void oneshot_finished(void*, zwlr_data_control_device_v1*) {}

void oneshot_primary_selection(void* data, zwlr_data_control_device_v1*, zwlr_data_control_offer_v1* id) {
    auto* st = static_cast<OneShotReadState*>(data);
    if (st->primary) {
        st->target_offer = id;
        st->got_selection = true;
    } else if (id) {
        st->offers.erase(id);
        zwlr_data_control_offer_v1_destroy(id);
    }
}

const zwlr_data_control_device_v1_listener kOneShotDeviceListener = {
    .data_offer = oneshot_data_offer,
    .selection = oneshot_selection,
    .finished = oneshot_finished,
    .primary_selection = oneshot_primary_selection,
};

// ============================================================================
// Standalone Forked Server (miquclip copy fallback when daemon isn't running)
// ============================================================================

struct ForkServeState {
    wl_seat* seat = nullptr;
    zwlr_data_control_manager_v1* manager = nullptr;
    zwlr_data_control_device_v1* device = nullptr;
    uint32_t manager_version = 1;
    bool running = true;
    ServedSource source;
};

void fork_reg_global(void* data, wl_registry* reg, uint32_t name,
                     const char* iface, uint32_t version) {
    auto* st = static_cast<ForkServeState*>(data);
    if (std::strcmp(iface, wl_seat_interface.name) == 0 && !st->seat) {
        st->seat = static_cast<wl_seat*>(wl_registry_bind(reg, name, &wl_seat_interface, 1));
    } else if (std::strcmp(iface, zwlr_data_control_manager_v1_interface.name) == 0 && !st->manager) {
        st->manager_version = std::min<uint32_t>(version, 2);
        st->manager = static_cast<zwlr_data_control_manager_v1*>(
            wl_registry_bind(reg, name, &zwlr_data_control_manager_v1_interface, st->manager_version));
    }
}

const wl_registry_listener kForkRegListener = {
    .global = fork_reg_global,
    .global_remove = oneshot_reg_remove,
};

void source_handle_send(void* data, zwlr_data_control_source_v1*, const char*, int32_t fd) {
    auto* src = static_cast<ServedSource*>(data);
    write_all_fd(fd, src->data.data(), src->data.size());
    close(fd);
}

void fork_source_cancelled(void* data, zwlr_data_control_source_v1* s) {
    auto* src = static_cast<ServedSource*>(data);
    auto* st = static_cast<ForkServeState*>(src->owner);
    if (src->source == s) {
        zwlr_data_control_source_v1_destroy(s);
        src->source = nullptr;
    }
    if (st) st->running = false;
}

const zwlr_data_control_source_v1_listener kForkSourceListener = {
    .send = source_handle_send,
    .cancelled = fork_source_cancelled,
};

// ============================================================================
// Persistent Daemon
// ============================================================================

struct DaemonState {
    wl_display* display = nullptr;
    wl_seat* seat = nullptr;
    zwlr_data_control_manager_v1* manager = nullptr;
    zwlr_data_control_device_v1* device = nullptr;
    uint32_t manager_version = 1;

    ClipConfig cfg;
    ClipStore* store = nullptr;

    std::unordered_map<zwlr_data_control_offer_v1*, OfferInfo> offers;
    ServedSource clip_source;
    bool suppress_next_clip_event = false;
    bool has_cached_clip = false;
    std::string cached_mime;
    std::vector<uint8_t> cached_data;

    bool running = true;
};

void daemon_source_cancelled(void* data, zwlr_data_control_source_v1* s) {
    auto* src = static_cast<ServedSource*>(data);
    if (src->source == s) {
        zwlr_data_control_source_v1_destroy(s);
        src->source = nullptr;
    }
}

const zwlr_data_control_source_v1_listener kDaemonSourceListener = {
    .send = source_handle_send,
    .cancelled = daemon_source_cancelled,
};

void daemon_serve_clipboard(DaemonState* st, const std::string& mime, const std::vector<uint8_t>& data) {
    if (!st->manager || !st->device || data.empty()) return;

    if (st->clip_source.source) {
        zwlr_data_control_source_v1_destroy(st->clip_source.source);
        st->clip_source.source = nullptr;
    }

    st->cached_mime = mime;
    st->cached_data = data;
    st->has_cached_clip = true;

    st->clip_source.mime = mime;
    st->clip_source.data = data;
    st->clip_source.is_primary = false;
    st->clip_source.owner = st;
    st->clip_source.source = zwlr_data_control_manager_v1_create_data_source(st->manager);

    zwlr_data_control_source_v1_add_listener(st->clip_source.source, &kDaemonSourceListener, &st->clip_source);
    add_text_aliases_if_needed(st->clip_source.source, mime);

    st->suppress_next_clip_event = true;
    zwlr_data_control_device_v1_set_selection(st->device, st->clip_source.source);
    wl_display_flush(st->display);
}

void daemon_reg_global(void* data, wl_registry* reg, uint32_t name,
                       const char* iface, uint32_t version) {
    auto* st = static_cast<DaemonState*>(data);
    if (std::strcmp(iface, wl_seat_interface.name) == 0 && !st->seat) {
        st->seat = static_cast<wl_seat*>(wl_registry_bind(reg, name, &wl_seat_interface, 1));
    } else if (std::strcmp(iface, zwlr_data_control_manager_v1_interface.name) == 0 && !st->manager) {
        st->manager_version = std::min<uint32_t>(version, 2);
        st->manager = static_cast<zwlr_data_control_manager_v1*>(
            wl_registry_bind(reg, name, &zwlr_data_control_manager_v1_interface, st->manager_version));
    }
}

const wl_registry_listener kDaemonRegListener = {
    .global = daemon_reg_global,
    .global_remove = oneshot_reg_remove,
};

void daemon_data_offer(void* data, zwlr_data_control_device_v1*, zwlr_data_control_offer_v1* id) {
    auto* st = static_cast<DaemonState*>(data);
    st->offers[id] = OfferInfo{id, {}};
    zwlr_data_control_offer_v1_add_listener(id, &kOfferListener, &st->offers);
}

void daemon_selection(void* data, zwlr_data_control_device_v1*, zwlr_data_control_offer_v1* id) {
    auto* st = static_cast<DaemonState*>(data);

    if (!id) {
        // Source application closed and cleared selection: re-serve cached clipboard if persist=true
        if (st->cfg.persist && st->has_cached_clip && !st->clip_source.source) {
            daemon_serve_clipboard(st, st->cached_mime, st->cached_data);
        }
        return;
    }

    auto it = st->offers.find(id);
    std::vector<std::string> mimes;
    if (it != st->offers.end()) {
        mimes = std::move(it->second.mimes);
        st->offers.erase(it);
    }

    if (st->suppress_next_clip_event) {
        st->suppress_next_clip_event = false;
        zwlr_data_control_offer_v1_destroy(id);
        return;
    }

    std::string best_mime = pick_best_mime(mimes, "");
    if (!best_mime.empty()) {
        std::vector<uint8_t> bytes;
        if (read_offer_bytes(st->display, id, best_mime, bytes, st->cfg.max_entry_bytes) && !bytes.empty()) {
            st->store->add_entry(best_mime, bytes);
            st->cached_mime = best_mime;
            st->cached_data = std::move(bytes);
            st->has_cached_clip = true;
            if (st->cfg.persist) {
                daemon_serve_clipboard(st, st->cached_mime, st->cached_data);
            }
        }
    }
    zwlr_data_control_offer_v1_destroy(id);
}

void daemon_finished(void* data, zwlr_data_control_device_v1*) {
    auto* st = static_cast<DaemonState*>(data);
    st->running = false;
}

void daemon_primary_selection(void* data, zwlr_data_control_device_v1*, zwlr_data_control_offer_v1* id) {
    auto* st = static_cast<DaemonState*>(data);
    if (!id) return;

    auto it = st->offers.find(id);
    std::vector<std::string> mimes;
    if (it != st->offers.end()) {
        mimes = std::move(it->second.mimes);
        st->offers.erase(it);
    }

    if (st->cfg.sync_primary) {
        std::string best_mime = pick_best_mime(mimes, "text/plain;charset=utf-8");
        if (!best_mime.empty() && best_mime.rfind("image/", 0) != 0) {
            std::vector<uint8_t> bytes;
            if (read_offer_bytes(st->display, id, best_mime, bytes, st->cfg.max_entry_bytes) && !bytes.empty()) {
                st->store->add_entry(best_mime, bytes);
                daemon_serve_clipboard(st, best_mime, bytes);
            }
        }
    }

    zwlr_data_control_offer_v1_destroy(id);
}

const zwlr_data_control_device_v1_listener kDaemonDeviceListener = {
    .data_offer = daemon_data_offer,
    .selection = daemon_selection,
    .finished = daemon_finished,
    .primary_selection = daemon_primary_selection,
};

void handle_socket_client(DaemonState* st, int client_fd) {
    std::string header;
    char ch;
    while (header.size() < 512) {
        ssize_t n = read(client_fd, &ch, 1);
        if (n <= 0) break;
        if (ch == '\n') break;
        header.push_back(ch);
    }

    auto reply = [&](const std::string& msg) {
        write_all_fd(client_fd, reinterpret_cast<const uint8_t*>(msg.data()), msg.size());
    };

    if (header == "PING") {
        reply("PONG\n");
    } else if (header == "CLEAR") {
        st->store->clear_unpinned();
        reply("OK\n");
    } else if (header.rfind("SELECT ", 0) == 0) {
        try {
            uint64_t id = std::stoull(header.substr(7));
            std::string mime;
            std::vector<uint8_t> bytes;
            if (st->store->load_payload(id, mime, bytes)) {
                st->store->add_entry(mime, bytes);
                daemon_serve_clipboard(st, mime, bytes);
                reply("OK\n");
            } else {
                reply("ERR not_found\n");
            }
        } catch (...) {
            reply("ERR invalid_id\n");
        }
    } else if (header.rfind("PIN ", 0) == 0) {
        try {
            uint64_t id = std::stoull(header.substr(4));
            reply(st->store->toggle_pin(id) ? "OK\n" : "ERR not_found\n");
        } catch (...) {
            reply("ERR invalid_id\n");
        }
    } else if (header.rfind("DELETE ", 0) == 0) {
        try {
            uint64_t id = std::stoull(header.substr(7));
            reply(st->store->remove_entry(id) ? "OK\n" : "ERR not_found\n");
        } catch (...) {
            reply("ERR invalid_id\n");
        }
    } else if (header.rfind("COPY ", 0) == 0) {
        // Format: COPY <primary:0|1> <bytes> <mime>
        size_t sp1 = header.find(' ', 5);
        size_t sp2 = (sp1 != std::string::npos) ? header.find(' ', sp1 + 1) : std::string::npos;
        if (sp1 == std::string::npos || sp2 == std::string::npos) {
            reply("ERR bad_args\n");
        } else {
            bool is_primary = (header.substr(5, sp1 - 5) == "1");
            size_t len = 0;
            try {
                len = std::stoull(header.substr(sp1 + 1, sp2 - sp1 - 1));
            } catch (...) {
                len = 0;
            }
            std::string mime = header.substr(sp2 + 1);
            if (len > st->cfg.max_entry_bytes) {
                reply("ERR too_large\n");
            } else {
                std::vector<uint8_t> payload(len);
                size_t got = 0;
                while (got < len) {
                    ssize_t n = read(client_fd, payload.data() + got, len - got);
                    if (n <= 0) {
                        if (n < 0 && errno == EINTR) continue;
                        break;
                    }
                    got += static_cast<size_t>(n);
                }
                if (got == len) {
                    if (!is_primary) {
                        st->store->add_entry(mime, payload);
                        daemon_serve_clipboard(st, mime, payload);
                    } else {
                        // Also serve primary if requested
                        if (st->cfg.sync_primary) {
                            st->store->add_entry(mime, payload);
                            daemon_serve_clipboard(st, mime, payload);
                        }
                    }
                    reply("OK\n");
                } else {
                    reply("ERR truncated\n");
                }
            }
        }
    } else {
        reply("ERR unknown\n");
    }

    close(client_fd);
}

} // namespace

bool read_wayland_selection(bool primary, const std::string& preferred_mime,
                            std::string& out_mime, std::vector<uint8_t>& out_data) {
    signal(SIGPIPE, SIG_IGN);
    wl_display* display = wl_display_connect(nullptr);
    if (!display) return false;

    OneShotReadState st;
    st.display = display;
    st.primary = primary;

    wl_registry* reg = wl_display_get_registry(display);
    wl_registry_add_listener(reg, &kOneShotRegListener, &st);
    wl_display_roundtrip(display);

    if (!st.seat || !st.manager || (primary && st.manager_version < 2)) {
        wl_registry_destroy(reg);
        wl_display_disconnect(display);
        return false;
    }

    st.device = zwlr_data_control_manager_v1_get_data_device(st.manager, st.seat);
    zwlr_data_control_device_v1_add_listener(st.device, &kOneShotDeviceListener, &st);
    wl_display_roundtrip(display);

    bool ok = false;
    if (st.got_selection && st.target_offer) {
        auto it = st.offers.find(st.target_offer);
        if (it != st.offers.end()) {
            std::string mime = pick_best_mime(it->second.mimes, preferred_mime);
            if (!mime.empty()) {
                out_mime = mime;
                ok = read_offer_bytes(display, st.target_offer, mime, out_data, kMaxReadBytes);
            }
        }
    }

    for (auto& kv : st.offers) {
        zwlr_data_control_offer_v1_destroy(kv.first);
    }
    zwlr_data_control_device_v1_destroy(st.device);
    zwlr_data_control_manager_v1_destroy(st.manager);
    wl_seat_destroy(st.seat);
    wl_registry_destroy(reg);
    wl_display_disconnect(display);
    return ok;
}

bool serve_wayland_selection_forked(bool primary, const std::string& mime,
                                    const std::vector<uint8_t>& data) {
    pid_t pid = fork();
    if (pid < 0) return false;
    if (pid > 0) return true; // parent returns immediately

    setsid();
    signal(SIGPIPE, SIG_IGN);

    int devnull = open("/dev/null", O_RDWR);
    if (devnull >= 0) {
        dup2(devnull, STDIN_FILENO);
        dup2(devnull, STDOUT_FILENO);
        dup2(devnull, STDERR_FILENO);
        if (devnull > 2) close(devnull);
    }

    wl_display* display = wl_display_connect(nullptr);
    if (!display) _exit(1);

    ForkServeState st;
    st.source.mime = mime;
    st.source.data = data;
    st.source.is_primary = primary;
    st.source.owner = &st;

    wl_registry* reg = wl_display_get_registry(display);
    wl_registry_add_listener(reg, &kForkRegListener, &st);
    wl_display_roundtrip(display);

    if (!st.seat || !st.manager || (primary && st.manager_version < 2)) {
        wl_registry_destroy(reg);
        wl_display_disconnect(display);
        _exit(1);
    }

    st.device = zwlr_data_control_manager_v1_get_data_device(st.manager, st.seat);
    st.source.source = zwlr_data_control_manager_v1_create_data_source(st.manager);
    zwlr_data_control_source_v1_add_listener(st.source.source, &kForkSourceListener, &st.source);
    add_text_aliases_if_needed(st.source.source, mime);

    if (primary) {
        zwlr_data_control_device_v1_set_primary_selection(st.device, st.source.source);
    } else {
        zwlr_data_control_device_v1_set_selection(st.device, st.source.source);
    }
    wl_display_flush(display);

    while (st.running && wl_display_dispatch(display) >= 0) {}

    if (st.source.source) zwlr_data_control_source_v1_destroy(st.source.source);
    zwlr_data_control_device_v1_destroy(st.device);
    zwlr_data_control_manager_v1_destroy(st.manager);
    wl_seat_destroy(st.seat);
    wl_registry_destroy(reg);
    wl_display_disconnect(display);
    _exit(0);
}

int run_daemon(const ClipConfig& cfg) {
    signal(SIGPIPE, SIG_IGN);

    // Avoid duplicate daemons
    std::string ping_reply;
    if (ClipStore::send_daemon_command("PING", &ping_reply) && ping_reply.rfind("PONG", 0) == 0) {
        std::fprintf(stderr, "[miquclip] Daemon is already running.\n");
        return 0;
    }

    wl_display* display = wl_display_connect(nullptr);
    if (!display) {
        std::fprintf(stderr, "[miquclip] Failed to connect to Wayland display.\n");
        return 1;
    }

    ClipStore store(cfg);
    DaemonState st;
    st.display = display;
    st.cfg = cfg;
    st.store = &store;

    wl_registry* reg = wl_display_get_registry(display);
    wl_registry_add_listener(reg, &kDaemonRegListener, &st);
    wl_display_roundtrip(display);

    if (!st.seat || !st.manager) {
        std::fprintf(stderr, "[miquclip] Compositor missing zwlr_data_control_manager_v1.\n");
        wl_registry_destroy(reg);
        wl_display_disconnect(display);
        return 1;
    }

    st.device = zwlr_data_control_manager_v1_get_data_device(st.manager, st.seat);
    zwlr_data_control_device_v1_add_listener(st.device, &kDaemonDeviceListener, &st);
    wl_display_roundtrip(display);

    // Setup Unix socket
    std::string sock_path = ClipStore::socket_path();
    unlink(sock_path.c_str());
    int srv_fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (srv_fd >= 0) {
        sockaddr_un addr{};
        addr.sun_family = AF_UNIX;
        std::snprintf(addr.sun_path, sizeof(addr.sun_path), "%s", sock_path.c_str());
        if (bind(srv_fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0 ||
            listen(srv_fd, 16) < 0) {
            close(srv_fd);
            srv_fd = -1;
        }
    }

    int wl_fd = wl_display_get_fd(display);
    while (st.running) {
        while (wl_display_prepare_read(display) != 0) {
            if (wl_display_dispatch_pending(display) < 0) {
                st.running = false;
                break;
            }
        }
        if (!st.running) break;
        wl_display_flush(display);

        pollfd pfds[2];
        pfds[0] = {wl_fd, POLLIN, 0};
        nfds_t nfds = 1;
        if (srv_fd >= 0) {
            pfds[1] = {srv_fd, POLLIN, 0};
            nfds = 2;
        }

        int pr = poll(pfds, nfds, -1);
        if (pr < 0) {
            wl_display_cancel_read(display);
            if (errno == EINTR) continue;
            break;
        }

        if (pfds[0].revents & POLLIN) {
            if (wl_display_read_events(display) < 0) break;
            if (wl_display_dispatch_pending(display) < 0) break;
        } else {
            wl_display_cancel_read(display);
        }

        if (nfds == 2 && (pfds[1].revents & POLLIN)) {
            int cfd = accept4(srv_fd, nullptr, nullptr, SOCK_CLOEXEC);
            if (cfd >= 0) {
                handle_socket_client(&st, cfd);
            }
        }
    }

    if (srv_fd >= 0) {
        close(srv_fd);
        unlink(sock_path.c_str());
    }
    if (st.clip_source.source) zwlr_data_control_source_v1_destroy(st.clip_source.source);
    for (auto& kv : st.offers) {
        zwlr_data_control_offer_v1_destroy(kv.first);
    }
    zwlr_data_control_device_v1_destroy(st.device);
    zwlr_data_control_manager_v1_destroy(st.manager);
    wl_seat_destroy(st.seat);
    wl_registry_destroy(reg);
    wl_display_disconnect(display);
    return 0;
}

} // namespace miquclip
