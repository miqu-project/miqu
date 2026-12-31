#include "supervisor.hpp"

#include <wayland-client.h>

#include <algorithm>
#include <cerrno>
#include <csignal>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <iomanip>
#include <iostream>
#include <poll.h>
#include <sstream>
#include <sys/file.h>
#include <sys/prctl.h>
#include <sys/signalfd.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <unistd.h>

namespace miqu::session {

namespace {

std::string sanitize_display_name() {
    const char* disp = std::getenv("WAYLAND_DISPLAY");
    if (!disp || disp[0] == '\0') {
        return "default";
    }
    std::string out(disp);
    for (char& c : out) {
        if (c == '/' || c == ' ') c = '_';
    }
    return out;
}

std::string runtime_base_dir() {
    if (const char* xdg = std::getenv("XDG_RUNTIME_DIR"); xdg && xdg[0] != '\0') {
        return std::string(xdg);
    }
    return "/tmp";
}

const char* status_name(ServiceStatus st) {
    switch (st) {
        case ServiceStatus::WaitingStart: return "waiting";
        case ServiceStatus::Running:      return "running";
        case ServiceStatus::Backoff:      return "restarting";
        case ServiceStatus::Stopped:      return "stopped";
        case ServiceStatus::Completed:    return "completed";
        case ServiceStatus::Failed:       return "failed";
    }
    return "unknown";
}

bool has_shell_metachars(const std::string& cmd) {
    return cmd.find_first_of(";&|<>()$`\\*?[]{}~=") != std::string::npos;
}

} // namespace

std::string Supervisor::control_socket_path() {
    return runtime_base_dir() + "/miqusession-" + std::to_string(getuid()) + "-" + sanitize_display_name() + ".sock";
}

std::string Supervisor::lock_file_path() {
    return runtime_base_dir() + "/miqusession-" + std::to_string(getuid()) + "-" + sanitize_display_name() + ".lock";
}

Supervisor::Supervisor(SessionConfig config, bool connect_wayland)
    : m_config(std::move(config)), m_connect_wayland(connect_wayland) {}

Supervisor::~Supervisor() {
    cleanup();
}

bool Supervisor::acquire_lock() {
    std::string path = lock_file_path();
    m_lock_fd = open(path.c_str(), O_CREAT | O_RDWR | O_CLOEXEC, 0600);
    if (m_lock_fd < 0) {
        std::cerr << "[miqusession] Failed to open lock file '" << path << "': " << std::strerror(errno) << "\n";
        return false;
    }
    if (flock(m_lock_fd, LOCK_EX | LOCK_NB) != 0) {
        std::cerr << "[miqusession] Already running for this session (" << path << ")\n";
        close(m_lock_fd);
        m_lock_fd = -1;
        return false;
    }
    if (ftruncate(m_lock_fd, 0) == 0) {
        std::string pid_str = std::to_string(getpid()) + "\n";
        ssize_t ignored = write(m_lock_fd, pid_str.data(), pid_str.size());
        (void)ignored;
    }
    return true;
}

void Supervisor::release_lock() {
    if (m_lock_fd >= 0) {
        flock(m_lock_fd, LOCK_UN);
        close(m_lock_fd);
        m_lock_fd = -1;
        unlink(lock_file_path().c_str());
    }
}

bool Supervisor::setup_signals() {
    sigset_t mask;
    sigemptyset(&mask);
    sigaddset(&mask, SIGCHLD);
    sigaddset(&mask, SIGTERM);
    sigaddset(&mask, SIGINT);
    sigaddset(&mask, SIGHUP);

    if (sigprocmask(SIG_BLOCK, &mask, nullptr) < 0) {
        std::cerr << "[miqusession] sigprocmask failed: " << std::strerror(errno) << "\n";
        return false;
    }

    m_sig_fd = signalfd(-1, &mask, SFD_NONBLOCK | SFD_CLOEXEC);
    if (m_sig_fd < 0) {
        std::cerr << "[miqusession] signalfd failed: " << std::strerror(errno) << "\n";
        return false;
    }
    return true;
}

bool Supervisor::setup_control_socket() {
    std::string sock_path = control_socket_path();
    unlink(sock_path.c_str());

    m_ctrl_fd = socket(AF_UNIX, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    if (m_ctrl_fd < 0) {
        std::cerr << "[miqusession] Failed to create control socket: " << std::strerror(errno) << "\n";
        return false;
    }

    struct sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    if (sock_path.size() >= sizeof(addr.sun_path)) {
        std::cerr << "[miqusession] Control socket path too long: " << sock_path << "\n";
        close(m_ctrl_fd);
        m_ctrl_fd = -1;
        return false;
    }
    std::strncpy(addr.sun_path, sock_path.c_str(), sizeof(addr.sun_path) - 1);

    mode_t old_umask = umask(0077);
    int br = bind(m_ctrl_fd, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr));
    umask(old_umask);
    if (br < 0) {
        std::cerr << "[miqusession] Failed to bind control socket '" << sock_path << "': " << std::strerror(errno) << "\n";
        close(m_ctrl_fd);
        m_ctrl_fd = -1;
        return false;
    }

    if (listen(m_ctrl_fd, 8) < 0) {
        std::cerr << "[miqusession] Failed to listen on control socket: " << std::strerror(errno) << "\n";
        close(m_ctrl_fd);
        m_ctrl_fd = -1;
        return false;
    }

    return true;
}

bool Supervisor::setup_wayland() {
    if (!m_connect_wayland) {
        return true;
    }
    const char* wayland_display = std::getenv("WAYLAND_DISPLAY");
    if (!wayland_display || wayland_display[0] == '\0') {
        std::cerr << "[miqusession] WAYLAND_DISPLAY is not set; running without compositor link\n";
        return true;
    }

    m_wl_display = wl_display_connect(nullptr);
    if (!m_wl_display) {
        std::cerr << "[miqusession] Failed to connect to Wayland display '" << wayland_display << "'\n";
        return false;
    }

    if (wl_display_roundtrip(m_wl_display) < 0) {
        std::cerr << "[miqusession] Wayland roundtrip failed\n";
        wl_display_disconnect(m_wl_display);
        m_wl_display = nullptr;
        return false;
    }

    m_wl_fd = wl_display_get_fd(m_wl_display);
    return true;
}

void Supervisor::cleanup() {
    if (m_wl_display) {
        wl_display_disconnect(m_wl_display);
        m_wl_display = nullptr;
        m_wl_fd = -1;
    }
    if (m_ctrl_fd >= 0) {
        close(m_ctrl_fd);
        m_ctrl_fd = -1;
        unlink(control_socket_path().c_str());
    }
    if (m_sig_fd >= 0) {
        close(m_sig_fd);
        m_sig_fd = -1;
    }
    release_lock();
}

void Supervisor::schedule_initial_services() {
    auto now = std::chrono::steady_clock::now();
    m_services.clear();
    m_services.reserve(m_config.services.size());

    for (const auto& sc : m_config.services) {
        ManagedService ms;
        ms.config = sc;
        ms.status = ServiceStatus::WaitingStart;
        ms.next_start = now + std::chrono::milliseconds(std::max(0, sc.delay_ms));
        m_services.push_back(std::move(ms));
    }

    for (auto& svc : m_services) {
        if (svc.config.delay_ms <= 0) {
            start_service(svc);
        }
    }
}

void Supervisor::start_service(ManagedService& svc) {
    if (svc.status == ServiceStatus::Running && svc.pid > 0) {
        return;
    }

    pid_t pid = fork();
    if (pid < 0) {
        std::cerr << "[miqusession] fork failed for '" << svc.config.name << "': " << std::strerror(errno) << "\n";
        svc.status = ServiceStatus::Backoff;
        svc.next_start = std::chrono::steady_clock::now() + std::chrono::milliseconds(m_config.restart_delay_ms);
        return;
    }

    if (pid == 0) {
        // Restore default signal mask in child process
        sigset_t empty;
        sigemptyset(&empty);
        sigprocmask(SIG_SETMASK, &empty, nullptr);

        // Place service in its own process group for clean teardown
        setpgid(0, 0);

        // Ensure child receives SIGTERM if miqusession dies unexpectedly
        prctl(PR_SET_PDEATHSIG, SIGTERM);

        std::string cmd = svc.config.exec;
        if (!has_shell_metachars(cmd)) {
            cmd = "exec " + cmd;
        }
        execl("/bin/sh", "sh", "-c", cmd.c_str(), nullptr);
        _exit(127);
    }

    setpgid(pid, pid);
    svc.pid = pid;
    svc.status = ServiceStatus::Running;
    svc.intentional_stop = false;
    svc.started_at = std::chrono::steady_clock::now();
    std::cout << "[miqusession] Started '" << svc.config.name << "' (pid " << pid << ")\n";
}

void Supervisor::stop_service(ManagedService& svc) {
    if (svc.pid <= 0) {
        svc.status = ServiceStatus::Stopped;
        return;
    }
    svc.intentional_stop = true;
    if (kill(-svc.pid, SIGTERM) != 0 && errno != ESRCH) {
        kill(svc.pid, SIGTERM);
    }
}

void Supervisor::reap_children() {
    while (true) {
        int wstatus = 0;
        pid_t pid = waitpid(-1, &wstatus, WNOHANG);
        if (pid <= 0) {
            break;
        }

        for (auto& svc : m_services) {
            if (svc.pid == pid) {
                handle_service_exit(svc, wstatus);
                break;
            }
        }
    }
}

void Supervisor::handle_service_exit(ManagedService& svc, int wstatus) {
    pid_t exited_pid = svc.pid;
    svc.pid = -1;

    bool failed = false;
    if (WIFEXITED(wstatus)) {
        svc.last_exit_code = WEXITSTATUS(wstatus);
        failed = (svc.last_exit_code != 0);
    } else if (WIFSIGNALED(wstatus)) {
        svc.last_exit_code = 128 + WTERMSIG(wstatus);
        failed = true;
    }

    if (svc.intentional_stop || !m_running) {
        svc.status = ServiceStatus::Stopped;
        return;
    }

    bool should_restart = false;
    switch (svc.config.restart) {
        case RestartPolicy::Always:
            should_restart = true;
            break;
        case RestartPolicy::OnFailure:
            should_restart = failed;
            break;
        case RestartPolicy::Never:
            should_restart = false;
            break;
    }

    if (!should_restart) {
        svc.status = failed ? ServiceStatus::Failed : ServiceStatus::Completed;
        std::cout << "[miqusession] Service '" << svc.config.name << "' (pid " << exited_pid
                  << ") exited with code " << svc.last_exit_code << " (not restarting)\n";
        return;
    }

    auto now = std::chrono::steady_clock::now();
    auto window = std::chrono::seconds(m_config.restart_window_sec);
    while (!svc.recent_restarts.empty() && (now - svc.recent_restarts.front()) > window) {
        svc.recent_restarts.pop_front();
    }

    if (m_config.max_restarts > 0 &&
        static_cast<int>(svc.recent_restarts.size()) >= m_config.max_restarts) {
        svc.status = ServiceStatus::Failed;
        std::cerr << "[miqusession] Service '" << svc.config.name << "' hit crash-loop limit ("
                  << m_config.max_restarts << " restarts in " << m_config.restart_window_sec
                  << "s); pausing auto-restart\n";
        return;
    }

    svc.recent_restarts.push_back(now);
    ++svc.total_restarts;
    svc.status = ServiceStatus::Backoff;
    svc.next_start = now + std::chrono::milliseconds(m_config.restart_delay_ms);

    std::cout << "[miqusession] Service '" << svc.config.name << "' (pid " << exited_pid
              << ") exited with code " << svc.last_exit_code << "; restarting in "
              << m_config.restart_delay_ms << "ms\n";
}

void Supervisor::shutdown_all() {
    std::cout << "[miqusession] Shutting down managed session services...\n";
    m_running = false;

    bool any_running = false;
    for (auto& svc : m_services) {
        if (svc.pid > 0) {
            stop_service(svc);
            any_running = true;
        }
    }

    if (!any_running) {
        return;
    }

    auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(m_config.stop_timeout_ms);
    while (std::chrono::steady_clock::now() < deadline) {
        reap_children();
        bool still_alive = std::any_of(m_services.begin(), m_services.end(),
                                       [](const ManagedService& s) { return s.pid > 0; });
        if (!still_alive) {
            return;
        }
        usleep(25000);
    }

    for (auto& svc : m_services) {
        if (svc.pid > 0) {
            std::cerr << "[miqusession] Force-killing '" << svc.config.name << "' (pid " << svc.pid << ")\n";
            if (kill(-svc.pid, SIGKILL) != 0 && errno != ESRCH) {
                kill(svc.pid, SIGKILL);
            }
        }
    }
    usleep(50000);
    reap_children();
}

std::string Supervisor::format_status() const {
    std::ostringstream oss;
    oss << std::left
        << std::setw(18) << "SERVICE"
        << std::setw(13) << "STATE"
        << std::setw(10) << "PID"
        << std::setw(10) << "RESTARTS"
        << "POLICY\n";

    for (const auto& svc : m_services) {
        oss << std::left
            << std::setw(18) << svc.config.name
            << std::setw(13) << status_name(svc.status)
            << std::setw(10) << (svc.pid > 0 ? std::to_string(svc.pid) : "-")
            << std::setw(10) << svc.total_restarts
            << restart_policy_name(svc.config.restart) << "\n";
    }
    return oss.str();
}

void Supervisor::handle_control_client() {
    int client = accept4(m_ctrl_fd, nullptr, nullptr, SOCK_CLOEXEC);
    if (client < 0) return;

    timeval tv{2, 0};
    setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(client, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    char buf[256];
    ssize_t n = read(client, buf, sizeof(buf) - 1);
    std::string response;

    if (n > 0) {
        buf[n] = '\0';
        std::string cmd(buf);
        while (!cmd.empty() && (cmd.back() == '\n' || cmd.back() == '\r')) {
            cmd.pop_back();
        }

        if (cmd == "status") {
            response = format_status();
        } else if (cmd == "stop") {
            response = "Stopping session services...\n";
            m_running = false;
        } else if (cmd.rfind("restart ", 0) == 0) {
            std::string target = cmd.substr(8);
            bool found = false;
            for (auto& svc : m_services) {
                if (svc.config.name == target) {
                    found = true;
                    svc.recent_restarts.clear();
                    if (svc.pid > 0) {
                        stop_service(svc);
                        auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(500);
                        while (svc.pid > 0 && std::chrono::steady_clock::now() < deadline) {
                            usleep(25000);
                            reap_children();
                        }
                        if (svc.pid > 0) {
                            if (kill(-svc.pid, SIGKILL) != 0 && errno != ESRCH) {
                                kill(svc.pid, SIGKILL);
                            }
                            usleep(25000);
                            reap_children();
                        }
                    }
                    svc.intentional_stop = false;
                    svc.status = ServiceStatus::WaitingStart;
                    svc.next_start = std::chrono::steady_clock::now();
                    start_service(svc);
                    response = "Restarted '" + target + "'\n";
                    break;
                }
            }
            if (!found) {
                response = "Unknown service: " + target + "\n";
            }
        } else {
            response = "Unknown command. Supported: status, restart <service>, stop\n";
        }
    }

    if (!response.empty()) {
        ssize_t ignored = write(client, response.data(), response.size());
        (void)ignored;
    }
    close(client);
}

int Supervisor::compute_poll_timeout_ms() const {
    auto now = std::chrono::steady_clock::now();
    int min_ms = -1;

    for (const auto& svc : m_services) {
        if (svc.status == ServiceStatus::WaitingStart || svc.status == ServiceStatus::Backoff) {
            auto diff = std::chrono::duration_cast<std::chrono::milliseconds>(svc.next_start - now).count();
            int clamped = static_cast<int>(std::max<long long>(0, diff));
            if (min_ms < 0 || clamped < min_ms) {
                min_ms = clamped;
            }
        }
    }
    return min_ms;
}

int Supervisor::run() {
    if (!acquire_lock()) return 1;
    if (!setup_wayland()) return 1;
    if (!setup_signals()) return 1;
    if (!setup_control_socket()) return 1;

    schedule_initial_services();

    while (m_running) {
        if (m_wl_display) {
            wl_display_flush(m_wl_display);
        }

        std::vector<struct pollfd> fds;
        fds.push_back({m_sig_fd, POLLIN, 0});
        int sig_idx = 0;

        int ctrl_idx = -1;
        if (m_ctrl_fd >= 0) {
            ctrl_idx = static_cast<int>(fds.size());
            fds.push_back({m_ctrl_fd, POLLIN, 0});
        }

        int wl_idx = -1;
        if (m_wl_fd >= 0) {
            wl_idx = static_cast<int>(fds.size());
            fds.push_back({m_wl_fd, POLLIN, 0});
        }

        int timeout_ms = compute_poll_timeout_ms();
        int ret = poll(fds.data(), fds.size(), timeout_ms);
        if (ret < 0) {
            if (errno == EINTR) continue;
            std::cerr << "[miqusession] poll error: " << std::strerror(errno) << "\n";
            break;
        }

        if (fds[sig_idx].revents & POLLIN) {
            struct signalfd_siginfo info{};
            while (read(m_sig_fd, &info, sizeof(info)) == sizeof(info)) {
                if (info.ssi_signo == SIGCHLD) {
                    reap_children();
                } else if (info.ssi_signo == SIGTERM || info.ssi_signo == SIGINT || info.ssi_signo == SIGHUP) {
                    m_running = false;
                }
            }
        }

        if (ctrl_idx >= 0 && (fds[ctrl_idx].revents & POLLIN)) {
            handle_control_client();
        }

        if (wl_idx >= 0) {
            short rev = fds[wl_idx].revents;
            if (rev & (POLLHUP | POLLERR)) {
                std::cout << "[miqusession] Wayland compositor disconnected\n";
                m_running = false;
            } else if (rev & POLLIN) {
                if (wl_display_dispatch(m_wl_display) < 0) {
                    std::cout << "[miqusession] Wayland display closed\n";
                    m_running = false;
                }
            }
        }

        if (m_running) {
            auto now = std::chrono::steady_clock::now();
            for (auto& svc : m_services) {
                if ((svc.status == ServiceStatus::WaitingStart || svc.status == ServiceStatus::Backoff) &&
                    now >= svc.next_start) {
                    start_service(svc);
                }
            }
        }
    }

    shutdown_all();
    cleanup();
    return 0;
}

int Supervisor::send_control_command(const std::string& command) {
    std::string sock_path = control_socket_path();
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        std::cerr << "[miqusession] Failed to create client socket: " << std::strerror(errno) << "\n";
        return 1;
    }

    timeval tv{2, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    struct sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    if (sock_path.size() >= sizeof(addr.sun_path)) {
        close(fd);
        return 1;
    }
    std::strncpy(addr.sun_path, sock_path.c_str(), sizeof(addr.sun_path) - 1);

    if (connect(fd, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) < 0) {
        std::cerr << "[miqusession] Not running for this session (" << sock_path << ")\n";
        close(fd);
        return 1;
    }

    std::string msg = command + "\n";
    ssize_t ignored = write(fd, msg.data(), msg.size());
    (void)ignored;

    char buf[1024];
    ssize_t n;
    while ((n = read(fd, buf, sizeof(buf))) > 0) {
        std::cout.write(buf, n);
    }
    close(fd);
    return 0;
}

} // namespace miqu::session
