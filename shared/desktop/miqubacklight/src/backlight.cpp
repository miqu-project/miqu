#include "miqubacklight/backlight.hpp"
#include <miquproc/process_utils.hpp>

#include <algorithm>
#include <charconv>
#include <cmath>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <vector>

namespace fs = std::filesystem;

namespace miqubacklight {

BacklightInfo get_info() {
    BacklightInfo info;

    // 1. Zero-fork fast path: read directly from sysfs backlight
    std::error_code ec;
    const fs::path sysfs_backlight("/sys/class/backlight");
    if (fs::exists(sysfs_backlight, ec) && fs::is_directory(sysfs_backlight, ec)) {
        for (const auto& entry : fs::directory_iterator(sysfs_backlight, ec)) {
            fs::path cur_p = entry.path() / "brightness";
            fs::path max_p = entry.path() / "max_brightness";
            if (fs::exists(cur_p, ec) && fs::exists(max_p, ec)) {
                std::ifstream cur_f(cur_p);
                std::ifstream max_f(max_p);
                long cur_val = 0, max_val = 0;
                if (cur_f >> cur_val && max_f >> max_val && max_val > 0) {
                    info.device_name = entry.path().filename().string();
                    info.device_path = entry.path().string();
                    info.current_brightness = static_cast<int>(cur_val);
                    info.max_brightness = static_cast<int>(max_val);
                    info.percent = std::clamp(static_cast<int>(std::round((cur_val * 100.0) / max_val)), 1, 100);
                    info.available = true;
                    return info;
                }
            }
        }
    }

    // 2. Fallback to brightnessctl -m
    std::string out = miquproc::exec_capture({"brightnessctl", "-m"}).stdout_str;
    if (out.empty()) return info;

    std::stringstream ss(out);
    std::string token;
    std::vector<std::string> tokens;
    while (std::getline(ss, token, ',')) {
        tokens.push_back(token);
    }

    if (tokens.size() >= 5) {
        info.device_name = tokens[0];
        std::from_chars(tokens[2].data(), tokens[2].data() + tokens[2].size(), info.current_brightness);
        std::string pct_str = tokens[3];
        if (!pct_str.empty() && pct_str.back() == '%') pct_str.pop_back();
        int pct = 50;
        if (std::from_chars(pct_str.data(), pct_str.data() + pct_str.size(), pct).ec == std::errc{}) {
            info.percent = std::clamp(pct, 1, 100);
        } else {
            info.percent = 50;
        }
        std::from_chars(tokens[4].data(), tokens[4].data() + tokens[4].size(), info.max_brightness);
        info.available = true;
    }

    return info;
}

void set_brightness(int percent, const std::string& device_name) {
    int p = std::clamp(percent, 1, 100);
    std::string pct_arg = std::to_string(p) + "%";
    if (!device_name.empty()) {
        miquproc::exec_detached({"brightnessctl", "-d", device_name, "set", pct_arg, "-q"});
    } else {
        miquproc::exec_detached({"brightnessctl", "set", pct_arg, "-q"});
    }
}

} // namespace miqubacklight
