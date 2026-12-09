#include "config.hpp"
#include "supervisor.hpp"

#include <iostream>
#include <string>

namespace {

void print_usage(const char* prog) {
    std::cout << "Usage: " << prog << " [OPTIONS] [COMMAND]\n\n"
              << "Commands:\n"
              << "  run                Start the session supervisor (default)\n"
              << "  status             Show status of managed session services\n"
              << "  restart <service>  Restart a managed service\n"
              << "  stop               Stop all managed services and exit\n\n"
              << "Options:\n"
              << "  --init-config      Create user config at ~/.config/miqusession/miqusession.conf\n"
              << "  -c, --config PATH  Use a custom miqusession.conf file\n"
              << "  --no-wayland       Run without connecting to WAYLAND_DISPLAY\n"
              << "  -h, --help         Show this help message\n";
}

} // namespace

int main(int argc, char* argv[]) {
    std::string config_path;
    bool connect_wayland = true;
    std::string command = "run";
    std::string target_service;

    for (int i = 1; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "-h" || arg == "--help") {
            print_usage(argv[0]);
            return 0;
        }
        if (arg == "--init-config") {
            std::string res = miqu::session::init_user_config();
            if (!res.empty()) {
                std::cout << "[miqusession] Configuration initialized at: " << res << "\n";
                return 0;
            }
            std::cerr << "[miqusession] Failed to initialize configuration.\n";
            return 1;
        }
        if ((arg == "-c" || arg == "--config") && i + 1 < argc) {
            config_path = argv[++i];
        } else if (arg == "--no-wayland") {
            connect_wayland = false;
        } else if (arg == "run" || arg == "status" || arg == "stop") {
            command = arg;
        } else if (arg == "restart") {
            command = "restart";
            if (i + 1 < argc) {
                target_service = argv[++i];
            } else {
                std::cerr << "Usage: " << argv[0] << " restart <service>\n";
                return 1;
            }
        } else {
            std::cerr << "Unknown argument: " << arg << "\n";
            print_usage(argv[0]);
            return 1;
        }
    }

    if (command == "status" || command == "stop") {
        return miqu::session::Supervisor::send_control_command(command);
    }
    if (command == "restart") {
        return miqu::session::Supervisor::send_control_command("restart " + target_service);
    }

    auto cfg = miqu::session::load_session_config(config_path);
    miqu::session::Supervisor supervisor(std::move(cfg), connect_wayland);
    return supervisor.run();
}
