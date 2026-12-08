#pragma once

#include "explorer_view.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <memory>
#include <string>

namespace miqu {

class HoverCardView;
class CommandIconView;
class PreviewToggleIconView;
class ActionRibbonLayout;

class FilesApp {
public:
    explicit FilesApp(std::shared_ptr<AppEngine> engine, const std::string& start_path = "");
    ~FilesApp() = default;

    bool init();
    void sync_theme();
    bool handle_key_press(const KeyPressEvent& event);

    std::shared_ptr<Window> get_window() const { return m_window; }

private:
    void setup_ui();
    void update_header();
    void update_search_ui();
    void set_search_scope(SearchScope scope);
    void focus_middle_canvas();
    void update_nav_buttons_ui();
    void update_command_bar_ui();
    void update_view_mode_buttons_ui();
    void update_preview_btn_ui();
    void toggle_show_hidden();
    void toggle_preview_pane();
    void show_sort_menu(const std::shared_ptr<View>& anchor = nullptr);
    void show_view_menu(const std::shared_ptr<View>& anchor = nullptr);
    void show_more_menu();

    std::shared_ptr<AppEngine> m_engine;
    std::string m_start_path;
    std::shared_ptr<Window> m_window;

    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<AppHeaderBar> m_header_bar;
    std::shared_ptr<DividerView> m_top_divider;
    std::shared_ptr<LinearLayout> m_nav_ribbon;
    std::shared_ptr<DividerView> m_nav_divider;
    std::shared_ptr<ActionRibbonLayout> m_action_ribbon;
    std::shared_ptr<DividerView> m_action_divider;
    std::shared_ptr<DividerView> m_cmd_sep1;
    std::shared_ptr<DividerView> m_cmd_sep2;
    std::shared_ptr<DividerView> m_item_sep;

    std::shared_ptr<HoverCardView> m_back_btn;
    std::shared_ptr<CommandIconView> m_back_icon;
    std::shared_ptr<HoverCardView> m_forward_btn;
    std::shared_ptr<CommandIconView> m_forward_icon;
    std::shared_ptr<HoverCardView> m_up_btn;
    std::shared_ptr<CommandIconView> m_up_icon;

    std::shared_ptr<EditText> m_addr_edit;
    std::shared_ptr<HoverCardView> m_search_global_toggle;
    std::shared_ptr<Switch> m_search_global_switch;
    std::shared_ptr<TextView> m_search_global_lbl;
    std::shared_ptr<SearchView> m_search_view;

    std::shared_ptr<HoverCardView> m_new_btn;
    std::shared_ptr<CommandIconView> m_new_icon;
    std::shared_ptr<TextView> m_new_lbl;
    std::shared_ptr<CommandIconView> m_new_chev;

    std::shared_ptr<HoverCardView> m_cut_btn;
    std::shared_ptr<CommandIconView> m_cut_icon;
    std::shared_ptr<HoverCardView> m_copy_btn;
    std::shared_ptr<CommandIconView> m_copy_icon;
    std::shared_ptr<HoverCardView> m_paste_btn;
    std::shared_ptr<CommandIconView> m_paste_icon;
    std::shared_ptr<HoverCardView> m_rename_btn;
    std::shared_ptr<CommandIconView> m_rename_icon;
    std::shared_ptr<HoverCardView> m_trash_btn;
    std::shared_ptr<CommandIconView> m_trash_icon;

    std::shared_ptr<HoverCardView> m_sort_btn;
    std::shared_ptr<CommandIconView> m_sort_icon;
    std::shared_ptr<TextView> m_sort_lbl;
    std::shared_ptr<CommandIconView> m_sort_chev;

    std::shared_ptr<HoverCardView> m_view_mode_btn;
    std::shared_ptr<CommandIconView> m_view_mode_icon;
    std::shared_ptr<TextView> m_view_mode_lbl;
    std::shared_ptr<CommandIconView> m_view_mode_chev;

    std::shared_ptr<HoverCardView> m_refresh_btn;
    std::shared_ptr<CommandIconView> m_refresh_icon;
    std::shared_ptr<HoverCardView> m_select_all_btn;
    std::shared_ptr<CommandIconView> m_select_all_icon;
    std::shared_ptr<HoverCardView> m_terminal_btn;
    std::shared_ptr<CommandIconView> m_terminal_icon;
    std::shared_ptr<HoverCardView> m_copy_path_btn;
    std::shared_ptr<CommandIconView> m_copy_path_icon;
    std::shared_ptr<HoverCardView> m_properties_btn;
    std::shared_ptr<CommandIconView> m_properties_icon;

    std::shared_ptr<HoverCardView> m_open_btn;
    std::shared_ptr<CommandIconView> m_open_icon;
    std::shared_ptr<HoverCardView> m_open_with_btn;
    std::shared_ptr<CommandIconView> m_open_with_icon;
    std::shared_ptr<HoverCardView> m_run_python_btn;
    std::shared_ptr<CommandIconView> m_run_python_icon;
    std::shared_ptr<HoverCardView> m_wallpaper_btn;
    std::shared_ptr<CommandIconView> m_wallpaper_icon;
    std::shared_ptr<HoverCardView> m_extract_btn;
    std::shared_ptr<CommandIconView> m_extract_icon;
    std::shared_ptr<HoverCardView> m_send_to_btn;
    std::shared_ptr<CommandIconView> m_send_to_icon;
    std::shared_ptr<HoverCardView> m_delete_perm_btn;
    std::shared_ptr<CommandIconView> m_delete_perm_icon;

    std::shared_ptr<HoverCardView> m_more_btn;
    std::shared_ptr<CommandIconView> m_more_icon;

    std::shared_ptr<HoverCardView> m_preview_btn;
    std::shared_ptr<PreviewToggleIconView> m_preview_icon;
    std::shared_ptr<TextView> m_preview_label;

    std::shared_ptr<PopupMenu> m_ribbon_menu;
    std::shared_ptr<ExplorerView> m_explorer_view;
};

} // namespace miqu
