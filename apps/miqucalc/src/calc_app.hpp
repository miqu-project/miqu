#pragma once

#include <miqutoolkit/miqutoolkit.hpp>
#include <memory>
#include <string>
#include <vector>

namespace miqu {

struct CalcConfig {
    int window_width = 360;
    int window_height = 540;
    bool scientific_mode = false;
};

struct HistoryEntry {
    std::string expression;
    std::string result;
};

class CalcApp {
public:
    explicit CalcApp(std::shared_ptr<AppEngine> engine);
    bool init();
    void sync_theme();

private:
    void load_config_options(const std::string& conf_path);
    void setup_ui();
    void rebuild_keypad();
    bool handle_key_press(const KeyPressEvent& ev);

    void append_token(const std::string& tok);
    void backspace();
    void clear_all();
    void toggle_sign();
    void evaluate_expression();
    void toggle_scientific();
    void toggle_history();
    void update_display(bool live_preview = true);
    void copy_result_to_clipboard();

    std::shared_ptr<AppEngine> m_engine;
    std::shared_ptr<Window> m_window;
    CalcConfig m_app_config;

    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<LinearLayout> m_header_bar;
    std::shared_ptr<TextView> m_title_label;
    std::shared_ptr<Button> m_sci_btn;
    std::shared_ptr<Button> m_hist_btn;
    std::shared_ptr<ImageButton> m_close_btn;

    std::shared_ptr<CardView> m_display_card;
    std::shared_ptr<TextView> m_expr_label;
    std::shared_ptr<TextView> m_result_label;

    std::shared_ptr<CardView> m_history_card;
    std::shared_ptr<ListView> m_history_list;
    std::shared_ptr<LinearLayout> m_sci_panel;
    std::shared_ptr<LinearLayout> m_keypad_panel;

    std::string m_expression;
    std::string m_result_text = "0";
    double m_last_ans = 0.0;
    bool m_just_evaluated = false;
    bool m_show_history = false;
    std::vector<HistoryEntry> m_history;
};

} // namespace miqu
