#include "sys_modules.hpp"
#include "../config/bar_config.hpp"
#include "../backend/audio_backend.hpp"
#include "../backend/backlight_backend.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/system/window_manager.hpp"
#include "miqutoolkit/system/app_manager.hpp"
#include "miqutoolkit/view/image_view.hpp"
#include <initializer_list>
#include <fstream>
#include <sstream>
#include <ctime>
#include <cmath>
#include <unistd.h>
#include <cstdlib>
#include <filesystem>
#include <iostream>
#include <pango/pangocairo.h>

namespace miqubar {

namespace fs = std::filesystem;

static int get_toolkit_font_size() {
    auto config = miqu::Config::get();
    return config->metrics.font_size > 0 ? config->metrics.font_size : 11;
}

enum class TrayIconState {
    Normal,
    Accent,
    Muted
};

static std::string resolve_preferred_icon(std::initializer_list<const char*> candidates) {
    for (const char* name : candidates) {
        if (!name || !*name) continue;
        if (!miqu::ImageView::resolve_icon_path(name).empty()) {
            return name;
        }
    }
    return candidates.size() > 0 ? *candidates.begin() : std::string();
}

static void apply_tray_icon(miqu::Button* btn, std::initializer_list<const char*> candidates, TrayIconState state) {
    btn->set_icon(resolve_preferred_icon(candidates));
    auto config = miqu::Config::get();
    if (!config) return;
    switch (state) {
        case TrayIconState::Accent:
            btn->set_text_color(config->colors.primary);
            break;
        case TrayIconState::Muted:
            btn->set_text_color(config->colors.on_surface.with_alpha(0.45f));
            break;
        case TrayIconState::Normal:
        default:
            btn->set_text_color(config->colors.on_surface);
            break;
    }
}

// ==========================================
// CPU Module
// ==========================================
CpuModuleView::CpuModuleView() {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_text_size(get_toolkit_font_size());
    set_padding(4, 2);
    set_icon("cpu");
    set_layout_params(miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::WrapContent), item_h));
    set_focusable(false);
    update_metrics();
}

void CpuModuleView::update_metrics() {
    std::ifstream file("/proc/stat");
    if (!file.is_open()) return;

    std::string cpu;
    unsigned long long user, nice, system, idle, iowait, irq, softirq, steal;
    if (file >> cpu >> user >> nice >> system >> idle >> iowait >> irq >> softirq >> steal) {
        unsigned long long current_idle = idle + iowait;
        unsigned long long current_total = user + nice + system + idle + iowait + irq + softirq + steal;

        if (m_prev_total > 0 && current_total > m_prev_total) {
            unsigned long long total_diff = current_total - m_prev_total;
            unsigned long long idle_diff = current_idle - m_prev_idle;
            m_cpu_pct = static_cast<int>(100.0 * (total_diff - idle_diff) / total_diff);
        }

        m_prev_idle = current_idle;
        m_prev_total = current_total;
    }
    set_text(std::to_string(m_cpu_pct) + "%");
    set_tooltip("CPU: " + std::to_string(m_cpu_pct) + "%");
    request_redraw();
}

// ==========================================
// Memory Module
// ==========================================
MemoryModuleView::MemoryModuleView() {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_text_size(get_toolkit_font_size());
    set_padding(4, 2);
    set_icon("media-flash");
    set_layout_params(miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::WrapContent), item_h));
    set_focusable(false);
    update_metrics();
}

void MemoryModuleView::update_metrics() {
    std::ifstream file("/proc/meminfo");
    if (!file.is_open()) return;

    std::string key;
    unsigned long long val;
    std::string unit;
    unsigned long long total = 0, avail = 0;

    while (file >> key >> val >> unit) {
        if (key == "MemTotal:") total = val;
        else if (key == "MemAvailable:") {
            avail = val;
            break;
        }
    }

    if (total > 0) {
        m_mem_pct = static_cast<int>(100.0 * (total - avail) / total);
    }
    set_text(std::to_string(m_mem_pct) + "%");
    set_tooltip("Memory: " + std::to_string(m_mem_pct) + "%");
    request_redraw();
}

// ==========================================
// Battery Module
// ==========================================
BatteryModuleView::BatteryModuleView() {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_text_size(get_toolkit_font_size());
    set_icon_size(20);
    set_padding(6, 2);
    set_layout_params(miqu::LayoutParams(item_h, item_h));
    set_text(""); // icon-only
    set_focusable(false);
    update_metrics();
}

void BatteryModuleView::update_metrics() {
    std::error_code ec;
    std::string path;
    const fs::path power_dir("/sys/class/power_supply");
    if (fs::exists(power_dir, ec) && fs::is_directory(power_dir, ec)) {
        for (const auto& entry : fs::directory_iterator(power_dir, ec)) {
            std::string name = entry.path().filename().string();
            if (name.rfind("BAT", 0) == 0 && fs::exists(entry.path() / "capacity", ec)) {
                path = entry.path().string();
                break;
            }
        }
    }

    if (path.empty()) {
        m_present = false;
        set_visibility(miqu::Visibility::Gone);
        return;
    }

    m_present = true;
    set_visibility(miqu::Visibility::Visible);

    std::ifstream cap_file(path + "/capacity");
    if (cap_file.is_open()) cap_file >> m_capacity;

    std::ifstream stat_file(path + "/status");
    if (stat_file.is_open()) {
        std::string stat;
        stat_file >> stat;
        m_charging = (stat == "Charging");
    }

    // Dynamic filling battery icon
    if (m_charging) {
        if (m_capacity < 15) {
            apply_tray_icon(this, {"battery-empty-charging-symbolic", "battery-empty-charging"}, TrayIconState::Normal);
        } else if (m_capacity < 35) {
            apply_tray_icon(this, {"battery-low-charging-symbolic", "battery-low-charging"}, TrayIconState::Normal);
        } else if (m_capacity < 75) {
            apply_tray_icon(this, {"battery-good-charging-symbolic", "battery-good-charging"}, TrayIconState::Normal);
        } else {
            apply_tray_icon(this, {"battery-full-charging-symbolic", "battery-full-charging"}, TrayIconState::Normal);
        }
    } else {
        if (m_capacity < 10) {
            apply_tray_icon(this, {"battery-empty-symbolic", "battery-empty"}, TrayIconState::Normal);
        } else if (m_capacity < 25) {
            apply_tray_icon(this, {"battery-caution-symbolic", "battery-caution"}, TrayIconState::Normal);
        } else if (m_capacity < 45) {
            apply_tray_icon(this, {"battery-low-symbolic", "battery-low"}, TrayIconState::Normal);
        } else if (m_capacity < 80) {
            apply_tray_icon(this, {"battery-good-symbolic", "battery-good"}, TrayIconState::Normal);
        } else {
            apply_tray_icon(this, {"battery-full-symbolic", "battery-full"}, TrayIconState::Normal);
        }
    }

    if (!m_present) {
        set_tooltip("No Battery");
    } else {
        set_tooltip("Battery: " + std::to_string(m_capacity) + "%" + (m_charging ? " (Charging)" : ""));
    }

    request_redraw();
}

// ==========================================
// Network Module (Wi-Fi / Ethernet)
// ==========================================
NetworkModuleView::NetworkModuleView(std::function<void()> on_open_network)
    : m_on_open_network(std::move(on_open_network)) {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_text_size(get_toolkit_font_size());
    set_icon_size(20);
    set_padding(6, 2);
    set_layout_params(miqu::LayoutParams(item_h, item_h));
    set_text(""); // icon-only
    set_on_click_listener(m_on_open_network);
    set_focusable(false);
    update_metrics();
}

void NetworkModuleView::update_metrics() {
    m_connected = false;
    m_is_wifi = false;
    m_ssid.clear();
    m_signal_strength = 0;

    FILE* fp = popen("nmcli -t -f TYPE,STATE,CONNECTION dev 2>/dev/null", "r");
    if (fp) {
        char buf[256];
        while (fgets(buf, sizeof(buf), fp)) {
            std::string line(buf);
            if (!line.empty() && line.back() == '\n') line.pop_back();

            // e.g. "wifi:connected:My\:WiFi" — split on unescaped ':'
            std::vector<std::string> fields;
            std::string cur;
            for (size_t i = 0; i < line.size(); ++i) {
                if (line[i] == '\\' && i + 1 < line.size() && (line[i + 1] == ':' || line[i + 1] == '\\')) {
                    cur.push_back(line[++i]);
                } else if (line[i] == ':') {
                    fields.push_back(std::move(cur));
                    cur.clear();
                } else {
                    cur.push_back(line[i]);
                }
            }
            fields.push_back(std::move(cur));
            if (fields.size() < 3) continue;
            const std::string& type = fields[0];
            const std::string& state = fields[1];
            const std::string& conn = fields[2];

            if (state == "connected") {
                m_connected = true;
                m_ssid = conn;
                if (type == "wifi") {
                    m_is_wifi = true;
                    break;
                } else if (type == "ethernet") {
                    m_is_wifi = false;
                    break;
                }
            }
        }
        pclose(fp);
    }

    if (m_connected) {
        if (m_is_wifi) {
            apply_tray_icon(this, {"network-wireless-symbolic", "network-wireless"}, TrayIconState::Normal);
            set_tooltip(!m_ssid.empty() ? ("Wi-Fi: " + m_ssid) : "Wi-Fi: Connected");
        } else {
            apply_tray_icon(this, {"network-wired-symbolic", "network-wired"}, TrayIconState::Normal);
            set_tooltip(!m_ssid.empty() ? ("Ethernet: " + m_ssid) : "Ethernet: Connected");
        }
    } else {
        apply_tray_icon(this, {"network-wireless-offline-symbolic", "network-wireless-disconnected-symbolic", "network-wireless-disconnected"}, TrayIconState::Muted);
        set_tooltip("Network: Disconnected");
    }

    request_redraw();
}

// ==========================================
// Bluetooth Module
// ==========================================
BluetoothModuleView::BluetoothModuleView(std::function<void()> on_open_bluetooth)
    : m_on_open_bluetooth(std::move(on_open_bluetooth)) {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_text_size(get_toolkit_font_size());
    set_icon_size(20);
    set_padding(6, 2);
    set_layout_params(miqu::LayoutParams(item_h, item_h));
    set_text(""); // icon-only
    set_on_click_listener(m_on_open_bluetooth);
    set_focusable(false);
    update_metrics();
}

void BluetoothModuleView::update_metrics() {
    m_powered = false;
    m_connected = false;
    m_connected_device.clear();

    // 1. Fast sysfs rfkill check (0ms, 0 processes)
    bool found_rfkill = false;
    bool is_rfkill_blocked = false;

    std::error_code ec;
    if (fs::exists("/sys/class/rfkill", ec)) {
        for (const auto& entry : fs::directory_iterator("/sys/class/rfkill", ec)) {
            fs::path type_p = entry.path() / "type";
            fs::path state_p = entry.path() / "state";
            if (fs::exists(type_p, ec) && fs::exists(state_p, ec)) {
                std::ifstream type_f(type_p);
                std::string t_str;
                if (type_f >> t_str && t_str == "bluetooth") {
                    found_rfkill = true;
                    std::ifstream state_f(state_p);
                    int st = 1;
                    if (state_f >> st) {
                        if (st == 0) {
                            is_rfkill_blocked = true;
                        }
                    }
                    break;
                }
            }
        }
    }

    if (found_rfkill && is_rfkill_blocked) {
        apply_tray_icon(this, {"bluetooth-disabled-symbolic", "bluetooth-disabled"}, TrayIconState::Muted);
        set_tooltip("Bluetooth: Off");
        request_redraw();
        return;
    }

    // 2. Query state via bluetoothctl show
    FILE* fp = popen("bluetoothctl show 2>/dev/null", "r");
    if (fp) {
        char buf[256];
        while (fgets(buf, sizeof(buf), fp)) {
            std::string line(buf);
            if (line.find("Powered: yes") != std::string::npos) {
                m_powered = true;
                break;
            }
        }
        pclose(fp);
    }

    if (m_powered) {
        FILE* dev_fp = popen("bluetoothctl devices Connected 2>/dev/null", "r");
        if (dev_fp) {
            char buf[256];
            if (fgets(buf, sizeof(buf), dev_fp)) {
                std::string line(buf);
                if (!line.empty() && line.back() == '\n') line.pop_back();
                // Device XX:XX:XX:XX:XX:XX DeviceName
                size_t p = line.find("Device ");
                if (p != std::string::npos) {
                    size_t p2 = line.find(' ', p + 7);
                    if (p2 != std::string::npos) {
                        m_connected_device = line.substr(p2 + 1);
                        m_connected = true;
                    }
                }
            }
            pclose(dev_fp);
        }
    }

    if (!m_powered) {
        apply_tray_icon(this, {"bluetooth-disabled-symbolic", "bluetooth-disabled"}, TrayIconState::Muted);
        set_tooltip("Bluetooth: Off");
    } else if (m_connected) {
        apply_tray_icon(this, {"bluetooth-active-symbolic", "bluetooth-active"}, TrayIconState::Accent);
        set_tooltip(!m_connected_device.empty() ? ("Bluetooth: " + m_connected_device) : "Bluetooth: Connected");
    } else {
        apply_tray_icon(this, {"bluetooth-symbolic", "bluetooth"}, TrayIconState::Normal);
        set_tooltip("Bluetooth: On");
    }

    request_redraw();
}

// ==========================================
// Volume Module
// ==========================================
VolumeModuleView::VolumeModuleView(std::function<void()> on_open_sound)
    : m_on_open_sound(std::move(on_open_sound)) {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_text_size(get_toolkit_font_size());
    set_icon_size(20);
    set_padding(6, 2);
    set_layout_params(miqu::LayoutParams(item_h, item_h));
    set_text(""); // icon-only
    set_on_click_listener(m_on_open_sound);
    set_focusable(false);

    // Register real-time change listener with AudioBackend
    AudioBackend::get().add_listener(this, [this](const AudioSinkInfo& info) {
        m_volume = info.volume;
        m_muted = info.muted;
        update_icon_and_tooltip();
        request_redraw();
    });

    update_metrics();
}

VolumeModuleView::~VolumeModuleView() {
    AudioBackend::get().remove_listener(this);
}

void VolumeModuleView::update_icon_and_tooltip() {
    if (m_muted || m_volume == 0) {
        apply_tray_icon(this, {"audio-volume-muted-symbolic", "audio-volume-muted"}, TrayIconState::Muted);
    } else if (m_volume < 33) {
        apply_tray_icon(this, {"audio-volume-low-symbolic", "audio-volume-low"}, TrayIconState::Normal);
    } else if (m_volume < 67) {
        apply_tray_icon(this, {"audio-volume-medium-symbolic", "audio-volume-medium"}, TrayIconState::Normal);
    } else {
        apply_tray_icon(this, {"audio-volume-high-symbolic", "audio-volume-high"}, TrayIconState::Normal);
    }

    set_tooltip(m_muted ? "Volume: Muted" : ("Volume: " + std::to_string(m_volume) + "%"));
}

void VolumeModuleView::update_metrics() {
    auto info = AudioBackend::get().get_sink_info();
    m_volume = info.volume;
    m_muted = info.muted;
    update_icon_and_tooltip();
    request_redraw();
}

bool VolumeModuleView::on_mouse_button(int lx, int ly, miqu::MouseButton button, bool pressed, const miqu::Rect& bounds) {
    if (pressed && button == miqu::MouseButton::Middle) {
        AudioBackend::get().toggle_mute();
        return true;
    }
    return miqu::Button::on_mouse_button(lx, ly, button, pressed, bounds);
}

// ==========================================
// Brightness Module
// ==========================================
BrightnessModuleView::BrightnessModuleView(std::function<void()> on_open_brightness)
    : m_on_open_brightness(std::move(on_open_brightness)) {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_text_size(get_toolkit_font_size());
    set_icon_size(20);
    set_padding(6, 2);
    set_layout_params(miqu::LayoutParams(item_h, item_h));
    set_text(""); // icon-only by default
    set_on_click_listener(m_on_open_brightness);
    set_focusable(false);
    update_metrics();
}

static void apply_brightness_icon(miqu::Button* btn, int brightness) {
    if (brightness < 30) {
        apply_tray_icon(btn, {"display-brightness-low-symbolic", "display-brightness-symbolic", "notification-display-brightness-low"}, TrayIconState::Normal);
    } else if (brightness < 70) {
        apply_tray_icon(btn, {"display-brightness-medium-symbolic", "display-brightness-symbolic", "notification-display-brightness-medium"}, TrayIconState::Normal);
    } else if (brightness < 95) {
        apply_tray_icon(btn, {"display-brightness-high-symbolic", "display-brightness-symbolic", "notification-display-brightness-high"}, TrayIconState::Normal);
    } else {
        apply_tray_icon(btn, {"display-brightness-symbolic", "brightness-high-symbolic", "notification-display-brightness-full"}, TrayIconState::Normal);
    }
}

void BrightnessModuleView::update_metrics() {
    auto info = BacklightBackend::get_info();
    m_brightness = info.percent;
    m_backlight_path = info.device_path;

    apply_brightness_icon(this, m_brightness);

    set_tooltip("Brightness: " + std::to_string(m_brightness) + "%");
    request_redraw();
}

void BrightnessModuleView::set_brightness(int pct) {
    m_brightness = std::clamp(pct, 1, 100);
    BacklightBackend::set_brightness(m_brightness);

    apply_brightness_icon(this, m_brightness);

    set_tooltip("Brightness: " + std::to_string(m_brightness) + "%");
    request_redraw();
}

// ==========================================
// Clock Module
// ==========================================
ClockModuleView::ClockModuleView(std::function<void()> on_open_calendar)
    : m_on_open_calendar(std::move(on_open_calendar)) {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_padding(8, 2);
    set_text_alignment(miqu::TextAlignment::Center);
    set_layout_params(miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::WrapContent), item_h));
    set_on_click_listener(m_on_open_calendar);
    set_focusable(false);
    update_time();
}

void ClockModuleView::update_time() {
    std::time_t t = std::time(nullptr);
    std::tm* tm = std::localtime(&t);
    if (!tm) return;

    char time_buf[32];
    char date_buf[32];
    const auto& cfg = BarConfig::get();

    std::strftime(time_buf, sizeof(time_buf), cfg.time_format.c_str(), tm);
    std::strftime(date_buf, sizeof(date_buf), cfg.date_format.c_str(), tm);

    m_time_str = time_buf;
    m_date_str = date_buf;

    std::string text = cfg.clock_stacked ? (m_time_str + "\n" + m_date_str)
                                         : (m_time_str + "  " + m_date_str);
    if (text != get_text()) {
        set_text(text);
        set_tooltip(m_date_str + "  " + m_time_str);
        request_redraw();
    }
}


// ==========================================
// Notification Module
// ==========================================
NotificationModuleView::NotificationModuleView() {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_text_size(get_toolkit_font_size());
    set_padding(6, 2);
    set_icon_size(20);
    apply_tray_icon(this, {"notifications-symbolic", "preferences-desktop-notification-bell-symbolic", "bell-symbolic", "bell"}, TrayIconState::Normal);
    set_layout_params(miqu::LayoutParams(item_h, item_h));
    set_focusable(false);
    update_metrics();
}

void NotificationModuleView::update_metrics() {
    std::string state_path;
    const char* runtime_dir = getenv("XDG_RUNTIME_DIR");
    if (runtime_dir && *runtime_dir) {
        state_path = std::string(runtime_dir) + "/miqunotify_state";
    } else {
        const char* home = getenv("HOME");
        if (home) {
            state_path = std::string(home) + "/.cache/miqunotify/state";
        }
    }

    int unread = 0;
    int dnd_int = 0;

    std::error_code ec;
    if (!state_path.empty() && fs::exists(state_path, ec)) {
        std::ifstream file(state_path);
        if (file.is_open()) {
            file >> unread >> dnd_int;
        }
    }

    m_unread_count = std::max(0, unread);
    m_dnd = (dnd_int != 0);

    if (m_dnd) {
        apply_tray_icon(this, {"notifications-disabled-symbolic", "notifications-disabled"}, TrayIconState::Muted);
        set_tooltip("Notifications: Do Not Disturb");
    } else {
        if (m_unread_count == 0) {
            apply_tray_icon(this, {"notifications-symbolic", "preferences-desktop-notification-bell-symbolic", "bell-symbolic", "bell"}, TrayIconState::Normal);
            set_tooltip("Notifications: None");
        } else {
            apply_tray_icon(this, {"notifications-unread-symbolic", "notifications-symbolic", "preferences-desktop-notification-bell-symbolic", "bell-symbolic", "bell"}, TrayIconState::Accent);
            set_tooltip("Notifications: " + std::to_string(m_unread_count) + " unread");
        }
    }

    request_redraw();
}

bool NotificationModuleView::on_mouse_button(int lx, int ly, miqu::MouseButton button, bool pressed, const miqu::Rect& bounds) {
    if (pressed) {
        if (button == miqu::MouseButton::Left) {
            miqu::AppManager::launch_command("miqunotify -t");
            return true;
        } else if (button == miqu::MouseButton::Middle || button == miqu::MouseButton::Right) {
            miqu::AppManager::launch_command("miqunotify --dnd");
            return true;
        }
    }
    return miqu::Button::on_mouse_button(lx, ly, button, pressed, bounds);
}

// ==========================================
// Power Button (toggles power flyout or launches miqupower)
// ==========================================
PowerButtonView::PowerButtonView(std::function<void()> on_click) {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    set_flat(true);
    set_padding(6, 2);
    apply_tray_icon(this, {"system-shutdown-symbolic", "system-shutdown"}, TrayIconState::Normal);
    set_icon_size(20);
    set_layout_params(miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::WrapContent), item_h));
    set_tooltip("Session & Power");
    if (on_click) {
        set_on_click_listener(std::move(on_click));
    } else {
        set_on_click_listener([]() {
            miqu::AppManager::launch_command("miqupower");
        });
    }
    set_focusable(false);
}

} // namespace miqubar
