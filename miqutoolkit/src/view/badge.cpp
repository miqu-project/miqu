#include "miqutoolkit/view/badge.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/window.hpp"
#include "miqutoolkit/view/view_group.hpp"
#include <pango/pangocairo.h>
#include <algorithm>
#include <memory>

namespace miqu {

namespace {

std::pair<Color, Color> resolve_tone_colors(BadgeTone tone, const Config::Colors& c) {
    switch (tone) {
        case BadgeTone::Primary:   return {c.primary_container, c.on_primary_container};
        case BadgeTone::Secondary: return {c.secondary_container, c.on_secondary_container};
        case BadgeTone::Success:   return {c.success.with_alpha(0.16f), c.success};
        case BadgeTone::Warning:   return {c.warning.with_alpha(0.16f), c.warning};
        case BadgeTone::Error:     return {c.error_container, c.on_error_container};
        case BadgeTone::Info:      return {c.info.with_alpha(0.15f), c.info};
        case BadgeTone::Neutral:
        default:                   return {c.surface_variant, c.on_surface_variant};
    }
}

Size measure_badge_text(const std::string& text, int font_sz, const std::string& family) {
    if (text.empty()) return Size(0, font_sz);
    cairo_surface_t* tmp = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, 1, 1);
    cairo_t* cr = cairo_create(tmp);
    std::unique_ptr<PangoLayout, decltype(&g_object_unref)> layout(pango_cairo_create_layout(cr), &g_object_unref);
    std::string font_str = family + " Medium " + std::to_string(font_sz);
    std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> desc(
        pango_font_description_from_string(font_str.c_str()), &pango_font_description_free);
    pango_layout_set_font_description(layout.get(), desc.get());
    pango_layout_set_text(layout.get(), text.c_str(), -1);
    int tw = 0, th = 0;
    pango_layout_get_pixel_size(layout.get(), &tw, &th);
    cairo_destroy(cr);
    cairo_surface_destroy(tmp);
    return Size(tw, th);
}

} // namespace

Size Badge::measure_size() const {
    auto cfg = Config::get();
    int font_sz = (m_text_size > 0) ? m_text_size : (cfg ? cfg->metrics.caption_size : 10);
    Size ts = measure_badge_text(m_text, font_sz, cfg ? cfg->metrics.font_family : "Sans");
    int px = (m_padding.left || m_padding.right) ? (m_padding.left + m_padding.right) : 18;
    int py = (m_padding.top || m_padding.bottom) ? (m_padding.top + m_padding.bottom) : 8;
    return Size(ts.width + px, std::max(22, ts.height + py));
}

void Badge::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto cfg = Config::get();
    const auto& c = cfg->colors;
    auto [bg, fg] = m_has_custom_colors ? std::make_pair(m_bg, m_fg) : resolve_tone_colors(m_tone, c);
    float alpha = is_enabled() ? 1.0f : 0.5f;
    double r = bounds.height / 2.0;

    cairo_save(cr);
    ViewGroup::draw_rounded_rect(cr, bounds.x, bounds.y, bounds.width, bounds.height, r);
    cairo_set_source_rgba(cr, bg.r, bg.g, bg.b, bg.a * alpha);
    cairo_fill_preserve(cr);
    if (m_outlined) {
        cairo_set_source_rgba(cr, fg.r, fg.g, fg.b, 0.35f * alpha);
        cairo_set_line_width(cr, 1.0);
        cairo_stroke(cr);
    } else {
        cairo_new_path(cr);
    }

    int font_sz = (m_text_size > 0) ? m_text_size : cfg->metrics.caption_size;
    std::unique_ptr<PangoLayout, decltype(&g_object_unref)> layout(pango_cairo_create_layout(cr), &g_object_unref);
    std::string font_str = cfg->metrics.font_family + " Medium " + std::to_string(font_sz);
    std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> desc(
        pango_font_description_from_string(font_str.c_str()), &pango_font_description_free);
    pango_layout_set_font_description(layout.get(), desc.get());
    pango_layout_set_text(layout.get(), m_text.c_str(), -1);
    int tw = 0, th = 0;
    pango_layout_get_pixel_size(layout.get(), &tw, &th);
    cairo_move_to(cr, bounds.x + (bounds.width - tw) / 2.0, bounds.y + (bounds.height - th) / 2.0);
    cairo_set_source_rgba(cr, fg.r, fg.g, fg.b, fg.a * alpha);
    pango_cairo_show_layout(cr, layout.get());
    cairo_restore(cr);
}

Chip::Chip() {
    m_focusable = true;
}

Chip::Chip(std::string text, BadgeTone tone) : Badge(std::move(text), tone) {
    m_focusable = true;
}

void Chip::set_selected(bool s, bool notify) {
    if (m_selected == s) return;
    m_selected = s;
    request_redraw();
    if (notify && m_on_selected_changed) {
        auto cb = m_on_selected_changed;
        cb(m_selected);
    }
}

Size Chip::measure_size() const {
    auto cfg = Config::get();
    int font_sz = (m_text_size > 0) ? m_text_size : (cfg ? cfg->metrics.caption_size : 10);
    Size ts = measure_badge_text(m_text, font_sz, cfg ? cfg->metrics.font_family : "Sans");
    int extra_close = m_closable ? 18 : 0;
    int px = (m_padding.left || m_padding.right) ? (m_padding.left + m_padding.right) : 22;
    int py = (m_padding.top || m_padding.bottom) ? (m_padding.top + m_padding.bottom) : 10;
    return Size(ts.width + px + extra_close, std::max(28, ts.height + py));
}

void Chip::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto cfg = Config::get();
    const auto& c = cfg->colors;
    auto [bg, fg] = m_has_custom_colors ? std::make_pair(m_bg, m_fg) : resolve_tone_colors(m_tone, c);
    if (m_selected) {
        bg = c.primary;
        fg = c.on_primary;
    } else if (m_pressed) {
        bg = bg.mix(c.on_surface, 0.14f);
    } else if (m_hovered) {
        bg = bg.mix(c.on_surface, 0.07f);
    }
    float alpha = is_enabled() ? 1.0f : 0.45f;
    double r = bounds.height / 2.0;

    cairo_save(cr);
    ViewGroup::draw_rounded_rect(cr, bounds.x, bounds.y, bounds.width, bounds.height, r);
    cairo_set_source_rgba(cr, bg.r, bg.g, bg.b, bg.a * alpha);
    cairo_fill_preserve(cr);
    if (m_outlined || (!m_selected && m_hovered)) {
        cairo_set_source_rgba(cr, m_selected ? c.primary.r : c.outline.r,
                              m_selected ? c.primary.g : c.outline.g,
                              m_selected ? c.primary.b : c.outline.b, 0.7f * alpha);
        cairo_set_line_width(cr, 1.0);
        cairo_stroke(cr);
    } else {
        cairo_new_path(cr);
    }

    int font_sz = (m_text_size > 0) ? m_text_size : cfg->metrics.caption_size;
    std::unique_ptr<PangoLayout, decltype(&g_object_unref)> layout(pango_cairo_create_layout(cr), &g_object_unref);
    std::string font_str = cfg->metrics.font_family + " Medium " + std::to_string(font_sz);
    std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> desc(
        pango_font_description_from_string(font_str.c_str()), &pango_font_description_free);
    pango_layout_set_font_description(layout.get(), desc.get());
    pango_layout_set_text(layout.get(), m_text.c_str(), -1);
    int tw = 0, th = 0;
    pango_layout_get_pixel_size(layout.get(), &tw, &th);

    int close_w = m_closable ? 18 : 0;
    int tx = bounds.x + (bounds.width - close_w - tw) / 2;
    int ty = bounds.y + (bounds.height - th) / 2;
    cairo_move_to(cr, tx, ty);
    cairo_set_source_rgba(cr, fg.r, fg.g, fg.b, fg.a * alpha);
    pango_cairo_show_layout(cr, layout.get());

    if (m_closable) {
        double cx = bounds.x + bounds.width - 13.0;
        double cy = bounds.y + bounds.height / 2.0;
        if (m_close_hovered) {
            cairo_arc(cr, cx, cy, 7.5, 0, 2.0 * 3.14159265358979323846);
            cairo_set_source_rgba(cr, fg.r, fg.g, fg.b, 0.16f);
            cairo_fill(cr);
        }
        cairo_set_source_rgba(cr, fg.r, fg.g, fg.b, fg.a * 0.85f * alpha);
        cairo_set_line_width(cr, 1.5);
        cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
        cairo_move_to(cr, cx - 3.2, cy - 3.2);
        cairo_line_to(cr, cx + 3.2, cy + 3.2);
        cairo_move_to(cr, cx + 3.2, cy - 3.2);
        cairo_line_to(cr, cx - 3.2, cy + 3.2);
        cairo_stroke(cr);
    }
    cairo_restore(cr);

    if (has_focus() && should_draw_focus_ring()) {
        draw_focus_ring_rect(cr, bounds, r);
        if (m_window) m_window->notify_focus_ring_drawn();
    }
}

bool Chip::on_mouse_move(int lx, int ly, const Rect& bounds) {
    bool hov = is_visible() && is_enabled() && bounds.contains(Point(lx, ly));
    bool chov = hov && m_closable && (lx >= bounds.x + bounds.width - 22);
    if (hov != m_hovered || chov != m_close_hovered) {
        m_hovered = hov;
        m_close_hovered = chov;
        request_redraw();
    }
    return hov;
}

bool Chip::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!is_visible() || !is_enabled() || button != MouseButton::Left) return false;
    if (pressed) {
        if (!bounds.contains(Point(lx, ly))) return false;
        m_pressed = true;
        request_focus();
        request_redraw();
        return true;
    }
    bool was_pressed = m_pressed;
    m_pressed = false;
    if (was_pressed && bounds.contains(Point(lx, ly))) {
        auto self = shared_from_this();
        if (m_closable && lx >= bounds.x + bounds.width - 22) {
            if (m_on_close) {
                auto cb = m_on_close;
                cb();
            }
            return true;
        }
        if (m_selectable) {
            set_selected(!m_selected, true);
        }
        if (m_on_click) {
            auto cb = m_on_click;
            cb();
        }
        request_redraw();
        return true;
    }
    request_redraw();
    return was_pressed;
}

bool Chip::on_key(const KeyPressEvent& event) {
    if (!is_visible() || !is_enabled() || !has_focus() || !event.pressed) return false;
    if (event.keysym == XKB_KEY_Delete || event.keysym == XKB_KEY_BackSpace) {
        if (m_closable && m_on_close) {
            auto cb = m_on_close;
            cb();
            return true;
        }
    }
    if (event.keysym == XKB_KEY_space || event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
        if (m_selectable) {
            set_selected(!m_selected, true);
        }
        if (m_on_click) {
            auto cb = m_on_click;
            cb();
        }
        return true;
    }
    return false;
}

} // namespace miqu
