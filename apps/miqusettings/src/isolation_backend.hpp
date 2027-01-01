#pragma once

// NOTE: Single-consumer backend (currently only miqusettings).
// If another app or shell component needs app-isolation control in the future,
// extract the stateless daemon logic into shared/desktop/ (keeping .conf ownership in the app).

#include "settings_model.hpp"
#include <string>
#include <vector>
#include <memory>

namespace miqu {

struct RadioDeviceInfo {
    int id = -1;
    std::string name;       // e.g. "phy0", "dell-wifi", "hci0"
    std::string type;       // "wlan", "bluetooth", "wwan", "gps", "nfc"
    bool soft_blocked = false;
    bool hard_blocked = false;
};

struct IsolationState {
    bool is_airplane_mode = false;
    bool is_total_isolation = false;
    bool global_networking_enabled = true;
    bool netfilter_killswitch_active = false;
    bool all_links_down = false;
    bool wifi_blocked = false;
    bool bluetooth_blocked = false;
    bool wwan_blocked = false;
    bool any_hard_blocked = false;
    std::vector<RadioDeviceInfo> radios;
};

class ConnectivityIsolationBackend {
public:
    static bool is_available();
    static IsolationState get_state();
    static bool set_airplane_mode(bool enable);
    static bool set_total_isolation(bool enable);
    static void sync_airplane_state(const std::shared_ptr<SettingItem>& item);
    static void sync_isolation_state(const std::shared_ptr<SettingItem>& item);

    // Direct hardware / kernel control
    static bool set_rfkill_all(bool block);
    static bool set_networking_enabled(bool enable);
    static bool set_bluetooth_powered(bool powered);
    static std::vector<RadioDeviceInfo> scan_rfkill_devices();
};

} // namespace miqu
