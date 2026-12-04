#include "config/picker_config.hpp"
#include "ui/picker_overlay.hpp"
#include "../../miqushot/src/capture/screencopy.hpp"

#include <miqutoolkit/core/app_engine.hpp>
#include <miqutoolkit/core/config.hpp>
#include <csignal>
#include <iostream>
#include <optional>
#include <string>

namespace {

void sig_handler(int) {
    if (miqu::AppEngine::instance()) {
        miqu::AppEngine::instance()->quit(0);
    }
}

void print_help() {
    std::cout << "miqucolorpicker — Pixel-Exact Wayland Screen Color Picker\n\n"
              << "Usage: miqucolorpicker [OPTIONS]\n\n"
              << "Options:\n"
              << "  -f, --format <fmt>       Output format: hex, rgb, rgba, hsl, hsv (default: hex)\n"
              << "  --lowercase              Use lowercase hex digits (#ff4757)\n"
              << "  --uppercase              Use uppercase hex digits (#FF4757)\n"
              << "  -p, --persistent         Stay open to pick multiple colors (Esc/Right-click to exit)\n"
              << "  -n, --stdout-only        Print picked color to stdout without copying to clipboard\n"
              << "  --no-notify              Suppress desktop notification\n"
              << "  --config <path>          Use custom configuration file\n"
              << "  --init-config            Generate default user configuration file\n"
              << "  -h, --help               Show this help message and exit\n";
}

} // namespace

int main(int argc, char* argv[]) {
    std::string custom_config;
    std::optional<miqupicker::ColorFormat> fmt_override;
    std::optional<bool> uppercase_override;
    std::optional<bool> persistent_override;
    bool stdout_only = false;
    bool no_notify = false;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "-h" || arg == "--help") {
            print_help();
            return 0;
        } else if (arg == "--init-config") {
            std::string res = miqu::Config::init_user_config("miqucolorpicker", "miqucolorpicker.conf");
            if (!res.empty()) {
                std::cout << "[miqucolorpicker] Configuration initialized at: " << res << "\n";
            } else {
                std::cout << "[miqucolorpicker] Configuration file could not be created.\n";
                return 1;
            }
            return 0;
        } else if ((arg == "-f" || arg == "--format") && i + 1 < argc) {
            fmt_override = miqupicker::PickerConfig::parse_format(argv[++i]);
        } else if (arg == "--lowercase") {
            uppercase_override = false;
        } else if (arg == "--uppercase") {
            uppercase_override = true;
        } else if (arg == "-p" || arg == "--persistent") {
            persistent_override = true;
        } else if (arg == "-n" || arg == "--stdout-only") {
            stdout_only = true;
        } else if (arg == "--no-notify") {
            no_notify = true;
        } else if (arg == "--config" && i + 1 < argc) {
            custom_config = argv[++i];
        }
    }

    std::signal(SIGINT, sig_handler);
    std::signal(SIGTERM, sig_handler);

    miqupicker::PickerConfig::get().load(custom_config);

    auto engine = miqu::AppEngine::create();
    if (!engine) {
        std::cerr << "[miqucolorpicker] Failed to initialize Wayland AppEngine.\n";
        return 1;
    }

    engine->setup_config_watcher();
    engine->add_theme_change_listener([]() {
        miqupicker::PickerConfig::get().sync_theme();
    });
    engine->set_quit_on_last_window_closed(true);

    const auto& cfg = miqupicker::PickerConfig::get();
    miqushot::ScreenCapturer capturer(engine->get_display(), engine->get_shm());
    if (!capturer.is_supported()) {
        std::cerr << "[miqucolorpicker] Compositor does not expose ext_image_copy_capture_manager_v1.\n";
        return 1;
    }

    auto outputs = capturer.capture_all_outputs(false);
    if (outputs.empty()) {
        std::cerr << "[miqucolorpicker] Failed to capture any output.\n";
        return 1;
    }

    if (!miqupicker::launch_picker_overlay(
            std::move(outputs),
            fmt_override.value_or(cfg.default_format),
            uppercase_override.value_or(cfg.uppercase_hex),
            persistent_override.value_or(cfg.persistent),
            stdout_only ? false : cfg.copy_to_clipboard,
            no_notify ? false : cfg.notify_on_pick)) {
        return 1;
    }

    return engine->enter_loop();
}
