#include "nav_controls.hpp"

#include <cstdlib>
#include <filesystem>
#include <xkbcommon/xkbcommon-keysyms.h>

namespace fs = std::filesystem;

namespace miqu {

void NavControls::update_ui() {
    auto set_btn = [](const std::shared_ptr<HoverCardView>& btn,
                      const std::shared_ptr<ImageView>& icon, bool enabled) {
        if (btn) btn->set_enabled(enabled);
        if (icon) {
            icon->set_alpha(enabled ? 1.0f : 0.32f);
            icon->request_redraw();
        }
    };
    if (!explorer) {
        set_btn(back_btn, back_icon, false);
        set_btn(forward_btn, forward_icon, false);
        set_btn(up_btn, up_icon, false);
        return;
    }

    set_btn(back_btn, back_icon, explorer->can_navigate_back());
    set_btn(forward_btn, forward_icon, explorer->can_navigate_forward());
    set_btn(up_btn, up_icon, explorer->can_navigate_up());

    if (path_edit && !path_edit->is_editable()) {
        path_edit->set_text(explorer->get_current_dir().string());
    }
}

void NavControls::sync_theme(int corner_radius) {
    auto config = Config::get();
    if (!config) return;

    for (const auto& btn : {back_btn, forward_btn, up_btn}) {
        if (btn) btn->set_corner_radius(corner_radius);
    }
    for (const auto& icon : {back_icon, forward_icon, up_icon}) {
        if (icon) {
            icon->set_tint_color(config->colors.on_surface);
            icon->invalidate_surface_cache();
            icon->request_redraw();
        }
    }
    if (path_edit) {
        path_edit->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
        path_edit->request_redraw();
    }
}

void NavControls::focus_path_edit() {
    if (!path_edit) return;
    path_edit->set_focusable(true);
    path_edit->set_editable(true);
    path_edit->set_focused(true);
    path_edit->select_all();
    if (get_window) {
        if (auto* w = get_window()) w->set_focused_view(path_edit.get());
    }
}

bool NavControls::handle_shortcut(const KeyPressEvent& ev) {
    if (!ev.pressed) return false;
    Window* win = get_window ? get_window() : nullptr;

    if (ev.has_ctrl() && (ev.keysym == XKB_KEY_l || ev.keysym == XKB_KEY_L)) {
        focus_path_edit();
        return true;
    }
    if (ev.has_ctrl() && (ev.keysym == XKB_KEY_h || ev.keysym == XKB_KEY_H)) {
        if (explorer) {
            explorer->set_show_hidden(!explorer->get_show_hidden());
            if (on_state_changed) on_state_changed();
        }
        return true;
    }
    if (ev.has_alt() && (ev.keysym == XKB_KEY_p || ev.keysym == XKB_KEY_P)) {
        if (explorer) {
            explorer->toggle_preview();
            if (on_state_changed) on_state_changed();
        }
        return true;
    }

    if (path_edit && path_edit->is_editable() && ev.keysym == XKB_KEY_Escape) {
        path_edit->set_editable(false);
        path_edit->set_focusable(false);
        if (explorer) {
            path_edit->set_text(explorer->get_current_dir().string());
        }
        if (win) win->clear_focus();
        return true;
    }

    return false;
}

std::shared_ptr<NavControls> NavControls::create(
    const std::shared_ptr<LinearLayout>& parent,
    int item_height,
    int corner_radius,
    const std::shared_ptr<ExplorerView>& explorer,
    std::function<Window*()> get_window,
    std::function<void()> on_state_changed) {
    auto config = Config::get();

    auto state = std::make_shared<NavControls>();
    state->explorer = explorer;
    state->get_window = std::move(get_window);
    state->on_state_changed = std::move(on_state_changed);

    std::weak_ptr<NavControls> weak_ctrl = state;

    auto make_btn = [&](std::shared_ptr<HoverCardView>& card_out,
                        std::shared_ptr<ImageView>& icon_out,
                        const std::string& icon_name,
                        const std::string& tooltip,
                        const std::string& shortcut,
                        std::function<void()> on_click) {
        icon_out = std::make_shared<ImageView>();
        icon_out->set_image_resource(icon_name);
        icon_out->set_target_size(16);
        icon_out->set_fit_mode(FitMode::Contain);
        icon_out->set_auto_tint(true);
        icon_out->set_tint_color(config->colors.on_surface);

        card_out = HoverCardViewBuilder::create()
            ->cornerRadius(corner_radius)
            ->elevation(0)
            ->defaultBackground(Color::transparent())
            ->tooltip(tooltip)
            ->tooltipShortcut(shortcut)
            ->addView(icon_out)
            ->build();
        icon_out->set_layout_params(LayoutParams(16, 16, Gravity::Center));
        card_out->set_focusable(false);
        card_out->set_on_click_listener([card_out, cb = std::move(on_click)]() {
            if (card_out && card_out->is_enabled() && cb) cb();
        });
        card_out->set_layout_params(LayoutParams(item_height, item_height, Gravity::CenterVertical));
        if (parent) parent->add_view(card_out);
    };

    make_btn(state->back_btn, state->back_icon, "go-previous", "Back", "Alt+Left", [weak_ctrl]() {
        if (auto c = weak_ctrl.lock()) {
            if (c->explorer && c->explorer->check_and_update_click_debounce()) {
                c->explorer->navigate_back();
            }
        }
    });
    make_btn(state->forward_btn, state->forward_icon, "go-next", "Forward", "Alt+Right", [weak_ctrl]() {
        if (auto c = weak_ctrl.lock()) {
            if (c->explorer && c->explorer->check_and_update_click_debounce()) {
                c->explorer->navigate_forward();
            }
        }
    });
    make_btn(state->up_btn, state->up_icon, "go-up", "Up", "Backspace", [weak_ctrl]() {
        if (auto c = weak_ctrl.lock()) {
            if (c->explorer && c->explorer->check_and_update_click_debounce()) {
                c->explorer->navigate_up();
            }
        }
    });

    state->path_edit = EditTextBuilder::create()
        ->hint("Enter path...")
        ->editable(false)
        ->padding(12, 0)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->onSubmit([weak_ctrl](const std::string& raw) {
            auto c = weak_ctrl.lock();
            if (!c || !c->explorer || !c->path_edit) return;
            std::string trimmed = raw;
            size_t first = trimmed.find_first_not_of(" \t\r\n");
            size_t last = trimmed.find_last_not_of(" \t\r\n");
            trimmed = (first != std::string::npos) ? trimmed.substr(first, last - first + 1) : "";
            if (!trimmed.empty() && trimmed[0] == '~') {
                if (const char* home = std::getenv("HOME"); home && *home) {
                    trimmed = std::string(home) + trimmed.substr(1);
                }
            }
            fs::path target(trimmed);
            std::error_code ec;
            if (!trimmed.empty() && fs::exists(target, ec) && fs::is_directory(target, ec)) {
                if (c->explorer->is_searching()) {
                    c->explorer->set_search_query("");
                }
                c->explorer->navigate_to_dir(target, true);
            }
            c->path_edit->set_editable(false);
            c->path_edit->set_focusable(false);
            c->path_edit->set_text(c->explorer->get_current_dir().string());
            if (c->get_window) {
                if (auto* w = c->get_window()) w->clear_focus();
            }
        })
        ->onFocusChanged([weak_ctrl](bool focused) {
            auto c = weak_ctrl.lock();
            if (!c || focused || !c->path_edit) return;
            c->path_edit->set_editable(false);
            c->path_edit->set_focusable(false);
            if (c->explorer) {
                c->path_edit->set_text(c->explorer->get_current_dir().string());
            }
        })
        ->build();
    state->path_edit->set_focusable(false);
    state->path_edit->set_on_click_listener([weak_ctrl]() {
        if (auto c = weak_ctrl.lock()) c->focus_path_edit();
    });
    state->path_edit->set_margin(6, 0, 6, 0);
    if (parent) {
        parent->add_view(state->path_edit, LayoutParams(0, item_height, 1.0f));
    }

    return state;
}

} // namespace miqu
