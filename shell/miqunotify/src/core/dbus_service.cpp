#include "dbus_service.hpp"
#include <cerrno>
#include <iostream>
#include <cstring>
#include <poll.h>
#include <sys/eventfd.h>
#include <unistd.h>

namespace miqunotify {

static const sd_bus_vtable notifications_vtable[] = {
    SD_BUS_VTABLE_START(0),
    SD_BUS_METHOD("Notify", "susssasa{sv}i", "u", DBusService::method_notify, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_METHOD("CloseNotification", "u", "", DBusService::method_close_notification, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_METHOD("GetCapabilities", "", "as", DBusService::method_get_capabilities, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_METHOD("GetServerInformation", "", "ssss", DBusService::method_get_server_information, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_SIGNAL("NotificationClosed", "uu", 0),
    SD_BUS_SIGNAL("ActionInvoked", "us", 0),
    SD_BUS_VTABLE_END
};

static const sd_bus_vtable control_vtable[] = {
    SD_BUS_VTABLE_START(0),
    SD_BUS_METHOD("ToggleCenter", "", "", DBusService::method_control, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_METHOD("OpenCenter", "", "", DBusService::method_control, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_METHOD("CloseCenter", "", "", DBusService::method_control, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_METHOD("ClearAll", "", "", DBusService::method_control, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_METHOD("ToggleDnd", "", "", DBusService::method_control, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_METHOD("PopHistory", "", "", DBusService::method_control, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_METHOD("GetHistory", "", "s", DBusService::method_get_history, SD_BUS_VTABLE_UNPRIVILEGED),
    SD_BUS_VTABLE_END
};

DBusService::DBusService() {}

DBusService::~DBusService() {
    stop();
}

bool DBusService::start(
    OnNotifyCallback on_notify,
    OnCloseCallback on_close,
    OnControlCallback on_control,
    OnGetHistoryCallback on_get_history
) {
    m_on_notify = std::move(on_notify);
    m_on_close = std::move(on_close);
    m_on_control = std::move(on_control);
    m_on_get_history = std::move(on_get_history);

    m_wakeup_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    if (m_wakeup_fd < 0) {
        std::cerr << "[miqunotify] Failed to create wakeup eventfd: " << strerror(errno) << std::endl;
        return false;
    }

    int r = sd_bus_open_user(&m_bus);
    if (r < 0) {
        std::cerr << "[miqunotify] Failed to connect to user session bus: " << strerror(-r) << std::endl;
        close(m_wakeup_fd);
        m_wakeup_fd = -1;
        return false;
    }

    r = sd_bus_add_object_vtable(
        m_bus,
        &m_slot_notifications,
        "/org/freedesktop/Notifications",
        "org.freedesktop.Notifications",
        notifications_vtable,
        this
    );
    if (r < 0) {
        std::cerr << "[miqunotify] Failed to add notifications vtable: " << strerror(-r) << std::endl;
        return false;
    }

    r = sd_bus_add_object_vtable(
        m_bus,
        &m_slot_control,
        "/org/freedesktop/Notifications",
        "org.miqu.Notify",
        control_vtable,
        this
    );
    if (r < 0) {
        std::cerr << "[miqunotify] Failed to add control vtable: " << strerror(-r) << std::endl;
    }

    r = sd_bus_request_name(m_bus, "org.freedesktop.Notifications", SD_BUS_NAME_REPLACE_EXISTING | SD_BUS_NAME_ALLOW_REPLACEMENT);
    if (r < 0) {
        std::cerr << "[miqunotify] Failed to acquire service name 'org.freedesktop.Notifications': " << strerror(-r) << std::endl;
        return false;
    }

    m_running = true;
    m_worker = std::thread([this]() {
        run_worker();
    });

    return true;
}

void DBusService::wakeup_worker() {
    if (m_wakeup_fd >= 0) {
        uint64_t val = 1;
        ssize_t ignored = write(m_wakeup_fd, &val, sizeof(val));
        (void)ignored;
    }
}

void DBusService::drain_pending_signals() {
    std::queue<PendingSignal> local;
    {
        std::lock_guard<std::mutex> lock(m_signal_mutex);
        std::swap(local, m_pending_signals);
    }
    while (!local.empty() && m_bus) {
        PendingSignal sig = std::move(local.front());
        local.pop();
        if (sig.is_action) {
            sd_bus_emit_signal(
                m_bus,
                "/org/freedesktop/Notifications",
                "org.freedesktop.Notifications",
                "ActionInvoked",
                "us",
                sig.id,
                sig.action_key.c_str()
            );
        } else {
            sd_bus_emit_signal(
                m_bus,
                "/org/freedesktop/Notifications",
                "org.freedesktop.Notifications",
                "NotificationClosed",
                "uu",
                sig.id,
                sig.reason
            );
        }
    }
    if (m_bus) sd_bus_flush(m_bus);
}

void DBusService::stop() {
    if (!m_running.exchange(false)) {
        if (m_wakeup_fd >= 0) {
            close(m_wakeup_fd);
            m_wakeup_fd = -1;
        }
        return;
    }

    wakeup_worker();

    if (m_worker.joinable()) {
        m_worker.join();
    }

    if (m_slot_notifications) {
        sd_bus_slot_unref(m_slot_notifications);
        m_slot_notifications = nullptr;
    }
    if (m_slot_control) {
        sd_bus_slot_unref(m_slot_control);
        m_slot_control = nullptr;
    }
    if (m_bus) {
        sd_bus_flush_close_unref(m_bus);
        m_bus = nullptr;
    }
    if (m_wakeup_fd >= 0) {
        close(m_wakeup_fd);
        m_wakeup_fd = -1;
    }
}

void DBusService::run_worker() {
    while (m_running.load()) {
        drain_pending_signals();

        while (m_running.load()) {
            int r = sd_bus_process(m_bus, nullptr);
            if (r > 0) continue;
            if (r < 0 && r != -EINTR) {
                return;
            }
            break;
        }

        drain_pending_signals();
        if (!m_running.load()) break;

        int bus_fd = sd_bus_get_fd(m_bus);
        int events = sd_bus_get_events(m_bus);
        uint64_t timeout_usec = UINT64_MAX;
        sd_bus_get_timeout(m_bus, &timeout_usec);
        int timeout_ms = (timeout_usec == UINT64_MAX) ? -1 : static_cast<int>(timeout_usec / 1000);

        struct pollfd fds[2];
        fds[0] = {bus_fd, static_cast<short>(events), 0};
        fds[1] = {m_wakeup_fd, POLLIN, 0};

        int pr = poll(fds, 2, timeout_ms);
        if (pr < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (fds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
            break;
        }
        if (fds[1].revents & POLLIN) {
            uint64_t val = 0;
            ssize_t ignored = read(m_wakeup_fd, &val, sizeof(val));
            (void)ignored;
        }
    }
}

int DBusService::method_notify(sd_bus_message* m, void* userdata, sd_bus_error* ret_error) {
    auto* self = static_cast<DBusService*>(userdata);

    const char* app_name = nullptr;
    uint32_t replaces_id = 0;
    const char* app_icon = nullptr;
    const char* summary = nullptr;
    const char* body = nullptr;
    int32_t expire_timeout = -1;

    int r = sd_bus_message_read(m, "susss", &app_name, &replaces_id, &app_icon, &summary, &body);
    if (r < 0) {
        return sd_bus_error_set_errno(ret_error, -r);
    }

    Notification notif;
    notif.app_name = app_name ? app_name : "";
    notif.replaces_id = replaces_id;
    notif.app_icon = app_icon ? app_icon : "";
    notif.summary = summary ? summary : "";
    notif.body = body ? body : "";

    // Read actions (as)
    r = sd_bus_message_enter_container(m, 'a', "s");
    if (r >= 0) {
        while (true) {
            const char* act_key = nullptr;
            const char* act_label = nullptr;
            int r1 = sd_bus_message_read(m, "s", &act_key);
            if (r1 <= 0) break;
            int r2 = sd_bus_message_read(m, "s", &act_label);
            if (r2 <= 0) break;
            if (act_key && act_label) {
                notif.actions.push_back({act_key, act_label});
            }
        }
        sd_bus_message_exit_container(m);
    }

    // Read hints (a{sv})
    r = sd_bus_message_enter_container(m, 'a', "{sv}");
    if (r >= 0) {
        while (true) {
            r = sd_bus_message_enter_container(m, 'e', "sv");
            if (r <= 0) break;

            const char* key = nullptr;
            r = sd_bus_message_read(m, "s", &key);
            if (r >= 0 && key) {
                if (strcmp(key, "urgency") == 0) {
                    uint8_t urg_byte = 1;
                    int r_urg = sd_bus_message_enter_container(m, 'v', "y");
                    if (r_urg >= 0) {
                        sd_bus_message_read(m, "y", &urg_byte);
                        sd_bus_message_exit_container(m);
                        if (urg_byte == 0) notif.urgency = Urgency::Low;
                        else if (urg_byte == 2) notif.urgency = Urgency::Critical;
                        else notif.urgency = Urgency::Normal;
                    } else {
                        // Sometimes sent as int32
                        int32_t urg_int = 1;
                        r_urg = sd_bus_message_enter_container(m, 'v', "i");
                        if (r_urg >= 0) {
                            sd_bus_message_read(m, "i", &urg_int);
                            sd_bus_message_exit_container(m);
                            if (urg_int == 0) notif.urgency = Urgency::Low;
                            else if (urg_int == 2) notif.urgency = Urgency::Critical;
                            else notif.urgency = Urgency::Normal;
                        } else {
                            sd_bus_message_skip(m, "v");
                        }
                    }
                } else if (strcmp(key, "image-path") == 0 || strcmp(key, "image_path") == 0) {
                    const char* img_p = nullptr;
                    if (sd_bus_message_enter_container(m, 'v', "s") >= 0) {
                        sd_bus_message_read(m, "s", &img_p);
                        sd_bus_message_exit_container(m);
                        if (img_p && notif.app_icon.empty()) notif.app_icon = img_p;
                    } else {
                        sd_bus_message_skip(m, "v");
                    }
                } else if (strcmp(key, "transient") == 0) {
                    int b = 0;
                    if (sd_bus_message_enter_container(m, 'v', "b") >= 0) {
                        sd_bus_message_read(m, "b", &b);
                        sd_bus_message_exit_container(m);
                        notif.transient = (b != 0);
                    } else if (sd_bus_message_enter_container(m, 'v', "i") >= 0) {
                        int urg_b = 0;
                        sd_bus_message_read(m, "i", &urg_b);
                        sd_bus_message_exit_container(m);
                        notif.transient = (urg_b != 0);
                    } else {
                        sd_bus_message_skip(m, "v");
                    }
                } else {
                    sd_bus_message_skip(m, "v");
                }
            }
            sd_bus_message_exit_container(m);
        }
        sd_bus_message_exit_container(m);
    }

    // Read expire_timeout (i)
    r = sd_bus_message_read(m, "i", &expire_timeout);
    notif.expire_timeout_ms = expire_timeout;

    uint32_t assigned_id = 0;
    if (self && self->m_on_notify) {
        assigned_id = self->m_on_notify(std::move(notif));
    }

    return sd_bus_reply_method_return(m, "u", assigned_id);
}

int DBusService::method_close_notification(sd_bus_message* m, void* userdata, sd_bus_error* ret_error) {
    auto* self = static_cast<DBusService*>(userdata);
    uint32_t id = 0;
    int r = sd_bus_message_read(m, "u", &id);
    if (r < 0) return sd_bus_error_set_errno(ret_error, -r);

    if (self && self->m_on_close) {
        self->m_on_close(id);
    }

    return sd_bus_reply_method_return(m, "");
}

int DBusService::method_get_capabilities(sd_bus_message* m, void* userdata, sd_bus_error* ret_error) {
    (void)userdata;
    (void)ret_error;
    static const char* const caps[] = {
        "actions",
        "body",
        "body-markup",
        "icon-static",
        "persistence"
    };
    return sd_bus_reply_method_return(m, "as", 5, caps[0], caps[1], caps[2], caps[3], caps[4]);
}

int DBusService::method_get_server_information(sd_bus_message* m, void* userdata, sd_bus_error* ret_error) {
    (void)userdata;
    (void)ret_error;
    return sd_bus_reply_method_return(m, "ssss", "miqunotify", "Miqu Project", "1.0.0", "1.2");
}

int DBusService::method_control(sd_bus_message* m, void* userdata, sd_bus_error* ret_error) {
    auto* self = static_cast<DBusService*>(userdata);
    const char* member = sd_bus_message_get_member(m);
    if (self && self->m_on_control && member) {
        self->m_on_control(member);
    }
    return sd_bus_reply_method_return(m, "");
}

int DBusService::method_get_history(sd_bus_message* m, void* userdata, sd_bus_error* ret_error) {
    auto* self = static_cast<DBusService*>(userdata);
    std::string json = "[]";
    if (self && self->m_on_get_history) {
        json = self->m_on_get_history();
    }
    return sd_bus_reply_method_return(m, "s", json.c_str());
}

void DBusService::emit_notification_closed(uint32_t id, uint32_t reason) {
    if (!m_running.load()) return;
    {
        std::lock_guard<std::mutex> lock(m_signal_mutex);
        m_pending_signals.push({false, id, reason, {}});
    }
    wakeup_worker();
}

void DBusService::emit_action_invoked(uint32_t id, const std::string& action_key) {
    if (!m_running.load()) return;
    {
        std::lock_guard<std::mutex> lock(m_signal_mutex);
        m_pending_signals.push({true, id, 0, action_key});
    }
    wakeup_worker();
}

bool DBusService::send_control_command(const std::string& action) {
    sd_bus* bus = nullptr;
    int r = sd_bus_open_user(&bus);
    if (r < 0) return false;

    sd_bus_error err = SD_BUS_ERROR_NULL;
    r = sd_bus_call_method(
        bus,
        "org.freedesktop.Notifications",
        "/org/freedesktop/Notifications",
        "org.miqu.Notify",
        action.c_str(),
        &err,
        nullptr,
        ""
    );
    sd_bus_error_free(&err);
    sd_bus_unref(bus);
    return r >= 0;
}

bool DBusService::fetch_history_json(std::string& out_json) {
    sd_bus* bus = nullptr;
    int r = sd_bus_open_user(&bus);
    if (r < 0) return false;

    sd_bus_error err = SD_BUS_ERROR_NULL;
    sd_bus_message* reply = nullptr;
    r = sd_bus_call_method(
        bus,
        "org.freedesktop.Notifications",
        "/org/freedesktop/Notifications",
        "org.miqu.Notify",
        "GetHistory",
        &err,
        &reply,
        ""
    );
    if (r >= 0 && reply) {
        const char* s = nullptr;
        if (sd_bus_message_read(reply, "s", &s) >= 0 && s) {
            out_json = s;
        }
        sd_bus_message_unref(reply);
    }
    sd_bus_error_free(&err);
    sd_bus_unref(bus);
    return r >= 0;
}

} // namespace miqunotify
