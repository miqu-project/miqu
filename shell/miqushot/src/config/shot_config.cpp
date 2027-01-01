#include "shot_config.hpp"
#include <cstdio>
#include <miqutoolkit/core/config.hpp>
#include <miqutoolkit/core/fs_utils.hpp>

#include <algorithm>
#include <cctype>
#include <filesystem>
#include <fstream>
#include <sstream>

namespace fs = std::filesystem;

namespace miqushot {

namespace {

std::string trim(const std::string& s) {
    size_t start = s.find_first_not_of(" \t\r\n");
    if (start == std::string::npos) return "";
    size_t end = s.find_last_not_of(" \t\r\n");
    return s.substr(start, end - start + 1);
}

std::string strip_comment(const std::string& s) {
    bool in_single = false;
    bool in_double = false;
    for (size_t i = 0; i < s.size(); ++i) {
        char c = s[i];
        if (c == '\'' && !in_double) in_single = !in_single;
        else if (c == '"' && !in_single) in_double = !in_double;
        else if (c == '#' && !in_single && !in_double) {
            // Preserve hex color values like #ff4444 (only strip comment at start or after whitespace).
            if (i == 0 || std::isspace(static_cast<unsigned char>(s[i - 1]))) {
                return s.substr(0, i);
            }
        }
    }
    return s;
}

bool parse_bool(const std::string& v, bool fallback) {
    std::string l = v;
    std::transform(l.begin(), l.end(), l.begin(), [](unsigned char c) { return std::tolower(c); });
    if (l == "true" || l == "1" || l == "yes" || l == "on") return true;
    if (l == "false" || l == "0" || l == "no" || l == "off") return false;
    return fallback;
}

} // namespace

ShotConfig& ShotConfig::get() {
    static ShotConfig instance;
    return instance;
}

void ShotConfig::load(const std::string& custom_path) {
    std::string target_conf = custom_path;
    if (target_conf.empty()) {
        std::string user_conf = miqu::FsUtils::get_user_config_file("miqushot");
        std::error_code ec;
        target_conf = fs::exists(user_conf, ec) ? user_conf : miqu::FsUtils::get_system_config_file("miqushot");
    }
    m_active_conf_path = target_conf;

    // 1. Load into miqutoolkit Config (processes 'source =' and overlays onto toolkit defaults)
    miqu::Config::get()->load_from_file(target_conf);

    // 2. Parse miqushot-specific keys
    std::ifstream in(target_conf);
    if (in.is_open()) {
        std::string line;
        while (std::getline(in, line)) {
            line = trim(strip_comment(line));
            if (line.empty() || line[0] == '[') continue;

            auto eq = line.find('=');
            if (eq == std::string::npos) continue;
            std::string key = trim(line.substr(0, eq));
            std::string val = trim(line.substr(eq + 1));
            if (val.size() >= 2 && ((val.front() == '"' && val.back() == '"') ||
                                    (val.front() == '\'' && val.back() == '\''))) {
                val = val.substr(1, val.size() - 2);
            }

            if (key == "save_dir") save_dir = val;
            else if (key == "filename_format") filename_format = val;
            else if (key == "include_cursor") include_cursor = parse_bool(val, include_cursor);
            else if (key == "copy_on_save") copy_on_save = parse_bool(val, copy_on_save);
            else if (key == "notify_on_capture") notify_on_capture = parse_bool(val, notify_on_capture);
            else if (key == "show_magnifier") show_magnifier = parse_bool(val, show_magnifier);
            else if (key == "show_window_snap") show_window_snap = parse_bool(val, show_window_snap);
            else if (key == "backdrop_opacity") {
                try { backdrop_opacity = std::clamp(std::stod(val), 0.0, 0.9); } catch (const std::exception& e) { std::fprintf(stderr, "[shot_config] Ignored error: %s\n", e.what()); }
            } else if (key == "default_stroke_width") {
                try { default_stroke_width = std::clamp(std::stod(val), 1.0, 24.0); } catch (const std::exception& e) { std::fprintf(stderr, "[shot_config] Ignored error: %s\n", e.what()); }
            } else if (key == "pixelate_block_size") {
                try { pixelate_block_size = std::clamp(std::stoi(val), 4, 48); } catch (const std::exception& e) { std::fprintf(stderr, "[shot_config] Ignored error: %s\n", e.what()); }
            } else if (key == "default_annotation_color") {
                default_annotation_color = miqu::Color::from_hex(val);
            }
        }
    }

    sync_theme();
}

void ShotConfig::sync_theme() {
    auto cfg = miqu::Config::get();
    surface = cfg->colors.surface;
    on_surface = cfg->colors.on_surface;
    surface_variant = cfg->colors.surface_variant;
    primary = cfg->colors.primary;
    on_primary = cfg->colors.on_primary;
    outline = cfg->colors.outline;
    font_family = cfg->metrics.font_family;
    font_size = cfg->metrics.font_size;
    corner_radius = cfg->metrics.corner_radius;
}

} // namespace miqushot
