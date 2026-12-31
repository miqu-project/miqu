#include "miqutoolkit/view/accordion.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/window.hpp"
#include <pango/pangocairo.h>
#include <algorithm>
#include <memory>

namespace miqu {

Accordion::Accordion() {
    m_focusable = true;
}

Accordion::Accordion(std::string title, bool expanded)
    : m_title(std::move(title)), m_expanded(expanded) {
    m_focusable = true;
}

void Accordion::set_body(std::shared_ptr<View> body) {
    clear_views();
    m_body = std::move(body);
    if (m_body) {
        add_view(m_body);
    }
    request_redraw();
}

void Accordion::set_expanded(bool expanded, bool notify) {
    if (m_expanded == expanded) return;
    m_expanded = expanded;
    request_redraw();
    if (notify && m_on_toggle) {
        auto cb = m_on_toggle;
        cb(m_expanded);
    }
}

void Accordion::toggle() {
    set_expanded(!m_expanded, true);
}

Size Accordion::measure_size(int avail_width) const {
    int h = m_header_height + m_padding.top + m_padding.bottom;
    int w = (avail_width >= 0) ? avail_width : 280;
    if (m_expanded && m_body && m_body->get_visibility() != Visibility::Gone) {
        int inner_w = (avail_width >= 0) ? std::max(0, avail_width - m_padding.left - m_padding.right - 24) : -1;
        Size bs = m_body->measure_size(inner_w);
        h += bs.height + 12;
        if (avail_width < 0) w = std::max(w, bs.width + 24 + m_padding.left + m_padding.right);
    }
    return Size(w, h);
}

void Accordion::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto cfg = Config::get();
    const auto& c = cfg->colors;
    int radius = (m_corner_radius >= 0) ? m_corner_radius : cfg->metrics.corner_radius;

    cairo_save(cr);
    draw_rounded_rect(cr, bounds.x, bounds.y, bounds.width, bounds.height, std::min(radius, 12));
    Color bg = m_has_custom_bg ? m_background_color : c.surface_container_low;
    cairo_set_source_rgba(cr, bg.r, bg.g, bg.b, bg.a);
    cairo_fill_preserve(cr);
    cairo_set_source_rgba(cr, c.outline_variant.r, c.outline_variant.g, c.outline_variant.b, c.outline_variant.a);
    cairo_set_line_width(cr, 1.0);
    cairo_stroke(cr);

    Rect header_rect(bounds.x, bounds.y, bounds.width, std::min(m_header_height, bounds.height));
    if (m_header_hovered) {
        cairo_save(cr);
        draw_rounded_rect(cr, bounds.x, bounds.y, bounds.width, bounds.height, std::min(radius, 12));
        cairo_clip(cr);
        cairo_rectangle(cr, header_rect.x, header_rect.y, header_rect.width, header_rect.height);
        cairo_set_source_rgba(cr, c.on_surface.r, c.on_surface.g, c.on_surface.b, 0.05);
        cairo_fill(cr);
        cairo_restore(cr);
    }

    // Header text
    std::unique_ptr<PangoLayout, decltype(&g_object_unref)> layout(pango_cairo_create_layout(cr), &g_object_unref);
    std::string font_str = cfg->metrics.font_family + " Bold " + std::to_string(cfg->metrics.font_size);
    std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> desc(
        pango_font_description_from_string(font_str.c_str()), &pango_font_description_free);
    pango_layout_set_font_description(layout.get(), desc.get());
    pango_layout_set_text(layout.get(), m_title.c_str(), -1);
    int tw = 0, th = 0;
    pango_layout_get_pixel_size(layout.get(), &tw, &th);
    int text_y = m_subtitle.empty()
        ? header_rect.y + (header_rect.height - th) / 2
        : header_rect.y + 6;
    cairo_move_to(cr, header_rect.x + 16, text_y);
    cairo_set_source_rgba(cr, c.on_surface.r, c.on_surface.g, c.on_surface.b, c.on_surface.a);
    pango_cairo_show_layout(cr, layout.get());

    if (!m_subtitle.empty()) {
        std::string sub_font = cfg->metrics.font_family + " " + std::to_string(cfg->metrics.caption_size);
        std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> sdesc(
            pango_font_description_from_string(sub_font.c_str()), &pango_font_description_free);
        pango_layout_set_font_description(layout.get(), sdesc.get());
        pango_layout_set_text(layout.get(), m_subtitle.c_str(), -1);
        cairo_move_to(cr, header_rect.x + 16, text_y + th + 1);
        cairo_set_source_rgba(cr, c.on_surface_variant.r, c.on_surface_variant.g, c.on_surface_variant.b, 0.85);
        pango_cairo_show_layout(cr, layout.get());
    }

    // Chevron indicator
    double cx = header_rect.x + header_rect.width - 20.0;
    double cy = header_rect.y + header_rect.height / 2.0;
    cairo_set_source_rgba(cr, c.on_surface_variant.r, c.on_surface_variant.g, c.on_surface_variant.b, 0.9);
    cairo_set_line_width(cr, 1.8);
    cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
    cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);
    if (m_expanded) {
        cairo_move_to(cr, cx - 5.0, cy - 2.5);
        cairo_line_to(cr, cx, cy + 2.5);
        cairo_line_to(cr, cx + 5.0, cy - 2.5);
    } else {
        cairo_move_to(cr, cx - 2.5, cy - 5.0);
        cairo_line_to(cr, cx + 2.5, cy);
        cairo_line_to(cr, cx - 2.5, cy + 5.0);
    }
    cairo_stroke(cr);

    m_child_entries.clear();
    if (m_expanded && m_body && m_body->is_visible() && bounds.height > m_header_height) {
        cairo_move_to(cr, bounds.x + 12, bounds.y + m_header_height);
        cairo_line_to(cr, bounds.x + bounds.width - 12, bounds.y + m_header_height);
        cairo_set_source_rgba(cr, c.outline_variant.r, c.outline_variant.g, c.outline_variant.b, 0.8);
        cairo_set_line_width(cr, 1.0);
        cairo_stroke(cr);

        Rect body_bounds(bounds.x + 12, bounds.y + m_header_height + 6,
                         std::max(0, bounds.width - 24),
                         std::max(0, bounds.height - m_header_height - 12));
        m_body->set_bounds(body_bounds);
        m_child_entries.push_back({m_body, body_bounds});
        m_body->draw(cr, body_bounds);
    }
    cairo_restore(cr);

    if (has_focus() && should_draw_focus_ring()) {
        draw_focus_ring_rect(cr, header_rect, std::min(radius, 12));
        if (m_window) m_window->notify_focus_ring_drawn();
    }
}

bool Accordion::on_mouse_move(int lx, int ly, const Rect& bounds) {
    Rect header_rect(bounds.x, bounds.y, bounds.width, std::min(m_header_height, bounds.height));
    bool hov = is_visible() && is_enabled() && header_rect.contains(Point(lx, ly));
    if (hov != m_header_hovered) {
        m_header_hovered = hov;
        request_redraw();
    }
    if (m_expanded && m_body && m_body->is_visible() && !m_child_entries.empty()) {
        return m_body->on_mouse_move(lx, ly, m_child_entries[0].allocated_bounds) || hov;
    }
    return hov;
}

bool Accordion::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!is_visible() || !is_enabled()) return false;
    Rect header_rect(bounds.x, bounds.y, bounds.width, std::min(m_header_height, bounds.height));
    if (button == MouseButton::Left && header_rect.contains(Point(lx, ly))) {
        if (pressed) {
            request_focus();
            toggle();
        }
        return true;
    }
    if (m_expanded && m_body && m_body->is_visible()) {
        return ViewGroup::on_mouse_button(lx, ly, button, pressed, bounds);
    }
    return false;
}

bool Accordion::on_key(const KeyPressEvent& event) {
    if (!is_visible() || !is_enabled() || !event.pressed) return false;
    if (has_focus() && (event.keysym == XKB_KEY_space || event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter)) {
        toggle();
        return true;
    }
    if (m_expanded && m_body) {
        return m_body->on_key(event);
    }
    return false;
}

void Accordion::collect_focusable_views(std::vector<View*>& out) {
    if (!is_visible() || !is_enabled()) return;
    if (m_expanded && m_body && m_body->is_visible() && m_body->is_enabled()) {
        if (m_body->is_focusable()) out.push_back(m_body.get());
        if (auto g = std::dynamic_pointer_cast<ViewGroup>(m_body)) {
            g->collect_focusable_views(out);
        }
    }
}

} // namespace miqu
