#include "paint_canvas.hpp"

#include <miqutoolkit/core/config.hpp>
#include <gdk-pixbuf/gdk-pixbuf.h>
#include <pango/pangocairo.h>
#include <xkbcommon/xkbcommon-keysyms.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <queue>

namespace miqu {

namespace {

struct GErrorDeleter {
    void operator()(GError* e) const { if (e) g_error_free(e); }
};
using GErrorPtr = std::unique_ptr<GError, GErrorDeleter>;

struct GObjectDeleter {
    void operator()(gpointer p) const { if (p) g_object_unref(p); }
};
template <typename T>
using GObjectPtr = std::unique_ptr<T, GObjectDeleter>;

struct CairoDeleter {
    void operator()(cairo_t* c) const { if (c) cairo_destroy(c); }
};
using CairoPtr = std::unique_ptr<cairo_t, CairoDeleter>;

struct PangoDescDeleter {
    void operator()(PangoFontDescription* d) const { if (d) pango_font_description_free(d); }
};
using PangoDescPtr = std::unique_ptr<PangoFontDescription, PangoDescDeleter>;

uint32_t color_to_argb32(const Color& c) {
    uint8_t a = static_cast<uint8_t>(std::clamp(std::round(c.a * 255.0f), 0.0f, 255.0f));
    uint8_t r = static_cast<uint8_t>(std::clamp(std::round(c.r * 255.0f * c.a), 0.0f, 255.0f));
    uint8_t g = static_cast<uint8_t>(std::clamp(std::round(c.g * 255.0f * c.a), 0.0f, 255.0f));
    uint8_t b = static_cast<uint8_t>(std::clamp(std::round(c.b * 255.0f * c.a), 0.0f, 255.0f));
    return (static_cast<uint32_t>(a) << 24) |
           (static_cast<uint32_t>(r) << 16) |
           (static_cast<uint32_t>(g) << 8) |
           static_cast<uint32_t>(b);
}

Color argb32_to_color(uint32_t px) {
    uint8_t a = (px >> 24) & 0xFF;
    uint8_t r = (px >> 16) & 0xFF;
    uint8_t g = (px >> 8) & 0xFF;
    uint8_t b = px & 0xFF;
    if (a == 0) return Color(1.0f, 1.0f, 1.0f, 1.0f);
    float af = a / 255.0f;
    return Color((r / 255.0f) / af, (g / 255.0f) / af, (b / 255.0f) / af, af);
}

void draw_checkerboard(cairo_t* cr, double x, double y, double w, double h) {
    cairo_save(cr);
    cairo_rectangle(cr, x, y, w, h);
    cairo_clip(cr);
    cairo_set_source_rgb(cr, 0.92, 0.92, 0.92);
    cairo_paint(cr);
    cairo_set_source_rgb(cr, 0.84, 0.84, 0.84);
    constexpr int cell = 10;
    for (int row = 0; row * cell < static_cast<int>(h) + cell; ++row) {
        for (int col = (row % 2); col * cell < static_cast<int>(w) + cell; col += 2) {
            cairo_rectangle(cr, x + col * cell, y + row * cell, cell, cell);
        }
    }
    cairo_fill(cr);
    cairo_restore(cr);
}

} // namespace

PaintCanvasView::PaintCanvasView(int canvas_w, int canvas_h) {
    set_focusable(true);
    new_canvas(canvas_w, canvas_h);
}

PaintSurfacePtr PaintCanvasView::clone_surface(cairo_surface_t* src) const {
    if (!src) return nullptr;
    int w = cairo_image_surface_get_width(src);
    int h = cairo_image_surface_get_height(src);
    PaintSurfacePtr copy(cairo_image_surface_create(CAIRO_FORMAT_ARGB32, w, h));
    cairo_t* cr = cairo_create(copy.get());
    cairo_set_operator(cr, CAIRO_OPERATOR_SOURCE);
    cairo_set_source_surface(cr, src, 0, 0);
    cairo_paint(cr);
    cairo_destroy(cr);
    return copy;
}

void PaintCanvasView::push_undo() {
    if (!m_surface) return;
    if (m_undo_stack.size() >= kMaxUndo) {
        m_undo_stack.erase(m_undo_stack.begin());
    }
    m_undo_stack.push_back(clone_surface(m_surface.get()));
    m_redo_stack.clear();
}

void PaintCanvasView::notify_state_changed() {
    if (m_on_state_changed) m_on_state_changed();
}

void PaintCanvasView::new_canvas(int w, int h, const Color& bg) {
    commit_selection();
    commit_text();
    m_canvas_w = std::clamp(w, 16, 8192);
    m_canvas_h = std::clamp(h, 16, 8192);
    m_surface.reset(cairo_image_surface_create(CAIRO_FORMAT_ARGB32, m_canvas_w, m_canvas_h));
    cairo_t* cr = cairo_create(m_surface.get());
    cairo_set_source_rgba(cr, bg.r, bg.g, bg.b, bg.a);
    cairo_paint(cr);
    cairo_destroy(cr);
    m_undo_stack.clear();
    m_redo_stack.clear();
    m_pan_x = 0.0;
    m_pan_y = 0.0;
    m_zoom = 1.0;
    request_redraw();
    notify_state_changed();
}

bool PaintCanvasView::load_image(const std::string& path) {
    GError* raw_err = nullptr;
    GObjectPtr<GdkPixbuf> pb(gdk_pixbuf_new_from_file(path.c_str(), &raw_err));
    GErrorPtr err(raw_err);
    if (!pb) return false;

    int w = gdk_pixbuf_get_width(pb.get());
    int h = gdk_pixbuf_get_height(pb.get());
    int n_ch = gdk_pixbuf_get_n_channels(pb.get());
    int bps = gdk_pixbuf_get_bits_per_sample(pb.get());
    int rowstride = gdk_pixbuf_get_rowstride(pb.get());
    const guchar* pixels = gdk_pixbuf_get_pixels(pb.get());
    if (!pixels || w <= 0 || h <= 0 || w > 16384 || h > 16384 || n_ch < 3 || bps != 8 || rowstride < w * n_ch) {
        return false;
    }

    commit_selection();
    commit_text();

    m_canvas_w = std::max(1, w);
    m_canvas_h = std::max(1, h);
    m_surface.reset(cairo_image_surface_create(CAIRO_FORMAT_ARGB32, m_canvas_w, m_canvas_h));
    cairo_surface_flush(m_surface.get());

    uint8_t* dst = cairo_image_surface_get_data(m_surface.get());
    int dst_stride = cairo_image_surface_get_stride(m_surface.get());

    for (int y = 0; y < h; ++y) {
        const guchar* src_row = pixels + y * rowstride;
        uint32_t* dst_row = reinterpret_cast<uint32_t*>(dst + y * dst_stride);
        for (int x = 0; x < w; ++x) {
            uint8_t r = src_row[x * n_ch + 0];
            uint8_t g = src_row[x * n_ch + 1];
            uint8_t b = src_row[x * n_ch + 2];
            uint8_t a = (n_ch >= 4) ? src_row[x * n_ch + 3] : 255;
            uint8_t pr = static_cast<uint8_t>((r * a + 127) / 255);
            uint8_t pg = static_cast<uint8_t>((g * a + 127) / 255);
            uint8_t pb_v = static_cast<uint8_t>((b * a + 127) / 255);
            dst_row[x] = (static_cast<uint32_t>(a) << 24) |
                         (static_cast<uint32_t>(pr) << 16) |
                         (static_cast<uint32_t>(pg) << 8) |
                         static_cast<uint32_t>(pb_v);
        }
    }
    cairo_surface_mark_dirty(m_surface.get());

    m_undo_stack.clear();
    m_redo_stack.clear();
    m_pan_x = 0.0;
    m_pan_y = 0.0;
    m_zoom = 1.0;
    request_redraw();
    notify_state_changed();
    return true;
}

bool PaintCanvasView::save_image(const std::string& path) const {
    if (!m_surface || path.empty()) return false;

    std::string ext;
    auto dot = path.find_last_of('.');
    if (dot != std::string::npos) {
        ext = path.substr(dot + 1);
        for (auto& ch : ext) ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    }

    if (ext.empty() || ext == "png") {
        return cairo_surface_write_to_png(m_surface.get(), path.c_str()) == CAIRO_STATUS_SUCCESS;
    }

    // Convert Cairo ARGB32 surface to GdkPixbuf for jpg/bmp/webp
    cairo_surface_flush(m_surface.get());
    const uint8_t* src = cairo_image_surface_get_data(m_surface.get());
    int src_stride = cairo_image_surface_get_stride(m_surface.get());

    const bool is_jpeg = (ext == "jpg" || ext == "jpeg");
    const bool has_alpha = !is_jpeg;
    GObjectPtr<GdkPixbuf> pb(gdk_pixbuf_new(GDK_COLORSPACE_RGB, has_alpha ? TRUE : FALSE, 8, m_canvas_w, m_canvas_h));
    if (!pb) return false;
    guchar* dst = gdk_pixbuf_get_pixels(pb.get());
    int dst_stride = gdk_pixbuf_get_rowstride(pb.get());
    const int dch = has_alpha ? 4 : 3;

    for (int y = 0; y < m_canvas_h; ++y) {
        const uint32_t* srow = reinterpret_cast<const uint32_t*>(src + y * src_stride);
        guchar* drow = dst + y * dst_stride;
        for (int x = 0; x < m_canvas_w; ++x) {
            uint32_t px = srow[x];
            uint8_t a = (px >> 24) & 0xFF;
            uint8_t r = (px >> 16) & 0xFF;
            uint8_t g = (px >> 8) & 0xFF;
            uint8_t b = px & 0xFF;
            if (has_alpha) {
                if (a > 0 && a < 255) {
                    r = static_cast<uint8_t>(std::min(255, (r * 255) / a));
                    g = static_cast<uint8_t>(std::min(255, (g * 255) / a));
                    b = static_cast<uint8_t>(std::min(255, (b * 255) / a));
                }
                drow[x * dch + 0] = r;
                drow[x * dch + 1] = g;
                drow[x * dch + 2] = b;
                drow[x * dch + 3] = a;
            } else {
                // Composite premultiplied ARGB onto white for opaque JPEG output
                uint8_t inv_a = static_cast<uint8_t>(255 - a);
                drow[x * dch + 0] = static_cast<uint8_t>(std::min(255, r + inv_a));
                drow[x * dch + 1] = static_cast<uint8_t>(std::min(255, g + inv_a));
                drow[x * dch + 2] = static_cast<uint8_t>(std::min(255, b + inv_a));
            }
        }
    }

    const char* fmt = is_jpeg ? "jpeg"
                    : (ext == "bmp") ? "bmp"
                    : (ext == "webp") ? "webp"
                    : "png";
    GError* raw_err = nullptr;
    gboolean ok = gdk_pixbuf_save(pb.get(), path.c_str(), fmt, &raw_err, nullptr);
    GErrorPtr err(raw_err);
    return ok == TRUE;
}

void PaintCanvasView::clear_canvas() {
    commit_selection();
    commit_text();
    push_undo();
    cairo_t* cr = cairo_create(m_surface.get());
    cairo_set_operator(cr, CAIRO_OPERATOR_SOURCE);
    cairo_set_source_rgba(cr, m_secondary_color.r, m_secondary_color.g, m_secondary_color.b, m_secondary_color.a);
    cairo_paint(cr);
    cairo_destroy(cr);
    request_redraw();
    notify_state_changed();
}

void PaintCanvasView::resize_canvas(int new_w, int new_h) {
    new_w = std::clamp(new_w, 16, 8192);
    new_h = std::clamp(new_h, 16, 8192);
    if (new_w == m_canvas_w && new_h == m_canvas_h) return;

    commit_selection();
    commit_text();
    push_undo();

    PaintSurfacePtr next(cairo_image_surface_create(CAIRO_FORMAT_ARGB32, new_w, new_h));
    cairo_t* cr = cairo_create(next.get());
    cairo_set_source_rgba(cr, m_secondary_color.r, m_secondary_color.g, m_secondary_color.b, m_secondary_color.a);
    cairo_paint(cr);
    cairo_set_source_surface(cr, m_surface.get(), 0, 0);
    cairo_paint(cr);
    cairo_destroy(cr);

    m_surface = std::move(next);
    m_canvas_w = new_w;
    m_canvas_h = new_h;
    request_redraw();
    notify_state_changed();
}

void PaintCanvasView::undo() {
    if (m_undo_stack.empty()) return;
    commit_selection();
    cancel_text();
    m_redo_stack.push_back(clone_surface(m_surface.get()));
    m_surface = std::move(m_undo_stack.back());
    m_undo_stack.pop_back();
    m_canvas_w = cairo_image_surface_get_width(m_surface.get());
    m_canvas_h = cairo_image_surface_get_height(m_surface.get());
    request_redraw();
    notify_state_changed();
}

void PaintCanvasView::redo() {
    if (m_redo_stack.empty()) return;
    commit_selection();
    cancel_text();
    m_undo_stack.push_back(clone_surface(m_surface.get()));
    m_surface = std::move(m_redo_stack.back());
    m_redo_stack.pop_back();
    m_canvas_w = cairo_image_surface_get_width(m_surface.get());
    m_canvas_h = cairo_image_surface_get_height(m_surface.get());
    request_redraw();
    notify_state_changed();
}

void PaintCanvasView::set_tool(PaintTool tool) {
    if (m_tool == tool) return;
    commit_selection();
    commit_text();
    m_tool = tool;
    request_redraw();
    notify_state_changed();
}

void PaintCanvasView::set_stroke_size(int px) {
    m_stroke_size = std::clamp(px, 1, 64);
    request_redraw();
    notify_state_changed();
}

void PaintCanvasView::swap_colors() {
    std::swap(m_primary_color, m_secondary_color);
    if (m_on_colors_changed) m_on_colors_changed();
    request_redraw();
}

void PaintCanvasView::set_zoom(double z) {
    m_zoom = std::clamp(z, 0.25, 8.0);
    request_redraw();
    notify_state_changed();
}

void PaintCanvasView::delete_selection() {
    if (!m_has_selection) return;
    if (m_floating_sel) {
        m_floating_sel.reset();
        m_has_selection = false;
    } else if (m_sel_w > 0 && m_sel_h > 0) {
        push_undo();
        cairo_t* cr = cairo_create(m_surface.get());
        cairo_set_source_rgba(cr, m_secondary_color.r, m_secondary_color.g, m_secondary_color.b, m_secondary_color.a);
        cairo_rectangle(cr, m_sel_x, m_sel_y, m_sel_w, m_sel_h);
        cairo_fill(cr);
        cairo_destroy(cr);
        m_has_selection = false;
    }
    request_redraw();
    notify_state_changed();
}

void PaintCanvasView::commit_selection() {
    if (!m_has_selection) return;
    if (m_floating_sel) {
        cairo_t* cr = cairo_create(m_surface.get());
        cairo_set_source_surface(cr, m_floating_sel.get(), m_sel_x, m_sel_y);
        cairo_paint(cr);
        cairo_destroy(cr);
        m_floating_sel.reset();
    }
    m_has_selection = false;
    request_redraw();
}

void PaintCanvasView::commit_text() {
    if (!m_text_active) return;
    if (!m_text_buffer.empty()) {
        push_undo();
        CairoPtr cr(cairo_create(m_surface.get()));
        GObjectPtr<PangoLayout> layout(pango_cairo_create_layout(cr.get()));
        int pt = std::max(12, 10 + m_stroke_size * 2);
        std::string desc_str = "Sans " + std::to_string(pt);
        PangoDescPtr desc(pango_font_description_from_string(desc_str.c_str()));
        pango_layout_set_font_description(layout.get(), desc.get());
        pango_layout_set_text(layout.get(), m_text_buffer.c_str(), -1);
        cairo_set_source_rgba(cr.get(), m_primary_color.r, m_primary_color.g, m_primary_color.b, m_primary_color.a);
        cairo_move_to(cr.get(), m_text_x, m_text_y);
        pango_cairo_show_layout(cr.get(), layout.get());
        notify_state_changed();
    }
    m_text_active = false;
    m_text_buffer.clear();
    request_redraw();
}

void PaintCanvasView::cancel_text() {
    if (!m_text_active) return;
    m_text_active = false;
    m_text_buffer.clear();
    request_redraw();
}

void PaintCanvasView::compute_canvas_screen_rect(const Rect& bounds, double& ox, double& oy, double& sw, double& sh) const {
    sw = m_canvas_w * m_zoom;
    sh = m_canvas_h * m_zoom;
    ox = bounds.x + (bounds.width - sw) * 0.5 + m_pan_x;
    oy = bounds.y + (bounds.height - sh) * 0.5 + m_pan_y;
}

bool PaintCanvasView::screen_to_canvas(double lx, double ly, const Rect& bounds, double& cx, double& cy) const {
    double ox, oy, sw, sh;
    compute_canvas_screen_rect(bounds, ox, oy, sw, sh);
    cx = (lx - ox) / m_zoom;
    cy = (ly - oy) / m_zoom;
    return cx >= 0.0 && cy >= 0.0 && cx < m_canvas_w && cy < m_canvas_h;
}

void PaintCanvasView::draw_stroke_segment(cairo_t* cr, double x1, double y1, double x2, double y2,
                                          const Color& col, int size, bool crisp) {
    cairo_save(cr);
    cairo_set_antialias(cr, crisp ? CAIRO_ANTIALIAS_NONE : CAIRO_ANTIALIAS_DEFAULT);
    cairo_set_source_rgba(cr, col.r, col.g, col.b, col.a);
    cairo_set_line_width(cr, static_cast<double>(size));
    cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
    cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);
    cairo_move_to(cr, x1, y1);
    cairo_line_to(cr, x2, y2);
    cairo_stroke(cr);
    cairo_restore(cr);
}

void PaintCanvasView::draw_shape_on(cairo_t* cr, PaintTool shape, double x1, double y1, double x2, double y2,
                                    const Color& stroke_col, const Color& fill_col, bool shift_snap) const {
    double dx = x2 - x1;
    double dy = y2 - y1;
    if (shift_snap) {
        if (shape == PaintTool::Line) {
            double angle = std::atan2(dy, dx);
            double snapped = std::round(angle / (M_PI / 4.0)) * (M_PI / 4.0);
            double len = std::hypot(dx, dy);
            x2 = x1 + len * std::cos(snapped);
            y2 = y1 + len * std::sin(snapped);
        } else {
            double s = std::max(std::abs(dx), std::abs(dy));
            x2 = x1 + (dx >= 0 ? s : -s);
            y2 = y1 + (dy >= 0 ? s : -s);
        }
    }

    cairo_save(cr);
    cairo_set_line_width(cr, static_cast<double>(m_stroke_size));
    cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
    cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);

    if (shape == PaintTool::Line) {
        cairo_set_source_rgba(cr, stroke_col.r, stroke_col.g, stroke_col.b, stroke_col.a);
        cairo_move_to(cr, x1, y1);
        cairo_line_to(cr, x2, y2);
        cairo_stroke(cr);
        cairo_restore(cr);
        return;
    }

    double rx = std::min(x1, x2);
    double ry = std::min(y1, y2);
    double rw = std::abs(x2 - x1);
    double rh = std::abs(y2 - y1);

    if (shape == PaintTool::Rect) {
        cairo_rectangle(cr, rx, ry, rw, rh);
    } else if (shape == PaintTool::Ellipse) {
        if (rw > 0.5 && rh > 0.5) {
            cairo_save(cr);
            cairo_translate(cr, rx + rw * 0.5, ry + rh * 0.5);
            cairo_scale(cr, rw * 0.5, rh * 0.5);
            cairo_arc(cr, 0.0, 0.0, 1.0, 0.0, 2.0 * M_PI);
            cairo_restore(cr);
        }
    }

    if (m_fill_mode == ShapeFillMode::Filled) {
        cairo_set_source_rgba(cr, stroke_col.r, stroke_col.g, stroke_col.b, stroke_col.a);
        cairo_fill(cr);
    } else if (m_fill_mode == ShapeFillMode::Both) {
        cairo_set_source_rgba(cr, fill_col.r, fill_col.g, fill_col.b, fill_col.a);
        cairo_fill_preserve(cr);
        cairo_set_source_rgba(cr, stroke_col.r, stroke_col.g, stroke_col.b, stroke_col.a);
        cairo_stroke(cr);
    } else {
        cairo_set_source_rgba(cr, stroke_col.r, stroke_col.g, stroke_col.b, stroke_col.a);
        cairo_stroke(cr);
    }
    cairo_restore(cr);
}

void PaintCanvasView::flood_fill(int sx, int sy, const Color& fill_col) {
    if (!m_surface || sx < 0 || sy < 0 || sx >= m_canvas_w || sy >= m_canvas_h) return;
    cairo_surface_flush(m_surface.get());
    uint8_t* data = cairo_image_surface_get_data(m_surface.get());
    int stride = cairo_image_surface_get_stride(m_surface.get());

    auto get_px = [&](int x, int y) -> uint32_t {
        return reinterpret_cast<const uint32_t*>(data + y * stride)[x];
    };
    auto set_px = [&](int x, int y, uint32_t v) {
        reinterpret_cast<uint32_t*>(data + y * stride)[x] = v;
    };

    uint32_t target = get_px(sx, sy);
    uint32_t replacement = color_to_argb32(fill_col);
    if (target == replacement) return;

    push_undo();

    std::vector<uint8_t> visited(static_cast<size_t>(m_canvas_w) * m_canvas_h, 0);
    std::queue<std::pair<int, int>> q;
    q.push({sx, sy});
    visited[static_cast<size_t>(sy) * m_canvas_w + sx] = 1;

    while (!q.empty()) {
        auto [cx, cy] = q.front();
        q.pop();
        set_px(cx, cy, replacement);

        const int dx[4] = {-1, 1, 0, 0};
        const int dy[4] = {0, 0, -1, 1};
        for (int i = 0; i < 4; ++i) {
            int nx = cx + dx[i];
            int ny = cy + dy[i];
            if (nx < 0 || ny < 0 || nx >= m_canvas_w || ny >= m_canvas_h) continue;
            size_t idx = static_cast<size_t>(ny) * m_canvas_w + nx;
            if (!visited[idx] && get_px(nx, ny) == target) {
                visited[idx] = 1;
                q.push({nx, ny});
            }
        }
    }
    cairo_surface_mark_dirty(m_surface.get());
    request_redraw();
    notify_state_changed();
}

Color PaintCanvasView::sample_pixel(int x, int y) const {
    if (!m_surface || x < 0 || y < 0 || x >= m_canvas_w || y >= m_canvas_h) {
        return m_primary_color;
    }
    cairo_surface_flush(m_surface.get());
    const uint8_t* data = cairo_image_surface_get_data(m_surface.get());
    int stride = cairo_image_surface_get_stride(m_surface.get());
    uint32_t px = reinterpret_cast<const uint32_t*>(data + y * stride)[x];
    return argb32_to_color(px);
}

void PaintCanvasView::draw(cairo_t* cr, const Rect& bounds) {
    m_last_bounds = bounds;
    const auto cfg = Config::get();

    // Workspace backdrop
    cairo_save(cr);
    cairo_rectangle(cr, bounds.x, bounds.y, bounds.width, bounds.height);
    cairo_clip(cr);

    Color ws_bg = cfg->colors.surface_variant.with_alpha(0.30f);
    cairo_set_source_rgba(cr, ws_bg.r, ws_bg.g, ws_bg.b, 1.0);
    cairo_paint(cr);

    double ox, oy, sw, sh;
    compute_canvas_screen_rect(bounds, ox, oy, sw, sh);

    // Subtle drop shadow under canvas
    cairo_set_source_rgba(cr, 0.0, 0.0, 0.0, 0.22);
    cairo_rectangle(cr, ox + 3, oy + 4, sw, sh);
    cairo_fill(cr);

    // Checkerboard + raster surface
    draw_checkerboard(cr, ox, oy, sw, sh);
    if (m_surface) {
        cairo_save(cr);
        cairo_translate(cr, ox, oy);
        cairo_scale(cr, m_zoom, m_zoom);
        cairo_set_source_surface(cr, m_surface.get(), 0, 0);
        cairo_pattern_set_filter(cairo_get_source(cr), m_zoom >= 2.0 ? CAIRO_FILTER_NEAREST : CAIRO_FILTER_BILINEAR);
        cairo_paint(cr);

        // Live shape preview while dragging
        if (m_drag_mode == DragMode::Drawing &&
            (m_tool == PaintTool::Line || m_tool == PaintTool::Rect || m_tool == PaintTool::Ellipse)) {
            const Color& stroke_c = (m_active_button == MouseButton::Right) ? m_secondary_color : m_primary_color;
            const Color& fill_c = (m_active_button == MouseButton::Right) ? m_primary_color : m_secondary_color;
            draw_shape_on(cr, m_tool, m_start_cx, m_start_cy, m_curr_cx, m_curr_cy, stroke_c, fill_c, m_shift_down);
        }

        // Floating selection or selection marquee
        if (m_has_selection) {
            if (m_floating_sel) {
                cairo_set_source_surface(cr, m_floating_sel.get(), m_sel_x, m_sel_y);
                cairo_paint(cr);
            }
            cairo_save(cr);
            double dashes[2] = {4.0 / m_zoom, 4.0 / m_zoom};
            cairo_set_dash(cr, dashes, 2, 0.0);
            cairo_set_line_width(cr, 1.5 / m_zoom);
            cairo_set_source_rgb(cr, 0.15, 0.45, 0.95);
            cairo_rectangle(cr, m_sel_x, m_sel_y, m_sel_w, m_sel_h);
            cairo_stroke(cr);
            cairo_restore(cr);
        }

        // Active text preview
        if (m_text_active) {
            PangoLayout* layout = pango_cairo_create_layout(cr);
            int pt = std::max(12, 10 + m_stroke_size * 2);
            std::string desc_str = "Sans " + std::to_string(pt);
            PangoFontDescription* desc = pango_font_description_from_string(desc_str.c_str());
            pango_layout_set_font_description(layout, desc);
            pango_font_description_free(desc);
            std::string display_txt = m_text_buffer + "|";
            pango_layout_set_text(layout, display_txt.c_str(), -1);
            cairo_set_source_rgba(cr, m_primary_color.r, m_primary_color.g, m_primary_color.b, m_primary_color.a);
            cairo_move_to(cr, m_text_x, m_text_y);
            pango_cairo_show_layout(cr, layout);
            g_object_unref(layout);
        }
        cairo_restore(cr);
    }

    // Canvas border + bottom-right resize handle
    cairo_set_source_rgba(cr, cfg->colors.outline.r, cfg->colors.outline.g, cfg->colors.outline.b, 0.65);
    cairo_set_line_width(cr, 1.0);
    cairo_rectangle(cr, ox - 0.5, oy - 0.5, sw + 1.0, sh + 1.0);
    cairo_stroke(cr);

    // Resize handle square at bottom-right
    cairo_set_source_rgba(cr, cfg->colors.primary.r, cfg->colors.primary.g, cfg->colors.primary.b, 0.9);
    cairo_rectangle(cr, ox + sw - 4, oy + sh - 4, 8, 8);
    cairo_fill(cr);

    if (m_drag_mode == DragMode::ResizingCanvas) {
        double pw = m_resize_preview_w * m_zoom;
        double ph = m_resize_preview_h * m_zoom;
        double dashes[2] = {5.0, 5.0};
        cairo_set_dash(cr, dashes, 2, 0.0);
        cairo_set_source_rgba(cr, cfg->colors.primary.r, cfg->colors.primary.g, cfg->colors.primary.b, 0.9);
        cairo_rectangle(cr, ox, oy, pw, ph);
        cairo_stroke(cr);
        cairo_set_dash(cr, nullptr, 0, 0.0);
    }

    cairo_restore(cr);
}

bool PaintCanvasView::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    m_last_bounds = bounds;
    double ox, oy, sw, sh;
    compute_canvas_screen_rect(bounds, ox, oy, sw, sh);

    if (pressed) {
        request_focus();

        // Middle mouse pans
        if (button == MouseButton::Middle) {
            m_drag_mode = DragMode::Panning;
            m_last_screen_x = lx;
            m_last_screen_y = ly;
            return true;
        }

        // Bottom-right resize handle
        if (button == MouseButton::Left &&
            lx >= ox + sw - 8 && lx <= ox + sw + 10 &&
            ly >= oy + sh - 8 && ly <= oy + sh + 10) {
            m_drag_mode = DragMode::ResizingCanvas;
            m_resize_preview_w = m_canvas_w;
            m_resize_preview_h = m_canvas_h;
            return true;
        }

        double cx = (lx - ox) / m_zoom;
        double cy = (ly - oy) / m_zoom;
        if (cx < 0 || cy < 0 || cx >= m_canvas_w || cy >= m_canvas_h) {
            commit_selection();
            commit_text();
            return true;
        }

        m_active_button = button;
        const Color& active_col = (button == MouseButton::Right) ? m_secondary_color : m_primary_color;

        if (m_tool == PaintTool::Eyedropper) {
            Color sampled = sample_pixel(static_cast<int>(cx), static_cast<int>(cy));
            if (button == MouseButton::Right) m_secondary_color = sampled;
            else m_primary_color = sampled;
            if (m_on_colors_changed) m_on_colors_changed();
            request_redraw();
            return true;
        }

        if (m_tool == PaintTool::Fill) {
            flood_fill(static_cast<int>(cx), static_cast<int>(cy), active_col);
            return true;
        }

        if (m_tool == PaintTool::Text) {
            if (m_text_active) commit_text();
            m_text_active = true;
            m_text_x = static_cast<int>(cx);
            m_text_y = static_cast<int>(cy);
            m_text_buffer.clear();
            request_redraw();
            notify_state_changed();
            return true;
        }

        if (m_tool == PaintTool::Select) {
            if (m_has_selection && cx >= m_sel_x && cx <= m_sel_x + m_sel_w &&
                cy >= m_sel_y && cy <= m_sel_y + m_sel_h) {
                // Lift selection into floating buffer on first move
                if (!m_floating_sel && m_sel_w > 0 && m_sel_h > 0) {
                    push_undo();
                    m_floating_sel.reset(cairo_image_surface_create(CAIRO_FORMAT_ARGB32, m_sel_w, m_sel_h));
                    cairo_t* fcr = cairo_create(m_floating_sel.get());
                    cairo_set_source_surface(fcr, m_surface.get(), -m_sel_x, -m_sel_y);
                    cairo_paint(fcr);
                    cairo_destroy(fcr);

                    cairo_t* cr = cairo_create(m_surface.get());
                    cairo_set_source_rgba(cr, m_secondary_color.r, m_secondary_color.g, m_secondary_color.b, m_secondary_color.a);
                    cairo_rectangle(cr, m_sel_x, m_sel_y, m_sel_w, m_sel_h);
                    cairo_fill(cr);
                    cairo_destroy(cr);
                }
                m_drag_mode = DragMode::MovingSelection;
                m_sel_drag_off_x = cx - m_sel_x;
                m_sel_drag_off_y = cy - m_sel_y;
                return true;
            }
            commit_selection();
            m_drag_mode = DragMode::Selecting;
            m_start_cx = cx;
            m_start_cy = cy;
            m_sel_x = static_cast<int>(cx);
            m_sel_y = static_cast<int>(cy);
            m_sel_w = 0;
            m_sel_h = 0;
            m_has_selection = true;
            request_redraw();
            return true;
        }

        // Drawing tools
        commit_selection();
        commit_text();
        push_undo();
        m_drag_mode = DragMode::Drawing;
        m_start_cx = cx;
        m_start_cy = cy;
        m_curr_cx = cx;
        m_curr_cy = cy;

        if (m_tool == PaintTool::Pencil || m_tool == PaintTool::Brush || m_tool == PaintTool::Eraser) {
            const Color& col = (m_tool == PaintTool::Eraser) ? m_secondary_color : active_col;
            cairo_t* cr = cairo_create(m_surface.get());
            draw_stroke_segment(cr, cx, cy, cx + 0.01, cy + 0.01, col, m_stroke_size, m_tool == PaintTool::Pencil);
            cairo_destroy(cr);
            request_redraw();
        }
        return true;
    }

    // Mouse button released
    if (m_drag_mode == DragMode::Panning) {
        m_drag_mode = DragMode::None;
        return true;
    }
    if (m_drag_mode == DragMode::ResizingCanvas) {
        m_drag_mode = DragMode::None;
        resize_canvas(m_resize_preview_w, m_resize_preview_h);
        return true;
    }
    if (m_drag_mode == DragMode::Selecting) {
        m_drag_mode = DragMode::None;
        if (m_sel_w < 2 || m_sel_h < 2) m_has_selection = false;
        request_redraw();
        return true;
    }
    if (m_drag_mode == DragMode::MovingSelection) {
        m_drag_mode = DragMode::None;
        request_redraw();
        return true;
    }
    if (m_drag_mode == DragMode::Drawing) {
        if (m_tool == PaintTool::Line || m_tool == PaintTool::Rect || m_tool == PaintTool::Ellipse) {
            const Color& stroke_c = (m_active_button == MouseButton::Right) ? m_secondary_color : m_primary_color;
            const Color& fill_c = (m_active_button == MouseButton::Right) ? m_primary_color : m_secondary_color;
            cairo_t* cr = cairo_create(m_surface.get());
            draw_shape_on(cr, m_tool, m_start_cx, m_start_cy, m_curr_cx, m_curr_cy, stroke_c, fill_c, m_shift_down);
            cairo_destroy(cr);
        }
        m_drag_mode = DragMode::None;
        request_redraw();
        notify_state_changed();
        return true;
    }
    return false;
}

bool PaintCanvasView::on_mouse_move(int lx, int ly, const Rect& bounds) {
    m_last_bounds = bounds;
    double ox, oy, sw, sh;
    compute_canvas_screen_rect(bounds, ox, oy, sw, sh);
    double cx = (lx - ox) / m_zoom;
    double cy = (ly - oy) / m_zoom;

    if (m_on_cursor_moved) {
        bool inside = (cx >= 0 && cy >= 0 && cx < m_canvas_w && cy < m_canvas_h);
        m_on_cursor_moved(static_cast<int>(cx), static_cast<int>(cy), inside);
    }

    if (m_drag_mode == DragMode::Panning) {
        m_pan_x += (lx - m_last_screen_x);
        m_pan_y += (ly - m_last_screen_y);
        m_last_screen_x = lx;
        m_last_screen_y = ly;
        request_redraw();
        return true;
    }

    if (m_drag_mode == DragMode::ResizingCanvas) {
        m_resize_preview_w = std::clamp(static_cast<int>(std::round(cx)), 16, 8192);
        m_resize_preview_h = std::clamp(static_cast<int>(std::round(cy)), 16, 8192);
        request_redraw();
        return true;
    }

    if (m_drag_mode == DragMode::Selecting) {
        double x1 = std::clamp(m_start_cx, 0.0, static_cast<double>(m_canvas_w));
        double y1 = std::clamp(m_start_cy, 0.0, static_cast<double>(m_canvas_h));
        double x2 = std::clamp(cx, 0.0, static_cast<double>(m_canvas_w));
        double y2 = std::clamp(cy, 0.0, static_cast<double>(m_canvas_h));
        m_sel_x = static_cast<int>(std::min(x1, x2));
        m_sel_y = static_cast<int>(std::min(y1, y2));
        m_sel_w = static_cast<int>(std::abs(x2 - x1));
        m_sel_h = static_cast<int>(std::abs(y2 - y1));
        request_redraw();
        return true;
    }

    if (m_drag_mode == DragMode::MovingSelection) {
        m_sel_x = static_cast<int>(std::round(cx - m_sel_drag_off_x));
        m_sel_y = static_cast<int>(std::round(cy - m_sel_drag_off_y));
        request_redraw();
        return true;
    }

    if (m_drag_mode == DragMode::Drawing) {
        if (m_tool == PaintTool::Pencil || m_tool == PaintTool::Brush || m_tool == PaintTool::Eraser) {
            const Color& active_col = (m_active_button == MouseButton::Right) ? m_secondary_color : m_primary_color;
            const Color& col = (m_tool == PaintTool::Eraser) ? m_secondary_color : active_col;
            cairo_t* cr = cairo_create(m_surface.get());
            draw_stroke_segment(cr, m_curr_cx, m_curr_cy, cx, cy, col, m_stroke_size, m_tool == PaintTool::Pencil);
            cairo_destroy(cr);
        }
        m_curr_cx = cx;
        m_curr_cy = cy;
        request_redraw();
        return true;
    }

    return false;
}

bool PaintCanvasView::on_scroll(double delta, uint32_t axis_source) {
    (void)axis_source;
    if (std::abs(delta) > 0.01) {
        if (delta < 0) zoom_in();
        else zoom_out();
        return true;
    }
    return false;
}

bool PaintCanvasView::on_key(const KeyPressEvent& event) {
    m_shift_down = event.has_shift();
    if (!event.pressed) return false;

    if (m_text_active) {
        if (event.keysym == XKB_KEY_Escape) {
            cancel_text();
            return true;
        }
        if (event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
            commit_text();
            return true;
        }
        if (event.keysym == XKB_KEY_BackSpace) {
            if (!m_text_buffer.empty()) {
                m_text_buffer.pop_back();
                request_redraw();
            }
            return true;
        }
        if (!event.utf8_text.empty() && !event.has_ctrl() && !event.has_alt()) {
            m_text_buffer += event.utf8_text;
            request_redraw();
            return true;
        }
        return false;
    }

    if (event.keysym == XKB_KEY_Escape && m_has_selection) {
        commit_selection();
        return true;
    }
    if ((event.keysym == XKB_KEY_Delete || event.keysym == XKB_KEY_BackSpace) && m_has_selection) {
        delete_selection();
        return true;
    }
    return false;
}

} // namespace miqu
