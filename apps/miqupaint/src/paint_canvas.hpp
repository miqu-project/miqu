#pragma once

#include <miqutoolkit/core/color.hpp>
#include <miqutoolkit/core/types.hpp>
#include <miqutoolkit/view/view.hpp>

#include <cairo/cairo.h>
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace miqu {

struct CairoSurfaceDeleter {
    void operator()(cairo_surface_t* s) const {
        if (s) cairo_surface_destroy(s);
    }
};
using PaintSurfacePtr = std::unique_ptr<cairo_surface_t, CairoSurfaceDeleter>;

enum class PaintTool {
    Pencil,
    Brush,
    Eraser,
    Fill,
    Eyedropper,
    Line,
    Rect,
    Ellipse,
    Select,
    Text,
};

enum class ShapeFillMode {
    Outline,
    Filled,
    Both,
};

class PaintCanvasView : public View {
public:
    PaintCanvasView(int canvas_w = 960, int canvas_h = 600);
    ~PaintCanvasView() override = default;

    // Document operations
    void new_canvas(int w, int h, const Color& bg = Color(1.0f, 1.0f, 1.0f, 1.0f));
    bool load_image(const std::string& path);
    bool save_image(const std::string& path) const;
    void clear_canvas();
    void resize_canvas(int new_w, int new_h);

    // Undo / Redo
    bool can_undo() const { return !m_undo_stack.empty(); }
    bool can_redo() const { return !m_redo_stack.empty(); }
    void undo();
    void redo();

    // Tool & style state
    void set_tool(PaintTool tool);
    PaintTool tool() const { return m_tool; }

    void set_stroke_size(int px);
    int stroke_size() const { return m_stroke_size; }

    void set_fill_mode(ShapeFillMode mode) { m_fill_mode = mode; request_redraw(); }
    ShapeFillMode fill_mode() const { return m_fill_mode; }

    void set_primary_color(const Color& c) { m_primary_color = c; }
    const Color& primary_color() const { return m_primary_color; }

    void set_secondary_color(const Color& c) { m_secondary_color = c; }
    const Color& secondary_color() const { return m_secondary_color; }

    void swap_colors();

    // Zoom & view
    double zoom() const { return m_zoom; }
    void set_zoom(double z);
    void zoom_in() { set_zoom(m_zoom * 1.25); }
    void zoom_out() { set_zoom(m_zoom / 1.25); }
    void reset_zoom() { m_pan_x = 0.0; m_pan_y = 0.0; set_zoom(1.0); }

    int canvas_width() const { return m_canvas_w; }
    int canvas_height() const { return m_canvas_h; }
    bool has_selection() const { return m_has_selection; }
    bool is_text_active() const { return m_text_active; }
    bool captures_text_input() const override { return m_text_active; }

    // Selection helpers
    void delete_selection();
    void commit_selection();
    void commit_text();
    void cancel_text();

    // Callbacks
    void set_on_state_changed(std::function<void()> cb) { m_on_state_changed = std::move(cb); }
    void set_on_colors_changed(std::function<void()> cb) { m_on_colors_changed = std::move(cb); }
    void set_on_cursor_moved(std::function<void(int, int, bool)> cb) { m_on_cursor_moved = std::move(cb); }

    // View overrides
    void draw(cairo_t* cr, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_scroll(double delta, uint32_t axis_source = 0) override;
    bool on_key(const KeyPressEvent& event) override;

private:
    enum class DragMode {
        None,
        Drawing,
        Selecting,
        MovingSelection,
        ResizingCanvas,
        Panning,
    };

    PaintSurfacePtr clone_surface(cairo_surface_t* src) const;
    void push_undo();
    void notify_state_changed();

    // Coordinate mapping
    void compute_canvas_screen_rect(const Rect& bounds, double& ox, double& oy, double& sw, double& sh) const;
    bool screen_to_canvas(double lx, double ly, const Rect& bounds, double& cx, double& cy) const;

    // Raster helpers
    void draw_stroke_segment(cairo_t* cr, double x1, double y1, double x2, double y2, const Color& col, int size, bool crisp);
    void draw_shape_on(cairo_t* cr, PaintTool shape, double x1, double y1, double x2, double y2,
                       const Color& stroke_col, const Color& fill_col, bool shift_snap) const;
    void flood_fill(int sx, int sy, const Color& fill_col);
    Color sample_pixel(int x, int y) const;

    int m_canvas_w = 960;
    int m_canvas_h = 600;
    PaintSurfacePtr m_surface;
    std::vector<PaintSurfacePtr> m_undo_stack;
    std::vector<PaintSurfacePtr> m_redo_stack;
    static constexpr size_t kMaxUndo = 30;

    PaintTool m_tool = PaintTool::Pencil;
    int m_stroke_size = 3;
    ShapeFillMode m_fill_mode = ShapeFillMode::Outline;
    Color m_primary_color = Color(0.0f, 0.0f, 0.0f, 1.0f);
    Color m_secondary_color = Color(1.0f, 1.0f, 1.0f, 1.0f);

    double m_zoom = 1.0;
    double m_pan_x = 0.0;
    double m_pan_y = 0.0;
    Rect m_last_bounds;

    DragMode m_drag_mode = DragMode::None;
    MouseButton m_active_button = MouseButton::Left;
    double m_start_cx = 0.0;
    double m_start_cy = 0.0;
    double m_curr_cx = 0.0;
    double m_curr_cy = 0.0;
    double m_last_screen_x = 0.0;
    double m_last_screen_y = 0.0;
    bool m_shift_down = false;

    // Selection state
    bool m_has_selection = false;
    int m_sel_x = 0;
    int m_sel_y = 0;
    int m_sel_w = 0;
    int m_sel_h = 0;
    PaintSurfacePtr m_floating_sel;
    double m_sel_drag_off_x = 0.0;
    double m_sel_drag_off_y = 0.0;

    // Resize preview
    int m_resize_preview_w = 0;
    int m_resize_preview_h = 0;

    // Text tool state
    bool m_text_active = false;
    int m_text_x = 0;
    int m_text_y = 0;
    std::string m_text_buffer;

    std::function<void()> m_on_state_changed;
    std::function<void()> m_on_colors_changed;
    std::function<void(int, int, bool)> m_on_cursor_moved;
};

} // namespace miqu
