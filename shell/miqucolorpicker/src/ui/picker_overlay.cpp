#include "picker_overlay.hpp"
#include "../../../miqushot/src/capture/image_io.hpp"

#include <miqutoolkit/core/app_engine.hpp>
#include <miqutoolkit/core/window.hpp>
#include <miqutoolkit/view/view.hpp>
#include <pango/pangocairo.h>
#include <wlr-layer-shell-unstable-v1-client-protocol.h>
#include <xkbcommon/xkbcommon-keysyms.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <iostream>

namespace miqupicker {

namespace {

struct PickerSession {
    std::vector<miqushot::CapturedOutput> outputs;
    std::vector<std::shared_ptr<miqu::Window>> windows;

    ColorFormat format = ColorFormat::Hex;
    bool uppercase_hex = true;
    bool persistent = false;
    bool copy_to_clipboard = true;
    bool notify_on_pick = true;
    int zoom_level = 10;
    int grid_size = 15;

    bool pointer_valid = false;
    int global_x = 0;
    int global_y = 0;

    void redraw_all() {
        for (auto& w : windows) {
            if (w) w->schedule_redraw();
        }
    }

    void close_all() {
        for (auto& w : windows) {
            if (w) w->request_close();
        }
    }

    void cycle_format() {
        int next = (static_cast<int>(format) + 1) % 5;
        format = static_cast<ColorFormat>(next);
        redraw_all();
    }

    void pick_current() {
        if (!pointer_valid) return;
        uint8_t r = 0, g = 0, b = 0;
        if (!miqushot::ScreenCapturer::sample_pixel(outputs, global_x, global_y, r, g, b)) {
            return;
        }
        std::string formatted = PickerConfig::format_color(r, g, b, format, uppercase_hex);
        std::cout << formatted << std::endl;

        if (copy_to_clipboard) {
            miqushot::copy_text_to_clipboard(formatted);
        }
        if (notify_on_pick) {
            std::string hex = PickerConfig::format_color(r, g, b, ColorFormat::Hex, uppercase_hex);
            miqushot::send_notification("Color Picked", formatted + (copy_to_clipboard ? " (copied)" : "") + " [" + hex + "]");
        }
        if (!persistent) {
            close_all();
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

class PickerCanvasView : public miqu::View {
public:
    PickerCanvasView(std::shared_ptr<PickerSession> session, size_t output_index)
        : m_session(std::move(session)), m_output_index(output_index) {}

    void draw(cairo_t* cr, const miqu::Rect& bounds) override {
        if (!m_session || m_output_index >= m_session->outputs.size()) return;
        const auto& out = m_session->outputs[m_output_index];
        const auto& cfg = PickerConfig::get();

        // 1. Draw frozen desktop surface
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

        if (!m_session->pointer_valid) return;

        double px = m_session->global_x - out.logical_x;
        double py = m_session->global_y - out.logical_y;
        if (px < 0 || py < 0 || px >= bounds.width || py >= bounds.height) return;

        // 2. Subtle crosshair
        cairo_save(cr);
        cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.30);
        cairo_set_line_width(cr, 1.0);
        cairo_move_to(cr, px + 0.5, 0);
        cairo_line_to(cr, px + 0.5, bounds.height);
        cairo_move_to(cr, 0, py + 0.5);
        cairo_line_to(cr, bounds.width, py + 0.5);
        cairo_stroke(cr);

        // 3. Pixel-exact magnifier loupe
        int grid = m_session->grid_size;
        int cell = m_session->zoom_level;
        int loupe_size = grid * cell;
        int half = grid / 2;

        double lx = px + 24.0;
        double ly = py + 24.0;
        if (lx + loupe_size + 180 > bounds.width) lx = px - loupe_size - 24.0;
        if (ly + loupe_size + 16 > bounds.height) ly = py - loupe_size - 24.0;
        lx = std::max(8.0, lx);
        ly = std::max(8.0, ly);

        // Loupe card background
        draw_rounded_rect(cr, lx - 4, ly - 4, loupe_size + 8, loupe_size + 8, 14.0);
        cairo_set_source_rgba(cr, cfg.surface.r, cfg.surface.g, cfg.surface.b, 0.96);
        cairo_fill_preserve(cr);
        cairo_set_source_rgba(cr, cfg.outline.r, cfg.outline.g, cfg.outline.b, 0.8);
        cairo_set_line_width(cr, 1.2);
        cairo_stroke(cr);

        uint8_t center_r = 0, center_g = 0, center_b = 0;
        if (out.surface) {
            cairo_save(cr);
            draw_rounded_rect(cr, lx, ly, loupe_size, loupe_size, 10.0);
            cairo_clip(cr);

            cairo_surface_flush(out.surface.get());
            const uint8_t* data = cairo_image_surface_get_data(out.surface.get());
            int stride = cairo_image_surface_get_stride(out.surface.get());
            double sx = static_cast<double>(out.pixel_w) / std::max(1, out.logical_w);
            double sy = static_cast<double>(out.pixel_h) / std::max(1, out.logical_h);
            int cx_pix = static_cast<int>(px * sx);
            int cy_pix = static_cast<int>(py * sy);

            for (int dy = -half; dy <= half; ++dy) {
                for (int dx = -half; dx <= half; ++dx) {
                    int ix = std::clamp(cx_pix + dx, 0, out.pixel_w - 1);
                    int iy = std::clamp(cy_pix + dy, 0, out.pixel_h - 1);
                    const uint32_t* row = reinterpret_cast<const uint32_t*>(data + static_cast<size_t>(iy) * stride);
                    uint32_t pix = row[ix];
                    uint8_t r = (pix >> 16) & 0xFFu;
                    uint8_t g = (pix >> 8) & 0xFFu;
                    uint8_t b = pix & 0xFFu;
                    if (dx == 0 && dy == 0) {
                        center_r = r;
                        center_g = g;
                        center_b = b;
                    }
                    cairo_set_source_rgb(cr, r / 255.0, g / 255.0, b / 255.0);
                    cairo_rectangle(cr, lx + (dx + half) * cell, ly + (dy + half) * cell, cell, cell);
                    cairo_fill(cr);
                }
            }

            // Subtle pixel grid lines when zoomed >= 8
            if (cell >= 8) {
                cairo_set_source_rgba(cr, 0.0, 0.0, 0.0, 0.14);
                cairo_set_line_width(cr, 1.0);
                for (int i = 1; i < grid; ++i) {
                    cairo_move_to(cr, lx + i * cell + 0.5, ly);
                    cairo_line_to(cr, lx + i * cell + 0.5, ly + loupe_size);
                    cairo_move_to(cr, lx, ly + i * cell + 0.5);
                    cairo_line_to(cr, lx + loupe_size, ly + i * cell + 0.5);
                }
                cairo_stroke(cr);
            }

            // Center pixel double-border reticle
            double rx = lx + half * cell;
            double ry = ly + half * cell;
            cairo_set_source_rgba(cr, 0.0, 0.0, 0.0, 0.85);
            cairo_set_line_width(cr, 2.5);
            cairo_rectangle(cr, rx + 0.5, ry + 0.5, cell - 1.0, cell - 1.0);
            cairo_stroke(cr);
            cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.95);
            cairo_set_line_width(cr, 1.2);
            cairo_rectangle(cr, rx + 0.5, ry + 0.5, cell - 1.0, cell - 1.0);
            cairo_stroke(cr);

            cairo_restore(cr);
        }

        // 4. Floating Color Info Pill beside or below loupe
        std::string primary_str = PickerConfig::format_color(center_r, center_g, center_b, m_session->format, m_session->uppercase_hex);
        char coords_buf[64];
        std::snprintf(coords_buf, sizeof(coords_buf), "%s  •  (%d, %d)  •  Tab: format",
                      PickerConfig::format_name(m_session->format).c_str(),
                      m_session->global_x, m_session->global_y);

        int pw1 = 0, ph1 = 0, pw2 = 0, ph2 = 0;
        draw_pango_text(cr, primary_str, 0, 0, cfg.font_family, 11, true, cfg.on_surface, 1.0, &pw1, &ph1, true);
        draw_pango_text(cr, coords_buf, 0, 0, cfg.font_family, 9, false, cfg.on_surface, 1.0, &pw2, &ph2, true);

        int swatch = 26;
        int pill_w = swatch + 12 + std::max(pw1, pw2) + 20;
        int pill_h = ph1 + ph2 + 20;
        double ix = lx + loupe_size + 12.0;
        double iy = ly;
        if (ix + pill_w > bounds.width - 8.0) {
            ix = lx;
            iy = ly + loupe_size + 12.0;
            if (iy + pill_h > bounds.height - 8.0) {
                iy = std::max(8.0, ly - pill_h - 12.0);
            }
        }

        draw_rounded_rect(cr, ix, iy, pill_w, pill_h, 12.0);
        cairo_set_source_rgba(cr, cfg.surface.r, cfg.surface.g, cfg.surface.b, 0.96);
        cairo_fill_preserve(cr);
        cairo_set_source_rgba(cr, cfg.outline.r, cfg.outline.g, cfg.outline.b, 0.75);
        cairo_set_line_width(cr, 1.0);
        cairo_stroke(cr);

        // Live color swatch
        draw_rounded_rect(cr, ix + 10.0, iy + (pill_h - swatch) * 0.5, swatch, swatch, 7.0);
        cairo_set_source_rgb(cr, center_r / 255.0, center_g / 255.0, center_b / 255.0);
        cairo_fill_preserve(cr);
        cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.35);
        cairo_set_line_width(cr, 1.0);
        cairo_stroke(cr);

        draw_pango_text(cr, primary_str, ix + 10.0 + swatch + 10.0, iy + 8.0, cfg.font_family, 11, true, cfg.on_surface);
        draw_pango_text(cr, coords_buf, ix + 10.0 + swatch + 10.0, iy + 10.0 + ph1, cfg.font_family, 9, false, cfg.on_surface, 0.72);

        cairo_restore(cr);
    }

    bool on_mouse_move(int lx, int ly, const miqu::Rect&) override {
        if (!m_session || m_output_index >= m_session->outputs.size()) return false;
        const auto& out = m_session->outputs[m_output_index];
        m_session->pointer_valid = true;
        m_session->global_x = out.logical_x + lx;
        m_session->global_y = out.logical_y + ly;
        m_session->redraw_all();
        return true;
    }

    bool on_mouse_button(int lx, int ly, miqu::MouseButton button, bool pressed, const miqu::Rect&) override {
        if (!m_session || !pressed || m_output_index >= m_session->outputs.size()) return false;
        const auto& out = m_session->outputs[m_output_index];
        m_session->pointer_valid = true;
        m_session->global_x = out.logical_x + lx;
        m_session->global_y = out.logical_y + ly;

        if (button == miqu::MouseButton::Left) {
            m_session->pick_current();
            return true;
        }
        if (button == miqu::MouseButton::Right) {
            m_session->close_all();
            return true;
        }
        return false;
    }

    bool on_scroll(double delta, uint32_t) override {
        if (!m_session) return false;
        if (delta < 0) m_session->zoom_level = std::min(24, m_session->zoom_level + 2);
        else if (delta > 0) m_session->zoom_level = std::max(4, m_session->zoom_level - 2);
        m_session->redraw_all();
        return true;
    }

private:
    std::shared_ptr<PickerSession> m_session;
    size_t m_output_index = 0;
};

} // namespace

bool launch_picker_overlay(
    std::vector<miqushot::CapturedOutput> outputs,
    ColorFormat initial_format,
    bool uppercase_hex,
    bool persistent,
    bool copy_to_clipboard,
    bool notify_on_pick
) {
    if (outputs.empty()) return false;

    const auto& cfg = PickerConfig::get();
    auto session = std::make_shared<PickerSession>();
    session->outputs = std::move(outputs);
    session->format = initial_format;
    session->uppercase_hex = uppercase_hex;
    session->persistent = persistent;
    session->copy_to_clipboard = copy_to_clipboard;
    session->notify_on_pick = notify_on_pick;
    session->zoom_level = cfg.zoom_level;
    session->grid_size = cfg.grid_size;

    // Seed initial cursor position at center of first output for keyboard-only users
    session->pointer_valid = true;
    session->global_x = session->outputs[0].logical_x + session->outputs[0].logical_w / 2;
    session->global_y = session->outputs[0].logical_y + session->outputs[0].logical_h / 2;

    for (size_t i = 0; i < session->outputs.size(); ++i) {
        auto win = std::make_shared<miqu::Window>();
        win->set_role(miqu::WindowRole::LayerOverlay);
        win->set_layer_namespace("miqucolorpicker-overlay");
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

        auto canvas = std::make_shared<PickerCanvasView>(session, i);
        win->set_content_view(canvas);

        win->set_on_shortcut([session](const miqu::KeyPressEvent& ev) -> bool {
            if (!ev.pressed) return false;
            if (ev.keysym == XKB_KEY_Escape || ev.keysym == XKB_KEY_q) {
                session->close_all();
                return true;
            }
            if (ev.keysym == XKB_KEY_Tab) {
                session->cycle_format();
                return true;
            }
            if (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter || ev.keysym == XKB_KEY_space) {
                session->pick_current();
                return true;
            }
            int step = ev.has_shift() ? 10 : 1;
            if (ev.keysym == XKB_KEY_Left)  { session->global_x -= step; session->redraw_all(); return true; }
            if (ev.keysym == XKB_KEY_Right) { session->global_x += step; session->redraw_all(); return true; }
            if (ev.keysym == XKB_KEY_Up)    { session->global_y -= step; session->redraw_all(); return true; }
            if (ev.keysym == XKB_KEY_Down)  { session->global_y += step; session->redraw_all(); return true; }
            return false;
        });

        if (win->init()) {
            session->windows.push_back(win);
        }
    }

    for (auto& w : session->windows) {
        w->show();
    }
    return !session->windows.empty();
}

} // namespace miqupicker
