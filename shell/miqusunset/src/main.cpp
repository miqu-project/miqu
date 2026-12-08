#include "config.hpp"
#include "scheduler.hpp"
#include "sunset_app.hpp"

#include <miqutoolkit/core/config.hpp>

#include <ctime>
#include <iomanip>
#include <iostream>
#include <string>

namespace {

void print_usage(const char* prog) {
    std::cout << "Usage: " << prog << " [OPTIONS]\n\n"
              << "Automatic solar/schedule night-light daemon for Miquland.\n\n"
              << "Options:\n"
              << "  -h, --help            Show this help message and exit\n"
              << "  --init-config         Create user config at ~/.config/miqusunset/miqusunset.conf\n"
              << "  -c, --config PATH     Use custom configuration file\n"
              << "  --once                Apply current scheduled color temperature and exit\n"
              << "  --status              Print computed schedule and target temperature, then exit\n"
              << "  -d, --debug           Enable verbose debug logging\n";
}

std::string format_local_time(std::time_t t) {
    std::tm tm_val{};
    localtime_r(&t, &tm_val);
    char buf[32];
    std::strftime(buf, sizeof(buf), "%Y-%m-%d %H:%M:%S", &tm_val);
    return std::string(buf);
}

void print_status(const miqusunset::Config& config, const std::string& config_path) {
    std::time_t now = std::time(nullptr);
    miqusunset::ScheduleState state = miqusunset::evaluate_schedule(config, now);

    std::cout << "Config:      " << (config_path.empty() ? "(built-in defaults)" : config_path) << "\n"
              << "Enabled:     " << (config.enabled ? "yes" : "no") << "\n"
              << "Mode:        " << (config.use_solar() ? "solar" : "schedule") << "\n";

    if (config.use_solar()) {
        std::cout << "Coordinates: " << std::fixed << std::setprecision(4)
                  << config.latitude << ", " << config.longitude << "\n";
    }

    if (state.today_solar.type == miqusunset::SolarDayType::Normal) {
        std::cout << "Sunrise:     " << format_local_time(state.today_solar.sunrise) << "\n"
                  << "Sunset:      " << format_local_time(state.today_solar.sunset) << "\n";
    } else if (state.today_solar.type == miqusunset::SolarDayType::AlwaysDay) {
        std::cout << "Solar Day:   Midnight sun (always day)\n";
    } else {
        std::cout << "Solar Day:   Polar night (always night)\n";
    }

    std::cout << "Phase:       " << miqusunset::phase_to_string(state.phase) << "\n"
              << "Target:      " << state.target_kelvin << " K\n"
              << "Next Update: " << format_local_time(state.next_wake) << "\n";
}

} // namespace

int main(int argc, char** argv) {
    miqusunset::Config config;
    std::string config_path;
    bool run_once = false;
    bool show_status = false;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "-h" || arg == "--help") {
            print_usage(argv[0]);
            return 0;
        } else if (arg == "--init-config") {
            std::string res = miqu::Config::init_user_config("miqusunset", "miqusunset.conf");
            if (!res.empty()) {
                std::cout << "[miqusunset] Configuration initialized at: " << res << "\n";
                return 0;
            }
            std::cerr << "[miqusunset] Failed to initialize configuration.\n";
            return 1;
        } else if ((arg == "-c" || arg == "--config") && i + 1 < argc) {
            config_path = miqusunset::Config::expand_home(argv[++i]);
        } else if (arg == "--once") {
            run_once = true;
        } else if (arg == "--status") {
            show_status = true;
        } else if (arg == "-d" || arg == "--debug") {
            config.debug = true;
        } else {
            std::cerr << "[miqusunset] Unknown option: " << arg << "\n";
            print_usage(argv[0]);
            return 1;
        }
    }

    if (config_path.empty()) {
        config_path = miqusunset::Config::resolve_default_config();
    }

    if (!config_path.empty()) {
        if (!config.load_file(config_path) && config.debug) {
            std::cerr << "[miqusunset] Notice: could not open " << config_path << ", using built-in defaults.\n";
        } else if (config.debug) {
            std::cout << "[miqusunset] Loaded configuration from: " << config_path << "\n";
        }
    }

    if (show_status) {
        print_status(config, config_path);
        return 0;
    }

    if (run_once) {
        return miqusunset::SunsetApp::apply_once(config) ? 0 : 1;
    }

    miqusunset::SunsetApp app(std::move(config), std::move(config_path));
    if (!app.init()) {
        return 1;
    }
    return app.run();
}
