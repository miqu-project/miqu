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
    int trusted_port = 53320;
    std::string cert_fp;       // Ephemeral TLS cert SHA-256 hex (for port 53319)
    std::string device_id;     // Persistent device ID (only populated when trusted)
    std::string identity_fp;   // Persistent identity cert SHA-256 hex (only when trusted)
    bool is_trusted = false;
    bool online = true;
    int64_t last_seen_ms = 0;
};

struct TrustedPeer {
    std::string device_id;
    std::string name;
    std::string platform;
    std::string cert_fp; // SHA-256 hex of persistent X.509 DER cert
    std::string last_ip;
    int trusted_port = 53320;
    int64_t paired_at_ms = 0;
};

struct RemoteAppInfo {
    std::string id;   // e.g. "firefox.desktop" or "com.whatsapp"
    std::string name; // e.g. "Firefox" or "WhatsApp"
};

struct ProtocolCallbacks {
    std::function<void()> on_peers_changed;
    std::function<void(const std::string& peer_alias, const std::string& scope, const std::string& text, bool is_trusted)> on_chat_received;
    std::function<void(const std::string& peer_alias, const std::string& origin_id, const std::string& hash, const std::string& text)> on_clipboard_received;
    std::function<void(const std::string& filename, const std::string& peer_alias, const std::string& scope, uint64_t done_bytes, uint64_t total_bytes, bool is_upload, bool finished, bool ok, bool is_trusted)> on_file_progress;
    std::function<bool(const std::string& session_id, const std::string& peer_alias, const std::string& preview)> on_confirm_remote_type;
    std::function<bool(const std::string& peer_alias, const std::string& filename, uint64_t size_bytes)> on_confirm_incoming_file;
    std::function<bool(const std::string& peer_name, const std::string& platform, const std::string& sas_code, const std::string& peer_fp)> on_confirm_pair;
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
    const std::string& device_id() const { return m_device_id; }
    const std::string& device_name() const { return m_device_name; }
    const std::string& identity_fp() const { return m_identity_fp; }
    int tcp_port() const { return m_actual_tcp_port; }
    int trusted_port() const { return m_actual_trusted_port; }
    int udp_port() const { return m_udp_port; }

    void set_auto_accept_files(bool auto_accept) { m_auto_accept_files = auto_accept; }
    void set_nearby_discoverable(bool discoverable);
    bool is_nearby_discoverable() const { return m_nearby_discoverable.load(); }
    void set_download_dir(const std::string& dir);

    std::vector<PeerInfo> get_peers();          // All nearby + online trusted peers
    std::vector<PeerInfo> get_trusted_peers();  // All paired devices (online + offline)
    std::vector<PeerInfo> get_nearby_peers();   // Only unpaired nearby peers
    bool unpair_device(const std::string& cert_fp);

    void trigger_announce();

    // Outgoing actions (blocking; call from worker thread)
    bool pair_with_peer(const PeerInfo& peer, std::string& out_error);
    bool send_chat(const PeerInfo& peer, const std::string& text, const std::string& scope = "private");
    int broadcast_chat_nearby(const std::string& text);
    int broadcast_clipboard(const std::string& text, const std::string& hash); // Trusted peers ONLY
    bool fetch_remote_apps(const PeerInfo& peer, std::vector<RemoteAppInfo>& out_apps, std::string& out_error);
    bool launch_remote_app(const PeerInfo& peer, const std::string& app_id, std::string& out_error);
    bool send_remote_type(const PeerInfo& peer, const std::string& text, const std::string& scope, std::string& out_error);
    bool send_file(const PeerInfo& peer, const std::string& local_path, std::string& out_error, const std::string& scope = "private");
    int broadcast_file_nearby(const std::string& local_path, std::string& out_error);

    static std::string fnv1a_hex(const std::string& data);
    static std::string format_sas_code(const std::string& code);

private:
    struct TlsConn {
        int fd = -1;
        void* ssl = nullptr;
        std::string peer_cert_fp; // Verified peer cert SHA-256 hex (when available)
        bool valid() const { return fd >= 0 && ssl != nullptr; }
    };

    void generate_identity();
    bool init_config_dir();
    bool init_persistent_identity();
    void load_trusted_peers();
    void save_trusted_peers();
    bool is_cert_fp_trusted(const std::string& fp) const;
    bool find_trusted_peer_by_fp(const std::string& fp, TrustedPeer& out) const;
    void upsert_trusted_peer(const TrustedPeer& tp);
    void update_trusted_peer_endpoint(const std::string& fp, const std::string& ip, int trusted_port);
    void probe_trusted_endpoint_async(const std::string& ip, int trusted_port);
    void probe_all_known_trusted_async();

    bool init_tls();
    void cleanup_tls();
    TlsConn connect_tls_nearby(const PeerInfo& peer, int timeout_ms = 4000);
    TlsConn connect_tls_trusted(const PeerInfo& peer, int timeout_ms = 4000);
    TlsConn connect_tls_trusted_raw(const std::string& ip, int port, const std::string& expected_fp, int timeout_ms = 3500);
    static void close_tls(TlsConn& conn);

    bool sign_transcript(const std::string& transcript, std::string& out_sig_b64) const;
    static bool verify_cert_sig(const std::string& cert_der_b64, const std::string& transcript,
                                const std::string& sig_b64, std::string& out_fp, std::string& out_err);
    static std::string compute_sas_code(const std::string& fp_a, const std::string& fp_b,
                                        const std::string& nonce_a, const std::string& nonce_b);
    static std::string make_pair_transcript(const std::string& fp_a, const std::string& fp_b,
                                            const std::string& nonce_a, const std::string& nonce_b);

    void udp_loop();
    void tcp_accept_loop();
    void trusted_accept_loop();
    void handle_nearby_client(int client_fd, std::string peer_ip);
    void handle_trusted_client(int client_fd, std::string peer_ip);
    void handle_pair_req(const TlsConn& conn, const std::string& peer_ip, const std::string& req_json);
    void handle_incoming_file(const TlsConn& conn, const std::string& peer_alias, const std::string& tid,
                              const std::string& scope, const std::string& raw_filename,
                              uint64_t total_size, bool is_trusted);
    void send_udp_announce(const std::string& type, const std::string& target_ip = "");
    void prune_expired_peers();

    static bool send_frame(const TlsConn& conn, uint8_t frame_type, const std::string& payload);
    static bool recv_frame(const TlsConn& conn, uint8_t& frame_type, std::string& payload, uint32_t max_len = 16 * 1024 * 1024);
    static bool send_all(const TlsConn& conn, const void* data, size_t len);
    static bool recv_exact(const TlsConn& conn, void* data, size_t len);
    static int connect_tcp(const std::string& ip, int port, int timeout_ms = 4000);
    static int64_t now_ms();
    static int64_t wall_ms();

    std::string m_config_dir;
    std::string m_session_id;
    std::string m_alias;
    std::string m_device_name;
    std::string m_device_id;
    std::string m_cert_fp;        // Ephemeral cert SHA-256 hex
    std::string m_identity_fp;    // Persistent identity cert SHA-256 hex
    std::string m_identity_der_b64;
    void* m_identity_pkey = nullptr; // EVP_PKEY*
    void* m_identity_cert = nullptr; // X509*

    void* m_ssl_nearby_server_ctx = nullptr;
    void* m_ssl_nearby_client_ctx = nullptr;
    void* m_ssl_trusted_server_ctx = nullptr;
    void* m_ssl_trusted_client_ctx = nullptr;

    int m_udp_port = 53318;
    int m_requested_tcp_port = 53319;
    int m_actual_tcp_port = 53319;
    int m_actual_trusted_port = 53320;
    std::string m_download_dir;
    std::atomic<bool> m_auto_accept_files{true};
    std::atomic<bool> m_nearby_discoverable{true};
    std::atomic<uint64_t> m_clip_seq{0};

    ProtocolCallbacks m_callbacks;

    int m_udp_fd = -1;
    int m_tcp_fd = -1;
    int m_trusted_fd = -1;
    std::atomic<bool> m_running{false};
    std::thread m_udp_thread;
    std::thread m_tcp_thread;
    std::thread m_trusted_thread;

    mutable std::mutex m_peers_mutex;
    std::unordered_map<std::string, PeerInfo> m_nearby_peers;   // keyed by session_id
    std::unordered_map<std::string, TrustedPeer> m_trusted_map; // keyed by cert_fp
    std::unordered_map<std::string, PeerInfo> m_online_trusted; // keyed by cert_fp

    std::mutex m_probe_mutex;
    std::unordered_map<std::string, int64_t> m_last_probe_ms;

    std::mutex m_pair_prompt_mutex;
    std::mutex m_file_prompt_mutex;
    std::mutex m_remote_type_mutex;
    std::mutex m_remote_type_prompt_mutex;
    std::unordered_set<std::string> m_allowed_remote_type_sessions;
};

} // namespace miqusync
