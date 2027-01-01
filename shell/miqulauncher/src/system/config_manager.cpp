#include "config_manager.hpp"
#include <cstdio>
#include <miqutoolkit/miqutoolkit.hpp>
#include <filesystem>
#include <fstream>
#include <cstdlib>
#include <algorithm>

namespace miqu {

namespace fs = std::filesystem;

static std::string trim_str(const std::string& str) {
    size_t first = str.find_first_not_of(" \t\r\n\"'");
    if (first == std::string::npos) return "";
    size_t last = str.find_last_not_of(" \t\r\n\"'");
    return str.substr(first, (last - first + 1));
}

static bool parse_bool_val(std::string val) {
    std::transform(val.begin(), val.end(), val.begin(), ::tolower);
    return (val == "true" || val == "1" || val == "yes" || val == "on");
}

static ContextAction parse_action_line(const std::string& raw) {
    ContextAction act;
    if (raw == "---" || raw == "separator") {
        act.is_separator = true;
        return act;
    }

    std::vector<std::string> parts;
    size_t start = 0;
    while (start <= raw.size()) {
        size_t bar = raw.find('|', start);
        if (bar == std::string::npos) {
            parts.push_back(trim_str(raw.substr(start)));
            break;
        }
        parts.push_back(trim_str(raw.substr(start, bar - start)));
        start = bar + 1;
    }

    if (parts.empty()) return act;
    act.label = parts[0];
    if (!act.label.empty() && act.label.back() == '!') {
        act.destructive = true;
        act.label.pop_back();
        act.label = trim_str(act.label);
    }

    for (size_t i = 1; i < parts.size(); ++i) {
        size_t eq = parts[i].find('=');
        if (eq == std::string::npos) continue;
        std::string k = trim_str(parts[i].substr(0, eq));
        std::string v = trim_str(parts[i].substr(eq + 1));
        std::transform(k.begin(), k.end(), k.begin(), ::tolower);

        if (k == "icon") act.icon = v;
        else if (k == "cmd" || k == "command") act.command = v;
        else if (k == "stdout") act.stdout_text = v;
        else if (k == "id") act.id = v;
        else if (k == "destructive") act.destructive = parse_bool_val(v);
        else if (k == "keep_open" || k == "keep") act.keep_open = parse_bool_val(v);
        else if (k == "refresh") {
            act.refresh = parse_bool_val(v);
            if (act.refresh) act.keep_open = true;
        } else if (k == "confirm") {
            act.requires_confirm = !v.empty() && v != "false" && v != "0";
            if (act.requires_confirm && v != "true" && v != "1") {
                act.confirm_prompt = v;
            }
        }
    }
    return act;
}

std::string ConfigManager::get_user_config_path() {
    return FsUtils::get_user_config_file("miqulauncher");
}

void ConfigManager::load(LauncherConfig& config) {
    std::string target_path;
    if (!config.config_path.empty() && fs::exists(config.config_path)) {
        target_path = config.config_path;
    } else {
        std::string user_path = get_user_config_path();
        target_path = fs::exists(user_path) ? user_path : FsUtils::get_system_config_file("miqulauncher");
    }

    if (target_path.empty() || !fs::exists(target_path)) {
        return;
    }

    // 1. Let Config load all colors and metrics from this config file
    Config::get()->load_from_file(target_path);

    // 2. Parse launcher-specific layout properties
    std::ifstream file(target_path);
    if (!file.is_open()) return;

    std::string line;
    std::string current_section;
    while (std::getline(file, line)) {
        line = trim_str(line);
        if (line.empty() || line[0] == '#' || line[0] == ';') continue;

        if (line.front() == '[' && line.back() == ']') {
            current_section = trim_str(line.substr(1, line.size() - 2));
            std::transform(current_section.begin(), current_section.end(), current_section.begin(), ::tolower);
            continue;
        }

        size_t eq_pos = line.find('=');
        if (eq_pos == std::string::npos) continue;

        std::string key = trim_str(line.substr(0, eq_pos));
        std::string val = trim_str(line.substr(eq_pos + 1));

        for (size_t i = 1; i < val.size(); ++i) {
            if (val[i] == '#' && (val[i - 1] == ' ' || val[i - 1] == '\t')) {
                val = trim_str(val.substr(0, i));
                break;
            }
        }

        if (current_section == "drun.actions" && key == "action") {
            ContextAction act = parse_action_line(val);
            if (act.is_separator || !act.label.empty()) {
                config.drun_custom_actions.push_back(std::move(act));
            }
            continue;
        }
        if (current_section.rfind("menu.", 0) == 0 && key == "action") {
            std::string menu_name = current_section.substr(5);
            if (!menu_name.empty()) {
                ContextAction act = parse_action_line(val);
                if (act.is_separator || !act.label.empty()) {
                    config.menu_profiles[menu_name].push_back(std::move(act));
                }
            }
            continue;
        }

        if (key == "width") {
            try { config.width = std::max(200, std::stoi(val)); } catch (const std::exception& e) { std::fprintf(stderr, "[config_manager] Ignored error: %s\n", e.what()); }
        } else if (key == "height") {
            try { config.height = std::max(150, std::stoi(val)); } catch (const std::exception& e) { std::fprintf(stderr, "[config_manager] Ignored error: %s\n", e.what()); }
        } else if (key == "cell_size") {
            try { config.cell_size = std::max(30, std::stoi(val)); } catch (const std::exception& e) { std::fprintf(stderr, "[config_manager] Ignored error: %s\n", e.what()); }
        } else if (key == "spacing") {
            try { config.spacing = std::max(0, std::stoi(val)); } catch (const std::exception& e) { std::fprintf(stderr, "[config_manager] Ignored error: %s\n", e.what()); }
        } else if (key == "edge_padding" || key == "padding") {
            try { config.edge_padding = std::clamp(std::stoi(val), 0, 80); } catch (const std::exception& e) { std::fprintf(stderr, "[config_manager] Ignored error: %s\n", e.what()); }
        } else if (key == "show_subtitles") {
            std::string lower_val = val;
            std::transform(lower_val.begin(), lower_val.end(), lower_val.begin(), ::tolower);
            config.show_subtitles = (lower_val == "true" || lower_val == "1" || lower_val == "yes" || lower_val == "on");
        } else if (key == "selection_border") {
            std::string lower_val = val;
            std::transform(lower_val.begin(), lower_val.end(), lower_val.begin(), ::tolower);
            config.selection_border = (lower_val == "true" || lower_val == "1" || lower_val == "yes" || lower_val == "on");
        } else if (key == "search_focus_border") {
            std::string lower_val = val;
            std::transform(lower_val.begin(), lower_val.end(), lower_val.begin(), ::tolower);
            config.search_focus_border = (lower_val == "true" || lower_val == "1" || lower_val == "yes" || lower_val == "on");
        } else if (key == "search_width_percent") {
            try { config.search_width_percent = std::clamp(std::stoi(val), 20, 100); } catch (const std::exception& e) { std::fprintf(stderr, "[config_manager] Ignored error: %s\n", e.what()); }
        } else if (key == "search_height") {
            try { config.search_height = std::clamp(std::stoi(val), 28, 64); } catch (const std::exception& e) { std::fprintf(stderr, "[config_manager] Ignored error: %s\n", e.what()); }
        } else if (key == "search_elevation") {
            try { config.search_elevation = std::clamp(std::stoi(val), 0, 5); } catch (const std::exception& e) { std::fprintf(stderr, "[config_manager] Ignored error: %s\n", e.what()); }
        } else if (key == "view_mode") {
            std::string lower_val = val;
            std::transform(lower_val.begin(), lower_val.end(), lower_val.begin(), ::tolower);
            if (lower_val == "list" || lower_val == "grid") {
                config.view_mode = lower_val;
            }
        } else if (key == "search_view_mode") {
            std::string lower_val = val;
            std::transform(lower_val.begin(), lower_val.end(), lower_val.begin(), ::tolower);
            if (lower_val == "list" || lower_val == "grid" || lower_val == "inherit") {
                config.search_view_mode = lower_val;
            }
        } else if (key == "icon_theme") {
            config.icon_theme = val;
            Config::get()->metrics.icon_theme = val;
            Config::get()->notify_changed();
        }
    }
}

} // namespace miqu
