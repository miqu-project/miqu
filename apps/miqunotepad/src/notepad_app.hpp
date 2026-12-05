#pragma once

#include <miqutoolkit/miqutoolkit.hpp>
#include "markdown_view.hpp"
#include <atomic>
#include <string>
#include <memory>
#include <vector>

namespace miqu {

enum class PromptMode {
    None,
    Open,
    SaveAs
};

struct NotepadConfig {
    int window_width = 920;
    int window_height = 640;
    std::string font_family = "Monospace";
    int font_size = 12;
    bool show_status_bar = true;
    bool word_wrap = true;
    bool show_line_numbers = false;
};

class NotepadApp {
public:
    explicit NotepadApp(std::shared_ptr<AppEngine> engine, const std::string& initial_file = "");
    ~NotepadApp() { if (m_alive) *m_alive = false; }

    bool init();
    void sync_theme();
    bool handle_key_press(const KeyPressEvent& event);

    std::shared_ptr<Window> get_window() const { return m_window; }

    void new_document();
    void request_quit();
    void confirm_discard_then(std::function<void()> next_action);
    void show_open_prompt();
    void show_save_prompt();
    void open_with_portal();
    void save_with_portal();
    bool open_file(const std::string& path);
    bool save_file(const std::string& path = "");
    void hide_prompt();
    void toggle_word_wrap();
    void toggle_line_numbers();
    void toggle_reading_mode();
    void set_reading_mode(bool enabled);

private:
    void setup_ui();
    void load_config_options(const std::string& conf_path);
    bool is_markdown_file(const std::string& path) const;
    void update_title_and_stats();
    void update_toggle_buttons();
    void update_status(const std::string& msg);
    void handle_prompt_submit();
    void show_editor_context_menu(int lx, int ly);

    std::shared_ptr<AppEngine> m_engine;
    std::shared_ptr<Window> m_window;
    std::string m_initial_file_path;
    std::string m_current_file_path;
    bool m_is_modified = false;
    bool m_reading_mode = false;
    NotepadConfig m_app_config;

    PromptMode m_prompt_mode = PromptMode::None;
    bool m_portal_picker_active = false;

    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<LinearLayout> m_top_bar;
    std::shared_ptr<ImageView> m_app_icon;
    std::shared_ptr<CardView> m_app_logo_box;
    std::shared_ptr<TextView> m_title_label;
    std::shared_ptr<TextView> m_subtitle_label;
    std::shared_ptr<ImageButton> m_close_btn;
    std::shared_ptr<DividerView> m_top_divider;

    std::shared_ptr<LinearLayout> m_action_bar;
    std::shared_ptr<ImageButton> m_new_btn;
    std::shared_ptr<ImageButton> m_open_btn;
    std::shared_ptr<ImageButton> m_save_btn;
    std::shared_ptr<ImageButton> m_save_as_btn;
    std::shared_ptr<ImageButton> m_open_with_btn;
    std::shared_ptr<DividerView> m_action_sep;
    std::shared_ptr<ImageButton> m_undo_btn;
    std::shared_ptr<ImageButton> m_redo_btn;
    std::shared_ptr<DividerView> m_edit_sep;
    std::shared_ptr<ImageButton> m_cut_btn;
    std::shared_ptr<ImageButton> m_copy_btn;
    std::shared_ptr<ImageButton> m_paste_btn;
    std::shared_ptr<ImageButton> m_select_all_btn;
    std::shared_ptr<DividerView> m_view_sep;
    std::shared_ptr<ImageButton> m_wrap_btn;
    std::shared_ptr<ImageButton> m_line_num_btn;
    std::shared_ptr<ImageButton> m_read_mode_btn;
    std::shared_ptr<DividerView> m_action_divider;
    std::shared_ptr<PopupMenu> m_open_with_menu;
    std::shared_ptr<PopupMenu> m_context_menu;
    std::shared_ptr<PopupWindow> m_confirm_popup;

    // Quick file open/save action bar
    std::shared_ptr<LinearLayout> m_prompt_bar;
    std::shared_ptr<TextView> m_prompt_label;
    std::shared_ptr<EditText> m_prompt_input;
    std::shared_ptr<Button> m_prompt_confirm_btn;
    std::shared_ptr<Button> m_prompt_cancel_btn;

    // Editor & scroll view
    std::shared_ptr<ScrollView> m_scroll_view;
    std::shared_ptr<EditText> m_editor;
    std::shared_ptr<MarkdownView> m_reader_view;

    // Status bar
    std::shared_ptr<DividerView> m_status_divider;
    std::shared_ptr<LinearLayout> m_status_bar;
    std::shared_ptr<TextView> m_status_msg;
    std::shared_ptr<TextView> m_stats_label;
    std::shared_ptr<std::atomic<bool>> m_alive = std::make_shared<std::atomic<bool>>(true);
};

} // namespace miqu
