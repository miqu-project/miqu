#pragma once

#include <miqutoolkit/miqutoolkit.hpp>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace miqu {

class ZoomableImageView : public ImageView {
public:
    ZoomableImageView() = default;

    void set_on_zoom_changed(std::function<void(double)> cb) {
        m_on_zoom_changed = std::move(cb);
    }

    void set_on_context_menu(std::function<void(int, int)> cb) {
        m_on_context_menu = std::move(cb);
    }

    void set_intrinsic_size(int w, int h) {
        m_intrinsic_w = w;
        m_intrinsic_h = h;
    }

    bool on_mouse_move(int lx, int ly, const Rect& bounds) override {
        m_last_lx = lx;
        m_last_ly = ly;
        if (m_dragging) {
            double nx = m_drag_start_pan_x + (lx - m_drag_start_x);
            double ny = m_drag_start_pan_y + (ly - m_drag_start_y);
            apply_clamped_pan(nx, ny, bounds);
            return true;
        }
        return false;
    }

    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override {
        if (!is_visible() || !is_enabled()) return false;
        m_last_lx = lx;
        m_last_ly = ly;

        if (button == MouseButton::Right && pressed) {
            if (bounds.contains(Point(lx, ly)) && m_on_context_menu) {
                m_on_context_menu(lx, ly);
                return true;
            }
        }

        if (button == MouseButton::Left) {
            if (pressed) {
                if (!bounds.contains(Point(lx, ly))) return false;
                if (handle_tap_or_start_drag(lx, ly, bounds)) {
                    return true;
                }
            } else if (m_dragging) {
                m_dragging = false;
                return true;
            }
        }
        return ImageView::on_mouse_button(lx, ly, button, pressed, bounds);
    }

    bool on_scroll_2d(double dx, double dy, uint32_t axis_source = 0) override {
        if (!is_visible() || !is_enabled()) return false;
        const Rect& bounds = get_bounds();

        bool ctrl_held = (get_window() && get_window()->has_ctrl());

        // WL_POINTER_AXIS_SOURCE_FINGER == 1: two-finger touchpad pan (unless Ctrl is held to zoom)
        if (axis_source == 1 && !ctrl_held) {
            if (get_zoom() <= 1.001) {
                // At fit level: two-finger scroll also zooms (centered on view)
                if (std::abs(dy) < 1e-4) return false;
                double factor = std::pow(1.12, -dy / 10.0);
                double anchor_x = bounds.x + bounds.width / 2.0;
                double anchor_y = bounds.y + bounds.height / 2.0;
                zoom_at(get_zoom() * factor, anchor_x, anchor_y, bounds);
                return true;
            }
            apply_clamped_pan(get_pan_x() - dx, get_pan_y() - dy, bounds);
            return true;
        }

        // Mouse wheel / Ctrl+touchpad: zoom centered on cursor
        if (std::abs(dy) < 1e-4) return false;
        double factor = std::pow(1.12, -dy / 10.0);
        double anchor_x = (m_last_lx >= 0) ? m_last_lx : (bounds.x + bounds.width / 2.0);
        double anchor_y = (m_last_ly >= 0) ? m_last_ly : (bounds.y + bounds.height / 2.0);
        zoom_at(get_zoom() * factor, anchor_x, anchor_y, bounds);
        return true;
    }

    bool on_pinch_begin(int lx, int ly, uint32_t /*fingers*/) override {
        if (!is_visible() || !is_enabled()) return false;
        m_dragging = false;
        m_pinch_active = true;
        m_pinch_start_zoom = get_zoom();
        m_pinch_start_pan_x = get_pan_x();
        m_pinch_start_pan_y = get_pan_y();
        m_pinch_anchor_x = lx;
        m_pinch_anchor_y = ly;
        m_pinch_accum_dx = 0.0;
        m_pinch_accum_dy = 0.0;
        return true;
    }

    bool on_pinch_update(int /*lx*/, int /*ly*/, double scale, double dx, double dy) override {
        if (!m_pinch_active) return false;
        if (!std::isfinite(scale) || scale <= 0.0) return false;
        m_pinch_accum_dx += dx;
        m_pinch_accum_dy += dy;

        apply_pinch_transform(m_pinch_start_zoom, m_pinch_start_pan_x, m_pinch_start_pan_y,
                              m_pinch_anchor_x, m_pinch_anchor_y, scale,
                              m_pinch_accum_dx, m_pinch_accum_dy, get_bounds());
        return true;
    }

    bool on_pinch_end(bool cancelled) override {
        if (!m_pinch_active) return false;
        m_pinch_active = false;
        if (cancelled) {
            set_zoom_and_pan(m_pinch_start_zoom, m_pinch_start_pan_x, m_pinch_start_pan_y, get_bounds());
        }
        return true;
    }

    bool on_touch(const TouchEvent& event, const Rect& bounds) override {
        if (!is_visible() || !is_enabled()) return false;
        const int lx = static_cast<int>(event.x);
        const int ly = static_cast<int>(event.y);

        auto find_point = [&](int32_t id) -> TouchPoint* {
            for (auto& pt : m_touch_points) {
                if (pt.id == id) return &pt;
            }
            return nullptr;
        };

        auto begin_touch_pinch = [&]() {
            if (m_touch_points.size() < 2) return;
            const auto& p0 = m_touch_points[0];
            const auto& p1 = m_touch_points[1];
            m_dragging = false;
            m_touch_pinch_active = true;
            m_touch_pinch_start_dist = std::hypot(p1.x - p0.x, p1.y - p0.y);
            m_touch_pinch_start_mid_x = (p0.x + p1.x) * 0.5;
            m_touch_pinch_start_mid_y = (p0.y + p1.y) * 0.5;
            m_touch_pinch_start_zoom = get_zoom();
            m_touch_pinch_start_pan_x = get_pan_x();
            m_touch_pinch_start_pan_y = get_pan_y();
        };

        switch (event.phase) {
            case TouchPhase::Down: {
                if (m_touch_points.empty() && !bounds.contains(Point(lx, ly))) {
                    return false;
                }
                if (auto* existing = find_point(event.id)) {
                    existing->x = event.x;
                    existing->y = event.y;
                } else {
                    m_touch_points.push_back({event.id, event.x, event.y});
                }

                if (m_touch_points.size() == 1) {
                    m_touch_pinch_active = false;
                    m_last_lx = lx;
                    m_last_ly = ly;
                    handle_tap_or_start_drag(lx, ly, bounds);
                } else if (m_touch_points.size() >= 2) {
                    begin_touch_pinch();
                }
                return true;
            }
            case TouchPhase::Motion: {
                if (auto* pt = find_point(event.id)) {
                    pt->x = event.x;
                    pt->y = event.y;
                } else {
                    return false;
                }

                if (m_touch_points.size() >= 2) {
                    if (!m_touch_pinch_active) {
                        begin_touch_pinch();
                        return true;
                    }
                    const auto& p0 = m_touch_points[0];
                    const auto& p1 = m_touch_points[1];
                    double dist = std::hypot(p1.x - p0.x, p1.y - p0.y);
                    double mid_x = (p0.x + p1.x) * 0.5;
                    double mid_y = (p0.y + p1.y) * 0.5;
                    if (m_touch_pinch_start_dist < 8.0) {
                        m_touch_pinch_start_dist = dist;
                        m_touch_pinch_start_mid_x = mid_x;
                        m_touch_pinch_start_mid_y = mid_y;
                        m_touch_pinch_start_zoom = get_zoom();
                        m_touch_pinch_start_pan_x = get_pan_x();
                        m_touch_pinch_start_pan_y = get_pan_y();
                        return true;
                    }
                    double scale = std::max(0.01, dist / m_touch_pinch_start_dist);
                    apply_pinch_transform(m_touch_pinch_start_zoom, m_touch_pinch_start_pan_x, m_touch_pinch_start_pan_y,
                                          m_touch_pinch_start_mid_x, m_touch_pinch_start_mid_y, scale,
                                          mid_x - m_touch_pinch_start_mid_x, mid_y - m_touch_pinch_start_mid_y, bounds);
                    return true;
                }

                m_last_lx = lx;
                m_last_ly = ly;
                if (m_dragging) {
                    double nx = m_drag_start_pan_x + (lx - m_drag_start_x);
                    double ny = m_drag_start_pan_y + (ly - m_drag_start_y);
                    apply_clamped_pan(nx, ny, bounds);
                }
                return true;
            }
            case TouchPhase::Up: {
                m_touch_points.erase(
                    std::remove_if(m_touch_points.begin(), m_touch_points.end(),
                                   [&](const TouchPoint& pt) { return pt.id == event.id; }),
                    m_touch_points.end());
                m_touch_pinch_active = false;
                if (m_touch_points.size() == 1 && get_zoom() > 1.001) {
                    m_dragging = true;
                    m_drag_start_x = static_cast<int>(m_touch_points[0].x);
                    m_drag_start_y = static_cast<int>(m_touch_points[0].y);
                    m_drag_start_pan_x = get_pan_x();
                    m_drag_start_pan_y = get_pan_y();
                } else if (m_touch_points.empty()) {
                    m_dragging = false;
                }
                return true;
            }
            case TouchPhase::Cancel: {
                m_touch_points.clear();
                m_touch_pinch_active = false;
                m_dragging = false;
                return true;
            }
        }
        return false;
    }

    void zoom_by(double factor) {
        const Rect& bounds = get_bounds();
        double cx = 0.0, cy = 0.0;
        content_center(bounds, cx, cy);
        zoom_at(get_zoom() * factor, cx, cy, bounds);
    }

    void zoom_to_fit() {
        set_zoom_and_pan(1.0, 0.0, 0.0, get_bounds());
    }

    void zoom_to_native() {
        const Rect& bounds = get_bounds();
        double base = base_scale(bounds);
        if (base > 1e-6) {
            double cx = 0.0, cy = 0.0;
            content_center(bounds, cx, cy);
            zoom_at(1.0 / base, cx, cy, bounds);
        }
    }

    void pan_by(double dx, double dy) {
        if (get_zoom() <= 1.001) return;
        apply_clamped_pan(get_pan_x() + dx, get_pan_y() + dy, get_bounds());
    }

private:
    struct TouchPoint {
        int32_t id = 0;
        double x = 0.0;
        double y = 0.0;
    };

    bool handle_tap_or_start_drag(int lx, int ly, const Rect& bounds) {
        auto now = std::chrono::steady_clock::now();
        auto dt = std::chrono::duration_cast<std::chrono::milliseconds>(now - m_last_click_time).count();
        int dx = lx - m_last_click_x;
        int dy = ly - m_last_click_y;
        m_last_click_time = now;
        m_last_click_x = lx;
        m_last_click_y = ly;

        if (dt > 0 && dt < 320 && (dx * dx + dy * dy) <= 64) {
            m_dragging = false;
            if (get_zoom() > 1.05) {
                zoom_to_fit();
            } else {
                zoom_at(2.5, lx, ly, bounds);
            }
            return true;
        }

        if (get_zoom() > 1.001) {
            m_dragging = true;
            m_drag_start_x = lx;
            m_drag_start_y = ly;
            m_drag_start_pan_x = get_pan_x();
            m_drag_start_pan_y = get_pan_y();
            return true;
        }
        return false;
    }

    void apply_pinch_transform(double start_zoom, double start_pan_x, double start_pan_y,
                               double anchor_x, double anchor_y, double scale,
                               double pan_dx, double pan_dy, const Rect& bounds) {
        double target_zoom = std::clamp(start_zoom * scale, 1.0, max_zoom(bounds));
        double ratio = (start_zoom > 1e-6) ? (target_zoom / start_zoom) : 1.0;

        double cx = 0.0, cy = 0.0;
        content_center(bounds, cx, cy);
        double ox = anchor_x - cx;
        double oy = anchor_y - cy;

        double new_pan_x = ox - (ox - start_pan_x) * ratio + pan_dx;
        double new_pan_y = oy - (oy - start_pan_y) * ratio + pan_dy;
        set_zoom_and_pan(target_zoom, new_pan_x, new_pan_y, bounds);
    }

    void content_rect(const Rect& bounds, double& x, double& y, double& w, double& h) const {
        const Padding& p = get_padding();
        x = bounds.x + p.left;
        y = bounds.y + p.top;
        w = std::max(1, bounds.width - p.left - p.right);
        h = std::max(1, bounds.height - p.top - p.bottom);
    }

    void content_center(const Rect& bounds, double& cx, double& cy) const {
        double x = 0.0, y = 0.0, w = 1.0, h = 1.0;
        content_rect(bounds, x, y, w, h);
        cx = x + w / 2.0;
        cy = y + h / 2.0;
    }

    void image_dims(int& sw, int& sh) const {
        sw = m_intrinsic_w > 0 ? m_intrinsic_w : get_source_width();
        sh = m_intrinsic_h > 0 ? m_intrinsic_h : get_source_height();
    }

    double base_scale(const Rect& bounds) const {
        int sw = 0, sh = 0;
        image_dims(sw, sh);
        if (sw <= 0 || sh <= 0) return 1.0;
        double x = 0.0, y = 0.0, w = 1.0, h = 1.0;
        content_rect(bounds, x, y, w, h);
        return std::min(w / sw, h / sh);
    }

    double max_zoom(const Rect& bounds) const {
        double base = base_scale(bounds);
        return std::max(16.0, 8.0 / std::max(base, 1e-4));
    }

    void clamp_pan(double zoom, double& px, double& py, const Rect& bounds) const {
        if (zoom <= 1.001) {
            px = 0.0;
            py = 0.0;
            return;
        }
        int sw = 0, sh = 0;
        image_dims(sw, sh);
        if (sw <= 0 || sh <= 0) return;

        double x = 0.0, y = 0.0, w = 1.0, h = 1.0;
        content_rect(bounds, x, y, w, h);
        double base = std::min(w / sw, h / sh);
        double scaled_w = sw * base * zoom;
        double scaled_h = sh * base * zoom;
        double max_x = std::max(0.0, (scaled_w - w) / 2.0);
        double max_y = std::max(0.0, (scaled_h - h) / 2.0);
        px = std::clamp(px, -max_x, max_x);
        py = std::clamp(py, -max_y, max_y);
    }

    void set_zoom_and_pan(double zoom, double px, double py, const Rect& bounds) {
        double clamped_zoom = std::clamp(zoom, 1.0, max_zoom(bounds));
        clamp_pan(clamped_zoom, px, py, bounds);
        bool changed = std::abs(get_zoom() - clamped_zoom) > 1e-4;
        set_zoom(clamped_zoom);
        set_pan(px, py);
        if (changed && m_on_zoom_changed) {
            m_on_zoom_changed(clamped_zoom);
        }
    }

    void apply_clamped_pan(double px, double py, const Rect& bounds) {
        double z = get_zoom();
        clamp_pan(z, px, py, bounds);
        set_pan(px, py);
    }

    void zoom_at(double new_zoom, double anchor_x, double anchor_y, const Rect& bounds) {
        double old_zoom = get_zoom();
        double clamped_zoom = std::clamp(new_zoom, 1.0, max_zoom(bounds));
        double ratio = (old_zoom > 1e-6) ? (clamped_zoom / old_zoom) : 1.0;

        double cx = 0.0, cy = 0.0;
        content_center(bounds, cx, cy);
        double ox = anchor_x - cx;
        double oy = anchor_y - cy;

        double new_pan_x = ox - (ox - get_pan_x()) * ratio;
        double new_pan_y = oy - (oy - get_pan_y()) * ratio;
        set_zoom_and_pan(clamped_zoom, new_pan_x, new_pan_y, bounds);
    }

    int m_intrinsic_w = 0;
    int m_intrinsic_h = 0;
    int m_last_lx = -1;
    int m_last_ly = -1;

    bool m_dragging = false;
    int m_drag_start_x = 0;
    int m_drag_start_y = 0;
    double m_drag_start_pan_x = 0.0;
    double m_drag_start_pan_y = 0.0;

    std::chrono::steady_clock::time_point m_last_click_time{};
    int m_last_click_x = 0;
    int m_last_click_y = 0;

    bool m_pinch_active = false;
    double m_pinch_start_zoom = 1.0;
    double m_pinch_start_pan_x = 0.0;
    double m_pinch_start_pan_y = 0.0;
    double m_pinch_anchor_x = 0.0;
    double m_pinch_anchor_y = 0.0;
    double m_pinch_accum_dx = 0.0;
    double m_pinch_accum_dy = 0.0;

    std::vector<TouchPoint> m_touch_points;
    bool m_touch_pinch_active = false;
    double m_touch_pinch_start_dist = 0.0;
    double m_touch_pinch_start_mid_x = 0.0;
    double m_touch_pinch_start_mid_y = 0.0;
    double m_touch_pinch_start_zoom = 1.0;
    double m_touch_pinch_start_pan_x = 0.0;
    double m_touch_pinch_start_pan_y = 0.0;

    std::function<void(double)> m_on_zoom_changed;
    std::function<void(int, int)> m_on_context_menu;
};

class HoverCardView : public CardView {
public:
    HoverCardView() {
        update_visual_state();
    }
    ~HoverCardView() override = default;

    void set_default_background(const Color& bg) {
        m_default_bg = bg;
        update_visual_state();
    }

    void set_enabled(bool enabled) {
        if (m_enabled == enabled) return;
        m_enabled = enabled;
        if (!m_enabled) m_hovered = false;
        update_visual_state();
        request_redraw();
    }
    bool is_enabled() const { return m_enabled; }

    bool on_mouse_move(int lx, int ly, const Rect& bounds) override {
        bool was_hovered = m_hovered;
        m_hovered = m_enabled && bounds.contains(Point(lx, ly));
        if (m_hovered != was_hovered) {
            update_visual_state();
            request_redraw();
        }
        CardView::on_mouse_move(lx, ly, bounds);
        return (m_hovered != was_hovered) || m_hovered;
    }

private:
    void update_visual_state() {
        auto config = Config::get();
        if (m_enabled && m_hovered) {
            Color hover_col = config ? config->colors.on_surface.with_alpha(0.08f) : Color(1, 1, 1, 0.08f);
            set_card_background_color(hover_col);
            set_stroke(0, Color::transparent());
            set_style(CardStyle::Filled);
        } else {
            set_card_background_color(m_default_bg);
            set_stroke(0, Color::transparent());
            set_style(CardStyle::Filled);
        }
    }

    bool m_enabled = true;
    bool m_hovered = false;
    Color m_default_bg = Color::transparent();
};

class HoverCardViewBuilder : public std::enable_shared_from_this<HoverCardViewBuilder> {
public:
    HoverCardViewBuilder() : m_view(std::make_shared<HoverCardView>()) {}

    static std::shared_ptr<HoverCardViewBuilder> create() {
        return std::make_shared<HoverCardViewBuilder>();
    }

    std::shared_ptr<HoverCardViewBuilder> cornerRadius(int radius) {
        m_view->set_radius(radius);
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> elevation(double elev) {
        m_view->set_elevation(elev);
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> defaultBackground(const Color& bg) {
        m_view->set_default_background(bg);
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> tooltip(std::string text) {
        m_view->set_tooltip(std::move(text));
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> tooltipShortcut(std::string shortcut) {
        m_view->set_tooltip_shortcut(std::move(shortcut));
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> addView(std::shared_ptr<View> child) {
        m_view->add_view(std::move(child));
        return shared_from_this();
    }

    std::shared_ptr<HoverCardView> build() {
        return m_view;
    }

private:
    std::shared_ptr<HoverCardView> m_view;
};

class CommandIconView : public View {
public:
    explicit CommandIconView(std::string icon_name)
        : m_icon_name(std::move(icon_name)) {
        m_image.set_image_resource(m_icon_name);
        m_image.set_target_size(20);
        m_image.set_fit_mode(FitMode::Contain);
        m_image.set_auto_tint(true);
    }

    void set_enabled(bool enabled) {
        if (m_enabled == enabled) return;
        m_enabled = enabled;
        m_image.set_alpha(m_enabled ? 1.0f : 0.32f);
        request_redraw();
    }

    void set_active(bool active) {
        if (m_active == active) return;
        m_active = active;
        request_redraw();
    }

    void invalidate_cache() {
        m_image.invalidate_surface_cache();
        request_redraw();
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;

        Color tint = config->colors.on_surface.with_alpha(0.88f);
        if (!m_enabled) {
            tint = config->colors.on_surface_variant.with_alpha(0.32f);
        } else if (m_active) {
            tint = config->colors.primary;
        }
        m_image.set_tint_color(tint);
        m_image.set_alpha(m_enabled ? 1.0f : 0.32f);

        constexpr int kSz = 20;
        int ix = bounds.x + (bounds.width - kSz) / 2;
        int iy = bounds.y + (bounds.height - kSz) / 2;
        m_image.draw(cr, Rect(ix, iy, kSz, kSz));
    }

    Size measure_size() const override { return Size(20, 20); }
    Size measure_size(int) const override { return measure_size(); }

private:
    bool m_enabled = true;
    bool m_active = false;
    std::string m_icon_name;
    ImageView m_image;
};

} // namespace miqu
