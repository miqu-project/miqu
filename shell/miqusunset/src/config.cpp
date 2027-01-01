#include "config.hpp"
#include <cstdio>

#include <miqutoolkit/core/fs_utils.hpp>

#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iostream>

namespace fs = std::filesystem;

namespace miqusunset {

namespace {

std::string trim(const std::string& s) {
    size_t start = 0;
    while (start < s.size() && std::isspace(static_cast<unsigned char>(s[start]))) {
        ++start;
    }
    size_t end = s.size();
    while (end > start && std::isspace(static_cast<unsigned char>(s[end - 1]))) {
        --end;
    }
    return s.substr(start, end - start);
}

std::string to_lower(std::string s) {
    for (char& c : s) {
        c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    return s;
}

bool parse_bool(const std::string& val, bool fallback) {
    std::string v = to_lower(val);
    if (v == "true" || v == "1" || v == "yes" || v == "on") return true;
    if (v == "false" || v == "0" || v == "no" || v == "off") return false;
    return fallback;
}

bool parse_hhmm(const std::string& val, int& hour, int& minute) {
    size_t colon = val.find(':');
    if (colon == std::string::npos) return false;
    try {
        int h = std::stoi(val.substr(0, colon));
        int m = std::stoi(val.substr(colon + 1));
        if (h < 0 || h > 23 || m < 0 || m > 59) return false;
        hour = h;
        minute = m;
        return true;
    } catch (...) {
        return false;
    }
}

} // namespace

std::string Config::expand_home(const std::string& path) {
    if (path.empty() || path[0] != '~') return path;
    const char* home = std::getenv("HOME");
    if (!home) return path;
    if (path.size() == 1 || path[1] == '/') {
        return std::string(home) + path.substr(1);
    }
    return path;
}

std::string Config::resolve_default_config() {
    std::string user_conf = miqu::FsUtils::get_user_config_file("miqusunset");
    std::error_code ec;
    if (!user_conf.empty() && fs::exists(user_conf, ec)) {
        return user_conf;
    }
    return miqu::FsUtils::get_system_config_file("miqusunset");
}

bool Config::load_file(const std::string& path) {
    std::ifstream file(path);
    if (!file.is_open()) {
        return false;
    }

    std::string line;
    int line_num = 0;
    while (std::getline(file, line)) {
        ++line_num;
        size_t hash = line.find('#');
        if (hash != std::string::npos) {
            line = line.substr(0, hash);
        }
        line = trim(line);
        if (line.empty() || (line.front() == '[' && line.back() == ']')) {
            continue;
        }

        size_t eq = line.find('=');
        if (eq == std::string::npos) {
            continue;
        }

        std::string key = to_lower(trim(line.substr(0, eq)));
        std::string val = trim(line.substr(eq + 1));

        // Strip matching quotes if present
        if (val.size() >= 2 &&
            ((val.front() == '"' && val.back() == '"') ||
             (val.front() == '\'' && val.back() == '\''))) {
            val = val.substr(1, val.size() - 2);
        }

        if (key == "enabled") {
            enabled = parse_bool(val, enabled);
        } else if (key == "mode") {
            std::string m = to_lower(val);
            if (m == "auto") mode = ScheduleMode::Auto;
            else if (m == "solar") mode = ScheduleMode::Solar;
            else if (m == "schedule") mode = ScheduleMode::Schedule;
        } else if (key == "latitude") {
            try {
                latitude = std::clamp(std::stod(val), -90.0, 90.0);
                has_latitude = true;
            } catch (...) {
                std::cerr << "[miqusunset] Warning: invalid latitude on line " << line_num << "\n";
            }
        } else if (key == "longitude") {
            try {
                longitude = std::clamp(std::stod(val), -180.0, 180.0);
                has_longitude = true;
            } catch (...) {
                std::cerr << "[miqusunset] Warning: invalid longitude on line " << line_num << "\n";
            }
        } else if (key == "sunrise_time") {
            if (!parse_hhmm(val, sunrise_hour, sunrise_minute)) {
                std::cerr << "[miqusunset] Warning: invalid sunrise_time on line " << line_num << "\n";
            }
        } else if (key == "sunset_time") {
            if (!parse_hhmm(val, sunset_hour, sunset_minute)) {
                std::cerr << "[miqusunset] Warning: invalid sunset_time on line " << line_num << "\n";
            }
        } else if (key == "day_temp") {
            try {
                day_temp = std::clamp(std::stoi(val), 1000, 10000);
            } catch (const std::exception& e) { std::fprintf(stderr, "[config] Ignored error: %s\n", e.what()); }
        } else if (key == "night_temp") {
            try {
                night_temp = std::clamp(std::stoi(val), 1000, 10000);
            } catch (const std::exception& e) { std::fprintf(stderr, "[config] Ignored error: %s\n", e.what()); }
        } else if (key == "transition_minutes") {
            try {
                transition_minutes = std::clamp(std::stoi(val), 0, 180);
            } catch (const std::exception& e) { std::fprintf(stderr, "[config] Ignored error: %s\n", e.what()); }
        }
    }

    return true;
}

} // namespace miqusunset
