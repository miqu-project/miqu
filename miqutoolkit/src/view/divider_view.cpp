#include "miqutoolkit/view/divider_view.hpp"
#include "miqutoolkit/core/config.hpp"
#include <pango/pangocairo.h>
#include <memory>

namespace miqu {

Size DividerView::measure_size() const {
    if (m_orientation == Orientation::Horizontal) {
        int h = m_label.empty() ? m_thickness : std::max(m_thickness, 22);
        return Size(0, h + m_padding.top + m_padding.bottom);
    } else {
        return Size(m_thickness + m_padding.left + m_padding.right, 0);
    }
}

void DividerView::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;

    Rect content_bounds = get_content_rect(bounds);
    if (content_bounds.width <= 0 || content_bounds.height <= 0) return;

    auto config = Config::get();
    Color div_color = m_has_custom_color ? m_color : config->colors.outline_variant;
    if (div_color.a <= 0.0f && m_label.empty()) return;

    cairo_save(cr);
    cairo_set_source_rgba(cr, div_color.r, div_color.g, div_color.b, div_color.a);

    if (m_orientation == Orientation::Vertical) {
        int line_x = content_bounds.x + (content_bounds.width - m_thickness) / 2;
        int line_h = std::max(0, content_bounds.height - m_inset * 2);
        if (div_color.a > 0.0f && line_h > 0) {
            cairo_rectangle(cr, line_x, content_bounds.y + m_inset, m_thickness, line_h);
            cairo_fill(cr);
        }
        cairo_restore(cr);
        return;
    }

    int line_y = content_bounds.y + (content_bounds.height - m_thickness) / 2;
    if (m_label.empty()) {
        int line_w = std::max(0, content_bounds.width - m_inset * 2);
        if (div_color.a > 0.0f && line_w > 0) {
            cairo_rectangle(cr, content_bounds.x + m_inset, line_y, line_w, m_thickness);
            cairo_fill(cr);
        }
        cairo_restore(cr);
        return;
    }

    std::unique_ptr<PangoLayout, decltype(&g_object_unref)> layout(pango_cairo_create_layout(cr), &g_object_unref);
    std::string font_str = config->metrics.font_family + " Medium " + std::to_string(config->metrics.caption_size);
    std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)> desc(
        pango_font_description_from_string(font_str.c_str()), &pango_font_description_free);
    pango_layout_set_font_description(layout.get(), desc.get());
    pango_layout_set_text(layout.get(), m_label.c_str(), -1);
    int tw = 0, th = 0;
    pango_layout_get_pixel_size(layout.get(), &tw, &th);
    int tx = content_bounds.x + (content_bounds.width - tw) / 2;

    if (div_color.a > 0.0f) {
        int left_w = std::max(0, tx - content_bounds.x - m_inset - 8);
        int right_x = tx + tw + 8;
        int right_w = std::max(0, content_bounds.x + content_bounds.width - m_inset - right_x);
        if (left_w > 0) cairo_rectangle(cr, content_bounds.x + m_inset, line_y, left_w, m_thickness);
        if (right_w > 0) cairo_rectangle(cr, right_x, line_y, right_w, m_thickness);
        cairo_fill(cr);
    }

    cairo_move_to(cr, tx, content_bounds.y + (content_bounds.height - th) / 2.0);
    const auto& tc = config->colors.on_surface_variant;
    cairo_set_source_rgba(cr, tc.r, tc.g, tc.b, 0.85);
    pango_cairo_show_layout(cr, layout.get());
    cairo_restore(cr);
}

} // namespace miqu
