#pragma once

#include <miqutoolkit/core/color.hpp>
#include <cairo.h>
#include <string>
#include <vector>

namespace miqushot {

enum class ToolType {
    Select = 0,
    Arrow,
    Rectangle,
    Highlight,
    Ellipse,
    Freehand,
    Text,
    Blur,
    Counter
};

struct Point2D {
    double x = 0.0;
    double y = 0.0;
};

struct Annotation {
    ToolType type = ToolType::Arrow;
    miqu::Color color;
    double stroke_width = 3.0;
    Point2D start{};
    Point2D end{};
    std::vector<Point2D> points; // For Freehand
    std::string text;            // For Text
    int counter_value = 1;       // For Counter
    int pixelate_block = 12;     // For Blur
};

class AnnotationStore {
public:
    void add(Annotation item);
    bool undo();
    bool redo();
    void clear();

    bool can_undo() const { return !m_items.empty(); }
    bool can_redo() const { return !m_redo.empty(); }
    int next_counter_number() const;

    const std::vector<Annotation>& items() const { return m_items; }

private:
    std::vector<Annotation> m_items;
    std::vector<Annotation> m_redo;
};

/// Render a single annotation onto `cr` in coordinates relative to `(origin_x, origin_y)`.
/// `base_surface` is the un-annotated image surface (used for Blur/Pixelate sampling),
/// with `base_scale` mapping logical coords to `base_surface` pixel coords.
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
);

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
);

} // namespace miqushot
