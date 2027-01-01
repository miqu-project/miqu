#pragma once

#include <string>

namespace miqubattery {

struct BatterySummary {
    bool present = false;
    int capacity = 100;
    bool charging = false;
    std::string status;      // "Charging", "Discharging", "Full", etc.
    std::string device_path; // e.g. "/sys/class/power_supply/BAT0"
};

/// Read a single-line sysfs attribute (trimmed), returning empty string on failure.
std::string read_sysfs(const std::string& path);

/// Read a numeric sysfs attribute, returning default_val on failure.
long long read_sysfs_ll(const std::string& path, long long default_val = 0);

/// Locate the first BAT* device under /sys/class/power_supply and return its summary.
BatterySummary query_summary();

} // namespace miqubattery
