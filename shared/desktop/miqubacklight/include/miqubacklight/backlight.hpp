#pragma once

#include <string>

namespace miqubacklight {

struct BacklightInfo {
    std::string device_name;
    std::string device_path;
    int current_brightness = 50;
    int max_brightness = 100;
    int percent = 50;
    bool available = false;
};

/// Read current panel brightness via /sys/class/backlight fast path, falling back to brightnessctl -m.
BacklightInfo get_info();

/// Set panel brightness percentage (clamped 1..100) via detached brightnessctl.
void set_brightness(int percent, const std::string& device_name = "");

} // namespace miqubacklight
