#include "archive_app.hpp"
#include "archive_engine.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <filesystem>
#include <iostream>
#include <vector>

namespace fs = std::filesystem;
using namespace miqu;

int main(int argc, char* argv[]) {
    bool auto_exit = false;
    std::string extract_archive_arg;
    std::string extract_dest_arg;
    std::vector<std::string> initial_paths;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--help" || arg == "-h") {
            std::cout << "miquarchive — Native Archive Manager\n\n"
                      << "Usage: miquarchive [OPTIONS] [ARCHIVE_OR_FILES...]\n\n"
                      << "Options:\n"
                      << "  --extract ARCHIVE DEST   Extract ARCHIVE into DEST headlessly\n"
                      << "  --init-config            Generate user config (~/.config/miquarchive/miquarchive.conf)\n"
                      << "  --auto-exit              Initialize UI and exit immediately\n"
                      << "  -h, --help               Show this help message\n";
            return 0;
        } else if (arg == "--init-config") {
            std::string path = FsUtils::init_user_config("miquarchive");
            std::cout << "[miquarchive] Configuration initialized at: " << path << "\n";
            return 0;
        } else if (arg == "--auto-exit") {
            auto_exit = true;
        } else if (arg == "--extract" && i + 2 < argc) {
            extract_archive_arg = argv[++i];
            extract_dest_arg = argv[++i];
        } else if (!arg.empty() && arg[0] != '-') {
            initial_paths.push_back(arg);
        }
    }

    if (!extract_archive_arg.empty()) {
        ArchiveOpResult res = ArchiveEngine::extract_archive(
            fs::path(FsUtils::expand_user_path(extract_archive_arg)),
            fs::path(FsUtils::expand_user_path(extract_dest_arg)));
        if (!res.ok) {
            std::cerr << "[miquarchive] Extract failed: " << res.error << "\n";
            return 1;
        }
        std::cout << "[miquarchive] Extracted " << res.entries_processed << " entries.\n";
        return 0;
    }

    std::string user_conf = FsUtils::get_user_config_file("miquarchive");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miquarchive");
    Config::get()->load_from_file(target_conf);

    auto engine = AppEngine::create();
    if (!engine) {
        std::cerr << "[miquarchive] Failed to initialize AppEngine.\n";
        return 1;
    }

    engine->setup_config_watcher();

    ArchiveApp app(engine, std::move(initial_paths));
    if (!app.init()) {
        std::cerr << "[miquarchive] Failed to initialize ArchiveApp.\n";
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
