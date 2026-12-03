#include "annotations.hpp"

#include <pango/pangocairo.h>
#include <algorithm>
#include <cmath>

namespace miqushot {

void AnnotationStore::add(Annotation item) {
    m_items.push_back(std::move(item));
    m_redo.clear();
}

bool AnnotationStore::undo() {
    if (m_items.empty()) return false;
    m_redo.push_back(std::move(m_items.back()));
    m_items.pop_back();
    return true;
}

bool AnnotationStore::redo() {
    if (m_redo.empty()) return false;
    m_items.push_back(std::move(m_redo.back()));
    m_redo.pop_back();
    return true;
}

void AnnotationStore::clear() {
    m_items.clear();
    m_redo.clear();
}

int AnnotationStore::next_counter_number() const {
    int max_val = 0;
    for (const auto& item : m_items) {
        if (item.type == ToolType::Counter && item.counter_value > max_val) {
            max_val = item.counter_value;
        }
    }
    return max_val + 1;
}

namespace {

void render_blur_region(
    cairo_t* cr,
    const Annotation& item,
    cairo_surface_t* base_surface,
    double base_origin_x,
    double base_origin_y,
    double base_scale_x,
    double base_scale_y,
    double draw_offset_x,
    double draw_offset_y
) {
    if (!base_surface) return;
    double x0 = std::min(item.start.x, item.end.x);
    double y0 = std::min(item.start.y, item.end.y);
    double x1 = std::max(item.start.x, item.end.x);
    double y1 = std::max(item.start.y, item.end.y);
    double w = x1 - x0;
    double h = y1 - y0;
    if (w < 2.0 || h < 2.0) return;

    cairo_surface_flush(base_surface);
    const uint8_t* data = cairo_image_surface_get_data(base_surface);
    int stride = cairo_image_surface_get_stride(base_surface);
    int surf_w = cairo_image_surface_get_width(base_surface);
    int surf_h = cairo_image_surface_get_height(base_surface);
    if (!data || surf_w <= 0 || surf_h <= 0) return;

    int block = std::max(4, item.pixelate_block);
    for (double by = y0; by < y1; by += block) {
        double bh = std::min(static_cast<double>(block), y1 - by);
        for (double bx = x0; bx < x1; bx += block) {
            double bw = std::min(static_cast<double>(block), x1 - bx);
            double cx = bx + bw * 0.5;
            double cy = by + bh * 0.5;

            int px = static_cast<int>((cx - base_origin_x) * base_scale_x);
            int py = static_cast<int>((cy - base_origin_y) * base_scale_y);
            px = std::clamp(px, 0, surf_w - 1);
            py = std::clamp(py, 0, surf_h - 1);

            const uint32_t* row = reinterpret_cast<const uint32_t*>(data + static_cast<size_t>(py) * stride);
            uint32_t pix = row[px];
            double r = ((pix >> 16) & 0xFFu) / 255.0;
            double g = ((pix >> 8) & 0xFFu) / 255.0;
            double b = (pix & 0xFFu) / 255.0;

            cairo_set_source_rgb(cr, r, g, b);
            cairo_rectangle(cr, bx - draw_offset_x, by - draw_offset_y, bw + 0.5, bh + 0.5);
            cairo_fill(cr);
        }
    }
}

} // namespace

void render_annotation(
    cairo_t* cr,
    const Annotation& item,
    cairo_surface_t* base_surface,
    double base_origin_x,
    double base_origin_y,
    double base_scale_x,
    double base_scale_y,
    double draw_offset_x,
    double draw_offset_y,
    const std::string& font_family
) {
    cairo_save(cr);
    cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
    cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);

    double sx = item.start.x - draw_offset_x;
    double sy = item.start.y - draw_offset_y;
    double ex = item.end.x - draw_offset_x;
    double ey = item.end.y - draw_offset_y;

    switch (item.type) {
        case ToolType::Select:
            break;

        case ToolType::Arrow: {
            double dx = ex - sx;
            double dy = ey - sy;
            double len = std::hypot(dx, dy);
            if (len < 2.0) break;

            double angle = std::atan2(dy, dx);
            double head_len = std::clamp(item.stroke_width * 4.2, 12.0, 28.0);
            double head_angle = 0.45; // ~25.8 deg

            double shaft_ex = ex - std::cos(angle) * (head_len * 0.65);
            double shaft_ey = ey - std::sin(angle) * (head_len * 0.65);

            cairo_set_source_rgba(cr, item.color.r, item.color.g, item.color.b, item.color.a);
            cairo_set_line_width(cr, item.stroke_width);
            cairo_move_to(cr, sx, sy);
            cairo_line_to(cr, shaft_ex, shaft_ey);
            cairo_stroke(cr);

            cairo_move_to(cr, ex, ey);
            cairo_line_to(cr, ex - head_len * std::cos(angle - head_angle), ey - head_len * std::sin(angle - head_angle));
            cairo_line_to(cr, ex - head_len * std::cos(angle + head_angle), ey - head_len * std::sin(angle + head_angle));
            cairo_close_path(cr);
            cairo_fill(cr);
            break;
        }

        case ToolType::Rectangle: {
            double x = std::min(sx, ex);
            double y = std::min(sy, ey);
            double w = std::abs(ex - sx);
            double h = std::abs(ey - sy);
            if (w < 1.0 || h < 1.0) break;

            cairo_set_source_rgba(cr, item.color.r, item.color.g, item.color.b, item.color.a);
            cairo_set_line_width(cr, item.stroke_width);
            cairo_rectangle(cr, x, y, w, h);
            cairo_stroke(cr);
            break;
        }

        case ToolType::Highlight: {
            double x = std::min(sx, ex);
            double y = std::min(sy, ey);
            double w = std::abs(ex - sx);
            double h = std::abs(ey - sy);
            if (w < 1.0 || h < 1.0) break;

            cairo_set_source_rgba(cr, item.color.r, item.color.g, item.color.b, 0.32);
            cairo_rectangle(cr, x, y, w, h);
            cairo_fill(cr);
            break;
        }

        case ToolType::Ellipse: {
            double cx = (sx + ex) * 0.5;
            double cy = (sy + ey) * 0.5;
            double rx = std::abs(ex - sx) * 0.5;
            double ry = std::abs(ey - sy) * 0.5;
            if (rx < 1.0 || ry < 1.0) break;

            cairo_save(cr);
            cairo_translate(cr, cx, cy);
            cairo_scale(cr, rx, ry);
            cairo_arc(cr, 0.0, 0.0, 1.0, 0.0, 2.0 * M_PI);
            cairo_restore(cr);

            cairo_set_source_rgba(cr, item.color.r, item.color.g, item.color.b, item.color.a);
            cairo_set_line_width(cr, item.stroke_width);
            cairo_stroke(cr);
            break;
        }

        case ToolType::Freehand: {
            if (item.points.size() < 2) break;
            cairo_set_source_rgba(cr, item.color.r, item.color.g, item.color.b, item.color.a);
            cairo_set_line_width(cr, item.stroke_width);
            cairo_move_to(cr, item.points[0].x - draw_offset_x, item.points[0].y - draw_offset_y);
            for (size_t i = 1; i < item.points.size(); ++i) {
                cairo_line_to(cr, item.points[i].x - draw_offset_x, item.points[i].y - draw_offset_y);
            }
            cairo_stroke(cr);
            break;
        }

        case ToolType::Text: {
            if (item.text.empty()) break;
            PangoLayout* layout = pango_cairo_create_layout(cr);
            int pt_size = static_cast<int>(std::clamp(item.stroke_width * 4.5 + 8.0, 12.0, 48.0));
            std::string font_desc_str = (font_family.empty() ? "Sans" : font_family) + " Bold " + std::to_string(pt_size);
            PangoFontDescription* desc = pango_font_description_from_string(font_desc_str.c_str());
            pango_layout_set_font_description(layout, desc);
            pango_font_description_free(desc);

            pango_layout_set_text(layout, item.text.c_str(), -1);

            // Subtle dark shadow for contrast on bright backgrounds
            cairo_set_source_rgba(cr, 0.0, 0.0, 0.0, 0.55);
            cairo_move_to(cr, sx + 1.5, sy + 1.5);
            pango_cairo_show_layout(cr, layout);

            cairo_set_source_rgba(cr, item.color.r, item.color.g, item.color.b, item.color.a);
            cairo_move_to(cr, sx, sy);
            pango_cairo_show_layout(cr, layout);
            g_object_unref(layout);
            break;
        }

        case ToolType::Blur: {
            render_blur_region(
                cr, item, base_surface,
                base_origin_x, base_origin_y, base_scale_x, base_scale_y,
                draw_offset_x, draw_offset_y
            );
            break;
        }

        case ToolType::Counter: {
            double r = std::clamp(item.stroke_width * 2.5 + 9.0, 13.0, 26.0);
            cairo_set_source_rgba(cr, item.color.r, item.color.g, item.color.b, 1.0);
            cairo_arc(cr, sx, sy, r, 0.0, 2.0 * M_PI);
            cairo_fill_preserve(cr);
            cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.92);
            cairo_set_line_width(cr, 2.0);
            cairo_stroke(cr);

            std::string num_str = std::to_string(item.counter_value);
            PangoLayout* layout = pango_cairo_create_layout(cr);
            int pt = static_cast<int>(r * 0.95);
            std::string font_desc_str = (font_family.empty() ? "Sans" : font_family) + " Bold " + std::to_string(pt);
            PangoFontDescription* desc = pango_font_description_from_string(font_desc_str.c_str());
            pango_layout_set_font_description(layout, desc);
            pango_font_description_free(desc);
            pango_layout_set_text(layout, num_str.c_str(), -1);

            int tw = 0, th = 0;
            pango_layout_get_pixel_size(layout, &tw, &th);
            cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 1.0);
            cairo_move_to(cr, sx - tw * 0.5, sy - th * 0.5);
            pango_cairo_show_layout(cr, layout);
            g_object_unref(layout);
            break;
        }
    }

    cairo_restore(cr);
}

void render_all_annotations(
    cairo_t* cr,
    const std::vector<Annotation>& items,
    cairo_surface_t* base_surface,
    double base_origin_x,
    double base_origin_y,
    double base_scale_x,
    double base_scale_y,
    double draw_offset_x,
    double draw_offset_y,
    const std::string& font_family
) {
    for (const auto& item : items) {
        render_annotation(
            cr, item, base_surface,
            base_origin_x, base_origin_y, base_scale_x, base_scale_y,
            draw_offset_x, draw_offset_y, font_family
        );
    }
}

} // namespace miqushot
