#include "dbus_service.hpp"

#include <cerrno>
#include <cstring>
#include <iostream>
#include <poll.h>
#include <sys/eventfd.h>
#include <unistd.h>

namespace miqu_portal {

namespace {

constexpr const char* kBusName = "org.freedesktop.impl.portal.desktop.miqu";
constexpr const char* kObjectPath = "/org/freedesktop/portal/desktop";
constexpr const char* kFileChooserIface = "org.freedesktop.impl.portal.FileChooser";
constexpr const char* kRequestIface = "org.freedesktop.impl.portal.Request";

bool read_byte_path(sd_bus_message* m, std::string& out) {
    const void* ptr = nullptr;
    size_t sz = 0;
    if (sd_bus_message_read_array(m, 'y', &ptr, &sz) < 0) {
        return false;
    }
    if (!ptr || sz == 0) {
        out.clear();
        return true;
    }
    const char* cstr = static_cast<const char*>(ptr);
    while (sz > 0 && cstr[sz - 1] == '\0') {
        --sz;
    }
    out.assign(cstr, sz);
    return true;
}

bool read_file_filter(sd_bus_message* m, FileFilter& out) {
    if (sd_bus_message_enter_container(m, 'r', "sa(us)") < 0) {
        return false;
    }
    const char* name = nullptr;
    if (sd_bus_message_read(m, "s", &name) < 0) {
        sd_bus_message_exit_container(m);
        return false;
    }
    out.name = name ? name : "";
    out.rules.clear();

    if (sd_bus_message_enter_container(m, 'a', "(us)") >= 0) {
        while (sd_bus_message_enter_container(m, 'r', "us") > 0) {
            uint32_t type = 0;
            const char* pattern = nullptr;
            if (sd_bus_message_read(m, "us", &type, &pattern) >= 0) {
                out.rules.push_back({type, pattern ? pattern : ""});
            }
            sd_bus_message_exit_container(m);
        }
        sd_bus_message_exit_container(m);
    }

    sd_bus_message_exit_container(m);
    return true;
}

bool same_filter(const FileFilter& a, const FileFilter& b) {
    if (a.name != b.name || a.rules.size() != b.rules.size()) return false;
    for (size_t i = 0; i < a.rules.size(); ++i) {
        if (a.rules[i].type != b.rules[i].type || a.rules[i].pattern != b.rules[i].pattern) {
            return false;
        }
    }
    return true;
}

int append_file_filter_variant(sd_bus_message* m, const char* key, const FileFilter& filter) {
    int r = sd_bus_message_open_container(m, 'e', "sv");
    if (r < 0) return r;
    r = sd_bus_message_append(m, "s", key);
    if (r < 0) return r;
    r = sd_bus_message_open_container(m, 'v', "(sa(us))");
    if (r < 0) return r;
    r = sd_bus_message_open_container(m, 'r', "sa(us)");
    if (r < 0) return r;
    r = sd_bus_message_append(m, "s", filter.name.c_str());
    if (r < 0) return r;
    r = sd_bus_message_open_container(m, 'a', "(us)");
    if (r < 0) return r;
    for (const auto& rule : filter.rules) {
        r = sd_bus_message_open_container(m, 'r', "us");
        if (r < 0) return r;
        r = sd_bus_message_append(m, "us", rule.type, rule.pattern.c_str());
        if (r < 0) return r;
        r = sd_bus_message_close_container(m);
        if (r < 0) return r;
    }
    r = sd_bus_message_close_container(m); // a(us)
    if (r < 0) return r;
    r = sd_bus_message_close_container(m); // r
    if (r < 0) return r;
    r = sd_bus_message_close_container(m); // v
    if (r < 0) return r;
    return sd_bus_message_close_container(m); // e
}

int append_uris_variant(sd_bus_message* m, const std::vector<std::string>& uris) {
    int r = sd_bus_message_open_container(m, 'e', "sv");
    if (r < 0) return r;
    r = sd_bus_message_append(m, "s", "uris");
    if (r < 0) return r;
    r = sd_bus_message_open_container(m, 'v', "as");
    if (r < 0) return r;
    r = sd_bus_message_open_container(m, 'a', "s");
    if (r < 0) return r;
    for (const auto& uri : uris) {
        r = sd_bus_message_append(m, "s", uri.c_str());
        if (r < 0) return r;
    }
    r = sd_bus_message_close_container(m); // a
    if (r < 0) return r;
    r = sd_bus_message_close_container(m); // v
    if (r < 0) return r;
    return sd_bus_message_close_container(m); // e
}

int get_portal_version(sd_bus* /*bus*/, const char* /*path*/, const char* /*interface*/,
                       const char* /*property*/, sd_bus_message* reply, void* /*userdata*/,
                       sd_bus_error* /*ret_error*/) {
    uint32_t version = 4;
    return sd_bus_message_append(reply, "u", version);
}

} // namespace

PortalDBusService::PortalDBusService() = default;

PortalDBusService::~PortalDBusService() {
    stop();
}

bool PortalDBusService::start(OpenChooserCallback on_open_chooser, CloseRequestCallback on_close_request) {
    if (m_running.load()) return true;

    m_on_open_chooser = std::move(on_open_chooser);
    m_on_close_request = std::move(on_close_request);

    m_wakeup_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    if (m_wakeup_fd < 0) {
        std::cerr << "[xdg-desktop-portal-miqu] eventfd failed: " << std::strerror(errno) << "\n";
        return false;
    }

    int r = sd_bus_open_user(&m_bus);
    if (r < 0) {
        std::cerr << "[xdg-desktop-portal-miqu] sd_bus_open_user failed: " << std::strerror(-r) << "\n";
        close(m_wakeup_fd);
        m_wakeup_fd = -1;
        return false;
    }

    static const sd_bus_vtable vtable[] = {
        SD_BUS_VTABLE_START(0),
        SD_BUS_METHOD("OpenFile", "osssa{sv}", "ua{sv}", PortalDBusService::method_open_file, SD_BUS_VTABLE_UNPRIVILEGED),
        SD_BUS_METHOD("SaveFile", "osssa{sv}", "ua{sv}", PortalDBusService::method_save_file, SD_BUS_VTABLE_UNPRIVILEGED),
        SD_BUS_METHOD("SaveFiles", "osssa{sv}", "ua{sv}", PortalDBusService::method_save_files, SD_BUS_VTABLE_UNPRIVILEGED),
        SD_BUS_PROPERTY("version", "u", get_portal_version, 0, SD_BUS_VTABLE_PROPERTY_CONST),
        SD_BUS_VTABLE_END
    };

    r = sd_bus_add_object_vtable(m_bus, &m_portal_slot, kObjectPath, kFileChooserIface, vtable, this);
    if (r < 0) {
        std::cerr << "[xdg-desktop-portal-miqu] Failed to add FileChooser vtable: " << std::strerror(-r) << "\n";
        sd_bus_unref(m_bus);
        m_bus = nullptr;
        close(m_wakeup_fd);
        m_wakeup_fd = -1;
        return false;
    }

    r = sd_bus_request_name(m_bus, kBusName, 0);
    if (r < 0) {
        std::cerr << "[xdg-desktop-portal-miqu] Failed to acquire bus name " << kBusName << ": "
                  << std::strerror(-r) << "\n";
        sd_bus_slot_unref(m_portal_slot);
        m_portal_slot = nullptr;
        sd_bus_unref(m_bus);
        m_bus = nullptr;
        close(m_wakeup_fd);
        m_wakeup_fd = -1;
        return false;
    }

    m_running.store(true);
    m_worker = std::thread(&PortalDBusService::run_worker, this);
    return true;
}

void PortalDBusService::stop() {
    if (!m_running.exchange(false)) {
        if (m_wakeup_fd >= 0) {
            close(m_wakeup_fd);
            m_wakeup_fd = -1;
        }
        return;
    }

    signal_wakeup();
    if (m_worker.joinable()) {
        m_worker.join();
    }

    for (auto& [handle, pending] : m_pending) {
        if (pending->request_slot) sd_bus_slot_unref(pending->request_slot);
        if (pending->call_msg) sd_bus_message_unref(pending->call_msg);
    }
    m_pending.clear();

    if (m_portal_slot) {
        sd_bus_slot_unref(m_portal_slot);
        m_portal_slot = nullptr;
    }
    if (m_bus) {
        sd_bus_unref(m_bus);
        m_bus = nullptr;
    }
    if (m_wakeup_fd >= 0) {
        close(m_wakeup_fd);
        m_wakeup_fd = -1;
    }
}

void PortalDBusService::signal_wakeup() {
    if (m_wakeup_fd >= 0) {
        uint64_t val = 1;
        ssize_t n = write(m_wakeup_fd, &val, sizeof(val));
        (void)n;
    }
}

void PortalDBusService::complete_request(const std::string& request_handle, FileChooserResult result) {
    {
        std::lock_guard<std::mutex> lock(m_reply_mutex);
        m_completed_queue.push({request_handle, std::move(result)});
    }
    signal_wakeup();
}

void PortalDBusService::run_worker() {
    while (m_running.load()) {
        drain_completed_replies();

        while (true) {
            int r = sd_bus_process(m_bus, nullptr);
            if (r < 0) {
                if (r != -EINTR) {
                    std::cerr << "[xdg-desktop-portal-miqu] sd_bus_process error: " << std::strerror(-r) << "\n";
                }
                break;
            }
            if (r == 0) break;
        }

        drain_completed_replies();
        if (!m_running.load()) break;

        int bus_fd = sd_bus_get_fd(m_bus);
        int events = sd_bus_get_events(m_bus);
        uint64_t timeout_usec = 0;
        sd_bus_get_timeout(m_bus, &timeout_usec);

        int timeout_ms = -1;
        if (timeout_usec != UINT64_MAX) {
            uint64_t ms = timeout_usec / 1000;
            timeout_ms = static_cast<int>(std::min<uint64_t>(ms, INT32_MAX));
        }

        struct pollfd fds[2];
        fds[0].fd = bus_fd;
        fds[0].events = static_cast<short>(events);
        fds[0].revents = 0;

        fds[1].fd = m_wakeup_fd;
        fds[1].events = POLLIN;
        fds[1].revents = 0;

        int pr = poll(fds, 2, timeout_ms);
        if (pr < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (fds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
            break;
        }
        if (pr > 0 && (fds[1].revents & POLLIN)) {
            uint64_t val = 0;
            ssize_t n = read(m_wakeup_fd, &val, sizeof(val));
            (void)n;
        }
    }
}

void PortalDBusService::drain_completed_replies() {
    std::queue<CompletedReply> local;
    {
        std::lock_guard<std::mutex> lock(m_reply_mutex);
        std::swap(local, m_completed_queue);
    }

    while (!local.empty()) {
        auto item = std::move(local.front());
        local.pop();

        auto it = m_pending.find(item.handle);
        if (it != m_pending.end()) {
            send_reply(*it->second, item.result);
            if (it->second->request_slot) {
                sd_bus_slot_unref(it->second->request_slot);
            }
            if (it->second->call_msg) {
                sd_bus_message_unref(it->second->call_msg);
            }
            m_pending.erase(it);
        }
    }
}

void PortalDBusService::send_reply(PendingRequest& pending, const FileChooserResult& result) {
    sd_bus_message* reply = nullptr;
    int r = sd_bus_message_new_method_return(pending.call_msg, &reply);
    if (r < 0 || !reply) {
        std::cerr << "[xdg-desktop-portal-miqu] Failed to allocate reply: " << std::strerror(-r) << "\n";
        return;
    }

    r = sd_bus_message_append(reply, "u", result.response);
    if (r >= 0) {
        r = sd_bus_message_open_container(reply, 'a', "{sv}");
    }
    if (r >= 0 && result.response == 0) {
        r = append_uris_variant(reply, result.uris);
        if (r >= 0 && result.selected_filter_index >= 0 &&
            static_cast<size_t>(result.selected_filter_index) < pending.filters.size()) {
            r = append_file_filter_variant(reply, "current_filter",
                                           pending.filters[static_cast<size_t>(result.selected_filter_index)]);
        }
    }
    if (r >= 0) {
        r = sd_bus_message_close_container(reply);
    }

    if (r >= 0) {
        r = sd_bus_send(m_bus, reply, nullptr);
        if (r >= 0) {
            sd_bus_flush(m_bus);
        }
    }
    if (r < 0) {
        std::cerr << "[xdg-desktop-portal-miqu] Failed to send reply: " << std::strerror(-r) << "\n";
    }
    sd_bus_message_unref(reply);
}

int PortalDBusService::method_open_file(sd_bus_message* m, void* userdata, sd_bus_error* /*ret_error*/) {
    auto* self = static_cast<PortalDBusService*>(userdata);
    return self ? self->handle_file_chooser_call(m, ChooserMode::OpenFile) : -EINVAL;
}

int PortalDBusService::method_save_file(sd_bus_message* m, void* userdata, sd_bus_error* /*ret_error*/) {
    auto* self = static_cast<PortalDBusService*>(userdata);
    return self ? self->handle_file_chooser_call(m, ChooserMode::SaveFile) : -EINVAL;
}

int PortalDBusService::method_save_files(sd_bus_message* m, void* userdata, sd_bus_error* /*ret_error*/) {
    auto* self = static_cast<PortalDBusService*>(userdata);
    return self ? self->handle_file_chooser_call(m, ChooserMode::SaveFiles) : -EINVAL;
}

int PortalDBusService::method_request_close(sd_bus_message* m, void* userdata, sd_bus_error* /*ret_error*/) {
    auto* self = static_cast<PortalDBusService*>(userdata);
    const char* path = sd_bus_message_get_path(m);
    if (!self || !path) return -EINVAL;
    return self->handle_request_close(m, path);
}

int PortalDBusService::handle_request_close(sd_bus_message* m, const std::string& handle) {
    auto it = m_pending.find(handle);
    if (it != m_pending.end()) {
        if (m_on_close_request) {
            m_on_close_request(handle);
        }
        FileChooserResult cancelled;
        cancelled.response = 2; // Closed by caller
        send_reply(*it->second, cancelled);
        if (it->second->request_slot) sd_bus_slot_unref(it->second->request_slot);
        if (it->second->call_msg) sd_bus_message_unref(it->second->call_msg);
        m_pending.erase(it);
    }
    return sd_bus_reply_method_return(m, "");
}

int PortalDBusService::handle_file_chooser_call(sd_bus_message* m, ChooserMode mode) {
    const char* handle_c = nullptr;
    const char* app_id_c = nullptr;
    const char* parent_c = nullptr;
    const char* title_c = nullptr;

    int r = sd_bus_message_read(m, "osss", &handle_c, &app_id_c, &parent_c, &title_c);
    if (r < 0) return r;

    FileChooserRequest req;
    req.request_handle = handle_c ? handle_c : "";
    req.app_id = app_id_c ? app_id_c : "";
    req.parent_window = parent_c ? parent_c : "";
    req.title = title_c ? title_c : "";
    req.mode = mode;

    FileFilter current_filter_opt;
    bool has_current_filter = false;

    if (sd_bus_message_enter_container(m, 'a', "{sv}") >= 0) {
        while (sd_bus_message_enter_container(m, 'e', "sv") > 0) {
            const char* key_c = nullptr;
            if (sd_bus_message_read(m, "s", &key_c) >= 0 && key_c) {
                std::string key(key_c);
                const char* contents = nullptr;
                char type = 0;
                if (sd_bus_message_peek_type(m, &type, &contents) >= 0 && type == 'v' && contents) {
                    if (key == "accept_label" && std::string(contents) == "s") {
                        sd_bus_message_enter_container(m, 'v', "s");
                        const char* val = nullptr;
                        if (sd_bus_message_read(m, "s", &val) >= 0 && val) req.accept_label = val;
                        sd_bus_message_exit_container(m);
                    } else if (key == "multiple" && std::string(contents) == "b") {
                        sd_bus_message_enter_container(m, 'v', "b");
                        int b = 0;
                        if (sd_bus_message_read(m, "b", &b) >= 0) req.multiple = (b != 0);
                        sd_bus_message_exit_container(m);
                    } else if (key == "directory" && std::string(contents) == "b") {
                        sd_bus_message_enter_container(m, 'v', "b");
                        int b = 0;
                        if (sd_bus_message_read(m, "b", &b) >= 0) req.directory = (b != 0);
                        sd_bus_message_exit_container(m);
                    } else if (key == "current_name" && std::string(contents) == "s") {
                        sd_bus_message_enter_container(m, 'v', "s");
                        const char* val = nullptr;
                        if (sd_bus_message_read(m, "s", &val) >= 0 && val) req.current_name = val;
                        sd_bus_message_exit_container(m);
                    } else if (key == "current_folder" && std::string(contents) == "ay") {
                        sd_bus_message_enter_container(m, 'v', "ay");
                        read_byte_path(m, req.current_folder);
                        sd_bus_message_exit_container(m);
                    } else if (key == "current_file" && std::string(contents) == "ay") {
                        sd_bus_message_enter_container(m, 'v', "ay");
                        read_byte_path(m, req.current_file);
                        sd_bus_message_exit_container(m);
                    } else if (key == "files" && std::string(contents) == "aay") {
                        sd_bus_message_enter_container(m, 'v', "aay");
                        if (sd_bus_message_enter_container(m, 'a', "ay") >= 0) {
                            while (true) {
                                char elem_type = 0;
                                if (sd_bus_message_peek_type(m, &elem_type, nullptr) <= 0) break;
                                std::string f;
                                if (read_byte_path(m, f) && !f.empty()) {
                                    req.files.push_back(std::move(f));
                                } else {
                                    break;
                                }
                            }
                            sd_bus_message_exit_container(m);
                        }
                        sd_bus_message_exit_container(m);
                    } else if (key == "filters" && std::string(contents) == "a(sa(us))") {
                        sd_bus_message_enter_container(m, 'v', "a(sa(us))");
                        if (sd_bus_message_enter_container(m, 'a', "(sa(us))") >= 0) {
                            while (true) {
                                char elem_type = 0;
                                if (sd_bus_message_peek_type(m, &elem_type, nullptr) <= 0) break;
                                FileFilter f;
                                if (!read_file_filter(m, f)) break;
                                req.filters.push_back(std::move(f));
                            }
                            sd_bus_message_exit_container(m);
                        }
                        sd_bus_message_exit_container(m);
                    } else if (key == "current_filter" && std::string(contents) == "(sa(us))") {
                        sd_bus_message_enter_container(m, 'v', "(sa(us))");
                        has_current_filter = read_file_filter(m, current_filter_opt);
                        sd_bus_message_exit_container(m);
                    } else {
                        sd_bus_message_skip(m, "v");
                    }
                } else {
                    sd_bus_message_skip(m, "v");
                }
            } else {
                sd_bus_message_skip(m, "v");
            }
            sd_bus_message_exit_container(m);
        }
        sd_bus_message_exit_container(m);
    }

    if (has_current_filter) {
        for (size_t i = 0; i < req.filters.size(); ++i) {
            if (same_filter(req.filters[i], current_filter_opt)) {
                req.current_filter_index = static_cast<int>(i);
                break;
            }
        }
        if (req.current_filter_index < 0) {
            req.filters.insert(req.filters.begin(), current_filter_opt);
            req.current_filter_index = 0;
        }
    } else if (!req.filters.empty()) {
        req.current_filter_index = 0;
    }

    auto pending = std::make_unique<PendingRequest>();
    pending->handle = req.request_handle;
    pending->call_msg = sd_bus_message_ref(m);
    pending->filters = req.filters;

    if (!req.request_handle.empty()) {
        static const sd_bus_vtable req_vtable[] = {
            SD_BUS_VTABLE_START(0),
            SD_BUS_METHOD("Close", "", "", PortalDBusService::method_request_close, SD_BUS_VTABLE_UNPRIVILEGED),
            SD_BUS_VTABLE_END
        };
        sd_bus_add_object_vtable(m_bus, &pending->request_slot, req.request_handle.c_str(),
                                 kRequestIface, req_vtable, this);
    }

    m_pending[req.request_handle] = std::move(pending);

    if (m_on_open_chooser) {
        std::string handle_copy = req.request_handle;
        m_on_open_chooser(req, [this, handle_copy](FileChooserResult res) {
            complete_request(handle_copy, std::move(res));
        });
    } else {
        complete_request(req.request_handle, FileChooserResult{2, {}, -1});
    }

    return 1; // Handled asynchronously
}

} // namespace miqu_portal
