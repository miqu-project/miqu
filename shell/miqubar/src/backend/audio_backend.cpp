#include "audio_backend.hpp"
#include "miqutoolkit/core/app_engine.hpp"

#include <iostream>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <poll.h>
#include <sys/eventfd.h>
#include <unistd.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <signal.h>
#include <fcntl.h>

namespace miqubar {

namespace {
bool run_exec_silent(const char* const argv[]) {
    pid_t pid = fork();
    if (pid == 0) {
        int dn = open("/dev/null", O_WRONLY | O_CLOEXEC);
        if (dn >= 0) {
            dup2(dn, STDOUT_FILENO);
            dup2(dn, STDERR_FILENO);
            close(dn);
        }
        execvp(argv[0], const_cast<char* const*>(argv));
        _exit(127);
    }
    if (pid < 0) return false;
    int status = 0;
    while (waitpid(pid, &status, 0) < 0) {
        if (errno != EINTR) return false;
    }
    return WIFEXITED(status) && WEXITSTATUS(status) == 0;
}
} // namespace

AudioBackend& AudioBackend::get() {
    static AudioBackend s_instance;
    return s_instance;
}

AudioBackend::AudioBackend() = default;

AudioBackend::~AudioBackend() {
    shutdown();
}

void AudioBackend::init(miqu::AppEngine* engine) {
    m_engine = engine;

    // 1. Initial synchronous query to populate cache
    m_cached_info = query_sink_info_raw();

    m_running.store(true);

    // 2. Start dispatch thread for async volume/mute execution
    m_dispatch_thread = std::thread(&AudioBackend::dispatch_worker, this);

    // 3. Start pactl subscribe monitor thread if pactl exists
    if (access("/usr/bin/pactl", X_OK) == 0) {
        m_wake_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
        int pipe_fds[2];
        if (m_wake_fd >= 0 && pipe2(pipe_fds, O_CLOEXEC) == 0) {
            pid_t pid = fork();
            if (pid == 0) {
                // Child process
                dup2(pipe_fds[1], STDOUT_FILENO);
                close(pipe_fds[0]);
                close(pipe_fds[1]);

                int dev_null = open("/dev/null", O_WRONLY | O_CLOEXEC);
                if (dev_null >= 0) {
                    dup2(dev_null, STDERR_FILENO);
                    close(dev_null);
                }

                execl("/usr/bin/pactl", "pactl", "subscribe", nullptr);
                _exit(127);
            } else if (pid > 0) {
                // Parent process
                close(pipe_fds[1]);
                m_sub_pid = pid;
                m_pipe_fd = pipe_fds[0];
                int fl = fcntl(m_pipe_fd, F_GETFL, 0);
                if (fl >= 0) fcntl(m_pipe_fd, F_SETFL, fl | O_NONBLOCK);
                m_monitor_thread = std::thread(&AudioBackend::monitor_worker, this);
            } else {
                close(pipe_fds[0]);
                close(pipe_fds[1]);
                close(m_wake_fd);
                m_wake_fd = -1;
            }
        } else if (m_wake_fd >= 0) {
            close(m_wake_fd);
            m_wake_fd = -1;
        }
    }
}

void AudioBackend::shutdown() {
    if (!m_running.exchange(false)) return;

    // Stop dispatch thread
    {
        std::lock_guard<std::mutex> lock(m_dispatch_mutex);
        m_dispatch_cv.notify_all();
    }
    if (m_dispatch_thread.joinable()) {
        m_dispatch_thread.join();
    }

    // Wake monitor thread & stop pactl child cleanly
    if (m_wake_fd >= 0) {
        uint64_t val = 1;
        ssize_t ignored = write(m_wake_fd, &val, sizeof(val));
        (void)ignored;
    }
    if (m_sub_pid > 0) {
        kill(m_sub_pid, SIGTERM);
    }
    if (m_monitor_thread.joinable()) {
        m_monitor_thread.join();
    }
    if (m_pipe_fd >= 0) {
        close(m_pipe_fd);
        m_pipe_fd = -1;
    }
    if (m_wake_fd >= 0) {
        close(m_wake_fd);
        m_wake_fd = -1;
    }
    if (m_sub_pid > 0) {
        waitpid(m_sub_pid, nullptr, 0);
        m_sub_pid = -1;
    }
}

AudioSinkInfo AudioBackend::get_sink_info() {
    std::lock_guard<std::mutex> lock(m_state_mutex);
    return m_cached_info;
}

void AudioBackend::set_volume(int pct) {
    pct = std::clamp(pct, 0, 100);

    AudioSinkInfo updated;
    {
        std::lock_guard<std::mutex> lock(m_state_mutex);
        m_cached_info.volume = pct;
        updated = m_cached_info;
    }

    // Enqueue async hardware update
    {
        std::lock_guard<std::mutex> lock(m_dispatch_mutex);
        m_pending_volume = pct;
        m_dispatch_cv.notify_one();
    }

    // Notify listeners immediately for zero-lag UI response
    notify_listeners_on_main_thread(updated);
}

void AudioBackend::toggle_mute() {
    AudioSinkInfo updated;
    {
        std::lock_guard<std::mutex> lock(m_state_mutex);
        m_cached_info.muted = !m_cached_info.muted;
        updated = m_cached_info;
    }

    {
        std::lock_guard<std::mutex> lock(m_dispatch_mutex);
        m_pending_mute_toggle = true;
        m_dispatch_cv.notify_one();
    }

    notify_listeners_on_main_thread(updated);
}

void AudioBackend::add_listener(void* subscriber, ChangeListener cb) {
    std::lock_guard<std::mutex> lock(m_listeners_mutex);
    m_listeners[subscriber] = std::move(cb);
}

void AudioBackend::remove_listener(void* subscriber) {
    std::lock_guard<std::mutex> lock(m_listeners_mutex);
    m_listeners.erase(subscriber);
}

void AudioBackend::notify_listeners_on_main_thread(const AudioSinkInfo& info) {
    auto dispatch = [this, info]() {
        std::vector<ChangeListener> callbacks;
        {
            std::lock_guard<std::mutex> lock(m_listeners_mutex);
            callbacks.reserve(m_listeners.size());
            for (const auto& [_, cb] : m_listeners) {
                if (cb) callbacks.push_back(cb);
            }
        }
        for (const auto& cb : callbacks) {
            cb(info);
        }
    };

    if (m_engine) {
        m_engine->post(dispatch);
    } else {
        dispatch();
    }
}

AudioSinkInfo AudioBackend::query_sink_info_raw() {
    AudioSinkInfo info;
    FILE* fp = popen("wpctl get-volume @DEFAULT_AUDIO_SINK@ 2>/dev/null", "r");
    if (fp) {
        char buf[64];
        if (fgets(buf, sizeof(buf), fp)) {
            std::string str(buf);
            size_t pos = str.find("Volume:");
            if (pos != std::string::npos) {
                try {
                    float v = std::stof(str.substr(pos + 7));
                    info.volume = std::clamp(static_cast<int>(std::round(v * 100.0f)), 0, 100);
                } catch (...) {}
            }
            info.muted = (str.find("[MUTED]") != std::string::npos);
        }
        pclose(fp);
    }
    return info;
}

void AudioBackend::monitor_worker() {
    if (m_pipe_fd < 0 || m_wake_fd < 0) return;

    std::string pending;
    char buf[512];
    while (m_running.load()) {
        struct pollfd pfds[2];
        pfds[0] = {m_pipe_fd, POLLIN, 0};
        pfds[1] = {m_wake_fd, POLLIN, 0};
        int ret = poll(pfds, 2, -1);
        if (ret < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (pfds[1].revents & POLLIN) {
            uint64_t val = 0;
            ssize_t ignored = read(m_wake_fd, &val, sizeof(val));
            (void)ignored;
            if (!m_running.load()) break;
        }
        if (pfds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
            if (!(pfds[0].revents & POLLIN)) break;
        }
        if (pfds[0].revents & POLLIN) {
            ssize_t n = read(m_pipe_fd, buf, sizeof(buf));
            if (n == 0) break;
            if (n < 0) {
                if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) continue;
                break;
            }
            pending.append(buf, static_cast<size_t>(n));
            bool need_refresh = false;
            size_t nl = 0;
            while ((nl = pending.find('\n')) != std::string::npos) {
                std::string line = pending.substr(0, nl);
                pending.erase(0, nl + 1);
                if (line.find("'change' on sink") != std::string::npos ||
                    line.find("'change' on server") != std::string::npos ||
                    line.find("'new' on sink") != std::string::npos ||
                    line.find("'remove' on sink") != std::string::npos) {
                    need_refresh = true;
                }
            }
            if (pending.size() > 8192) pending.clear();
            if (need_refresh) {
                AudioSinkInfo new_info = query_sink_info_raw();
                bool changed = false;
                {
                    std::lock_guard<std::mutex> lock(m_state_mutex);
                    if (m_cached_info.volume != new_info.volume || m_cached_info.muted != new_info.muted) {
                        m_cached_info = new_info;
                        changed = true;
                    }
                }
                if (changed) {
                    notify_listeners_on_main_thread(new_info);
                }
            }
        }
    }
}

void AudioBackend::dispatch_worker() {
    while (m_running.load()) {
        int vol_to_set = -1;
        bool do_mute_toggle = false;

        {
            std::unique_lock<std::mutex> lock(m_dispatch_mutex);
            m_dispatch_cv.wait(lock, [this]() {
                return !m_running.load() || m_pending_volume >= 0 || m_pending_mute_toggle;
            });

            if (!m_running.load()) break;

            if (m_pending_volume >= 0) {
                vol_to_set = m_pending_volume;
                m_pending_volume = -1;
            }
            if (m_pending_mute_toggle) {
                do_mute_toggle = true;
                m_pending_mute_toggle = false;
            }
        }

        if (do_mute_toggle) {
            const char* wp_args[] = {"wpctl", "set-mute", "@DEFAULT_AUDIO_SINK@", "toggle", nullptr};
            if (!run_exec_silent(wp_args)) {
                const char* pa_args[] = {"pactl", "set-sink-mute", "@DEFAULT_SINK@", "toggle", nullptr};
                run_exec_silent(pa_args);
            }
        }

        if (vol_to_set >= 0) {
            std::string pct_arg = std::to_string(std::clamp(vol_to_set, 0, 100)) + "%";
            const char* wp_args[] = {"wpctl", "set-volume", "-l", "1.0", "@DEFAULT_AUDIO_SINK@", pct_arg.c_str(), nullptr};
            if (!run_exec_silent(wp_args)) {
                const char* pa_args[] = {"pactl", "set-sink-volume", "@DEFAULT_SINK@", pct_arg.c_str(), nullptr};
                run_exec_silent(pa_args);
            }
        }

        // Small sleep to coalesce subsequent high-frequency slider events
        std::this_thread::sleep_for(std::chrono::milliseconds(25));
    }
}

} // namespace miqubar
