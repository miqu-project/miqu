#include "miqusync_app.hpp"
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
            std::cout << "miqusync — Peer-to-peer LAN File Transfer, Clipboard Sync & Remote App Launcher\n\n"
                      << "Usage: miqusync [OPTIONS]\n\n"
                      << "Options:\n"
                      << "  --init-config    Safely generate user configuration file (~/.config/miqusync/miqusync.conf)\n"
                      << "  --auto-exit      Initialize UI components and exit immediately\n"
                      << "  -h, --help       Display this help message and exit\n";
            return 0;
        } else if (arg == "--init-config") {
            std::string path = FsUtils::init_user_config("miqusync");
            std::cout << "[miqusync] Configuration initialized at: " << path << "\n";
            return 0;
        } else if (arg == "--auto-exit") {
            auto_exit = true;
        }
    }

    std::string user_conf = FsUtils::get_user_config_file("miqusync");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqusync");
    Config::get()->load_from_file(target_conf);

    auto engine = AppEngine::create();
    if (!engine) {
        std::cerr << "[miqusync] Failed to initialize AppEngine.\n";
        return 1;
    }

    engine->setup_config_watcher();

    MiquSyncApp app(engine);
    if (!app.init()) {
        std::cerr << "[miqusync] Failed to initialize MiquSyncApp.\n";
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
