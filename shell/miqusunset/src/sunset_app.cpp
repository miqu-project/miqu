#include "sunset_app.hpp"
#include "scheduler.hpp"

#include <cerrno>
#include <csignal>
#include <cstdint>
#include <cstring>
#include <fcntl.h>
#include <filesystem>
#include <iostream>
#include <poll.h>
#include <sys/inotify.h>
#include <sys/signalfd.h>
#include <sys/timerfd.h>
#include <sys/wait.h>
#include <unistd.h>
#include <vector>

namespace fs = std::filesystem;

namespace miqusunset {

namespace {

void close_fd(int& fd) {
    if (fd >= 0) {
        close(fd);
        fd = -1;
    }
}

void drain_timerfd(int fd) {
    uint64_t expirations = 0;
    ssize_t n = read(fd, &expirations, sizeof(expirations));
    (void)n;
}

} // namespace

SunsetApp::SunsetApp(Config config, std::string config_path)
    : m_config(std::move(config)),
      m_config_path(Config::expand_home(std::move(config_path))) {}

SunsetApp::~SunsetApp() {
    cleanup();
}

void SunsetApp::cleanup() {
    if (m_inotify_fd >= 0 && m_dir_wd >= 0) {
        inotify_rm_watch(m_inotify_fd, m_dir_wd);
        m_dir_wd = -1;
    }
    close_fd(m_inotify_fd);
    close_fd(m_debounce_fd);
    close_fd(m_schedule_fd);
    close_fd(m_signal_fd);
}

bool SunsetApp::setup_signals() {
    sigset_t mask;
    sigemptyset(&mask);
    sigaddset(&mask, SIGINT);
    sigaddset(&mask, SIGTERM);
    sigaddset(&mask, SIGUSR1);

    if (sigprocmask(SIG_BLOCK, &mask, nullptr) < 0) {
        std::cerr << "[miqusunset] Failed to block signals: " << std::strerror(errno) << "\n";
        return false;
    }

    m_signal_fd = signalfd(-1, &mask, SFD_NONBLOCK | SFD_CLOEXEC);
    if (m_signal_fd < 0) {
        std::cerr << "[miqusunset] Failed to create signalfd: " << std::strerror(errno) << "\n";
        return false;
    }
    return true;
}

bool SunsetApp::setup_timers() {
    m_schedule_fd = timerfd_create(CLOCK_REALTIME, TFD_NONBLOCK | TFD_CLOEXEC);
    if (m_schedule_fd < 0) {
        std::cerr << "[miqusunset] Failed to create schedule timerfd: " << std::strerror(errno) << "\n";
        return false;
    }

    m_debounce_fd = timerfd_create(CLOCK_MONOTONIC, TFD_NONBLOCK | TFD_CLOEXEC);
    if (m_debounce_fd < 0) {
        std::cerr << "[miqusunset] Failed to create debounce timerfd: " << std::strerror(errno) << "\n";
        return false;
    }

    return true;
}

void SunsetApp::setup_inotify() {
    if (m_config_path.empty()) return;

    fs::path cfg(m_config_path);
    fs::path dir = cfg.parent_path();
    if (dir.empty()) dir = ".";

    std::error_code ec;
    if (!fs::exists(dir, ec)) return;

    m_inotify_fd = inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
    if (m_inotify_fd < 0) {
        std::cerr << "[miqusunset] Warning: failed to initialize inotify: " << std::strerror(errno) << "\n";
        return;
    }

    m_dir_wd = inotify_add_watch(m_inotify_fd, dir.c_str(), IN_CLOSE_WRITE | IN_MOVED_TO | IN_CREATE);
    if (m_dir_wd < 0) {
        std::cerr << "[miqusunset] Warning: failed to watch config directory: " << std::strerror(errno) << "\n";
        close_fd(m_inotify_fd);
    }
}

bool SunsetApp::init() {
    if (!setup_signals() || !setup_timers()) {
        cleanup();
        return false;
    }
    setup_inotify();
    m_running = true;
    evaluate_and_schedule(true);
    return true;
}

void SunsetApp::stop() {
    m_running = false;
}

int SunsetApp::run() {
    while (m_running) {
        std::vector<pollfd> pfds;
        pfds.push_back({m_signal_fd, POLLIN, 0});
        pfds.push_back({m_schedule_fd, POLLIN, 0});
        pfds.push_back({m_debounce_fd, POLLIN, 0});
        if (m_inotify_fd >= 0) {
            pfds.push_back({m_inotify_fd, POLLIN, 0});
        }

        int ret = poll(pfds.data(), static_cast<nfds_t>(pfds.size()), -1);
        if (ret < 0) {
            if (errno == EINTR) continue;
            std::cerr << "[miqusunset] poll() error: " << std::strerror(errno) << "\n";
            return 1;
        }

        if (pfds[0].revents & POLLIN) {
            handle_signal();
        }
        if (!m_running) break;

        if (pfds[1].revents & POLLIN) {
            drain_timerfd(m_schedule_fd);
            evaluate_and_schedule(false);
        }

        if (pfds[2].revents & POLLIN) {
            drain_timerfd(m_debounce_fd);
            reload_config();
        }

        if (m_inotify_fd >= 0 && pfds.size() > 3 && (pfds[3].revents & POLLIN)) {
            handle_inotify();
        }
    }

    return 0;
}

void SunsetApp::handle_signal() {
    struct signalfd_siginfo info{};
    while (true) {
        ssize_t n = read(m_signal_fd, &info, sizeof(info));
        if (n < 0) {
            if (errno == EAGAIN || errno == EWOULDBLOCK) break;
            return;
        }
        if (static_cast<size_t>(n) != sizeof(info)) break;

        if (info.ssi_signo == SIGINT || info.ssi_signo == SIGTERM) {
            stop();
            return;
        }
        if (info.ssi_signo == SIGUSR1) {
            // Explicit reload: disarm any pending debounce timer for synchronous reload
            disarm_debounce_timer();
            reload_config();
        }
    }
}

void SunsetApp::handle_inotify() {
    alignas(struct inotify_event) char buffer[4096];
    std::string target_name = fs::path(m_config_path).filename().string();
    bool matched = false;

    while (true) {
        ssize_t len = read(m_inotify_fd, buffer, sizeof(buffer));
        if (len < 0) {
            if (errno == EAGAIN || errno == EWOULDBLOCK) break;
            return;
        }
        if (len == 0) break;

        ssize_t offset = 0;
        while (offset < len) {
            const auto* event = reinterpret_cast<const struct inotify_event*>(buffer + offset);

            if (event->mask & IN_IGNORED) {
                if (event->wd == m_dir_wd) {
                    m_dir_wd = -1;
                }
                offset += static_cast<ssize_t>(sizeof(struct inotify_event) + event->len);
                continue;
            }

            if (event->wd == m_dir_wd && event->len > 0 &&
                (event->mask & (IN_CLOSE_WRITE | IN_MOVED_TO | IN_CREATE)) &&
                target_name == event->name) {
                matched = true;
            }

            offset += static_cast<ssize_t>(sizeof(struct inotify_event) + event->len);
        }
    }

    if (matched) {
        arm_debounce_timer(200);
    }
}

void SunsetApp::reload_config() {
    Config updated;
    updated.debug = m_config.debug;

    std::string path = m_config_path.empty() ? Config::resolve_default_config() : m_config_path;
    if (!updated.load_file(path)) {
        std::cerr << "[miqusunset] Warning: failed to reload config from " << path << "\n";
        return;
    }

    m_config = std::move(updated);
    if (m_config.debug) {
        std::cout << "[miqusunset] Reloaded config from " << path << "\n";
    }
    evaluate_and_schedule(true);
}

void SunsetApp::evaluate_and_schedule(bool force_apply) {
    if (!m_config.enabled) {
        if (force_apply && m_last_applied_kelvin != 0) {
            if (run_miquctl_gamma(0, 6500, m_config.debug)) {
                m_last_applied_kelvin = 0;
            }
        }
        // Disarm schedule timer while disabled
        struct itimerspec off{};
        timerfd_settime(m_schedule_fd, 0, &off, nullptr);
        return;
    }

    std::time_t now = std::time(nullptr);
    ScheduleState state = evaluate_schedule(m_config, now);

    bool applied = true;
    if (force_apply || state.target_kelvin != m_last_applied_kelvin) {
        if (m_config.debug) {
            std::cout << "[miqusunset] Phase=" << phase_to_string(state.phase)
                      << " Target=" << state.target_kelvin << "K\n";
        }
        applied = run_miquctl_gamma(state.target_kelvin, m_config.day_temp, m_config.debug);
        if (applied) {
            m_last_applied_kelvin = state.target_kelvin;
        }
    }

    // Back off briefly if the compositor IPC wasn't ready yet instead of sleeping until next transition.
    static int s_retry_sec = 1;
    if (!applied) {
        arm_schedule_timer(now + s_retry_sec);
        s_retry_sec = std::min(s_retry_sec * 2, 30);
    } else {
        s_retry_sec = 1;
        arm_schedule_timer(state.next_wake);
    }
}

void SunsetApp::arm_schedule_timer(std::time_t wake_time) {
    struct itimerspec its{};
    its.it_value.tv_sec = wake_time;
    its.it_value.tv_nsec = 0;

    // TFD_TIMER_CANCEL_ON_SET wakes immediately if system clock jumps (suspend/resume, NTP)
    if (timerfd_settime(m_schedule_fd, TFD_TIMER_ABSTIME | TFD_TIMER_CANCEL_ON_SET, &its, nullptr) < 0) {
        if (errno == ECANCELED) {
            evaluate_and_schedule(true);
        } else {
            std::cerr << "[miqusunset] Warning: timerfd_settime failed: " << std::strerror(errno) << "\n";
        }
    }
}

void SunsetApp::arm_debounce_timer(int delay_ms) {
    struct itimerspec its{};
    its.it_value.tv_sec = delay_ms / 1000;
    its.it_value.tv_nsec = (delay_ms % 1000) * 1000000L;
    timerfd_settime(m_debounce_fd, 0, &its, nullptr);
}

void SunsetApp::disarm_debounce_timer() {
    struct itimerspec off{};
    timerfd_settime(m_debounce_fd, 0, &off, nullptr);
}

bool SunsetApp::apply_once(const Config& config) {
    if (!config.enabled) {
        return run_miquctl_gamma(0, 6500, config.debug);
    }
    std::time_t now = std::time(nullptr);
    ScheduleState state = evaluate_schedule(config, now);
    return run_miquctl_gamma(state.target_kelvin, config.day_temp, config.debug);
}

bool SunsetApp::run_miquctl_gamma(int kelvin, int day_temp, bool debug) {
    (void)day_temp;
    std::string arg = (kelvin <= 0 || kelvin == 6500)
        ? "off"
        : std::to_string(kelvin);

    pid_t pid = fork();
    if (pid < 0) {
        std::cerr << "[miqusunset] fork() failed: " << std::strerror(errno) << "\n";
        return false;
    }

    if (pid == 0) {
        sigset_t empty;
        sigemptyset(&empty);
        sigprocmask(SIG_SETMASK, &empty, nullptr);
        if (!debug) {
            int devnull = open("/dev/null", O_WRONLY);
            if (devnull >= 0) {
                dup2(devnull, STDOUT_FILENO);
                dup2(devnull, STDERR_FILENO);
                close(devnull);
            }
        }
        const char* argv[] = {"miquctl", "gamma", arg.c_str(), nullptr};
        execvp("miquctl", const_cast<char* const*>(argv));
        _exit(127);
    }

    int status = 0;
    while (waitpid(pid, &status, 0) < 0) {
        if (errno != EINTR) return false;
    }
    return WIFEXITED(status) && WEXITSTATUS(status) == 0;
}

} // namespace miqusunset
