#pragma once

#include <filesystem>
#include <string>

namespace miqulocation {

struct LocationConfig {
    bool has_location = false;
    double latitude = 0.0;
    double longitude = 0.0;
    std::string timezone;
};

std::filesystem::path shared_config_path();
bool load_config(LocationConfig& out);
bool save_config(const LocationConfig& cfg, std::string* out_error = nullptr);

// Offline NOAA sunrise/sunset calculation (uses system local timezone offset).
std::string compute_sun_time(double lat, double lon, bool want_sunrise, bool want_sunset);

} // namespace miqulocation
