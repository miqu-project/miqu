#include "shot_overlay.hpp"
#include "pin_window.hpp"
#include "../capture/image_io.hpp"
#include "../config/shot_config.hpp"

#include <miqutoolkit/core/app_engine.hpp>
#include <miqutoolkit/view/view.hpp>
#include <pango/pangocairo.h>
#include <wlr-layer-shell-unstable-v1-client-protocol.h>
#include <xkbcommon/xkbcommon-keysyms.h>

#include <algorithm>
#include <cmath>
#include <cstdio>

namespace miqushot {

namespace {

enum class DragMode {
    None,
    CreatingSelection,
    MovingSelection,
    ResizingSelection,
    DrawingAnnotation
};

enum class ResizeHandle {
    None,
    TopLeft, Top, TopRight,
    Left, Right,
    BottomLeft, Bottom, BottomRight
};

struct ToolbarHit {
    miqu::Rect rect;
    enum class Kind {
        Tool,
        Color,
        StrokeWidth,
        Undo,
        Redo,
        Clear,
        Copy,
        Save,
        Pin,
        Cancel
    } kind;
    int value = 0;
    std::string label;
};

struct ShotSession {
    std::vector<CapturedOutput> outputs;
    std::vector<WindowRect> windows;
    std::vector<std::shared_ptr<miqu::Window>> overlay_windows;

    std::string explicit_save_path;
    bool clipboard_only = false;

    // Global logical selection rectangle
    bool has_selection = false;
    int sel_x = 0;
    int sel_y = 0;
    int sel_w = 0;
    int sel_h = 0;

    // Hover & drag state (in global logical coords)
    bool pointer_valid = false;
    double ptr_x = 0.0;
    double ptr_y = 0.0;
    DragMode drag_mode = DragMode::None;
    ResizeHandle resize_handle = ResizeHandle::None;
    double drag_start_x = 0.0;
    double drag_start_y = 0.0;
    int orig_sel_x = 0, orig_sel_y = 0, orig_sel_w = 0, orig_sel_h = 0;

    // Window snap candidate
    const WindowRect* hovered_window = nullptr;

    // Annotation state
    ToolType active_tool = ToolType::Select;
    miqu::Color active_color = miqu::Color::from_hex("#ff4757");
    double active_stroke = 3.0;
    AnnotationStore store;
    bool has_active_anno = false;
    Annotation active_anno;

    // Text input state
    bool editing_text = false;
    double text_x = 0.0;
    double text_y = 0.0;
    std::string text_buffer;

    // Cached toolbar hitboxes per output (updated on draw)
    std::vector<miqu::Color> palette = {
        miqu::Color::from_hex("#ff4757"),
        miqu::Color::from_hex("#ffa502"),
        miqu::Color::from_hex("#ffd32a"),
        miqu::Color::from_hex("#2ed573"),
        miqu::Color::from_hex("#1e90ff"),
        miqu::Color::from_hex("#a55eea"),
        miqu::Color::from_hex("#ffffff"),
        miqu::Color::from_hex("#1e272e")
    };

    void redraw_all() {
        for (auto& w : overlay_windows) {
            if (w) w->schedule_redraw();
        }
    }

    void close_all() {
        for (auto& w : overlay_windows) {
            if (w) w->request_close();
        }
    }

    const WindowRect* find_window_at(double gx, double gy) const {
        for (const auto& w : windows) {
            if (gx >= w.x && gx < w.x + w.width && gy >= w.y && gy < w.y + w.height) {
                return &w;
            }
        }
        return nullptr;
    }

    CairoSurfacePtr render_final_composite(int& out_w, int& out_h) {
        if (!has_selection || sel_w <= 0 || sel_h <= 0) return nullptr;
        out_w = sel_w;
        out_h = sel_h;

        CairoSurfacePtr comp = ScreenCapturer::composite_region(outputs, sel_x, sel_y, sel_w, sel_h);
        if (!comp) return nullptr;

        if (!store.items().empty()) {
            int pw = cairo_image_surface_get_width(comp.get());
            int ph = cairo_image_surface_get_height(comp.get());
            double sx = static_cast<double>(pw) / std::max(1, sel_w);
            double sy = static_cast<double>(ph) / std::max(1, sel_h);

            CairoPtr cr(cairo_create(comp.get()));
            cairo_scale(cr.get(), sx, sy);
            render_all_annotations(
                cr.get(), store.items(),
                comp.get(), sel_x, sel_y, sx, sy,
                static_cast<double>(sel_x), static_cast<double>(sel_y),
                ShotConfig::get().font_family
            );
        }
        return comp;
    }

    void finish_copy(bool also_save = false) {
        int w = 0, h = 0;
        auto surf = render_final_composite(w, h);
        if (!surf) {
            close_all();
            return;
        }
        const auto& cfg = ShotConfig::get();
        std::string saved_path;
        if (also_save || !explicit_save_path.empty()) {
            saved_path = explicit_save_path.empty()
                ? build_screenshot_path(cfg.save_dir, cfg.filename_format)
                : explicit_save_path;
            save_surface(surf.get(), saved_path);
        }
        bool copied = copy_surface_to_clipboard(surf.get());
        if (cfg.notify_on_capture) {
            if (!saved_path.empty() && copied) {
                send_notification("Screenshot Saved & Copied", saved_path, saved_path);
            } else if (copied) {
                send_notification("Screenshot Copied", std::to_string(w) + "×" + std::to_string(h) + " copied to clipboard");
            }
        }
        close_all();
    }

    void finish_save() {
        int w = 0, h = 0;
        auto surf = render_final_composite(w, h);
        if (!surf) {
            close_all();
            return;
        }
        const auto& cfg = ShotConfig::get();
        std::string path = explicit_save_path.empty()
            ? build_screenshot_path(cfg.save_dir, cfg.filename_format)
            : explicit_save_path;
        bool ok = save_surface(surf.get(), path);
        if (ok && cfg.copy_on_save) {
            copy_surface_to_clipboard(surf.get());
        }
        if (ok && cfg.notify_on_capture) {
            send_notification("Screenshot Saved", path, path);
        }
        close_all();
    }

    void finish_pin() {
        int w = 0, h = 0;
        auto surf = render_final_composite(w, h);
        close_all();
        if (surf) {
            show_pin_window(std::move(surf), w, h);
        }
    }
};

void draw_rounded_rect(cairo_t* cr, double x, double y, double w, double h, double r) {
    r = std::min({r, w * 0.5, h * 0.5});
    cairo_new_sub_path(cr);
    cairo_arc(cr, x + w - r, y + r, r, -M_PI * 0.5, 0.0);
    cairo_arc(cr, x + w - r, y + h - r, r, 0.0, M_PI * 0.5);
    cairo_arc(cr, x + r, y + h - r, r, M_PI * 0.5, M_PI);
    cairo_arc(cr, x + r, y + r, r, M_PI, M_PI * 1.5);
    cairo_close_path(cr);
}

void draw_pango_text(cairo_t* cr, const std::string& text, double x, double y,
                     const std::string& font_family, int pt_size, bool bold,
                     const miqu::Color& col, double alpha = 1.0,
                     int* out_w = nullptr, int* out_h = nullptr, bool measure_only = false) {
    PangoLayout* layout = pango_cairo_create_layout(cr);
    std::string desc_str = (font_family.empty() ? "Sans" : font_family) + (bold ? " Bold " : " ") + std::to_string(pt_size);
    PangoFontDescription* desc = pango_font_description_from_string(desc_str.c_str());
    pango_layout_set_font_description(layout, desc);
    pango_font_description_free(desc);
    pango_layout_set_text(layout, text.c_str(), -1);

    int tw = 0, th = 0;
    pango_layout_get_pixel_size(layout, &tw, &th);
    if (out_w) *out_w = tw;
    if (out_h) *out_h = th;

    if (!measure_only) {
        cairo_set_source_rgba(cr, col.r, col.g, col.b, col.a * alpha);
        cairo_move_to(cr, x, y);
        pango_cairo_show_layout(cr, layout);
    }
    g_object_unref(layout);
}

class ShotCanvasView : public miqu::View {
public:
    ShotCanvasView(std::shared_ptr<ShotSession> session, size_t output_index)
        : m_session(std::move(session)), m_output_index(output_index) {}

    void draw(cairo_t* cr, const miqu::Rect& bounds) override {
        if (!m_session || m_output_index >= m_session->outputs.size()) return;
        const auto& out = m_session->outputs[m_output_index];
        const auto& cfg = ShotConfig::get();

        // 1. Draw frozen screenshot surface
        if (out.surface) {
            cairo_save(cr);
            cairo_translate(cr, bounds.x, bounds.y);
            cairo_scale(cr,
                static_cast<double>(bounds.width) / std::max(1, out.pixel_w),
                static_cast<double>(bounds.height) / std::max(1, out.pixel_h)
            );
            cairo_set_source_surface(cr, out.surface.get(), 0, 0);
            cairo_pattern_set_filter(cairo_get_source(cr), CAIRO_FILTER_BILINEAR);
            cairo_paint(cr);
            cairo_restore(cr);
        }

        // Selection in local output coordinates
        double lx = m_session->sel_x - out.logical_x;
        double ly = m_session->sel_y - out.logical_y;
        double lw = m_session->sel_w;
        double lh = m_session->sel_h;

        // 2. Dimmed backdrop outside selection (or whole screen if no selection)
        cairo_save(cr);
        cairo_set_fill_rule(cr, CAIRO_FILL_RULE_EVEN_ODD);
        cairo_rectangle(cr, bounds.x, bounds.y, bounds.width, bounds.height);
        if (m_session->has_selection && lw > 0 && lh > 0) {
            cairo_rectangle(cr, lx, ly, lw, lh);
        }
        cairo_set_source_rgba(cr, 0.0, 0.0, 0.0, cfg.backdrop_opacity);
        cairo_fill(cr);
        cairo_restore(cr);

        // 3. Window snap highlight when no selection yet
        if (!m_session->has_selection && m_session->hovered_window && m_session->drag_mode == DragMode::None) {
            const auto* hw = m_session->hovered_window;
            double wx = hw->x - out.logical_x;
            double wy = hw->y - out.logical_y;
            if (wx + hw->width > 0 && wy + hw->height > 0 && wx < bounds.width && wy < bounds.height) {
                cairo_save(cr);
                cairo_set_source_rgba(cr, cfg.primary.r, cfg.primary.g, cfg.primary.b, 0.14);
                cairo_rectangle(cr, wx, wy, hw->width, hw->height);
                cairo_fill(cr);

                cairo_set_source_rgba(cr, cfg.primary.r, cfg.primary.g, cfg.primary.b, 0.95);
                cairo_set_line_width(cr, 2.0);
                cairo_rectangle(cr, wx + 1.0, wy + 1.0, hw->width - 2.0, hw->height - 2.0);
                cairo_stroke(cr);

                std::string label = hw->title.empty() ? hw->app_id : hw->title;
                if (label.size() > 42) label = label.substr(0, 39) + "...";
                if (!label.empty()) {
                    int tw = 0, th = 0;
                    draw_pango_text(cr, label, 0, 0, cfg.font_family, 10, true, cfg.on_surface, 1.0, &tw, &th, true);
                    double px = std::clamp(wx + 8.0, 8.0, std::max(8.0, bounds.width - tw - 24.0));
                    double py = std::max(8.0, wy + 8.0);
                    draw_rounded_rect(cr, px, py, tw + 16.0, th + 10.0, 6.0);
                    cairo_set_source_rgba(cr, cfg.surface.r, cfg.surface.g, cfg.surface.b, 0.92);
                    cairo_fill(cr);
                    draw_pango_text(cr, label, px + 8.0, py + 5.0, cfg.font_family, 10, true, cfg.on_surface);
                }
                cairo_restore(cr);
            }
        }

        // 4. Render annotations clipped to selection
        if (m_session->has_selection && lw > 0 && lh > 0) {
            cairo_save(cr);
            cairo_rectangle(cr, lx, ly, lw, lh);
            cairo_clip(cr);

            double sx = static_cast<double>(out.pixel_w) / std::max(1, out.logical_w);
            double sy = static_cast<double>(out.pixel_h) / std::max(1, out.logical_h);

            render_all_annotations(
                cr, m_session->store.items(),
                out.surface.get(), out.logical_x, out.logical_y, sx, sy,
                static_cast<double>(out.logical_x), static_cast<double>(out.logical_y),
                cfg.font_family
            );
            if (m_session->has_active_anno) {
                render_annotation(
                    cr, m_session->active_anno,
                    out.surface.get(), out.logical_x, out.logical_y, sx, sy,
                    static_cast<double>(out.logical_x), static_cast<double>(out.logical_y),
                    cfg.font_family
                );
            }
            if (m_session->editing_text) {
                Annotation preview;
                preview.type = ToolType::Text;
                preview.color = m_session->active_color;
                preview.stroke_width = m_session->active_stroke;
                preview.start = {m_session->text_x, m_session->text_y};
                preview.text = m_session->text_buffer + "|";
                render_annotation(
                    cr, preview,
                    out.surface.get(), out.logical_x, out.logical_y, sx, sy,
                    static_cast<double>(out.logical_x), static_cast<double>(out.logical_y),
                    cfg.font_family
                );
            }
            cairo_restore(cr);

            // Selection border + 8 resize handles
            cairo_save(cr);
            cairo_set_source_rgba(cr, cfg.primary.r, cfg.primary.g, cfg.primary.b, 0.95);
            cairo_set_line_width(cr, 1.5);
            cairo_rectangle(cr, lx + 0.5, ly + 0.5, lw - 1.0, lh - 1.0);
            cairo_stroke(cr);

            if (m_session->active_tool == ToolType::Select) {
                const double hr = 4.5;
                const double hx[3] = {lx, lx + lw * 0.5, lx + lw};
                const double hy[3] = {ly, ly + lh * 0.5, ly + lh};
                for (int iy = 0; iy < 3; ++iy) {
                    for (int ix = 0; ix < 3; ++ix) {
                        if (ix == 1 && iy == 1) continue;
                        cairo_arc(cr, hx[ix], hy[iy], hr, 0, 2.0 * M_PI);
                        cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 1.0);
                        cairo_fill_preserve(cr);
                        cairo_set_source_rgba(cr, cfg.primary.r, cfg.primary.g, cfg.primary.b, 1.0);
                        cairo_set_line_width(cr, 1.5);
                        cairo_stroke(cr);
                    }
                }
            }

            // Dimension badge
            std::string dim_text = std::to_string(m_session->sel_w) + " × " + std::to_string(m_session->sel_h);
            int dw = 0, dh = 0;
            draw_pango_text(cr, dim_text, 0, 0, cfg.font_family, 10, true, cfg.on_surface, 1.0, &dw, &dh, true);
            double bx = std::clamp(lx, 8.0, std::max(8.0, bounds.width - dw - 20.0));
            double by = (ly >= dh + 18.0) ? (ly - dh - 14.0) : (ly + 8.0);
            draw_rounded_rect(cr, bx, by, dw + 14.0, dh + 8.0, 6.0);
            cairo_set_source_rgba(cr, cfg.surface.r, cfg.surface.g, cfg.surface.b, 0.92);
            cairo_fill(cr);
            draw_pango_text(cr, dim_text, bx + 7.0, by + 4.0, cfg.font_family, 10, true, cfg.on_surface);
            cairo_restore(cr);
        }

        // 5. Crosshair & Magnifier before selection or while creating selection
        if (m_session->pointer_valid &&
            (!m_session->has_selection || m_session->drag_mode == DragMode::CreatingSelection || m_session->drag_mode == DragMode::ResizingSelection)) {
            double px = m_session->ptr_x - out.logical_x;
            double py = m_session->ptr_y - out.logical_y;
            if (px >= 0 && px < bounds.width && py >= 0 && py < bounds.height) {
                cairo_save(cr);
                cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.35);
                cairo_set_line_width(cr, 1.0);
                cairo_move_to(cr, px + 0.5, 0);
                cairo_line_to(cr, px + 0.5, bounds.height);
                cairo_move_to(cr, 0, py + 0.5);
                cairo_line_to(cr, bounds.width, py + 0.5);
                cairo_stroke(cr);

                if (cfg.show_magnifier && out.surface) {
                    draw_magnifier(cr, out, px, py, bounds);
                }
                cairo_restore(cr);
            }
        }

        // 6. Floating Annotation & Action Toolbar (when selection exists and not currently dragging)
        m_hits.clear();
        if (m_session->has_selection && lw > 8 && lh > 8 &&
            m_session->drag_mode != DragMode::CreatingSelection) {
            // Show toolbar on the output that contains the selection's bottom-center (or overlaps most)
            if (lx + lw > 0 && ly + lh > 0 && lx < bounds.width && ly < bounds.height) {
                draw_toolbar(cr, bounds, lx, ly, lw, lh);
            }
        }

        // 7. Subtle hint bar when no selection yet
        if (!m_session->has_selection && m_output_index == 0) {
            std::string hint = "Drag to select region  •  Click window to snap  •  Esc to cancel";
            int hw = 0, hh = 0;
            draw_pango_text(cr, hint, 0, 0, cfg.font_family, 10, false, cfg.on_surface, 1.0, &hw, &hh, true);
            double hx = (bounds.width - (hw + 24.0)) * 0.5;
            double hy = 18.0;
            draw_rounded_rect(cr, hx, hy, hw + 24.0, hh + 12.0, 10.0);
            cairo_set_source_rgba(cr, cfg.surface.r, cfg.surface.g, cfg.surface.b, 0.90);
            cairo_fill_preserve(cr);
            cairo_set_source_rgba(cr, cfg.outline.r, cfg.outline.g, cfg.outline.b, 0.55);
            cairo_set_line_width(cr, 1.0);
            cairo_stroke(cr);
            draw_pango_text(cr, hint, hx + 12.0, hy + 6.0, cfg.font_family, 10, false, cfg.on_surface);
        }
    }

    bool on_mouse_move(int lx, int ly, const miqu::Rect&) override {
        if (!m_session || m_output_index >= m_session->outputs.size()) return false;
        const auto& out = m_session->outputs[m_output_index];
        double gx = out.logical_x + lx;
        double gy = out.logical_y + ly;

        m_session->pointer_valid = true;
        m_session->ptr_x = gx;
        m_session->ptr_y = gy;

        if (m_session->drag_mode == DragMode::CreatingSelection) {
            int x0 = static_cast<int>(std::round(std::min(m_session->drag_start_x, gx)));
            int y0 = static_cast<int>(std::round(std::min(m_session->drag_start_y, gy)));
            int x1 = static_cast<int>(std::round(std::max(m_session->drag_start_x, gx)));
            int y1 = static_cast<int>(std::round(std::max(m_session->drag_start_y, gy)));
            m_session->sel_x = x0;
            m_session->sel_y = y0;
            m_session->sel_w = std::max(1, x1 - x0);
            m_session->sel_h = std::max(1, y1 - y0);
            m_session->has_selection = true;
            m_session->redraw_all();
            return true;
        }

        if (m_session->drag_mode == DragMode::MovingSelection) {
            int dx = static_cast<int>(std::round(gx - m_session->drag_start_x));
            int dy = static_cast<int>(std::round(gy - m_session->drag_start_y));
            m_session->sel_x = m_session->orig_sel_x + dx;
            m_session->sel_y = m_session->orig_sel_y + dy;
            m_session->redraw_all();
            return true;
        }

        if (m_session->drag_mode == DragMode::ResizingSelection) {
            apply_resize(gx, gy);
            m_session->redraw_all();
            return true;
        }

        if (m_session->drag_mode == DragMode::DrawingAnnotation && m_session->has_active_anno) {
            if (m_session->active_anno.type == ToolType::Freehand) {
                m_session->active_anno.points.push_back({gx, gy});
            } else {
                m_session->active_anno.end = {gx, gy};
            }
            m_session->redraw_all();
            return true;
        }

        if (!m_session->has_selection && ShotConfig::get().show_window_snap) {
            const WindowRect* cand = m_session->find_window_at(gx, gy);
            if (cand != m_session->hovered_window) {
                m_session->hovered_window = cand;
            }
        }
        m_session->redraw_all();
        return true;
    }

    bool on_mouse_button(int lx, int ly, miqu::MouseButton button, bool pressed, const miqu::Rect&) override {
        if (!m_session || m_output_index >= m_session->outputs.size()) return false;
        const auto& out = m_session->outputs[m_output_index];
        double gx = out.logical_x + lx;
        double gy = out.logical_y + ly;

        if (button == miqu::MouseButton::Right && pressed) {
            if (m_session->editing_text) {
                m_session->editing_text = false;
                m_session->text_buffer.clear();
                m_session->redraw_all();
            } else if (m_session->has_selection) {
                // Reset selection on right-click, or close if already cleared
                m_session->has_selection = false;
                m_session->sel_w = m_session->sel_h = 0;
                m_session->store.clear();
                m_session->redraw_all();
            } else {
                m_session->close_all();
            }
            return true;
        }

        if (button != miqu::MouseButton::Left) return false;

        if (pressed) {
            // Commit pending text if clicking elsewhere
            if (m_session->editing_text) {
                commit_text_annotation();
            }

            // 1. Check toolbar hits first
            for (const auto& h : m_hits) {
                if (h.rect.contains(lx, ly)) {
                    handle_toolbar_hit(h);
                    return true;
                }
            }

            // 2. If no selection yet, start creating selection
            if (!m_session->has_selection) {
                m_session->drag_mode = DragMode::CreatingSelection;
                m_session->drag_start_x = gx;
                m_session->drag_start_y = gy;
                m_session->sel_x = static_cast<int>(gx);
                m_session->sel_y = static_cast<int>(gy);
                m_session->sel_w = 0;
                m_session->sel_h = 0;
                m_session->redraw_all();
                return true;
            }

            // 3. If Select tool is active, check resize handles or move
            if (m_session->active_tool == ToolType::Select) {
                ResizeHandle rh = hit_test_resize(gx, gy);
                if (rh != ResizeHandle::None) {
                    m_session->drag_mode = DragMode::ResizingSelection;
                    m_session->resize_handle = rh;
                    m_session->drag_start_x = gx;
                    m_session->drag_start_y = gy;
                    m_session->orig_sel_x = m_session->sel_x;
                    m_session->orig_sel_y = m_session->sel_y;
                    m_session->orig_sel_w = m_session->sel_w;
                    m_session->orig_sel_h = m_session->sel_h;
                    return true;
                }
                if (gx >= m_session->sel_x && gx <= m_session->sel_x + m_session->sel_w &&
                    gy >= m_session->sel_y && gy <= m_session->sel_y + m_session->sel_h) {
                    m_session->drag_mode = DragMode::MovingSelection;
                    m_session->drag_start_x = gx;
                    m_session->drag_start_y = gy;
                    m_session->orig_sel_x = m_session->sel_x;
                    m_session->orig_sel_y = m_session->sel_y;
                    return true;
                }
                // Clicking outside selection starts a new selection
                m_session->drag_mode = DragMode::CreatingSelection;
                m_session->drag_start_x = gx;
                m_session->drag_start_y = gy;
                m_session->has_selection = false;
                m_session->store.clear();
                m_session->redraw_all();
                return true;
            }

            // 4. Annotation tool inside selection
            if (gx >= m_session->sel_x && gx <= m_session->sel_x + m_session->sel_w &&
                gy >= m_session->sel_y && gy <= m_session->sel_y + m_session->sel_h) {
                if (m_session->active_tool == ToolType::Counter) {
                    Annotation a;
                    a.type = ToolType::Counter;
                    a.color = m_session->active_color;
                    a.stroke_width = m_session->active_stroke;
                    a.start = {gx, gy};
                    a.counter_value = m_session->store.next_counter_number();
                    m_session->store.add(std::move(a));
                    m_session->redraw_all();
                    return true;
                }
                if (m_session->active_tool == ToolType::Text) {
                    m_session->editing_text = true;
                    m_session->text_x = gx;
                    m_session->text_y = gy;
                    m_session->text_buffer.clear();
                    m_session->redraw_all();
                    return true;
                }

                Annotation a;
                a.type = m_session->active_tool;
                a.color = m_session->active_color;
                a.stroke_width = m_session->active_stroke;
                a.pixelate_block = ShotConfig::get().pixelate_block_size;
                a.start = {gx, gy};
                a.end = {gx, gy};
                if (a.type == ToolType::Freehand) {
                    a.points.push_back({gx, gy});
                }
                m_session->active_anno = std::move(a);
                m_session->has_active_anno = true;
                m_session->drag_mode = DragMode::DrawingAnnotation;
                m_session->redraw_all();
                return true;
            }
        } else {
            // Mouse released
            if (m_session->drag_mode == DragMode::CreatingSelection) {
                double dist = std::hypot(gx - m_session->drag_start_x, gy - m_session->drag_start_y);
                if (dist < 5.0 && m_session->hovered_window) {
                    // Snap to hovered window!
                    m_session->sel_x = m_session->hovered_window->x;
                    m_session->sel_y = m_session->hovered_window->y;
                    m_session->sel_w = m_session->hovered_window->width;
                    m_session->sel_h = m_session->hovered_window->height;
                    m_session->has_selection = true;
                } else if (m_session->sel_w < 4 || m_session->sel_h < 4) {
                    m_session->has_selection = false;
                }
                m_session->drag_mode = DragMode::None;
                m_session->redraw_all();
                return true;
            }
            if (m_session->drag_mode == DragMode::MovingSelection ||
                m_session->drag_mode == DragMode::ResizingSelection) {
                m_session->drag_mode = DragMode::None;
                m_session->redraw_all();
                return true;
            }
            if (m_session->drag_mode == DragMode::DrawingAnnotation) {
                if (m_session->has_active_anno) {
                    m_session->store.add(std::move(m_session->active_anno));
                    m_session->has_active_anno = false;
                }
                m_session->drag_mode = DragMode::None;
                m_session->redraw_all();
                return true;
            }
        }
        return false;
    }

private:
    void commit_text_annotation() {
        if (!m_session->text_buffer.empty()) {
            Annotation a;
            a.type = ToolType::Text;
            a.color = m_session->active_color;
            a.stroke_width = m_session->active_stroke;
            a.start = {m_session->text_x, m_session->text_y};
            a.text = m_session->text_buffer;
            m_session->store.add(std::move(a));
        }
        m_session->editing_text = false;
        m_session->text_buffer.clear();
    }

    ResizeHandle hit_test_resize(double gx, double gy) const {
        const double tol = 10.0;
        double x0 = m_session->sel_x;
        double y0 = m_session->sel_y;
        double x1 = x0 + m_session->sel_w;
        double y1 = y0 + m_session->sel_h;
        double xm = (x0 + x1) * 0.5;
        double ym = (y0 + y1) * 0.5;

        auto near = [tol](double a, double b) { return std::abs(a - b) <= tol; };
        if (near(gx, x0) && near(gy, y0)) return ResizeHandle::TopLeft;
        if (near(gx, x1) && near(gy, y0)) return ResizeHandle::TopRight;
        if (near(gx, x0) && near(gy, y1)) return ResizeHandle::BottomLeft;
        if (near(gx, x1) && near(gy, y1)) return ResizeHandle::BottomRight;
        if (near(gx, xm) && near(gy, y0)) return ResizeHandle::Top;
        if (near(gx, xm) && near(gy, y1)) return ResizeHandle::Bottom;
        if (near(gx, x0) && near(gy, ym)) return ResizeHandle::Left;
        if (near(gx, x1) && near(gy, ym)) return ResizeHandle::Right;
        return ResizeHandle::None;
    }

    void apply_resize(double gx, double gy) {
        int x0 = m_session->orig_sel_x;
        int y0 = m_session->orig_sel_y;
        int x1 = x0 + m_session->orig_sel_w;
        int y1 = y0 + m_session->orig_sel_h;
        int ix = static_cast<int>(std::round(gx));
        int iy = static_cast<int>(std::round(gy));

        switch (m_session->resize_handle) {
            case ResizeHandle::TopLeft:     x0 = ix; y0 = iy; break;
            case ResizeHandle::Top:         y0 = iy; break;
            case ResizeHandle::TopRight:    x1 = ix; y0 = iy; break;
            case ResizeHandle::Left:        x0 = ix; break;
            case ResizeHandle::Right:       x1 = ix; break;
            case ResizeHandle::BottomLeft:  x0 = ix; y1 = iy; break;
            case ResizeHandle::Bottom:      y1 = iy; break;
            case ResizeHandle::BottomRight: x1 = ix; y1 = iy; break;
            case ResizeHandle::None: break;
        }
        m_session->sel_x = std::min(x0, x1);
        m_session->sel_y = std::min(y0, y1);
        m_session->sel_w = std::max(8, std::abs(x1 - x0));
        m_session->sel_h = std::max(8, std::abs(y1 - y0));
    }

    void handle_toolbar_hit(const ToolbarHit& h) {
        switch (h.kind) {
            case ToolbarHit::Kind::Tool:
                m_session->active_tool = static_cast<ToolType>(h.value);
                break;
            case ToolbarHit::Kind::Color:
                if (h.value >= 0 && h.value < static_cast<int>(m_session->palette.size())) {
                    m_session->active_color = m_session->palette[h.value];
                }
                break;
            case ToolbarHit::Kind::StrokeWidth:
                if (m_session->active_stroke < 3.0) m_session->active_stroke = 4.0;
                else if (m_session->active_stroke < 6.0) m_session->active_stroke = 7.0;
                else m_session->active_stroke = 2.0;
                break;
            case ToolbarHit::Kind::Undo:
                m_session->store.undo();
                break;
            case ToolbarHit::Kind::Redo:
                m_session->store.redo();
                break;
            case ToolbarHit::Kind::Clear:
                m_session->store.clear();
                break;
            case ToolbarHit::Kind::Copy:
                m_session->finish_copy(false);
                return;
            case ToolbarHit::Kind::Save:
                m_session->finish_save();
                return;
            case ToolbarHit::Kind::Pin:
                m_session->finish_pin();
                return;
            case ToolbarHit::Kind::Cancel:
                m_session->close_all();
                return;
        }
        m_session->redraw_all();
    }

    void draw_magnifier(cairo_t* cr, const CapturedOutput& out, double px, double py, const miqu::Rect& bounds) {
        const auto& cfg = ShotConfig::get();
        const int grid = 13;
        const int cell = 9;
        const int size = grid * cell;
        const double radius = 12.0;

        double mx = px + 22.0;
        double my = py + 22.0;
        if (mx + size + 16 > bounds.width) mx = px - size - 22.0;
        if (my + size + 36 > bounds.height) my = py - size - 36.0;

        cairo_save(cr);
        draw_rounded_rect(cr, mx - 4, my - 4, size + 8, size + 28, radius);
        cairo_set_source_rgba(cr, cfg.surface.r, cfg.surface.g, cfg.surface.b, 0.95);
        cairo_fill_preserve(cr);
        cairo_set_source_rgba(cr, cfg.outline.r, cfg.outline.g, cfg.outline.b, 0.8);
        cairo_set_line_width(cr, 1.0);
        cairo_stroke(cr);

        cairo_save(cr);
        draw_rounded_rect(cr, mx, my, size, size, 8.0);
        cairo_clip(cr);

        cairo_surface_flush(out.surface.get());
        const uint8_t* data = cairo_image_surface_get_data(out.surface.get());
        int stride = cairo_image_surface_get_stride(out.surface.get());

        double sx = static_cast<double>(out.pixel_w) / std::max(1, out.logical_w);
        double sy = static_cast<double>(out.pixel_h) / std::max(1, out.logical_h);
        int center_ix = static_cast<int>(px * sx);
        int center_iy = static_cast<int>(py * sy);
        int half = grid / 2;

        for (int dy = -half; dy <= half; ++dy) {
            for (int dx = -half; dx <= half; ++dx) {
                int ix = std::clamp(center_ix + dx, 0, out.pixel_w - 1);
                int iy = std::clamp(center_iy + dy, 0, out.pixel_h - 1);
                const uint32_t* row = reinterpret_cast<const uint32_t*>(data + static_cast<size_t>(iy) * stride);
                uint32_t p = row[ix];
                uint8_t r = (p >> 16) & 0xFFu;
                uint8_t g = (p >> 8) & 0xFFu;
                uint8_t b = p & 0xFFu;

                cairo_set_source_rgb(cr, r / 255.0, g / 255.0, b / 255.0);
                cairo_rectangle(cr, mx + (dx + half) * cell, my + (dy + half) * cell, cell, cell);
                cairo_fill(cr);
            }
        }

        // Center pixel highlight
        cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.9);
        cairo_set_line_width(cr, 1.5);
        cairo_rectangle(cr, mx + half * cell + 0.5, my + half * cell + 0.5, cell - 1, cell - 1);
        cairo_stroke(cr);
        cairo_restore(cr);

        char info[48];
        std::snprintf(info, sizeof(info), "%d, %d",
            static_cast<int>(out.logical_x + px),
            static_cast<int>(out.logical_y + py));
        draw_pango_text(cr, info, mx + 4, my + size + 4, cfg.font_family, 9, true, cfg.on_surface);
        cairo_restore(cr);
    }

    void draw_toolbar(cairo_t* cr, const miqu::Rect& bounds, double lx, double ly, double lw, double lh) {
        const auto& cfg = ShotConfig::get();

        struct ToolBtn { ToolType type; const char* label; };
        static const ToolBtn kTools[] = {
            {ToolType::Select, "Sel"},
            {ToolType::Arrow, "Arr"},
            {ToolType::Rectangle, "Box"},
            {ToolType::Highlight, "Hi"},
            {ToolType::Ellipse, "Cir"},
            {ToolType::Freehand, "Pen"},
            {ToolType::Text, "Txt"},
            {ToolType::Blur, "Blur"},
            {ToolType::Counter, "123"},
        };

        const int btn_h = 30;
        const int pad = 8;
        const int gap = 4;

        // Row 1: Tools + Undo/Redo/Clear + Actions
        int row1_w = pad * 2;
        for (const auto& t : kTools) {
            int tw = 0;
            draw_pango_text(cr, t.label, 0, 0, cfg.font_family, 9, true, cfg.on_surface, 1.0, &tw, nullptr, true);
            row1_w += tw + 16 + gap;
        }
        row1_w += 10; // separator
        const char* hist_labels[] = {"Undo", "Redo", "Clr"};
        for (const char* hl : hist_labels) {
            int tw = 0;
            draw_pango_text(cr, hl, 0, 0, cfg.font_family, 9, false, cfg.on_surface, 1.0, &tw, nullptr, true);
            row1_w += tw + 14 + gap;
        }

        // Row 2: Color swatches + Stroke width + Copy / Save / Pin / Cancel
        int row2_w = pad * 2 + static_cast<int>(m_session->palette.size()) * 24 + 46;
        const char* act_labels[] = {"Copy", "Save", "Pin", "Cancel"};
        for (const char* al : act_labels) {
            int tw = 0;
            draw_pango_text(cr, al, 0, 0, cfg.font_family, 9, true, cfg.on_surface, 1.0, &tw, nullptr, true);
            row2_w += tw + 18 + gap;
        }

        int bar_w = std::max(row1_w, row2_w);
        int bar_h = pad * 2 + btn_h * 2 + 6;

        double bx = std::clamp(lx + (lw - bar_w) * 0.5, 12.0, std::max(12.0, static_cast<double>(bounds.width - bar_w - 12)));
        double by = ly + lh + 12.0;
        if (by + bar_h > bounds.height - 12.0) {
            by = ly - bar_h - 12.0;
            if (by < 12.0) {
                by = std::max(12.0, bounds.height - bar_h - 16.0);
            }
        }

        cairo_save(cr);
        draw_rounded_rect(cr, bx, by, bar_w, bar_h, std::min(cfg.corner_radius, 14));
        cairo_set_source_rgba(cr, cfg.surface.r, cfg.surface.g, cfg.surface.b, 0.95);
        cairo_fill_preserve(cr);
        cairo_set_source_rgba(cr, cfg.outline.r, cfg.outline.g, cfg.outline.b, 0.65);
        cairo_set_line_width(cr, 1.0);
        cairo_stroke(cr);

        // Draw Row 1
        double cx = bx + pad;
        double cy = by + pad;
        for (const auto& t : kTools) {
            int tw = 0, th = 0;
            draw_pango_text(cr, t.label, 0, 0, cfg.font_family, 9, true, cfg.on_surface, 1.0, &tw, &th, true);
            int bw = tw + 16;
            bool active = (m_session->active_tool == t.type);

            draw_rounded_rect(cr, cx, cy, bw, btn_h, 7.0);
            if (active) {
                cairo_set_source_rgba(cr, cfg.primary.r, cfg.primary.g, cfg.primary.b, 1.0);
            } else {
                cairo_set_source_rgba(cr, cfg.surface_variant.r, cfg.surface_variant.g, cfg.surface_variant.b, 0.65);
            }
            cairo_fill(cr);

            draw_pango_text(
                cr, t.label, cx + 8, cy + (btn_h - th) * 0.5, cfg.font_family, 9, true,
                active ? cfg.on_primary : cfg.on_surface
            );
            m_hits.push_back({miqu::Rect(static_cast<int>(cx), static_cast<int>(cy), bw, btn_h),
                              ToolbarHit::Kind::Tool, static_cast<int>(t.type), t.label});
            cx += bw + gap;
        }

        cx += 6;
        struct HistBtn { ToolbarHit::Kind kind; const char* label; bool enabled; };
        HistBtn hbtns[] = {
            {ToolbarHit::Kind::Undo, "Undo", m_session->store.can_undo()},
            {ToolbarHit::Kind::Redo, "Redo", m_session->store.can_redo()},
            {ToolbarHit::Kind::Clear, "Clr", !m_session->store.items().empty()},
        };
        for (const auto& hb : hbtns) {
            int tw = 0, th = 0;
            draw_pango_text(cr, hb.label, 0, 0, cfg.font_family, 9, false, cfg.on_surface, 1.0, &tw, &th, true);
            int bw = tw + 14;
            draw_rounded_rect(cr, cx, cy, bw, btn_h, 7.0);
            cairo_set_source_rgba(cr, cfg.surface_variant.r, cfg.surface_variant.g, cfg.surface_variant.b, hb.enabled ? 0.55 : 0.25);
            cairo_fill(cr);
            draw_pango_text(cr, hb.label, cx + 7, cy + (btn_h - th) * 0.5, cfg.font_family, 9, false, cfg.on_surface, hb.enabled ? 1.0 : 0.45);
            m_hits.push_back({miqu::Rect(static_cast<int>(cx), static_cast<int>(cy), bw, btn_h), hb.kind, 0, hb.label});
            cx += bw + gap;
        }

        // Draw Row 2
        cx = bx + pad;
        cy = by + pad + btn_h + 6;
        for (size_t i = 0; i < m_session->palette.size(); ++i) {
            const auto& col = m_session->palette[i];
            bool selected = (std::abs(col.r - m_session->active_color.r) < 0.02 &&
                             std::abs(col.g - m_session->active_color.g) < 0.02 &&
                             std::abs(col.b - m_session->active_color.b) < 0.02);
            double r = selected ? 9.0 : 7.5;
            double scx = cx + 11.0;
            double scy = cy + btn_h * 0.5;
            cairo_arc(cr, scx, scy, r, 0, 2.0 * M_PI);
            cairo_set_source_rgba(cr, col.r, col.g, col.b, 1.0);
            cairo_fill_preserve(cr);
            if (selected) {
                cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.95);
                cairo_set_line_width(cr, 2.0);
                cairo_stroke(cr);
            } else {
                cairo_new_path(cr);
            }
            m_hits.push_back({miqu::Rect(static_cast<int>(cx), static_cast<int>(cy), 22, btn_h),
                              ToolbarHit::Kind::Color, static_cast<int>(i), ""});
            cx += 24;
        }

        // Stroke width toggle
        draw_rounded_rect(cr, cx, cy, 38, btn_h, 7.0);
        cairo_set_source_rgba(cr, cfg.surface_variant.r, cfg.surface_variant.g, cfg.surface_variant.b, 0.6);
        cairo_fill(cr);
        cairo_arc(cr, cx + 19, cy + btn_h * 0.5, std::clamp(m_session->active_stroke * 0.85, 2.0, 7.0), 0, 2.0 * M_PI);
        cairo_set_source_rgba(cr, cfg.on_surface.r, cfg.on_surface.g, cfg.on_surface.b, 0.95);
        cairo_fill(cr);
        m_hits.push_back({miqu::Rect(static_cast<int>(cx), static_cast<int>(cy), 38, btn_h),
                          ToolbarHit::Kind::StrokeWidth, 0, "Width"});
        cx += 44;

        // Action buttons right-aligned
        struct ActBtn { ToolbarHit::Kind kind; const char* label; bool primary; };
        ActBtn abtns[] = {
            {ToolbarHit::Kind::Copy, "Copy", true},
            {ToolbarHit::Kind::Save, "Save", false},
            {ToolbarHit::Kind::Pin, "Pin", false},
            {ToolbarHit::Kind::Cancel, "Cancel", false},
        };
        for (const auto& ab : abtns) {
            int tw = 0, th = 0;
            draw_pango_text(cr, ab.label, 0, 0, cfg.font_family, 9, true, cfg.on_surface, 1.0, &tw, &th, true);
            int bw = tw + 18;
            draw_rounded_rect(cr, cx, cy, bw, btn_h, 7.0);
            if (ab.primary) {
                cairo_set_source_rgba(cr, cfg.primary.r, cfg.primary.g, cfg.primary.b, 1.0);
            } else {
                cairo_set_source_rgba(cr, cfg.surface_variant.r, cfg.surface_variant.g, cfg.surface_variant.b, 0.75);
            }
            cairo_fill(cr);
            draw_pango_text(cr, ab.label, cx + 9, cy + (btn_h - th) * 0.5, cfg.font_family, 9, true,
                            ab.primary ? cfg.on_primary : cfg.on_surface);
            m_hits.push_back({miqu::Rect(static_cast<int>(cx), static_cast<int>(cy), bw, btn_h), ab.kind, 0, ab.label});
            cx += bw + gap;
        }

        cairo_restore(cr);
    }

    std::shared_ptr<ShotSession> m_session;
    size_t m_output_index = 0;
    std::vector<ToolbarHit> m_hits;
};

} // namespace

bool launch_shot_overlay(
    std::vector<CapturedOutput> outputs,
    std::vector<WindowRect> windows,
    OverlayStartMode mode,
    const std::string& explicit_save_path,
    bool clipboard_only
) {
    if (outputs.empty()) return false;

    auto session = std::make_shared<ShotSession>();
    session->outputs = std::move(outputs);
    session->windows = std::move(windows);
    session->explicit_save_path = explicit_save_path;
    session->clipboard_only = clipboard_only;
    session->active_color = ShotConfig::get().default_annotation_color;
    session->active_stroke = ShotConfig::get().default_stroke_width;

    if (mode == OverlayStartMode::EditFull) {
        int min_x = session->outputs[0].logical_x;
        int min_y = session->outputs[0].logical_y;
        int max_x = min_x + session->outputs[0].logical_w;
        int max_y = min_y + session->outputs[0].logical_h;
        for (size_t i = 1; i < session->outputs.size(); ++i) {
            min_x = std::min(min_x, session->outputs[i].logical_x);
            min_y = std::min(min_y, session->outputs[i].logical_y);
            max_x = std::max(max_x, session->outputs[i].logical_x + session->outputs[i].logical_w);
            max_y = std::max(max_y, session->outputs[i].logical_y + session->outputs[i].logical_h);
        }
        session->has_selection = true;
        session->sel_x = min_x;
        session->sel_y = min_y;
        session->sel_w = max_x - min_x;
        session->sel_h = max_y - min_y;
        session->active_tool = ToolType::Arrow;
    }

    for (size_t i = 0; i < session->outputs.size(); ++i) {
        auto win = std::make_shared<miqu::Window>();
        win->set_role(miqu::WindowRole::LayerOverlay);
        win->set_layer_namespace("miqushot-overlay");
        win->set_output(session->outputs[i].wl_output);
        win->set_anchors(
            ZWLR_LAYER_SURFACE_V1_ANCHOR_TOP |
            ZWLR_LAYER_SURFACE_V1_ANCHOR_BOTTOM |
            ZWLR_LAYER_SURFACE_V1_ANCHOR_LEFT |
            ZWLR_LAYER_SURFACE_V1_ANCHOR_RIGHT
        );
        win->set_exclusive_zone(-1);
        win->set_keyboard_interactive(true);
        win->set_transparent(true);
        win->set_preferred_size(session->outputs[i].logical_w, session->outputs[i].logical_h);

        auto canvas = std::make_shared<ShotCanvasView>(session, i);
        win->set_content_view(canvas);

        win->set_on_shortcut([session](const miqu::KeyPressEvent& ev) -> bool {
            if (!ev.pressed) return false;

            // Inline text input mode
            if (session->editing_text) {
                if (ev.keysym == XKB_KEY_Escape) {
                    session->editing_text = false;
                    session->text_buffer.clear();
                    session->redraw_all();
                    return true;
                }
                if (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter) {
                    if (!session->text_buffer.empty()) {
                        Annotation a;
                        a.type = ToolType::Text;
                        a.color = session->active_color;
                        a.stroke_width = session->active_stroke;
                        a.start = {session->text_x, session->text_y};
                        a.text = session->text_buffer;
                        session->store.add(std::move(a));
                    }
                    session->editing_text = false;
                    session->text_buffer.clear();
                    session->redraw_all();
                    return true;
                }
                if (ev.keysym == XKB_KEY_BackSpace) {
                    if (!session->text_buffer.empty()) {
                        // Pop one UTF-8 codepoint
                        while (!session->text_buffer.empty() &&
                               (static_cast<unsigned char>(session->text_buffer.back()) & 0xC0) == 0x80) {
                            session->text_buffer.pop_back();
                        }
                        if (!session->text_buffer.empty()) session->text_buffer.pop_back();
                        session->redraw_all();
                    }
                    return true;
                }
                if (!ev.utf8_text.empty() && static_cast<unsigned char>(ev.utf8_text[0]) >= 32) {
                    session->text_buffer += ev.utf8_text;
                    session->redraw_all();
                    return true;
                }
                return true;
            }

            if (ev.keysym == XKB_KEY_Escape) {
                session->close_all();
                return true;
            }
            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_z || ev.keysym == XKB_KEY_Z)) {
                if (ev.has_shift()) session->store.redo();
                else session->store.undo();
                session->redraw_all();
                return true;
            }
            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_y || ev.keysym == XKB_KEY_Y)) {
                session->store.redo();
                session->redraw_all();
                return true;
            }
            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_c || ev.keysym == XKB_KEY_C)) {
                session->finish_copy(false);
                return true;
            }
            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_s || ev.keysym == XKB_KEY_S)) {
                session->finish_save();
                return true;
            }
            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_p || ev.keysym == XKB_KEY_P)) {
                session->finish_pin();
                return true;
            }
            if (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter) {
                session->finish_copy(ev.has_shift());
                return true;
            }
            if (ev.keysym >= XKB_KEY_1 && ev.keysym <= XKB_KEY_9) {
                session->active_tool = static_cast<ToolType>(ev.keysym - XKB_KEY_1);
                session->redraw_all();
                return true;
            }
            return false;
        });

        if (win->init()) {
            session->overlay_windows.push_back(win);
        }
    }

    for (auto& w : session->overlay_windows) {
        w->show();
    }
    return !session->overlay_windows.empty();
}

} // namespace miqushot
