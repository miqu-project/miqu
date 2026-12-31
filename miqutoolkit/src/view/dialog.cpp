#include "miqutoolkit/view/dialog.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/window.hpp"
#include "miqutoolkit/view/button.hpp"
#include "miqutoolkit/view/card_view.hpp"
#include "miqutoolkit/view/divider_view.hpp"
#include "miqutoolkit/view/edit_text.hpp"
#include "miqutoolkit/view/linear_layout.hpp"
#include "miqutoolkit/view/text_view.hpp"

namespace miqu {

namespace {

std::shared_ptr<PopupWindow> build_dialog_shell(Window* parent, const std::string& title,
                                                std::shared_ptr<View> body,
                                                std::shared_ptr<LinearLayout> footer,
                                                int width) {
    if (!parent) return nullptr;
    auto cfg = Config::get();
    const auto& c = cfg->colors;
    int radius = std::min(cfg->metrics.corner_radius, 16);

    auto col = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->width(width)
        ->padding(20)
        ->spacing(14)
        ->build();

    if (!title.empty()) {
        auto title_tv = TextViewBuilder::create(title)
            ->textSize(cfg->metrics.h2_size)
            ->bold(true)
            ->textColor(c.on_surface)
            ->build();
        col->add_view(title_tv);
    }

    if (body) {
        col->add_view(body, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::WrapContent)));
    }

    if (footer) {
        col->add_view(DividerViewBuilder::create()->thickness(1)->color(c.outline_variant)->build());
        col->add_view(footer, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::WrapContent)));
    }

    auto card = CardViewBuilder::create()
        ->style(CardStyle::Elevated)
        ->elevation(4.0)
        ->cornerRadius(radius)
        ->backgroundColor(c.surface)
        ->build();
    card->add_view(col);

    auto popup = std::make_shared<PopupWindow>();
    popup->set_content_view(card);
    popup->set_dismiss_on_outside_click(true);
    popup->set_background_color(Color::transparent());
    popup->set_corner_radius(radius);
    popup->set_border(1.0, c.outline_variant);
    popup->set_elevation(0.0);
    return popup;
}

} // namespace

std::shared_ptr<PopupWindow> Dialog::alert(Window* parent, const std::string& title,
                                           const std::string& message, const std::string& ok_label,
                                           std::function<void()> on_ok) {
    if (!parent) return nullptr;
    auto cfg = Config::get();
    const auto& c = cfg->colors;

    auto msg = TextViewBuilder::create(message)
        ->textSize(cfg->metrics.font_size)
        ->textColor(c.on_surface_variant)
        ->build();

    auto footer = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::Right | Gravity::CenterVertical)
        ->spacing(8)
        ->build();

    auto popup_holder = std::make_shared<std::weak_ptr<PopupWindow>>();
    auto ok_btn = ButtonBuilder::create()->text(ok_label)
        ->backgroundColor(c.primary)
        ->textColor(c.on_primary)
        ->padding(18, 8)
        ->onClick([popup_holder, on_ok]() {
            if (auto p = popup_holder->lock()) p->dismiss();
            if (on_ok) on_ok();
        })
        ->build();
    footer->add_view(ok_btn);

    auto popup = build_dialog_shell(parent, title, msg, footer, 400);
    if (!popup) return nullptr;
    *popup_holder = popup;
    popup->show_at_location(parent, 0, 0, Gravity::Center);
    ok_btn->request_focus();
    return popup;
}

std::shared_ptr<PopupWindow> Dialog::confirm(Window* parent, const std::string& title,
                                             const std::string& message,
                                             const std::string& confirm_label,
                                             const std::string& cancel_label,
                                             bool destructive,
                                             std::function<void()> on_confirm,
                                             std::function<void()> on_cancel) {
    if (!parent) return nullptr;
    auto cfg = Config::get();
    const auto& c = cfg->colors;

    auto msg = TextViewBuilder::create(message)
        ->textSize(cfg->metrics.font_size)
        ->textColor(c.on_surface_variant)
        ->build();

    auto footer = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::Right | Gravity::CenterVertical)
        ->spacing(8)
        ->build();

    auto popup_holder = std::make_shared<std::weak_ptr<PopupWindow>>();
    auto cancel_btn = ButtonBuilder::create()->text(cancel_label)
        ->backgroundColor(c.surface_variant)
        ->textColor(c.on_surface)
        ->padding(16, 8)
        ->onClick([popup_holder, on_cancel]() {
            if (auto p = popup_holder->lock()) p->dismiss();
            if (on_cancel) on_cancel();
        })
        ->build();

    auto ok_btn = ButtonBuilder::create()->text(confirm_label)
        ->backgroundColor(destructive ? c.error : c.primary)
        ->textColor(destructive ? c.on_error : c.on_primary)
        ->padding(16, 8)
        ->onClick([popup_holder, on_confirm]() {
            if (auto p = popup_holder->lock()) p->dismiss();
            if (on_confirm) on_confirm();
        })
        ->build();

    footer->add_view(cancel_btn);
    footer->add_view(ok_btn);

    auto popup = build_dialog_shell(parent, title, msg, footer, 420);
    if (!popup) return nullptr;
    *popup_holder = popup;
    popup->show_at_location(parent, 0, 0, Gravity::Center);
    cancel_btn->request_focus();
    return popup;
}

std::shared_ptr<PopupWindow> Dialog::input(Window* parent, const std::string& title,
                                           const std::string& placeholder,
                                           const std::string& initial_value,
                                           const std::string& submit_label,
                                           const std::string& cancel_label,
                                           std::function<void(const std::string&)> on_submit,
                                           std::function<void()> on_cancel) {
    if (!parent) return nullptr;
    auto cfg = Config::get();
    const auto& c = cfg->colors;

    auto popup_holder = std::make_shared<std::weak_ptr<PopupWindow>>();
    auto edit = EditTextBuilder::create()
        ->hint(placeholder)
        ->text(initial_value)
        ->height(40)
        ->build();

    auto submit = [popup_holder, edit, on_submit]() {
        std::string val = edit->get_text();
        if (auto p = popup_holder->lock()) p->dismiss();
        if (on_submit) on_submit(val);
    };
    edit->set_on_submit_listener([submit](const std::string&) { submit(); });

    auto footer = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::Right | Gravity::CenterVertical)
        ->spacing(8)
        ->build();

    auto cancel_btn = ButtonBuilder::create()->text(cancel_label)
        ->backgroundColor(c.surface_variant)
        ->textColor(c.on_surface)
        ->padding(16, 8)
        ->onClick([popup_holder, on_cancel]() {
            if (auto p = popup_holder->lock()) p->dismiss();
            if (on_cancel) on_cancel();
        })
        ->build();

    auto ok_btn = ButtonBuilder::create()->text(submit_label)
        ->backgroundColor(c.primary)
        ->textColor(c.on_primary)
        ->padding(16, 8)
        ->onClick(submit)
        ->build();

    footer->add_view(cancel_btn);
    footer->add_view(ok_btn);

    auto popup = build_dialog_shell(parent, title, edit, footer, 420);
    if (!popup) return nullptr;
    *popup_holder = popup;
    popup->show_at_location(parent, 0, 0, Gravity::Center);
    edit->request_focus();
    return popup;
}

std::shared_ptr<PopupWindow> Dialog::custom(Window* parent, const std::string& title,
                                            std::shared_ptr<View> content, int width) {
    auto popup = build_dialog_shell(parent, title, std::move(content), nullptr, width);
    if (!popup) return nullptr;
    popup->show_at_location(parent, 0, 0, Gravity::Center);
    return popup;
}

} // namespace miqu
