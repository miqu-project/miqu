#include "pin_window.hpp"
#include "../capture/image_io.hpp"
#include "../config/shot_config.hpp"

#include <miqutoolkit/core/app_engine.hpp>
#include <miqutoolkit/view/view.hpp>
#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>
#include <cmath>

namespace miqushot {

namespace {

class PinImageView : public miqu::View {
public:
    explicit PinImageView(CairoSurfacePtr surf) : m_surface(std::move(surf)) {}

    void draw(cairo_t* cr, const miqu::Rect& bounds) override {
        if (!m_surface) return;
        int sw = cairo_image_surface_get_width(m_surface.get());
        int sh = cairo_image_surface_get_height(m_surface.get());
        if (sw <= 0 || sh <= 0) return;

        cairo_save(cr);
        cairo_translate(cr, bounds.x, bounds.y);
        cairo_scale(cr,
            static_cast<double>(bounds.width) / sw,
            static_cast<double>(bounds.height) / sh
        );
        cairo_set_source_surface(cr, m_surface.get(), 0, 0);
        cairo_pattern_set_filter(cairo_get_source(cr), CAIRO_FILTER_BILINEAR);
        cairo_paint(cr);
        cairo_restore(cr);

        // Subtle 1px border around pinned screenshot
        const auto& cfg = ShotConfig::get();
        cairo_save(cr);
        cairo_set_source_rgba(cr, cfg.outline.r, cfg.outline.g, cfg.outline.b, 0.75);
        cairo_set_line_width(cr, 1.0);
        cairo_rectangle(cr, bounds.x + 0.5, bounds.y + 0.5, bounds.width - 1.0, bounds.height - 1.0);
        cairo_stroke(cr);
        cairo_restore(cr);
    }

    cairo_surface_t* surface() const { return m_surface.get(); }

private:
    CairoSurfacePtr m_surface;
};

} // namespace

void show_pin_window(CairoSurfacePtr surface, int logical_w, int logical_h) {
    if (!surface) return;

    auto win = std::make_shared<miqu::Window>();
    win->set_role(miqu::WindowRole::Toplevel);
    win->set_title("miqushot — Pinned");
    win->set_app_id("org.miqu.miqushot.pin");
    win->set_preferred_size(std::max(120, logical_w), std::max(80, logical_h));
    win->set_close_on_escape(true);

    auto view = std::make_shared<PinImageView>(std::move(surface));
    cairo_surface_t* raw_surf = view->surface();

    win->set_on_shortcut([win, raw_surf](const miqu::KeyPressEvent& ev) -> bool {
        if (!ev.pressed) return false;
        if (ev.keysym == XKB_KEY_Escape || ev.keysym == XKB_KEY_q) {
            win->request_close();
            return true;
        }
        if (ev.has_ctrl() && (ev.keysym == XKB_KEY_c || ev.keysym == XKB_KEY_C)) {
            if (copy_surface_to_clipboard(raw_surf) && ShotConfig::get().notify_on_capture) {
                send_notification("Screenshot Copied", "Pinned screenshot copied to clipboard.");
            }
            return true;
        }
        if (ev.has_ctrl() && (ev.keysym == XKB_KEY_s || ev.keysym == XKB_KEY_S)) {
            const auto& cfg = ShotConfig::get();
            std::string path = build_screenshot_path(cfg.save_dir, cfg.filename_format);
            if (save_surface(raw_surf, path) && cfg.notify_on_capture) {
                send_notification("Screenshot Saved", path, path);
            }
            return true;
        }
        return false;
    });

    win->set_content_view(view);
    if (win->init()) {
        win->show();
    }
}

} // namespace miqushot
