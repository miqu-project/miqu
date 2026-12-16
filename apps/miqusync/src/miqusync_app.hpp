#pragma once

#include "sync_protocol.hpp"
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
    Multi
};

struct MiquSyncConfig {
    int window_width = 960;
    int window_height = 640;
    int udp_port = 53318;
    int tcp_port = 53319;
    bool auto_accept_files = true;
    bool sync_clipboard = true;
    std::string download_dir = "~/Downloads/MiquSync";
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
    void start_network();
    void refresh_peers_ui();
    void select_peer(int index);
    void append_activity(const std::string& title, const std::string& subtitle,
                         ActivityKind kind = ActivityKind::System,
                         ActivityScope scope = ActivityScope::None,
                         const std::string& attachment_name = "",
                         const std::string& attachment_meta = "",
                         const std::string& device_sub = "");
    void send_chat_message();
    void pick_and_send_file();
    void sync_clipboard_now();
    void poll_clipboard();
    void ensure_remote_apps_loaded(const miqusync::PeerInfo& peer);
    void launch_remote_app_from_chat(const miqusync::PeerInfo& peer, const miqusync::RemoteAppInfo& app);
    void update_inline_picker();
    void on_picker_item_clicked(size_t index);
    bool execute_slash_command(const std::string& raw);
    const miqusync::PeerInfo* find_peer_by_alias_prefix(const std::string& after_at) const;
    bool resolve_target_from_input(const std::string& input, bool& out_is_public,
                                   std::vector<miqusync::PeerInfo>& out_peers, std::string& out_clean_text) const;
    void update_target_label();

    std::shared_ptr<AppEngine> m_engine;
    std::shared_ptr<Window> m_window;
    MiquSyncConfig m_app_config;
    miqusync::SyncEngine m_sync;
    std::shared_ptr<std::atomic<bool>> m_alive;

    std::vector<miqusync::PeerInfo> m_peers;
    std::string m_selected_session_id;
    bool m_target_public = true;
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
    std::string m_last_clip_hash;
    uint64_t m_clip_timer_id = 0;
    bool m_auto_clipboard = true;

    // UI Views
    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<AppHeaderBar> m_header_bar;
    std::shared_ptr<DividerView> m_top_divider;

    std::shared_ptr<LinearLayout> m_body_row;
    std::shared_ptr<LinearLayout> m_sidebar;
    std::shared_ptr<TextView> m_peers_title;
    std::shared_ptr<ListView> m_peers_list;
    std::shared_ptr<DividerView> m_pane_divider;

    std::shared_ptr<LinearLayout> m_main_pane;
    std::shared_ptr<LinearLayout> m_transfer_page;
    std::shared_ptr<LinearLayout> m_action_row;
    std::shared_ptr<Button> m_send_clip_btn;
    std::shared_ptr<TextView> m_auto_clip_label;
    std::shared_ptr<Switch> m_auto_clip_switch;
    std::shared_ptr<ProgressBar> m_progress_bar;
    std::shared_ptr<TextView> m_transfer_status;
    std::shared_ptr<ListView> m_activity_list;
    std::shared_ptr<ListView> m_mention_list;
    std::shared_ptr<Button> m_target_btn;
    std::shared_ptr<LinearLayout> m_remote_type_banner;
    std::shared_ptr<TextView> m_remote_type_title;
    std::shared_ptr<TextView> m_remote_type_desc;
    std::shared_ptr<Button> m_remote_type_allow_btn;
    std::shared_ptr<Button> m_remote_type_deny_btn;
    std::shared_ptr<LinearLayout> m_attachment_row;
    std::shared_ptr<TextView> m_attachment_label;
    std::shared_ptr<Button> m_attachment_clear_btn;
    std::shared_ptr<LinearLayout> m_quick_row;
    std::shared_ptr<Button> m_quick_launch_btn;
    std::shared_ptr<Button> m_quick_file_btn;
    std::shared_ptr<Button> m_quick_clip_btn;
    std::shared_ptr<Button> m_quick_help_btn;
    std::shared_ptr<Button> m_commands_btn;
    std::shared_ptr<Button> m_attach_btn;
    std::shared_ptr<LinearLayout> m_compose_row;
    std::shared_ptr<EditText> m_msg_input;
    std::shared_ptr<Button> m_msg_send_btn;
};

} // namespace miqu
