#include "miqutoolkit/view/radio_button.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/window.hpp"
#include <pango/pangocairo.h>
#include <algorithm>
#include <cmath>
#include <memory>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

namespace miqu {

void RadioGroup::add(const std::shared_ptr<RadioButton>& btn) {
    if (!btn) return;
    for (const auto& w : m_buttons) {
        if (auto existing = w.lock(); existing == btn) return;
    }
    m_buttons.push_back(btn);
}

void RadioGroup::select(RadioButton* target, bool notify) {
    if (!target) return;
    int selected_idx = -1;
    std::string selected_label;
    int idx = 0;
    std::vector<std::shared_ptr<RadioButton>> alive;
    for (const auto& w : m_buttons) {
        if (auto b = w.lock()) {
            alive.push_back(b);
            bool is_target = (b.get() == target);
            if (is_target) {
                selected_idx = idx;
                selected_label = b->get_label();
            }
            if (b->m_selected != is_target) {
                b->m_selected = is_target;
                b->request_redraw();
            }
            idx++;
        }
    }
    m_selected = target;
    if (notify) {
        if (target->m_on_selected) {
            auto cb = target->m_on_selected;
            cb();
        }
        if (m_on_change && selected_idx >= 0) {
            auto cb = m_on_change;
            cb(selected_idx, selected_label);
        }
    }
}

bool RadioGroup::cycle(int delta) {
    std::vector<std::shared_ptr<RadioButton>> alive;
    int cur = -1;
    for (const auto& w : m_buttons) {
        if (auto b = w.lock()) {
            if (b->is_visible() && b->is_enabled()) {
                if (b.get() == m_selected) cur = static_cast<int>(alive.size());
                alive.push_back(b);
            }
        }
    }
    if (alive.empty()) return false;
    int n = static_cast<int>(alive.size());
    int next = (cur < 0) ? 0 : ((cur + delta) % n + n) % n;
    alive[next]->request_focus();
    select(alive[next].get(), true);
    return true;
}

RadioButton::RadioButton() {
    m_focusable = true;
    m_focus_ring_radius = 6;
}

void RadioButton::set_group(std::shared_ptr<RadioGroup> group) {
    m_group = std::move(group);
    if (m_group) {
        m_group->add(std::static_pointer_cast<RadioButton>(shared_from_this()));
    }
}

void RadioButton::set_selected(bool selected, bool notify) {
    if (m_group && selected) {
        m_group->add(std::static_pointer_cast<RadioButton>(shared_from_this()));
        m_group->select(this, notify);
        return;
    }
    if (m_selected == selected) return;
    m_selected = selected;
    request_redraw();
    if (notify && m_selected && m_on_selected) {
        auto cb = m_on_selected;
        cb();
    }
}

Size RadioButton::measure_size() const {
    auto cfg = Config::get();
    int font_sz = (m_text_size > 0) ? m_text_size : (cfg ? cfg->metrics.font_size : 11);
    int d = 18;
    int h = std::max(d + 6, font_sz * 2 + 4) + m_padding.top + m_padding.bottom;
    int w = d + m_padding.left + m_padding.right;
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

void RadioButton::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto cfg = Config::get();
    const auto& c = cfg->colors;
    float alpha = is_enabled() ? 1.0f : 0.45f;

    Rect content = get_content_rect(bounds);
    const double r = 9.0;
    double cx = content.x + r;
    double cy = content.y + content.height / 2.0;

    cairo_save(cr);
    cairo_arc(cr, cx, cy, r - 0.75, 0, 2.0 * M_PI);
    Color fill = m_hovered ? c.surface_variant : c.surface;
    cairo_set_source_rgba(cr, fill.r, fill.g, fill.b, fill.a * alpha);
    cairo_fill_preserve(cr);
    Color ring = m_selected ? c.primary : (m_hovered ? c.primary : c.outline);
    cairo_set_source_rgba(cr, ring.r, ring.g, ring.b, ring.a * alpha);
    cairo_set_line_width(cr, m_selected ? 2.0 : 1.5);
    cairo_stroke(cr);

    if (m_selected) {
        cairo_arc(cr, cx, cy, 4.8, 0, 2.0 * M_PI);
        cairo_set_source_rgba(cr, c.primary.r, c.primary.g, c.primary.b, c.primary.a * alpha);
        cairo_fill(cr);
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
        cairo_move_to(cr, content.x + r * 2.0 + 10.0, content.y + (content.height - th) / 2.0);
        cairo_set_source_rgba(cr, c.on_surface.r, c.on_surface.g, c.on_surface.b, c.on_surface.a * alpha);
        pango_cairo_show_layout(cr, layout.get());
    }
    cairo_restore(cr);

    if (has_focus() && should_draw_focus_ring()) {
        draw_focus_ring_rect(cr, bounds, 6.0);
        if (m_window) m_window->notify_focus_ring_drawn();
    }
}

bool RadioButton::on_mouse_move(int lx, int ly, const Rect& bounds) {
    bool hov = is_visible() && is_enabled() && bounds.contains(Point(lx, ly));
    if (hov != m_hovered) {
        m_hovered = hov;
        request_redraw();
    }
    return hov;
}

bool RadioButton::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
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
        set_selected(true, true);
        return true;
    }
    request_redraw();
    return was_pressed;
}

bool RadioButton::on_key(const KeyPressEvent& event) {
    if (!is_visible() || !is_enabled() || !has_focus() || !event.pressed) return false;
    if (event.keysym == XKB_KEY_space || event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
        set_selected(true, true);
        return true;
    }
    if (m_group && (event.keysym == XKB_KEY_Down || event.keysym == XKB_KEY_Right)) {
        return m_group->cycle(1);
    }
    if (m_group && (event.keysym == XKB_KEY_Up || event.keysym == XKB_KEY_Left)) {
        return m_group->cycle(-1);
    }
    return false;
}

} // namespace miqu
