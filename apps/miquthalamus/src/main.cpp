#include "ai_client.hpp"
#include "single_instance.hpp"
#include "thalamus_app.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <filesystem>
#include <iostream>

namespace fs = std::filesystem;
using namespace miqu;

int main(int argc, char* argv[]) {
    bool auto_exit = false;
    bool toggle_mode = false;
    bool ocr_mode = false;
    bool settings_mode = false;
    std::string query;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "--help" || arg == "-h") {
            std::cout << "miquthalamus — Miqu Desktop AI Assistant & Command Router\n\n"
                      << "Usage: miquthalamus [OPTIONS]\n\n"
                      << "Options:\n"
                      << "  --query <text>   Submit a prompt or deterministic command\n"
                      << "  --toggle         Focus an existing instance or launch\n"
                      << "  --ocr            Capture screen region and run OCR (requires tesseract)\n"
                      << "  --settings       Open with AI provider settings expanded\n"
                      << "  --init-config    Generate user config (~/.config/miquthalamus/miquthalamus.conf)\n"
                      << "  --auto-exit      Initialize UI and exit immediately\n"
                      << "  -h, --help       Show this help message\n";
            return 0;
        } else if (arg == "--init-config") {
            std::string path = FsUtils::init_user_config("miquthalamus");
            std::cout << "[miquthalamus] Configuration initialized at: " << path << "\n";
            return 0;
        } else if (arg == "--auto-exit") {
            auto_exit = true;
        } else if (arg == "--toggle") {
            toggle_mode = true;
        } else if (arg == "--ocr") {
            ocr_mode = true;
        } else if (arg == "--settings") {
            settings_mode = true;
        } else if (arg == "--query" && i + 1 < argc) {
            query = argv[++i];
        }
    }

    // Forward to running single-instance daemon when possible
    if (!auto_exit) {
        if (!query.empty() && miquthalamus::SingleInstance::send_command("QUERY:" + query)) return 0;
        if (ocr_mode && miquthalamus::SingleInstance::send_command("OCR")) return 0;
        if (settings_mode && miquthalamus::SingleInstance::send_command("SETTINGS")) return 0;
        if (toggle_mode && miquthalamus::SingleInstance::send_command("SHOW")) return 0;
    }

    std::string user_conf = FsUtils::get_user_config_file("miquthalamus");
    std::error_code ec;
    std::string target_conf = fs::exists(user_conf, ec) ? user_conf : FsUtils::get_system_config_file("miquthalamus");
    Config::get()->load_from_file(target_conf);

    miquthalamus::AiClient::global_init();
    struct CurlGlobalGuard {
        ~CurlGlobalGuard() { miquthalamus::AiClient::global_cleanup(); }
    } curl_guard;

    auto engine = AppEngine::create();
    if (!engine) {
        std::cerr << "[miquthalamus] Failed to initialize AppEngine.\n";
        return 1;
    }

    engine->setup_config_watcher();

    miquthalamus::ThalamusApp app(engine, query, ocr_mode, settings_mode);
    if (!app.init()) {
        std::cerr << "[miquthalamus] Failed to initialize ThalamusApp.\n";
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
