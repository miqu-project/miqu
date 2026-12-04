#include "paint_app.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <filesystem>
#include <iostream>

namespace fs = std::filesystem;
using namespace miqu;

int main(int argc, char* argv[]) {
    bool auto_exit = false;
    std::string file_to_open;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--help" || arg == "-h") {
            std::cout << "miqupaint — Classic Native Raster Paint App\n\n"
                      << "Usage: miqupaint [OPTIONS] [IMAGE_FILE]\n\n"
                      << "Options:\n"
                      << "  --init-config    Generate user configuration (~/.config/miqupaint/miqupaint.conf)\n"
                      << "  --auto-exit      Initialize UI and exit immediately\n"
                      << "  -h, --help       Show this help message\n\n"
                      << "Shortcuts:\n"
                      << "  [Ctrl+N / O / S] New / Open / Save\n"
                      << "  [Ctrl+Shift+S]   Save As\n"
                      << "  [Ctrl+Z / Y]     Undo / Redo\n"
                      << "  [Ctrl++/−/0]     Zoom In / Out / Reset\n"
                      << "  [P/B/E/G/I]      Pencil / Brush / Eraser / Fill / Picker\n"
                      << "  [L/R/O/S/T]      Line / Rect / Oval / Select / Text\n"
                      << "  [X]              Swap Primary & Secondary Colors\n"
                      << "  [[ / ]]          Decrease / Increase Stroke Size\n";
            return 0;
        } else if (arg == "--init-config") {
            std::string path = FsUtils::init_user_config("miqupaint");
            std::cout << "[miqupaint] Configuration initialized at: " << path << "\n";
            return 0;
        } else if (arg == "--auto-exit") {
            auto_exit = true;
        } else if (!arg.empty() && arg[0] != '-') {
            file_to_open = arg;
        }
    }

    std::string user_conf = FsUtils::get_user_config_file("miqupaint");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqupaint");
    Config::get()->load_from_file(target_conf);

    auto engine = AppEngine::create();
    if (!engine) {
        std::cerr << "[miqupaint] Failed to initialize AppEngine.\n";
        return 1;
    }
    engine->setup_config_watcher();

    PaintApp app(engine, file_to_open);
    if (!app.init()) {
        std::cerr << "[miqupaint] Failed to initialize PaintApp.\n";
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
