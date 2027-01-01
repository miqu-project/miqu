#include "isolation_backend.hpp"
#include <miquproc/process_utils.hpp>
#include <filesystem>
#include <fstream>
#include <algorithm>
#include <fcntl.h>
#include <unistd.h>
#include <linux/rfkill.h>

namespace miqu {

namespace fs = std::filesystem;

bool ConnectivityIsolationBackend::is_available() {
    std::error_code ec;
    return fs::exists("/dev/rfkill", ec) || fs::exists("/sys/class/rfkill", ec);
}

std::vector<RadioDeviceInfo> ConnectivityIsolationBackend::scan_rfkill_devices() {
    std::vector<RadioDeviceInfo> devices;
    std::error_code ec;

    if (!fs::exists("/sys/class/rfkill", ec)) {
        return devices;
    }

    for (const auto& entry : fs::directory_iterator("/sys/class/rfkill", ec)) {
        if (!entry.is_directory() && !entry.is_symlink()) continue;
        std::string path = entry.path().string();
        RadioDeviceInfo dev;

        std::string filename = entry.path().filename().string();
        if (filename.rfind("rfkill", 0) == 0) {
            try {
                dev.id = std::stoi(filename.substr(6));
            } catch (...) {
                dev.id = -1;
            }
        }

        std::ifstream name_file(path + "/name");
        if (name_file) std::getline(name_file, dev.name);

        std::ifstream type_file(path + "/type");
        if (type_file) std::getline(type_file, dev.type);

        std::ifstream soft_file(path + "/soft");
        int soft_val = 0;
        if (soft_file >> soft_val) dev.soft_blocked = (soft_val != 0);

        std::ifstream hard_file(path + "/hard");
        int hard_val = 0;
        if (hard_file >> hard_val) dev.hard_blocked = (hard_val != 0);

        devices.push_back(std::move(dev));
    }

    std::sort(devices.begin(), devices.end(), [](const RadioDeviceInfo& a, const RadioDeviceInfo& b) {
        return a.id < b.id;
    });

    return devices;
}

IsolationState ConnectivityIsolationBackend::get_state() {
    IsolationState state;
    state.radios = scan_rfkill_devices();

    bool has_wireless = false;
    bool all_wireless_blocked = true;

    for (const auto& r : state.radios) {
        if (r.type == "wlan") {
            has_wireless = true;
            if (!r.soft_blocked) all_wireless_blocked = false;
            if (r.soft_blocked) state.wifi_blocked = true;
        } else if (r.type == "bluetooth") {
            has_wireless = true;
            if (!r.soft_blocked) all_wireless_blocked = false;
            if (r.soft_blocked) state.bluetooth_blocked = true;
        } else if (r.type == "wwan") {
            has_wireless = true;
            if (!r.soft_blocked) all_wireless_blocked = false;
            if (r.soft_blocked) state.wwan_blocked = true;
        }
        if (r.hard_blocked) {
            state.any_hard_blocked = true;
        }
    }

    std::string nm_out = miquproc::run_shell_capture("nmcli networking 2>/dev/null");
    nm_out.erase(std::remove_if(nm_out.begin(), nm_out.end(), ::isspace), nm_out.end());
    state.global_networking_enabled = (nm_out.find("enabled") != std::string::npos);

    std::error_code ec;
    state.netfilter_killswitch_active = fs::exists("/run/miqu-isolation", ec);

    bool any_non_lo_up = false;
    if (fs::exists("/sys/class/net", ec)) {
        for (const auto& entry : fs::directory_iterator("/sys/class/net", ec)) {
            std::string ifname = entry.path().filename().string();
            if (ifname == "lo") continue;
            std::ifstream flags_file(entry.path().string() + "/flags");
            unsigned int flags = 0;
            if (flags_file >> std::hex >> flags) {
                if ((flags & 0x1u) != 0) {
                    any_non_lo_up = true;
                    break;
                }
            }
        }
    }
    state.all_links_down = !any_non_lo_up;

    // Conventional Airplane Mode: all wireless radios are blocked
    state.is_airplane_mode = (has_wireless && all_wireless_blocked);
    // Total Isolation: Netfilter kill switch active (or all links down if nft unavailable),
    // NetworkManager networking off, and all wireless radios blocked
    bool link_or_fw_isolated = state.netfilter_killswitch_active || state.all_links_down;
    state.is_total_isolation = link_or_fw_isolated && !state.global_networking_enabled && (!has_wireless || all_wireless_blocked);

    return state;
}

bool ConnectivityIsolationBackend::set_rfkill_all(bool block) {
    bool ok = false;
    int fd = open("/dev/rfkill", O_RDWR | O_CLOEXEC);
    if (fd >= 0) {
        struct rfkill_event event = {};
        event.op = RFKILL_OP_CHANGE_ALL;
        event.type = RFKILL_TYPE_ALL;
        event.soft = block ? 1 : 0;
        ssize_t ret = write(fd, &event, sizeof(event));
        ok = (ret == sizeof(event));
        close(fd);
    }

    if (!ok) {
        ok = miquproc::exec_capture({"rfkill", block ? "block" : "unblock", "all"}).ok();
    }
    if (!ok) {
        ok = miquproc::exec_pkexec({"rfkill", block ? "block" : "unblock", "all"}).ok();
    }
    return ok;
}

bool ConnectivityIsolationBackend::set_networking_enabled(bool enable) {
    bool ok1 = miquproc::exec_capture({"nmcli", "networking", enable ? "on" : "off"}).ok();
    bool ok2 = miquproc::exec_capture({"nmcli", "radio", "all", enable ? "on" : "off"}).ok();
    return ok1 || ok2;
}

bool ConnectivityIsolationBackend::set_bluetooth_powered(bool powered) {
    return miquproc::exec_capture({"bluetoothctl", "power", powered ? "on" : "off"}).ok();
}

bool ConnectivityIsolationBackend::set_airplane_mode(bool enable) {
    if (enable) {
        set_bluetooth_powered(false);
        return set_rfkill_all(true);
    }
    bool rf = set_rfkill_all(false);
    bool bt = set_bluetooth_powered(true);
    return rf || bt;
}

bool ConnectivityIsolationBackend::set_total_isolation(bool enable) {
    if (enable) {
        // Power off BlueZ cleanly before rfkill tears down HCI devices
        set_bluetooth_powered(false);

        const std::string script =
            "set -e\n"
            "rfkill block all 2>/dev/null || true\n"
            "nmcli radio all off 2>/dev/null || true\n"
            "nmcli networking off 2>/dev/null || true\n"
            "for p in /sys/class/net/*; do\n"
            "  iface=$(basename \"$p\")\n"
            "  [ \"$iface\" = \"lo\" ] && continue\n"
            "  ip link set dev \"$iface\" down 2>/dev/null || true\n"
            "done\n"
            "if command -v nft >/dev/null 2>&1; then\n"
            "  nft delete table inet miqu_isolation 2>/dev/null || true\n"
            "  nft -f - <<'EOF'\n"
            "table inet miqu_isolation {\n"
            "  chain input {\n"
            "    type filter hook input priority -350; policy drop;\n"
            "    iifname \"lo\" accept\n"
            "  }\n"
            "  chain output {\n"
            "    type filter hook output priority -350; policy drop;\n"
            "    oifname \"lo\" accept\n"
            "  }\n"
            "  chain forward {\n"
            "    type filter hook forward priority -350; policy drop;\n"
            "  }\n"
            "}\n"
            "EOF\n"
            "  touch /run/miqu-isolation\n"
            "fi\n";

        return miquproc::exec_pkexec({"sh", "-c", script}).ok();
    } else {
        const std::string script =
            "set -e\n"
            "if command -v nft >/dev/null 2>&1; then\n"
            "  nft delete table inet miqu_isolation 2>/dev/null || true\n"
            "fi\n"
            "rm -f /run/miqu-isolation\n"
            "rfkill unblock all 2>/dev/null || true\n"
            "nmcli networking on 2>/dev/null || true\n"
            "nmcli radio all on 2>/dev/null || true\n";

        bool ok = miquproc::exec_pkexec({"sh", "-c", script}).ok();
        if (ok) {
            set_bluetooth_powered(true);
        }
        return ok;
    }
}

void ConnectivityIsolationBackend::sync_airplane_state(const std::shared_ptr<SettingItem>& item) {
    if (!item) return;

    auto state = get_state();
    item->switch_val = state.is_airplane_mode;

    item->telemetry = {
        {"Wireless State", state.is_airplane_mode ? "All Radios Off" : "Radios Operational"},
        {"Kernel RFKill", state.is_airplane_mode ? "All Radios Blocked" : "Unblocked"},
        {"Wi-Fi Radio", state.wifi_blocked ? "Offline / Blocked" : "Active"},
        {"Bluetooth", state.bluetooth_blocked ? "Offline / Blocked" : "Active"},
        {"Cellular / WWAN", state.wwan_blocked ? "Offline / Blocked" : "Active"},
        {"Hardware Killswitch", state.any_hard_blocked ? "Engaged (Locked)" : "Disengaged (Ready)"}
    };
}

void ConnectivityIsolationBackend::sync_isolation_state(const std::shared_ptr<SettingItem>& item) {
    if (!item) return;

    auto state = get_state();
    item->switch_val = state.is_total_isolation;

    item->telemetry = {
        {"Isolation Level", state.is_total_isolation ? "Air-Gapped (Ultimate)" : "Standard (Connected)"},
        {"Netfilter Kill Switch", state.netfilter_killswitch_active ? "Active (Non-Loopback Dropped)" : "Inactive"},
        {"Network Interfaces", state.all_links_down ? "All Non-Loopback Down" : "Active Links Present"},
        {"Kernel RFKill", (state.wifi_blocked && state.bluetooth_blocked) ? "All Radios Blocked" : "Radios Operational"},
        {"Global Networking", state.global_networking_enabled ? "Enabled (Online)" : "Disabled (Offline)"},
        {"Wi-Fi Radio", state.wifi_blocked ? "Offline / Blocked" : "Active"},
        {"Bluetooth", state.bluetooth_blocked ? "Offline / Blocked" : "Active"},
        {"Hardware Killswitch", state.any_hard_blocked ? "Engaged (Locked)" : "Disengaged (Ready)"}
    };
}

} // namespace miqu
