#include "dbus_service.hpp"
#include "file_chooser_window.hpp"

#include <miqutoolkit/core/app_engine.hpp>

#include <csignal>
#include <iostream>
#include <memory>
#include <string>
#include <unordered_map>

namespace {
std::shared_ptr<miqu::AppEngine> g_engine;

void handle_signal(int /*sig*/) {
    if (g_engine) {
        g_engine->post([]() { g_engine->quit(0); });
    }
}
} // namespace

int main(int argc, char** argv) {
    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "-h" || arg == "--help") {
            std::cout << "Usage: xdg-desktop-portal-miqu\n"
                      << "Native XDG Desktop Portal backend for the Miqu Wayland Desktop.\n";
            return 0;
        }
    }

    auto engine = miqu::AppEngine::create();
    if (!engine) {
        std::cerr << "[xdg-desktop-portal-miqu] Failed to initialize miqutoolkit AppEngine\n";
        return 1;
    }
    g_engine = engine;
    engine->set_quit_on_last_window_closed(false);

    std::signal(SIGINT, handle_signal);
    std::signal(SIGTERM, handle_signal);

    std::unordered_map<std::string, std::shared_ptr<miqu_portal::FileChooserWindow>> active_windows;
    miqu_portal::PortalDBusService dbus;

    auto on_open = [&engine, &active_windows](
                       const miqu_portal::FileChooserRequest& req,
                       std::function<void(miqu_portal::FileChooserResult)> reply_cb) {
        engine->post([&active_windows, req, reply_cb = std::move(reply_cb)]() mutable {
            std::string handle = req.request_handle;
            auto win = std::make_shared<miqu_portal::FileChooserWindow>(
                req,
                [&active_windows, handle, reply_cb = std::move(reply_cb)](miqu_portal::FileChooserResult res) {
                    active_windows.erase(handle);
                    if (reply_cb) reply_cb(std::move(res));
                });
            active_windows[handle] = win;
            win->show();
        });
    };

    auto on_close = [&engine, &active_windows](const std::string& handle) {
        engine->post([&active_windows, handle]() {
            auto it = active_windows.find(handle);
            if (it != active_windows.end()) {
                it->second->close_from_portal();
                active_windows.erase(it);
            }
        });
    };

    if (!dbus.start(std::move(on_open), std::move(on_close))) {
        std::cerr << "[xdg-desktop-portal-miqu] Failed to start D-Bus service\n";
        return 1;
    }

    int rc = engine->enter_loop();
    dbus.stop();
    g_engine.reset();
    return rc;
}
