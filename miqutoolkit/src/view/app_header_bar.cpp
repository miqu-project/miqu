#include "miqutoolkit/view/app_header_bar.hpp"
#include "miqutoolkit/core/config.hpp"

#include <algorithm>

namespace miqu {

namespace {
constexpr int kMatchParent = static_cast<int>(LayoutDimension::MatchParent);
constexpr int kWrapContent = static_cast<int>(LayoutDimension::WrapContent);
constexpr int kItemH = 28;
} // namespace

AppHeaderBar::AppHeaderBar(const std::string& icon_name,
                           const std::string& title,
                           const std::string& close_tooltip) {
    auto cfg = Config::get();
    const int btn_rad = cfg ? std::max(0, cfg->metrics.corner_radius - 6) : 6;
    const Color surface_btn = cfg ? cfg->colors.surface_variant.with_alpha(0.35f) : Color(0.5f, 0.5f, 0.5f, 0.35f);
    const Color surface_hover = cfg ? cfg->colors.surface_variant.with_alpha(0.70f) : Color(0.5f, 0.5f, 0.5f, 0.70f);

    set_orientation(Orientation::Horizontal);
    set_padding(12, 6, 12, 6);
    set_divider_spacing(8);
    set_gravity(Gravity::CenterVertical);
    set_background_color(Color::transparent());

    m_back_btn = ImageButtonBuilder::create()
        ->icon("go-previous")
        ->iconSize(18)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(surface_btn)
        ->hoverColor(surface_hover)
        ->tooltip("Back")
        ->tooltipShortcut("Esc")
        ->onClick([this]() {
            if (m_on_back) m_on_back();
        })
        ->build();
    m_back_btn->set_focusable(false);
    m_back_btn->set_visibility(Visibility::Gone);
    add_view(m_back_btn, LayoutParams(kItemH, kItemH, Gravity::CenterVertical));

    m_app_icon = ImageViewBuilder::create()
        ->source(icon_name)
        ->targetSize(20)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();

    m_logo_box = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(surface_btn)
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip(title)
        ->addView(m_app_icon)
        ->build();
    m_app_icon->set_layout_params(LayoutParams(20, 20, Gravity::Center));
    m_logo_box->set_focusable(false);
    add_view(m_logo_box, LayoutParams(kItemH, kItemH, Gravity::CenterVertical));

    m_title_label = TextViewBuilder::create(title)
        ->bold(true)
        ->textSize(cfg ? cfg->metrics.font_size : 14)
        ->textColor(cfg ? cfg->colors.on_surface : Color(1, 1, 1, 1))
        ->build();
    if (title.empty()) m_title_label->set_visibility(Visibility::Gone);
    add_view(m_title_label, LayoutParams(kWrapContent, kWrapContent, Gravity::CenterVertical));

    m_subtitle_label = TextViewBuilder::create("")
        ->textSize(cfg ? cfg->metrics.font_size - 1 : 13)
        ->textColor(cfg ? cfg->colors.on_surface_variant : Color(0.8f, 0.8f, 0.8f, 1))
        ->build();
    m_subtitle_label->set_visibility(Visibility::Gone);
    add_view(m_subtitle_label, LayoutParams(kWrapContent, kWrapContent, Gravity::CenterVertical));

    m_left_slot = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(6)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_left_slot->set_visibility(Visibility::Gone);
    add_view(m_left_slot, LayoutParams(kWrapContent, kItemH, Gravity::CenterVertical));

    auto spacer = LinearLayoutBuilder::create()->build();
    add_view(spacer, LayoutParams(0, kItemH, 1.0f));

    m_right_slot = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(6)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_right_slot->set_visibility(Visibility::Gone);
    add_view(m_right_slot, LayoutParams(kWrapContent, kItemH, Gravity::CenterVertical));

    m_close_btn = ImageButtonBuilder::create()
        ->icon("system-shutdown-symbolic")
        ->iconSize(20)
        ->iconColor(cfg ? cfg->colors.on_surface : Color(1, 1, 1, 1))
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(Color::transparent())
        ->hoverColor(surface_hover)
        ->tooltip(close_tooltip)
        ->onClick([this]() {
            if (m_on_close) m_on_close();
        })
        ->build();
    m_close_btn->set_focusable(false);
    add_view(m_close_btn, LayoutParams(kItemH, kItemH, Gravity::CenterVertical));
}

void AppHeaderBar::set_title(const std::string& title) {
    if (!m_title_label) return;
    m_title_label->set_text(title);
    m_title_label->set_visibility(title.empty() ? Visibility::Gone : Visibility::Visible);
}

void AppHeaderBar::set_subtitle(const std::string& subtitle) {
    if (!m_subtitle_label) return;
    m_subtitle_label->set_text(subtitle);
    m_subtitle_label->set_visibility(subtitle.empty() ? Visibility::Gone : Visibility::Visible);
}

void AppHeaderBar::set_back_visible(bool visible) {
    if (m_back_btn) {
        m_back_btn->set_visibility(visible ? Visibility::Visible : Visibility::Gone);
    }
}

void AppHeaderBar::set_on_back(std::function<void()> cb) {
    m_on_back = std::move(cb);
}

void AppHeaderBar::set_on_close(std::function<void()> cb) {
    m_on_close = std::move(cb);
}

void AppHeaderBar::add_left_view(std::shared_ptr<View> view, const LayoutParams& params) {
    if (m_left_slot && view) {
        m_left_slot->add_view(std::move(view), params);
        m_left_slot->set_visibility(Visibility::Visible);
    }
}

void AppHeaderBar::add_right_view(std::shared_ptr<View> view, const LayoutParams& params) {
    if (m_right_slot && view) {
        m_right_slot->add_view(std::move(view), params);
        m_right_slot->set_visibility(Visibility::Visible);
    }
}

void AppHeaderBar::sync_theme() {
    auto cfg = Config::get();
    if (!cfg) return;
    int rad = std::max(0, cfg->metrics.corner_radius - 6);
    Color bg = cfg->colors.surface_variant.with_alpha(0.35f);
    Color hover = cfg->colors.surface_variant.with_alpha(0.70f);

    if (m_title_label) m_title_label->set_text_color(cfg->colors.on_surface);
    if (m_subtitle_label) m_subtitle_label->set_text_color(cfg->colors.on_surface_variant);
    if (m_app_icon) {
        m_app_icon->invalidate_surface_cache();
        m_app_icon->request_redraw();
    }
    if (m_logo_box) {
        m_logo_box->set_card_background_color(bg);
        m_logo_box->set_corner_radius(rad);
    }
    if (m_back_btn) {
        m_back_btn->set_background_color(bg);
        m_back_btn->set_hover_color(hover);
        m_back_btn->set_corner_radius(rad);
    }
    if (m_close_btn) {
        m_close_btn->set_background_color(Color::transparent());
        m_close_btn->set_hover_color(hover);
        m_close_btn->set_corner_radius(rad);
        m_close_btn->set_icon_color(cfg->colors.on_surface);
        m_close_btn->request_redraw();
    }
}

} // namespace miqu
