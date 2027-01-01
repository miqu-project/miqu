#pragma once

#include <string>
#include <vector>

namespace miqubluetooth {

struct DeviceEntry {
    std::string mac;
    std::string name;
    bool is_connected = false;
    bool is_paired = false;
};

/// Fast zero-fork sysfs check: returns true if a Bluetooth rfkill switch exists and is blocked.
bool is_rfkill_soft_blocked();

/// Query whether the default Bluetooth controller is powered via bluetoothctl.
bool is_powered();

/// Power the default Bluetooth controller on/off (unblocks rfkill when enabling).
bool set_powered(bool powered);

/// List connected Bluetooth devices via bluetoothctl.
std::vector<DeviceEntry> list_connected_devices();

/// List paired Bluetooth devices (with connected ones pinned first).
std::vector<DeviceEntry> list_paired_devices();

/// Connect, disconnect, or remove (forget) a device by MAC address via bluetoothctl.
bool connect_device(const std::string& mac);
bool disconnect_device(const std::string& mac);
bool forget_device(const std::string& mac);

} // namespace miqubluetooth
