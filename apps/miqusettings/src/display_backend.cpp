#include "display_backend.hpp"
#include <miquproc/process_utils.hpp>
#include <miqubacklight/backlight.hpp>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <vector>
#include <algorithm>
#include <cmath>
#include <mutex>

namespace miqu {

namespace fs = std::filesystem;

static std::mutex s_gamma_mutex;
static int s_last_k = -1;

DisplayBrightnessInfo DisplayBackend::get_brightness_info() {
    auto s = miqubacklight::get_info();
    DisplayBrightnessInfo info;
    if (!s.device_name.empty()) info.device_name = s.device_name;
    info.current_brightness = s.current_brightness;
    info.max_brightness = s.max_brightness;
    info.percent = s.percent;
    info.available = s.available;
    return info;
}

int DisplayBackend::get_brightness_percent() {
    return get_brightness_info().percent;
}

void DisplayBackend::set_brightness_percent(int percent) {
    auto info = get_brightness_info();
    miqubacklight::set_brightness(percent, info.device_name);
}

void DisplayBackend::sync_item_state(const std::shared_ptr<SettingItem>& item) {
    if (!item) return;

    DisplayBrightnessInfo info = get_brightness_info();
    if (!info.available) return;

    item->brightness_val = std::clamp(info.percent / 100.0f, 0.01f, 1.0f);

    std::vector<TelemetryEntry> tele;
    tele.push_back({"Backlight Interface", info.device_name + " (/sys/class/backlight)"});
    tele.push_back({"Current Level", std::to_string(info.current_brightness) + " / " + std::to_string(info.max_brightness) + " steps (" + std::to_string(info.percent) + "%)"});
    tele.push_back({"Controller CLI", "brightnessctl (native Arch Linux)"});
    tele.push_back({"Minimum Brightness", "1% (Prevents full blackout)"});
    item->telemetry = tele;
    item->telemetry_title = "Backlight & panel specifications";
}

bool DisplayBackend::is_available() {
    std::error_code ec;
    return fs::exists("/usr/bin/miquctl", ec) || fs::exists("/sys/class/backlight", ec);
}

bool DisplayBackend::is_night_light_active() {
    std::string out = miquproc::exec_capture({"miquctl", "-j", "gamma"}).stdout_str;
    if (out.find("\"enabled\":true") != std::string::npos ||
        out.find("\"enabled\": true") != std::string::npos) {
        return true;
    }
    return miquproc::exec_capture({"pgrep", "-x", "gammastep"}).ok();
}

int DisplayBackend::get_gamma_temperature() {
    std::string out = miquproc::exec_capture({"miquctl", "-j", "gamma"}).stdout_str;
    size_t tpos = out.find("\"temperature\":");
    if (tpos != std::string::npos) {
        size_t val_pos = tpos + 14;
        while (val_pos < out.size() && (out[val_pos] == ' ' || out[val_pos] == '\t')) {
            ++val_pos;
        }
        try {
            return std::clamp(std::stoi(out.substr(val_pos)), 1000, 10000);
        } catch (const std::exception& e) { std::fprintf(stderr, "[display_backend] Ignored error: %s\n", e.what()); }
    }
    return 4500;
}

void DisplayBackend::set_night_light_enabled(bool enabled, int temp_k) {
    if (enabled) {
        int k = std::clamp(temp_k, 1000, 10000);
        {
            std::lock_guard<std::mutex> lock(s_gamma_mutex);
            s_last_k = k;
        }
        miquproc::exec_detached({"miquctl", "gamma", std::to_string(k)});
    } else {
        {
            std::lock_guard<std::mutex> lock(s_gamma_mutex);
            s_last_k = -1;
        }
        miquproc::exec_detached({"miquctl", "gamma", "off"});
    }
}

void DisplayBackend::set_gamma_temperature(int temp_k) {
    int k = std::clamp(temp_k, 1000, 10000);
    {
        std::lock_guard<std::mutex> lock(s_gamma_mutex);
        if (s_last_k == k) return;
        s_last_k = k;
    }
    miquproc::exec_detached({"miquctl", "gamma", std::to_string(k)});
}

int DisplayBackend::kelvin_from_warmth(float warmth) {
    warmth = std::clamp(warmth, 0.0f, 1.0f);
    return std::clamp(static_cast<int>(std::round(6500.0f - warmth * 3800.0f)), 2700, 6500);
}

float DisplayBackend::warmth_from_kelvin(int kelvin) {
    kelvin = std::clamp(kelvin, 2700, 6500);
    return std::clamp((6500.0f - static_cast<float>(kelvin)) / 3800.0f, 0.0f, 1.0f);
}

void DisplayBackend::sync_nightlight_state(const std::shared_ptr<SettingItem>& item) {
    if (!item) return;

    bool active = is_night_light_active();
    int temp_k = get_gamma_temperature();

    item->nightlight_cfg.enabled = active;
    item->nightlight_cfg.warmth = warmth_from_kelvin(temp_k);

    std::string temp_desc;
    if (temp_k >= 6000) temp_desc = "Daylight (Standard D65)";
    else if (temp_k >= 5000) temp_desc = "Mild Soft White";
    else if (temp_k >= 4000) temp_desc = "Balanced Warm Neutral";
    else if (temp_k >= 3000) temp_desc = "Sunset Amber";
    else temp_desc = "Deep Candle Glow";

    item->telemetry = {
        {"Active State", active ? "Enabled (Filtering blue wavelengths)" : "Disabled (Standard Daylight)"},
        {"Color Temperature", std::to_string(temp_k) + " K (" + temp_desc + ")"},
        {"Daylight Target", "6500 K (CIE Standard Illuminant D65)"},
        {"Wayland Protocol", "wlr-gamma-control-v1 (Direct Hardware DRM)"},
        {"Compositor Engine", "miquland Native (Planckian Blackbody LUT)"},
        {"IPC Controller", "miquctl gamma [temp|on|off|toggle]"}
    };
    item->telemetry_title = "Gamma & color specifications";
}

} // namespace miqu
