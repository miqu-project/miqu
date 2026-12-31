#include "start_button.hpp"
#include "../config/bar_config.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/view/image_view.hpp"
#include <unistd.h>
#include <sys/wait.h>
#include <cctype>
#include <csignal>
#include <fstream>
#include <filesystem>

namespace miqubar {

namespace {
bool toggle_process_by_name(const std::string& bin_name) {
    if (bin_name.empty()) return false;
    std::error_code ec;
    pid_t self = getpid();
    bool found = false;
    for (const auto& entry : std::filesystem::directory_iterator("/proc", ec)) {
        std::string dname = entry.path().filename().string();
        if (dname.empty() || !std::isdigit(static_cast<unsigned char>(dname[0]))) continue;
        pid_t pid = 0;
        try { pid = static_cast<pid_t>(std::stoi(dname)); } catch (...) { continue; }
        if (pid <= 0 || pid == self) continue;
        std::ifstream comm(entry.path() / "comm");
        std::string name;
        if (comm >> name && name == bin_name) {
            kill(pid, SIGTERM);
            found = true;
        }
    }
    return found;
}
} // namespace

StartButtonView::StartButtonView() {
    const auto& cfg = BarConfig::get();
    auto config = miqu::Config::get();

    int item_h = cfg.get_item_height();
    set_circle(false);
    set_corner_radius(config->metrics.corner_radius);
    // Make start button icon prominent and bold (24px or item_h - 16)
    int start_sz = std::max(20, std::min(cfg.icon_size, item_h - 8));
    set_icon_size(start_sz);
    set_padding(4);
    set_layout_params(miqu::LayoutParams(item_h, item_h));

    // Transparent idle background, matching workspace button flat style and hover tile
    sync_style();

    // Resolve beautiful colorful Miqu logo or configured start icon
    std::string icon_to_use = !cfg.start_icon.empty() ? cfg.start_icon : "miquland";
    std::string resolved = miqu::ImageView::resolve_icon_path(icon_to_use);
    if (resolved.empty()) {
        if (std::filesystem::exists("/usr/share/icons/hicolor/256x256/apps/miquland.png")) {
            resolved = "/usr/share/icons/hicolor/256x256/apps/miquland.png";
        } else if (std::filesystem::exists("assets/miquland.png")) {
            resolved = "assets/miquland.png";
        }
    }

    if (!resolved.empty()) {
        set_image_resource(resolved);
    } else {
        set_icon(icon_to_use);
    }

    set_on_click_listener([this]() {
        launch_menu();
    });
    set_focusable(false);
}

void StartButtonView::launch_menu() {
    const auto& cmd = BarConfig::get().launcher_cmd;
    if (cmd.empty()) return;

    // Extract binary name from cmd (e.g. "miqulauncher" from "miqulauncher -show drun")
    std::string bin_name = cmd;
    size_t space_pos = bin_name.find(' ');
    if (space_pos != std::string::npos) {
        bin_name = bin_name.substr(0, space_pos);
    }
    size_t slash_pos = bin_name.find_last_of('/');
    if (slash_pos != std::string::npos) {
        bin_name = bin_name.substr(slash_pos + 1);
    }

    if (toggle_process_by_name(bin_name)) {
        return;
    }

    // Not running: launch it cleanly in background
    pid_t pid = fork();
    if (pid == 0) {
        setsid();
        pid_t second_child = fork();
        if (second_child == 0) {
            execl("/bin/sh", "sh", "-c", cmd.c_str(), nullptr);
            _exit(127);
        }
        _exit(0);
    } else if (pid > 0) {
        waitpid(pid, nullptr, 0);
    }
}

void StartButtonView::sync_style() {
    auto config = miqu::Config::get();
    set_corner_radius(config->metrics.corner_radius);
    set_hover_color(config->colors.surface_variant.with_alpha(0.60f));
    request_redraw();
}

} // namespace miqubar
