#include "bar_config.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/fs_utils.hpp"
#include <fstream>
#include <sstream>
#include <algorithm>
#include <iostream>
#include <filesystem>

namespace miqubar {

namespace fs = std::filesystem;

BarConfig& BarConfig::get() {
    static BarConfig s_instance;
    return s_instance;
}

BarConfig::BarConfig() {
    sync_defaults_from_toolkit();
}

void BarConfig::sync_defaults_from_toolkit() {
    auto tk = miqu::Config::get();
    if (!tk) return;

    if (!tk->metrics.font_family.empty()) font_family = tk->metrics.font_family;
    if (tk->metrics.font_size > 0) font_size = tk->metrics.font_size;
    if (tk->metrics.corner_radius >= 0) {
        corner_radius = tk->metrics.corner_radius;
        if (!custom_bar_corner_radius) {
            bar_corner_tl = corner_radius;
            bar_corner_tr = corner_radius;
            bar_corner_br = corner_radius;
            bar_corner_bl = corner_radius;
        }
    }
    if (tk->metrics.border_width >= 0) border_width = tk->metrics.border_width;
}

static std::string trim(const std::string& str) {
    size_t first = str.find_first_not_of(" \t\r\n");
    if (first == std::string::npos) return "";
    size_t last = str.find_last_not_of(" \t\r\n");
    std::string out = str.substr(first, (last - first + 1));
    if (out.size() >= 2 && ((out.front() == '"' && out.back() == '"') || (out.front() == '\'' && out.back() == '\''))) {
        out = out.substr(1, out.size() - 2);
    }
    return out;
}

static bool parse_bool(const std::string& val) {
    std::string s = val;
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return (s == "true" || s == "1" || s == "yes" || s == "on");
}

static int parse_int(const std::string& val, int fallback, int min_v, int max_v = 100000) {
    try {
        return std::clamp(std::stoi(val), min_v, max_v);
    } catch (...) {
        return fallback;
    }
}

void BarConfig::load(const std::string& custom_path) {
    custom_bar_corner_radius = false;
    miqubar_outline = false;
    reserve_space = true;
    margin_top = 0;
    margin_bottom = 0;
    margin_left = 0;
    margin_right = 0;
    padding_top = 4;
    padding_bottom = 4;
    padding_left = 6;
    padding_right = 6;
    std::error_code ec;
    std::string path_to_load = custom_path;
    if (path_to_load.empty()) {
        std::string user_conf = miqu::FsUtils::get_user_config_file("miqubar");
        path_to_load = (!user_conf.empty() && fs::exists(user_conf, ec)) ? user_conf : miqu::FsUtils::get_system_config_file("miqubar");
    }

    if (!path_to_load.empty() && fs::exists(path_to_load, ec)) {
        miqu::Config::get()->load_from_file(path_to_load);
    }

    sync_defaults_from_toolkit();

    if (path_to_load.empty() || !fs::exists(path_to_load, ec)) {
        return;
    }

    std::ifstream file(path_to_load);
    if (!file.is_open()) return;

    std::string line;
    while (std::getline(file, line)) {
        std::string trimmed = trim(line);
        if (trimmed.empty() || trimmed[0] == '#' || trimmed[0] == ';') continue;
        if (trimmed[0] == '[' && trimmed.back() == ']') continue;

        size_t eq = trimmed.find('=');
        if (eq == std::string::npos) continue;

        std::string key = trim(trimmed.substr(0, eq));
        std::string val = trim(trimmed.substr(eq + 1));

        if (key == "position") position = val;
        else if (key == "height") height = parse_int(val, height, 24, 200);
        else if (key == "reserve_space") reserve_space = parse_bool(val);
        else if (key == "exclusive_zone") {
            if (val == "0" || val == "-1" || val == "false") reserve_space = false;
        }
        else if (key == "bar_corner_radius") {
            if (!val.empty()) {
                try {
                    std::string norm = val;
                    std::replace(norm.begin(), norm.end(), ',', ' ');
                    std::istringstream iss(norm);
                    std::vector<int> vals;
                    int v = 0;
                    while (iss >> v) {
                        vals.push_back(std::max(0, v));
                    }
                    if (vals.size() == 1) {
                        bar_corner_tl = bar_corner_tr = bar_corner_br = bar_corner_bl = vals[0];
                        custom_bar_corner_radius = true;
                    } else if (vals.size() == 4) {
                        bar_corner_tl = vals[0];
                        bar_corner_tr = vals[1];
                        bar_corner_br = vals[2];
                        bar_corner_bl = vals[3];
                        custom_bar_corner_radius = true;
                    } else {
                        std::cerr << "[miqubar] Invalid bar_corner_radius (expected 1 or 4 integers): " << val << std::endl;
                    }
                } catch (const std::exception&) {
                    std::cerr << "[miqubar] Invalid bar_corner_radius value: " << val << std::endl;
                }
            }
        }
        else if (key == "miqubar_outline") miqubar_outline = parse_bool(val);
        else if (key == "margin_top") margin_top = parse_int(val, margin_top, 0, 200);
        else if (key == "margin_bottom") margin_bottom = parse_int(val, margin_bottom, 0, 200);
        else if (key == "margin_left") margin_left = parse_int(val, margin_left, 0, 200);
        else if (key == "margin_right") margin_right = parse_int(val, margin_right, 0, 200);
        else if (key == "margin_horizontal") {
            int mh = parse_int(val, margin_left, 0, 200);
            margin_left = mh;
            margin_right = mh;
        }
        else if (key == "margin_vertical") {
            int mv = parse_int(val, margin_top, 0, 200);
            margin_top = mv;
            margin_bottom = mv;
        }
        else if (key == "padding_top") padding_top = parse_int(val, padding_top, 0, 100);
        else if (key == "padding_bottom") padding_bottom = parse_int(val, padding_bottom, 0, 100);
        else if (key == "padding_left") padding_left = parse_int(val, padding_left, 0, 100);
        else if (key == "padding_right") padding_right = parse_int(val, padding_right, 0, 100);
        else if (key == "padding_horizontal") {
            int ph = parse_int(val, padding_left, 0, 100);
            padding_left = ph;
            padding_right = ph;
        }
        else if (key == "padding_vertical") {
            int pv = parse_int(val, padding_top, 0, 100);
            padding_top = pv;
            padding_bottom = pv;
        }
        else if (key == "show_start") show_start = parse_bool(val);
        else if (key == "start_icon") start_icon = val;
        else if (key == "launcher_cmd") launcher_cmd = val;
        else if (key == "icon_size") icon_size = parse_int(val, icon_size, 12, 64);
        else if (key == "show_workspace_btn") show_workspace_btn = parse_bool(val);
        else if (key == "workspace_display") workspace_display = val;
        else if (key == "hover_flyout") hover_flyout = parse_bool(val);
        else if (key == "show_search") show_search = parse_bool(val);
        else if (key == "search_style") search_style = val;
        else if (key == "search_cmd") search_cmd = val;
        else if (key == "search_width") search_width = parse_int(val, search_width, 40, 600);
        else if (key == "search_placeholder") search_placeholder = val;
        else if (key == "show_taskbar") show_taskbar = parse_bool(val);
        else if (key == "group_apps") group_apps = parse_bool(val);
        else if (key == "icon_only") icon_only = parse_bool(val);
        else if (key == "max_title_chars") max_title_chars = parse_int(val, max_title_chars, 4, 128);
        else if (key == "item_max_width") item_max_width = parse_int(val, item_max_width, 40, 600);
        else if (key == "show_active_underline") show_active_underline = parse_bool(val);
        else if (key == "middle_click_close") middle_click_close = parse_bool(val);
        else if (key == "show_hover_popup") show_hover_popup = parse_bool(val);
        else if (key == "hover_popup_max_width") hover_popup_max_width = parse_int(val, hover_popup_max_width, 120, 800);
        else if (key == "hover_delay_ms") hover_delay_ms = parse_int(val, hover_delay_ms, 50, 5000);
        else if (key == "show_media") show_media = parse_bool(val);
        else if (key == "media_max_chars") media_max_chars = parse_int(val, media_max_chars, 8, 120);
        else if (key == "show_cpu") show_cpu = parse_bool(val);
        else if (key == "show_memory") show_memory = parse_bool(val);
        else if (key == "show_network") show_network = parse_bool(val);
        else if (key == "show_bluetooth") show_bluetooth = parse_bool(val);
        else if (key == "show_volume") show_volume = parse_bool(val);
        else if (key == "show_brightness") show_brightness = parse_bool(val);
        else if (key == "show_battery") show_battery = parse_bool(val);
        else if (key == "show_notifications") show_notifications = parse_bool(val);
        else if (key == "show_clock") show_clock = parse_bool(val);
        else if (key == "show_power") show_power = parse_bool(val);
        else if (key == "clock_stacked") clock_stacked = parse_bool(val);
        else if (key == "time_format") time_format = val;
        else if (key == "date_format") date_format = val;
        else if (key == "telemetry_interval_ms") telemetry_interval_ms = parse_int(val, telemetry_interval_ms, 500, 60000);
    }
}

} // namespace miqubar
