#include "search_controls.hpp"

#include <xkbcommon/xkbcommon-keysyms.h>

namespace miqu {

void SearchControls::set_scope(SearchScope scope) {
    if (explorer) {
        explorer->set_search_scope(scope);
    }
    update_ui();
}

void SearchControls::focus_results() {
    if (search_view) search_view->set_focused(false);
    if (get_window) {
        if (auto* w = get_window()) w->clear_focus();
    }
    if (on_focus_results) {
        on_focus_results();
    } else if (explorer) {
        explorer->focus_results();
    }
}

void SearchControls::update_ui() {
    auto config = Config::get();
    if (!config) return;

    SearchScope scope = explorer ? explorer->get_search_scope() : SearchScope::CurrentFolder;
    bool is_global = (scope == SearchScope::Everywhere);

    if (scope_switch && scope_switch->is_checked() != is_global) {
        scope_switch->set_checked(is_global);
    }
    if (scope_label) {
        scope_label->set_text_color(is_global ? config->colors.on_surface : config->colors.on_surface_variant);
    }

    if (search_view) {
        std::string dir_title = explorer ? explorer->get_current_dir_title() : "";
        if (is_global) {
            search_view->set_hint(dir_title.empty() ? "Search subfolders" : ("Search in " + dir_title));
        } else {
            search_view->set_hint(dir_title.empty() ? "Filter folder" : ("Filter " + dir_title));
        }
    }
}

bool SearchControls::handle_shortcut(const KeyPressEvent& ev) {
    if (!ev.pressed) return false;
    Window* win = get_window ? get_window() : nullptr;

    if (ev.has_ctrl() && (ev.keysym == XKB_KEY_f || ev.keysym == XKB_KEY_F)) {
        SearchScope target_scope = ev.has_shift() ? SearchScope::Everywhere : SearchScope::CurrentFolder;
        bool same_scope = explorer && explorer->get_search_scope() == target_scope;
        set_scope(target_scope);
        if (search_view) {
            if (search_view->is_focused() && same_scope) {
                search_view->set_focused(false);
                if (win) win->clear_focus();
            } else {
                search_view->set_focused(true);
                if (win) win->set_focused_view(search_view.get());
            }
        }
        return true;
    }

    if (search_view && search_view->is_focused()) {
        if (ev.keysym == XKB_KEY_Escape) {
            search_view->set_query("");
            search_view->set_focused(false);
            if (win) win->clear_focus();
            if (explorer) explorer->set_search_query("");
            return true;
        }
        if (ev.keysym == XKB_KEY_Down || ev.keysym == XKB_KEY_KP_Down) {
            focus_results();
            return true;
        }
    }

    return false;
}

std::shared_ptr<SearchControls> SearchControls::create(
    const std::shared_ptr<ExplorerView>& explorer,
    int corner_radius,
    std::function<Window*()> get_window,
    std::function<void()> on_focus_results) {
    auto config = Config::get();

    auto state = std::make_shared<SearchControls>();
    state->explorer = explorer;
    state->get_window = std::move(get_window);
    state->on_focus_results = std::move(on_focus_results);

    std::weak_ptr<SearchControls> weak_ctrl = state;

    state->scope_label = TextViewBuilder::create()
        ->text("Subfolders")
        ->caption(true)
        ->textSize(12.0f)
        ->textColor(config->colors.on_surface_variant)
        ->maxLines(1)
        ->build();

    state->scope_switch = SwitchBuilder::create()
        ->checked(false)
        ->onCheckedChanged([weak_ctrl](bool checked) {
            if (auto c = weak_ctrl.lock()) {
                c->set_scope(checked ? SearchScope::Everywhere : SearchScope::CurrentFolder);
            }
        })
        ->build();
    state->scope_switch->set_focusable(false);

    auto toggle_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(6)
        ->gravity(Gravity::CenterVertical)
        ->build();
    constexpr int kWrap = static_cast<int>(LayoutDimension::WrapContent);
    toggle_row->add_view(state->scope_label, LayoutParams(kWrap, kWrap, Gravity::CenterVertical));
    toggle_row->add_view(state->scope_switch, LayoutParams(kWrap, kWrap, Gravity::CenterVertical));

    state->scope_toggle = HoverCardViewBuilder::create()
        ->cornerRadius(corner_radius)
        ->padding(8, 0)
        ->elevation(0)
        ->defaultBackground(Color::transparent())
        ->tooltip("Search recursively in subfolders")
        ->tooltipShortcut("Ctrl+Shift+F")
        ->addView(toggle_row)
        ->build();
    toggle_row->set_layout_params(LayoutParams(kWrap, kWrap, Gravity::Center));
    state->scope_toggle->set_focusable(false);
    state->scope_toggle->set_on_click_listener([weak_ctrl]() {
        if (auto c = weak_ctrl.lock()) {
            if (c->scope_switch) c->scope_switch->toggle();
        }
    });

    state->search_view = SearchViewBuilder::create()
        ->hint("Filter folder")
        ->focused(false)
        ->focusBorder(true)
        ->cornerRadius(corner_radius)
        ->padding(10, 2)
        ->elevation(0)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->stroke(0, Color::transparent())
        ->onQueryTextListener(
            [weak_ctrl](const std::string& query) {
                if (auto c = weak_ctrl.lock()) {
                    if (c->explorer) c->explorer->set_search_query(query);
                }
            },
            [weak_ctrl](const std::string& query) {
                if (auto c = weak_ctrl.lock()) {
                    if (c->explorer) c->explorer->submit_search(query);
                    c->focus_results();
                }
            }
        )
        ->build();
    state->search_view->set_focused(false);

    return state;
}

} // namespace miqu
