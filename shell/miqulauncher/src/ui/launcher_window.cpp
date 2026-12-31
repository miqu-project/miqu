#include "launcher_window.hpp"
#include "context_menu_overlay.hpp"
#include "grid_item_view.hpp"
#include "system/binary_manager.hpp"
#include "system/context_action_resolver.hpp"
#include <miqutoolkit/view/frame_layout.hpp>
#include <miqutoolkit/view/list_item_view.hpp>
#include <miqutoolkit/view/relative_layout.hpp>
#include <miqutoolkit/view/image_button.hpp>
#include <xkbcommon/xkbcommon-keysyms.h>
#include <thread>

namespace miqu {

LauncherWindow::LauncherWindow(AppEngine* engine, LauncherConfig config)
    : m_engine(engine), m_config(std::move(config)), m_active_mode_index(m_config.active_mode_index) {}

bool LauncherWindow::init() {
    if (!m_engine || m_config.modes.empty()) return false;

    if (m_active_mode_index >= m_config.modes.size()) {
        m_active_mode_index = 0;
    }

    if (m_config.dmenu_mode) {
        m_dmenu_provider.load_from_stdin();
    }

    auto config = Config::get();

    // 1. Pre-load app registry synchronously so initial drun items are ready
    m_app_provider.ensure_loaded();

    // 2. Pre-warm system binary index asynchronously
    std::thread([]() {
        BinaryManager::get_binary_entries();
    }).detach();

    // 3. Initialize universal search aggregator
    m_search_aggregator = std::make_unique<SearchAggregator>(
        &m_app_provider,
        &m_window_provider,
        &m_workspace_provider,
        &m_run_provider
    );

    const auto& init_mode = m_config.modes[m_active_mode_index];

    // 4. GridView and ListView setup
    if (!m_config.allow_mode_switch && init_mode.type == ModeType::Search && m_config.search_view_mode != "inherit") {
        m_is_list_view = (m_config.search_view_mode == "list");
    } else {
        m_is_list_view = (m_config.view_mode == "list");
    }

    m_grid = GridViewBuilder::create()
        ->autoFit(m_config.cell_size)
        ->stretchMode(StretchMode::ColumnWidth)
        ->cellHeight(m_config.cell_size)
        ->spacing(m_config.spacing, m_config.spacing)
        ->selectionBorder(m_config.selection_border)
        ->onItemClick([this](size_t index, std::shared_ptr<View> view) {
            handle_item_click(index, view);
        })
        ->onItemContextClick([this](size_t index, std::shared_ptr<View>, int lx, int ly) {
            open_context_menu(index, lx, ly);
        })
        ->build();

    m_list = ListViewBuilder::create()
        ->itemHeight(48)
        ->spacing(4)
        ->itemCornerRadius(config->metrics.corner_radius)
        ->scrollbar(true)
        ->onItemClick([this](size_t index, std::shared_ptr<View> view) {
            handle_item_click(index, view);
        })
        ->onItemContextClick([this](size_t index, std::shared_ptr<View>, int lx, int ly) {
            open_context_menu(index, lx, ly);
        })
        ->build();

    apply_view_mode();

    // 4. Search View setup
    int search_v_pad = std::max(6, (m_config.search_height - 24) / 2);
    m_search = SearchViewBuilder::create()
        ->title(init_mode.display_label)
        ->hint(init_mode.hint)
        ->focusable(true)
        ->focused(true)
        ->focusBorder(m_config.search_focus_border)
        ->elevation(m_config.search_elevation)
        ->padding(22, search_v_pad)
        ->onQueryTextListener(
            [this](const std::string& query) {
                refresh_current_mode();
            },
            [this](const std::string& submitQuery) {
                handle_submit(submitQuery);
            }
        )
        ->build();

    if (!m_config.initial_query.empty()) {
        m_search->set_query(m_config.initial_query);
    }

    // Mode cycle button (Cycles through modes in combo mode)
    if (m_config.allow_mode_switch && m_config.modes.size() > 1) {
        m_mode_cycle_btn = ImageButtonBuilder::create()
            ->icon("view-refresh")
            ->iconSize(18)
            ->tooltip("Switch Mode (Alt+Tab / Alt+Arrows)")
            ->cornerRadius(config->metrics.corner_radius)
            ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
            ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
            ->circle(false)
            ->onClick([this]() {
                if (m_config.modes.size() > 1) {
                    switch_mode((m_active_mode_index + 1) % m_config.modes.size());
                }
            })
            ->build();
        m_mode_cycle_btn->set_padding(6);
    }

    // View toggle button (Grid vs. List)
    m_view_toggle_btn = ImageButtonBuilder::create()
        ->icon(m_is_list_view ? "view-grid" : "view-list")
        ->iconSize(18)
        ->tooltip("Toggle View (Ctrl+1 / Ctrl+2)")
        ->cornerRadius(config->metrics.corner_radius)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->circle(false)
        ->onClick([this]() {
            toggle_view_mode();
        })
        ->build();
    m_view_toggle_btn->set_padding(6);

    // 5. Initial mode will be populated immediately after window surface is mapped
    // to allow Frame 0 to commit instantly.

    // 6. Layout assembly
    int card_inner_w = std::max(200, m_config.width - (m_config.edge_padding * 2));
    int search_percent = std::clamp(m_config.search_width_percent, 20, 100);
    int max_search_w = std::max(120, card_inner_w - 56);
    int min_search_w = std::min(280, max_search_w);
    int search_w = std::clamp((card_inner_w * search_percent) / 100, min_search_w, max_search_w);

    LayoutParams search_lp;
    search_lp.width = search_w;
    search_lp.height = m_config.search_height;
    search_lp.center_horizontal = true;
    search_lp.center_vertical = true;

    LayoutParams toggle_lp;
    toggle_lp.width = 38;
    toggle_lp.height = 38;
    toggle_lp.align_parent_end = true;
    toggle_lp.center_vertical = true;

    auto header_builder = RelativeLayoutBuilder::create()
        ->addView(m_search, search_lp)
        ->addView(m_view_toggle_btn, toggle_lp)
        ->margin(0, 0, 0, 16);

    if (m_mode_cycle_btn) {
        LayoutParams cycle_lp;
        cycle_lp.width = 38;
        cycle_lp.height = 38;
        cycle_lp.align_parent_start = true;
        cycle_lp.center_vertical = true;
        header_builder->addView(m_mode_cycle_btn, cycle_lp);
    }

    m_header = header_builder->build();

    auto contentLayout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->addView(m_header, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::WrapContent)))
        ->addView(m_grid, LayoutParams(1.0f))
        ->addView(m_list, LayoutParams(1.0f))
        ->build();

    // Since layer surface drop shadow and blur are handled by miquland.conf layer rules,
    // and rootCard fills the window bounds, disable CardView internal software elevation
    // to prevent unwanted shadow rendering in the transparent corner margins.
    m_root_card = CardViewBuilder::create()
        ->backgroundColor(config->colors.background)
        ->stroke(config->metrics.border_width, config->colors.outline)
        ->cornerRadius(config->metrics.corner_radius)
        ->elevation(0)
        ->padding(m_config.edge_padding)
        ->addView(contentLayout, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::MatchParent)))
        ->build();

    m_context_menu = std::make_shared<ContextMenuOverlay>();

    auto rootStack = FrameLayoutBuilder::create()
        ->addView(m_root_card, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::MatchParent)))
        ->addView(m_context_menu, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::MatchParent)))
        ->build();

    // 7. Live state subscriptions
    m_window_provider.on_windows_changed([this]() {
        if (m_config.modes[m_active_mode_index].type == ModeType::Window) {
            refresh_current_mode();
        }
    });

    m_workspace_provider.on_workspaces_changed([this]() {
        if (m_config.modes[m_active_mode_index].type == ModeType::Workspace) {
            refresh_current_mode();
        }
    });

    // 8. Layer overlay Window (Frame 0 is 100% pre-warmed & ready to draw)
    m_window = WindowBuilder::create()
        ->role(WindowRole::LayerOverlay)
        ->appId("miqulauncher")
        ->keyboardInteractive(true)
        ->preferredSize(m_config.width, m_config.height)
        ->contentSize(m_config.width, m_config.height)
        ->anchors(0)
        ->transparent(true)
        ->closeOnClickOutside(true)
        ->closeOnEscape(false)
        ->contentView(rootStack)
        ->onClose([this]() {
            m_engine->quit();
        })
        ->onShortcut([this](const KeyPressEvent& event) -> bool {
            if (!event.pressed) return false;

            if (m_context_menu && m_context_menu->is_open()) {
                bool handled = m_context_menu->on_key(event);
                if (!m_context_menu->is_open() && m_search && m_search->is_focusable()) {
                    m_search->set_focused(true);
                    if (m_window) m_window->set_focused_view(m_search.get());
                }
                return handled;
            }

            if (event.keysym == XKB_KEY_Escape) {
                m_engine->quit();
                return true;
            }

            if (event.keysym == XKB_KEY_Menu ||
                ((event.has_alt() || event.has_shift()) &&
                 (event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter))) {
                int sel_idx = m_is_list_view ? (m_list ? m_list->get_selected_index() : -1)
                                             : (m_grid ? m_grid->get_selected_index() : -1);
                if (sel_idx >= 0 && sel_idx < static_cast<int>(m_current_items.size())) {
                    std::shared_ptr<View> sel_item = m_is_list_view
                        ? (m_list ? m_list->get_selected_item() : nullptr)
                        : (m_grid ? m_grid->get_selected_item() : nullptr);
                    int ax = m_config.width / 2;
                    int ay = m_config.height / 2;
                    if (sel_item) {
                        Rect b = sel_item->get_bounds();
                        if (b.width > 0 && b.height > 0) {
                            ax = b.x + b.width / 2;
                            ay = b.y + b.height / 2;
                        }
                    }
                    open_context_menu(static_cast<size_t>(sel_idx), ax, ay);
                    return true;
                }
            }

            // When search is capturing input, navigate search results with Down/Up/Page/Ctrl+N/Ctrl+P
            if (m_search && m_search->captures_text_input()) {
                auto forward_nav = [this](const KeyPressEvent& nav_ev) -> bool {
                    return m_is_list_view ? (m_list && m_list->on_key(nav_ev)) : (m_grid && m_grid->on_key(nav_ev));
                };
                if (event.keysym == XKB_KEY_Down || event.keysym == XKB_KEY_KP_Down ||
                    event.keysym == XKB_KEY_Up || event.keysym == XKB_KEY_KP_Up ||
                    event.keysym == XKB_KEY_Page_Down || event.keysym == XKB_KEY_Page_Up) {
                    return forward_nav(event);
                }
                if (!m_is_list_view && m_search->get_query().empty() &&
                    (event.keysym == XKB_KEY_Left || event.keysym == XKB_KEY_KP_Left ||
                     event.keysym == XKB_KEY_Right || event.keysym == XKB_KEY_KP_Right)) {
                    return forward_nav(event);
                }
                if (event.has_ctrl() && (event.keysym == XKB_KEY_n || event.keysym == XKB_KEY_N)) {
                    KeyPressEvent down_ev = event;
                    down_ev.keysym = XKB_KEY_Down;
                    down_ev.modifiers = 0;
                    return forward_nav(down_ev);
                }
                if (event.has_ctrl() && (event.keysym == XKB_KEY_p || event.keysym == XKB_KEY_P)) {
                    KeyPressEvent up_ev = event;
                    up_ev.keysym = XKB_KEY_Up;
                    up_ev.modifiers = 0;
                    return forward_nav(up_ev);
                }
            }

            if (event.has_ctrl() && !event.has_alt()) {
                if (event.keysym == XKB_KEY_1) {
                    set_view_mode(false);
                    return true;
                }
                if (event.keysym == XKB_KEY_2) {
                    set_view_mode(true);
                    return true;
                }
            }

            if (m_config.allow_mode_switch && m_config.modes.size() > 1) {
                if (event.has_alt()) {
                    if (event.keysym == XKB_KEY_Tab || event.keysym == XKB_KEY_ISO_Left_Tab) {
                        if (event.has_shift()) {
                            switch_mode((m_active_mode_index + m_config.modes.size() - 1) % m_config.modes.size());
                        } else {
                            switch_mode((m_active_mode_index + 1) % m_config.modes.size());
                        }
                        return true;
                    }
                    if (event.keysym == XKB_KEY_Right || event.keysym == XKB_KEY_KP_Right) {
                        switch_mode((m_active_mode_index + 1) % m_config.modes.size());
                        return true;
                    }
                    if (event.keysym == XKB_KEY_Left || event.keysym == XKB_KEY_KP_Left) {
                        switch_mode((m_active_mode_index + m_config.modes.size() - 1) % m_config.modes.size());
                        return true;
                    }
                    if (event.keysym >= XKB_KEY_1 && event.keysym < XKB_KEY_1 + static_cast<uint32_t>(m_config.modes.size())) {
                        switch_mode(event.keysym - XKB_KEY_1);
                        return true;
                    }
                }
            }
            return false;
        })
        ->build();

    if (!m_window) return false;

    // Populate initial mode items now that Frame 0 surface has been committed
    switch_mode(m_active_mode_index);

    return true;
}

void LauncherWindow::switch_mode(size_t mode_index) {
    if (mode_index >= m_config.modes.size()) return;
    m_active_mode_index = mode_index;
    const auto& mode = m_config.modes[mode_index];

    if (mode.type == ModeType::Script) {
        m_script_provider = std::make_unique<ScriptProvider>(mode.script_path);
    } else {
        m_script_provider.reset();
    }

    m_search->set_title(mode.display_label);
    m_search->set_hint(mode.hint);
    if (m_search->is_focusable()) {
        m_search->set_focused(true);
    } else {
        m_search->set_focused(false);
    }

    refresh_current_mode();
}

void LauncherWindow::refresh_current_mode() {
    std::string query = m_search ? m_search->get_query() : "";
    const auto& mode = m_config.modes[m_active_mode_index];

    int desired_selected_idx = 0;

    switch (mode.type) {
        case ModeType::App: {
            m_current_items = m_app_provider.get_items(query);
            break;
        }
        case ModeType::Window: {
            m_current_items = m_window_provider.get_items(query);
            break;
        }
        case ModeType::Workspace: {
            int active_idx = -1;
            m_current_items = m_workspace_provider.get_items(query, &active_idx);
            if (active_idx >= 0 && query.empty()) {
                desired_selected_idx = active_idx;
            }
            break;
        }
        case ModeType::Run: {
            m_current_items = m_run_provider.get_items(query);
            break;
        }
        case ModeType::Script: {
            if (m_script_provider) {
                m_current_items = m_script_provider->query(query);
            } else {
                m_current_items.clear();
            }
            break;
        }
        case ModeType::Dmenu: {
            m_current_items = m_dmenu_provider.query(query);
            break;
        }
        case ModeType::Search: {
            if (m_search_aggregator) {
                m_current_items = m_search_aggregator->query(query);
            }
            break;
        }
    }

    if (!m_config.show_subtitles) {
        for (auto& item : m_current_items) {
            item.subtitle.clear();
        }
    }

    // 1. Populate GridView
    m_grid_view_cache.clear();
    m_grid_view_cache.assign(m_current_items.size(), nullptr);

    size_t prewarm_count = std::min<size_t>(m_current_items.size(), 12);
    for (size_t i = 0; i < prewarm_count; ++i) {
        m_grid_view_cache[i] = create_grid_item_view(i);
    }

    m_grid->set_item_provider(m_current_items.size(), [this](size_t index) -> std::shared_ptr<View> {
        if (index >= m_current_items.size()) return nullptr;
        if (index >= m_grid_view_cache.size()) {
            m_grid_view_cache.resize(m_current_items.size(), nullptr);
        }
        if (!m_grid_view_cache[index]) {
            m_grid_view_cache[index] = create_grid_item_view(index);
        }
        return m_grid_view_cache[index];
    });

    if (m_current_items.empty()) {
        m_grid->set_selected_index(-1);
    } else {
        m_grid->set_selected_index(desired_selected_idx);
    }

    // 2. Populate ListView
    m_list->clear_items();
    for (size_t i = 0; i < m_current_items.size(); ++i) {
        m_list->add_item(create_list_item_view(i));
    }

    if (m_current_items.empty()) {
        m_list->set_selected_index(-1);
    } else {
        m_list->set_selected_index(desired_selected_idx);
    }

    if (m_window) {
        m_window->schedule_redraw();
    }
}

void LauncherWindow::activate_item(const LauncherItem& data) {
    if (data.non_selectable) return;

    const auto& mode = m_config.modes[m_active_mode_index];

    switch (mode.type) {
        case ModeType::App:
            m_app_provider.launch(data);
            break;
        case ModeType::Window:
            m_window_provider.activate(data);
            break;
        case ModeType::Workspace:
            m_workspace_provider.activate(data);
            break;
        case ModeType::Run:
            m_run_provider.launch(data);
            break;
        case ModeType::Script:
            if (m_script_provider) {
                m_script_provider->activate(data);
            }
            break;
        case ModeType::Dmenu:
            m_dmenu_provider.activate(data);
            break;
        case ModeType::Search:
            if (m_search_aggregator) {
                m_search_aggregator->activate(data);
            }
            break;
    }
}

void LauncherWindow::handle_item_click(size_t index, std::shared_ptr<View>) {
    if (index >= m_current_items.size()) return;
    const auto& data = m_current_items[index];
    if (data.non_selectable) return;

    activate_item(data);
    m_engine->quit();
}

void LauncherWindow::open_context_menu(size_t index, int x, int y) {
    if (!m_context_menu || index >= m_current_items.size()) return;
    const LauncherItem item = m_current_items[index];
    if (item.non_selectable) return;

    const auto& mode = m_config.modes[m_active_mode_index];
    auto primary_cb = [this, item]() {
        activate_item(item);
    };
    auto actions = ContextActionResolver::build_actions(
        mode.type, item, m_config, primary_cb
    );
    if (actions.empty()) return;

    if (m_search) {
        m_search->set_focused(false);
    }
    if (m_window) {
        m_window->set_focused_view(m_context_menu.get());
    }

    m_context_menu->open(
        item.title,
        std::move(actions),
        x,
        y,
        [this, item, mode_type = mode.type](const ContextAction& act) {
            auto res = ContextActionResolver::execute(act, item, m_config);
            if (!res.keep_open) {
                m_engine->quit();
                return;
            }
            if (res.refresh) {
                if (mode_type == ModeType::Script && m_script_provider) {
                    m_script_provider->refresh();
                }
                refresh_current_mode();
            }
            if (m_search && m_search->is_focusable()) {
                m_search->set_focused(true);
                if (m_window) m_window->set_focused_view(m_search.get());
            }
        }
    );
    if (m_window) {
        m_window->schedule_redraw();
    }
}

void LauncherWindow::sync_theme() {
    auto config = Config::get();
    if (m_root_card) {
        m_root_card->set_card_background_color(config->colors.background);
        m_root_card->set_stroke(config->metrics.border_width, config->colors.outline);
        m_root_card->set_radius(config->metrics.corner_radius);
    }
    if (m_list) {
        m_list->set_item_corner_radius(config->metrics.corner_radius);
    }
    if (m_mode_cycle_btn) {
        m_mode_cycle_btn->set_corner_radius(config->metrics.corner_radius);
        m_mode_cycle_btn->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_mode_cycle_btn->set_hover_color(config->colors.surface_variant.with_alpha(0.70f));
    }
    if (m_view_toggle_btn) {
        m_view_toggle_btn->set_corner_radius(config->metrics.corner_radius);
        m_view_toggle_btn->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_view_toggle_btn->set_hover_color(config->colors.surface_variant.with_alpha(0.70f));
    }
    refresh_current_mode();
}

void LauncherWindow::handle_submit(const std::string& query) {
    const auto& mode = m_config.modes[m_active_mode_index];

    int sel_idx = m_is_list_view ? (m_list ? m_list->get_selected_index() : -1)
                                  : (m_grid ? m_grid->get_selected_index() : -1);
    std::shared_ptr<View> sel_item = m_is_list_view ? (m_list ? m_list->get_selected_item() : nullptr)
                                                    : (m_grid ? m_grid->get_selected_item() : nullptr);

    if (mode.type == ModeType::Run && !query.empty()) {
        // Launch the highlighted item when the user entered a single-token match; run raw for commands with args.
        if (query.find(' ') == std::string::npos && sel_item && sel_idx >= 0 &&
            sel_idx < static_cast<int>(m_current_items.size())) {
            handle_item_click(static_cast<size_t>(sel_idx), sel_item);
            return;
        }
        m_run_provider.launch_raw(query);
        m_engine->quit();
        return;
    }

    if (mode.type == ModeType::Dmenu) {
        if (sel_item && sel_idx >= 0) {
            handle_item_click(static_cast<size_t>(sel_idx), sel_item);
        } else if (!query.empty()) {
            m_dmenu_provider.submit(query);
            m_engine->quit();
        }
        return;
    }

    if (mode.type == ModeType::Search) {
        if (sel_item && sel_idx >= 0) {
            handle_item_click(static_cast<size_t>(sel_idx), sel_item);
        } else if (m_search_aggregator && !m_current_items.empty()) {
            m_search_aggregator->activate(m_current_items[0]);
            m_engine->quit();
        }
        return;
    }

    if (sel_item && sel_idx >= 0) {
        handle_item_click(static_cast<size_t>(sel_idx), sel_item);
    }
}

void LauncherWindow::apply_view_mode() {
    if (!m_grid || !m_list) return;

    if (m_is_list_view) {
        m_grid->set_visibility(Visibility::Gone);
        m_list->set_visibility(Visibility::Visible);
        int sel = m_grid->get_selected_index();
        if (sel >= 0 && sel < static_cast<int>(m_current_items.size())) {
            m_list->set_selected_index(sel);
        }
    } else {
        m_list->set_visibility(Visibility::Gone);
        m_grid->set_visibility(Visibility::Visible);
        int sel = m_list->get_selected_index();
        if (sel >= 0 && sel < static_cast<int>(m_current_items.size())) {
            m_grid->set_selected_index(sel);
        }
    }

    if (m_view_toggle_btn) {
        m_view_toggle_btn->set_icon(m_is_list_view ? "view-grid" : "view-list");
    }

    if (m_window) {
        if (!m_search || !m_search->has_focus()) {
            m_window->set_focused_view(m_is_list_view ? static_cast<View*>(m_list.get()) : static_cast<View*>(m_grid.get()));
        }
        m_window->schedule_redraw();
    }
}

void LauncherWindow::set_view_mode(bool is_list_view) {
    if (m_is_list_view == is_list_view) return;
    m_is_list_view = is_list_view;
    apply_view_mode();
}

void LauncherWindow::toggle_view_mode() {
    set_view_mode(!m_is_list_view);
}

std::shared_ptr<View> LauncherWindow::create_grid_item_view(size_t index) const {
    if (index >= m_current_items.size()) return nullptr;
    return std::make_shared<LauncherGridItemView>(m_current_items[index]);
}

std::shared_ptr<View> LauncherWindow::create_list_item_view(size_t index) const {
    if (index >= m_current_items.size()) return nullptr;
    const auto& item = m_current_items[index];

    std::string icon_src = item.icon_path.empty() ? item.icon_name : item.icon_path;
    auto builder = ListItemViewBuilder::create()
        ->title(item.title)
        ->subtitle(item.subtitle)
        ->trailingText(item.badge)
        ->iconSource(icon_src)
        ->iconSize(28)
        ->isImage(item.is_image);
    if (!item.badge.empty()) {
        builder->highlightTrailing(true);
    }
    if (item.is_image) {
        builder->qualityMode(ImageQuality::ThumbnailFast);
    }
    if (item.is_active || item.subtitle.find("Active") != std::string::npos) {
        builder->highlightSubtitle(true);
    }
    return builder->build();
}

} // namespace miqu
