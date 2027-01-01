#include "miqubluetooth/bluetooth_cli.hpp"
#include <miquproc/process_utils.hpp>

#include <filesystem>
#include <fstream>
#include <sstream>
#include <unordered_set>

namespace fs = std::filesystem;

namespace miqubluetooth {

namespace {

std::vector<DeviceEntry> parse_device_lines(const std::string& output, bool connected, bool paired) {
    std::vector<DeviceEntry> list;
    std::stringstream ss(output);
    std::string line;
    while (std::getline(ss, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        size_t p = line.find("Device ");
        if (p == std::string::npos) continue;
        size_t p2 = line.find(' ', p + 7);
        if (p2 == std::string::npos) continue;
        DeviceEntry e;
        e.mac = line.substr(p + 7, p2 - (p + 7));
        e.name = line.substr(p2 + 1);
        e.is_connected = connected;
        e.is_paired = paired;
        if (!e.mac.empty()) list.push_back(std::move(e));
    }
    return list;
}

} // namespace

bool is_rfkill_soft_blocked() {
    std::error_code ec;
    const fs::path rfkill_dir("/sys/class/rfkill");
    if (!fs::exists(rfkill_dir, ec) || !fs::is_directory(rfkill_dir, ec)) {
        return false;
    }
    for (const auto& entry : fs::directory_iterator(rfkill_dir, ec)) {
        std::ifstream type_f(entry.path() / "type");
        std::string type;
        if (type_f >> type && type == "bluetooth") {
            std::ifstream state_f(entry.path() / "state");
            int st = 1;
            if (state_f >> st && st == 0) {
                return true;
            }
        }
    }
    return false;
}

bool is_powered() {
    if (is_rfkill_soft_blocked()) return false;
    auto res = miquproc::exec_capture({"bluetoothctl", "show"});
    return res.stdout_str.find("Powered: yes") != std::string::npos;
}

bool set_powered(bool powered) {
    if (powered) {
        miquproc::exec_capture({"rfkill", "unblock", "bluetooth"});
    }
    return miquproc::exec_capture({"bluetoothctl", "power", powered ? "on" : "off"}).ok();
}

std::vector<DeviceEntry> list_connected_devices() {
    auto res = miquproc::exec_capture({"bluetoothctl", "devices", "Connected"});
    return parse_device_lines(res.stdout_str, true, true);
}

std::vector<DeviceEntry> list_paired_devices() {
    auto connected = list_connected_devices();
    std::unordered_set<std::string> seen;
    std::vector<DeviceEntry> result;
    for (auto& d : connected) {
        seen.insert(d.mac);
        result.push_back(std::move(d));
    }

    auto paired_res = miquproc::exec_capture({"bluetoothctl", "devices", "Paired"});
    std::string raw = paired_res.ok() ? paired_res.stdout_str
                                      : miquproc::exec_capture({"bluetoothctl", "devices"}).stdout_str;
    for (auto& d : parse_device_lines(raw, false, true)) {
        if (seen.insert(d.mac).second) {
            result.push_back(std::move(d));
        }
    }
    return result;
}

bool connect_device(const std::string& mac) {
    if (mac.empty()) return false;
    return miquproc::exec_capture({"bluetoothctl", "connect", mac}).ok();
}

bool disconnect_device(const std::string& mac) {
    if (mac.empty()) return false;
    return miquproc::exec_capture({"bluetoothctl", "disconnect", mac}).ok();
}

bool forget_device(const std::string& mac) {
    if (mac.empty()) return false;
    return miquproc::exec_capture({"bluetoothctl", "remove", mac}).ok();
}

} // namespace miqubluetooth
