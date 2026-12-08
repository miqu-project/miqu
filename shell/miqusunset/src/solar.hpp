#pragma once

#include <ctime>

namespace miqusunset {

enum class SolarDayType {
    Normal,
    AlwaysDay,
    AlwaysNight
};

struct SolarTimes {
    SolarDayType type = SolarDayType::Normal;
    std::time_t sunrise = 0;
    std::time_t sunset = 0;
};

// Computes sunrise and sunset UNIX timestamps for the local calendar day
// containing `local_day_ref`, using the NOAA solar position algorithm.
SolarTimes compute_solar_times(std::time_t local_day_ref, double latitude_deg, double longitude_deg);

// Computes sunrise and sunset UNIX timestamps from fixed local HH:MM times
// for the local calendar day containing `local_day_ref`.
SolarTimes compute_fixed_times(std::time_t local_day_ref, int sunrise_h, int sunrise_m, int sunset_h, int sunset_m);

} // namespace miqusunset
