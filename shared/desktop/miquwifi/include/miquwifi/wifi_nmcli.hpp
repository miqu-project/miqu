#pragma once

#include <miquproc/process_utils.hpp>
#include <string>
#include <vector>

namespace miquwifi {

using ProcessResult = miquproc::ProcessResult;

struct WifiScanEntry {
    std::string ssid;
    std::string bssid;
    std::string channel;
    std::string frequency; // "2.4 GHz", "5 GHz", "6 GHz"
    std::string rate;
    int signal = 0; // 0 - 100
    std::string security;  // "Open" or nmcli security string
    bool is_active = false;
    bool is_saved = false;
    bool is_secured = false;
};

struct WifiOpResult {
    bool ok = false;
    bool needs_password = false;
    std::string error;
};

/// Execute a command directly via fork/execvp without invoking /bin/sh.
ProcessResult exec_capture(const std::vector<std::string>& args);

/// Split an nmcli -t output line on unescaped ':' and unescape '\:' / '\\'.
std::vector<std::string> split_nmcli_terse(const std::string& line);

/// Parse the leading numeric NetworkManager device state code (e.g. "100 (connected)" -> 100).
int parse_nmcli_state_code(const std::string& state_val);

/// Resolve the first available Wi-Fi interface name, or empty if none exists.
std::string find_wifi_interface();

/// Query whether the Wi-Fi radio is enabled.
bool is_radio_enabled();

/// Enable or disable the Wi-Fi radio synchronously.
bool set_radio_enabled(bool enabled);

/// Return the active connected SSID on the given interface (empty if not state 100).
std::string get_active_ssid(const std::string& iface = "");

/// Return all saved NetworkManager connection UUIDs whose SSID (or fallback NAME) matches ssid.
std::vector<std::string> find_saved_uuids_for_ssid(const std::string& ssid);

/// Return all saved wireless SSIDs (deduplicated).
std::vector<std::string> get_saved_ssids();

/// List visible Wi-Fi networks deduplicated by SSID and sorted (active, saved, signal descending).
std::vector<WifiScanEntry> list_networks(bool rescan = false);

/// Trigger a Wi-Fi hardware rescan synchronously on the calling thread.
bool rescan(const std::string& iface = "");

/// Connect (or switch while connected to another SSID) to a Wi-Fi network.
/// Handles saved profiles, updated passwords, driver switch retries, and cleanup of broken profiles.
WifiOpResult connect_network(const std::string& ssid, const std::string& password = "");

/// Disconnect the active Wi-Fi interface and verify it left the connected state.
bool disconnect_current(const std::string& iface = "");

/// Delete all saved NetworkManager profiles matching the given SSID.
bool forget_network(const std::string& ssid);

/// Map signal percentage (0-100) to standard freedesktop wireless icon name.
std::string resolve_signal_icon(int signal, bool symbolic = false);

} // namespace miquwifi
