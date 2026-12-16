#include "sync_protocol.hpp"
#include "json_mini.hpp"

#include <miqutoolkit/system/app_manager.hpp>

#include <arpa/inet.h>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <ifaddrs.h>
#include <netinet/in.h>
#include <openssl/err.h>
#include <openssl/evp.h>
#include <openssl/ssl.h>
#include <openssl/x509.h>
#include <poll.h>
#include <random>
#include <sstream>
#include <sys/socket.h>
#include <sys/wait.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miqusync {

namespace {
constexpr const char* kMulticastAddr = "239.255.77.77";
constexpr uint8_t kFrameJson = 0x01;
constexpr int64_t kPeerTtlMs = 15000;
constexpr int64_t kAnnounceIntervalMs = 3000;

std::string sanitize_filename(const std::string& raw) {
    fs::path p(raw);
    std::string name = p.filename().string();
    if (name.empty() || name == "." || name == "..") {
        name = "received_file";
    }
    return name;
}

std::string make_unique_path(const fs::path& dir, const std::string& filename) {
    fs::path target = dir / filename;
    if (!fs::exists(target)) return target.string();
    std::string stem = target.stem().string();
    std::string ext = target.extension().string();
    for (int i = 1; i < 10000; ++i) {
        fs::path cand = dir / (stem + " (" + std::to_string(i) + ")" + ext);
        if (!fs::exists(cand)) return cand.string();
    }
    return target.string();
}

bool find_executable(const char* name) {
    if (!name || !*name) return false;
    const char* path_env = std::getenv("PATH");
    if (!path_env) return false;
    std::stringstream ss(path_env);
    std::string dir;
    while (std::getline(ss, dir, ':')) {
        if (dir.empty()) continue;
        std::string full = dir + "/" + name;
        if (::access(full.c_str(), X_OK) == 0) return true;
    }
    return false;
}

int run_exec_sync(const std::vector<std::string>& args) {
    if (args.empty()) return -1;
    pid_t pid = ::fork();
    if (pid < 0) return -1;
    if (pid == 0) {
        std::vector<char*> argv;
        argv.reserve(args.size() + 1);
        for (const auto& s : args) {
            argv.push_back(const_cast<char*>(s.c_str()));
        }
        argv.push_back(nullptr);
        ::execvp(argv[0], argv.data());
        ::_exit(127);
    }
    int status = 0;
    if (::waitpid(pid, &status, 0) < 0) return -1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    return -1;
}

bool inject_text_linux(const std::string& text, std::string& out_error) {
    if (text.empty()) {
        out_error = "Empty text";
        return false;
    }
    bool wtype_tried = false;
    if (find_executable("wtype")) {
        wtype_tried = true;
        if (run_exec_sync({"wtype", "--", text}) == 0) return true;
    }
    if (find_executable("ydotool")) {
        if (run_exec_sync({"ydotool", "type", "--", text}) == 0) return true;
    }
    if (std::getenv("DISPLAY") && find_executable("xdotool")) {
        if (run_exec_sync({"xdotool", "type", "--clearmodifiers", "--", text}) == 0) return true;
    }
    if (std::getenv("WAYLAND_DISPLAY") && find_executable("wl-copy") && find_executable("hyprctl") &&
        std::getenv("HYPRLAND_INSTANCE_SIGNATURE")) {
        if (run_exec_sync({"wl-copy", "--", text}) == 0) {
            if (run_exec_sync({"hyprctl", "dispatch", "sendshortcut", "CTRL, V,"}) == 0) {
                return true;
            }
        }
    }
    out_error = wtype_tried
        ? "wtype unsupported by compositor (install/start ydotool, or add virtual-keyboard to miquland)"
        : "No working typing backend (install/start ydotool)";
    return false;
}

std::string expand_user_path(const std::string& path) {
    if (!path.empty() && path[0] == '~') {
        const char* home = std::getenv("HOME");
        if (home) {
            return std::string(home) + path.substr(1);
        }
    }
    return path;
}

std::string x509_sha256_hex(X509* cert) {
    if (!cert) return "";
    unsigned char md[EVP_MAX_MD_SIZE];
    unsigned int md_len = 0;
    if (X509_digest(cert, EVP_sha256(), md, &md_len) != 1 || md_len == 0) {
        return "";
    }
    static const char* kHex = "0123456789abcdef";
    std::string out;
    out.reserve(md_len * 2);
    for (unsigned int i = 0; i < md_len; ++i) {
        out.push_back(kHex[(md[i] >> 4) & 0x0F]);
        out.push_back(kHex[md[i] & 0x0F]);
    }
    return out;
}

} // namespace

SyncEngine::SyncEngine() {
    generate_identity();
}

SyncEngine::~SyncEngine() {
    stop();
}

int64_t SyncEngine::now_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

std::string SyncEngine::fnv1a_hex(const std::string& data) {
    uint64_t h = 14695981039346656037ULL;
    for (unsigned char c : data) {
        h ^= c;
        h *= 1099511628211ULL;
    }
    char buf[17];
    snprintf(buf, sizeof(buf), "%016llx", static_cast<unsigned long long>(h));
    return std::string(buf);
}

void SyncEngine::generate_identity() {
    static const char* adjs[] = {
        "Amber", "Azure", "Brisk", "Calm", "Cobalt", "Coral",
        "Crisp", "Ember", "Frost", "Golden", "Jade", "Lunar",
        "Misty", "Nova", "Silver", "Solar", "Swift", "Velvet"
    };
    static const char* nouns[] = {
        "Falcon", "Fox", "Hawk", "Lynx", "Otter", "Owl",
        "Panda", "Puma", "Raven", "Robin", "Tiger", "Wolf",
        "Comet", "Peak", "River", "Spark", "Star", "Wave"
    };
    std::random_device rd;
    std::mt19937_64 rng(rd());
    uint64_t r = rng();
    char id_buf[32];
    snprintf(id_buf, sizeof(id_buf), "ms_%012llx", static_cast<unsigned long long>(r & 0xFFFFFFFFFFFFULL));
    m_session_id = id_buf;

    char host[64] = {};
    if (gethostname(host, sizeof(host) - 1) != 0 || host[0] == '\0') {
        std::snprintf(host, sizeof(host), "Linux");
    }
    size_t adj_idx = rng() % (sizeof(adjs) / sizeof(adjs[0]));
    size_t noun_idx = rng() % (sizeof(nouns) / sizeof(nouns[0]));
    m_alias = std::string(host) + " · " + adjs[adj_idx] + " " + nouns[noun_idx];
}

void SyncEngine::set_download_dir(const std::string& dir) {
    m_download_dir = expand_user_path(dir);
    if (m_download_dir.empty()) {
        m_download_dir = expand_user_path("~/Downloads/MiquSync");
    }
}

bool SyncEngine::init_tls() {
    cleanup_tls();

    EVP_PKEY* pkey = EVP_EC_gen("P-256");
    if (!pkey) return false;

    X509* x509 = X509_new();
    if (!x509) {
        EVP_PKEY_free(pkey);
        return false;
    }

    X509_set_version(x509, 2);
    std::random_device rd;
    long serial = static_cast<long>(rd() & 0x7FFFFFFFL);
    if (serial <= 0) serial = 1;
    ASN1_INTEGER_set(X509_get_serialNumber(x509), serial);
    X509_gmtime_adj(X509_getm_notBefore(x509), -60);
    X509_gmtime_adj(X509_getm_notAfter(x509), 60L * 60L * 24L * 30L);
    X509_set_pubkey(x509, pkey);

    X509_NAME* name = X509_NAME_new();
    if (!name) {
        X509_free(x509);
        EVP_PKEY_free(pkey);
        return false;
    }
    X509_NAME_add_entry_by_txt(name, "CN", MBSTRING_ASC,
                               reinterpret_cast<const unsigned char*>("MiquSync"), -1, -1, 0);
    X509_set_subject_name(x509, name);
    X509_set_issuer_name(x509, name);
    X509_NAME_free(name);

    if (X509_sign(x509, pkey, EVP_sha256()) <= 0) {
        X509_free(x509);
        EVP_PKEY_free(pkey);
        return false;
    }

    m_cert_fp = x509_sha256_hex(x509);

    SSL_CTX* server_ctx = SSL_CTX_new(TLS_server_method());
    SSL_CTX* client_ctx = SSL_CTX_new(TLS_client_method());
    if (!server_ctx || !client_ctx) {
        if (server_ctx) SSL_CTX_free(server_ctx);
        if (client_ctx) SSL_CTX_free(client_ctx);
        X509_free(x509);
        EVP_PKEY_free(pkey);
        return false;
    }

    SSL_CTX_set_min_proto_version(server_ctx, TLS1_2_VERSION);
    SSL_CTX_set_min_proto_version(client_ctx, TLS1_2_VERSION);
    SSL_CTX_set_options(server_ctx, SSL_OP_IGNORE_UNEXPECTED_EOF);
    SSL_CTX_set_options(client_ctx, SSL_OP_IGNORE_UNEXPECTED_EOF);

    if (SSL_CTX_use_certificate(server_ctx, x509) != 1 ||
        SSL_CTX_use_PrivateKey(server_ctx, pkey) != 1 ||
        SSL_CTX_check_private_key(server_ctx) != 1) {
        SSL_CTX_free(server_ctx);
        SSL_CTX_free(client_ctx);
        X509_free(x509);
        EVP_PKEY_free(pkey);
        return false;
    }

    // Peer identity is verified via SHA-256 fingerprint pinning from UDP discovery.
    SSL_CTX_set_verify(client_ctx, SSL_VERIFY_NONE, nullptr);

    X509_free(x509);
    EVP_PKEY_free(pkey);

    m_ssl_server_ctx = server_ctx;
    m_ssl_client_ctx = client_ctx;
    return !m_cert_fp.empty();
}

void SyncEngine::cleanup_tls() {
    if (m_ssl_server_ctx) {
        SSL_CTX_free(static_cast<SSL_CTX*>(m_ssl_server_ctx));
        m_ssl_server_ctx = nullptr;
    }
    if (m_ssl_client_ctx) {
        SSL_CTX_free(static_cast<SSL_CTX*>(m_ssl_client_ctx));
        m_ssl_client_ctx = nullptr;
    }
    m_cert_fp.clear();
}

bool SyncEngine::start(int udp_port, int tcp_port, const std::string& download_dir, ProtocolCallbacks callbacks) {
    if (m_running) return true;
    std::signal(SIGPIPE, SIG_IGN);
    m_udp_port = udp_port;
    m_requested_tcp_port = tcp_port;
    set_download_dir(download_dir);
    m_callbacks = std::move(callbacks);

    if (!init_tls()) {
        if (m_callbacks.on_log) {
            m_callbacks.on_log("Failed to initialize ephemeral TLS context");
        }
        return false;
    }

    // 1. Setup TCP listener
    m_tcp_fd = ::socket(AF_INET, SOCK_STREAM, 0);
    if (m_tcp_fd < 0) return false;

    int yes = 1;
    ::setsockopt(m_tcp_fd, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes));

    sockaddr_in tcp_addr{};
    tcp_addr.sin_family = AF_INET;
    tcp_addr.sin_addr.s_addr = htonl(INADDR_ANY);
    tcp_addr.sin_port = htons(static_cast<uint16_t>(m_requested_tcp_port));
    if (::bind(m_tcp_fd, reinterpret_cast<sockaddr*>(&tcp_addr), sizeof(tcp_addr)) < 0) {
        // Fallback to ephemeral port if requested port is busy
        tcp_addr.sin_port = 0;
        if (::bind(m_tcp_fd, reinterpret_cast<sockaddr*>(&tcp_addr), sizeof(tcp_addr)) < 0) {
            ::close(m_tcp_fd);
            m_tcp_fd = -1;
            return false;
        }
    }
    socklen_t addr_len = sizeof(tcp_addr);
    if (::getsockname(m_tcp_fd, reinterpret_cast<sockaddr*>(&tcp_addr), &addr_len) == 0) {
        m_actual_tcp_port = ntohs(tcp_addr.sin_port);
    }
    if (::listen(m_tcp_fd, 32) < 0) {
        ::close(m_tcp_fd);
        m_tcp_fd = -1;
        return false;
    }

    // 2. Setup UDP discovery socket
    m_udp_fd = ::socket(AF_INET, SOCK_DGRAM, 0);
    if (m_udp_fd < 0) {
        ::close(m_tcp_fd);
        m_tcp_fd = -1;
        return false;
    }
    ::setsockopt(m_udp_fd, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes));
#ifdef SO_REUSEPORT
    ::setsockopt(m_udp_fd, SOL_SOCKET, SO_REUSEPORT, &yes, sizeof(yes));
#endif
    ::setsockopt(m_udp_fd, SOL_SOCKET, SO_BROADCAST, &yes, sizeof(yes));

    sockaddr_in udp_addr{};
    udp_addr.sin_family = AF_INET;
    udp_addr.sin_addr.s_addr = htonl(INADDR_ANY);
    udp_addr.sin_port = htons(static_cast<uint16_t>(m_udp_port));
    if (::bind(m_udp_fd, reinterpret_cast<sockaddr*>(&udp_addr), sizeof(udp_addr)) < 0) {
        if (m_callbacks.on_log) {
            m_callbacks.on_log("Warning: UDP port " + std::to_string(m_udp_port) + " bind failed (" + std::strerror(errno) + ")");
        }
    }

    ip_mreq mreq{};
    inet_pton(AF_INET, kMulticastAddr, &mreq.imr_multiaddr);
    mreq.imr_interface.s_addr = htonl(INADDR_ANY);
    ::setsockopt(m_udp_fd, IPPROTO_IP, IP_ADD_MEMBERSHIP, &mreq, sizeof(mreq));

    m_running = true;
    m_udp_thread = std::thread(&SyncEngine::udp_loop, this);
    m_tcp_thread = std::thread(&SyncEngine::tcp_accept_loop, this);

    send_udp_announce("ANNOUNCE");
    return true;
}

void SyncEngine::stop() {
    if (!m_running.exchange(false)) return;
    if (m_udp_fd >= 0) {
        send_udp_announce("BYE");
        ::shutdown(m_udp_fd, SHUT_RDWR);
        ::close(m_udp_fd);
        m_udp_fd = -1;
    }
    if (m_tcp_fd >= 0) {
        ::shutdown(m_tcp_fd, SHUT_RDWR);
        ::close(m_tcp_fd);
        m_tcp_fd = -1;
    }
    if (m_udp_thread.joinable()) m_udp_thread.join();
    if (m_tcp_thread.joinable()) m_tcp_thread.join();
    {
        std::lock_guard<std::mutex> lock(m_remote_type_mutex);
        m_allowed_remote_type_sessions.clear();
    }
    cleanup_tls();
}

std::vector<PeerInfo> SyncEngine::get_peers() {
    std::lock_guard<std::mutex> lock(m_peers_mutex);
    std::vector<PeerInfo> res;
    res.reserve(m_peers.size());
    for (const auto& [id, peer] : m_peers) {
        res.push_back(peer);
    }
    return res;
}

void SyncEngine::trigger_announce() {
    if (m_running) {
        send_udp_announce("ANNOUNCE");
    }
}

void SyncEngine::send_udp_announce(const std::string& type, const std::string& target_ip) {
    if (m_udp_fd < 0) return;

    json::Object obj;
    obj["v"] = 1;
    obj["type"] = type;
    obj["session_id"] = m_session_id;
    obj["alias"] = m_alias;
    obj["platform"] = "linux";
    obj["tcp_port"] = m_actual_tcp_port;
    obj["tls"] = true;
    obj["cert_fp"] = m_cert_fp;
    std::string payload = json::Value(std::move(obj)).dump();

    auto send_to = [&](const sockaddr_in& dst) {
        ::sendto(m_udp_fd, payload.data(), payload.size(), 0,
                 reinterpret_cast<const sockaddr*>(&dst), sizeof(dst));
    };

    if (!target_ip.empty()) {
        sockaddr_in dst{};
        dst.sin_family = AF_INET;
        dst.sin_port = htons(static_cast<uint16_t>(m_udp_port));
        if (inet_pton(AF_INET, target_ip.c_str(), &dst.sin_addr) == 1) {
            send_to(dst);
        }
        return;
    }

    // 1. Multicast
    sockaddr_in mcast{};
    mcast.sin_family = AF_INET;
    mcast.sin_port = htons(static_cast<uint16_t>(m_udp_port));
    inet_pton(AF_INET, kMulticastAddr, &mcast.sin_addr);
    send_to(mcast);

    // 2. Global broadcast
    sockaddr_in bcast{};
    bcast.sin_family = AF_INET;
    bcast.sin_port = htons(static_cast<uint16_t>(m_udp_port));
    bcast.sin_addr.s_addr = htonl(INADDR_BROADCAST);
    send_to(bcast);

    // 3. Per-interface directed broadcast
    struct ifaddrs* ifaddr = nullptr;
    if (getifaddrs(&ifaddr) == 0 && ifaddr) {
        for (struct ifaddrs* ifa = ifaddr; ifa != nullptr; ifa = ifa->ifa_next) {
            if (!ifa->ifa_addr || ifa->ifa_addr->sa_family != AF_INET) continue;
            if (!ifa->ifa_broadaddr) continue;
            sockaddr_in dst = *reinterpret_cast<sockaddr_in*>(ifa->ifa_broadaddr);
            dst.sin_port = htons(static_cast<uint16_t>(m_udp_port));
            send_to(dst);
        }
        freeifaddrs(ifaddr);
    }
}

void SyncEngine::prune_expired_peers() {
    int64_t now = now_ms();
    bool changed = false;
    {
        std::lock_guard<std::mutex> lock(m_peers_mutex);
        for (auto it = m_peers.begin(); it != m_peers.end();) {
            if (now - it->second.last_seen_ms > kPeerTtlMs) {
                it = m_peers.erase(it);
                changed = true;
            } else {
                ++it;
            }
        }
    }
    if (changed && m_callbacks.on_peers_changed) {
        m_callbacks.on_peers_changed();
    }
}

void SyncEngine::udp_loop() {
    int64_t last_announce = 0;
    char buf[4096];

    while (m_running) {
        int64_t now = now_ms();
        if (now - last_announce >= kAnnounceIntervalMs) {
            send_udp_announce("ANNOUNCE");
            prune_expired_peers();
            last_announce = now;
        }

        pollfd pfd{};
        pfd.fd = m_udp_fd;
        pfd.events = POLLIN;
        int ret = ::poll(&pfd, 1, 250);
        if (ret <= 0) continue;

        sockaddr_in src{};
        socklen_t src_len = sizeof(src);
        ssize_t n = ::recvfrom(m_udp_fd, buf, sizeof(buf) - 1, 0,
                               reinterpret_cast<sockaddr*>(&src), &src_len);
        if (n <= 0) continue;
        buf[n] = '\0';

        char ip_str[INET_ADDRSTRLEN] = {};
        inet_ntop(AF_INET, &src.sin_addr, ip_str, sizeof(ip_str));

        json::Value doc;
        if (!json::parse(std::string(buf, static_cast<size_t>(n)), doc) || !doc.is_object()) {
            continue;
        }

        std::string sid = doc.get("session_id").as_string();
        if (sid.empty() || sid == m_session_id) continue;

        std::string msg_type = doc.get("type").as_string();
        if (msg_type == "BYE") {
            bool removed = false;
            {
                std::lock_guard<std::mutex> lock(m_peers_mutex);
                removed = m_peers.erase(sid) > 0;
            }
            if (removed && m_callbacks.on_peers_changed) {
                m_callbacks.on_peers_changed();
            }
            continue;
        }

        if (msg_type == "ANNOUNCE") {
            PeerInfo peer;
            peer.session_id = sid;
            peer.alias = doc.get("alias").as_string(ip_str);
            peer.platform = doc.get("platform").as_string("unknown");
            peer.ip = ip_str;
            peer.tcp_port = static_cast<int>(doc.get("tcp_port").as_int(53319));
            peer.cert_fp = doc.get("cert_fp").as_string();
            peer.last_seen_ms = now_ms();

            bool is_new_or_changed = false;
            {
                std::lock_guard<std::mutex> lock(m_peers_mutex);
                auto it = m_peers.find(sid);
                if (it == m_peers.end() || it->second.ip != peer.ip ||
                    it->second.tcp_port != peer.tcp_port || it->second.cert_fp != peer.cert_fp) {
                    is_new_or_changed = true;
                }
                m_peers[sid] = peer;
            }
            if (is_new_or_changed) {
                send_udp_announce("ANNOUNCE", peer.ip);
                if (m_callbacks.on_peers_changed) {
                    m_callbacks.on_peers_changed();
                }
            }
        }
    }
}

void SyncEngine::tcp_accept_loop() {
    while (m_running) {
        pollfd pfd{};
        pfd.fd = m_tcp_fd;
        pfd.events = POLLIN;
        int ret = ::poll(&pfd, 1, 250);
        if (ret <= 0) continue;

        sockaddr_in cli{};
        socklen_t cli_len = sizeof(cli);
        int client_fd = ::accept(m_tcp_fd, reinterpret_cast<sockaddr*>(&cli), &cli_len);
        if (client_fd < 0) continue;

        char ip_str[INET_ADDRSTRLEN] = {};
        inet_ntop(AF_INET, &cli.sin_addr, ip_str, sizeof(ip_str));

        std::thread(&SyncEngine::handle_tcp_client, this, client_fd, std::string(ip_str)).detach();
    }
}

void SyncEngine::handle_tcp_client(int client_fd, std::string peer_ip) {
    timeval tv{};
    tv.tv_sec = 30;
    tv.tv_usec = 0;
    ::setsockopt(client_fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    ::setsockopt(client_fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    SSL_CTX* server_ctx = static_cast<SSL_CTX*>(m_ssl_server_ctx);
    if (!server_ctx) {
        ::close(client_fd);
        return;
    }
    SSL* ssl = SSL_new(server_ctx);
    if (!ssl) {
        ::close(client_fd);
        return;
    }
    SSL_set_fd(ssl, client_fd);
    if (SSL_accept(ssl) != 1) {
        SSL_free(ssl);
        ::close(client_fd);
        return;
    }
    TlsConn conn{client_fd, ssl};

    uint8_t frame_type = 0;
    std::string payload;
    if (!recv_frame(conn, frame_type, payload)) {
        close_tls(conn);
        return;
    }

    if (frame_type != kFrameJson) {
        close_tls(conn);
        return;
    }

    json::Value req;
    if (!json::parse(payload, req) || !req.is_object()) {
        close_tls(conn);
        return;
    }

    std::string type = req.get("type").as_string();
    std::string peer_alias = req.get("alias").as_string(peer_ip);

    if (type == "CHAT_MSG") {
        std::string text = req.get("text").as_string();
        std::string scope = req.get("scope").as_string("public");
        if (m_callbacks.on_chat_received && !text.empty()) {
            m_callbacks.on_chat_received(peer_alias, scope, text);
        }
        json::Object ack{{"type", "ACK"}, {"ok", true}};
        send_frame(conn, kFrameJson, json::Value(std::move(ack)).dump());
    } else if (type == "CLIPBOARD_SYNC") {
        std::string origin_id = req.get("origin_id").as_string();
        std::string hash = req.get("hash").as_string();
        std::string text = req.get("text").as_string();
        if (origin_id != m_session_id && m_callbacks.on_clipboard_received) {
            m_callbacks.on_clipboard_received(peer_alias, origin_id, hash, text);
        }
        json::Object ack{{"type", "ACK"}, {"ok", true}};
        send_frame(conn, kFrameJson, json::Value(std::move(ack)).dump());
    } else if (type == "APP_LIST_REQ") {
        const auto& apps = miqu::AppManager::get()->get_installed_apps();
        json::Array arr;
        for (const auto& a : apps) {
            if (a.no_display || a.name.empty() || a.id.empty()) continue;
            json::Object item;
            item["id"] = a.id;
            item["name"] = a.name;
            arr.push_back(json::Value(std::move(item)));
        }
        json::Object resp;
        resp["type"] = "APP_LIST_RESP";
        resp["session_id"] = m_session_id;
        resp["apps"] = json::Value(std::move(arr));
        send_frame(conn, kFrameJson, json::Value(std::move(resp)).dump());
    } else if (type == "APP_LAUNCH") {
        std::string app_id = req.get("app_id").as_string();
        bool launched = false;
        std::string err;
        const auto& apps = miqu::AppManager::get()->get_installed_apps();
        for (const auto& a : apps) {
            if (a.id == app_id) {
                miqu::AppManager::launch(a);
                launched = true;
                break;
            }
        }
        if (!launched) err = "App not found: " + app_id;
        json::Object resp{{"type", "APP_LAUNCH_RESP"}, {"ok", launched}, {"error", err}};
        send_frame(conn, kFrameJson, json::Value(std::move(resp)).dump());
        if (m_callbacks.on_log) {
            m_callbacks.on_log(launched ? ("Remote launch by " + peer_alias + ": " + app_id)
                                        : ("Failed remote launch: " + app_id));
        }
    } else if (type == "REMOTE_TYPE") {
        std::string session_id = req.get("session_id").as_string();
        std::string text = req.get("text").as_string();
        std::string preview = text.size() > 48 ? text.substr(0, 48) + "..." : text;

        bool allowed = false;
        if (!session_id.empty()) {
            std::lock_guard<std::mutex> lock(m_remote_type_mutex);
            allowed = (m_allowed_remote_type_sessions.count(session_id) > 0);
        }
        if (!allowed) {
            std::lock_guard<std::mutex> prompt_lock(m_remote_type_prompt_mutex);
            if (!session_id.empty()) {
                std::lock_guard<std::mutex> lock(m_remote_type_mutex);
                allowed = (m_allowed_remote_type_sessions.count(session_id) > 0);
            }
            if (!allowed && m_callbacks.on_confirm_remote_type) {
                allowed = m_callbacks.on_confirm_remote_type(session_id, peer_alias, preview);
                if (allowed && !session_id.empty()) {
                    std::lock_guard<std::mutex> lock(m_remote_type_mutex);
                    m_allowed_remote_type_sessions.insert(session_id);
                }
            }
        }

        if (!allowed) {
            json::Object resp{{"type", "REMOTE_TYPE_RESP"}, {"ok", false}, {"error", "Remote typing denied by user"}};
            send_frame(conn, kFrameJson, json::Value(std::move(resp)).dump());
            if (m_callbacks.on_log) {
                m_callbacks.on_log("Denied remote type from " + peer_alias);
            }
        } else {
            std::string err;
            bool typed = inject_text_linux(text, err);
            json::Object resp{{"type", "REMOTE_TYPE_RESP"}, {"ok", typed}, {"error", err}};
            send_frame(conn, kFrameJson, json::Value(std::move(resp)).dump());
            if (m_callbacks.on_log) {
                m_callbacks.on_log(typed ? ("Remote type from " + peer_alias + ": " + preview)
                                         : ("Remote type failed (" + err + ")"));
            }
        }
    } else if (type == "FILE_SEND") {
        std::string tid = req.get("transfer_id").as_string();
        std::string scope = req.get("scope").as_string("public");
        std::string filename = sanitize_filename(req.get("filename").as_string());
        uint64_t total_size = static_cast<uint64_t>(std::max<int64_t>(0, req.get("size").as_int(0)));

        std::error_code ec;
        fs::create_directories(m_download_dir, ec);
        if (ec) {
            json::Object rej{{"type", "FILE_REJECT"}, {"transfer_id", tid}, {"error", ec.message()}};
            send_frame(conn, kFrameJson, json::Value(std::move(rej)).dump());
            close_tls(conn);
            return;
        }

        std::string dest_path = make_unique_path(m_download_dir, filename);
        std::ofstream ofs(dest_path, std::ios::binary);
        if (!ofs.is_open()) {
            json::Object rej{{"type", "FILE_REJECT"}, {"transfer_id", tid}, {"error", "Cannot open destination"}};
            send_frame(conn, kFrameJson, json::Value(std::move(rej)).dump());
            close_tls(conn);
            return;
        }

        json::Object acc{{"type", "FILE_ACCEPT"}, {"transfer_id", tid}};
        if (!send_frame(conn, kFrameJson, json::Value(std::move(acc)).dump())) {
            close_tls(conn);
            return;
        }

        std::vector<char> chunk(65536);
        uint64_t received = 0;
        bool ok = true;
        while (received < total_size) {
            size_t to_read = static_cast<size_t>(std::min<uint64_t>(chunk.size(), total_size - received));
            int r = SSL_read(ssl, chunk.data(), static_cast<int>(to_read));
            if (r <= 0) {
                int err = SSL_get_error(ssl, r);
                if (err == SSL_ERROR_SYSCALL && errno == EINTR) continue;
                ok = false;
                break;
            }
            ofs.write(chunk.data(), r);
            if (!ofs) {
                ok = false;
                break;
            }
            received += static_cast<uint64_t>(r);
            if (m_callbacks.on_file_progress) {
                m_callbacks.on_file_progress(filename, peer_alias, scope, received, total_size, false, false, true);
            }
        }
        ofs.close();

        json::Object done{{"type", "FILE_DONE"}, {"transfer_id", tid}, {"ok", ok}};
        send_frame(conn, kFrameJson, json::Value(std::move(done)).dump());
        if (m_callbacks.on_file_progress) {
            m_callbacks.on_file_progress(filename, peer_alias, scope, received, total_size, false, true, ok);
        }
        if (m_callbacks.on_log) {
            m_callbacks.on_log(ok ? ("Received " + filename + " from " + peer_alias + " -> " + dest_path)
                                  : ("Failed receiving " + filename + " from " + peer_alias));
        }
    }

    close_tls(conn);
}

bool SyncEngine::send_all(const TlsConn& conn, const void* data, size_t len) {
    if (!conn.valid()) return false;
    SSL* ssl = static_cast<SSL*>(conn.ssl);
    const char* p = static_cast<const char*>(data);
    size_t sent = 0;
    while (sent < len) {
        int chunk = static_cast<int>(std::min<size_t>(len - sent, 1024 * 1024));
        int n = SSL_write(ssl, p + sent, chunk);
        if (n <= 0) {
            int err = SSL_get_error(ssl, n);
            if (err == SSL_ERROR_SYSCALL && errno == EINTR) continue;
            return false;
        }
        sent += static_cast<size_t>(n);
    }
    return true;
}

bool SyncEngine::recv_exact(const TlsConn& conn, void* data, size_t len) {
    if (!conn.valid()) return false;
    SSL* ssl = static_cast<SSL*>(conn.ssl);
    char* p = static_cast<char*>(data);
    size_t got = 0;
    while (got < len) {
        int chunk = static_cast<int>(std::min<size_t>(len - got, 1024 * 1024));
        int n = SSL_read(ssl, p + got, chunk);
        if (n <= 0) {
            int err = SSL_get_error(ssl, n);
            if (err == SSL_ERROR_SYSCALL && errno == EINTR) continue;
            return false;
        }
        got += static_cast<size_t>(n);
    }
    return true;
}

bool SyncEngine::send_frame(const TlsConn& conn, uint8_t frame_type, const std::string& payload) {
    uint32_t net_len = htonl(static_cast<uint32_t>(payload.size()));
    uint8_t header[5];
    std::memcpy(header, &net_len, 4);
    header[4] = frame_type;
    if (!send_all(conn, header, 5)) return false;
    if (!payload.empty() && !send_all(conn, payload.data(), payload.size())) return false;
    return true;
}

bool SyncEngine::recv_frame(const TlsConn& conn, uint8_t& frame_type, std::string& payload, uint32_t max_len) {
    uint8_t header[5];
    if (!recv_exact(conn, header, 5)) return false;
    uint32_t net_len = 0;
    std::memcpy(&net_len, header, 4);
    uint32_t len = ntohl(net_len);
    frame_type = header[4];
    if (len > max_len) return false;
    payload.resize(len);
    if (len > 0 && !recv_exact(conn, payload.data(), len)) return false;
    return true;
}

void SyncEngine::close_tls(TlsConn& conn) {
    if (conn.ssl) {
        SSL* ssl = static_cast<SSL*>(conn.ssl);
        SSL_shutdown(ssl);
        SSL_free(ssl);
        conn.ssl = nullptr;
    }
    if (conn.fd >= 0) {
        ::close(conn.fd);
        conn.fd = -1;
    }
}

SyncEngine::TlsConn SyncEngine::connect_tls(const PeerInfo& peer, int timeout_ms) {
    SSL_CTX* client_ctx = static_cast<SSL_CTX*>(m_ssl_client_ctx);
    if (!client_ctx) return {};

    int fd = connect_tcp(peer.ip, peer.tcp_port, timeout_ms);
    if (fd < 0) return {};

    SSL* ssl = SSL_new(client_ctx);
    if (!ssl) {
        ::close(fd);
        return {};
    }
    SSL_set_fd(ssl, fd);
    if (SSL_connect(ssl) != 1) {
        SSL_free(ssl);
        ::close(fd);
        return {};
    }

    if (!peer.cert_fp.empty()) {
        X509* cert = SSL_get1_peer_certificate(ssl);
        std::string actual_fp = x509_sha256_hex(cert);
        if (cert) X509_free(cert);
        if (actual_fp != peer.cert_fp) {
            if (m_callbacks.on_log) {
                m_callbacks.on_log("TLS fingerprint mismatch for " + peer.alias);
            }
            SSL_shutdown(ssl);
            SSL_free(ssl);
            ::close(fd);
            return {};
        }
    }

    return TlsConn{fd, ssl};
}

int SyncEngine::connect_tcp(const std::string& ip, int port, int timeout_ms) {
    int fd = ::socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return -1;

    timeval tv{};
    tv.tv_sec = timeout_ms / 1000;
    tv.tv_usec = (timeout_ms % 1000) * 1000;
    ::setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    ::setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(static_cast<uint16_t>(port));
    if (inet_pton(AF_INET, ip.c_str(), &addr.sin_addr) != 1) {
        ::close(fd);
        return -1;
    }

    if (::connect(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

bool SyncEngine::send_chat(const PeerInfo& peer, const std::string& text, const std::string& scope) {
    TlsConn conn = connect_tls(peer);
    if (!conn.valid()) return false;

    json::Object req;
    req["type"] = "CHAT_MSG";
    req["session_id"] = m_session_id;
    req["alias"] = m_alias;
    req["scope"] = scope;
    req["text"] = text;
    bool ok = send_frame(conn, kFrameJson, json::Value(std::move(req)).dump());
    if (ok) {
        uint8_t rt = 0;
        std::string resp;
        ok = recv_frame(conn, rt, resp);
    }
    close_tls(conn);
    return ok;
}

int SyncEngine::broadcast_chat(const std::string& text) {
    auto peers = get_peers();
    int ok_count = 0;
    for (const auto& peer : peers) {
        if (send_chat(peer, text, "public")) ++ok_count;
    }
    return ok_count;
}

void SyncEngine::broadcast_clipboard(const std::string& text, const std::string& hash) {
    uint64_t seq = ++m_clip_seq;
    auto peers = get_peers();
    for (const auto& peer : peers) {
        std::thread([this, peer, text, hash, seq]() {
            TlsConn conn = connect_tls(peer, 2500);
            if (!conn.valid()) return;
            json::Object req;
            req["type"] = "CLIPBOARD_SYNC";
            req["session_id"] = m_session_id;
            req["alias"] = m_alias;
            req["origin_id"] = m_session_id;
            req["seq"] = seq;
            req["hash"] = hash;
            req["text"] = text;
            if (send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
                uint8_t rt = 0;
                std::string resp;
                recv_frame(conn, rt, resp);
            }
            close_tls(conn);
        }).detach();
    }
}

bool SyncEngine::fetch_remote_apps(const PeerInfo& peer, std::vector<RemoteAppInfo>& out_apps, std::string& out_error) {
    out_apps.clear();
    TlsConn conn = connect_tls(peer, 5000);
    if (!conn.valid()) {
        out_error = "Could not connect to " + peer.alias;
        return false;
    }

    json::Object req{{"type", "APP_LIST_REQ"}, {"session_id", m_session_id}, {"alias", m_alias}};
    if (!send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
        close_tls(conn);
        out_error = "Failed to send app list request";
        return false;
    }

    uint8_t rt = 0;
    std::string resp_str;
    if (!recv_frame(conn, rt, resp_str)) {
        close_tls(conn);
        out_error = "Failed to read app list response";
        return false;
    }
    close_tls(conn);

    json::Value resp;
    if (!json::parse(resp_str, resp) || !resp.is_object()) {
        out_error = "Invalid app list response";
        return false;
    }
    for (const auto& item : resp.get("apps").as_array()) {
        RemoteAppInfo info;
        info.id = item.get("id").as_string();
        info.name = item.get("name").as_string();
        if (!info.id.empty() && !info.name.empty()) {
            out_apps.push_back(std::move(info));
        }
    }
    return true;
}

bool SyncEngine::launch_remote_app(const PeerInfo& peer, const std::string& app_id, std::string& out_error) {
    TlsConn conn = connect_tls(peer, 4000);
    if (!conn.valid()) {
        out_error = "Could not connect to " + peer.alias;
        return false;
    }
    json::Object req{{"type", "APP_LAUNCH"}, {"session_id", m_session_id}, {"alias", m_alias}, {"app_id", app_id}};
    if (!send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
        close_tls(conn);
        out_error = "Failed to send launch request";
        return false;
    }
    uint8_t rt = 0;
    std::string resp_str;
    if (!recv_frame(conn, rt, resp_str)) {
        close_tls(conn);
        out_error = "No response from peer";
        return false;
    }
    close_tls(conn);

    json::Value resp;
    if (!json::parse(resp_str, resp)) {
        out_error = "Invalid response";
        return false;
    }
    if (!resp.get("ok").as_bool(false)) {
        out_error = resp.get("error").as_string("Launch failed");
        return false;
    }
    return true;
}

bool SyncEngine::send_remote_type(const PeerInfo& peer, const std::string& text, const std::string& scope, std::string& out_error) {
    TlsConn conn = connect_tls(peer, 4000);
    if (!conn.valid()) {
        out_error = "Could not connect to " + peer.alias;
        return false;
    }
    json::Object req{
        {"type", "REMOTE_TYPE"},
        {"session_id", m_session_id},
        {"alias", m_alias},
        {"scope", scope},
        {"text", text}
    };
    if (!send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
        close_tls(conn);
        out_error = "Failed to send remote type";
        return false;
    }
    // Allow up to 35s for recipient to approve the one-time session prompt
    timeval rcv_tv{};
    rcv_tv.tv_sec = 35;
    rcv_tv.tv_usec = 0;
    ::setsockopt(conn.fd, SOL_SOCKET, SO_RCVTIMEO, &rcv_tv, sizeof(rcv_tv));

    uint8_t rt = 0;
    std::string resp_str;
    if (!recv_frame(conn, rt, resp_str)) {
        close_tls(conn);
        out_error = "No response from peer";
        return false;
    }
    close_tls(conn);

    json::Value resp;
    if (!json::parse(resp_str, resp)) {
        out_error = "Invalid response";
        return false;
    }
    if (!resp.get("ok").as_bool(false)) {
        out_error = resp.get("error").as_string("Remote type failed");
        return false;
    }
    return true;
}

bool SyncEngine::send_file(const PeerInfo& peer, const std::string& local_path, std::string& out_error, const std::string& scope) {
    std::error_code ec;
    if (!fs::exists(local_path, ec) || !fs::is_regular_file(local_path, ec)) {
        out_error = "File does not exist";
        return false;
    }
    uint64_t total_size = fs::file_size(local_path, ec);
    if (ec) {
        out_error = "Cannot read file size";
        return false;
    }
    std::string filename = fs::path(local_path).filename().string();

    std::ifstream ifs(local_path, std::ios::binary);
    if (!ifs.is_open()) {
        out_error = "Cannot open file";
        return false;
    }

    TlsConn conn = connect_tls(peer, 10000);
    if (!conn.valid()) {
        out_error = "Connection failed";
        return false;
    }

    std::string tid = "tx_" + std::to_string(now_ms());
    json::Object req;
    req["type"] = "FILE_SEND";
    req["transfer_id"] = tid;
    req["session_id"] = m_session_id;
    req["alias"] = m_alias;
    req["scope"] = scope;
    req["filename"] = filename;
    req["size"] = total_size;

    if (!send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
        close_tls(conn);
        out_error = "Failed to send file offer";
        return false;
    }

    uint8_t rt = 0;
    std::string resp_str;
    if (!recv_frame(conn, rt, resp_str)) {
        close_tls(conn);
        out_error = "Peer did not respond";
        return false;
    }
    json::Value resp;
    if (!json::parse(resp_str, resp) || resp.get("type").as_string() != "FILE_ACCEPT") {
        close_tls(conn);
        out_error = resp.get("error").as_string("Peer rejected transfer");
        return false;
    }

    std::vector<char> chunk(65536);
    uint64_t sent = 0;
    while (ifs) {
        ifs.read(chunk.data(), static_cast<std::streamsize>(chunk.size()));
        std::streamsize got = ifs.gcount();
        if (got <= 0) break;
        if (!send_all(conn, chunk.data(), static_cast<size_t>(got))) {
            close_tls(conn);
            out_error = "Socket write failed";
            return false;
        }
        sent += static_cast<uint64_t>(got);
        if (m_callbacks.on_file_progress) {
            m_callbacks.on_file_progress(filename, peer.alias, scope, sent, total_size, true, false, true);
        }
    }

    uint8_t dt = 0;
    std::string done_str;
    bool ok = recv_frame(conn, dt, done_str);
    close_tls(conn);
    if (ok) {
        json::Value done;
        if (json::parse(done_str, done)) {
            ok = done.get("ok").as_bool(true);
        }
    }
    if (m_callbacks.on_file_progress) {
        m_callbacks.on_file_progress(filename, peer.alias, scope, sent, total_size, true, true, ok);
    }
    if (!ok) out_error = "Transfer verification failed";
    return ok;
}

int SyncEngine::broadcast_file(const std::string& local_path, std::string& out_error) {
    auto peers = get_peers();
    int ok_count = 0;
    for (const auto& peer : peers) {
        std::string err;
        if (send_file(peer, local_path, err, "public")) {
            ++ok_count;
        } else if (out_error.empty()) {
            out_error = err;
        }
    }
    return ok_count;
}

} // namespace miqusync
