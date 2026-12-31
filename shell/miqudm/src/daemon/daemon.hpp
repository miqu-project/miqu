#pragma once

#include "types.hpp"
#include "pam_service.hpp"
#include <string>
#include <vector>
#include <atomic>
#include <chrono>
#include <memory>
#include <sys/types.h>

namespace miqudm {

class Daemon {
public:
    Daemon();
    ~Daemon();

    bool init();
    void run();
    void stop();

private:
    struct ClientState {
        std::string buffer;
        uid_t peer_uid = static_cast<uid_t>(-1);
        std::string authenticated_user;
        std::unique_ptr<PamService> authenticated_pam;
        int failed_auths = 0;
        std::chrono::steady_clock::time_point auth_blocked_until{};
    };

    bool setup_ipc_socket();
    void cleanup_ipc_socket();

    void start_greeter();
    void stop_greeter();

    void handle_client_message(int client_fd, ClientState& client, const std::string& line);
    bool is_peer_authorized(uid_t peer_uid) const;

    std::string m_socket_path = "/run/miqudm/socket";
    int m_server_fd = -1;
    pid_t m_greeter_pid = -1;
    uid_t m_greeter_uid = static_cast<uid_t>(-1);
    gid_t m_greeter_gid = static_cast<gid_t>(-1);
    pid_t m_user_session_pid = -1;

    std::atomic<bool> m_running{false};
    int m_global_failed_auths = 0;
    std::chrono::steady_clock::time_point m_global_auth_blocked_until{};

    std::vector<UserInfo> m_cached_users;
    std::vector<SessionInfo> m_cached_sessions;
};

} // namespace miqudm
