#include "miqutoolkit/core/window.hpp"
#include <cstdio>
#include "miqutoolkit/view/popup_window.hpp"
#include "miqutoolkit/view/tooltip_manager.hpp"
#include "miqutoolkit/view/view_group.hpp"
#include "miqutoolkit/view/scroll_view.hpp"
#include "miqutoolkit/core/app_engine.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/system/window_manager.hpp"
#include "xdg-shell-client-protocol.h"
#include "wlr-layer-shell-unstable-v1-client-protocol.h"
#include "ext-session-lock-v1-client-protocol.h"
#include "cursor-shape-v1-client-protocol.h"
#include "pointer-gestures-unstable-v1-client-protocol.h"
#include "fractional-scale-v1-client-protocol.h"
#include "viewporter-client-protocol.h"
#include <wayland-cursor.h>
#include <cmath>
#include <sys/mman.h>
#include <unistd.h>
#include <fcntl.h>
#include <cstring>
#include <iostream>
#include <algorithm>

namespace miqu {

uint32_t Window::s_last_global_input_serial = 0;
uint32_t Window::s_last_grab_serial = 0;
struct wl_surface* Window::s_last_grab_surface = nullptr;
bool Window::s_pointer_button_down = false;
bool Window::s_touch_down = false;

const struct wl_surface_listener Window::s_surface_listener = {
    .enter = [](void*, struct wl_surface*, struct wl_output*) {},
    .leave = [](void*, struct wl_surface*, struct wl_output*) {},
    .preferred_buffer_scale = [](void* data, struct wl_surface*, int32_t factor) {
        auto* self = static_cast<Window*>(data);
        if (!self->m_fractional_scale && factor > 0) {
            self->update_scale(static_cast<double>(factor));
        }
    },
    .preferred_buffer_transform = [](void*, struct wl_surface*, uint32_t) {},
};

const struct wp_fractional_scale_v1_listener Window::s_fractional_scale_listener = {
    .preferred_scale = [](void* data, struct wp_fractional_scale_v1*, uint32_t scale) {
        auto* self = static_cast<Window*>(data);
        if (scale > 0) {
            self->update_scale(static_cast<double>(scale) / 120.0);
        }
    },
};

void Window::update_scale(double new_scale) {
    double clamped = std::max(0.5, new_scale);
    if (std::abs(clamped - m_scale) < 1e-4) return;
    m_scale = clamped;
    if (m_shm_pool && m_width > 0 && m_height > 0) {
        m_shm_pool->resize(m_width, m_height, m_scale);
    }
    if (m_configured) {
        schedule_redraw();
    }
}

const struct ext_session_lock_surface_v1_listener Window::s_lock_surface_listener = {
    .configure = [](void* data, struct ext_session_lock_surface_v1* surface, uint32_t serial, uint32_t width, uint32_t height) {
        auto* self = static_cast<Window*>(data);
        ext_session_lock_surface_v1_ack_configure(surface, serial);

        if (width > 0 && height > 0) {
            self->m_width = width;
            self->m_height = height;
        }

        if (!self->m_shm_pool) {
            self->m_shm_pool = std::make_unique<ShmPool>(AppEngine::instance()->get_shm(), self->m_width, self->m_height, self->m_scale);
        } else {
            self->m_shm_pool->resize(self->m_width, self->m_height, self->m_scale);
        }

        self->m_configured = true;
        self->schedule_redraw();
    }
};

const struct xdg_surface_listener Window::s_xdg_surface_listener = {
    .configure = [](void* data, struct xdg_surface* surface, uint32_t serial) {
        auto* self = static_cast<Window*>(data);
        xdg_surface_ack_configure(surface, serial);

        if (!self->m_shm_pool) {
            self->m_shm_pool = std::make_unique<ShmPool>(AppEngine::instance()->get_shm(), self->m_width, self->m_height, self->m_scale);
        } else {
            self->m_shm_pool->resize(self->m_width, self->m_height, self->m_scale);
        }

        self->m_configured = true;
        self->schedule_redraw();
    }
};

const struct xdg_toplevel_listener Window::s_xdg_toplevel_listener = {
    .configure = [](void* data, struct xdg_toplevel*, int32_t width, int32_t height, struct wl_array*) {
        auto* self = static_cast<Window*>(data);
        if (width > 0 && height > 0) {
            self->m_width = width;
            self->m_height = height;
        }
    },
    .close = [](void* data, struct xdg_toplevel*) {
        auto* self = static_cast<Window*>(data);
        auto keep_alive = self->shared_from_this();
        if (self->m_on_close) {
            auto cb = self->m_on_close;
            cb();
        }
        self->close();
    },
    .configure_bounds = [](void*, struct xdg_toplevel*, int32_t, int32_t) {},
    .wm_capabilities = [](void*, struct xdg_toplevel*, struct wl_array*) {}
};

const struct xdg_popup_listener Window::s_xdg_popup_listener = {
    .configure = [](void* data, struct xdg_popup*, int32_t /*x*/, int32_t /*y*/, int32_t width, int32_t height) {
        auto* self = static_cast<Window*>(data);
        if (width > 0 && height > 0) {
            self->m_width = width;
            self->m_height = height;
        }
    },
    .popup_done = [](void* data, struct xdg_popup*) {
        auto* self = static_cast<Window*>(data);
        auto keep_alive = self->shared_from_this();
        if (self->m_on_close) {
            auto cb = self->m_on_close;
            cb();
        }
        self->close();
    },
    .repositioned = [](void*, struct xdg_popup*, uint32_t) {}
};

const struct zwlr_layer_surface_v1_listener Window::s_layer_surface_listener = {
    .configure = [](void* data, struct zwlr_layer_surface_v1* surface, uint32_t serial, uint32_t w, uint32_t h) {
        auto* self = static_cast<Window*>(data);
        zwlr_layer_surface_v1_ack_configure(surface, serial);

        if (w > 0 && h > 0) {
            self->m_width = w;
            self->m_height = h;
        }

        if (!self->m_shm_pool) {
            auto* eng = AppEngine::instance();
            if (!eng || !eng->get_shm()) return;
            self->m_shm_pool = std::make_unique<ShmPool>(eng->get_shm(), self->m_width, self->m_height, self->m_scale);
        } else {
            self->m_shm_pool->resize(self->m_width, self->m_height, self->m_scale);
        }

        self->m_configured = true;
        self->schedule_redraw();
    },
    .closed = [](void* data, struct zwlr_layer_surface_v1* surface) {
        auto* self = static_cast<Window*>(data);
        auto keep_alive = self->shared_from_this();
        if (self->m_on_close) {
            auto cb = self->m_on_close;
            cb();
        }
        self->close();
    }
};

void Window::update_seat_capabilities(uint32_t caps) {
    auto* engine = AppEngine::instance();
    if (!engine || !engine->get_seat()) return;
    struct wl_seat* seat = engine->get_seat();

    if ((caps & WL_SEAT_CAPABILITY_POINTER) && !m_pointer) {
        m_pointer = wl_seat_get_pointer(seat);
        wl_pointer_add_listener(m_pointer, &s_pointer_listener, this);
        if (auto* pg = engine->get_pointer_gestures()) {
            m_pinch_gesture = zwp_pointer_gestures_v1_get_pinch_gesture(pg, m_pointer);
            if (m_pinch_gesture) {
                zwp_pointer_gesture_pinch_v1_add_listener(m_pinch_gesture, &s_pinch_listener, this);
            }
        }
    } else if (!(caps & WL_SEAT_CAPABILITY_POINTER) && m_pointer) {
        if (m_pinch_gesture) {
            zwp_pointer_gesture_pinch_v1_destroy(m_pinch_gesture);
            m_pinch_gesture = nullptr;
        }
        wl_pointer_destroy(m_pointer);
        m_pointer = nullptr;
    }

    if ((caps & WL_SEAT_CAPABILITY_KEYBOARD) && !m_keyboard) {
        m_keyboard = wl_seat_get_keyboard(seat);
        wl_keyboard_add_listener(m_keyboard, &s_keyboard_listener, this);
    } else if (!(caps & WL_SEAT_CAPABILITY_KEYBOARD) && m_keyboard) {
        wl_keyboard_destroy(m_keyboard);
        m_keyboard = nullptr;
    }

    if ((caps & WL_SEAT_CAPABILITY_TOUCH) && !m_touch) {
        m_touch = wl_seat_get_touch(seat);
        wl_touch_add_listener(m_touch, &s_touch_listener, this);
    } else if (!(caps & WL_SEAT_CAPABILITY_TOUCH) && m_touch) {
        wl_touch_destroy(m_touch);
        m_touch = nullptr;
    }
}

const struct wl_pointer_listener Window::s_pointer_listener = {
    .enter = [](void* data, struct wl_pointer*, uint32_t serial, struct wl_surface* surface, wl_fixed_t sx, wl_fixed_t sy) {
        auto* self = static_cast<Window*>(data);
        if (!self || surface != self->m_surface) return;
        self->m_pointer_inside = true;
        self->m_pointer_enter_serial = serial;
        self->m_last_x = wl_fixed_to_double(sx);
        self->m_last_y = wl_fixed_to_double(sy);
        self->update_cursor(serial);
        TooltipManager::get()->on_pointer_motion(self, self->m_last_x, self->m_last_y);
        if (!self->m_popup_stack.empty()) {
            auto stack = self->m_popup_stack;
            int hit = -1;
            for (int i = static_cast<int>(stack.size()) - 1; i >= 0; --i) {
                if (stack[i].bounds.contains(self->m_last_x, self->m_last_y)) {
                    hit = i;
                    break;
                }
            }
            for (int i = static_cast<int>(stack.size()) - 1; i >= 0; --i) {
                if (!stack[i].view) continue;
                if (i == hit) {
                    stack[i].view->on_mouse_move(self->m_last_x, self->m_last_y, stack[i].bounds);
                } else {
                    stack[i].view->on_mouse_move(-999, -999, stack[i].bounds);
                }
            }
            self->schedule_redraw();
        } else if (self->m_root_view) {
            self->m_root_view->on_mouse_move(self->m_last_x, self->m_last_y, self->m_allocated_content_bounds);
            self->schedule_redraw();
        }
    },
    .leave = [](void* data, struct wl_pointer*, uint32_t, struct wl_surface* surface) {
        auto* self = static_cast<Window*>(data);
        if (!self || surface != self->m_surface) return;
        self->m_pointer_inside = false;
        TooltipManager::get()->on_pointer_leave(self);
        if (self->m_root_view) {
            self->m_root_view->on_mouse_move(-999, -999, self->m_allocated_content_bounds);
            self->schedule_redraw();
        }
    },
    .motion = [](void* data, struct wl_pointer*, uint32_t, wl_fixed_t sx, wl_fixed_t sy) {
        auto* self = static_cast<Window*>(data);
        if (!self || !self->m_pointer_inside) return;
        self->m_last_x = wl_fixed_to_double(sx);
        self->m_last_y = wl_fixed_to_double(sy);
        TooltipManager::get()->on_pointer_motion(self, self->m_last_x, self->m_last_y);
        if (!self->m_popup_stack.empty()) {
            auto stack = self->m_popup_stack;
            int hit = -1;
            for (int i = static_cast<int>(stack.size()) - 1; i >= 0; --i) {
                if (stack[i].bounds.contains(self->m_last_x, self->m_last_y)) {
                    hit = i;
                    break;
                }
            }
            bool redraw = false;
            for (int i = static_cast<int>(stack.size()) - 1; i >= 0; --i) {
                if (!stack[i].view) continue;
                if (i == hit) {
                    if (stack[i].view->on_mouse_move(self->m_last_x, self->m_last_y, stack[i].bounds)) {
                        redraw = true;
                    }
                } else {
                    if (stack[i].view->on_mouse_move(-999, -999, stack[i].bounds)) {
                        redraw = true;
                    }
                }
            }
            if (redraw) {
                self->schedule_redraw();
            }
            return;
        }
        if (self->m_root_view) {
            if (self->m_root_view->on_mouse_move(self->m_last_x, self->m_last_y, self->m_allocated_content_bounds)) {
                self->schedule_redraw();
            }
            auto hit = self->m_root_view->find_view_at(static_cast<int>(self->m_last_x), static_cast<int>(self->m_last_y));
            PointerShape desired = hit ? hit->get_cursor_shape(static_cast<int>(self->m_last_x), static_cast<int>(self->m_last_y)) : PointerShape::Default;
            if (desired != self->m_pointer_shape) {
                self->m_pointer_shape = desired;
                self->update_cursor(self->m_pointer_enter_serial);
            }
        }
    },
    .button = [](void* data, struct wl_pointer*, uint32_t serial, uint32_t, uint32_t button, uint32_t state) {
        auto* self = static_cast<Window*>(data);
        if (!self) return;
        self->m_last_input_serial = serial;
        Window::s_last_global_input_serial = serial;
        bool pressed = (state == WL_POINTER_BUTTON_STATE_PRESSED);
        Window::s_pointer_button_down = pressed;
        if (pressed) {
            Window::s_last_grab_serial = serial;
            Window::s_last_grab_surface = self->m_surface;
        }
        if (pressed && !self->m_pointer_inside) return;
        auto keep_alive = self->shared_from_this();
        TooltipManager::get()->on_pointer_button(self);
        MouseButton mb = MouseButton::Left;
        if (button == 0x111) mb = MouseButton::Right;
        else if (button == 0x112) mb = MouseButton::Middle;
        else if (button == 0x113 || button == 0x116) mb = MouseButton::Back;
        else if (button == 0x114 || button == 0x115) mb = MouseButton::Forward;

        if (!self->m_popup_stack.empty()) {
            auto stack = self->m_popup_stack;
            int hit = -1;
            for (int i = static_cast<int>(stack.size()) - 1; i >= 0; --i) {
                if (stack[i].bounds.contains(self->m_last_x, self->m_last_y)) {
                    hit = i;
                    break;
                }
            }
            if (pressed && hit < 0) {
                bool allow_dismiss = true;
                for (const auto& entry : stack) {
                    if (entry.popup && !entry.popup->is_dismiss_on_outside_click()) {
                        allow_dismiss = false;
                        break;
                    }
                }
                if (allow_dismiss) {
                    self->dismiss_popup();
                    return;
                }
            }
            int target = (hit >= 0) ? hit : static_cast<int>(stack.size()) - 1;
            if (stack[target].view &&
                stack[target].view->on_mouse_button(self->m_last_x, self->m_last_y, mb, pressed, stack[target].bounds)) {
                self->schedule_redraw();
            }
            return;
        }

        if (pressed && self->m_role != WindowRole::Popup && PopupWindow::dismiss_active_on_outside_click(self)) {
            return;
        }

        if (pressed && self->m_role != WindowRole::Popup && self->m_close_on_click_outside && !self->m_allocated_content_bounds.contains(self->m_last_x, self->m_last_y)) {
            if (self->m_on_close) self->m_on_close();
            self->close();
            return;
        }

        View* prev_focused = self->m_focused_view;

        bool handled = false;
        if (self->m_root_view) {
            handled = self->m_root_view->on_mouse_button(self->m_last_x, self->m_last_y, mb, pressed, self->m_allocated_content_bounds);
            if (handled) {
                self->schedule_redraw();
            }
        }

        if (!handled && pressed && mb == MouseButton::Right) {
            if (self->m_on_context_click) {
                self->m_on_context_click(static_cast<int>(self->m_last_x), static_cast<int>(self->m_last_y));
                self->schedule_redraw();
            }
        }

        if (pressed && mb == MouseButton::Left && prev_focused && self->m_focused_view == prev_focused) {
            if (self->m_role != WindowRole::SessionLock && !prev_focused->contains_point(self->m_last_x, self->m_last_y)) {
                self->clear_focus();
            }
        }
    },
    .axis = [](void* data, struct wl_pointer*, uint32_t, uint32_t axis, wl_fixed_t value) {
        auto* self = static_cast<Window*>(data);
        if (!self || !self->m_pointer_inside) return;
        if (axis == WL_POINTER_AXIS_VERTICAL_SCROLL) {
            self->m_pending_axis_dy += wl_fixed_to_double(value);
            self->m_has_pending_axis = true;
        } else if (axis == WL_POINTER_AXIS_HORIZONTAL_SCROLL) {
            self->m_pending_axis_dx += wl_fixed_to_double(value);
            self->m_has_pending_axis = true;
        }
    },
    .frame = [](void* data, struct wl_pointer*) {
        auto* self = static_cast<Window*>(data);
        if (!self) return;

        bool needs_redraw = false;
        uint32_t source = self->m_last_axis_source;

        if (self->m_has_pending_axis) {
            double dx = self->m_pending_axis_dx;
            double dy = self->m_pending_axis_dy;
            self->m_pending_axis_dx = 0.0;
            self->m_pending_axis_dy = 0.0;
            self->m_has_pending_axis = false;

            if (self->m_pointer_inside) {
                if (!self->m_popup_stack.empty()) {
                    auto target = self->m_popup_stack.back().view;
                    for (int i = static_cast<int>(self->m_popup_stack.size()) - 1; i >= 0; --i) {
                        if (self->m_popup_stack[i].bounds.contains(self->m_last_x, self->m_last_y)) {
                            target = self->m_popup_stack[i].view;
                            break;
                        }
                    }
                    if (target && target->on_scroll_2d(dx, dy, source)) {
                        needs_redraw = true;
                    }
                } else if (self->m_root_view) {
                    if (self->m_root_view->on_scroll_2d(dx, dy, source)) {
                        needs_redraw = true;
                    }
                }
            }
        }

        if (self->m_has_pending_axis_stop) {
            self->m_has_pending_axis_stop = false;
            // Reset to 0 (unknown) after each scroll burst ends so the next burst
            // is not misclassified if axis_source fires late or is missing.
            self->m_last_axis_source = 0;

            if (!self->m_popup_stack.empty()) {
                auto target = self->m_popup_stack.back().view;
                for (int i = static_cast<int>(self->m_popup_stack.size()) - 1; i >= 0; --i) {
                    if (self->m_popup_stack[i].bounds.contains(self->m_last_x, self->m_last_y)) {
                        target = self->m_popup_stack[i].view;
                        break;
                    }
                }
                if (target && target->on_scroll_stop(source)) {
                    needs_redraw = true;
                }
            } else if (self->m_root_view) {
                if (self->m_root_view->on_scroll_stop(source)) {
                    needs_redraw = true;
                }
            }
        }

        if (needs_redraw) {
            self->schedule_redraw();
        }
    },
    .axis_source = [](void* data, struct wl_pointer*, uint32_t axis_source) {
        auto* self = static_cast<Window*>(data);
        if (self) self->m_last_axis_source = axis_source;
    },
    .axis_stop = [](void* data, struct wl_pointer*, uint32_t, uint32_t axis) {
        auto* self = static_cast<Window*>(data);
        if (!self) return;
        if (axis == WL_POINTER_AXIS_VERTICAL_SCROLL || axis == WL_POINTER_AXIS_HORIZONTAL_SCROLL) {
            self->m_has_pending_axis_stop = true;
        }
    },
    .axis_discrete = [](void*, struct wl_pointer*, uint32_t, int32_t) {},
    .axis_value120 = [](void*, struct wl_pointer*, uint32_t, int32_t) {},
    .axis_relative_direction = [](void*, struct wl_pointer*, uint32_t, uint32_t) {},
#ifdef WL_POINTER_WARP_SINCE_VERSION
    .warp = [](void*, struct wl_pointer*, wl_fixed_t, wl_fixed_t) {},
#endif
};

const struct zwp_pointer_gesture_pinch_v1_listener Window::s_pinch_listener = {
    .begin = [](void* data, struct zwp_pointer_gesture_pinch_v1*, uint32_t, uint32_t,
                struct wl_surface* surface, uint32_t fingers) {
        auto* self = static_cast<Window*>(data);
        if (!self || !self->m_pointer_inside || surface != self->m_surface) return;
        if (self->m_root_view &&
            self->m_root_view->on_pinch_begin(static_cast<int>(self->m_last_x),
                                              static_cast<int>(self->m_last_y), fingers)) {
            self->schedule_redraw();
        }
    },
    .update = [](void* data, struct zwp_pointer_gesture_pinch_v1*, uint32_t,
                 wl_fixed_t dx, wl_fixed_t dy, wl_fixed_t scale, wl_fixed_t) {
        auto* self = static_cast<Window*>(data);
        if (!self || !self->m_pointer_inside) return;
        if (self->m_root_view &&
            self->m_root_view->on_pinch_update(static_cast<int>(self->m_last_x),
                                               static_cast<int>(self->m_last_y),
                                               wl_fixed_to_double(scale),
                                               wl_fixed_to_double(dx),
                                               wl_fixed_to_double(dy))) {
            self->schedule_redraw();
        }
    },
    .end = [](void* data, struct zwp_pointer_gesture_pinch_v1*, uint32_t, uint32_t, int32_t cancelled) {
        auto* self = static_cast<Window*>(data);
        if (!self) return;
        if (self->m_root_view && self->m_root_view->on_pinch_end(cancelled != 0)) {
            self->schedule_redraw();
        }
    },
};

const struct wl_keyboard_listener Window::s_keyboard_listener = {
    .keymap = [](void* data, struct wl_keyboard*, uint32_t format, int32_t fd, uint32_t size) {
        auto* self = static_cast<Window*>(data);
        if (format != WL_KEYBOARD_KEYMAP_FORMAT_XKB_V1) {
            ::close(fd);
            return;
        }

        char* map_shm = static_cast<char*>(mmap(nullptr, size, PROT_READ, MAP_SHARED, fd, 0));
        if (map_shm == MAP_FAILED) {
            ::close(fd);
            return;
        }

        if (!self->m_xkb_ctx) {
            self->m_xkb_ctx = xkb_context_new(XKB_CONTEXT_NO_FLAGS);
        }

        if (self->m_xkb_keymap) xkb_keymap_unref(self->m_xkb_keymap);
        self->m_xkb_keymap = xkb_keymap_new_from_string(
            self->m_xkb_ctx,
            map_shm,
            XKB_KEYMAP_FORMAT_TEXT_V1,
            XKB_KEYMAP_COMPILE_NO_FLAGS
        );

        munmap(map_shm, size);
        ::close(fd);

        if (self->m_xkb_state) {
            xkb_state_unref(self->m_xkb_state);
            self->m_xkb_state = nullptr;
        }
        if (self->m_xkb_keymap) {
            self->m_xkb_state = xkb_state_new(self->m_xkb_keymap);
        }
    },
    .enter = [](void* data, struct wl_keyboard*, uint32_t, struct wl_surface* surface, struct wl_array*) {
        auto* self = static_cast<Window*>(data);
        if (!self || surface != self->m_surface) return;
        self->m_has_keyboard_focus = true;
        if (self->m_on_keyboard_enter) {
            self->m_on_keyboard_enter();
        }
        self->schedule_redraw();
    },
    .leave = [](void* data, struct wl_keyboard*, uint32_t, struct wl_surface* surface) {
        auto* self = static_cast<Window*>(data);
        if (!self || (surface && surface != self->m_surface)) return;
        self->stop_key_repeat();
        auto keep_alive = self->shared_from_this();
        if (self->m_has_keyboard_focus) {
            self->m_has_keyboard_focus = false;
            if (self->m_on_keyboard_leave) {
                self->m_on_keyboard_leave();
            }
            if (self->m_role != WindowRole::Popup && self->m_close_on_click_outside) {
                if (self->m_on_close) self->m_on_close();
                self->close();
            }
        }
    },
    .key = [](void* data, struct wl_keyboard*, uint32_t serial, uint32_t, uint32_t key, uint32_t state) {
        auto* self = static_cast<Window*>(data);
        if (!self || !self->m_has_keyboard_focus) return;
        self->m_last_input_serial = serial;
        Window::s_last_global_input_serial = serial;
        auto keep_alive = self->shared_from_this();
        uint32_t keycode = key + 8;
        bool pressed = (state == WL_KEYBOARD_KEY_STATE_PRESSED);
        self->handle_key_event(keycode, pressed);
    },
    .modifiers = [](void* data, struct wl_keyboard*, uint32_t serial, uint32_t mods_depressed, uint32_t mods_latched, uint32_t mods_locked, uint32_t group) {
        auto* self = static_cast<Window*>(data);
        if (self->m_xkb_state) {
            xkb_state_update_mask(self->m_xkb_state, mods_depressed, mods_latched, mods_locked, 0, 0, group);
            self->m_modifiers = 0;
            if (xkb_state_mod_name_is_active(self->m_xkb_state, XKB_MOD_NAME_SHIFT, XKB_STATE_MODS_EFFECTIVE) > 0) self->m_modifiers |= static_cast<uint32_t>(KeyboardModifier::Shift);
            if (xkb_state_mod_name_is_active(self->m_xkb_state, XKB_MOD_NAME_CAPS, XKB_STATE_MODS_EFFECTIVE) > 0) self->m_modifiers |= static_cast<uint32_t>(KeyboardModifier::Caps);
            if (xkb_state_mod_name_is_active(self->m_xkb_state, XKB_MOD_NAME_CTRL, XKB_STATE_MODS_EFFECTIVE) > 0) self->m_modifiers |= static_cast<uint32_t>(KeyboardModifier::Control);
            if (xkb_state_mod_name_is_active(self->m_xkb_state, XKB_MOD_NAME_ALT, XKB_STATE_MODS_EFFECTIVE) > 0) self->m_modifiers |= static_cast<uint32_t>(KeyboardModifier::Alt);
            if (xkb_state_mod_name_is_active(self->m_xkb_state, XKB_MOD_NAME_LOGO, XKB_STATE_MODS_EFFECTIVE) > 0) self->m_modifiers |= static_cast<uint32_t>(KeyboardModifier::Super);
        }
    },
    .repeat_info = [](void* data, struct wl_keyboard*, int32_t rate, int32_t delay) {
        auto* self = static_cast<Window*>(data);
        if (!self) return;
        self->m_repeat_rate = rate;
        self->m_repeat_delay = delay;
    }
};

const struct wl_touch_listener Window::s_touch_listener = {
    .down = [](void* data, struct wl_touch*, uint32_t serial, uint32_t time, struct wl_surface*, int32_t id, wl_fixed_t x, wl_fixed_t y) {
        auto* self = static_cast<Window*>(data);
        if (!self) return;
        self->m_last_input_serial = serial;
        Window::s_last_global_input_serial = serial;
        Window::s_touch_down = true;
        Window::s_last_grab_serial = serial;
        Window::s_last_grab_surface = self->m_surface;
        auto keep_alive = self->shared_from_this();
        double tx = wl_fixed_to_double(x);
        double ty = wl_fixed_to_double(y);

        const bool is_first_touch = self->m_active_touch_ids.empty();
        if (std::find(self->m_active_touch_ids.begin(), self->m_active_touch_ids.end(), id) == self->m_active_touch_ids.end()) {
            self->m_active_touch_ids.push_back(id);
        }

        if (is_first_touch) {
            self->m_primary_touch_id = id;
            self->m_touch_active = true;
            self->m_long_press_triggered = false;
        } else {
            self->cancel_long_press_timer();
        }
        self->m_last_x = tx;
        self->m_last_y = ty;

        TouchEvent event{ id, tx, ty, TouchPhase::Down, time };

        // 1. Popup overlay outside dismissal
        if (!self->m_popup_stack.empty()) {
            auto stack = self->m_popup_stack;
            int hit = -1;
            for (int i = static_cast<int>(stack.size()) - 1; i >= 0; --i) {
                if (stack[i].bounds.contains(tx, ty)) {
                    hit = i;
                    break;
                }
            }
            if (hit < 0 && is_first_touch) {
                bool allow_dismiss = true;
                for (const auto& entry : stack) {
                    if (entry.popup && !entry.popup->is_dismiss_on_outside_click()) {
                        allow_dismiss = false;
                        break;
                    }
                }
                if (allow_dismiss) {
                    self->dismiss_popup();
                    return;
                }
            }
            int target = (hit >= 0) ? hit : static_cast<int>(stack.size()) - 1;
            auto view = stack[target].view;
            Rect bounds = stack[target].bounds;
            if (!is_first_touch) {
                if (self->m_touch_consumed_by_view && view && view->on_touch(event, bounds)) {
                    self->schedule_redraw();
                }
                return;
            }
            self->start_long_press_timer(id, tx, ty);
            if (view && view->on_touch(event, bounds)) {
                self->m_touch_consumed_by_view = true;
                self->schedule_redraw();
                return;
            }
            // Mouse fallback
            self->m_touch_consumed_by_view = false;
            if (view) {
                view->on_mouse_move(tx, ty, bounds);
                if (view->on_mouse_button(tx, ty, MouseButton::Left, true, bounds)) {
                    self->schedule_redraw();
                }
            }
            return;
        }

        if (is_first_touch && self->m_role != WindowRole::Popup && PopupWindow::dismiss_active_on_outside_click(self)) {
            return;
        }

        // 2. Close on click outside
        if (is_first_touch && self->m_close_on_click_outside && !self->m_allocated_content_bounds.contains(tx, ty)) {
            if (self->m_on_close) self->m_on_close();
            self->close();
            return;
        }

        // 3. Root View
        if (self->m_root_view) {
            if (!is_first_touch) {
                if (self->m_touch_consumed_by_view && self->m_root_view->on_touch(event, self->m_allocated_content_bounds)) {
                    self->schedule_redraw();
                }
                return;
            }
            self->start_long_press_timer(id, tx, ty);
            View* prev_focused = self->m_focused_view;
            if (self->m_root_view->on_touch(event, self->m_allocated_content_bounds)) {
                self->m_touch_consumed_by_view = true;
                if (prev_focused && self->m_focused_view == prev_focused) {
                    if (self->m_role != WindowRole::SessionLock && !prev_focused->contains_point(tx, ty)) {
                        self->clear_focus();
                    }
                }
                self->schedule_redraw();
                return;
            }
            // Fallback mouse emulation
            self->m_touch_consumed_by_view = false;
            self->m_root_view->on_mouse_move(tx, ty, self->m_allocated_content_bounds);
            if (self->m_root_view->on_mouse_button(tx, ty, MouseButton::Left, true, self->m_allocated_content_bounds)) {
                self->schedule_redraw();
            }

            if (prev_focused && self->m_focused_view == prev_focused) {
                if (self->m_role != WindowRole::SessionLock && !prev_focused->contains_point(tx, ty)) {
                    self->clear_focus();
                }
            }
        }
    },
    .up = [](void* data, struct wl_touch*, uint32_t serial, uint32_t time, int32_t id) {
        auto* self = static_cast<Window*>(data);
        if (!self) return;
        auto keep_alive = self->shared_from_this();

        self->m_active_touch_ids.erase(
            std::remove(self->m_active_touch_ids.begin(), self->m_active_touch_ids.end(), id),
            self->m_active_touch_ids.end());
        const bool all_released = self->m_active_touch_ids.empty();
        Window::s_touch_down = !all_released;

        if (id == self->m_primary_touch_id) {
            self->cancel_long_press_timer();
            if (self->m_long_press_triggered) {
                self->m_primary_touch_id = -1;
                if (all_released) {
                    self->m_touch_active = false;
                    self->m_touch_consumed_by_view = false;
                    self->m_long_press_triggered = false;
                }
                return;
            }
        }
        TouchEvent event{ id, self->m_last_x, self->m_last_y, TouchPhase::Up, time };

        if (!self->m_popup_stack.empty()) {
            auto entry = self->m_popup_stack.back();
            if (entry.view) {
                if (self->m_touch_consumed_by_view) {
                    if (entry.view->on_touch(event, entry.bounds)) {
                        self->schedule_redraw();
                    }
                } else if (id == self->m_primary_touch_id || all_released) {
                    if (entry.view->on_mouse_button(self->m_last_x, self->m_last_y, MouseButton::Left, false, entry.bounds)) {
                        self->schedule_redraw();
                    }
                }
            }
        } else if (self->m_root_view) {
            if (self->m_touch_consumed_by_view) {
                if (self->m_root_view->on_touch(event, self->m_allocated_content_bounds)) {
                    self->schedule_redraw();
                }
            } else if (id == self->m_primary_touch_id || all_released) {
                if (self->m_root_view->on_mouse_button(self->m_last_x, self->m_last_y, MouseButton::Left, false, self->m_allocated_content_bounds)) {
                    self->schedule_redraw();
                }
            }
        }

        if (id == self->m_primary_touch_id) {
            self->m_primary_touch_id = -1;
        }
        if (all_released) {
            self->m_touch_active = false;
            self->m_touch_consumed_by_view = false;
            self->m_long_press_triggered = false;
        }
    },
    .motion = [](void* data, struct wl_touch*, uint32_t time, int32_t id, wl_fixed_t x, wl_fixed_t y) {
        auto* self = static_cast<Window*>(data);
        if (!self) return;
        auto keep_alive = self->shared_from_this();
        double tx = wl_fixed_to_double(x);
        double ty = wl_fixed_to_double(y);

        self->m_last_x = tx;
        self->m_last_y = ty;

        if (id == self->m_primary_touch_id) {
            if (self->m_long_press_triggered) {
                return;
            }
            double dx = tx - self->m_touch_down_x;
            double dy = ty - self->m_touch_down_y;
            if ((dx * dx + dy * dy) > 100.0) {
                self->cancel_long_press_timer();
            }
        }

        TouchEvent event{ id, tx, ty, TouchPhase::Motion, time };

        if (!self->m_popup_stack.empty()) {
            auto entry = self->m_popup_stack.back();
            if (entry.view) {
                if (self->m_touch_consumed_by_view) {
                    if (entry.view->on_touch(event, entry.bounds)) {
                        self->schedule_redraw();
                    }
                } else if (id == self->m_primary_touch_id) {
                    if (entry.view->on_mouse_move(tx, ty, entry.bounds)) {
                        self->schedule_redraw();
                    }
                }
            }
        } else if (self->m_root_view) {
            if (self->m_touch_consumed_by_view) {
                if (self->m_root_view->on_touch(event, self->m_allocated_content_bounds)) {
                    self->schedule_redraw();
                }
            } else if (id == self->m_primary_touch_id) {
                if (self->m_root_view->on_mouse_move(tx, ty, self->m_allocated_content_bounds)) {
                    self->schedule_redraw();
                }
            }
        }
    },
    .frame = [](void*, struct wl_touch*) {},
    .cancel = [](void* data, struct wl_touch*) {
        auto* self = static_cast<Window*>(data);
        if (!self) return;
        auto keep_alive = self->shared_from_this();
        Window::s_touch_down = false;
        self->cancel_long_press_timer();
        self->m_long_press_triggered = false;
        TouchEvent event{ self->m_primary_touch_id, self->m_last_x, self->m_last_y, TouchPhase::Cancel, 0 };

        if (!self->m_popup_stack.empty()) {
            auto entry = self->m_popup_stack.back();
            if (entry.view) {
                if (self->m_touch_consumed_by_view) {
                    entry.view->on_touch(event, entry.bounds);
                } else {
                    entry.view->on_mouse_button(self->m_last_x, self->m_last_y, MouseButton::Left, false, entry.bounds);
                }
            }
        } else if (self->m_root_view) {
            if (self->m_touch_consumed_by_view) {
                self->m_root_view->on_touch(event, self->m_allocated_content_bounds);
            } else {
                self->m_root_view->on_mouse_button(self->m_last_x, self->m_last_y, MouseButton::Left, false, self->m_allocated_content_bounds);
            }
        }

        self->m_active_touch_ids.clear();
        self->m_primary_touch_id = -1;
        self->m_touch_active = false;
        self->m_touch_consumed_by_view = false;
        self->schedule_redraw();
    },
#ifdef WL_TOUCH_SHAPE_SINCE_VERSION
    .shape = [](void*, struct wl_touch*, int32_t, wl_fixed_t, wl_fixed_t) {},
#endif
#ifdef WL_TOUCH_ORIENTATION_SINCE_VERSION
    .orientation = [](void*, struct wl_touch*, int32_t, wl_fixed_t) {},
#endif
};

const struct wl_callback_listener Window::s_frame_listener = {
    .done = [](void* data, struct wl_callback* callback, uint32_t time) {
        auto* self = static_cast<Window*>(data);
        if (self->m_frame_callback) {
            wl_callback_destroy(self->m_frame_callback);
            self->m_frame_callback = nullptr;
        }
        bool anims_active = self->m_animator.step();
        if (self->m_needs_redraw || anims_active) {
            self->render_frame();
        }
    }
};

Window::Window() {
    m_anchors = ZWLR_LAYER_SURFACE_V1_ANCHOR_TOP | ZWLR_LAYER_SURFACE_V1_ANCHOR_BOTTOM |
                ZWLR_LAYER_SURFACE_V1_ANCHOR_LEFT | ZWLR_LAYER_SURFACE_V1_ANCHOR_RIGHT;
}

Window::~Window() {
    close();
    if (m_xkb_state) { xkb_state_unref(m_xkb_state); m_xkb_state = nullptr; }
    if (m_xkb_keymap) { xkb_keymap_unref(m_xkb_keymap); m_xkb_keymap = nullptr; }
    if (m_xkb_ctx) { xkb_context_unref(m_xkb_ctx); m_xkb_ctx = nullptr; }
}


bool Window::init() {
    auto* engine = AppEngine::instance();
    if (!engine) return false;

    m_surface = wl_compositor_create_surface(engine->get_compositor());
    if (!m_surface) return false;
    wl_surface_add_listener(m_surface, &s_surface_listener, this);

    if (engine->get_fractional_scale_manager() && engine->get_viewporter()) {
        m_viewport = wp_viewporter_get_viewport(engine->get_viewporter(), m_surface);
        m_fractional_scale = wp_fractional_scale_manager_v1_get_fractional_scale(
            engine->get_fractional_scale_manager(), m_surface);
        if (m_fractional_scale) {
            wp_fractional_scale_v1_add_listener(m_fractional_scale, &s_fractional_scale_listener, this);
        }
    }

    if (m_role == WindowRole::SessionLock) {
        auto* lock = engine->get_session_lock();
        if (!lock) {
            std::cerr << "[miqutoolkit] SessionLock window requested without active session lock." << std::endl;
            return false;
        }

        m_session_lock_surface = ext_session_lock_v1_get_lock_surface(lock, m_surface, m_output);
        if (!m_session_lock_surface) {
            std::cerr << "[miqutoolkit] Failed to create ext_session_lock_surface_v1." << std::endl;
            return false;
        }

        ext_session_lock_surface_v1_add_listener(m_session_lock_surface, &s_lock_surface_listener, this);

        if (engine->get_seat() && engine->get_seat_capabilities() != 0) {
            update_seat_capabilities(engine->get_seat_capabilities());
        }

        if (wl_display_roundtrip(engine->get_display()) < 0) {
            std::cerr << "[miqutoolkit] Failed roundtrip after session lock surface commit." << std::endl;
            return false;
        }

        engine->register_window(shared_from_this());
        if (m_configured && m_needs_redraw) {
            render_frame();
        }
        return true;
    }

    if (m_role == WindowRole::Toplevel) {
        if (!engine->get_xdg_wm_base()) {
            std::cerr << "[miqutoolkit] xdg_wm_base protocol not available for Toplevel window." << std::endl;
            return false;
        }

        m_xdg_surface = xdg_wm_base_get_xdg_surface(engine->get_xdg_wm_base(), m_surface);
        if (!m_xdg_surface) return false;
        xdg_surface_add_listener(m_xdg_surface, &s_xdg_surface_listener, this);

        m_xdg_toplevel = xdg_surface_get_toplevel(m_xdg_surface);
        if (!m_xdg_toplevel) return false;
        xdg_toplevel_add_listener(m_xdg_toplevel, &s_xdg_toplevel_listener, this);

        xdg_toplevel_set_title(m_xdg_toplevel, m_title.c_str());
        xdg_toplevel_set_app_id(m_xdg_toplevel, m_app_id.c_str());

        if (engine->get_seat() && engine->get_seat_capabilities() != 0) {
            update_seat_capabilities(engine->get_seat_capabilities());
        }

        wl_surface_commit(m_surface);
        if (wl_display_roundtrip(engine->get_display()) < 0) {
            std::cerr << "[miqutoolkit] Failed roundtrip after toplevel surface commit." << std::endl;
            return false;
        }

        engine->register_window(shared_from_this());
        if (m_configured && m_needs_redraw) {
            render_frame();
        }
        return true;
    }

    if (m_role == WindowRole::Popup) {
        if (!engine->get_xdg_wm_base() || !m_popup_parent) {
            std::cerr << "[miqutoolkit] xdg_wm_base or parent window missing for Popup window." << std::endl;
            return false;
        }

        m_xdg_surface = xdg_wm_base_get_xdg_surface(engine->get_xdg_wm_base(), m_surface);
        if (!m_xdg_surface) return false;
        xdg_surface_add_listener(m_xdg_surface, &s_xdg_surface_listener, this);

        struct xdg_positioner* positioner = xdg_wm_base_create_positioner(engine->get_xdg_wm_base());
        if (!positioner) return false;

        int pw = std::max(1, (m_content_w > 0) ? m_content_w : m_width);
        int ph = std::max(1, (m_content_h > 0) ? m_content_h : m_height);
        m_width = pw;
        m_height = ph;
        xdg_positioner_set_size(positioner, pw, ph);

        Rect ar = m_popup_anchor_rect;
        if (ar.width <= 0) ar.width = 1;
        if (ar.height <= 0) ar.height = 1;
        xdg_positioner_set_anchor_rect(positioner, ar.x, ar.y, ar.width, ar.height);
        xdg_positioner_set_anchor(
            positioner,
            m_popup_anchor_top_right ? XDG_POSITIONER_ANCHOR_TOP_RIGHT : XDG_POSITIONER_ANCHOR_TOP_LEFT);
        xdg_positioner_set_gravity(positioner, XDG_POSITIONER_GRAVITY_BOTTOM_RIGHT);
        xdg_positioner_set_constraint_adjustment(
            positioner,
            XDG_POSITIONER_CONSTRAINT_ADJUSTMENT_FLIP_X |
            XDG_POSITIONER_CONSTRAINT_ADJUSTMENT_FLIP_Y |
            XDG_POSITIONER_CONSTRAINT_ADJUSTMENT_SLIDE_X |
            XDG_POSITIONER_CONSTRAINT_ADJUSTMENT_SLIDE_Y);

        if (m_popup_parent->get_xdg_surface()) {
            m_xdg_popup = xdg_surface_get_popup(m_xdg_surface, m_popup_parent->get_xdg_surface(), positioner);
        } else if (m_popup_parent->get_layer_surface()) {
            m_xdg_popup = xdg_surface_get_popup(m_xdg_surface, nullptr, positioner);
            if (m_xdg_popup) {
                zwlr_layer_surface_v1_get_popup(m_popup_parent->get_layer_surface(), m_xdg_popup);
            }
        }
        xdg_positioner_destroy(positioner);

        if (!m_xdg_popup) {
            std::cerr << "[miqutoolkit] Failed to create xdg_popup." << std::endl;
            return false;
        }

        xdg_popup_add_listener(m_xdg_popup, &s_xdg_popup_listener, this);
        if (m_popup_parent) {
            m_popup_parent->m_child_popups.push_back(weak_from_this());
        }

        if (m_popup_grab && engine->get_seat() && (s_pointer_button_down || s_touch_down) &&
            s_last_grab_serial != 0 && s_last_grab_surface != nullptr &&
            m_popup_parent->m_surface == s_last_grab_surface) {
            xdg_popup_grab(m_xdg_popup, engine->get_seat(), s_last_grab_serial);
        }

        if (engine->get_seat() && engine->get_seat_capabilities() != 0) {
            update_seat_capabilities(engine->get_seat_capabilities());
        }

        wl_surface_commit(m_surface);
        if (wl_display_roundtrip(engine->get_display()) < 0) {
            std::cerr << "[miqutoolkit] Failed roundtrip after popup surface commit." << std::endl;
            return false;
        }
        if (!m_surface) {
            return false;
        }

        engine->register_window(shared_from_this());
        if (m_configured && m_needs_redraw) {
            render_frame();
        }
        return true;
    }

    if (!engine->get_layer_shell()) {
        std::cerr << "[miqutoolkit] zwlr_layer_shell_v1 protocol not available for Layer window." << std::endl;
        return false;
    }

    uint32_t layer = ZWLR_LAYER_SHELL_V1_LAYER_OVERLAY;
    if (m_role == WindowRole::LayerTop) layer = ZWLR_LAYER_SHELL_V1_LAYER_TOP;
    else if (m_role == WindowRole::LayerBottom) layer = ZWLR_LAYER_SHELL_V1_LAYER_BOTTOM;
    else if (m_role == WindowRole::LayerBackground) layer = ZWLR_LAYER_SHELL_V1_LAYER_BACKGROUND;

    std::string ns = m_layer_namespace;
    if (ns.empty()) {
        ns = m_app_id.empty() ? "miqutoolkit-layer" : m_app_id;
    }

    m_layer_surface = zwlr_layer_shell_v1_get_layer_surface(
        engine->get_layer_shell(),
        m_surface,
        m_output,
        layer,
        ns.c_str()
    );

    if (!m_layer_surface) return false;

    zwlr_layer_surface_v1_add_listener(m_layer_surface, &s_layer_surface_listener, this);

    if (engine->get_seat() && engine->get_seat_capabilities() != 0) {
        update_seat_capabilities(engine->get_seat_capabilities());
    }

    if (m_content_w > 0 && m_content_h > 0) {
        m_width = m_content_w;
        m_height = m_content_h;
    }

    bool stretch_x = (m_anchors & ZWLR_LAYER_SURFACE_V1_ANCHOR_LEFT) &&
                     (m_anchors & ZWLR_LAYER_SURFACE_V1_ANCHOR_RIGHT);
    bool stretch_y = (m_anchors & ZWLR_LAYER_SURFACE_V1_ANCHOR_TOP) &&
                     (m_anchors & ZWLR_LAYER_SURFACE_V1_ANCHOR_BOTTOM);

    uint32_t req_w = stretch_x ? 0 : static_cast<uint32_t>(std::max(0, m_width));
    uint32_t req_h = stretch_y ? 0 : static_cast<uint32_t>(std::max(0, m_height));

    zwlr_layer_surface_v1_set_size(m_layer_surface, req_w, req_h);
    zwlr_layer_surface_v1_set_anchor(m_layer_surface, m_anchors);
    zwlr_layer_surface_v1_set_exclusive_zone(m_layer_surface, m_exclusive_zone);

    if (m_content_margin.top > 0 || m_content_margin.right > 0 ||
        m_content_margin.bottom > 0 || m_content_margin.left > 0) {
        zwlr_layer_surface_v1_set_margin(m_layer_surface,
            m_content_margin.top,
            m_content_margin.right,
            m_content_margin.bottom,
            m_content_margin.left);
    }

    if (m_kb_interactive) {
        uint32_t kb_mode = m_close_on_click_outside
            ? ZWLR_LAYER_SURFACE_V1_KEYBOARD_INTERACTIVITY_ON_DEMAND
            : ZWLR_LAYER_SURFACE_V1_KEYBOARD_INTERACTIVITY_EXCLUSIVE;
        zwlr_layer_surface_v1_set_keyboard_interactivity(m_layer_surface, kb_mode);
    }

    wl_surface_commit(m_surface);
    if (wl_display_roundtrip(engine->get_display()) < 0) {
        std::cerr << "[miqutoolkit] Failed roundtrip after layer surface commit." << std::endl;
        return false;
    }

    engine->register_window(shared_from_this());
    return true;
}

void Window::show() {
    schedule_redraw();
}

void Window::set_content_view(std::shared_ptr<View> view) {
    if (m_root_view == view) return;
    if (m_root_view) {
        clear_focus();
        m_root_view->set_window(nullptr);
    }
    m_root_view = view;
    if (m_root_view) {
        m_root_view->set_window(this);
    }
    schedule_redraw();
}

void Window::schedule_redraw() {
    if (!m_configured) return;
    if (m_rendering || m_frame_callback) {
        m_needs_redraw = true;
        return;
    }
    render_frame();
}

void Window::refresh_theme() {
    schedule_redraw();
}

uint64_t Window::animate(float from, float to, int duration_ms, Easing easing,
                         AnimationController::UpdateFn on_update,
                         AnimationController::DoneFn on_done) {
    uint64_t id = m_animator.animate(from, to, duration_ms, easing, std::move(on_update), std::move(on_done));
    schedule_redraw();
    return id;
}

void Window::render_frame() {
    if (!m_configured || !m_shm_pool || !m_surface) return;
    m_needs_redraw = false;
    m_rendering = true;

    auto* buf = m_shm_pool->get_next_buffer();
    if (!buf || !buf->cr) {
        m_rendering = false;
        return;
    }

    // Clear buffer
    cairo_save(buf->cr);
    cairo_set_operator(buf->cr, CAIRO_OPERATOR_CLEAR);
    cairo_paint(buf->cr);
    cairo_restore(buf->cr);

    m_focus_ring_drawn = false;

    if (m_role == WindowRole::Toplevel) {
        if (!m_transparent) {
            Color bg = m_has_custom_bg ? m_background_color : Config::get()->colors.background;
            if (bg.a > 0.0f) {
                cairo_save(buf->cr);
                cairo_set_source_rgba(buf->cr, bg.r, bg.g, bg.b, bg.a);
                cairo_rectangle(buf->cr, 0, 0, m_width, m_height);
                cairo_fill(buf->cr);
                cairo_restore(buf->cr);
            }
        }

        if (m_root_view && m_root_view->is_visible()) {
            Rect content_bounds(0, 0, m_width, m_height);
            m_allocated_content_bounds = content_bounds;
            m_root_view->draw(buf->cr, content_bounds);
        }
    } else {
        // 1. Draw Backdrop / Background if not transparent
        if (!m_transparent) {
            if (m_has_custom_bg && m_background_color.a > 0.0f) {
                cairo_save(buf->cr);
                cairo_set_source_rgba(buf->cr, m_background_color.r,
                                              m_background_color.g,
                                              m_background_color.b,
                                              m_background_color.a);
                cairo_rectangle(buf->cr, 0, 0, m_width, m_height);
                cairo_fill(buf->cr);
                cairo_restore(buf->cr);
            }
        }

        // 2. Draw Content View
        if (m_root_view && m_root_view->is_visible()) {
            Rect content_bounds(0, 0, m_width, m_height);
            if (m_content_w > 0 && m_content_h > 0 && (m_width > m_content_w || m_height > m_content_h)) {
                int cw = std::min(m_content_w, m_width);
                int ch = std::min(m_content_h, m_height);
                int cx = 0;
                int cy = 0;

                // When a layer surface uses an explicit compact size (e.g. flyouts),
                // m_content_margin was already passed to zwlr_layer_surface_v1_set_margin
                // for compositor-level positioning. Do not subtract it again internally.
                bool has_layer_margin = (m_role != WindowRole::Toplevel);

                if (m_content_gravity & Gravity::Right) {
                    cx = m_width - cw - (has_layer_margin ? 0 : m_content_margin.right);
                } else if (m_content_gravity & Gravity::Left) {
                    cx = (has_layer_margin ? 0 : m_content_margin.left);
                } else {
                    cx = (m_width - cw) / 2;
                }

                if (m_content_gravity & Gravity::Bottom) {
                    cy = m_height - ch - (has_layer_margin ? 0 : m_content_margin.bottom);
                } else if (m_content_gravity & Gravity::Top) {
                    cy = (has_layer_margin ? 0 : m_content_margin.top);
                } else {
                    cy = (m_height - ch) / 2;
                }

                content_bounds = Rect(cx, cy, cw, ch);
            }
            m_allocated_content_bounds = content_bounds;
            m_root_view->draw(buf->cr, content_bounds);
        }
    }

    // Safety net: if focusable view is focused but did not draw its own focus ring, draw it now
    if (m_focused_view && m_focused_view->is_visible() && m_focused_view->is_focusable() &&
        m_focused_view->should_draw_focus_ring() && !m_focus_ring_drawn) {
        cairo_save(buf->cr);
        for (ViewGroup* p = m_focused_view->get_parent(); p; p = p->get_parent()) {
            if (auto sv = dynamic_cast<ScrollView*>(p)) {
                Rect clip_rect = sv->get_content_rect(sv->get_bounds());
                cairo_rectangle(buf->cr, clip_rect.x, clip_rect.y, clip_rect.width, clip_rect.height);
                cairo_clip(buf->cr);
            }
        }
        m_focused_view->draw_focus_ring(buf->cr, m_focused_view->get_bounds());
        cairo_restore(buf->cr);
    }

    // 3. Draw Active Popup Overlays on top of scene (root to top submenu)
    for (const auto& entry : m_popup_stack) {
        if (entry.view && entry.view->is_visible()) {
            entry.view->draw(buf->cr, entry.bounds);
        }
    }

    // 4. Draw Active Tooltip Overlay on top of everything
    if (m_tooltip_view && m_tooltip_view->is_visible()) {
        m_tooltip_view->draw(buf->cr, m_tooltip_bounds);
    }

    cairo_surface_flush(buf->cairo_surf);
    buf->busy = true;

    if (m_viewport && m_width > 0 && m_height > 0) {
        wp_viewport_set_destination(m_viewport, m_width, m_height);
        wl_surface_set_buffer_scale(m_surface, 1);
    } else {
        wl_surface_set_buffer_scale(m_surface, std::max(1, static_cast<int32_t>(std::lround(m_scale))));
    }

    wl_surface_attach(m_surface, buf->wl_buf, 0, 0);
    wl_surface_damage_buffer(m_surface, 0, 0, m_shm_pool->get_pixel_width(), m_shm_pool->get_pixel_height());

    m_frame_callback = wl_surface_frame(m_surface);
    wl_callback_add_listener(m_frame_callback, &s_frame_listener, this);

    wl_surface_commit(m_surface);
    wl_display_flush(AppEngine::instance()->get_display());
    m_rendering = false;
}

void Window::show_popup(std::shared_ptr<PopupWindow> popup) {
    if (m_popup_stack.size() == 1 && m_popup_stack[0].popup == popup) {
        if (popup) {
            m_popup_stack[0].view = popup->get_container_view();
            m_popup_stack[0].bounds = popup->get_bounds();
            if (m_popup_stack[0].view) {
                m_popup_stack[0].view->set_window(this);
                m_popup_stack[0].view->set_bounds(m_popup_stack[0].bounds);
            }
        }
        schedule_redraw();
        return;
    }
    dismiss_popup();
    if (popup) {
        push_popup(std::move(popup));
    }
}

void Window::show_popup(std::shared_ptr<View> popup, const Rect& bounds) {
    dismiss_popup();
    if (popup) {
        popup->set_window(this);
        popup->set_bounds(bounds);
        m_popup_stack.push_back(PopupEntry{nullptr, std::move(popup), bounds});
        schedule_redraw();
    }
}

void Window::push_popup(std::shared_ptr<PopupWindow> popup) {
    if (!popup) return;
    for (const auto& entry : m_popup_stack) {
        if (entry.popup == popup) return;
    }
    auto view = popup->get_container_view();
    Rect bounds = popup->get_bounds();
    if (view) {
        view->set_window(this);
        view->set_bounds(bounds);
    }
    m_popup_stack.push_back(PopupEntry{std::move(popup), std::move(view), bounds});
    schedule_redraw();
}

void Window::pop_popup() {
    if (m_popup_stack.empty()) return;
    auto entry = std::move(m_popup_stack.back());
    m_popup_stack.pop_back();
    if (entry.popup) {
        entry.popup->notify_dismissed();
    }
    schedule_redraw();
}

void Window::dismiss_popup_from(const std::shared_ptr<PopupWindow>& popup) {
    if (!popup || m_popup_stack.empty()) return;
    size_t idx = m_popup_stack.size();
    for (size_t i = 0; i < m_popup_stack.size(); ++i) {
        if (m_popup_stack[i].popup == popup) {
            idx = i;
            break;
        }
    }
    if (idx >= m_popup_stack.size()) return;

    std::vector<PopupEntry> removed;
    removed.reserve(m_popup_stack.size() - idx);
    for (size_t i = m_popup_stack.size(); i > idx; --i) {
        removed.push_back(std::move(m_popup_stack[i - 1]));
        m_popup_stack.pop_back();
    }
    for (auto& entry : removed) {
        if (entry.popup) {
            entry.popup->notify_dismissed();
        }
    }
    schedule_redraw();
}

void Window::dismiss_popup() {
    if (m_popup_stack.empty()) return;
    auto old_stack = std::move(m_popup_stack);
    m_popup_stack.clear();

    for (auto it = old_stack.rbegin(); it != old_stack.rend(); ++it) {
        if (it->popup) {
            it->popup->notify_dismissed();
        }
    }
    schedule_redraw();
}

void Window::show_tooltip_overlay(std::shared_ptr<View> tooltip, const Rect& bounds) {
    m_tooltip_view = std::move(tooltip);
    m_tooltip_bounds = bounds;
    if (m_tooltip_view) {
        m_tooltip_view->set_window(this);
        m_tooltip_view->set_bounds(bounds);
    }
    schedule_redraw();
}

void Window::dismiss_tooltip_overlay() {
    if (m_tooltip_view) {
        m_tooltip_view = nullptr;
        schedule_redraw();
    }
}

void Window::close() {
    stop_key_repeat();
    cancel_long_press_timer();
    std::shared_ptr<Window> keep_alive;
    try {
        keep_alive = shared_from_this();
    } catch (const std::bad_weak_ptr&) {
        // Window is currently in destructor or not owned by shared_ptr
    }

    dismiss_popup();
    dismiss_tooltip_overlay();
    TooltipManager::get()->on_window_destroyed(this);
    if (m_surface && m_surface == s_last_grab_surface) {
        s_last_grab_serial = 0;
        s_last_grab_surface = nullptr;
        s_pointer_button_down = false;
        s_touch_down = false;
    }
    auto* engine = AppEngine::instance();
    if (engine) {
        engine->unregister_window(this);
    }
    if (m_pinch_gesture) {
        zwp_pointer_gesture_pinch_v1_destroy(m_pinch_gesture);
        m_pinch_gesture = nullptr;
    }
    if (m_pointer) {
        wl_pointer_destroy(m_pointer);
        m_pointer = nullptr;
    }
    if (m_keyboard) {
        wl_keyboard_destroy(m_keyboard);
        m_keyboard = nullptr;
    }
    if (m_touch) {
        wl_touch_destroy(m_touch);
        m_touch = nullptr;
    }
    if (m_cursor_surface) {
        wl_surface_destroy(m_cursor_surface);
        m_cursor_surface = nullptr;
    }
    if (m_cursor_theme) {
        wl_cursor_theme_destroy(m_cursor_theme);
        m_cursor_theme = nullptr;
    }
    auto children = std::move(m_child_popups);
    m_child_popups.clear();
    for (auto it = children.rbegin(); it != children.rend(); ++it) {
        if (auto child = it->lock()) {
            if (child->m_on_close) {
                auto on_close = std::move(child->m_on_close);
                child->m_on_close = nullptr;
                on_close();
            }
            child->close();
        }
    }

    if (m_xdg_popup) {
        xdg_popup_destroy(m_xdg_popup);
        m_xdg_popup = nullptr;
    }
    m_popup_parent = nullptr;
    if (m_xdg_toplevel) {
        xdg_toplevel_destroy(m_xdg_toplevel);
        m_xdg_toplevel = nullptr;
    }
    if (m_xdg_surface) {
        xdg_surface_destroy(m_xdg_surface);
        m_xdg_surface = nullptr;
    }
    if (m_layer_surface) {
        zwlr_layer_surface_v1_destroy(m_layer_surface);
        m_layer_surface = nullptr;
    }
    if (m_session_lock_surface) {
        ext_session_lock_surface_v1_destroy(m_session_lock_surface);
        m_session_lock_surface = nullptr;
    }
    if (m_frame_callback) {
        wl_callback_destroy(m_frame_callback);
        m_frame_callback = nullptr;
    }
    if (m_fractional_scale) {
        wp_fractional_scale_v1_destroy(m_fractional_scale);
        m_fractional_scale = nullptr;
    }
    if (m_viewport) {
        wp_viewport_destroy(m_viewport);
        m_viewport = nullptr;
    }
    if (m_surface) {
        wl_surface_destroy(m_surface);
        m_surface = nullptr;
    }
    m_configured = false;
    m_pointer_inside = false;
    m_has_keyboard_focus = false;
    if (engine && engine->get_display()) {
        wl_display_flush(engine->get_display());
    }
}

void Window::request_close() {
    if (m_role == WindowRole::Toplevel) {
        auto* engine = AppEngine::instance();
        if (engine) {
            engine->get_foreign_toplevel_manager();
            auto* wm = WindowManager::get();
            if (wm && wm->is_supported()) {
                // 1. Prioritize active window if it matches our app_id
                const auto* active = wm->get_active_window();
                if (active && (m_app_id.empty() || active->app_id == m_app_id)) {
                    const_cast<WindowInfo*>(active)->close();
                    return;
                }

                auto windows = wm->get_windows();
                // 2. Match by both title and app_id
                if (!m_title.empty()) {
                    for (auto& win : windows) {
                        if (win.title == m_title && (m_app_id.empty() || win.app_id == m_app_id)) {
                            win.close();
                            return;
                        }
                    }
                }

                // 3. Fallback: match by app_id
                for (auto& win : windows) {
                    if (!m_app_id.empty() && win.app_id == m_app_id) {
                        win.close();
                        return;
                    }
                }

                // 4. Fallback: any active window
                if (active) {
                    const_cast<WindowInfo*>(active)->close();
                    return;
                }
            }
        }
    }

    if (m_on_close) {
        m_on_close();
    }
    close();
}

void Window::set_busy(bool busy) {
    if (m_busy_cursor == busy) return;
    m_busy_cursor = busy;
    if (m_pointer_inside && m_pointer_enter_serial != 0) {
        update_cursor(m_pointer_enter_serial);
    }
}

void Window::update_cursor(uint32_t serial) {
    if (!m_pointer) return;
    auto* engine = AppEngine::instance();
    if (!engine) return;

    if (engine->get_cursor_shape_manager()) {
        struct wp_cursor_shape_device_v1* device =
            wp_cursor_shape_manager_v1_get_pointer(engine->get_cursor_shape_manager(), m_pointer);
        if (device) {
            uint32_t shape = WP_CURSOR_SHAPE_DEVICE_V1_SHAPE_DEFAULT;
            if (m_busy_cursor) {
                shape = WP_CURSOR_SHAPE_DEVICE_V1_SHAPE_PROGRESS;
            } else {
                switch (m_pointer_shape) {
                    case PointerShape::Pointer:          shape = WP_CURSOR_SHAPE_DEVICE_V1_SHAPE_POINTER; break;
                    case PointerShape::Text:             shape = WP_CURSOR_SHAPE_DEVICE_V1_SHAPE_TEXT; break;
                    case PointerShape::Grab:             shape = WP_CURSOR_SHAPE_DEVICE_V1_SHAPE_GRAB; break;
                    case PointerShape::Grabbing:         shape = WP_CURSOR_SHAPE_DEVICE_V1_SHAPE_GRABBING; break;
                    case PointerShape::ResizeHorizontal: shape = WP_CURSOR_SHAPE_DEVICE_V1_SHAPE_EW_RESIZE; break;
                    case PointerShape::ResizeVertical:   shape = WP_CURSOR_SHAPE_DEVICE_V1_SHAPE_NS_RESIZE; break;
                    case PointerShape::Default:
                    default:                             shape = WP_CURSOR_SHAPE_DEVICE_V1_SHAPE_DEFAULT; break;
                }
            }
            wp_cursor_shape_device_v1_set_shape(device, serial, shape);
            wp_cursor_shape_device_v1_destroy(device);
            return;
        }
    }

    if (!engine->get_shm() || !engine->get_compositor()) return;

    const char* xcursor_theme = getenv("XCURSOR_THEME");
    const char* xcursor_size = getenv("XCURSOR_SIZE");
    int size = 24;
    if (xcursor_size && *xcursor_size) {
        try { size = std::stoi(xcursor_size); } catch (const std::exception& e) { std::fprintf(stderr, "[window] Ignored error: %s\n", e.what()); }
    }

    if (!m_cursor_theme) {
        m_cursor_theme = wl_cursor_theme_load(xcursor_theme, size, engine->get_shm());
    }
    if (!m_cursor_theme) return;

    struct wl_cursor* cursor = nullptr;
    if (m_busy_cursor) {
        cursor = wl_cursor_theme_get_cursor(m_cursor_theme, "left_ptr_watch");
        if (!cursor) cursor = wl_cursor_theme_get_cursor(m_cursor_theme, "progress");
        if (!cursor) cursor = wl_cursor_theme_get_cursor(m_cursor_theme, "watch");
    }
    if (!cursor) cursor = wl_cursor_theme_get_cursor(m_cursor_theme, "default");
    if (!cursor) cursor = wl_cursor_theme_get_cursor(m_cursor_theme, "left_ptr");
    if (!cursor || cursor->image_count == 0) return;

    struct wl_cursor_image* image = cursor->images[0];
    struct wl_buffer* buffer = wl_cursor_image_get_buffer(image);
    if (!buffer) return;

    if (!m_cursor_surface) {
        m_cursor_surface = wl_compositor_create_surface(engine->get_compositor());
    }
    if (!m_cursor_surface) return;

    wl_surface_attach(m_cursor_surface, buffer, 0, 0);
    wl_surface_damage(m_cursor_surface, 0, 0, image->width, image->height);
    wl_surface_commit(m_cursor_surface);

    wl_pointer_set_cursor(m_pointer, serial, m_cursor_surface, image->hotspot_x, image->hotspot_y);
}

void Window::set_focused_view(View* view) {
    if (!m_focus_enabled && view != nullptr) return;
    if (view && !view->is_focusable()) return;
    if (m_focused_view == view) return;
    View* old_focus = m_focused_view;
    m_focused_view = view;
    if (old_focus) {
        old_focus->on_focus_changed(false);
    }
    if (m_focused_view) {
        m_focused_view->on_focus_changed(true);
        // Auto-scroll any enclosing ScrollView to keep focused view in visible bounds
        ViewGroup* parent = m_focused_view->get_parent();
        while (parent) {
            if (auto sv = dynamic_cast<ScrollView*>(parent)) {
                sv->scroll_to_view(m_focused_view);
                sv->request_scroll_to_view(m_focused_view);
            }
            parent = parent->get_parent();
        }
    }
    schedule_redraw();
}

void Window::clear_focus() {
    set_focused_view(nullptr);
}

void Window::notify_view_destroyed(View* view) {
    if (m_focused_view == view) {
        m_focused_view = nullptr;
    }
}

bool Window::focus_next() {
    if (!m_focus_enabled) return false;
    std::vector<View*> focusable;
    if (auto group = std::dynamic_pointer_cast<ViewGroup>(m_root_view)) {
        group->collect_focusable_views(focusable);
    } else if (m_root_view && m_root_view->is_focusable()) {
        focusable.push_back(m_root_view.get());
    }

    if (focusable.empty()) return false;

    if (!m_focused_view) {
        set_focused_view(focusable.front());
        return true;
    }

    auto it = std::find(focusable.begin(), focusable.end(), m_focused_view);
    if (it == focusable.end()) {
        set_focused_view(focusable.front());
        return true;
    }

    size_t idx = std::distance(focusable.begin(), it);
    size_t next_idx = (idx + 1) % focusable.size();
    set_focused_view(focusable[next_idx]);
    return true;
}

bool Window::focus_prev() {
    if (!m_focus_enabled) return false;
    std::vector<View*> focusable;
    if (auto group = std::dynamic_pointer_cast<ViewGroup>(m_root_view)) {
        group->collect_focusable_views(focusable);
    } else if (m_root_view && m_root_view->is_focusable()) {
        focusable.push_back(m_root_view.get());
    }

    if (focusable.empty()) return false;

    if (!m_focused_view) {
        set_focused_view(focusable.back());
        return true;
    }

    auto it = std::find(focusable.begin(), focusable.end(), m_focused_view);
    if (it == focusable.end()) {
        set_focused_view(focusable.back());
        return true;
    }

    size_t idx = std::distance(focusable.begin(), it);
    size_t prev_idx = (idx == 0) ? (focusable.size() - 1) : (idx - 1);
    set_focused_view(focusable[prev_idx]);
    return true;
}

bool Window::focus_direction(FocusDirection dir) {
    if (!m_focus_enabled) return false;
    if (dir == FocusDirection::Next) return focus_next();
    if (dir == FocusDirection::Previous) return focus_prev();

    if (!m_focused_view) return focus_next();

    // Check if focused view is inside an enclosing focus scope or ScrollView container
    ViewGroup* enclosing_scope = nullptr;
    ScrollView* enclosing_sv = nullptr;
    ViewGroup* p = m_focused_view->get_parent();
    while (p) {
        if (!enclosing_sv) {
            if (auto sv = dynamic_cast<ScrollView*>(p)) {
                enclosing_sv = sv;
            }
        }
        if (p->is_focus_scope() || dynamic_cast<ScrollView*>(p)) {
            enclosing_scope = p;
            break;
        }
        p = p->get_parent();
    }

    std::vector<View*> focusable;
    if (enclosing_scope) {
        // Confine spatial navigation strictly to the enclosing focus scope or ScrollView
        enclosing_scope->collect_focusable_views(focusable);
    } else if (auto group = std::dynamic_pointer_cast<ViewGroup>(m_root_view)) {
        group->collect_focusable_views(focusable);
    } else if (m_root_view && m_root_view->is_focusable()) {
        focusable.push_back(m_root_view.get());
    }

    if (focusable.size() <= 1) {
        return false;
    }

    Rect cur = m_focused_view->get_bounds();
    double cur_cx = cur.x + cur.width / 2.0;
    double cur_cy = cur.y + cur.height / 2.0;

    View* best_match = nullptr;
    double min_score = 1e9;

    // For horizontal navigation (Left/Right), check for sibling candidates on the same row band first
    if (dir == FocusDirection::Left || dir == FocusDirection::Right) {
        bool dir_right = (dir == FocusDirection::Right);

        // 1. First pass: look for candidates in the requested direction on the same row band
        for (View* candidate : focusable) {
            if (candidate == m_focused_view) continue;
            Rect cb = candidate->get_bounds();
            double cb_cx = cb.x + cb.width / 2.0;
            double cb_cy = cb.y + cb.height / 2.0;

            bool shares_row = (cur.y < cb.y + cb.height) && (cur.y + cur.height > cb.y);
            if (!shares_row) continue;

            if (dir_right ? (cb_cx > cur_cx) : (cb_cx < cur_cx)) {
                double primary_dist = dir_right ? (cb.x - (cur.x + cur.width)) : (cur.x - (cb.x + cb.width));
                double score = std::max(0.0, primary_dist) + 4.0 * std::abs(cb_cy - cur_cy);
                if (score < min_score) {
                    min_score = score;
                    best_match = candidate;
                }
            }
        }
    } else {
        // Vertical Navigation (Up / Down)
        bool dir_down = (dir == FocusDirection::Down);
        for (View* candidate : focusable) {
            if (candidate == m_focused_view) continue;
            Rect cb = candidate->get_bounds();
            double cb_cx = cb.x + cb.width / 2.0;
            double cb_cy = cb.y + cb.height / 2.0;

            double v_dist = dir_down ? (cb.y - (cur.y + cur.height)) : (cur.y - (cb.y + cb.height));
            double cy_delta = dir_down ? (cb_cy - cur_cy) : (cur_cy - cb_cy);

            if (cy_delta <= 0.0 && v_dist < 0.0) continue;

            double primary_dist = (v_dist >= 0.0) ? v_dist : (cy_delta * 0.5);
            double h_dist = std::abs(cb_cx - cur_cx);

            // Vertical distance is the dominant factor (8x weight), horizontal offset is tiebreaker
            double score = (8.0 * primary_dist) + h_dist;
            if (score < min_score) {
                min_score = score;
                best_match = candidate;
            }
        }
    }

    if (best_match) {
        set_focused_view(best_match);
        return true;
    }

    return false;
}

void Window::dispatch_key_event(const KeyPressEvent& event) {
    if (m_role != WindowRole::Popup) {
        if (Window* active_popup_win = PopupWindow::get_active_popup_window_for(this)) {
            if (active_popup_win != this && !active_popup_win->m_has_keyboard_focus) {
                active_popup_win->dispatch_key_event(event);
                return;
            }
        }
    }

    if (!m_popup_stack.empty()) {
        auto top = m_popup_stack.back();
        if (top.view && top.view->on_key(event)) {
            schedule_redraw();
            return;
        }
        if (event.pressed && event.keysym == XKB_KEY_Escape) {
            if (!top.popup || top.popup->is_dismiss_on_escape()) {
                pop_popup();
                return;
            }
        }
    }

    bool is_text_input = (m_focused_view && m_focused_view->captures_text_input());
    if (is_text_input) {
        // 1. Text input views receive typing and cursor navigation FIRST.
        // Single characters, hjkl, spaces, backspace, and text editing shortcuts (Ctrl+C, Ctrl+V, etc.)
        // are consumed directly by the active editor.
        if (m_focused_view->on_key(event)) {
            schedule_redraw();
            return;
        }

        if (event.pressed && m_close_on_escape && event.keysym == XKB_KEY_Escape) {
            if (m_on_close) m_on_close();
            close();
            return;
        }

        // 2. Unconsumed keys (e.g. Escape, Ctrl+S, Ctrl+Q, F11, Up/Down in search) bubble to window shortcuts
        if (m_on_shortcut) {
            if (m_on_shortcut(event)) {
                schedule_redraw();
                return;
            }
        }

        // 3. App-level general key handler receives unconsumed keys
        if (m_on_key) {
            m_on_key(event);
        }

        // Allow Tab / Shift+Tab focus traversal out of single-line text inputs (and Shift+Tab out of multiline)
        if (event.pressed && !event.has_ctrl() && !event.has_alt() &&
            (event.keysym == XKB_KEY_Tab || event.keysym == XKB_KEY_ISO_Left_Tab)) {
            if (event.has_shift()) {
                if (focus_prev()) {
                    schedule_redraw();
                    return;
                }
            } else {
                if (focus_next()) {
                    schedule_redraw();
                    return;
                }
            }
        }

        // Spatial navigation (arrows / hjkl) is explicitly suppressed during text input
        return;
    }

    // 3. Window Accelerators / Shortcuts (Pre-dispatch phase for non-text views)
    if (m_on_shortcut) {
        if (m_on_shortcut(event)) {
            schedule_redraw();
            return;
        }
    }

    if (m_focused_view) {
        if (m_focused_view->on_key(event)) {
            schedule_redraw();
            return;
        }
    }

    if (event.pressed && m_close_on_escape && event.keysym == XKB_KEY_Escape) {
        auto keep_alive = shared_from_this();
        if (m_on_close) {
            auto cb = m_on_close;
            cb();
        }
        close();
        return;
    }

    if (m_focused_view) {

        // When a view has focus and did not consume directional arrows, perform spatial navigation
        if (event.pressed && !event.has_ctrl() && !event.has_alt()) {
            if (event.keysym == XKB_KEY_Tab || event.keysym == XKB_KEY_ISO_Left_Tab) {
                if (event.has_shift()) {
                    if (focus_prev()) {
                        schedule_redraw();
                        return;
                    }
                } else {
                    if (focus_next()) {
                        schedule_redraw();
                        return;
                    }
                }
            }

            bool is_down = (event.keysym == XKB_KEY_Down || event.keysym == XKB_KEY_KP_Down ||
                            event.keysym == XKB_KEY_j || event.keysym == XKB_KEY_J);
            bool is_up = (event.keysym == XKB_KEY_Up || event.keysym == XKB_KEY_KP_Up ||
                          event.keysym == XKB_KEY_k || event.keysym == XKB_KEY_K);
            bool is_left = (event.keysym == XKB_KEY_Left || event.keysym == XKB_KEY_KP_Left ||
                            event.keysym == XKB_KEY_h || event.keysym == XKB_KEY_H);
            bool is_right = (event.keysym == XKB_KEY_Right || event.keysym == XKB_KEY_KP_Right ||
                             event.keysym == XKB_KEY_l || event.keysym == XKB_KEY_L);

            if (is_down) {
                if (focus_direction(FocusDirection::Down)) {
                    schedule_redraw();
                    return;
                }
            } else if (is_up) {
                if (focus_direction(FocusDirection::Up)) {
                    schedule_redraw();
                    return;
                }
            } else if (is_left) {
                if (focus_direction(FocusDirection::Left)) {
                    schedule_redraw();
                    return;
                }
            } else if (is_right) {
                if (focus_direction(FocusDirection::Right)) {
                    schedule_redraw();
                    return;
                }
            }
        }
    } else if (event.pressed && !event.has_ctrl() && !event.has_alt()) {
        if (event.keysym == XKB_KEY_Tab || event.keysym == XKB_KEY_ISO_Left_Tab) {
            bool focused = event.has_shift() ? focus_prev() : focus_next();
            if (focused) {
                schedule_redraw();
                return;
            }
        }
    }

    if (m_on_key) {
        m_on_key(event);
    }

    if (m_root_view) {
        if (m_root_view->on_key(event)) {
            schedule_redraw();
        }
    }
}

void Window::stop_key_repeat() {
    auto* engine = AppEngine::instance();
    if (m_repeat_delay_timer_id != 0) {
        if (engine) engine->cancel_delayed(m_repeat_delay_timer_id);
        m_repeat_delay_timer_id = 0;
    }
    if (m_repeat_interval_timer_id != 0) {
        if (engine) engine->cancel_timer(m_repeat_interval_timer_id);
        m_repeat_interval_timer_id = 0;
    }
    m_repeat_keycode = 0;
}

void Window::start_long_press_timer(int32_t touch_id, double x, double y) {
    cancel_long_press_timer();
    m_touch_down_x = x;
    m_touch_down_y = y;
    auto* engine = AppEngine::instance();
    if (!engine) return;
    std::weak_ptr<Window> weak_self = shared_from_this();
    m_long_press_timer_id = engine->post_delayed(500, [weak_self, touch_id]() {
        auto self = weak_self.lock();
        if (!self) return;
        self->m_long_press_timer_id = 0;
        if (!self->m_touch_active || self->m_primary_touch_id != touch_id || self->m_long_press_triggered) {
            return;
        }
        self->trigger_long_press();
    });
}

void Window::cancel_long_press_timer() {
    if (m_long_press_timer_id != 0) {
        if (auto* engine = AppEngine::instance()) {
            engine->cancel_delayed(m_long_press_timer_id);
        }
        m_long_press_timer_id = 0;
    }
}

void Window::trigger_long_press() {
    auto keep_alive = shared_from_this();
    m_long_press_triggered = true;

    const int rx = static_cast<int>(m_touch_down_x);
    const int ry = static_cast<int>(m_touch_down_y);

    // Cancel any active left-touch / left-press state before firing right-click
    if (!m_popup_stack.empty()) {
        auto entry = m_popup_stack.back();
        if (entry.view) {
            if (m_touch_consumed_by_view) {
                TouchEvent cancel_ev{ m_primary_touch_id, -1.0, -1.0, TouchPhase::Cancel, 0 };
                entry.view->on_touch(cancel_ev, entry.bounds);
            } else {
                entry.view->on_mouse_button(-1, -1, MouseButton::Left, false, entry.bounds);
            }
        }
    } else if (m_root_view) {
        if (m_touch_consumed_by_view) {
            TouchEvent cancel_ev{ m_primary_touch_id, -1.0, -1.0, TouchPhase::Cancel, 0 };
            m_root_view->on_touch(cancel_ev, m_allocated_content_bounds);
        } else {
            m_root_view->on_mouse_button(-1, -1, MouseButton::Left, false, m_allocated_content_bounds);
        }
    }
    m_touch_consumed_by_view = false;

    // Synthesize right-click (press + release) at the touch-down coordinates
    if (!m_popup_stack.empty()) {
        auto stack = m_popup_stack;
        int hit = -1;
        for (int i = static_cast<int>(stack.size()) - 1; i >= 0; --i) {
            if (stack[i].bounds.contains(rx, ry)) {
                hit = i;
                break;
            }
        }
        int target = (hit >= 0) ? hit : static_cast<int>(stack.size()) - 1;
        auto view = stack[target].view;
        Rect bounds = stack[target].bounds;
        if (view) {
            view->on_mouse_button(rx, ry, MouseButton::Right, true, bounds);
            view->on_mouse_button(rx, ry, MouseButton::Right, false, bounds);
        }
    } else {
        bool handled = false;
        auto root = m_root_view;
        Rect bounds = m_allocated_content_bounds;
        if (root) {
            handled = root->on_mouse_button(rx, ry, MouseButton::Right, true, bounds);
            root->on_mouse_button(rx, ry, MouseButton::Right, false, bounds);
        }
        if (!handled && m_on_context_click) {
            m_on_context_click(rx, ry);
        }
    }

    schedule_redraw();
}

void Window::handle_key_event(uint32_t keycode, bool pressed) {
    if (!m_xkb_state) return;

    xkb_keysym_t sym = xkb_state_key_get_one_sym(m_xkb_state, keycode);
    char utf8_buf[64] = {0};
    xkb_state_key_get_utf8(m_xkb_state, keycode, utf8_buf, sizeof(utf8_buf));

    KeyPressEvent event;
    event.keysym = sym;
    event.raw_code = keycode;
    event.utf8_text = utf8_buf;
    event.pressed = pressed;
    event.modifiers = m_modifiers;

    if (pressed) {
        stop_key_repeat();
        dispatch_key_event(event);

        bool can_repeat = (m_repeat_rate > 0 && m_repeat_delay > 0);
        if (can_repeat && m_xkb_keymap) {
            can_repeat = (xkb_keymap_key_repeats(m_xkb_keymap, keycode) != 0);
        }

        if (can_repeat) {
            m_repeat_keycode = keycode;
            m_repeat_event = event;
            m_repeat_event.is_repeat = true;

            int interval_ms = (m_repeat_rate > 0) ? std::max(10, 1000 / m_repeat_rate) : 40;
            auto* engine = AppEngine::instance();
            if (engine) {
                std::weak_ptr<Window> weak_self = weak_from_this();
                m_repeat_delay_timer_id = engine->post_delayed(m_repeat_delay, [weak_self, interval_ms]() {
                    auto self = weak_self.lock();
                    if (!self) return;
                    self->m_repeat_delay_timer_id = 0;
                    if (self->m_repeat_keycode == 0) return;

                    self->dispatch_key_event(self->m_repeat_event);

                    auto* eng = AppEngine::instance();
                    if (!eng || self->m_repeat_keycode == 0) return;
                    self->m_repeat_interval_timer_id = eng->add_repeating_timer(interval_ms, [weak_self]() {
                        auto s = weak_self.lock();
                        if (!s) return;
                        if (s->m_repeat_keycode == 0) {
                            s->stop_key_repeat();
                            return;
                        }
                        s->dispatch_key_event(s->m_repeat_event);
                    });
                });
            }
        }
    } else {
        if (keycode == m_repeat_keycode) {
            stop_key_repeat();
        }
        dispatch_key_event(event);
    }
}

} // namespace miqu
