#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace miqusync {

struct PeerInfo {
    std::string session_id;
    std::string alias;
    std::string platform; // "linux" | "android"
    std::string ip;
    int tcp_port = 53319;
    std::string cert_fp; // SHA-256 hex of ephemeral TLS cert
    int64_t last_seen_ms = 0;
};

struct RemoteAppInfo {
    std::string id;   // e.g. "firefox.desktop" or "com.whatsapp"
    std::string name; // e.g. "Firefox" or "WhatsApp"
};

struct ProtocolCallbacks {
    std::function<void()> on_peers_changed;
    std::function<void(const std::string& peer_alias, const std::string& scope, const std::string& text)> on_chat_received;
    std::function<void(const std::string& peer_alias, const std::string& origin_id, const std::string& hash, const std::string& text)> on_clipboard_received;
    std::function<void(const std::string& filename, const std::string& peer_alias, const std::string& scope, uint64_t done_bytes, uint64_t total_bytes, bool is_upload, bool finished, bool ok)> on_file_progress;
    std::function<bool(const std::string& session_id, const std::string& peer_alias, const std::string& preview)> on_confirm_remote_type;
    std::function<void(const std::string& msg)> on_log;
};

class SyncEngine {
public:
    SyncEngine();
    ~SyncEngine();

    bool start(int udp_port, int tcp_port, const std::string& download_dir, ProtocolCallbacks callbacks);
    void stop();

    const std::string& session_id() const { return m_session_id; }
    const std::string& alias() const { return m_alias; }
    int tcp_port() const { return m_actual_tcp_port; }
    int udp_port() const { return m_udp_port; }

    void set_auto_accept_files(bool auto_accept) { m_auto_accept_files = auto_accept; }
    void set_download_dir(const std::string& dir);

    std::vector<PeerInfo> get_peers();
    void trigger_announce();

    // Outgoing actions (blocking; call from worker thread)
    bool send_chat(const PeerInfo& peer, const std::string& text, const std::string& scope = "private");
    int broadcast_chat(const std::string& text);
    void broadcast_clipboard(const std::string& text, const std::string& hash);
    bool fetch_remote_apps(const PeerInfo& peer, std::vector<RemoteAppInfo>& out_apps, std::string& out_error);
    bool launch_remote_app(const PeerInfo& peer, const std::string& app_id, std::string& out_error);
    bool send_remote_type(const PeerInfo& peer, const std::string& text, const std::string& scope, std::string& out_error);
    bool send_file(const PeerInfo& peer, const std::string& local_path, std::string& out_error, const std::string& scope = "private");
    int broadcast_file(const std::string& local_path, std::string& out_error);

    static std::string fnv1a_hex(const std::string& data);

private:
    struct TlsConn {
        int fd = -1;
        void* ssl = nullptr;
        bool valid() const { return fd >= 0 && ssl != nullptr; }
    };

    void generate_identity();
    bool init_tls();
    void cleanup_tls();
    TlsConn connect_tls(const PeerInfo& peer, int timeout_ms = 4000);
    static void close_tls(TlsConn& conn);

    void udp_loop();
    void tcp_accept_loop();
    void handle_tcp_client(int client_fd, std::string peer_ip);
    void send_udp_announce(const std::string& type, const std::string& target_ip = "");
    void prune_expired_peers();

    static bool send_frame(const TlsConn& conn, uint8_t frame_type, const std::string& payload);
    static bool recv_frame(const TlsConn& conn, uint8_t& frame_type, std::string& payload, uint32_t max_len = 16 * 1024 * 1024);
    static bool send_all(const TlsConn& conn, const void* data, size_t len);
    static bool recv_exact(const TlsConn& conn, void* data, size_t len);
    static int connect_tcp(const std::string& ip, int port, int timeout_ms = 4000);
    static int64_t now_ms();

    std::string m_session_id;
    std::string m_alias;
    std::string m_cert_fp;
    void* m_ssl_server_ctx = nullptr;
    void* m_ssl_client_ctx = nullptr;
    int m_udp_port = 53318;
    int m_requested_tcp_port = 53319;
    int m_actual_tcp_port = 53319;
    std::string m_download_dir;
    std::atomic<bool> m_auto_accept_files{true};
    std::atomic<uint64_t> m_clip_seq{0};

    ProtocolCallbacks m_callbacks;

    int m_udp_fd = -1;
    int m_tcp_fd = -1;
    std::atomic<bool> m_running{false};
    std::thread m_udp_thread;
    std::thread m_tcp_thread;

    std::mutex m_peers_mutex;
    std::unordered_map<std::string, PeerInfo> m_peers;

    std::mutex m_remote_type_mutex;
    std::mutex m_remote_type_prompt_mutex;
    std::unordered_set<std::string> m_allowed_remote_type_sessions;
};

} // namespace miqusync
