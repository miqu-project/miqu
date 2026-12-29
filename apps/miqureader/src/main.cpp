#include "reader_app.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <filesystem>
#include <iostream>

namespace fs = std::filesystem;
using namespace miqu;

int main(int argc, char* argv[]) {
    bool auto_exit = false;
    std::string pdf_path;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--help" || arg == "-h") {
            std::cout << "miqureader — Native Wayland PDF Reader (PDFium / miqupdf)\n\n"
                      << "Usage: miqureader [OPTIONS] [PDF_PATH]\n\n"
                      << "Options:\n"
                      << "  --init-config           Generate user configuration (~/.config/miqureader/miqureader.conf)\n"
                      << "  --auto-exit             Initialize UI and exit immediately\n"
                      << "  -h, --help              Display this help message and exit\n\n"
                      << "Keybindings:\n"
                      << "  [Ctrl+F]                Find in document (F3 / Shift+F3 next / prev)\n"
                      << "  [Ctrl+B]                Toggle Table of Contents\n"
                      << "  [Ctrl+G]                Jump to page\n"
                      << "  [Ctrl+M]                Toggle single / continuous page mode\n"
                      << "  [Ctrl+D]                Toggle night mode\n"
                      << "  [Ctrl+I]                Document info\n"
                      << "  [Ctrl+O]                Open PDF path\n"
                      << "  [+ / - / 0]             Zoom in / out / fit width\n"
                      << "  [Click / Shift+Drag]    Select word / text range (Ctrl+C copy)\n";
            return 0;
        } else if (arg == "--init-config") {
            std::string path = FsUtils::init_user_config("miqureader");
            std::cout << "[miqureader] Configuration initialized at: " << path << "\n";
            return 0;
        } else if (arg == "--auto-exit") {
            auto_exit = true;
        } else if (!arg.empty() && arg[0] != '-') {
            pdf_path = arg;
        }
    }

    std::string user_conf = FsUtils::get_user_config_file("miqureader");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqureader");
    Config::get()->load_from_file(target_conf);

    auto engine = AppEngine::create();
    if (!engine) {
        std::cerr << "[miqureader] Failed to initialize AppEngine.\n";
        return 1;
    }

    engine->setup_config_watcher();

    ReaderApp app(engine, pdf_path);
    if (!app.init()) {
        std::cerr << "[miqureader] Failed to initialize ReaderApp.\n";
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
