#include "miqutoolkit/view/toast.hpp"
#include "miqutoolkit/core/app_engine.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/view/card_view.hpp"
#include "miqutoolkit/view/view_group.hpp"
#include <pango/pangocairo.h>
#include <algorithm>
#include <memory>

namespace miqu {

void ToastBanner::cancel_timer() {
    if (m_timer_id != 0) {
        if (auto* eng = AppEngine::instance()) {
            eng->cancel_delayed(m_timer_id);
        }
        m_timer_id = 0;
    }
}

void ToastBanner::arm_timer(int duration_ms) {
    cancel_timer();
    if (duration_ms <= 0) return;
    if (auto* eng = AppEngine::instance()) {
        std::weak_ptr<View> weak_self = weak_from_this();
        m_timer_id = eng->post_delayed(duration_ms, [weak_self]() {
            if (auto s = weak_self.lock()) {
                static_cast<ToastBanner*>(s.get())->dismiss();
            }
        });
    }
}

void ToastBanner::show(const std::string& message, BadgeTone tone, int duration_ms,
                       const std::string& action_label, std::function<void()> on_action) {
    m_message = message;
    m_tone = tone;
    m_action_label = action_label;
    m_on_action = std::move(on_action);
    m_pending_duration_ms = duration_ms;
    m_visible_toast = true;
    set_visibility(Visibility::Visible);
    if (!m_hovered) {
        arm_timer(duration_ms);
    }
    request_redraw();
}

void ToastBanner::dismiss() {
    cancel_timer();
    m_visible_toast = false;
    m_action_rect = Rect();
    set_visibility(Visibility::Gone);
    request_redraw();
}

Size ToastBanner::measure_size() const {
    if (!m_visible_toast) return Size(0, 0);
    auto cfg = Config::get();
    cairo_surface_t* tmp = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, 1, 1);
    cairo_t* cr = cairo_create(tmp);
    std::unique_ptr<PangoLayout, decltype(&g_object_unref)> layout(pango_cairo_create_layout(cr), &g_object_unref);
    std::string font_str = cfg->metrics.font_family + " " + std::to_string(cfg->metrics.font_size);
    std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> desc(
        pango_font_description_from_string(font_str.c_str()), &pango_font_description_free);
    pango_layout_set_font_description(layout.get(), desc.get());
    pango_layout_set_text(layout.get(), m_message.c_str(), -1);
    int tw = 0, th = 0;
    pango_layout_get_pixel_size(layout.get(), &tw, &th);
    int action_w = 0;
    if (!m_action_label.empty()) {
        pango_layout_set_text(layout.get(), m_action_label.c_str(), -1);
        int aw = 0, ah = 0;
        pango_layout_get_pixel_size(layout.get(), &aw, &ah);
        action_w = aw + 28;
    }
    cairo_destroy(cr);
    cairo_surface_destroy(tmp);
    return Size(std::min(560, tw + 36 + action_w), std::max(40, th + 20));
}

void ToastBanner::draw(cairo_t* cr, const Rect& bounds) {
    if (!m_visible_toast || !is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto cfg = Config::get();
    const auto& c = cfg->colors;

    Color accent = c.primary;
    switch (m_tone) {
        case BadgeTone::Success: accent = c.success; break;
        case BadgeTone::Warning: accent = c.warning; break;
        case BadgeTone::Error:   accent = c.error; break;
        case BadgeTone::Info:    accent = c.info; break;
        default: break;
    }

    double radius = std::min(12.0, bounds.height / 2.0);
    CardView::draw_elevation_shadow(cr, bounds.x, bounds.y, bounds.width, bounds.height, radius, 2.5);

    cairo_save(cr);
    ViewGroup::draw_rounded_rect(cr, bounds.x, bounds.y, bounds.width, bounds.height, radius);
    cairo_set_source_rgba(cr, c.surface_container_high.r, c.surface_container_high.g, c.surface_container_high.b, 0.98);
    cairo_fill_preserve(cr);
    cairo_set_source_rgba(cr, accent.r, accent.g, accent.b, 0.55);
    cairo_set_line_width(cr, 1.0);
    cairo_stroke(cr);

    // Accent strip on left
    ViewGroup::draw_rounded_rect(cr, bounds.x + 6, bounds.y + 8, 3.5, std::max(4, bounds.height - 16), 2.0);
    cairo_set_source_rgba(cr, accent.r, accent.g, accent.b, accent.a);
    cairo_fill(cr);

    std::unique_ptr<PangoLayout, decltype(&g_object_unref)> layout(pango_cairo_create_layout(cr), &g_object_unref);
    std::string font_str = cfg->metrics.font_family + " " + std::to_string(cfg->metrics.font_size);
    std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> desc(
        pango_font_description_from_string(font_str.c_str()), &pango_font_description_free);
    pango_layout_set_font_description(layout.get(), desc.get());

    int action_reserve = 0;
    m_action_rect = Rect();
    if (!m_action_label.empty()) {
        pango_layout_set_text(layout.get(), m_action_label.c_str(), -1);
        int aw = 0, ah = 0;
        pango_layout_get_pixel_size(layout.get(), &aw, &ah);
        action_reserve = aw + 28;
        m_action_rect = Rect(bounds.x + bounds.width - aw - 22, bounds.y + 6, aw + 14, bounds.height - 12);
        cairo_move_to(cr, m_action_rect.x + 7, bounds.y + (bounds.height - ah) / 2.0);
        cairo_set_source_rgba(cr, accent.r, accent.g, accent.b, accent.a);
        pango_cairo_show_layout(cr, layout.get());
    }

    pango_layout_set_ellipsize(layout.get(), PANGO_ELLIPSIZE_END);
    pango_layout_set_width(layout.get(), std::max(10, bounds.width - 34 - action_reserve) * PANGO_SCALE);
    pango_layout_set_text(layout.get(), m_message.c_str(), -1);
    int tw = 0, th = 0;
    pango_layout_get_pixel_size(layout.get(), &tw, &th);
    cairo_move_to(cr, bounds.x + 18, bounds.y + (bounds.height - th) / 2.0);
    cairo_set_source_rgba(cr, c.on_surface.r, c.on_surface.g, c.on_surface.b, c.on_surface.a);
    pango_cairo_show_layout(cr, layout.get());
    cairo_restore(cr);
}

bool ToastBanner::on_mouse_move(int lx, int ly, const Rect& bounds) {
    bool hov = m_visible_toast && bounds.contains(Point(lx, ly));
    if (hov != m_hovered) {
        m_hovered = hov;
        if (hov) {
            cancel_timer();
        } else if (m_visible_toast && m_pending_duration_ms > 0) {
            arm_timer(m_pending_duration_ms);
        }
    }
    return hov;
}

bool ToastBanner::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!m_visible_toast || button != MouseButton::Left || !pressed) return false;
    if (!bounds.contains(Point(lx, ly))) return false;
    if (m_action_rect.width > 0 && m_action_rect.contains(Point(lx, ly)) && m_on_action) {
        auto cb = m_on_action;
        dismiss();
        cb();
        return true;
    }
    dismiss();
    return true;
}

} // namespace miqu
