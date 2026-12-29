#pragma once

#include "ipc_protocol.hpp"
#include "sync_protocol.hpp"

#include <atomic>
#include <functional>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace miqusync {

struct DaemonState {
    std::string device_name;
    std::string device_id;
    std::string identity_fp;
    int tcp_port = 53319;
    int trusted_port = 53320;
    int udp_port = 53318;
    bool discoverable = true;
    bool auto_clipboard = true;
    std::vector<PeerInfo> trusted_peers;
    std::vector<PeerInfo> nearby_peers;
};

struct IpcActivity {
    std::string title;
    std::string body;
    std::string kind;   // "system" | "sent" | "received"
    std::string scope;  // "none" | "public" | "private" | "multi" | "trusted"
    std::string attach_name;
    std::string attach_meta;
    std::string device_sub;
};

struct IpcCallbacks {
    std::function<void(const DaemonState& state, const std::vector<IpcActivity>& history)> on_state;
    std::function<void(const std::vector<PeerInfo>& trusted, const std::vector<PeerInfo>& nearby)> on_peers;
    std::function<void(bool discoverable, bool auto_clipboard)> on_settings;
    std::function<void(const IpcActivity& entry)> on_activity;
    std::function<void(const std::string& text, bool is_error)> on_notice;
    std::function<void(const std::string& filename, const std::string& peer_alias,
                       uint64_t done, uint64_t total, bool is_upload, bool finished, bool ok)> on_file_progress;
    std::function<void(const std::string& session_id, bool ok, const std::string& error,
                       const std::vector<RemoteAppInfo>& apps)> on_apps_result;
    std::function<void(uint64_t req_id, const std::string& peer_name, const std::string& platform,
                       const std::string& sas_code, const std::string& peer_fp)> on_pair_prompt;
    std::function<void(uint64_t req_id, const std::string& peer_alias, const std::string& filename,
                       uint64_t size_bytes)> on_file_prompt;
    std::function<void(const std::string& kind, uint64_t req_id)> on_consent_clear;
    std::function<void(bool ok, const std::string& peer_alias, const std::string& error)> on_pair_done;
    std::function<void(bool connected)> on_connection_changed;
};

class SyncIpcClient {
public:
    SyncIpcClient();
    ~SyncIpcClient();

    bool connect_or_spawn(IpcCallbacks callbacks);
    void disconnect();
    bool is_connected() const { return m_connected.load(); }

    void request_state();
    void scan();
    void set_discoverable(bool val);
    void set_auto_clipboard(bool val);
    void set_focused(bool val);
    void shutdown_daemon();
    void pair(const std::string& session_id);
    void unpair(const std::string& cert_fp);
    void send_chat(bool target_public, const std::vector<std::string>& targets, const std::string& text);
    void send_file(bool target_public, const std::vector<std::string>& targets,
                   const std::string& path, const std::string& caption);
    void fetch_apps(const std::string& session_id);
    void launch_app(const std::string& session_id, const std::string& app_id, const std::string& app_name);
    void remote_type(const std::string& session_id, const std::string& text);
    void respond_consent(const std::string& kind, uint64_t req_id, bool accepted);

private:
    int try_connect_socket(const std::string& path);
    bool spawn_daemon();
    void send_cmd(const json::Object& obj);
    void read_loop();
    void dispatch_event(const json::Value& doc);

    IpcCallbacks m_cb;
    int m_fd = -1;
    std::atomic<bool> m_running{false};
    std::atomic<bool> m_connected{false};
    std::mutex m_write_mutex;
    std::thread m_read_thread;
};

} // namespace miqusync
