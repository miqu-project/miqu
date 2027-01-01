#include "miqubattery/battery.hpp"

#include <algorithm>
#include <filesystem>
#include <fstream>

namespace fs = std::filesystem;

namespace miqubattery {

std::string read_sysfs(const std::string& path) {
    std::ifstream file(path);
    if (!file.is_open()) return "";
    std::string line;
    if (!std::getline(file, line)) return "";
    while (!line.empty() && (line.back() == '\r' || line.back() == '\n' || line.back() == ' ')) {
        line.pop_back();
    }
    return line;
}

long long read_sysfs_ll(const std::string& path, long long default_val) {
    std::string s = read_sysfs(path);
    if (s.empty()) return default_val;
    try {
        return std::stoll(s);
    } catch (...) {
        return default_val;
    }
}

BatterySummary query_summary() {
    BatterySummary out;
    std::error_code ec;
    const fs::path power_dir("/sys/class/power_supply");
    if (!fs::exists(power_dir, ec) || !fs::is_directory(power_dir, ec)) {
        return out;
    }

    for (const auto& entry : fs::directory_iterator(power_dir, ec)) {
        std::string name = entry.path().filename().string();
        if (name.rfind("BAT", 0) == 0 && fs::exists(entry.path() / "capacity", ec)) {
            out.device_path = entry.path().string();
            out.present = true;
            break;
        }
    }

    if (!out.present) return out;

    out.capacity = std::clamp(static_cast<int>(read_sysfs_ll(out.device_path + "/capacity", 100)), 0, 100);
    out.status = read_sysfs(out.device_path + "/status");
    out.charging = (out.status == "Charging");
    return out;
}

} // namespace miqubattery
