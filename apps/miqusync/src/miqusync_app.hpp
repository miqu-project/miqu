#pragma once

#include "sync_ipc_client.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <atomic>
#include <map>
#include <memory>
#include <string>
#include <vector>

namespace miqu {

enum class ActivityKind {
    System,
    Sent,
    Received
};

enum class ActivityScope {
    None,
    Public,
    Private,
    Multi,
    Trusted
};

struct MiquSyncConfig {
    int window_width = 1000;
    int window_height = 680;
};

class MiquSyncApp {
public:
    explicit MiquSyncApp(std::shared_ptr<AppEngine> engine);
    ~MiquSyncApp();

    bool init();
    void sync_theme();

private:
    void load_config_options(const std::string& conf_path);
    void setup_ui();
    void connect_daemon();
    void relayout_and_redraw();
    void refresh_peers_ui();
    void select_all_nearby();
    void select_trusted_peer(int index);
    void select_nearby_peer(int index);
    void set_status_notice(const std::string& msg, bool is_error = false);
    void append_activity_from_ipc(const miqusync::IpcActivity& a);
    void append_activity(const std::string& title, const std::string& subtitle,
                         ActivityKind kind = ActivityKind::System,
                         ActivityScope scope = ActivityScope::None,
                         const std::string& attachment_name = "",
                         const std::string& attachment_meta = "",
                         const std::string& device_sub = "");
    void send_chat_message();
    void pick_and_send_file();
    void pair_selected_peer();
    void unpair_selected_peer();
    void ensure_remote_apps_loaded(const miqusync::PeerInfo& peer);
    void launch_remote_app_from_chat(const miqusync::PeerInfo& peer, const miqusync::RemoteAppInfo& app);
    void update_inline_picker();
    void on_picker_item_clicked(size_t index);
    bool execute_slash_command(const std::string& raw);
    const miqusync::PeerInfo* find_peer_by_alias_prefix(const std::string& after_at) const;
    const miqusync::PeerInfo* get_selected_peer() const;
    bool resolve_target_from_input(const std::string& input, bool& out_is_public,
                                   std::vector<miqusync::PeerInfo>& out_peers, std::string& out_clean_text) const;
    void update_target_ui();
    void update_empty_state();
    void update_visibility_button();

    std::shared_ptr<AppEngine> m_engine;
    std::shared_ptr<Window> m_window;
    MiquSyncConfig m_app_config;
    miqusync::SyncIpcClient m_ipc;
    std::shared_ptr<std::atomic<bool>> m_alive;

    std::string m_device_name;
    std::string m_identity_fp;
    int m_trusted_port = 53320;
    bool m_discoverable = true;
    bool m_auto_clipboard = true;
    bool m_suppress_switch_cb = false;
    bool m_window_focused = false;

    std::vector<miqusync::PeerInfo> m_trusted_peers;
    std::vector<miqusync::PeerInfo> m_nearby_peers;
    std::vector<miqusync::PeerInfo> m_peers;
    std::string m_selected_session_id;
    bool m_target_public = true;
    bool m_is_pairing = false;
    bool m_has_chat_entries = false;
    std::string m_last_pair_error;
    uint64_t m_active_pair_req_id = 0;
    uint64_t m_active_file_req_id = 0;

    enum class PickerKind {
        Mention,
        Command,
        RemoteApp
    };
    struct PickerItem {
        PickerKind kind = PickerKind::Mention;
        bool is_public = true;
        std::string label;
        std::string token;
        miqusync::PeerInfo peer;
        miqusync::RemoteAppInfo remote_app;
    };
    std::vector<PickerItem> m_picker_items;
    std::string m_pending_attachment_path;
    std::map<std::string, std::vector<miqusync::RemoteAppInfo>> m_remote_apps_cache;
    std::string m_fetching_session_id;

    // UI Views
    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<AppHeaderBar> m_header_bar;
    std::shared_ptr<Button> m_visibility_btn;
    std::shared_ptr<DividerView> m_top_divider;

    std::shared_ptr<LinearLayout> m_body_row;
    std::shared_ptr<LinearLayout> m_sidebar;
    std::shared_ptr<TextView> m_trusted_title;
    std::shared_ptr<ListView> m_trusted_list;
    std::shared_ptr<TextView> m_trusted_empty;
    std::shared_ptr<DividerView> m_sidebar_divider;
    std::shared_ptr<TextView> m_nearby_title;
    std::shared_ptr<Button> m_all_nearby_btn;
    std::shared_ptr<ListView> m_nearby_list;
    std::shared_ptr<TextView> m_nearby_empty;
    std::shared_ptr<DividerView> m_sidebar_bottom_divider;
    std::shared_ptr<TextView> m_auto_clip_label;
    std::shared_ptr<Switch> m_auto_clip_switch;
    std::shared_ptr<TextView> m_device_id_label;
    std::shared_ptr<DividerView> m_pane_divider;

    std::shared_ptr<LinearLayout> m_main_pane;
    std::shared_ptr<LinearLayout> m_transfer_page;

    std::shared_ptr<LinearLayout> m_target_card;
    std::shared_ptr<TextView> m_target_title;
    std::shared_ptr<TextView> m_target_subtitle;
    std::shared_ptr<Button> m_pair_action_btn;
    std::shared_ptr<Button> m_launch_action_btn;
    std::shared_ptr<Button> m_unpair_action_btn;

    std::shared_ptr<LinearLayout> m_notice_bar;
    std::shared_ptr<TextView> m_notice_text;
    std::shared_ptr<Button> m_notice_close_btn;

    std::shared_ptr<ProgressBar> m_progress_bar;
    std::shared_ptr<TextView> m_transfer_status;

    std::shared_ptr<LinearLayout> m_empty_card;
    std::shared_ptr<TextView> m_empty_title;
    std::shared_ptr<TextView> m_empty_body;

    std::shared_ptr<ListView> m_activity_list;
    std::shared_ptr<ListView> m_mention_list;

    std::shared_ptr<LinearLayout> m_pair_banner;
    std::shared_ptr<TextView> m_pair_title;
    std::shared_ptr<TextView> m_pair_code;
    std::shared_ptr<TextView> m_pair_desc;
    std::shared_ptr<Button> m_pair_accept_btn;
    std::shared_ptr<Button> m_pair_cancel_btn;

    std::shared_ptr<LinearLayout> m_file_banner;
    std::shared_ptr<TextView> m_file_title;
    std::shared_ptr<TextView> m_file_desc;
    std::shared_ptr<Button> m_file_accept_btn;
    std::shared_ptr<Button> m_file_decline_btn;

    std::shared_ptr<LinearLayout> m_attachment_row;
    std::shared_ptr<TextView> m_attachment_label;
    std::shared_ptr<Button> m_attachment_clear_btn;

    std::shared_ptr<LinearLayout> m_compose_row;
    std::shared_ptr<Button> m_attach_btn;
    std::shared_ptr<Button> m_commands_btn;
    std::shared_ptr<EditText> m_msg_input;
    std::shared_ptr<Button> m_msg_send_btn;
};

} // namespace miqu
