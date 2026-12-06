#pragma once

#include "config.hpp"

#include <chrono>
#include <deque>
#include <string>
#include <sys/types.h>
#include <vector>

struct wl_display;

namespace miqu::session {

enum class ServiceStatus {
    WaitingStart,
    Running,
    Backoff,
    Stopped,
    Completed,
    Failed,
};

struct ManagedService {
    ServiceConfig config;
    ServiceStatus status = ServiceStatus::WaitingStart;
    pid_t pid = -1;
    int total_restarts = 0;
    int last_exit_code = 0;
    bool intentional_stop = false;
    std::chrono::steady_clock::time_point started_at;
    std::chrono::steady_clock::time_point next_start;
    std::deque<std::chrono::steady_clock::time_point> recent_restarts;
};

class Supervisor {
public:
    explicit Supervisor(SessionConfig config, bool connect_wayland = true);
    ~Supervisor();

    Supervisor(const Supervisor&) = delete;
    Supervisor& operator=(const Supervisor&) = delete;

    /// Run the supervisor event loop until Wayland disconnects or stop is requested.
    int run();

    /// Send a control command to an already-running miqusession instance.
    static int send_control_command(const std::string& command);

    /// Resolve runtime socket path for the active Wayland display.
    static std::string control_socket_path();

    /// Resolve runtime lock path for the active Wayland display.
    static std::string lock_file_path();

private:
    bool acquire_lock();
    void release_lock();
    bool setup_signals();
    bool setup_control_socket();
    bool setup_wayland();
    void cleanup();

    void schedule_initial_services();
    void start_service(ManagedService& svc);
    void stop_service(ManagedService& svc);
    void reap_children();
    void handle_service_exit(ManagedService& svc, int wstatus);
    void shutdown_all();

    void handle_control_client();
    std::string format_status() const;
    int compute_poll_timeout_ms() const;

    SessionConfig m_config;
    bool m_connect_wayland = true;
    bool m_running = true;

    int m_lock_fd = -1;
    int m_sig_fd = -1;
    int m_ctrl_fd = -1;
    wl_display* m_wl_display = nullptr;
    int m_wl_fd = -1;

    std::vector<ManagedService> m_services;
};

} // namespace miqu::session
