#include "picker_config.hpp"
#include <miqutoolkit/core/config.hpp>
#include <miqutoolkit/core/fs_utils.hpp>

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdio>
#include <filesystem>
#include <fstream>

namespace fs = std::filesystem;

namespace miqupicker {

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
        else if (c == '#' && !in_single && !in_double &&
                 (i == 0 || std::isspace(static_cast<unsigned char>(s[i - 1])))) {
            return s.substr(0, i);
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

PickerConfig& PickerConfig::get() {
    static PickerConfig instance;
    return instance;
}

void PickerConfig::load(const std::string& custom_path) {
    std::string target_conf = custom_path;
    if (target_conf.empty()) {
        std::string user_conf = miqu::FsUtils::get_user_config_file("miqucolorpicker");
        std::error_code ec;
        target_conf = fs::exists(user_conf, ec) ? user_conf : miqu::FsUtils::get_system_config_file("miqucolorpicker");
    }

    miqu::Config::get()->load_from_file(target_conf);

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

            if (key == "default_format") default_format = parse_format(val);
            else if (key == "uppercase_hex") uppercase_hex = parse_bool(val, uppercase_hex);
            else if (key == "zoom_level") {
                try { zoom_level = std::clamp(std::stoi(val), 4, 24); } catch (const std::exception& e) { std::fprintf(stderr, "[picker_config] Ignored error: %s\n", e.what()); }
            } else if (key == "grid_size") {
                try {
                    int g = std::clamp(std::stoi(val), 7, 25);
                    if (g % 2 == 0) g++;
                    grid_size = g;
                } catch (const std::exception& e) { std::fprintf(stderr, "[picker_config] Ignored error: %s\n", e.what()); }
            } else if (key == "copy_to_clipboard") copy_to_clipboard = parse_bool(val, copy_to_clipboard);
            else if (key == "notify_on_pick") notify_on_pick = parse_bool(val, notify_on_pick);
            else if (key == "persistent") persistent = parse_bool(val, persistent);
        }
    }

    sync_theme();
}

void PickerConfig::sync_theme() {
    auto cfg = miqu::Config::get();
    surface = cfg->colors.surface;
    on_surface = cfg->colors.on_surface;
    surface_variant = cfg->colors.surface_variant;
    primary = cfg->colors.primary;
    outline = cfg->colors.outline;
    font_family = cfg->metrics.font_family;
    corner_radius = cfg->metrics.corner_radius;
}

ColorFormat PickerConfig::parse_format(const std::string& s) {
    std::string l = s;
    std::transform(l.begin(), l.end(), l.begin(), [](unsigned char c) { return std::tolower(c); });
    if (l == "rgb") return ColorFormat::Rgb;
    if (l == "rgba") return ColorFormat::Rgba;
    if (l == "hsl") return ColorFormat::Hsl;
    if (l == "hsv" || l == "hsb") return ColorFormat::Hsv;
    return ColorFormat::Hex;
}

std::string PickerConfig::format_name(ColorFormat fmt) {
    switch (fmt) {
        case ColorFormat::Hex: return "HEX";
        case ColorFormat::Rgb: return "RGB";
        case ColorFormat::Rgba: return "RGBA";
        case ColorFormat::Hsl: return "HSL";
        case ColorFormat::Hsv: return "HSV";
    }
    return "HEX";
}

std::string PickerConfig::format_color(uint8_t r, uint8_t g, uint8_t b, ColorFormat fmt, bool uppercase_hex) {
    char buf[64];
    switch (fmt) {
        case ColorFormat::Hex:
            std::snprintf(buf, sizeof(buf), uppercase_hex ? "#%02X%02X%02X" : "#%02x%02x%02x", r, g, b);
            return buf;
        case ColorFormat::Rgb:
            std::snprintf(buf, sizeof(buf), "rgb(%u, %u, %u)", r, g, b);
            return buf;
        case ColorFormat::Rgba:
            std::snprintf(buf, sizeof(buf), "rgba(%u, %u, %u, 1.0)", r, g, b);
            return buf;
        case ColorFormat::Hsl:
        case ColorFormat::Hsv: {
            double rf = r / 255.0;
            double gf = g / 255.0;
            double bf = b / 255.0;
            double cmax = std::max({rf, gf, bf});
            double cmin = std::min({rf, gf, bf});
            double delta = cmax - cmin;

            double h = 0.0;
            if (delta > 1e-6) {
                if (cmax == rf) h = 60.0 * std::fmod(((gf - bf) / delta), 6.0);
                else if (cmax == gf) h = 60.0 * (((bf - rf) / delta) + 2.0);
                else h = 60.0 * (((rf - gf) / delta) + 4.0);
                if (h < 0.0) h += 360.0;
            }

            if (fmt == ColorFormat::Hsl) {
                double l = (cmax + cmin) * 0.5;
                double s = (delta < 1e-6) ? 0.0 : (delta / (1.0 - std::abs(2.0 * l - 1.0)));
                std::snprintf(buf, sizeof(buf), "hsl(%d, %d%%, %d%%)",
                              static_cast<int>(std::round(h)),
                              static_cast<int>(std::round(s * 100.0)),
                              static_cast<int>(std::round(l * 100.0)));
            } else {
                double s = (cmax < 1e-6) ? 0.0 : (delta / cmax);
                std::snprintf(buf, sizeof(buf), "hsv(%d, %d%%, %d%%)",
                              static_cast<int>(std::round(h)),
                              static_cast<int>(std::round(s * 100.0)),
                              static_cast<int>(std::round(cmax * 100.0)));
            }
            return buf;
        }
    }
    return "";
}

} // namespace miqupicker
