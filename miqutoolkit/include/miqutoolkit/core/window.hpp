#pragma once

#include "miqutoolkit/view/view.hpp"
#include "miqutoolkit/view/layout_params.hpp"
#include "miqutoolkit/core/animator.hpp"
#include "miqutoolkit/core/shm_pool.hpp"
#include "miqutoolkit/core/types.hpp"
#include <wayland-client.h>
#include <xkbcommon/xkbcommon.h>
#include <memory>
#include <functional>
#include <string>

struct zwlr_layer_surface_v1;
struct zwlr_layer_surface_v1_listener;
struct xdg_surface;
struct xdg_surface_listener;
struct xdg_toplevel;
struct xdg_toplevel_listener;
struct xdg_popup;
struct xdg_popup_listener;
struct wl_cursor_theme;
struct ext_session_lock_surface_v1;
struct ext_session_lock_surface_v1_listener;
struct zwp_pointer_gesture_pinch_v1;
struct zwp_pointer_gesture_pinch_v1_listener;
struct wp_fractional_scale_v1;
struct wp_fractional_scale_v1_listener;
struct wp_viewport;

namespace miqu {

class AppEngine;
class PopupWindow;

enum class WindowRole {
    Toplevel,        // Standard desktop app window (xdg-shell)
    Popup,           // Floating popup window (xdg-shell xdg_popup)
    LayerOverlay,    // Modal overlays
    LayerTop,        // Top bar, panel
    LayerBottom,     // Bottom bar, dock
    LayerBackground, // Wallpaper
    SessionLock,     // ext-session-lock-v1 secure lock surface
};

class Window : public std::enable_shared_from_this<Window> {
public:
    Window();
    ~Window();

    bool init();
    void show();
    void close();
    void request_close();

    void set_content_view(std::shared_ptr<View> view);
    std::shared_ptr<View> get_content_view() const { return m_root_view; }

    void set_role(WindowRole role) { m_role = role; }
    WindowRole get_role() const { return m_role; }
    void set_title(std::string title) { m_title = std::move(title); }
    const std::string& get_title() const { return m_title; }
    void set_app_id(std::string app_id) { m_app_id = std::move(app_id); }
    const std::string& get_app_id() const { return m_app_id; }
    void set_layer_namespace(std::string ns) { m_layer_namespace = std::move(ns); }
    const std::string& get_layer_namespace() const { return m_layer_namespace; }

    // Popup (xdg_popup) configuration
    void set_popup_parent(Window* parent) { m_popup_parent = parent; }
    Window* get_popup_parent() const { return m_popup_parent; }
    void set_popup_anchor_rect(const Rect& rect) { m_popup_anchor_rect = rect; }
    void set_popup_anchor_top_right(bool top_right) { m_popup_anchor_top_right = top_right; }
    void set_popup_grab(bool grab) { m_popup_grab = grab; }
    struct xdg_surface* get_xdg_surface() const { return m_xdg_surface; }
    struct zwlr_layer_surface_v1* get_layer_surface() const { return m_layer_surface; }
    uint32_t get_last_input_serial() const { return m_last_input_serial; }
    static uint32_t get_last_global_input_serial() { return s_last_global_input_serial; }

    void set_keyboard_interactive(bool interactive) { m_kb_interactive = interactive; }
    void set_exclusive_zone(int32_t zone) { m_exclusive_zone = zone; }
    void set_preferred_size(int w, int h) { m_width = w; m_height = h; }
    void set_content_size(int w, int h) {
        m_content_w = w;
        m_content_h = h;
        if (w > 0) m_width = w;
        if (h > 0) m_height = h;
    }
    void set_anchors(uint32_t anchors) {
        m_anchors = anchors;
    }
    uint32_t get_anchors() const { return m_anchors; }
    void set_output(struct wl_output* output) { m_output = output; }
    struct wl_output* get_output() const { return m_output; }

    void set_content_gravity(Gravity gravity) { m_content_gravity = gravity; }
    Gravity get_content_gravity() const { return m_content_gravity; }
    void set_content_margin(const Margin& margin) { m_content_margin = margin; }
    const Margin& get_content_margin() const { return m_content_margin; }

    // Backdrop & Modal options
    [[deprecated("dim_backdrop is no longer supported; overlays are native compact surfaces")]]
    void set_dim_backdrop([[maybe_unused]] bool dim) {}
    bool is_dim_backdrop() const { return false; }
    void set_close_on_click_outside(bool close) { m_close_on_click_outside = close; }
    bool is_close_on_click_outside() const { return m_close_on_click_outside; }
    void set_close_on_escape(bool close) { m_close_on_escape = close; }
    bool is_close_on_escape() const { return m_close_on_escape; }

    // Background & Transparency options
    void set_background_color(const Color& col) { m_background_color = col; m_has_custom_bg = true; }
    const Color& get_background_color() const { return m_background_color; }
    void set_transparent(bool trans) { m_transparent = trans; }
    void set_busy(bool busy);
    bool is_busy() const { return m_busy_cursor; }
    bool is_transparent() const { return m_transparent; }

    void schedule_redraw();
    void refresh_theme();
    AnimationController& animator() { return m_animator; }
    uint64_t animate(float from, float to, int duration_ms, Easing easing,
                     AnimationController::UpdateFn on_update,
                     AnimationController::DoneFn on_done = nullptr);
    std::shared_ptr<View> root_view() const { return m_root_view; }

    void set_on_close(std::function<void()> cb) { m_on_close = std::move(cb); }
    void set_on_key(std::function<void(const KeyPressEvent&)> cb) { m_on_key = std::move(cb); }
    void set_on_shortcut(std::function<bool(const KeyPressEvent&)> cb) { m_on_shortcut = std::move(cb); }
    const std::function<bool(const KeyPressEvent&)>& get_on_shortcut() const { return m_on_shortcut; }
    void set_on_context_click_listener(std::function<void(int x, int y)> cb) { m_on_context_click = std::move(cb); }
    void set_on_keyboard_enter(std::function<void()> cb) { m_on_keyboard_enter = std::move(cb); }
    void set_on_keyboard_leave(std::function<void()> cb) { m_on_keyboard_leave = std::move(cb); }

    int get_width() const { return m_width; }
    int get_height() const { return m_height; }
    // Popup overlay support
    void show_popup(std::shared_ptr<PopupWindow> popup);
    void show_popup(std::shared_ptr<View> popup, const Rect& bounds);
    void push_popup(std::shared_ptr<PopupWindow> popup);
    void pop_popup();
    void dismiss_popup_from(const std::shared_ptr<PopupWindow>& popup);
    void dismiss_popup();
    bool has_popup() const { return !m_popup_stack.empty(); }
    std::shared_ptr<PopupWindow> get_active_popup() const {
        return m_popup_stack.empty() ? nullptr : m_popup_stack.back().popup;
    }
    std::shared_ptr<View> get_popup() const {
        return m_popup_stack.empty() ? nullptr : m_popup_stack.back().view;
    }
    const Rect& get_popup_bounds() const {
        static const Rect empty;
        return m_popup_stack.empty() ? empty : m_popup_stack.back().bounds;
    }

    // Tooltip overlay support
    void show_tooltip_overlay(std::shared_ptr<View> tooltip, const Rect& bounds);
    void dismiss_tooltip_overlay();
    bool has_tooltip_overlay() const { return m_tooltip_view != nullptr; }

    void update_seat_capabilities(uint32_t caps);

    // Focus Management & Traversal
    void set_focus_enabled(bool enabled) {
        m_focus_enabled = enabled;
        if (!m_focus_enabled && m_focused_view) {
            clear_focus();
        }
    }
    bool is_focus_enabled() const { return m_focus_enabled; }

    void set_focused_view(View* view);
    void clear_focus();
    View* get_focused_view() const { return m_focused_view; }
    bool focus_next();
    bool focus_prev();
    bool focus_direction(FocusDirection dir);
    void notify_focus_ring_drawn() { m_focus_ring_drawn = true; }
    void notify_view_destroyed(View* view);

    uint32_t get_modifiers() const { return m_modifiers; }
    void set_modifiers(uint32_t mods) { m_modifiers = mods; }
    bool has_ctrl() const { return (m_modifiers & static_cast<uint32_t>(KeyboardModifier::Control)) != 0; }
    bool has_shift() const { return (m_modifiers & static_cast<uint32_t>(KeyboardModifier::Shift)) != 0; }
    bool has_alt() const { return (m_modifiers & static_cast<uint32_t>(KeyboardModifier::Alt)) != 0; }

    double get_last_pointer_x() const { return m_last_x; }
    double get_last_pointer_y() const { return m_last_y; }
    bool is_pointer_inside() const { return m_pointer_inside; }

    void dispatch_key_event(const KeyPressEvent& event);

private:
    void render_frame();

    static const struct ::zwlr_layer_surface_v1_listener s_layer_surface_listener;
    static const struct ::xdg_surface_listener s_xdg_surface_listener;
    static const struct ::xdg_toplevel_listener s_xdg_toplevel_listener;
    static const struct ::xdg_popup_listener s_xdg_popup_listener;
    static const struct wl_pointer_listener s_pointer_listener;
    static const struct wl_keyboard_listener s_keyboard_listener;
    static const struct wl_touch_listener s_touch_listener;
    static const struct wl_callback_listener s_frame_listener;

    WindowRole m_role = WindowRole::Toplevel;
    std::string m_title = "miqutoolkit";
    std::string m_app_id = "org.miqu.app";
    std::string m_layer_namespace;

    bool m_kb_interactive = true;
    int32_t m_exclusive_zone = -1;
    uint32_t m_anchors = 0;

    int m_width = 800;
    int m_height = 600;
    int m_content_w = 0;
    int m_content_h = 0;
    Gravity m_content_gravity = Gravity::Center;
    Margin m_content_margin{};
    bool m_close_on_click_outside = false;
    bool m_close_on_escape = false;
    Color m_background_color;
    bool m_has_custom_bg = false;
    bool m_transparent = false;
    bool m_pointer_inside = false;

    bool m_configured = false;
    bool m_needs_redraw = false;
    bool m_rendering = false;
    bool m_focus_enabled = true;
    bool m_has_keyboard_focus = false;
    View* m_focused_view = nullptr;
    bool m_focus_ring_drawn = false;
    Rect m_allocated_content_bounds;

    struct wl_surface* m_surface = nullptr;
    struct wp_fractional_scale_v1* m_fractional_scale = nullptr;
    struct wp_viewport* m_viewport = nullptr;
    double m_scale = 1.0;
    void update_scale(double new_scale);
    static const struct ::wl_surface_listener s_surface_listener;
    static const struct ::wp_fractional_scale_v1_listener s_fractional_scale_listener;
    struct wl_output* m_output = nullptr;
    struct zwlr_layer_surface_v1* m_layer_surface = nullptr;
    struct ext_session_lock_surface_v1* m_session_lock_surface = nullptr;
    struct xdg_surface* m_xdg_surface = nullptr;
    struct xdg_toplevel* m_xdg_toplevel = nullptr;
    struct xdg_popup* m_xdg_popup = nullptr;
    Window* m_popup_parent = nullptr;
    Rect m_popup_anchor_rect{};
    bool m_popup_anchor_top_right = false;
    bool m_popup_grab = true;
    uint32_t m_last_input_serial = 0;
    static uint32_t s_last_global_input_serial;
    static uint32_t s_last_grab_serial;
    static struct wl_surface* s_last_grab_surface;
    static bool s_pointer_button_down;
    static bool s_touch_down;
    static const struct ::ext_session_lock_surface_v1_listener s_lock_surface_listener;
    struct wl_pointer* m_pointer = nullptr;
    struct zwp_pointer_gesture_pinch_v1* m_pinch_gesture = nullptr;
    static const struct ::zwp_pointer_gesture_pinch_v1_listener s_pinch_listener;
    struct wl_keyboard* m_keyboard = nullptr;
    struct wl_touch* m_touch = nullptr;
    std::vector<int32_t> m_active_touch_ids;
    int32_t m_primary_touch_id = -1;
    bool m_touch_active = false;
    bool m_touch_consumed_by_view = false;
    bool m_long_press_triggered = false;
    double m_touch_down_x = 0.0;
    double m_touch_down_y = 0.0;
    uint64_t m_long_press_timer_id = 0;
    struct wl_callback* m_frame_callback = nullptr;
    struct wl_cursor_theme* m_cursor_theme = nullptr;
    struct wl_surface* m_cursor_surface = nullptr;
    uint32_t m_pointer_enter_serial = 0;
    bool m_busy_cursor = false;
    PointerShape m_pointer_shape = PointerShape::Default;
    AnimationController m_animator;

    void update_cursor(uint32_t serial);

    struct xkb_context* m_xkb_ctx = nullptr;
    struct xkb_keymap* m_xkb_keymap = nullptr;
    struct xkb_state* m_xkb_state = nullptr;
    uint32_t m_modifiers = 0;
    uint32_t m_last_axis_source = 0; // WL_POINTER_AXIS_SOURCE_* (0 = unknown/wheel default)
    bool m_has_pending_axis = false;
    double m_pending_axis_dx = 0.0;
    double m_pending_axis_dy = 0.0;
    bool m_has_pending_axis_stop = false;

    std::unique_ptr<ShmPool> m_shm_pool;
    std::shared_ptr<View> m_root_view;
    struct PopupEntry {
        std::shared_ptr<PopupWindow> popup;
        std::shared_ptr<View> view;
        Rect bounds;
    };
    std::vector<PopupEntry> m_popup_stack;
    std::vector<std::weak_ptr<Window>> m_child_popups;
    std::shared_ptr<View> m_tooltip_view;
    Rect m_tooltip_bounds;

    std::function<void()> m_on_close;
    std::function<void(const KeyPressEvent&)> m_on_key;
    std::function<bool(const KeyPressEvent&)> m_on_shortcut;
    std::function<void(int x, int y)> m_on_context_click;
    std::function<void()> m_on_keyboard_enter;
    std::function<void()> m_on_keyboard_leave;

    double m_last_x = 0;
    double m_last_y = 0;

    void handle_key_event(uint32_t keycode, bool pressed);
    void stop_key_repeat();
    void start_long_press_timer(int32_t touch_id, double x, double y);
    void cancel_long_press_timer();
    void trigger_long_press();

    int32_t m_repeat_rate = 25;
    int32_t m_repeat_delay = 400;
    uint32_t m_repeat_keycode = 0;
    uint64_t m_repeat_delay_timer_id = 0;
    uint64_t m_repeat_interval_timer_id = 0;
    KeyPressEvent m_repeat_event;
};

class WindowBuilder : public std::enable_shared_from_this<WindowBuilder> {
public:
    WindowBuilder() : m_window(std::make_shared<Window>()) {}

    static std::shared_ptr<WindowBuilder> create() {
        return std::make_shared<WindowBuilder>();
    }

    std::shared_ptr<WindowBuilder> role(WindowRole r) {
        m_window->set_role(r);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> title(std::string t) {
        m_window->set_title(std::move(t));
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> appId(std::string id) {
        m_window->set_app_id(std::move(id));
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> layerNamespace(std::string ns) {
        m_window->set_layer_namespace(std::move(ns));
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> popupParent(Window* parent) {
        m_window->set_popup_parent(parent);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> popupAnchorRect(const Rect& rect) {
        m_window->set_popup_anchor_rect(rect);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> popupAnchorTopRight(bool top_right = true) {
        m_window->set_popup_anchor_top_right(top_right);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> popupGrab(bool grab = true) {
        m_window->set_popup_grab(grab);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> keyboardInteractive(bool kb = true) {
        m_window->set_keyboard_interactive(kb);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> focusEnabled(bool enabled = true) {
        m_window->set_focus_enabled(enabled);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> exclusiveZone(int32_t zone) {
        m_window->set_exclusive_zone(zone);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> preferredSize(int w, int h) {
        m_window->set_preferred_size(w, h);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> contentSize(int w, int h) {
        m_window->set_content_size(w, h);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> contentGravity(Gravity g) {
        m_window->set_content_gravity(g);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> contentMargin(const Margin& m) {
        m_window->set_content_margin(m);
        return shared_from_this();
    }

    [[deprecated("dim_backdrop is no longer supported; overlays are native compact surfaces")]]
    std::shared_ptr<WindowBuilder> dimBackdrop([[maybe_unused]] bool dim = true) {
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> backgroundColor(const Color& col) {
        m_window->set_background_color(col);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> transparent(bool trans = true) {
        m_window->set_transparent(trans);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> closeOnClickOutside(bool close = true) {
        m_window->set_close_on_click_outside(close);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> closeOnEscape(bool close = true) {
        m_window->set_close_on_escape(close);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> anchors(uint32_t a) {
        m_window->set_anchors(a);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> output(struct wl_output* out) {
        m_window->set_output(out);
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> contentView(std::shared_ptr<View> v) {
        m_window->set_content_view(std::move(v));
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> onClose(std::function<void()> cb) {
        m_window->set_on_close(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> onKey(std::function<void(const KeyPressEvent&)> cb) {
        m_window->set_on_key(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> onShortcut(std::function<bool(const KeyPressEvent&)> cb) {
        m_window->set_on_shortcut(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> onContextClick(std::function<void(int x, int y)> cb) {
        m_window->set_on_context_click_listener(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> onKeyboardEnter(std::function<void()> cb) {
        m_window->set_on_keyboard_enter(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<WindowBuilder> onKeyboardLeave(std::function<void()> cb) {
        m_window->set_on_keyboard_leave(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<Window> build() {
        if (m_window->init()) {
            return m_window;
        }
        return nullptr;
    }

private:
    std::shared_ptr<Window> m_window;
};

} // namespace miqu
