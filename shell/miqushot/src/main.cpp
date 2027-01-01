#include "capture/image_io.hpp"
#include <cstdio>
#include "capture/ipc_windows.hpp"
#include "capture/screencopy.hpp"
#include "config/shot_config.hpp"
#include "ui/shot_overlay.hpp"

#include <miqutoolkit/core/app_engine.hpp>
#include <miqutoolkit/core/config.hpp>
#include <csignal>
#include <iostream>
#include <string>
#include <unistd.h>

namespace {

enum class CaptureMode {
    Region,
    Full,
    Window,
    Output
};

void sig_handler(int) {
    if (miqu::AppEngine::instance()) {
        miqu::AppEngine::instance()->quit(0);
    }
}

void print_help() {
    std::cout << "miqushot — Wayland Screenshot & Annotation Utility\n\n"
              << "Usage: miqushot [OPTIONS]\n\n"
              << "Capture Modes:\n"
              << "  -r, --region             Interactive region / window selection (default)\n"
              << "  -f, --full               Capture entire desktop (all outputs)\n"
              << "  -w, --window             Capture currently focused window\n"
              << "  -o, --output <name>      Capture specific monitor/output by name\n\n"
              << "Options:\n"
              << "  -e, --edit               Open captured fullscreen/window in annotation editor\n"
              << "  -c, --cursor             Include mouse cursor in capture\n"
              << "  -d, --delay <seconds>    Delay in seconds before capturing\n"
              << "  -s, --save <path>        Save output to specified file path\n"
              << "  --copy, --clipboard      Copy directly to clipboard (skip disk save in -f/-w/-o)\n"
              << "  --config <path>          Use custom configuration file\n"
              << "  --init-config            Generate default user configuration file\n"
              << "  -h, --help               Show this help message and exit\n";
}

} // namespace

int main(int argc, char* argv[]) {
    CaptureMode mode = CaptureMode::Region;
    std::string target_output;
    std::string custom_config;
    std::string save_path;
    bool edit_mode = false;
    bool force_cursor = false;
    bool clipboard_only = false;
    int delay_sec = 0;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "-h" || arg == "--help") {
            print_help();
            return 0;
        } else if (arg == "--init-config") {
            std::string res = miqu::Config::init_user_config("miqushot", "miqushot.conf");
            if (!res.empty()) {
                std::cout << "[miqushot] Configuration initialized at: " << res << "\n";
            } else {
                std::cout << "[miqushot] Configuration file could not be created.\n";
                return 1;
            }
            return 0;
        } else if (arg == "-r" || arg == "--region") {
            mode = CaptureMode::Region;
        } else if (arg == "-f" || arg == "--full") {
            mode = CaptureMode::Full;
        } else if (arg == "-w" || arg == "--window") {
            mode = CaptureMode::Window;
        } else if ((arg == "-o" || arg == "--output") && i + 1 < argc) {
            mode = CaptureMode::Output;
            target_output = argv[++i];
        } else if (arg == "-e" || arg == "--edit") {
            edit_mode = true;
        } else if (arg == "-c" || arg == "--cursor") {
            force_cursor = true;
        } else if ((arg == "-d" || arg == "--delay") && i + 1 < argc) {
            try { delay_sec = std::max(0, std::stoi(argv[++i])); } catch (const std::exception& e) { std::fprintf(stderr, "[main] Ignored error: %s\n", e.what()); }
        } else if ((arg == "-s" || arg == "--save") && i + 1 < argc) {
            save_path = argv[++i];
        } else if (arg == "--copy" || arg == "--clipboard") {
            clipboard_only = true;
        } else if (arg == "--config" && i + 1 < argc) {
            custom_config = argv[++i];
        }
    }

    std::signal(SIGINT, sig_handler);
    std::signal(SIGTERM, sig_handler);

    miqushot::ShotConfig::get().load(custom_config);

    auto engine = miqu::AppEngine::create();
    if (!engine) {
        std::cerr << "[miqushot] Failed to initialize Wayland AppEngine.\n";
        return 1;
    }

    engine->setup_config_watcher();
    engine->add_theme_change_listener([]() {
        miqushot::ShotConfig::get().sync_theme();
    });

    bool should_enter_loop = false;

    auto run_capture = [engine, mode, target_output, save_path, edit_mode, force_cursor, clipboard_only, &should_enter_loop]() -> int {
        const auto& cfg = miqushot::ShotConfig::get();
        bool with_cursor = force_cursor || cfg.include_cursor;

        miqushot::ScreenCapturer capturer(engine->get_display(), engine->get_shm());
        if (!capturer.is_supported()) {
            std::cerr << "[miqushot] Compositor does not expose ext_image_copy_capture_manager_v1.\n";
            return 1;
        }

        if (mode == CaptureMode::Region || (mode == CaptureMode::Full && edit_mode)) {
            auto outputs = capturer.capture_all_outputs(with_cursor);
            if (outputs.empty()) {
                std::cerr << "[miqushot] Failed to capture any output.\n";
                return 1;
            }
            std::vector<miqushot::WindowRect> wins;
            if (cfg.show_window_snap) {
                wins = miqushot::query_windows(true);
            }
            auto start_mode = (mode == CaptureMode::Full)
                ? miqushot::OverlayStartMode::EditFull
                : miqushot::OverlayStartMode::RegionSelect;

            if (!miqushot::launch_shot_overlay(std::move(outputs), std::move(wins), start_mode, save_path, clipboard_only)) {
                return 1;
            }
            engine->set_quit_on_last_window_closed(true);
            should_enter_loop = true;
            return 0;
        }

        // Non-interactive immediate capture modes (-f, -w, -o)
        miqushot::CairoSurfacePtr result_surf;
        if (mode == CaptureMode::Output) {
            auto out = capturer.capture_output_by_name(target_output, with_cursor);
            if (!out) {
                std::cerr << "[miqushot] Output not found or capture failed: " << target_output << "\n";
                return 1;
            }
            result_surf = std::move(out->surface);
        } else if (mode == CaptureMode::Window) {
            auto active_win = miqushot::query_active_window();
            if (!active_win) {
                std::cerr << "[miqushot] No active window found.\n";
                return 1;
            }
            auto outputs = capturer.capture_all_outputs(with_cursor);
            result_surf = miqushot::ScreenCapturer::composite_region(
                outputs, active_win->x, active_win->y, active_win->width, active_win->height
            );
        } else {
            auto outputs = capturer.capture_all_outputs(with_cursor);
            int min_x = 0, min_y = 0;
            result_surf = miqushot::ScreenCapturer::composite_all(outputs, min_x, min_y);
        }

        if (!result_surf) {
            std::cerr << "[miqushot] Screenshot capture failed.\n";
            return 1;
        }

        if (clipboard_only) {
            bool ok = miqushot::copy_surface_to_clipboard(result_surf.get());
            if (ok && cfg.notify_on_capture) {
                miqushot::send_notification("Screenshot Copied", "Captured image copied to clipboard.");
            }
            return ok ? 0 : 1;
        }

        std::string out_path = save_path.empty()
            ? miqushot::build_screenshot_path(cfg.save_dir, cfg.filename_format)
            : save_path;
        bool saved = miqushot::save_surface(result_surf.get(), out_path);
        if (saved && cfg.copy_on_save) {
            miqushot::copy_surface_to_clipboard(result_surf.get());
        }
        if (saved && cfg.notify_on_capture) {
            miqushot::send_notification("Screenshot Saved", out_path, out_path);
        }
        return saved ? 0 : 1;
    };

    if (delay_sec > 0) {
        engine->set_quit_on_last_window_closed(false);
        engine->post_delayed(delay_sec * 1000, [engine, &run_capture]() {
            int rc = run_capture();
            if (rc != 0 || !engine->get_quit_on_last_window_closed()) {
                engine->quit(rc);
            }
        });
        return engine->enter_loop();
    }

    int rc = run_capture();
    if (rc != 0 || !should_enter_loop) {
        return rc;
    }
    return engine->enter_loop();
}
