#pragma once

#include "ai_client.hpp"
#include "single_instance.hpp"
#include "thalamus_config.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <atomic>
#include <memory>
#include <string>
#include <thread>
#include <vector>

namespace miquthalamus {

struct BubbleView {
    std::string role;
    std::shared_ptr<miqu::CardView> card;
    std::shared_ptr<miqu::TextView> role_label;
    std::shared_ptr<miqu::TextView> body_label;
};

class ThalamusApp {
public:
    ThalamusApp(std::shared_ptr<miqu::AppEngine> engine,
                std::string initial_query = "",
                bool initial_ocr = false,
                bool initial_settings = false);
    ~ThalamusApp();

    bool init();
    void sync_theme();
    void handle_ipc_command(const std::string& cmd);
    void submit_query(const std::string& raw_query);
    void trigger_ocr();
    void clear_chat();
    void toggle_settings(bool force_show = false);
    void open_settings();
    void close_settings();

private:
    void setup_ui();
    void build_chat_page();
    void build_settings_page();
    void update_header_for_page(const std::string& tag, bool can_go_back);
    void populate_settings_fields();
    void save_settings_from_fields();
    bool is_settings_open() const;
    void append_bubble(const std::string& role, const std::string& text,
                       std::shared_ptr<miqu::TextView>* out_body = nullptr,
                       std::shared_ptr<miqu::TextView>* out_role = nullptr,
                       std::shared_ptr<miqu::CardView>* out_card = nullptr);
    void update_status(const std::string& msg);
    void set_streaming(bool streaming);
    void cancel_active_stream();
    bool handle_key_press(const miqu::KeyPressEvent& ev);

    std::shared_ptr<miqu::AppEngine> m_engine;
    std::shared_ptr<miqu::Window> m_window;
    ThalamusConfig m_cfg;
    SingleInstance m_ipc;

    std::string m_initial_query;
    bool m_initial_ocr = false;
    bool m_initial_settings = false;

    std::vector<ChatMessage> m_history;
    std::vector<BubbleView> m_bubbles;

    std::atomic<bool> m_streaming{false};
    std::atomic<bool> m_cancel_flag{false};
    std::thread m_worker;
    std::shared_ptr<std::atomic<bool>> m_alive = std::make_shared<std::atomic<bool>>(true);

    std::shared_ptr<miqu::LinearLayout> m_root;
    std::shared_ptr<miqu::AppHeaderBar> m_header;
    std::shared_ptr<miqu::Button> m_clear_btn;
    std::shared_ptr<miqu::Button> m_ocr_btn;
    std::shared_ptr<miqu::Button> m_settings_btn;
    std::shared_ptr<miqu::DividerView> m_top_divider;
    std::shared_ptr<miqu::NavigationView> m_nav_view;

    // Chat page
    std::shared_ptr<miqu::LinearLayout> m_chat_page;
    std::shared_ptr<miqu::ScrollView> m_scroll;
    std::shared_ptr<miqu::LinearLayout> m_messages_col;
    std::shared_ptr<miqu::LinearLayout> m_chip_row;
    std::shared_ptr<miqu::DividerView> m_bottom_divider;
    std::shared_ptr<miqu::EditText> m_input;
    std::shared_ptr<miqu::Button> m_send_btn;

    // Settings page (pushed onto NavigationView)
    std::shared_ptr<miqu::ScrollView> m_settings_page;
    std::shared_ptr<miqu::EditText> m_endpoint_input;
    std::shared_ptr<miqu::EditText> m_model_input;
    std::shared_ptr<miqu::Spinner> m_model_preset_spinner;
    std::shared_ptr<miqu::EditText> m_apikey_input;
    std::shared_ptr<miqu::TextArea> m_system_input;
    std::shared_ptr<miqu::EditText> m_max_history_input;
    std::shared_ptr<miqu::EditText> m_translate_input;
    std::shared_ptr<miqu::Spinner> m_translate_preset_spinner;
    std::shared_ptr<miqu::EditText> m_ocr_lang_input;
    std::shared_ptr<miqu::Spinner> m_ocr_preset_spinner;
    std::shared_ptr<miqu::EditText> m_search_url_input;
    std::shared_ptr<miqu::Switch> m_voice_switch;
    std::shared_ptr<miqu::EditText> m_lat_input;
    std::shared_ptr<miqu::EditText> m_lon_input;
    std::shared_ptr<miqu::Button> m_cancel_settings_btn;
    std::shared_ptr<miqu::Button> m_save_settings_btn;

    std::vector<std::shared_ptr<miqu::CardView>> m_settings_cards;
    std::vector<std::shared_ptr<miqu::EditText>> m_settings_inputs;
    std::vector<std::shared_ptr<miqu::Spinner>> m_settings_spinners;
    std::vector<std::shared_ptr<miqu::TextView>> m_settings_field_labels;
    std::vector<std::shared_ptr<miqu::DividerView>> m_settings_dividers;

    std::shared_ptr<miqu::TextView> m_status_label;
};

} // namespace miquthalamus
