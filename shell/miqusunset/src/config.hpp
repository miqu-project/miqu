#pragma once

#include <string>

namespace miqusunset {

enum class ScheduleMode {
    Auto,
    Solar,
    Schedule
};

struct Config {
    bool enabled = true;
    ScheduleMode mode = ScheduleMode::Auto;

    bool has_latitude = false;
    bool has_longitude = false;
    double latitude = 0.0;
    double longitude = 0.0;

    int sunrise_hour = 6;
    int sunrise_minute = 30;
    int sunset_hour = 19;
    int sunset_minute = 0;

    int day_temp = 6500;
    int night_temp = 4000;
    int transition_minutes = 30;

    bool debug = false;

    bool use_solar() const {
        if (mode == ScheduleMode::Solar) {
            return has_latitude && has_longitude;
        }
        if (mode == ScheduleMode::Auto) {
            return has_latitude && has_longitude;
        }
        return false;
    }

    bool load_file(const std::string& path);

    static std::string resolve_default_config();
    static std::string expand_home(const std::string& path);
};

} // namespace miqusunset
