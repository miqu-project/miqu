#include "pin_window.hpp"
#include "../capture/image_io.hpp"
#include "../config/shot_config.hpp"

#include <miqutoolkit/core/app_engine.hpp>
#include <miqutoolkit/core/config.hpp>
#include <miqutoolkit/view/card_view.hpp>
#include <miqutoolkit/view/divider_view.hpp>
#include <miqutoolkit/view/image_button.hpp>
#include <miqutoolkit/view/image_view.hpp>
#include <miqutoolkit/view/linear_layout.hpp>
#include <miqutoolkit/view/text_view.hpp>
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
        if (!m_surface || bounds.width <= 0 || bounds.height <= 0) return;
        int sw = cairo_image_surface_get_width(m_surface.get());
        int sh = cairo_image_surface_get_height(m_surface.get());
        if (sw <= 0 || sh <= 0) return;

        double scale = std::min(
            static_cast<double>(bounds.width) / sw,
            static_cast<double>(bounds.height) / sh
        );
        double dw = sw * scale;
        double dh = sh * scale;
        double dx = bounds.x + (bounds.width - dw) * 0.5;
        double dy = bounds.y + (bounds.height - dh) * 0.5;

        cairo_save(cr);
        cairo_translate(cr, dx, dy);
        cairo_scale(cr, scale, scale);
        cairo_set_source_surface(cr, m_surface.get(), 0, 0);
        cairo_pattern_set_filter(cairo_get_source(cr), CAIRO_FILTER_BILINEAR);
        cairo_paint(cr);
        cairo_restore(cr);
    }

    cairo_surface_t* surface() const { return m_surface.get(); }

private:
    CairoSurfacePtr m_surface;
};

void copy_pinned(cairo_surface_t* raw_surf) {
    if (copy_surface_to_clipboard(raw_surf) && ShotConfig::get().notify_on_capture) {
        send_notification("Screenshot Copied", "Pinned screenshot copied to clipboard.");
    }
}

void save_pinned(cairo_surface_t* raw_surf) {
    const auto& cfg = ShotConfig::get();
    std::string path = build_screenshot_path(cfg.save_dir, cfg.filename_format);
    if (save_surface(raw_surf, path) && cfg.notify_on_capture) {
        send_notification("Screenshot Saved", path, path);
    }
}

} // namespace

void show_pin_window(CairoSurfacePtr surface, int logical_w, int logical_h) {
    if (!surface) return;

    const auto config = miqu::Config::get();
    constexpr int kMatchParent = static_cast<int>(miqu::LayoutDimension::MatchParent);
    constexpr int kWrapContent = static_cast<int>(miqu::LayoutDimension::WrapContent);
    constexpr int kToolbarItemH = 28;
    constexpr int kHeaderTotalH = 41; // 6px top + 28px bar + 6px bottom + 1px divider
    const int btn_rad = std::max(0, config->metrics.corner_radius - 6);

    auto win = std::make_shared<miqu::Window>();
    win->set_role(miqu::WindowRole::Toplevel);
    win->set_title("miqushot — Pinned");
    win->set_app_id("org.miqu.miqushot.pin");
    win->set_preferred_size(std::max(240, logical_w), std::max(120, logical_h + kHeaderTotalH));
    win->set_close_on_escape(false);

    auto image_view = std::make_shared<PinImageView>(std::move(surface));
    cairo_surface_t* raw_surf = image_view->surface();

    auto root = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->backgroundColor(config->colors.background)
        ->build();

    auto top_bar = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(8)
        ->gravity(miqu::Gravity::CenterVertical)
        ->backgroundColor(miqu::Color::transparent())
        ->build();
    root->add_view(top_bar, miqu::LayoutParams(kMatchParent, kWrapContent));

    auto app_icon = miqu::ImageViewBuilder::create()
        ->source("camera-photo")
        ->targetSize(20)
        ->fitMode(miqu::FitMode::Contain)
        ->autoTint(true)
        ->build();

    auto app_logo_box = miqu::CardViewBuilder::create()
        ->style(miqu::CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip("Pinned Screenshot")
        ->addView(app_icon)
        ->build();
    app_icon->set_layout_params(miqu::LayoutParams(20, 20, miqu::Gravity::Center));
    app_logo_box->set_focusable(false);
    top_bar->add_view(app_logo_box, miqu::LayoutParams(kToolbarItemH, kToolbarItemH, miqu::Gravity::CenterVertical));

    auto title_label = miqu::TextViewBuilder::create("Pinned")
        ->bold(true)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    top_bar->add_view(title_label, miqu::LayoutParams(kWrapContent, kWrapContent, miqu::Gravity::CenterVertical));

    auto spacer = miqu::LinearLayoutBuilder::create()->build();
    top_bar->add_view(spacer, miqu::LayoutParams(0, kToolbarItemH, 1.0f));

    auto copy_btn = miqu::ImageButtonBuilder::create()
        ->icon("edit-copy")
        ->iconSize(16)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->tooltip("Copy")
        ->tooltipShortcut("Ctrl+C")
        ->onClick([raw_surf]() { copy_pinned(raw_surf); })
        ->build();
    copy_btn->set_focusable(false);
    top_bar->add_view(copy_btn, miqu::LayoutParams(kToolbarItemH, kToolbarItemH, miqu::Gravity::CenterVertical));

    auto save_btn = miqu::ImageButtonBuilder::create()
        ->icon("document-save")
        ->iconSize(16)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->tooltip("Save")
        ->tooltipShortcut("Ctrl+S")
        ->onClick([raw_surf]() { save_pinned(raw_surf); })
        ->build();
    save_btn->set_focusable(false);
    top_bar->add_view(save_btn, miqu::LayoutParams(kToolbarItemH, kToolbarItemH, miqu::Gravity::CenterVertical));

    std::weak_ptr<miqu::Window> weak_win = win;
    auto close_btn = miqu::ImageButtonBuilder::create()
        ->icon("system-shutdown")
        ->iconSize(18)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->tooltip("Close")
        ->onClick([weak_win]() {
            if (auto w = weak_win.lock()) {
                w->request_close();
            }
        })
        ->build();
    close_btn->set_focusable(false);
    top_bar->add_view(close_btn, miqu::LayoutParams(kToolbarItemH, kToolbarItemH, miqu::Gravity::CenterVertical));

    auto divider = miqu::DividerViewBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    root->add_view(divider, miqu::LayoutParams(kMatchParent, 1));

    root->add_view(image_view, miqu::LayoutParams(kMatchParent, 0, 1.0f));

    win->set_on_shortcut([raw_surf](const miqu::KeyPressEvent& ev) -> bool {
        if (!ev.pressed) return false;
        if (ev.has_ctrl() && (ev.keysym == XKB_KEY_c || ev.keysym == XKB_KEY_C)) {
            copy_pinned(raw_surf);
            return true;
        }
        if (ev.has_ctrl() && (ev.keysym == XKB_KEY_s || ev.keysym == XKB_KEY_S)) {
            save_pinned(raw_surf);
            return true;
        }
        return false;
    });

    win->set_content_view(root);
    if (win->init()) {
        win->show();
    }
}

} // namespace miqushot
