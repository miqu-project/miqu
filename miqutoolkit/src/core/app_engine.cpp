#include "miqutoolkit/core/app_engine.hpp"
#include "miqutoolkit/core/window.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/fs_utils.hpp"
#include "miqutoolkit/core/thread_pool.hpp"
#include "miqutoolkit/system/window_manager.hpp"
#include "miqutoolkit/system/workspace_manager.hpp"
#include "miqutoolkit/system/output_manager.hpp"
#include "miqutoolkit/system/idle_manager.hpp"
#include "miqutoolkit/view/image_view.hpp"
#include <pango/pangocairo.h>
#include <gdk-pixbuf/gdk-pixbuf.h>
#include <iostream>
#include <cstring>
#include <csignal>
#include <climits>
#include <fcntl.h>
#include <algorithm>
#include <map>
#include <filesystem>
#include <sys/eventfd.h>
#include <sys/inotify.h>
#include <poll.h>
#include <unistd.h>
#include <errno.h>
#include "xdg-shell-client-protocol.h"
#include "wlr-layer-shell-unstable-v1-client-protocol.h"
#include "wlr-foreign-toplevel-management-unstable-v1-client-protocol.h"
#include "ext-workspace-v1-client-protocol.h"
#include "ext-idle-notify-v1-client-protocol.h"
#include "ext-session-lock-v1-client-protocol.h"
#include "cursor-shape-v1-client-protocol.h"
#include "pointer-gestures-unstable-v1-client-protocol.h"
#include "fractional-scale-v1-client-protocol.h"
#include "viewporter-client-protocol.h"

namespace miqu {

AppEngine* AppEngine::s_instance = nullptr;

const struct ext_session_lock_v1_listener AppEngine::s_session_lock_listener = {
    .locked = [](void* data, struct ext_session_lock_v1*) {
        auto* self = static_cast<AppEngine*>(data);
        if (self->m_on_locked_cb) {
            auto cb = std::move(self->m_on_locked_cb);
            cb(true);
        }
    },
    .finished = [](void* data, struct ext_session_lock_v1* lock) {
        auto* self = static_cast<AppEngine*>(data);
        if (self->m_on_locked_cb) {
            auto cb = std::move(self->m_on_locked_cb);
            cb(false);
        }
        if (self->m_session_lock == lock) {
            ext_session_lock_v1_destroy(self->m_session_lock);
            self->m_session_lock = nullptr;
        }
    }
};

const struct xdg_wm_base_listener AppEngine::s_wm_base_listener = {
    .ping = [](void*, struct xdg_wm_base* wm_base, uint32_t serial) {
        xdg_wm_base_pong(wm_base, serial);
    }
};

const struct wl_registry_listener AppEngine::s_registry_listener = {
    .global = registry_global,
    .global_remove = registry_global_remove,
};

const struct wl_seat_listener AppEngine::s_seat_listener = {
    .capabilities = [](void* data, struct wl_seat*, uint32_t caps) {
        auto* self = static_cast<AppEngine*>(data);
        self->m_seat_capabilities = caps;
        auto windows_copy = self->m_windows;
        for (auto& win : windows_copy) {
            if (win) win->update_seat_capabilities(caps);
        }
    },
    .name = [](void*, struct wl_seat*, const char*) {}
};

const struct wl_data_offer_listener AppEngine::s_data_offer_listener = {
    .offer = [](void* data, struct wl_data_offer* offer, const char* mime_type) {
        if (!mime_type) return;
        auto* self = static_cast<AppEngine*>(data);
        if (offer == self->m_selection_offer) {
            self->m_selection_mimes.emplace_back(mime_type);
            return;
        }
        for (auto& [pending, mimes] : self->m_pending_offers) {
            if (pending == offer) {
                mimes.emplace_back(mime_type);
                return;
            }
        }
    },
    .source_actions = [](void*, struct wl_data_offer*, uint32_t) {},
    .action = [](void*, struct wl_data_offer*, uint32_t) {}
};

const struct wl_data_device_listener AppEngine::s_data_device_listener = {
    .data_offer = [](void* data, struct wl_data_device*, struct wl_data_offer* offer) {
        auto* self = static_cast<AppEngine*>(data);
        if (!offer) return;
        self->m_pending_offers.emplace_back(offer, std::vector<std::string>{});
        wl_data_offer_add_listener(offer, &s_data_offer_listener, self);
    },
    .enter = [](void*, struct wl_data_device*, uint32_t, struct wl_surface*, wl_fixed_t, wl_fixed_t, struct wl_data_offer*) {},
    .leave = [](void*, struct wl_data_device*) {},
    .motion = [](void*, struct wl_data_device*, uint32_t, wl_fixed_t, wl_fixed_t) {},
    .drop = [](void*, struct wl_data_device*) {},
    .selection = [](void* data, struct wl_data_device*, struct wl_data_offer* offer) {
        auto* self = static_cast<AppEngine*>(data);
        self->clear_selection_offer();
        if (!offer) return;
        self->m_selection_offer = offer;
        for (auto it = self->m_pending_offers.begin(); it != self->m_pending_offers.end(); ++it) {
            if (it->first == offer) {
                self->m_selection_mimes = std::move(it->second);
                self->m_pending_offers.erase(it);
                break;
            }
        }
        // Destroy any stale non-selection offers
        for (auto& [pending, _] : self->m_pending_offers) {
            if (pending) wl_data_offer_destroy(pending);
        }
        self->m_pending_offers.clear();
    }
};

const struct wl_data_source_listener AppEngine::s_data_source_listener = {
    .target = [](void*, struct wl_data_source*, const char*) {},
    .send = [](void* data, struct wl_data_source* source, const char*, int32_t fd) {
        auto* self = static_cast<AppEngine*>(data);
        if (source == self->m_active_data_source) {
            // Avoid SIGPIPE killing the process if the receiver closes early.
            int flags = fcntl(fd, F_GETFL, 0);
            if (flags >= 0) fcntl(fd, F_SETFL, flags | O_NONBLOCK);
            struct sigaction old_act{};
            struct sigaction ign_act{};
            ign_act.sa_handler = SIG_IGN;
            sigemptyset(&ign_act.sa_mask);
            sigaction(SIGPIPE, &ign_act, &old_act);

            size_t written = 0;
            const std::string& payload = self->m_owned_clip_data;
            auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(500);
            while (written < payload.size()) {
                ssize_t n = write(fd, payload.data() + written, payload.size() - written);
                if (n < 0) {
                    if (errno == EINTR) continue;
                    if (errno == EAGAIN || errno == EWOULDBLOCK) {
                        auto now = std::chrono::steady_clock::now();
                        if (now >= deadline) break;
                        int wait_ms = static_cast<int>(std::chrono::duration_cast<std::chrono::milliseconds>(deadline - now).count());
                        struct pollfd pfd{fd, POLLOUT, 0};
                        int pr = poll(&pfd, 1, std::max(1, wait_ms));
                        if (pr <= 0 || (pfd.revents & (POLLERR | POLLHUP))) break;
                        continue;
                    }
                    break;
                }
                written += static_cast<size_t>(n);
            }
            sigaction(SIGPIPE, &old_act, nullptr);
        }
        close(fd);
    },
    .cancelled = [](void* data, struct wl_data_source* source) {
        auto* self = static_cast<AppEngine*>(data);
        if (source == self->m_active_data_source) {
            self->m_active_data_source = nullptr;
            self->m_owned_clip_data.clear();
            self->m_owned_clip_mime.clear();
        }
        wl_data_source_destroy(source);
    },
    .dnd_drop_performed = [](void*, struct wl_data_source*) {},
    .dnd_finished = [](void*, struct wl_data_source*) {},
    .action = [](void*, struct wl_data_source*, uint32_t) {}
};

std::shared_ptr<AppEngine> AppEngine::create() {
    if (s_instance) {
        return nullptr;
    }

    auto engine = std::shared_ptr<AppEngine>(new AppEngine());
    if (!engine->init()) {
        return nullptr;
    }

    s_instance = engine.get();

    // Warm fontmap and gdk-pixbuf loader table on the main thread (neither library guarantees thread-safe init).
    if (auto* fontmap = pango_cairo_font_map_get_default()) {
        if (auto* ctx = pango_font_map_create_context(fontmap)) {
            if (auto* desc = pango_font_description_from_string("Sans 11")) {
                if (auto* font = pango_font_map_load_font(fontmap, ctx, desc)) {
                    g_object_unref(font);
                }
                pango_font_description_free(desc);
            }
            g_object_unref(ctx);
        }
    }

    if (GSList* formats = gdk_pixbuf_get_formats()) {
        g_slist_free(formats);
    }

    return engine;
}

AppEngine::~AppEngine() {
    // Move windows out before destroying so Window::~Window -> unregister_window does not mutate while clearing.
    auto windows_to_close = std::move(m_windows);
    m_windows.clear();
    m_quit_on_last_window = false;
    windows_to_close.clear();

    if (m_wakeup_fd >= 0) {
        close(m_wakeup_fd);
        m_wakeup_fd = -1;
    }

    for (const auto& [wd, fname] : m_inotify_watches) {
        if (wd >= 0 && m_inotify_fd >= 0) {
            inotify_rm_watch(m_inotify_fd, wd);
        }
    }
    m_inotify_watches.clear();

    if (m_inotify_fd >= 0) {
        close(m_inotify_fd);
        m_inotify_fd = -1;
    }

    if (m_session_lock) {
        unlock_session();
    }
    IdleManager::get()->clear_listeners();
    OutputManager::get()->clear();
    WindowManager::get()->clear();
    WorkspaceManager::get()->clear();
    ImageView::clear_cache();
    if (m_session_lock_manager) ext_session_lock_manager_v1_destroy(m_session_lock_manager);
    if (m_cursor_shape_manager) wp_cursor_shape_manager_v1_destroy(m_cursor_shape_manager);
    if (m_pointer_gestures) zwp_pointer_gestures_v1_destroy(m_pointer_gestures);
    if (m_fractional_scale_manager) wp_fractional_scale_manager_v1_destroy(m_fractional_scale_manager);
    if (m_viewporter) wp_viewporter_destroy(m_viewporter);
    if (m_idle_notifier) ext_idle_notifier_v1_destroy(m_idle_notifier);
    if (m_ext_workspace_manager) ext_workspace_manager_v1_destroy(m_ext_workspace_manager);
    if (m_foreign_toplevel_manager) zwlr_foreign_toplevel_manager_v1_destroy(m_foreign_toplevel_manager);
    if (m_active_data_source) {
        wl_data_source_destroy(m_active_data_source);
        m_active_data_source = nullptr;
    }
    clear_selection_offer();
    for (auto& [pending, _] : m_pending_offers) {
        if (pending) wl_data_offer_destroy(pending);
    }
    m_pending_offers.clear();
    if (m_data_device) wl_data_device_destroy(m_data_device);
    if (m_data_device_manager) wl_data_device_manager_destroy(m_data_device_manager);
    if (m_xdg_wm_base) xdg_wm_base_destroy(m_xdg_wm_base);
    if (m_seat) wl_seat_destroy(m_seat);
    if (m_layer_shell) zwlr_layer_shell_v1_destroy(m_layer_shell);
    if (m_shm) wl_shm_destroy(m_shm);
    if (m_compositor) wl_compositor_destroy(m_compositor);
    if (m_registry) wl_registry_destroy(m_registry);
    if (m_display) wl_display_disconnect(m_display);

    if (s_instance == this) {
        s_instance = nullptr;
    }
}

bool AppEngine::init() {
    m_wakeup_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    if (m_wakeup_fd < 0) {
        std::cerr << "[miqutoolkit] Failed to create eventfd for AppEngine." << std::endl;
    }

    m_display = wl_display_connect(nullptr);
    if (!m_display) {
        std::cerr << "[miqutoolkit] Failed to connect to Wayland display." << std::endl;
        return false;
    }

    m_registry = wl_display_get_registry(m_display);
    if (!m_registry) {
        std::cerr << "[miqutoolkit] Failed to get Wayland registry." << std::endl;
        return false;
    }

    wl_registry_add_listener(m_registry, &s_registry_listener, this);
    wl_display_roundtrip(m_display);

    if (!m_compositor || !m_shm || (!m_layer_shell && !m_xdg_wm_base)) {
        std::cerr << "[miqutoolkit] Missing required Wayland globals (compositor, shm, and layer_shell or xdg_wm_base)." << std::endl;
        return false;
    }

    setup_config_watcher();

    return true;
}

struct zwlr_foreign_toplevel_manager_v1* AppEngine::get_foreign_toplevel_manager() {
    if (!m_foreign_toplevel_manager && m_foreign_toplevel_manager_name > 0 && m_registry) {
        m_foreign_toplevel_manager = static_cast<struct zwlr_foreign_toplevel_manager_v1*>(
            wl_registry_bind(m_registry, m_foreign_toplevel_manager_name, &zwlr_foreign_toplevel_manager_v1_interface, std::min(m_foreign_toplevel_manager_version, 3u)));
        WindowManager::get()->init_protocol(m_foreign_toplevel_manager);
        wl_display_roundtrip(m_display);
    }
    return m_foreign_toplevel_manager;
}

struct ext_workspace_manager_v1* AppEngine::get_workspace_manager_protocol() {
    if (!m_ext_workspace_manager && m_ext_workspace_manager_name > 0 && m_registry) {
        m_ext_workspace_manager = static_cast<struct ext_workspace_manager_v1*>(
            wl_registry_bind(m_registry, m_ext_workspace_manager_name, &ext_workspace_manager_v1_interface, 1));
        WorkspaceManager::get()->init_protocol(m_ext_workspace_manager);
        wl_display_roundtrip(m_display);
    }
    return m_ext_workspace_manager;
}

void AppEngine::registry_global(void* data, struct wl_registry* registry, uint32_t name, const char* interface, uint32_t version) {
    auto* self = static_cast<AppEngine*>(data);

    if (std::strcmp(interface, wl_compositor_interface.name) == 0) {
        self->m_compositor = static_cast<struct wl_compositor*>(
            wl_registry_bind(registry, name, &wl_compositor_interface, std::min(version, 6u)));
    } else if (std::strcmp(interface, wl_shm_interface.name) == 0) {
        self->m_shm = static_cast<struct wl_shm*>(
            wl_registry_bind(registry, name, &wl_shm_interface, 1));
    } else if (std::strcmp(interface, xdg_wm_base_interface.name) == 0) {
        self->m_xdg_wm_base = static_cast<struct xdg_wm_base*>(
            wl_registry_bind(registry, name, &xdg_wm_base_interface, std::min(version, 7u)));
        xdg_wm_base_add_listener(self->m_xdg_wm_base, &s_wm_base_listener, self);
    } else if (std::strcmp(interface, zwlr_layer_shell_v1_interface.name) == 0) {
        self->m_layer_shell = static_cast<struct zwlr_layer_shell_v1*>(
            wl_registry_bind(registry, name, &zwlr_layer_shell_v1_interface, std::min(version, 5u)));
    } else if (std::strcmp(interface, zwlr_foreign_toplevel_manager_v1_interface.name) == 0) {
        self->m_foreign_toplevel_manager_name = name;
        self->m_foreign_toplevel_manager_version = version;
    } else if (std::strcmp(interface, ext_workspace_manager_v1_interface.name) == 0) {
        self->m_ext_workspace_manager_name = name;
        self->m_ext_workspace_manager_version = version;
    } else if (std::strcmp(interface, wl_seat_interface.name) == 0) {
        self->m_seat = static_cast<struct wl_seat*>(
            wl_registry_bind(registry, name, &wl_seat_interface, std::min(version, 7u)));
        wl_seat_add_listener(self->m_seat, &s_seat_listener, self);
        self->ensure_data_device();
    } else if (std::strcmp(interface, wl_data_device_manager_interface.name) == 0) {
        self->m_data_device_manager = static_cast<struct wl_data_device_manager*>(
            wl_registry_bind(registry, name, &wl_data_device_manager_interface, std::min(version, 3u)));
        self->ensure_data_device();
    } else if (std::strcmp(interface, ext_idle_notifier_v1_interface.name) == 0) {
        self->m_idle_notifier = static_cast<struct ext_idle_notifier_v1*>(
            wl_registry_bind(registry, name, &ext_idle_notifier_v1_interface, std::min(version, 2u)));
    } else if (std::strcmp(interface, ext_session_lock_manager_v1_interface.name) == 0) {
        self->m_session_lock_manager = static_cast<struct ext_session_lock_manager_v1*>(
            wl_registry_bind(registry, name, &ext_session_lock_manager_v1_interface, 1));
    } else if (std::strcmp(interface, wp_cursor_shape_manager_v1_interface.name) == 0) {
        self->m_cursor_shape_manager = static_cast<struct wp_cursor_shape_manager_v1*>(
            wl_registry_bind(registry, name, &wp_cursor_shape_manager_v1_interface, std::min(version, 2u)));
    } else if (std::strcmp(interface, zwp_pointer_gestures_v1_interface.name) == 0) {
        self->m_pointer_gestures = static_cast<struct zwp_pointer_gestures_v1*>(
            wl_registry_bind(registry, name, &zwp_pointer_gestures_v1_interface, std::min(version, 3u)));
    } else if (std::strcmp(interface, wp_fractional_scale_manager_v1_interface.name) == 0) {
        self->m_fractional_scale_manager = static_cast<struct wp_fractional_scale_manager_v1*>(
            wl_registry_bind(registry, name, &wp_fractional_scale_manager_v1_interface, 1));
    } else if (std::strcmp(interface, wp_viewporter_interface.name) == 0) {
        self->m_viewporter = static_cast<struct wp_viewporter*>(
            wl_registry_bind(registry, name, &wp_viewporter_interface, 1));
    } else if (std::strcmp(interface, wl_output_interface.name) == 0) {
        OutputManager::get()->handle_global(registry, name, interface, version);
    }
}

void AppEngine::registry_global_remove(void* data, struct wl_registry* registry, uint32_t name) {
    OutputManager::get()->handle_global_remove(name);
}

void AppEngine::register_window(std::shared_ptr<Window> win) {
    m_windows.push_back(win);
    if (win && m_seat_capabilities != 0) {
        win->update_seat_capabilities(m_seat_capabilities);
    }
}

void AppEngine::unregister_window(Window* win) {
    if (!win) return;
    auto it = std::find_if(m_windows.begin(), m_windows.end(), [win](const auto& w) { return w.get() == win; });
    if (it != m_windows.end()) {
        m_windows.erase(it);
    }
    if (m_quit_on_last_window && m_windows.empty()) {
        quit(0);
    }
}

void AppEngine::unregister_window(std::shared_ptr<Window> win) {
    unregister_window(win ? win.get() : nullptr);
}

void AppEngine::post(std::function<void()> task) {
    if (!task) return;
    {
        std::lock_guard<std::mutex> lock(m_tasks_mutex);
        m_posted_tasks.push_back(std::move(task));
    }
    if (m_wakeup_fd >= 0) {
        uint64_t val = 1;
        ssize_t s = write(m_wakeup_fd, &val, sizeof(val));
        (void)s;
    }
}

uint64_t AppEngine::post_delayed(int delay_ms, std::function<void()> task) {
    if (!task) return 0;
    uint64_t id = 0;
    {
        std::lock_guard<std::mutex> lock(m_tasks_mutex);
        id = m_next_timer_id++;
        auto trigger = std::chrono::steady_clock::now() + std::chrono::milliseconds(std::max(0, delay_ms));
        m_delayed_tasks.push_back({ id, trigger, std::move(task) });
    }
    if (m_wakeup_fd >= 0) {
        uint64_t val = 1;
        ssize_t s = write(m_wakeup_fd, &val, sizeof(val));
        (void)s;
    }
    return id;
}

void AppEngine::cancel_delayed(uint64_t timer_id) {
    if (timer_id == 0) return;
    {
        std::lock_guard<std::mutex> lock(m_tasks_mutex);
        auto it = std::find_if(m_delayed_tasks.begin(), m_delayed_tasks.end(), [timer_id](const auto& t) { return t.id == timer_id; });
        if (it != m_delayed_tasks.end()) {
            m_delayed_tasks.erase(it);
        }
        if (m_dispatching_delayed) {
            m_cancelled_in_batch = true;
            m_cancelled_ids.push_back(timer_id);
        }
    }
}

uint64_t AppEngine::add_repeating_timer(int interval_ms, std::function<void()> task) {
    if (!task || interval_ms <= 0) return 0;
    uint64_t id = 0;
    {
        std::lock_guard<std::mutex> lock(m_tasks_mutex);
        id = m_next_timer_id++;
        auto trigger = std::chrono::steady_clock::now() + std::chrono::milliseconds(interval_ms);
        m_delayed_tasks.push_back({ id, trigger, std::move(task), interval_ms });
    }
    if (m_wakeup_fd >= 0) {
        uint64_t val = 1;
        ssize_t s = write(m_wakeup_fd, &val, sizeof(val));
        (void)s;
    }
    return id;
}

void AppEngine::request_redraw_all() {
    auto snapshot = m_windows;
    for (auto& win : snapshot) {
        if (win) {
            win->schedule_redraw();
        }
    }
}

int AppEngine::enter_loop() {
    m_running = true;
    int display_fd = wl_display_get_fd(m_display);

    while (m_running && (!m_quit_on_last_window || !m_windows.empty())) {
        while (wl_display_prepare_read(m_display) != 0) {
            if (wl_display_dispatch_pending(m_display) < 0) {
                m_running = false;
                break;
            }
        }
        if (!m_running) break;

        if (wl_display_flush(m_display) < 0 && errno != EAGAIN) {
            wl_display_cancel_read(m_display);
            break;
        }

        struct pollfd pfd[3];
        int nfds = 0;

        pfd[nfds].fd = display_fd;
        pfd[nfds].events = POLLIN;
        pfd[nfds].revents = 0;
        int display_idx = nfds++;

        int wakeup_idx = -1;
        if (m_wakeup_fd >= 0) {
            pfd[nfds].fd = m_wakeup_fd;
            pfd[nfds].events = POLLIN;
            pfd[nfds].revents = 0;
            wakeup_idx = nfds++;
        }

        int inotify_idx = -1;
        if (m_inotify_fd >= 0) {
            pfd[nfds].fd = m_inotify_fd;
            pfd[nfds].events = POLLIN;
            pfd[nfds].revents = 0;
            inotify_idx = nfds++;
        }

        int timeout_ms = -1;
        auto now = std::chrono::steady_clock::now();
        {
            std::lock_guard<std::mutex> lock(m_tasks_mutex);
            if (!m_delayed_tasks.empty()) {
                auto earliest = m_delayed_tasks.front().trigger_time;
                for (const auto& t : m_delayed_tasks) {
                    if (t.trigger_time < earliest) earliest = t.trigger_time;
                }
                auto diff = std::chrono::duration_cast<std::chrono::milliseconds>(earliest - now).count();
                timeout_ms = static_cast<int>(std::clamp<int64_t>(diff, 0, INT_MAX));
            }
        }

        int ret = poll(pfd, nfds, timeout_ms);

        if (ret < 0) {
            if (errno == EINTR) {
                wl_display_cancel_read(m_display);
                continue;
            }
            wl_display_cancel_read(m_display);
            break;
        }

        if (pfd[display_idx].revents & (POLLERR | POLLHUP)) {
            wl_display_cancel_read(m_display);
            break;
        }

        if (pfd[display_idx].revents & POLLIN) {
            if (wl_display_read_events(m_display) < 0) {
                break;
            }
        } else {
            wl_display_cancel_read(m_display);
        }

        if (wl_display_dispatch_pending(m_display) < 0) {
            break;
        }

        if (wl_display_get_error(m_display) != 0) {
            break;
        }

        if (wakeup_idx >= 0 && (pfd[wakeup_idx].revents & POLLIN)) {
            uint64_t val = 0;
            ssize_t s = read(m_wakeup_fd, &val, sizeof(val));
            (void)s;

            std::vector<std::function<void()>> tasks_to_run;
            {
                std::lock_guard<std::mutex> lock(m_tasks_mutex);
                tasks_to_run.swap(m_posted_tasks);
            }
            for (auto& t : tasks_to_run) {
                if (t) t();
            }
        }

        struct ExpiredEntry {
            uint64_t id;
            bool repeating;
            std::function<void()> task;
        };
        std::vector<ExpiredEntry> expired_tasks;
        now = std::chrono::steady_clock::now();
        {
            std::lock_guard<std::mutex> lock(m_tasks_mutex);
            auto it = m_delayed_tasks.begin();
            while (it != m_delayed_tasks.end()) {
                if (now >= it->trigger_time) {
                    if (it->task) expired_tasks.push_back({it->id, it->interval_ms > 0, it->task});
                    if (it->interval_ms > 0) {
                        it->trigger_time = now + std::chrono::milliseconds(it->interval_ms);
                        ++it;
                    } else {
                        it = m_delayed_tasks.erase(it);
                    }
                } else {
                    ++it;
                }
            }
        }
        m_dispatching_delayed = true;
        for (auto& entry : expired_tasks) {
            if (entry.repeating) {
                bool still_active = false;
                {
                    std::lock_guard<std::mutex> lock(m_tasks_mutex);
                    still_active = std::any_of(m_delayed_tasks.begin(), m_delayed_tasks.end(),
                                               [id = entry.id](const auto& t) { return t.id == id; });
                }
                if (!still_active) continue;
            } else if (m_cancelled_in_batch) {
                std::lock_guard<std::mutex> lock(m_tasks_mutex);
                bool cancelled = std::find(m_cancelled_ids.begin(), m_cancelled_ids.end(), entry.id) != m_cancelled_ids.end();
                if (cancelled) continue;
            }
            entry.task();
        }
        {
            std::lock_guard<std::mutex> lock(m_tasks_mutex);
            m_dispatching_delayed = false;
            m_cancelled_ids.clear();
            m_cancelled_in_batch = false;
        }

        if (inotify_idx >= 0 && (pfd[inotify_idx].revents & POLLIN)) {
            handle_inotify_events();
        }
    }

    if (wl_display_get_error(m_display) != 0) {
        std::cerr << "[miqutoolkit] Wayland display disconnected or encountered fatal error." << std::endl;
        if (m_exit_code == 0) m_exit_code = 1;
    }

    return m_exit_code;
}

bool AppEngine::lock_session(std::function<void(bool success)> on_locked) {
    if (!m_session_lock_manager) {
        std::cerr << "[miqutoolkit] Compositor does not support ext-session-lock-v1" << std::endl;
        return false;
    }
    if (m_session_lock) {
        if (on_locked) on_locked(true);
        return true;
    }

    m_on_locked_cb = std::move(on_locked);
    m_session_lock = ext_session_lock_manager_v1_lock(m_session_lock_manager);
    if (!m_session_lock) {
        std::cerr << "[miqutoolkit] Failed to create ext_session_lock_v1" << std::endl;
        return false;
    }

    ext_session_lock_v1_add_listener(m_session_lock, &s_session_lock_listener, this);
    wl_display_flush(m_display);
    return true;
}

void AppEngine::unlock_session() {
    if (m_session_lock) {
        ext_session_lock_v1_unlock_and_destroy(m_session_lock);
        m_session_lock = nullptr;
        if (m_display) {
            wl_display_roundtrip(m_display);
        }
    }
}

void AppEngine::quit(int exit_code) {
    m_exit_code = exit_code;
    m_running = false;
    if (m_wakeup_fd >= 0) {
        uint64_t val = 1;
        ssize_t s = write(m_wakeup_fd, &val, sizeof(val));
        (void)s;
    }
}

void AppEngine::setup_config_watcher() {
    if (m_inotify_fd < 0) {
        m_inotify_fd = inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
        if (m_inotify_fd < 0) {
            std::cerr << "[miqutoolkit] Failed to create inotify instance for config watcher: " << strerror(errno) << std::endl;
            return;
        }
    }

    // Clean up existing watches
    for (const auto& [wd, fname] : m_inotify_watches) {
        if (wd >= 0) {
            inotify_rm_watch(m_inotify_fd, wd);
        }
    }
    m_inotify_watches.clear();

    namespace fs = std::filesystem;
    auto config = Config::get();
    std::vector<std::string> files_to_watch = config->get_loaded_files();

    std::string user_cfg_dir = FsUtils::get_user_config_dir("miqutoolkit");
    if (!user_cfg_dir.empty()) {
        std::string def_file = user_cfg_dir + "/miqutoolkit.conf";
        if (std::find(files_to_watch.begin(), files_to_watch.end(), def_file) == files_to_watch.end()) {
            files_to_watch.push_back(def_file);
        }
    }

    std::map<std::string, std::vector<std::string>> dir_to_files;
    std::error_code fs_ec;
    for (const auto& fpath : files_to_watch) {
        fs::path p(fpath);
        fs::path pdir = p.parent_path();
        std::string fname = p.filename().string();
        if (fs::exists(pdir, fs_ec)) {
            dir_to_files[pdir.string()].push_back(fname);
            // Also watch grandparent directory for symlink swaps (e.g. current -> scheme)
            if (pdir.has_parent_path() && fs::exists(pdir.parent_path(), fs_ec)) {
                dir_to_files[pdir.parent_path().string()].push_back(pdir.filename().string());
            }
        } else if (pdir.has_parent_path() && fs::exists(pdir.parent_path(), fs_ec)) {
            // If parent doesn't exist yet, watch grandparent for parent directory creation
            dir_to_files[pdir.parent_path().string()].push_back(pdir.filename().string());
        }
    }

    for (const auto& [dir_path, fnames] : dir_to_files) {
        int wd = inotify_add_watch(m_inotify_fd, dir_path.c_str(), IN_CLOSE_WRITE | IN_MOVED_TO | IN_CREATE | IN_DELETE);
        if (wd >= 0) {
            for (const auto& fn : fnames) {
                m_inotify_watches.emplace_back(wd, fn);
            }
        }
    }
}

void AppEngine::handle_inotify_events() {
    alignas(struct inotify_event) char buffer[4096];
    bool should_reload = false;

    while (true) {
        ssize_t len = read(m_inotify_fd, buffer, sizeof(buffer));
        if (len < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (len == 0) break;

        for (char* ptr = buffer; ptr < buffer + len; ) {
            auto* event = reinterpret_cast<const struct inotify_event*>(ptr);
            if (event->mask & IN_IGNORED) {
                m_inotify_watches.erase(
                    std::remove_if(m_inotify_watches.begin(), m_inotify_watches.end(),
                                   [wd = event->wd](const auto& entry) { return entry.first == wd; }),
                    m_inotify_watches.end());
                ptr += sizeof(struct inotify_event) + event->len;
                continue;
            }
            if (event->len > 0 && (event->mask & (IN_CLOSE_WRITE | IN_MOVED_TO | IN_CREATE | IN_DELETE))) {
                std::string ev_name(event->name);
                for (const auto& [wd, fname] : m_inotify_watches) {
                    if (wd == event->wd && fname == ev_name) {
                        should_reload = true;
                        break;
                    }
                }
            }
            ptr += sizeof(struct inotify_event) + event->len;
        }
    }

    if (should_reload) {
        Config::get()->init_toolkit_defaults();
        setup_config_watcher();

        auto windows_copy = m_windows;
        for (auto& win : windows_copy) {
            if (win) {
                win->refresh_theme();
            }
        }

        auto listeners_copy = m_theme_change_listeners;
        for (auto& listener : listeners_copy) {
            if (listener) listener();
        }
    }
}

void AppEngine::ensure_data_device() {
    if (m_data_device || !m_data_device_manager || !m_seat) return;
    m_data_device = wl_data_device_manager_get_data_device(m_data_device_manager, m_seat);
    if (m_data_device) {
        wl_data_device_add_listener(m_data_device, &s_data_device_listener, this);
    }
}

void AppEngine::clear_selection_offer() {
    if (m_selection_offer) {
        wl_data_offer_destroy(m_selection_offer);
        m_selection_offer = nullptr;
    }
    m_selection_mimes.clear();
}

bool AppEngine::set_clipboard(const std::string& data, const std::string& mime_type) {
    ensure_data_device();
    if (!m_data_device_manager || !m_data_device || !m_display) return false;

    struct wl_data_source* source = wl_data_device_manager_create_data_source(m_data_device_manager);
    if (!source) return false;

    struct wl_data_source* old_source = m_active_data_source;

    m_owned_clip_data = data;
    m_owned_clip_mime = mime_type.empty() ? "text/plain;charset=utf-8" : mime_type;

    wl_data_source_add_listener(source, &s_data_source_listener, this);
    wl_data_source_offer(source, m_owned_clip_mime.c_str());
    if (m_owned_clip_mime == "text/plain;charset=utf-8") {
        wl_data_source_offer(source, "text/plain");
        wl_data_source_offer(source, "UTF8_STRING");
    }

    m_active_data_source = source;
    // Replace selection before destroying old_source so we never emit a transient
    // NULL selection clear (which races with clipboard managers like miquclip).
    wl_data_device_set_selection(m_data_device, source, Window::get_last_global_input_serial());
    if (old_source) {
        wl_data_source_destroy(old_source);
    }
    wl_display_flush(m_display);
    return true;
}

std::string AppEngine::get_clipboard_text() {
    if (m_active_data_source &&
        (m_owned_clip_mime.rfind("text/", 0) == 0 || m_owned_clip_mime == "UTF8_STRING")) {
        return m_owned_clip_data;
    }
    if (!m_selection_offer || !m_display) return "";

    std::string chosen_mime;
    for (const char* pref : {"text/plain;charset=utf-8", "UTF8_STRING", "text/plain"}) {
        if (std::find(m_selection_mimes.begin(), m_selection_mimes.end(), pref) != m_selection_mimes.end()) {
            chosen_mime = pref;
            break;
        }
    }
    if (chosen_mime.empty()) return "";

    int pipefd[2];
    if (pipe2(pipefd, O_CLOEXEC) != 0) return "";

    wl_data_offer_receive(m_selection_offer, chosen_mime.c_str(), pipefd[1]);
    close(pipefd[1]);
    wl_display_flush(m_display);

    constexpr size_t kMaxClipboardBytes = 16u * 1024u * 1024u;
    std::string result;
    char buf[4096];
    struct pollfd pfd{pipefd[0], POLLIN, 0};
    while (result.size() < kMaxClipboardBytes) {
        int ret = poll(&pfd, 1, 500);
        if (ret < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (ret == 0) break;
        if (pfd.revents & (POLLIN | POLLHUP)) {
            ssize_t n = read(pipefd[0], buf, sizeof(buf));
            if (n > 0) {
                size_t to_append = std::min(static_cast<size_t>(n), kMaxClipboardBytes - result.size());
                result.append(buf, to_append);
            } else if (n < 0 && errno == EINTR) {
                continue;
            } else {
                break;
            }
        } else {
            break;
        }
    }
    close(pipefd[0]);
    return result;
}

} // namespace miqu
