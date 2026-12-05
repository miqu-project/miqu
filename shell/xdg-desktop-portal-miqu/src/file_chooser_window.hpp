#pragma once

#include "portal_types.hpp"
#include "explorer_view.hpp"

#include <miqutoolkit/miqutoolkit.hpp>

#include <filesystem>
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace miqu {
class HoverCardView;
}

namespace miqu_portal {

class CommandIconView;
class PreviewToggleIconView;

class FileChooserWindow {
public:
    using ResultCallback = std::function<void(FileChooserResult)>;

    FileChooserWindow(const FileChooserRequest& req, ResultCallback on_result);
    ~FileChooserWindow();

    void show();
    void close_from_portal();

private:
    void build_ui();
    void sync_header_and_ribbon();
    void update_status_and_buttons();
    void show_view_menu();
    void show_sort_menu();
    void on_accept_clicked();
    void on_cancel_clicked();
    void finish_with_result(FileChooserResult result);

    bool matches_active_filter(const std::string& filename) const;
    static std::string path_to_file_uri(const std::filesystem::path& p);

    FileChooserRequest m_req;
    ResultCallback m_on_result;
    bool m_finished = false;
    bool m_confirm_overwrite = false;
    int m_active_filter_idx = -1;

    std::filesystem::path m_initial_dir;

    std::shared_ptr<miqu::Window> m_window;
    std::shared_ptr<miqu::ExplorerView> m_explorer;

    // 1. Top Header Bar (miqufiles style)
    std::shared_ptr<miqu::LinearLayout> m_top_bar;
    std::shared_ptr<miqu::CardView> m_app_logo_box;
    std::shared_ptr<miqu::TextView> m_title_label;
    std::shared_ptr<miqu::ImageButton> m_close_btn;

    // 2. Navigation / Address Ribbon (miqufiles style)
    std::shared_ptr<miqu::LinearLayout> m_nav_ribbon;
    std::shared_ptr<miqu::HoverCardView> m_back_btn;
    std::shared_ptr<CommandIconView> m_back_icon;
    std::shared_ptr<miqu::HoverCardView> m_fwd_btn;
    std::shared_ptr<CommandIconView> m_fwd_icon;
    std::shared_ptr<miqu::HoverCardView> m_up_btn;
    std::shared_ptr<CommandIconView> m_up_icon;
    std::shared_ptr<miqu::EditText> m_path_edit;
    std::shared_ptr<miqu::SearchView> m_search_view;

    // 3. Command / View Ribbon (miqufiles style)
    std::shared_ptr<miqu::LinearLayout> m_action_ribbon;
    std::shared_ptr<miqu::HoverCardView> m_new_btn;
    std::shared_ptr<CommandIconView> m_new_icon;
    std::shared_ptr<miqu::TextView> m_new_lbl;
    std::shared_ptr<CommandIconView> m_new_chev;

    std::shared_ptr<miqu::HoverCardView> m_cut_btn;
    std::shared_ptr<CommandIconView> m_cut_icon;
    std::shared_ptr<miqu::HoverCardView> m_copy_btn;
    std::shared_ptr<CommandIconView> m_copy_icon;
    std::shared_ptr<miqu::HoverCardView> m_paste_btn;
    std::shared_ptr<CommandIconView> m_paste_icon;
    std::shared_ptr<miqu::HoverCardView> m_rename_btn;
    std::shared_ptr<CommandIconView> m_rename_icon;
    std::shared_ptr<miqu::HoverCardView> m_trash_btn;
    std::shared_ptr<CommandIconView> m_trash_icon;

    std::shared_ptr<miqu::HoverCardView> m_refresh_btn;
    std::shared_ptr<CommandIconView> m_refresh_icon;
    std::shared_ptr<miqu::HoverCardView> m_select_all_btn;
    std::shared_ptr<CommandIconView> m_select_all_icon;

    std::shared_ptr<miqu::HoverCardView> m_sort_btn;
    std::shared_ptr<CommandIconView> m_sort_icon;
    std::shared_ptr<miqu::TextView> m_sort_lbl;
    std::shared_ptr<CommandIconView> m_sort_chev;

    std::shared_ptr<miqu::HoverCardView> m_view_mode_btn;
    std::shared_ptr<CommandIconView> m_view_mode_icon;
    std::shared_ptr<miqu::TextView> m_view_mode_lbl;
    std::shared_ptr<CommandIconView> m_view_mode_chev;

    std::shared_ptr<miqu::HoverCardView> m_preview_btn;
    std::shared_ptr<PreviewToggleIconView> m_preview_icon;
    std::shared_ptr<miqu::TextView> m_preview_label;

    std::shared_ptr<miqu::PopupMenu> m_popup_menu;

    // 4. Portal Save / Footer controls
    std::shared_ptr<miqu::EditText> m_filename_edit;
    std::shared_ptr<miqu::Button> m_filter_btn;
    std::shared_ptr<miqu::Button> m_accept_btn;
    std::shared_ptr<miqu::TextView> m_status_label;
};

} // namespace miqu_portal
