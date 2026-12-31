#include "miqutoolkit/view/check_box.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/window.hpp"
#include "miqutoolkit/view/view_group.hpp"
#include <pango/pangocairo.h>
#include <algorithm>
#include <memory>

namespace miqu {

CheckBox::CheckBox() {
    m_focusable = true;
    m_focus_ring_radius = 6;
}

void CheckBox::set_label(std::string label) {
    m_label = std::move(label);
    request_redraw();
}

void CheckBox::set_checked(bool checked, bool notify) {
    set_state(checked ? CheckState::Checked : CheckState::Unchecked, notify);
}

void CheckBox::set_state(CheckState state, bool notify) {
    if (m_state == state) return;
    m_state = state;
    request_redraw();
    if (notify) {
        auto self = shared_from_this();
        if (m_on_state_change) {
            auto cb = m_on_state_change;
            cb(m_state);
        }
        if (m_on_checked_change) {
            auto cb = m_on_checked_change;
            cb(m_state == CheckState::Checked);
        }
    }
}

void CheckBox::toggle() {
    if (!is_enabled()) return;
    if (m_tristate) {
        if (m_state == CheckState::Unchecked) set_state(CheckState::Checked, true);
        else if (m_state == CheckState::Checked) set_state(CheckState::Indeterminate, true);
        else set_state(CheckState::Unchecked, true);
    } else {
        set_state(m_state == CheckState::Checked ? CheckState::Unchecked : CheckState::Checked, true);
    }
}

Size CheckBox::measure_size() const {
    auto cfg = Config::get();
    int font_sz = (m_text_size > 0) ? m_text_size : (cfg ? cfg->metrics.font_size : 11);
    int box = 18;
    int h = std::max(box + 6, font_sz * 2 + 4) + m_padding.top + m_padding.bottom;
    int w = box + m_padding.left + m_padding.right;

    if (!m_label.empty()) {
        cairo_surface_t* tmp = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, 1, 1);
        cairo_t* cr = cairo_create(tmp);
        std::unique_ptr<PangoLayout, decltype(&g_object_unref)> layout(pango_cairo_create_layout(cr), &g_object_unref);
        std::string font_str = (cfg ? cfg->metrics.font_family : "Sans") + " " + std::to_string(font_sz);
        std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> desc(
            pango_font_description_from_string(font_str.c_str()), &pango_font_description_free);
        pango_layout_set_font_description(layout.get(), desc.get());
        pango_layout_set_text(layout.get(), m_label.c_str(), -1);
        int tw = 0, th = 0;
        pango_layout_get_pixel_size(layout.get(), &tw, &th);
        w += 10 + tw;
        h = std::max(h, th + 6 + m_padding.top + m_padding.bottom);
        cairo_destroy(cr);
        cairo_surface_destroy(tmp);
    }
    return Size(w, h);
}

void CheckBox::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;

    auto cfg = Config::get();
    const auto& c = cfg->colors;
    float alpha = is_enabled() ? 1.0f : 0.45f;

    Rect content = get_content_rect(bounds);
    const int box_sz = 18;
    int bx = content.x;
    int by = content.y + (content.height - box_sz) / 2;

    cairo_save(cr);
    ViewGroup::draw_rounded_rect(cr, bx, by, box_sz, box_sz, 5.0);
    if (m_state != CheckState::Unchecked) {
        Color fill = m_hovered ? c.primary.brighten(0.10f) : c.primary;
        cairo_set_source_rgba(cr, fill.r, fill.g, fill.b, fill.a * alpha);
        cairo_fill(cr);
    } else {
        Color fill = m_hovered ? c.surface_variant : c.surface;
        cairo_set_source_rgba(cr, fill.r, fill.g, fill.b, fill.a * alpha);
        cairo_fill_preserve(cr);
        Color stroke = m_hovered ? c.primary : c.outline;
        cairo_set_source_rgba(cr, stroke.r, stroke.g, stroke.b, stroke.a * alpha);
        cairo_set_line_width(cr, 1.5);
        cairo_stroke(cr);
    }

    // Checkmark or indeterminate bar
    if (m_state == CheckState::Checked) {
        cairo_set_source_rgba(cr, c.on_primary.r, c.on_primary.g, c.on_primary.b, c.on_primary.a * alpha);
        cairo_set_line_width(cr, 2.2);
        cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
        cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);
        cairo_move_to(cr, bx + 4.5, by + 9.2);
        cairo_line_to(cr, bx + 7.8, by + 12.6);
        cairo_line_to(cr, bx + 13.6, by + 5.6);
        cairo_stroke(cr);
    } else if (m_state == CheckState::Indeterminate) {
        cairo_set_source_rgba(cr, c.on_primary.r, c.on_primary.g, c.on_primary.b, c.on_primary.a * alpha);
        cairo_set_line_width(cr, 2.2);
        cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
        cairo_move_to(cr, bx + 4.5, by + 9.0);
        cairo_line_to(cr, bx + 13.5, by + 9.0);
        cairo_stroke(cr);
    }

    if (!m_label.empty()) {
        int font_sz = (m_text_size > 0) ? m_text_size : cfg->metrics.font_size;
        std::unique_ptr<PangoLayout, decltype(&g_object_unref)> layout(pango_cairo_create_layout(cr), &g_object_unref);
        std::string font_str = cfg->metrics.font_family + " " + std::to_string(font_sz);
        std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> desc(
            pango_font_description_from_string(font_str.c_str()), &pango_font_description_free);
        pango_layout_set_font_description(layout.get(), desc.get());
        pango_layout_set_text(layout.get(), m_label.c_str(), -1);
        int tw = 0, th = 0;
        pango_layout_get_pixel_size(layout.get(), &tw, &th);
        int tx = bx + box_sz + 10;
        int ty = content.y + (content.height - th) / 2;
        cairo_move_to(cr, tx, ty);
        cairo_set_source_rgba(cr, c.on_surface.r, c.on_surface.g, c.on_surface.b, c.on_surface.a * alpha);
        pango_cairo_show_layout(cr, layout.get());
    }
    cairo_restore(cr);

    if (has_focus() && should_draw_focus_ring()) {
        draw_focus_ring_rect(cr, bounds, 6.0);
        if (m_window) m_window->notify_focus_ring_drawn();
    }
}

bool CheckBox::on_mouse_move(int lx, int ly, const Rect& bounds) {
    bool hov = is_visible() && is_enabled() && bounds.contains(Point(lx, ly));
    if (hov != m_hovered) {
        m_hovered = hov;
        request_redraw();
    }
    return hov;
}

bool CheckBox::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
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
        toggle();
        return true;
    }
    request_redraw();
    return was_pressed;
}

bool CheckBox::on_key(const KeyPressEvent& event) {
    if (!is_visible() || !is_enabled() || !has_focus() || !event.pressed) return false;
    if (event.keysym == XKB_KEY_space || event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
        toggle();
        return true;
    }
    return false;
}

} // namespace miqu
