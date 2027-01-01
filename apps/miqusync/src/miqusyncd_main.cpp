#include "ipc_protocol.hpp"
#include <cstdio>
#include "sync_protocol.hpp"

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <cstring>
#include <deque>
#include <fcntl.h>
#include <filesystem>
#include <fstream>
#include <future>
#include <iostream>
#include <mutex>
#include <poll.h>
#include <sstream>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <thread>
#include <unistd.h>
#include <unordered_map>
#include <vector>

namespace fs = std::filesystem;

namespace {

std::atomic<bool> g_running{true};

void handle_signal(int) {
    g_running = false;
}

std::string format_bytes(uint64_t bytes) {
    const char* units[] = {"B", "KB", "MB", "GB"};
    double val = static_cast<double>(bytes);
    int idx = 0;
    while (val >= 1024.0 && idx < 3) {
        val /= 1024.0;
        ++idx;
    }
    char buf[32];
    if (idx == 0) snprintf(buf, sizeof(buf), "%llu B", static_cast<unsigned long long>(bytes));
    else snprintf(buf, sizeof(buf), "%.1f %s", val, units[idx]);
    return std::string(buf);
}

std::string trim_str(std::string s) {
    size_t a = s.find_first_not_of(" \t\r\n");
    if (a == std::string::npos) return "";
    size_t b = s.find_last_not_of(" \t\r\n");
    return s.substr(a, b - a + 1);
}

bool find_exec(const char* name) {
    const char* path_env = std::getenv("PATH");
    if (!path_env) return false;
    std::stringstream ss(path_env);
    std::string dir;
    while (std::getline(ss, dir, ':')) {
        if (dir.empty()) continue;
        if (::access((dir + "/" + name).c_str(), X_OK) == 0) return true;
    }
    return false;
}

std::string read_cmd_stdout(const std::vector<std::string>& args) {
    int pfd[2];
    if (::pipe(pfd) != 0) return "";
    pid_t pid = ::fork();
    if (pid < 0) {
        ::close(pfd[0]);
        ::close(pfd[1]);
        return "";
    }
    if (pid == 0) {
        ::dup2(pfd[1], STDOUT_FILENO);
        ::close(pfd[0]);
        ::close(pfd[1]);
        int devnull = ::open("/dev/null", O_WRONLY);
        if (devnull >= 0) {
            ::dup2(devnull, STDERR_FILENO);
            ::close(devnull);
        }
        std::vector<char*> argv;
        argv.reserve(args.size() + 1);
        for (const auto& s : args) argv.push_back(const_cast<char*>(s.c_str()));
        argv.push_back(nullptr);
        ::execvp(argv[0], argv.data());
        ::_exit(127);
    }
    ::close(pfd[1]);
    std::string out;
    char buf[4096];
    ssize_t n;
    while ((n = ::read(pfd[0], buf, sizeof(buf))) > 0) {
        out.append(buf, static_cast<size_t>(n));
        if (out.size() > 1024 * 1024) break;
    }
    ::close(pfd[0]);
    int st = 0;
    ::waitpid(pid, &st, 0);
    if (!WIFEXITED(st) || WEXITSTATUS(st) != 0) return "";
    return out;
}

void write_cmd_stdin(const std::vector<std::string>& args, const std::string& data) {
    int pfd[2];
    if (::pipe(pfd) != 0) return;
    pid_t pid = ::fork();
    if (pid < 0) {
        ::close(pfd[0]);
        ::close(pfd[1]);
        return;
    }
    if (pid == 0) {
        ::dup2(pfd[0], STDIN_FILENO);
        ::close(pfd[0]);
        ::close(pfd[1]);
        std::vector<char*> argv;
        argv.reserve(args.size() + 1);
        for (const auto& s : args) argv.push_back(const_cast<char*>(s.c_str()));
        argv.push_back(nullptr);
        ::execvp(argv[0], argv.data());
        ::_exit(127);
    }
    ::close(pfd[0]);
    miqusync::ipc::write_all_fd(pfd[1], data.data(), data.size());
    ::close(pfd[1]);
    int st = 0;
    ::waitpid(pid, &st, 0);
}

std::string get_miquclip_socket_path() {
    const char* rt = std::getenv("XDG_RUNTIME_DIR");
    if (rt && rt[0] != '\0') {
        return std::string(rt) + "/miquclip.sock";
    }
    return "/tmp/miquclip-" + std::to_string(::getuid()) + ".sock";
}

int connect_unix_socket(const std::string& path) {
    int fd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return -1;
    sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    if (path.size() >= sizeof(addr.sun_path)) {
        ::close(fd);
        return -1;
    }
    std::strncpy(addr.sun_path, path.c_str(), sizeof(addr.sun_path) - 1);
    if (::connect(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

bool read_line_timeout(int fd, std::string& out, int timeout_ms, std::string& carry) {
    out.clear();
    while (true) {
        size_t nl = carry.find('\n');
        if (nl != std::string::npos) {
            out = carry.substr(0, nl);
            carry.erase(0, nl + 1);
            return true;
        }
        pollfd pfd{fd, POLLIN, 0};
        int pr = ::poll(&pfd, 1, timeout_ms);
        if (pr <= 0) return false;
        char buf[1024];
        ssize_t n = ::read(fd, buf, sizeof(buf));
        if (n <= 0) return false;
        carry.append(buf, static_cast<size_t>(n));
        if (carry.size() > 64 * 1024 && carry.find('\n') == std::string::npos) return false;
    }
}

bool read_exact_timeout(int fd, std::string& out, size_t len, int timeout_ms, std::string& carry) {
    out.clear();
    out.reserve(len);
    if (!carry.empty()) {
        size_t take = std::min(len, carry.size());
        out.append(carry, 0, take);
        carry.erase(0, take);
    }
    char buf[8192];
    while (out.size() < len) {
        pollfd pfd{fd, POLLIN, 0};
        int pr = ::poll(&pfd, 1, timeout_ms);
        if (pr <= 0) return false;
        size_t need = std::min(sizeof(buf), len - out.size());
        ssize_t n = ::read(fd, buf, need);
        if (n <= 0) return false;
        out.append(buf, static_cast<size_t>(n));
    }
    return true;
}

bool is_text_mime(const std::string& mime) {
    return mime.rfind("text/", 0) == 0 ||
           mime == "UTF8_STRING" ||
           mime == "STRING" ||
           mime == "TEXT";
}

bool miquclip_copy_text(const std::string& text) {
    int fd = connect_unix_socket(get_miquclip_socket_path());
    if (fd < 0) return false;
    std::string header = "COPY 0 " + std::to_string(text.size()) + " text/plain;charset=utf-8\n";
    bool ok = miqusync::ipc::write_all_fd(fd, header.data(), header.size()) &&
              (text.empty() || miqusync::ipc::write_all_fd(fd, text.data(), text.size()));
    std::string reply, carry;
    if (ok) {
        ok = read_line_timeout(fd, reply, 500, carry) && reply.rfind("OK", 0) == 0;
    }
    ::close(fd);
    return ok;
}

std::string get_system_clipboard() {
    // Do NOT pass --no-newline: stripping trailing newlines corrupts hashes and echoes.
    if (std::getenv("WAYLAND_DISPLAY") && find_exec("wl-paste")) {
        return read_cmd_stdout({"wl-paste", "--type", "text/plain"});
    }
    if (std::getenv("DISPLAY") && find_exec("xclip")) {
        return read_cmd_stdout({"xclip", "-o", "-selection", "clipboard"});
    }
    return "";
}

void set_system_clipboard(const std::string& text) {
    // Prefer miquclip daemon directly (no dangling wl-copy process, no duplicate MIME offers).
    if (miquclip_copy_text(text)) {
        return;
    }
    if (std::getenv("WAYLAND_DISPLAY") && find_exec("wl-copy")) {
        write_cmd_stdin({"wl-copy", "--type", "text/plain;charset=utf-8"}, text);
        return;
    }
    if (std::getenv("DISPLAY") && find_exec("xclip")) {
        write_cmd_stdin({"xclip", "-i", "-selection", "clipboard"}, text);
    }
}

std::string truncate_utf8(const std::string& s, size_t max_bytes) {
    if (s.size() <= max_bytes) return s;
    size_t cut = max_bytes;
    // Do not split a multi-byte UTF-8 sequence.
    while (cut > 0 && (static_cast<unsigned char>(s[cut]) & 0xC0) == 0x80) {
        --cut;
    }
    if (cut == 0) cut = max_bytes;
    return s.substr(0, cut) + "…";
}

void send_desktop_notify(const std::string& title, const std::string& body) {
    std::string safe_title = truncate_utf8(title, 80);
    std::string safe_body = truncate_utf8(body, 240);
    std::thread([safe_title, safe_body]() {
        pid_t pid = ::fork();
        if (pid == 0) {
            int devnull_in = ::open("/dev/null", O_RDONLY);
            if (devnull_in >= 0) {
                ::dup2(devnull_in, STDIN_FILENO);
                ::close(devnull_in);
            }
            int devnull_out = ::open("/dev/null", O_WRONLY);
            if (devnull_out >= 0) {
                ::dup2(devnull_out, STDOUT_FILENO);
                ::dup2(devnull_out, STDERR_FILENO);
                ::close(devnull_out);
            }
            ::execlp("notify-send", "notify-send", "-a", "MiquSync", "-u", "normal",
                     "--", safe_title.c_str(), safe_body.c_str(), nullptr);
            ::_exit(127);
        } else if (pid > 0) {
            int st = 0;
            ::waitpid(pid, &st, 0);
        }
    }).detach();
}

struct DaemonConfig {
    int udp_port = 53318;
    int tcp_port = 53319;
    bool auto_accept_files = true;
    bool sync_clipboard = true;
    std::string download_dir = "~/Downloads/MiquSync";
};

DaemonConfig load_daemon_config() {
    DaemonConfig cfg;
    const char* xdg = std::getenv("XDG_CONFIG_HOME");
    const char* home = std::getenv("HOME");
    std::string user_path = (xdg && *xdg)
                                ? (std::string(xdg) + "/miqusync/miqusync.conf")
                                : ((home && *home) ? (std::string(home) + "/.config/miqusync/miqusync.conf") : "");
    std::string path = (!user_path.empty() && fs::exists(user_path)) ? user_path : "/usr/share/miqusync/miqusync.conf";
    if (!fs::exists(path)) return cfg;

    std::ifstream ifs(path);
    std::string line;
    while (std::getline(ifs, line)) {
        size_t hash_pos = line.find('#');
        if (hash_pos != std::string::npos) line = line.substr(0, hash_pos);
        line = trim_str(line);
        if (line.empty() || line[0] == '[') continue;
        size_t eq = line.find('=');
        if (eq == std::string::npos) continue;
        std::string key = trim_str(line.substr(0, eq));
        std::string val = trim_str(line.substr(eq + 1));
        if (key == "udp_port") { try { cfg.udp_port = std::stoi(val); } catch (const std::exception& e) { std::fprintf(stderr, "[miqusyncd_main] Ignored error: %s\n", e.what()); } }
        else if (key == "tcp_port") { try { cfg.tcp_port = std::stoi(val); } catch (const std::exception& e) { std::fprintf(stderr, "[miqusyncd_main] Ignored error: %s\n", e.what()); } }
        else if (key == "auto_accept_files") cfg.auto_accept_files = (val == "true" || val == "1");
        else if (key == "sync_clipboard") cfg.sync_clipboard = (val == "true" || val == "1");
        else if (key == "download_dir" && !val.empty()) cfg.download_dir = val;
    }
    return cfg;
}

class MiquSyncDaemon {
public:
    explicit MiquSyncDaemon(const DaemonConfig& cfg)
        : m_cfg(cfg), m_auto_clipboard(cfg.sync_clipboard) {}

    ~MiquSyncDaemon() {
        stop();
    }

    bool start() {
        std::signal(SIGPIPE, SIG_IGN);

        // Setup Unix domain socket first (single-instance lock!)
        m_sock_path = miqusync::ipc::get_socket_path();
        if (is_existing_daemon_alive(m_sock_path)) {
            std::cerr << "[miqusyncd] Already running at " << m_sock_path << "\n";
            return false;
        }
        ::unlink(m_sock_path.c_str());

        m_listen_fd = ::socket(AF_UNIX, SOCK_STREAM, 0);
        if (m_listen_fd < 0) {
            std::cerr << "[miqusyncd] Failed to create IPC socket\n";
            return false;
        }
        sockaddr_un addr{};
        addr.sun_family = AF_UNIX;
        std::strncpy(addr.sun_path, m_sock_path.c_str(), sizeof(addr.sun_path) - 1);
        if (::bind(m_listen_fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
            std::cerr << "[miqusyncd] Failed to bind " << m_sock_path << ": " << std::strerror(errno) << "\n";
            ::close(m_listen_fd);
            m_listen_fd = -1;
            return false;
        }
        ::chmod(m_sock_path.c_str(), 0600);
        if (::listen(m_listen_fd, 16) < 0) {
            ::close(m_listen_fd);
            m_listen_fd = -1;
            return false;
        }

        // Start SyncEngine
        miqusync::ProtocolCallbacks cbs;
        cbs.on_peers_changed = [this]() { broadcast_peers(); };

        cbs.on_chat_received = [this](const std::string& peer_alias, const std::string& scope,
                                      const std::string& text, bool is_trusted) {
            std::string ui_scope = is_trusted ? "trusted" : (scope == "private" ? "private" : "public");
            record_and_broadcast_activity(peer_alias, text, "received", ui_scope, "", "", "");
            if (!has_focused_client()) {
                std::string sender = is_trusted ? peer_alias : (peer_alias + " (Nearby)");
                send_desktop_notify(sender, text);
            }
        };

        cbs.on_clipboard_received = [this](const std::string&, const std::string&,
                                           const std::string& hash, const std::string& text) {
            if (!m_auto_clipboard.load()) return;
            {
                std::lock_guard<std::mutex> lock(m_clip_mutex);
                if (hash == m_last_clip_hash) return;
                m_last_clip_hash = hash;
            }
            set_system_clipboard(text);
        };

        cbs.on_file_progress = [this](const std::string& filename, const std::string& peer_alias,
                                      const std::string& scope, uint64_t done, uint64_t total,
                                      bool is_upload, bool finished, bool ok, bool is_trusted) {
            miqusync::json::Object ev;
            ev["event"] = "file_progress";
            ev["filename"] = filename;
            ev["peer_alias"] = peer_alias;
            ev["done"] = done;
            ev["total"] = total;
            ev["is_upload"] = is_upload;
            ev["finished"] = finished;
            ev["ok"] = ok;
            broadcast_event(ev);

            if (finished && !ok) {
                broadcast_notice("Transfer failed: " + filename + " (" + peer_alias + ")", true);
            } else if (finished && !is_upload) {
                std::string ui_scope = is_trusted ? "trusted" : (scope == "private" ? "private" : "public");
                record_and_broadcast_activity(peer_alias, "", "received", ui_scope, filename, format_bytes(total), "");
                if (!has_focused_client()) {
                    std::string sender = is_trusted ? peer_alias : (peer_alias + " (Nearby)");
                    send_desktop_notify("File from " + sender, filename + " (" + format_bytes(total) + ")");
                }
            }
        };

        cbs.on_confirm_pair = [this](const std::string& peer_name, const std::string& platform,
                                     const std::string& sas_code, const std::string& peer_fp) -> bool {
            uint64_t req_id = ++m_req_seq;
            auto decision = std::make_shared<std::promise<bool>>();
            auto fut = decision->get_future();
            auto resolved = std::make_shared<std::atomic<bool>>(false);

            miqusync::json::Object prompt;
            prompt["event"] = "pair_prompt";
            prompt["req_id"] = req_id;
            prompt["peer_name"] = peer_name;
            prompt["platform"] = platform;
            prompt["sas_code"] = sas_code;
            prompt["peer_fp"] = peer_fp;
            {
                std::lock_guard<std::mutex> lock(m_consent_mutex);
                m_pending_pair_json = prompt;
                m_pending_pair_id = req_id;
                m_pending_pair_cb = [decision, resolved](bool acc) {
                    if (!resolved->exchange(true)) decision->set_value(acc);
                };
            }
            broadcast_event(prompt);
            send_desktop_notify("MiquSync: Pair Request",
                                peer_name + " — code " + miqusync::SyncEngine::format_sas_code(sas_code));

            bool accepted = false;
            if (fut.wait_for(std::chrono::seconds(60)) == std::future_status::ready) {
                accepted = fut.get();
            }
            {
                std::lock_guard<std::mutex> lock(m_consent_mutex);
                if (m_pending_pair_id == req_id) {
                    m_pending_pair_id = 0;
                    m_pending_pair_cb = nullptr;
                    m_pending_pair_json.clear();
                }
            }
            broadcast_event({{"event", "consent_clear"}, {"kind", "pair"}, {"req_id", req_id}});
            return accepted;
        };

        cbs.on_confirm_incoming_file = [this](const std::string& peer_alias, const std::string& filename,
                                              uint64_t size_bytes) -> bool {
            uint64_t req_id = ++m_req_seq;
            auto decision = std::make_shared<std::promise<bool>>();
            auto fut = decision->get_future();
            auto resolved = std::make_shared<std::atomic<bool>>(false);

            miqusync::json::Object prompt;
            prompt["event"] = "file_prompt";
            prompt["req_id"] = req_id;
            prompt["peer_alias"] = peer_alias;
            prompt["filename"] = filename;
            prompt["size"] = size_bytes;
            {
                std::lock_guard<std::mutex> lock(m_consent_mutex);
                m_pending_file_json = prompt;
                m_pending_file_id = req_id;
                m_pending_file_cb = [decision, resolved](bool acc) {
                    if (!resolved->exchange(true)) decision->set_value(acc);
                };
            }
            broadcast_event(prompt);
            send_desktop_notify("MiquSync: Incoming File",
                                peer_alias + " sent " + filename + " (" + format_bytes(size_bytes) + ")");

            bool accepted = false;
            if (fut.wait_for(std::chrono::seconds(60)) == std::future_status::ready) {
                accepted = fut.get();
            }
            {
                std::lock_guard<std::mutex> lock(m_consent_mutex);
                if (m_pending_file_id == req_id) {
                    m_pending_file_id = 0;
                    m_pending_file_cb = nullptr;
                    m_pending_file_json.clear();
                }
            }
            broadcast_event({{"event", "consent_clear"}, {"kind", "file"}, {"req_id", req_id}});
            return accepted;
        };

        cbs.on_log = [this](const std::string& msg) {
            std::cerr << "[miqusyncd] " << msg << "\n";
            if (msg.rfind("Paired ", 0) == 0 || msg.rfind("Pairing ", 0) == 0 ||
                msg.rfind("Blocked ", 0) == 0 || msg.rfind("Declined ", 0) == 0) {
                broadcast_notice(msg, false);
            }
        };

        m_sync.set_auto_accept_files(m_cfg.auto_accept_files);
        if (!m_sync.start(m_cfg.udp_port, m_cfg.tcp_port, m_cfg.download_dir, std::move(cbs))) {
            std::cerr << "[miqusyncd] Failed to start SyncEngine\n";
            return false;
        }

        std::cerr << "[miqusyncd] Running (Nearby :" << m_sync.tcp_port()
                  << " · Trusted mTLS :" << m_sync.trusted_port()
                  << " · IPC " << m_sock_path << ")\n";

        m_clip_thread = std::thread(&MiquSyncDaemon::clipboard_loop, this);
        return true;
    }

    void run_loop() {
        while (g_running.load()) {
            pollfd pfd{};
            pfd.fd = m_listen_fd;
            pfd.events = POLLIN;
            int ret = ::poll(&pfd, 1, 250);
            if (ret <= 0) continue;

            int client_fd = ::accept(m_listen_fd, nullptr, nullptr);
            if (client_fd < 0) continue;

            {
                std::lock_guard<std::mutex> lock(m_clients_mutex);
                m_clients.push_back({client_fd, false});
            }
            std::thread(&MiquSyncDaemon::handle_client, this, client_fd).detach();
        }
    }

    void stop() {
        g_running = false;
        if (m_listen_fd >= 0) {
            ::shutdown(m_listen_fd, SHUT_RDWR);
            ::close(m_listen_fd);
            m_listen_fd = -1;
        }
        if (!m_sock_path.empty()) {
            ::unlink(m_sock_path.c_str());
        }
        if (m_clip_thread.joinable()) m_clip_thread.join();
        m_sync.stop();
        {
            std::lock_guard<std::mutex> lock(m_clients_mutex);
            for (const auto& c : m_clients) ::close(c.fd);
            m_clients.clear();
        }
    }

private:
    struct ClientConn {
        int fd = -1;
        bool focused = false;
    };

    static bool is_existing_daemon_alive(const std::string& path) {
        if (!fs::exists(path)) return false;
        int fd = ::socket(AF_UNIX, SOCK_STREAM, 0);
        if (fd < 0) return false;
        sockaddr_un addr{};
        addr.sun_family = AF_UNIX;
        std::strncpy(addr.sun_path, path.c_str(), sizeof(addr.sun_path) - 1);
        bool ok = (::connect(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) == 0);
        ::close(fd);
        return ok;
    }

    bool has_focused_client() {
        std::lock_guard<std::mutex> lock(m_clients_mutex);
        for (const auto& c : m_clients) {
            if (c.focused) return true;
        }
        return false;
    }

    void set_client_focused(int fd, bool focused) {
        std::lock_guard<std::mutex> lock(m_clients_mutex);
        for (auto& c : m_clients) {
            if (c.fd == fd) {
                c.focused = focused;
                break;
            }
        }
    }

    void remove_client(int fd) {
        {
            std::lock_guard<std::mutex> lock(m_clients_mutex);
            m_clients.erase(
                std::remove_if(m_clients.begin(), m_clients.end(),
                               [fd](const ClientConn& c) { return c.fd == fd; }),
                m_clients.end());
        }
        ::close(fd);
    }

    void broadcast_event(const miqusync::json::Object& obj) {
        std::string line = miqusync::json::Value(obj).dump();
        line.push_back('\n');
        std::lock_guard<std::mutex> lock(m_clients_mutex);
        std::lock_guard<std::mutex> wlock(m_write_mutex);
        for (auto it = m_clients.begin(); it != m_clients.end();) {
            if (!miqusync::ipc::write_all_fd(it->fd, line.data(), line.size())) {
                ::close(it->fd);
                it = m_clients.erase(it);
            } else {
                ++it;
            }
        }
    }

    void send_to_client(int fd, const miqusync::json::Object& obj) {
        std::lock_guard<std::mutex> wlock(m_write_mutex);
        miqusync::ipc::send_json_line(fd, obj);
    }

    void broadcast_notice(const std::string& text, bool is_error) {
        broadcast_event({{"event", "notice"}, {"text", text}, {"is_error", is_error}});
    }

    void broadcast_peers() {
        miqusync::json::Array t_arr, n_arr;
        for (const auto& p : m_sync.get_trusted_peers()) t_arr.push_back(miqusync::ipc::peer_to_json(p));
        for (const auto& p : m_sync.get_nearby_peers()) n_arr.push_back(miqusync::ipc::peer_to_json(p));
        miqusync::json::Object ev;
        ev["event"] = "peers";
        ev["trusted_peers"] = std::move(t_arr);
        ev["nearby_peers"] = std::move(n_arr);
        broadcast_event(ev);
    }

    void record_and_broadcast_activity(const std::string& title, const std::string& body,
                                       const std::string& kind, const std::string& scope,
                                       const std::string& attach_name, const std::string& attach_meta,
                                       const std::string& device_sub) {
        miqusync::json::Object ev;
        ev["event"] = "activity";
        ev["title"] = title;
        ev["body"] = body;
        ev["kind"] = kind;
        ev["scope"] = scope;
        ev["attach_name"] = attach_name;
        ev["attach_meta"] = attach_meta;
        ev["device_sub"] = device_sub;
        {
            std::lock_guard<std::mutex> lock(m_history_mutex);
            m_history.push_back(ev);
            while (m_history.size() > 100) m_history.pop_front();
        }
        broadcast_event(ev);
    }

    void send_full_state(int fd) {
        miqusync::json::Array t_arr, n_arr, h_arr;
        for (const auto& p : m_sync.get_trusted_peers()) t_arr.push_back(miqusync::ipc::peer_to_json(p));
        for (const auto& p : m_sync.get_nearby_peers()) n_arr.push_back(miqusync::ipc::peer_to_json(p));
        {
            std::lock_guard<std::mutex> lock(m_history_mutex);
            for (const auto& h : m_history) h_arr.push_back(h);
        }

        miqusync::json::Object st;
        st["event"] = "state";
        st["device_name"] = m_sync.device_name();
        st["device_id"] = m_sync.device_id();
        st["identity_fp"] = m_sync.identity_fp();
        st["tcp_port"] = m_sync.tcp_port();
        st["trusted_port"] = m_sync.trusted_port();
        st["udp_port"] = m_sync.udp_port();
        st["discoverable"] = m_sync.is_nearby_discoverable();
        st["auto_clipboard"] = m_auto_clipboard.load();
        st["trusted_peers"] = std::move(t_arr);
        st["nearby_peers"] = std::move(n_arr);
        st["history"] = std::move(h_arr);

        {
            std::lock_guard<std::mutex> lock(m_consent_mutex);
            if (!m_pending_pair_json.empty()) st["pending_pair"] = m_pending_pair_json;
            if (!m_pending_file_json.empty()) st["pending_file"] = m_pending_file_json;
        }
        send_to_client(fd, st);
    }

    bool find_peer_by_session_id(const std::string& sid, miqusync::PeerInfo& out) {
        for (const auto& p : m_sync.get_trusted_peers()) {
            if (p.session_id == sid) { out = p; return true; }
        }
        for (const auto& p : m_sync.get_nearby_peers()) {
            if (p.session_id == sid) { out = p; return true; }
        }
        return false;
    }

    void handle_command(int fd, const miqusync::json::Value& msg) {
        std::string cmd = msg.get("cmd").as_string();
        if (cmd == "get_state") {
            send_full_state(fd);
        } else if (cmd == "scan") {
            m_sync.trigger_announce();
            broadcast_notice("Scanning Wi-Fi for paired and nearby devices...", false);
        } else if (cmd == "set_discoverable") {
            bool val = msg.get("value").as_bool(true);
            m_sync.set_nearby_discoverable(val);
            broadcast_peers();
            broadcast_event({{"event", "settings"}, {"discoverable", val}, {"auto_clipboard", m_auto_clipboard.load()}});
            broadcast_notice(val ? "Visible to Nearby devices on Wi-Fi."
                                 : "Stealth mode on: hidden from Nearby broadcasts.", false);
        } else if (cmd == "set_auto_clipboard") {
            bool val = msg.get("value").as_bool(true);
            m_auto_clipboard = val;
            broadcast_event({{"event", "settings"}, {"discoverable", m_sync.is_nearby_discoverable()}, {"auto_clipboard", val}});
            broadcast_notice(val ? "Auto clipboard sync enabled (My Devices only)."
                                 : "Auto clipboard sync paused.", false);
        } else if (cmd == "pair") {
            std::string sid = msg.get("session_id").as_string();
            miqusync::PeerInfo peer;
            if (!find_peer_by_session_id(sid, peer)) {
                broadcast_event({{"event", "pair_done"}, {"ok", false}, {"peer_alias", sid}, {"error", "Peer not found"}});
                return;
            }
            std::thread([this, peer]() {
                std::string err;
                bool ok = m_sync.pair_with_peer(peer, err);
                broadcast_event({{"event", "pair_done"}, {"ok", ok}, {"peer_alias", peer.alias}, {"error", err}});
            }).detach();
        } else if (cmd == "unpair") {
            std::string fp = msg.get("cert_fp").as_string();
            if (m_sync.unpair_device(fp)) {
                broadcast_notice("Unpaired device and revoked mTLS trust.", false);
            }
        } else if (cmd == "send_chat") {
            bool is_pub = msg.get("target_public").as_bool(true);
            std::string text = msg.get("text").as_string();
            if (text.empty()) return;
            std::vector<std::string> sids;
            for (const auto& s : msg.get("targets").as_array()) sids.push_back(s.as_string());

            std::thread([this, is_pub, text, sids]() {
                if (is_pub) {
                    bool ok = m_sync.broadcast_chat_nearby(text) > 0;
                    if (ok) record_and_broadcast_activity("All Nearby", text, "sent", "public", "", "", "");
                    else broadcast_notice("No Nearby devices online.", true);
                    return;
                }
                std::string title, scope = "private";
                bool any_ok = false;
                for (size_t i = 0; i < sids.size(); ++i) {
                    miqusync::PeerInfo p;
                    if (!find_peer_by_session_id(sids[i], p)) continue;
                    if (i > 0) title += ", ";
                    title += p.alias;
                    if (sids.size() == 1 && p.is_trusted) scope = "trusted";
                    else if (sids.size() > 1) scope = "multi";
                    if (m_sync.send_chat(p, text, p.is_trusted ? "private" : (sids.size() == 1 ? "private" : "public"))) {
                        any_ok = true;
                    }
                }
                if (any_ok) record_and_broadcast_activity(title, text, "sent", scope, "", "", "");
                else broadcast_notice("Failed to deliver message.", true);
            }).detach();
        } else if (cmd == "send_file") {
            bool is_pub = msg.get("target_public").as_bool(true);
            std::string path = msg.get("path").as_string();
            std::string caption = msg.get("caption").as_string();
            std::vector<std::string> sids;
            for (const auto& s : msg.get("targets").as_array()) sids.push_back(s.as_string());

            std::thread([this, is_pub, path, caption, sids]() {
                std::string fname = fs::path(path).filename().string();
                std::error_code ec;
                auto sz = fs::file_size(path, ec);
                std::string meta = ec ? "File" : format_bytes(sz);
                std::string err;
                if (is_pub) {
                    int n = m_sync.broadcast_file_nearby(path, err);
                    if (n > 0) record_and_broadcast_activity("All Nearby", caption, "sent", "public", fname, meta, "");
                    else broadcast_notice("File send failed: " + (err.empty() ? "No Nearby devices" : err), true);
                    return;
                }
                std::string title, scope = "private";
                bool any_ok = false;
                for (size_t i = 0; i < sids.size(); ++i) {
                    miqusync::PeerInfo p;
                    if (!find_peer_by_session_id(sids[i], p)) continue;
                    if (i > 0) title += ", ";
                    title += p.alias;
                    if (sids.size() == 1 && p.is_trusted) scope = "trusted";
                    else if (sids.size() > 1) scope = "multi";
                    if (m_sync.send_file(p, path, err, p.is_trusted ? "private" : (sids.size() == 1 ? "private" : "public"))) {
                        any_ok = true;
                    }
                }
                if (any_ok) record_and_broadcast_activity(title, caption, "sent", scope, fname, meta, "");
                else broadcast_notice("File send failed: " + err, true);
            }).detach();
        } else if (cmd == "fetch_apps") {
            std::string sid = msg.get("session_id").as_string();
            miqusync::PeerInfo p;
            if (!find_peer_by_session_id(sid, p)) {
                send_to_client(fd, {{"event", "apps_result"}, {"session_id", sid}, {"ok", false}, {"error", "Peer not found"}});
                return;
            }
            std::thread([this, fd, p]() {
                std::vector<miqusync::RemoteAppInfo> apps;
                std::string err;
                bool ok = m_sync.fetch_remote_apps(p, apps, err);
                miqusync::json::Array arr;
                for (const auto& a : apps) arr.push_back(miqusync::json::Object{{"id", a.id}, {"name", a.name}});
                miqusync::json::Object ev;
                ev["event"] = "apps_result";
                ev["session_id"] = p.session_id;
                ev["ok"] = ok;
                ev["error"] = err;
                ev["apps"] = std::move(arr);
                broadcast_event(ev);
            }).detach();
        } else if (cmd == "launch_app") {
            std::string sid = msg.get("session_id").as_string();
            std::string app_id = msg.get("app_id").as_string();
            std::string app_name = msg.get("app_name").as_string(app_id);
            miqusync::PeerInfo p;
            if (!find_peer_by_session_id(sid, p)) return;
            std::thread([this, p, app_id, app_name]() {
                std::string err;
                bool ok = m_sync.launch_remote_app(p, app_id, err);
                if (ok) record_and_broadcast_activity(p.alias, "Launched " + app_name, "sent", "trusted", "", "", "");
                else broadcast_notice("Launch failed on " + p.alias + ": " + err, true);
            }).detach();
        } else if (cmd == "remote_type") {
            std::string sid = msg.get("session_id").as_string();
            std::string text = msg.get("text").as_string();
            miqusync::PeerInfo p;
            if (!find_peer_by_session_id(sid, p)) return;
            std::thread([this, p, text]() {
                std::string err;
                if (m_sync.send_remote_type(p, text, "private", err)) {
                    record_and_broadcast_activity(p.alias, "Typed: " + text, "sent", "trusted", "", "", "");
                } else {
                    broadcast_notice("Remote type failed on " + p.alias + ": " + err, true);
                }
            }).detach();
        } else if (cmd == "respond_consent") {
            std::string kind = msg.get("kind").as_string();
            uint64_t req_id = static_cast<uint64_t>(msg.get("req_id").as_int(0));
            bool accepted = msg.get("accepted").as_bool(false);
            std::function<void(bool)> cb;
            {
                std::lock_guard<std::mutex> lock(m_consent_mutex);
                if (kind == "pair" && m_pending_pair_id == req_id && m_pending_pair_cb) {
                    cb = std::move(m_pending_pair_cb);
                    m_pending_pair_cb = nullptr;
                } else if (kind == "file" && m_pending_file_id == req_id && m_pending_file_cb) {
                    cb = std::move(m_pending_file_cb);
                    m_pending_file_cb = nullptr;
                }
            }
            if (cb) cb(accepted);
        } else if (cmd == "set_focused") {
            set_client_focused(fd, msg.get("value").as_bool(false));
        } else if (cmd == "shutdown") {
            std::cerr << "[miqusyncd] Shutdown requested via IPC\n";
            g_running = false;
            if (m_listen_fd >= 0) {
                ::shutdown(m_listen_fd, SHUT_RDWR);
            }
        }
    }

    void handle_client(int fd) {
        std::string buf;
        char chunk[4096];
        while (g_running.load()) {
            pollfd pfd{};
            pfd.fd = fd;
            pfd.events = POLLIN;
            int ret = ::poll(&pfd, 1, 250);
            if (ret < 0) {
                if (errno == EINTR) continue;
                break;
            }
            if (ret == 0) continue;

            ssize_t n = ::read(fd, chunk, sizeof(chunk));
            if (n <= 0) break;
            buf.append(chunk, static_cast<size_t>(n));

            size_t nl;
            while ((nl = buf.find('\n')) != std::string::npos) {
                std::string line = buf.substr(0, nl);
                buf.erase(0, nl + 1);
                if (line.empty()) continue;
                miqusync::json::Value doc;
                if (miqusync::json::parse(line, doc) && doc.is_object()) {
                    handle_command(fd, doc);
                }
            }
        }
        remove_client(fd);
    }

    bool has_online_trusted_peer() {
        for (const auto& p : m_sync.get_trusted_peers()) {
            if (p.online) return true;
        }
        return false;
    }

    void publish_local_clipboard(const std::string& clip) {
        if (clip.empty() || !m_auto_clipboard.load()) return;
        std::string hash = miqusync::SyncEngine::fnv1a_hex(clip);
        {
            std::lock_guard<std::mutex> lock(m_clip_mutex);
            if (hash == m_last_clip_hash) return;
            m_last_clip_hash = hash;
        }
        if (!has_online_trusted_peer()) return;
        m_sync.broadcast_clipboard(clip, hash);
    }

    void seed_clipboard_baseline() {
        {
            std::lock_guard<std::mutex> lock(m_clip_mutex);
            if (!m_last_clip_hash.empty()) return;
        }
        std::string initial = get_system_clipboard();
        if (initial.empty()) return;
        std::string hash = miqusync::SyncEngine::fnv1a_hex(initial);
        std::lock_guard<std::mutex> lock(m_clip_mutex);
        if (m_last_clip_hash.empty()) {
            m_last_clip_hash = hash;
        }
    }

    // Returns true if miquclip accepted WATCH (even if connection later dropped).
    // Returns false if miquclip is absent or too old to support WATCH.
    bool run_miquclip_watch() {
        int fd = connect_unix_socket(get_miquclip_socket_path());
        if (fd < 0) return false;
        const char* req = "WATCH\n";
        if (!miqusync::ipc::write_all_fd(fd, req, 6)) {
            ::close(fd);
            return false;
        }
        std::string reply, carry;
        if (!read_line_timeout(fd, reply, 500, carry) || reply != "OK") {
            ::close(fd);
            return false;
        }

        std::cerr << "[miqusyncd] Subscribed to miquclip WATCH (event-driven clipboard sync)\n";

        while (g_running.load()) {
            if (carry.find('\n') == std::string::npos) {
                pollfd pfd{fd, POLLIN, 0};
                int pr = ::poll(&pfd, 1, 250);
                if (pr < 0) {
                    if (errno == EINTR) continue;
                    break;
                }
                if (pr == 0) continue;
                if (pfd.revents & (POLLHUP | POLLERR | POLLNVAL)) break;
                char buf[4096];
                ssize_t n = ::read(fd, buf, sizeof(buf));
                if (n <= 0) break;
                carry.append(buf, static_cast<size_t>(n));
            }

            while (carry.find('\n') != std::string::npos) {
                std::string header;
                if (!read_line_timeout(fd, header, 1000, carry)) {
                    ::close(fd);
                    return true;
                }
                if (header.rfind("CLIP ", 0) != 0) continue;
                size_t sp1 = header.find(' ', 5);
                if (sp1 == std::string::npos) continue;
                size_t len = 0;
                try {
                    len = std::stoull(header.substr(5, sp1 - 5));
                } catch (...) {
                    ::close(fd);
                    return true;
                }
                std::string mime = header.substr(sp1 + 1);
                if (len > 1024 * 1024) {
                    // Drain oversized clip safely or reconnect
                    ::close(fd);
                    return true;
                }
                std::string payload;
                if (!read_exact_timeout(fd, payload, len, 2000, carry)) {
                    ::close(fd);
                    return true;
                }
                if (is_text_mime(mime)) {
                    publish_local_clipboard(payload);
                }
            }
        }
        ::close(fd);
        return true;
    }

    // Event-driven fallback using `wl-paste --watch` (only if miquclip WATCH is unavailable).
    bool run_wl_paste_watch_fallback() {
        if (!std::getenv("WAYLAND_DISPLAY") || !find_exec("wl-paste")) return false;
        seed_clipboard_baseline();

        std::string sock_path = get_miquclip_socket_path();
        struct stat st_init{};
        bool had_sock = (::stat(sock_path.c_str(), &st_init) == 0);
        ino_t init_ino = had_sock ? st_init.st_ino : 0;

        int pfd[2];
        if (::pipe(pfd) != 0) return false;
        pid_t pid = ::fork();
        if (pid < 0) {
            ::close(pfd[0]);
            ::close(pfd[1]);
            return false;
        }
        if (pid == 0) {
            ::dup2(pfd[1], STDOUT_FILENO);
            ::close(pfd[0]);
            ::close(pfd[1]);
            int devnull = ::open("/dev/null", O_WRONLY);
            if (devnull >= 0) {
                ::dup2(devnull, STDERR_FILENO);
                ::close(devnull);
            }
            ::execlp("wl-paste", "wl-paste", "--type", "text/plain", "--watch", "echo", "C", nullptr);
            ::_exit(127);
        }
        ::close(pfd[1]);

        std::string carry;
        auto last_probe = std::chrono::steady_clock::now();
        while (g_running.load()) {
            pollfd fds{pfd[0], POLLIN, 0};
            int pr = ::poll(&fds, 1, 250);
            if (pr < 0) {
                if (errno == EINTR) continue;
                break;
            }
            if (pr > 0) {
                if (fds.revents & (POLLHUP | POLLERR | POLLNVAL)) break;
                char buf[256];
                ssize_t n = ::read(pfd[0], buf, sizeof(buf));
                if (n <= 0) break;
                carry.append(buf, static_cast<size_t>(n));
                if (carry.find('\n') != std::string::npos) {
                    carry.clear();
                    if (m_auto_clipboard.load() && has_online_trusted_peer()) {
                        publish_local_clipboard(get_system_clipboard());
                    }
                }
            } else {
                auto now = std::chrono::steady_clock::now();
                if (now - last_probe >= std::chrono::seconds(5)) {
                    last_probe = now;
                    // Re-try miquclip WATCH only if miquclip.sock appeared or was replaced (new inode).
                    struct stat st_now{};
                    if (::stat(sock_path.c_str(), &st_now) == 0 && (!had_sock || st_now.st_ino != init_ino)) {
                        break;
                    }
                }
            }
        }

        ::close(pfd[0]);
        ::kill(pid, SIGTERM);
        int st = 0;
        ::waitpid(pid, &st, 0);
        return true;
    }

    void clipboard_loop() {
        while (g_running.load()) {
            if (run_miquclip_watch()) {
                for (int i = 0; i < 10 && g_running.load(); ++i) {
                    std::this_thread::sleep_for(std::chrono::milliseconds(100));
                }
                continue;
            }
            if (run_wl_paste_watch_fallback()) {
                for (int i = 0; i < 15 && g_running.load(); ++i) {
                    std::this_thread::sleep_for(std::chrono::milliseconds(100));
                }
                continue;
            }
            // X11-only fallback (no Wayland and no miquclip).
            seed_clipboard_baseline();
            for (int i = 0; i < 15 && g_running.load(); ++i) {
                std::this_thread::sleep_for(std::chrono::milliseconds(100));
            }
            if (!g_running.load() || !m_auto_clipboard.load() || !has_online_trusted_peer()) continue;
            publish_local_clipboard(get_system_clipboard());
        }
    }

    DaemonConfig m_cfg;
    miqusync::SyncEngine m_sync;
    std::string m_sock_path;
    int m_listen_fd = -1;
    std::atomic<bool> m_auto_clipboard{true};
    std::atomic<uint64_t> m_req_seq{0};

    std::mutex m_clip_mutex;
    std::string m_last_clip_hash;
    std::thread m_clip_thread;

    std::mutex m_clients_mutex;
    std::mutex m_write_mutex;
    std::vector<ClientConn> m_clients;

    std::mutex m_history_mutex;
    std::deque<miqusync::json::Object> m_history;

    std::mutex m_consent_mutex;
    uint64_t m_pending_pair_id = 0;
    miqusync::json::Object m_pending_pair_json;
    std::function<void(bool)> m_pending_pair_cb;
    uint64_t m_pending_file_id = 0;
    miqusync::json::Object m_pending_file_json;
    std::function<void(bool)> m_pending_file_cb;
};

} // namespace

int main(int argc, char* argv[]) {
    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--help" || arg == "-h") {
            std::cout << "miqusyncd — Background daemon for MiquSync (Nearby LAN + Trusted mTLS)\n";
            return 0;
        }
    }

    std::signal(SIGINT, handle_signal);
    std::signal(SIGTERM, handle_signal);

    DaemonConfig cfg = load_daemon_config();
    MiquSyncDaemon daemon(cfg);
    if (!daemon.start()) {
        return 1;
    }
    daemon.run_loop();
    daemon.stop();
    return 0;
}
