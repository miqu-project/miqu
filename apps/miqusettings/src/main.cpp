#include "settings_app.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <iostream>
#include <filesystem>

namespace fs = std::filesystem;
using namespace miqu;

int main(int argc, char* argv[]) {
    bool auto_exit = false;
    std::string target_page;
    std::string target_item;
    bool expand_leaf = false;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--help" || arg == "-h") {
            std::cout << "miqusettings — Centralized System Settings Manager\n\n"
                      << "Usage: miqusettings [OPTIONS]\n\n"
                      << "Options:\n"
                      << "  --page <category>    Open a specific category (e.g. desktop_apps, network)\n"
                      << "  --item <id_or_name>  Select a specific item inside the category\n"
                      << "  --expand             Expand the selected item leaf to full view\n"
                      << "  --app-info <app_id>  Jump directly to Desktop Applications -> <app> (expanded)\n"
                      << "  --init-config        Safely generate user configuration file (~/.config/miqusettings/miqusettings.conf)\n"
                      << "  --auto-exit          Initialize UI components and exit immediately without entering event loop\n"
                      << "  -h, --help           Display this help message and exit\n\n"
                      << "Keybindings:\n"
                      << "  [Ctrl+F]                Toggle search bar focus\n"
                      << "  [Tab / Shift+Tab]       Switch active pillar (Left / Middle / Right)\n"
                      << "  [Up / Down]             Navigate items or controls inside active pillar\n"
                      << "  [Enter / Click]         Select category or enter interactive leaf\n"
                      << "  [Esc]                   Clear search or collapse full-width view\n"
                      << "  [F11]                   Toggle full-width / standard 3-pillar view\n";
            return 0;
        } else if (arg == "--init-config") {
            std::string path = FsUtils::init_user_config("miqusettings");
            std::cout << "[miqusettings] Configuration initialized at: " << path << "\n";
            return 0;
        } else if (arg == "--auto-exit") {
            auto_exit = true;
        } else if ((arg == "--page" || arg == "--category") && i + 1 < argc) {
            target_page = argv[++i];
        } else if ((arg == "--item" || arg == "--app") && i + 1 < argc) {
            target_item = argv[++i];
        } else if (arg == "--expand") {
            expand_leaf = true;
        } else if (arg == "--app-info" && i + 1 < argc) {
            target_page = "cat_desktop_apps";
            target_item = argv[++i];
            expand_leaf = true;
        }
    }

    // 1. Resolve canonical configuration path
    std::string user_conf = FsUtils::get_user_config_file("miqusettings");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqusettings");

    // 2. Load exclusive configuration file
    Config::get()->load_from_file(target_conf);

    // 3. Initialize AppEngine
    auto engine = AppEngine::create();
    if (!engine) {
        std::cerr << "[miqusettings] Failed to initialize AppEngine.\n";
        return 1;
    }

    // 4. Setup inotify config watcher for live reload
    engine->setup_config_watcher();

    // 5. Initialize application
    SettingsApp app(engine);
    if (!app.init()) {
        std::cerr << "[miqusettings] Failed to initialize SettingsApp.\n";
        return 1;
    }

    if (!target_page.empty()) {
        app.navigate_to(target_page, target_item, expand_leaf);
    }

    // 6. Connect dynamic live theme updates
    engine->add_theme_change_listener([&app]() {
        app.sync_theme();
    });

    if (auto_exit) {
        return 0;
    }

    return engine->enter_loop();
}
