#include "sync_ipc_client.hpp"

#include <chrono>
#include <cstring>
#include <filesystem>
#include <poll.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <thread>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miqusync {

SyncIpcClient::SyncIpcClient() = default;

SyncIpcClient::~SyncIpcClient() {
    disconnect();
}

int SyncIpcClient::try_connect_socket(const std::string& path) {
    int fd = ::socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) return -1;
    sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    std::strncpy(addr.sun_path, path.c_str(), sizeof(addr.sun_path) - 1);
    if (::connect(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) != 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

bool SyncIpcClient::spawn_daemon() {
    // Prefer sibling miqusyncd beside the running miqusync binary, fallback to PATH.
    std::string sibling;
    std::error_code ec;
    fs::path exe = fs::read_symlink("/proc/self/exe", ec);
    if (!ec) {
        fs::path cand = exe.parent_path() / "miqusyncd";
        if (fs::exists(cand) && ::access(cand.c_str(), X_OK) == 0) {
            sibling = cand.string();
        }
    }

    pid_t pid = ::fork();
    if (pid < 0) return false;
    if (pid == 0) {
        ::setsid();
        if (!sibling.empty()) {
            ::execl(sibling.c_str(), "miqusyncd", nullptr);
        }
        ::execlp("miqusyncd", "miqusyncd", nullptr);
        ::_exit(127);
    }
    return true;
}

bool SyncIpcClient::connect_or_spawn(IpcCallbacks callbacks) {
    disconnect();
    m_cb = std::move(callbacks);
    std::string path = ipc::get_socket_path();

    int fd = try_connect_socket(path);
    if (fd < 0) {
        spawn_daemon();
        for (int i = 0; i < 30; ++i) {
            std::this_thread::sleep_for(std::chrono::milliseconds(100));
            fd = try_connect_socket(path);
            if (fd >= 0) break;
        }
    }
    if (fd < 0) {
        m_connected = false;
        if (m_cb.on_connection_changed) m_cb.on_connection_changed(false);
        return false;
    }

    m_fd = fd;
    m_running = true;
    m_connected = true;
    if (m_cb.on_connection_changed) m_cb.on_connection_changed(true);
    m_read_thread = std::thread(&SyncIpcClient::read_loop, this);
    request_state();
    return true;
}

void SyncIpcClient::disconnect() {
    m_running = false;
    if (m_fd >= 0) {
        ::shutdown(m_fd, SHUT_RDWR);
        ::close(m_fd);
        m_fd = -1;
    }
    if (m_read_thread.joinable()) m_read_thread.join();
    m_connected = false;
}

void SyncIpcClient::send_cmd(const json::Object& obj) {
    if (m_fd < 0) return;
    std::lock_guard<std::mutex> lock(m_write_mutex);
    ipc::send_json_line(m_fd, obj);
}

void SyncIpcClient::request_state() { send_cmd({{"cmd", "get_state"}}); }
void SyncIpcClient::scan() { send_cmd({{"cmd", "scan"}}); }
void SyncIpcClient::set_discoverable(bool val) { send_cmd({{"cmd", "set_discoverable"}, {"value", val}}); }
void SyncIpcClient::set_auto_clipboard(bool val) { send_cmd({{"cmd", "set_auto_clipboard"}, {"value", val}}); }
void SyncIpcClient::set_focused(bool val) { send_cmd({{"cmd", "set_focused"}, {"value", val}}); }
void SyncIpcClient::shutdown_daemon() { send_cmd({{"cmd", "shutdown"}}); }
void SyncIpcClient::pair(const std::string& session_id) { send_cmd({{"cmd", "pair"}, {"session_id", session_id}}); }
void SyncIpcClient::unpair(const std::string& cert_fp) { send_cmd({{"cmd", "unpair"}, {"cert_fp", cert_fp}}); }

void SyncIpcClient::send_chat(bool target_public, const std::vector<std::string>& targets, const std::string& text) {
    json::Array arr;
    for (const auto& t : targets) arr.push_back(t);
    send_cmd({{"cmd", "send_chat"}, {"target_public", target_public}, {"targets", std::move(arr)}, {"text", text}});
}

void SyncIpcClient::send_file(bool target_public, const std::vector<std::string>& targets,
                              const std::string& path, const std::string& caption) {
    json::Array arr;
    for (const auto& t : targets) arr.push_back(t);
    send_cmd({{"cmd", "send_file"}, {"target_public", target_public}, {"targets", std::move(arr)},
              {"path", path}, {"caption", caption}});
}

void SyncIpcClient::fetch_apps(const std::string& session_id) {
    send_cmd({{"cmd", "fetch_apps"}, {"session_id", session_id}});
}

void SyncIpcClient::launch_app(const std::string& session_id, const std::string& app_id, const std::string& app_name) {
    send_cmd({{"cmd", "launch_app"}, {"session_id", session_id}, {"app_id", app_id}, {"app_name", app_name}});
}

void SyncIpcClient::remote_type(const std::string& session_id, const std::string& text) {
    send_cmd({{"cmd", "remote_type"}, {"session_id", session_id}, {"text", text}});
}

void SyncIpcClient::respond_consent(const std::string& kind, uint64_t req_id, bool accepted) {
    send_cmd({{"cmd", "respond_consent"}, {"kind", kind}, {"req_id", static_cast<int64_t>(req_id)}, {"accepted", accepted}});
}

void SyncIpcClient::dispatch_event(const json::Value& doc) {
    std::string ev = doc.get("event").as_string();
    auto parse_activity = [](const json::Value& v) {
        IpcActivity a;
        a.title = v.get("title").as_string();
        a.body = v.get("body").as_string();
        a.kind = v.get("kind").as_string("system");
        a.scope = v.get("scope").as_string("none");
        a.attach_name = v.get("attach_name").as_string();
        a.attach_meta = v.get("attach_meta").as_string();
        a.device_sub = v.get("device_sub").as_string();
        return a;
    };

    if (ev == "state") {
        DaemonState st;
        st.device_name = doc.get("device_name").as_string();
        st.device_id = doc.get("device_id").as_string();
        st.identity_fp = doc.get("identity_fp").as_string();
        st.tcp_port = static_cast<int>(doc.get("tcp_port").as_int(53319));
        st.trusted_port = static_cast<int>(doc.get("trusted_port").as_int(53320));
        st.udp_port = static_cast<int>(doc.get("udp_port").as_int(53318));
        st.discoverable = doc.get("discoverable").as_bool(true);
        st.auto_clipboard = doc.get("auto_clipboard").as_bool(true);
        for (const auto& p : doc.get("trusted_peers").as_array()) st.trusted_peers.push_back(ipc::peer_from_json(p));
        for (const auto& p : doc.get("nearby_peers").as_array()) st.nearby_peers.push_back(ipc::peer_from_json(p));

        std::vector<IpcActivity> hist;
        for (const auto& h : doc.get("history").as_array()) hist.push_back(parse_activity(h));

        if (m_cb.on_state) m_cb.on_state(st, hist);

        const auto& pp = doc.get("pending_pair");
        if (pp.is_object() && m_cb.on_pair_prompt) {
            m_cb.on_pair_prompt(static_cast<uint64_t>(pp.get("req_id").as_int(0)),
                                pp.get("peer_name").as_string(),
                                pp.get("platform").as_string(),
                                pp.get("sas_code").as_string(),
                                pp.get("peer_fp").as_string());
        }
        const auto& pf = doc.get("pending_file");
        if (pf.is_object() && m_cb.on_file_prompt) {
            m_cb.on_file_prompt(static_cast<uint64_t>(pf.get("req_id").as_int(0)),
                                pf.get("peer_alias").as_string(),
                                pf.get("filename").as_string(),
                                static_cast<uint64_t>(pf.get("size").as_int(0)));
        }
    } else if (ev == "peers") {
        std::vector<PeerInfo> t, n;
        for (const auto& p : doc.get("trusted_peers").as_array()) t.push_back(ipc::peer_from_json(p));
        for (const auto& p : doc.get("nearby_peers").as_array()) n.push_back(ipc::peer_from_json(p));
        if (m_cb.on_peers) m_cb.on_peers(t, n);
    } else if (ev == "settings") {
        if (m_cb.on_settings) {
            m_cb.on_settings(doc.get("discoverable").as_bool(true), doc.get("auto_clipboard").as_bool(true));
        }
    } else if (ev == "activity") {
        if (m_cb.on_activity) m_cb.on_activity(parse_activity(doc));
    } else if (ev == "notice") {
        if (m_cb.on_notice) m_cb.on_notice(doc.get("text").as_string(), doc.get("is_error").as_bool(false));
    } else if (ev == "file_progress") {
        if (m_cb.on_file_progress) {
            m_cb.on_file_progress(doc.get("filename").as_string(),
                                  doc.get("peer_alias").as_string(),
                                  static_cast<uint64_t>(doc.get("done").as_int(0)),
                                  static_cast<uint64_t>(doc.get("total").as_int(0)),
                                  doc.get("is_upload").as_bool(false),
                                  doc.get("finished").as_bool(false),
                                  doc.get("ok").as_bool(false));
        }
    } else if (ev == "apps_result") {
        std::vector<RemoteAppInfo> apps;
        for (const auto& a : doc.get("apps").as_array()) {
            RemoteAppInfo info;
            info.id = a.get("id").as_string();
            info.name = a.get("name").as_string();
            if (!info.id.empty() && !info.name.empty()) apps.push_back(std::move(info));
        }
        if (m_cb.on_apps_result) {
            m_cb.on_apps_result(doc.get("session_id").as_string(),
                                doc.get("ok").as_bool(false),
                                doc.get("error").as_string(),
                                apps);
        }
    } else if (ev == "pair_prompt") {
        if (m_cb.on_pair_prompt) {
            m_cb.on_pair_prompt(static_cast<uint64_t>(doc.get("req_id").as_int(0)),
                                doc.get("peer_name").as_string(),
                                doc.get("platform").as_string(),
                                doc.get("sas_code").as_string(),
                                doc.get("peer_fp").as_string());
        }
    } else if (ev == "file_prompt") {
        if (m_cb.on_file_prompt) {
            m_cb.on_file_prompt(static_cast<uint64_t>(doc.get("req_id").as_int(0)),
                                doc.get("peer_alias").as_string(),
                                doc.get("filename").as_string(),
                                static_cast<uint64_t>(doc.get("size").as_int(0)));
        }
    } else if (ev == "consent_clear") {
        if (m_cb.on_consent_clear) {
            m_cb.on_consent_clear(doc.get("kind").as_string(),
                                  static_cast<uint64_t>(doc.get("req_id").as_int(0)));
        }
    } else if (ev == "pair_done") {
        if (m_cb.on_pair_done) {
            m_cb.on_pair_done(doc.get("ok").as_bool(false),
                              doc.get("peer_alias").as_string(),
                              doc.get("error").as_string());
        }
    }
}

void SyncIpcClient::read_loop() {
    std::string buf;
    char chunk[4096];
    while (m_running.load()) {
        pollfd pfd{};
        pfd.fd = m_fd;
        pfd.events = POLLIN;
        int ret = ::poll(&pfd, 1, 250);
        if (ret < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (ret == 0) continue;

        ssize_t n = ::read(m_fd, chunk, sizeof(chunk));
        if (n <= 0) break;
        buf.append(chunk, static_cast<size_t>(n));

        size_t nl;
        while ((nl = buf.find('\n')) != std::string::npos) {
            std::string line = buf.substr(0, nl);
            buf.erase(0, nl + 1);
            if (line.empty()) continue;
            json::Value doc;
            if (json::parse(line, doc) && doc.is_object()) {
                dispatch_event(doc);
            }
        }
    }
    m_connected = false;
    if (m_running.load() && m_cb.on_connection_changed) {
        m_cb.on_connection_changed(false);
    }
}

} // namespace miqusync
