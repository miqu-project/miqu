#include "calc_app.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <filesystem>
#include <iostream>

namespace fs = std::filesystem;
using namespace miqu;

int main(int argc, char* argv[]) {
    bool auto_exit = false;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--help" || arg == "-h") {
            std::cout << "miqucalc — Native Calculator\n\n"
                      << "Usage: miqucalc [OPTIONS]\n\n"
                      << "Options:\n"
                      << "  --init-config    Generate user config (~/.config/miqucalc/miqucalc.conf)\n"
                      << "  --auto-exit      Initialize UI and exit immediately\n"
                      << "  -h, --help       Show this help message\n";
            return 0;
        } else if (arg == "--init-config") {
            std::string path = FsUtils::init_user_config("miqucalc");
            std::cout << "[miqucalc] Configuration initialized at: " << path << "\n";
            return 0;
        } else if (arg == "--auto-exit") {
            auto_exit = true;
        }
    }

    std::string user_conf = FsUtils::get_user_config_file("miqucalc");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqucalc");
    Config::get()->load_from_file(target_conf);

    auto engine = AppEngine::create();
    if (!engine) {
        std::cerr << "[miqucalc] Failed to initialize AppEngine.\n";
        return 1;
    }

    engine->setup_config_watcher();

    CalcApp app(engine);
    if (!app.init()) {
        std::cerr << "[miqucalc] Failed to initialize CalcApp.\n";
        return 1;
    }

    engine->add_theme_change_listener([&app]() {
        app.sync_theme();
    });

    if (auto_exit) {
        return 0;
    }

    return engine->enter_loop();
}
