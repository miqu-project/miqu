#pragma once

#include "config.hpp"

#include <ctime>
#include <string>

namespace miqusunset {

class SunsetApp {
public:
    SunsetApp(Config config, std::string config_path);
    ~SunsetApp();

    SunsetApp(const SunsetApp&) = delete;
    SunsetApp& operator=(const SunsetApp&) = delete;

    bool init();
    int run();
    void stop();

    static bool apply_once(const Config& config);

private:
    Config m_config;
    std::string m_config_path;

    int m_signal_fd = -1;
    int m_schedule_fd = -1;
    int m_debounce_fd = -1;
    int m_inotify_fd = -1;
    int m_dir_wd = -1;

    bool m_running = false;
    int m_last_applied_kelvin = -1;

    bool setup_signals();
    bool setup_timers();
    void setup_inotify();
    void cleanup();

    void handle_signal();
    void handle_inotify();
    void reload_config();

    void evaluate_and_schedule(bool force_apply);
    void arm_schedule_timer(std::time_t wake_time);
    void arm_debounce_timer(int delay_ms);
    void disarm_debounce_timer();

    static bool run_miquctl_gamma(int kelvin, int day_temp, bool debug);
};

} // namespace miqusunset
