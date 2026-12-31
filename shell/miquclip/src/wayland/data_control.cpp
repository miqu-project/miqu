#include "wayland/data_control.hpp"
#include "ext-data-control-v1-client-protocol.h"

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>
#include <unordered_map>
#include <wayland-client.h>

namespace miquclip {

namespace {

constexpr size_t kMaxReadBytes = 32 * 1024 * 1024;

struct OfferInfo {
    ext_data_control_offer_v1* offer = nullptr;
    std::vector<std::string> mimes;
};

struct ServedSource {
    ext_data_control_source_v1* source = nullptr;
    std::string mime;
    std::vector<uint8_t> data;
    bool is_primary = false;
    void* owner = nullptr;
};

void offer_handle_offer(void* data, ext_data_control_offer_v1* offer, const char* mime_type) {
    auto* offers = static_cast<std::unordered_map<ext_data_control_offer_v1*, OfferInfo>*>(data);
    auto it = offers->find(offer);
    if (it != offers->end() && mime_type) {
        it->second.mimes.emplace_back(mime_type);
    }
}

const ext_data_control_offer_v1_listener kOfferListener = {
    .offer = offer_handle_offer,
};

bool write_all_fd(int fd, const uint8_t* buf, size_t len, int poll_timeout_ms = 1000) {
    size_t written = 0;
    while (written < len) {
        ssize_t n = write(fd, buf + written, len - written);
        if (n < 0) {
            if (errno == EINTR) continue;
            if (errno == EAGAIN || errno == EWOULDBLOCK) {
                pollfd pfd{fd, POLLOUT, 0};
                if (poll(&pfd, 1, poll_timeout_ms) <= 0) return false;
                if (pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) return false;
                continue;
            }
            return false;
        }
        written += static_cast<size_t>(n);
    }
    return true;
}

bool is_text_mime(const std::string& mime) {
    return mime.rfind("text/", 0) == 0 ||
           mime == "UTF8_STRING" ||
           mime == "STRING" ||
           mime == "TEXT";
}

bool has_password_hint(const std::vector<std::string>& mimes) {
    return std::find(mimes.begin(), mimes.end(), "x-kde-passwordManagerHint") != mimes.end();
}

std::vector<std::string> expected_served_mimes(const std::string& mime) {
    std::vector<std::string> out;
    out.push_back(mime);
    if (mime == "text/plain;charset=utf-8" || mime == "text/plain") {
        if (mime != "text/plain;charset=utf-8") out.emplace_back("text/plain;charset=utf-8");
        if (mime != "text/plain") out.emplace_back("text/plain");
        out.emplace_back("UTF8_STRING");
        out.emplace_back("STRING");
        out.emplace_back("TEXT");
    }
    return out;
}

bool matches_served_mimes(const std::vector<std::string>& offered, const std::string& served_mime) {
    auto expected = expected_served_mimes(served_mime);
    if (offered.size() != expected.size()) return false;
    for (const auto& m : expected) {
        if (std::find(offered.begin(), offered.end(), m) == offered.end()) return false;
    }
    return true;
}

std::string pick_best_mime(const std::vector<std::string>& mimes, const std::string& preferred) {
    auto has_mime = [&](const std::string& m) {
        return std::find(mimes.begin(), mimes.end(), m) != mimes.end();
    };

    // Sensitive / password manager hints must be checked before preferred MIME matching.
    if (has_mime("x-kde-passwordManagerHint")) return "";

    if (!preferred.empty() && has_mime(preferred)) return preferred;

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

bool read_offer_bytes(wl_display* display, ext_data_control_offer_v1* offer,
                      const std::string& mime, std::vector<uint8_t>& out_data, size_t max_bytes) {
    int fds[2];
    if (pipe2(fds, O_CLOEXEC) < 0) return false;

    ext_data_control_offer_v1_receive(offer, mime.c_str(), fds[1]);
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
            // Timeout or poll error: never accept truncated data as success.
            ok = false;
            break;
        }
        if ((pfd.revents & (POLLERR | POLLNVAL)) && !(pfd.revents & POLLIN)) {
            ok = false;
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

void add_text_aliases_if_needed(ext_data_control_source_v1* source, const std::string& mime) {
    ext_data_control_source_v1_offer(source, mime.c_str());
    if (mime == "text/plain;charset=utf-8" || mime == "text/plain") {
        if (mime != "text/plain;charset=utf-8") ext_data_control_source_v1_offer(source, "text/plain;charset=utf-8");
        if (mime != "text/plain") ext_data_control_source_v1_offer(source, "text/plain");
        ext_data_control_source_v1_offer(source, "UTF8_STRING");
        ext_data_control_source_v1_offer(source, "STRING");
        ext_data_control_source_v1_offer(source, "TEXT");
    }
}

// ============================================================================
// One-shot Reader (miquclip paste)
// ============================================================================

struct OneShotReadState {
    wl_display* display = nullptr;
    wl_seat* seat = nullptr;
    ext_data_control_manager_v1* manager = nullptr;
    ext_data_control_device_v1* device = nullptr;
    uint32_t manager_version = 1;
    std::unordered_map<ext_data_control_offer_v1*, OfferInfo> offers;
    ext_data_control_offer_v1* target_offer = nullptr;
    bool primary = false;
    bool got_selection = false;
};

void oneshot_reg_global(void* data, wl_registry* reg, uint32_t name,
                        const char* iface, uint32_t version) {
    auto* st = static_cast<OneShotReadState*>(data);
    if (std::strcmp(iface, wl_seat_interface.name) == 0 && !st->seat) {
        st->seat = static_cast<wl_seat*>(wl_registry_bind(reg, name, &wl_seat_interface, 1));
    } else if (std::strcmp(iface, ext_data_control_manager_v1_interface.name) == 0 && !st->manager) {
        st->manager_version = std::min<uint32_t>(version, 1);
        st->manager = static_cast<ext_data_control_manager_v1*>(
            wl_registry_bind(reg, name, &ext_data_control_manager_v1_interface, st->manager_version));
    }
}

void oneshot_reg_remove(void*, wl_registry*, uint32_t) {}

const wl_registry_listener kOneShotRegListener = {
    .global = oneshot_reg_global,
    .global_remove = oneshot_reg_remove,
};

void oneshot_data_offer(void* data, ext_data_control_device_v1*, ext_data_control_offer_v1* id) {
    auto* st = static_cast<OneShotReadState*>(data);
    st->offers[id] = OfferInfo{id, {}};
    ext_data_control_offer_v1_add_listener(id, &kOfferListener, &st->offers);
}

void oneshot_selection(void* data, ext_data_control_device_v1*, ext_data_control_offer_v1* id) {
    auto* st = static_cast<OneShotReadState*>(data);
    if (!st->primary) {
        st->target_offer = id;
        st->got_selection = true;
    } else if (id) {
        st->offers.erase(id);
        ext_data_control_offer_v1_destroy(id);
    }
}

void oneshot_finished(void*, ext_data_control_device_v1*) {}

void oneshot_primary_selection(void* data, ext_data_control_device_v1*, ext_data_control_offer_v1* id) {
    auto* st = static_cast<OneShotReadState*>(data);
    if (st->primary) {
        st->target_offer = id;
        st->got_selection = true;
    } else if (id) {
        st->offers.erase(id);
        ext_data_control_offer_v1_destroy(id);
    }
}

const ext_data_control_device_v1_listener kOneShotDeviceListener = {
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
    ext_data_control_manager_v1* manager = nullptr;
    ext_data_control_device_v1* device = nullptr;
    uint32_t manager_version = 1;
    bool running = true;
    ServedSource source;
};

void fork_reg_global(void* data, wl_registry* reg, uint32_t name,
                     const char* iface, uint32_t version) {
    auto* st = static_cast<ForkServeState*>(data);
    if (std::strcmp(iface, wl_seat_interface.name) == 0 && !st->seat) {
        st->seat = static_cast<wl_seat*>(wl_registry_bind(reg, name, &wl_seat_interface, 1));
    } else if (std::strcmp(iface, ext_data_control_manager_v1_interface.name) == 0 && !st->manager) {
        st->manager_version = std::min<uint32_t>(version, 1);
        st->manager = static_cast<ext_data_control_manager_v1*>(
            wl_registry_bind(reg, name, &ext_data_control_manager_v1_interface, st->manager_version));
    }
}

const wl_registry_listener kForkRegListener = {
    .global = fork_reg_global,
    .global_remove = oneshot_reg_remove,
};

void source_handle_send(void* data, ext_data_control_source_v1*, const char*, int32_t fd) {
    auto* src = static_cast<ServedSource*>(data);
    int flags = fcntl(fd, F_GETFL, 0);
    if (flags >= 0) fcntl(fd, F_SETFL, flags | O_NONBLOCK);
    write_all_fd(fd, src->data.data(), src->data.size(), 250);
    close(fd);
}

void fork_source_cancelled(void* data, ext_data_control_source_v1* s) {
    auto* src = static_cast<ServedSource*>(data);
    auto* st = static_cast<ForkServeState*>(src->owner);
    if (src->source == s) {
        ext_data_control_source_v1_destroy(s);
        src->source = nullptr;
    }
    if (st) st->running = false;
}

const ext_data_control_source_v1_listener kForkSourceListener = {
    .send = source_handle_send,
    .cancelled = fork_source_cancelled,
};

// ============================================================================
// Persistent Daemon
// ============================================================================

struct DaemonState {
    wl_display* display = nullptr;
    wl_seat* seat = nullptr;
    ext_data_control_manager_v1* manager = nullptr;
    ext_data_control_device_v1* device = nullptr;
    uint32_t manager_version = 1;

    ClipConfig cfg;
    ClipStore* store = nullptr;

    std::unordered_map<ext_data_control_offer_v1*, OfferInfo> offers;
    ServedSource clip_source;
    bool pending_self_echo = false;
    std::string self_served_mime;
    std::chrono::steady_clock::time_point self_echo_deadline{};

    bool persist_pending = false;
    std::chrono::steady_clock::time_point persist_due{};

    bool has_cached_clip = false;
    std::string cached_mime;
    std::vector<uint8_t> cached_data;

    std::vector<int> watchers;

    bool running = true;
};

void close_watcher_at(DaemonState* st, size_t idx) {
    close(st->watchers[idx]);
    st->watchers.erase(st->watchers.begin() + static_cast<std::ptrdiff_t>(idx));
}

void notify_watchers(DaemonState* st, const std::string& mime, const std::vector<uint8_t>& data) {
    if (st->watchers.empty() || data.empty() || !is_text_mime(mime)) return;

    std::string header = "CLIP " + std::to_string(data.size()) + " " + mime + "\n";
    auto send_all_nonblock = [](int fd, const uint8_t* buf, size_t len) -> bool {
        size_t off = 0;
        while (off < len) {
            ssize_t n = send(fd, buf + off, len - off, MSG_NOSIGNAL | MSG_DONTWAIT);
            if (n < 0) {
                if (errno == EINTR) continue;
                return false;
            }
            if (n == 0) return false;
            off += static_cast<size_t>(n);
        }
        return true;
    };

    for (size_t i = 0; i < st->watchers.size();) {
        int fd = st->watchers[i];
        bool ok = send_all_nonblock(fd, reinterpret_cast<const uint8_t*>(header.data()), header.size()) &&
                  send_all_nonblock(fd, data.data(), data.size());
        if (!ok) {
            close_watcher_at(st, i);
        } else {
            ++i;
        }
    }
}

void daemon_source_cancelled(void* data, ext_data_control_source_v1* s) {
    auto* src = static_cast<ServedSource*>(data);
    if (src->source == s) {
        src->source = nullptr;
        if (src->owner) {
            auto* st = static_cast<DaemonState*>(src->owner);
            st->pending_self_echo = false;
        }
    }
    ext_data_control_source_v1_destroy(s);
}

const ext_data_control_source_v1_listener kDaemonSourceListener = {
    .send = source_handle_send,
    .cancelled = daemon_source_cancelled,
};

void daemon_serve_clipboard(DaemonState* st, const std::string& mime, const std::vector<uint8_t>& data) {
    if (!st->manager || !st->device || data.empty()) return;

    ext_data_control_source_v1* new_source = ext_data_control_manager_v1_create_data_source(st->manager);
    if (!new_source) return;

    ext_data_control_source_v1* old_source = st->clip_source.source;

    st->cached_mime = mime;
    st->cached_data = data;
    st->has_cached_clip = true;

    st->clip_source.mime = mime;
    st->clip_source.data = data;
    st->clip_source.is_primary = false;
    st->clip_source.owner = st;
    st->clip_source.source = new_source;

    ext_data_control_source_v1_add_listener(new_source, &kDaemonSourceListener, &st->clip_source);
    add_text_aliases_if_needed(new_source, mime);

    st->self_served_mime = mime;
    st->pending_self_echo = true;
    st->self_echo_deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(400);
    st->persist_pending = false;

    // Set new selection before destroying old_source to avoid a transient NULL selection clear.
    ext_data_control_device_v1_set_selection(st->device, new_source);
    if (old_source) {
        ext_data_control_source_v1_destroy(old_source);
    }
    wl_display_flush(st->display);
}

void daemon_reg_global(void* data, wl_registry* reg, uint32_t name,
                       const char* iface, uint32_t version) {
    auto* st = static_cast<DaemonState*>(data);
    if (std::strcmp(iface, wl_seat_interface.name) == 0 && !st->seat) {
        st->seat = static_cast<wl_seat*>(wl_registry_bind(reg, name, &wl_seat_interface, 1));
    } else if (std::strcmp(iface, ext_data_control_manager_v1_interface.name) == 0 && !st->manager) {
        st->manager_version = std::min<uint32_t>(version, 1);
        st->manager = static_cast<ext_data_control_manager_v1*>(
            wl_registry_bind(reg, name, &ext_data_control_manager_v1_interface, st->manager_version));
    }
}

const wl_registry_listener kDaemonRegListener = {
    .global = daemon_reg_global,
    .global_remove = oneshot_reg_remove,
};

void daemon_data_offer(void* data, ext_data_control_device_v1*, ext_data_control_offer_v1* id) {
    auto* st = static_cast<DaemonState*>(data);
    st->offers[id] = OfferInfo{id, {}};
    ext_data_control_offer_v1_add_listener(id, &kOfferListener, &st->offers);
}

void daemon_selection(void* data, ext_data_control_device_v1*, ext_data_control_offer_v1* id) {
    auto* st = static_cast<DaemonState*>(data);

    if (!id) {
        // Source application cleared selection or closed. Debounce persist re-serve so
        // apps that clear to NULL before setting their new copy aren't hijacked by old data.
        st->pending_self_echo = false;
        if (st->cfg.persist && st->has_cached_clip && !st->clip_source.source) {
            st->persist_pending = true;
            st->persist_due = std::chrono::steady_clock::now() + std::chrono::milliseconds(150);
        }
        return;
    }

    st->persist_pending = false;

    auto it = st->offers.find(id);
    std::vector<std::string> mimes;
    if (it != st->offers.end()) {
        mimes = std::move(it->second.mimes);
        st->offers.erase(it);
    }

    if (st->pending_self_echo) {
        bool is_echo = st->clip_source.source != nullptr &&
                       std::chrono::steady_clock::now() <= st->self_echo_deadline &&
                       matches_served_mimes(mimes, st->self_served_mime);
        st->pending_self_echo = false;
        if (is_echo) {
            ext_data_control_offer_v1_destroy(id);
            return;
        }
    }

    std::string best_mime = pick_best_mime(mimes, "");
    if (best_mime.empty()) {
        if (has_password_hint(mimes)) {
            st->has_cached_clip = false;
            st->cached_data.clear();
            st->cached_mime.clear();
        }
        ext_data_control_offer_v1_destroy(id);
        return;
    }

    std::vector<uint8_t> bytes;
    if (read_offer_bytes(st->display, id, best_mime, bytes, st->cfg.max_entry_bytes) && !bytes.empty()) {
        st->store->add_entry(best_mime, bytes);
        notify_watchers(st, best_mime, bytes);
        st->cached_mime = best_mime;
        st->cached_data = std::move(bytes);
        st->has_cached_clip = true;
        // Keep source application's own wl_data_source alive (preserves rich MIME types
        // like text/html & spreadsheet cell formats); only re-serve on !id after debounce.
    } else {
        // Newer selection failed to read: drop stale cache so closing the app
        // cannot resurrect the previous clipboard item over it.
        st->has_cached_clip = false;
        st->cached_data.clear();
        st->cached_mime.clear();
    }
    ext_data_control_offer_v1_destroy(id);
}

void daemon_finished(void* data, ext_data_control_device_v1*) {
    auto* st = static_cast<DaemonState*>(data);
    st->running = false;
}

void daemon_primary_selection(void* data, ext_data_control_device_v1*, ext_data_control_offer_v1* id) {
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

    ext_data_control_offer_v1_destroy(id);
}

const ext_data_control_device_v1_listener kDaemonDeviceListener = {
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
    } else if (header == "WATCH") {
        reply("OK\n");
        int flags = fcntl(client_fd, F_GETFL, 0);
        if (flags >= 0) fcntl(client_fd, F_SETFL, flags | O_NONBLOCK);
        st->watchers.push_back(client_fd);
        return; // Keep socket open for push notifications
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
                notify_watchers(st, mime, bytes);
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

    if (!st.seat || !st.manager) {
        wl_registry_destroy(reg);
        wl_display_disconnect(display);
        return false;
    }

    st.device = ext_data_control_manager_v1_get_data_device(st.manager, st.seat);
    ext_data_control_device_v1_add_listener(st.device, &kOneShotDeviceListener, &st);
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
        ext_data_control_offer_v1_destroy(kv.first);
    }
    ext_data_control_device_v1_destroy(st.device);
    ext_data_control_manager_v1_destroy(st.manager);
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

    if (!st.seat || !st.manager) {
        wl_registry_destroy(reg);
        wl_display_disconnect(display);
        _exit(1);
    }

    st.device = ext_data_control_manager_v1_get_data_device(st.manager, st.seat);
    st.source.source = ext_data_control_manager_v1_create_data_source(st.manager);
    ext_data_control_source_v1_add_listener(st.source.source, &kForkSourceListener, &st.source);
    add_text_aliases_if_needed(st.source.source, mime);

    if (primary) {
        ext_data_control_device_v1_set_primary_selection(st.device, st.source.source);
    } else {
        ext_data_control_device_v1_set_selection(st.device, st.source.source);
    }
    wl_display_flush(display);

    while (st.running && wl_display_dispatch(display) >= 0) {}

    if (st.source.source) ext_data_control_source_v1_destroy(st.source.source);
    ext_data_control_device_v1_destroy(st.device);
    ext_data_control_manager_v1_destroy(st.manager);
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
        std::fprintf(stderr, "[miquclip] Compositor missing ext_data_control_manager_v1.\n");
        wl_registry_destroy(reg);
        wl_display_disconnect(display);
        return 1;
    }

    st.device = ext_data_control_manager_v1_get_data_device(st.manager, st.seat);
    ext_data_control_device_v1_add_listener(st.device, &kDaemonDeviceListener, &st);
    wl_display_roundtrip(display);

    // Setup Unix socket
    std::string sock_path = ClipStore::socket_path();
    unlink(sock_path.c_str());
    int srv_fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (srv_fd >= 0) {
        sockaddr_un addr{};
        addr.sun_family = AF_UNIX;
        bool path_len_ok = sock_path.size() < sizeof(addr.sun_path);
        if (path_len_ok) {
            std::snprintf(addr.sun_path, sizeof(addr.sun_path), "%s", sock_path.c_str());
        }
        if (path_len_ok) {
            mode_t old_umask = umask(0077);
            int br = bind(srv_fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr));
            umask(old_umask);
            if (br < 0 || listen(srv_fd, 16) < 0) {
                close(srv_fd);
                srv_fd = -1;
            }
        } else {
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

        std::vector<pollfd> pfds;
        pfds.reserve(2 + st.watchers.size());
        pfds.push_back({wl_fd, POLLIN, 0});
        int srv_idx = -1;
        if (srv_fd >= 0) {
            srv_idx = static_cast<int>(pfds.size());
            pfds.push_back({srv_fd, POLLIN, 0});
        }
        size_t watcher_base = pfds.size();
        for (int wfd : st.watchers) {
            pfds.push_back({wfd, POLLIN, 0});
        }

        int timeout_ms = -1;
        if (st.persist_pending) {
            auto now = std::chrono::steady_clock::now();
            if (now >= st.persist_due) {
                timeout_ms = 0;
            } else {
                auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(st.persist_due - now).count();
                timeout_ms = static_cast<int>(std::max<int64_t>(1, ms));
            }
        }

        int pr = poll(pfds.data(), static_cast<nfds_t>(pfds.size()), timeout_ms);
        if (pr < 0) {
            wl_display_cancel_read(display);
            if (errno == EINTR) continue;
            break;
        }

        if (pfds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
            wl_display_cancel_read(display);
            break;
        }
        if (pfds[0].revents & POLLIN) {
            if (wl_display_read_events(display) < 0) break;
            if (wl_display_dispatch_pending(display) < 0) break;
        } else {
            wl_display_cancel_read(display);
        }

        if (st.persist_pending && std::chrono::steady_clock::now() >= st.persist_due) {
            st.persist_pending = false;
            if (st.cfg.persist && st.has_cached_clip && !st.clip_source.source) {
                daemon_serve_clipboard(&st, st.cached_mime, st.cached_data);
            }
        }

        // Reap disconnected watcher clients
        for (size_t i = st.watchers.size(); i > 0; --i) {
            short rev = pfds[watcher_base + i - 1].revents;
            if (rev & (POLLHUP | POLLERR | POLLNVAL)) {
                close_watcher_at(&st, i - 1);
            } else if (rev & POLLIN) {
                char drain[64];
                ssize_t n = recv(st.watchers[i - 1], drain, sizeof(drain), MSG_DONTWAIT);
                if (n <= 0 && (n == 0 || (errno != EAGAIN && errno != EWOULDBLOCK))) {
                    close_watcher_at(&st, i - 1);
                }
            }
        }

        if (srv_idx >= 0 && (pfds[srv_idx].revents & POLLIN)) {
            int cfd = accept4(srv_fd, nullptr, nullptr, SOCK_CLOEXEC);
            if (cfd >= 0) {
                handle_socket_client(&st, cfd);
            }
        }
    }

    for (int wfd : st.watchers) close(wfd);
    st.watchers.clear();
    if (srv_fd >= 0) {
        close(srv_fd);
        unlink(sock_path.c_str());
    }
    if (st.clip_source.source) ext_data_control_source_v1_destroy(st.clip_source.source);
    for (auto& kv : st.offers) {
        ext_data_control_offer_v1_destroy(kv.first);
    }
    ext_data_control_device_v1_destroy(st.device);
    ext_data_control_manager_v1_destroy(st.manager);
    wl_seat_destroy(st.seat);
    wl_registry_destroy(reg);
    wl_display_disconnect(display);
    return 0;
}

} // namespace miquclip
