#include "music_app.hpp"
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
            std::cout << "miqumusic — Desktop Music Player\n\n"
                      << "Usage: miqumusic [OPTIONS]\n\n"
                      << "Options:\n"
                      << "  --init-config    Generate user configuration file (~/.config/miqumusic/miqumusic.conf)\n"
                      << "  --auto-exit      Initialize UI components and exit immediately\n"
                      << "  -h, --help       Display this help message and exit\n";
            return 0;
        } else if (arg == "--init-config") {
            std::string path = FsUtils::init_user_config("miqumusic");
            std::cout << "[miqumusic] Configuration initialized at: " << path << "\n";
            return 0;
        } else if (arg == "--auto-exit") {
            auto_exit = true;
        }
    }

    std::string user_conf = FsUtils::get_user_config_file("miqumusic");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqumusic");
    Config::get()->load_from_file(target_conf);

    auto engine = AppEngine::create();
    if (!engine) {
        std::cerr << "[miqumusic] Failed to initialize AppEngine.\n";
        return 1;
    }

    engine->setup_config_watcher();

    MusicApp app(engine);
    if (!app.init()) {
        std::cerr << "[miqumusic] Failed to initialize MusicApp.\n";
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
