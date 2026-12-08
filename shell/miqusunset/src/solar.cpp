#include "solar.hpp"

#include <algorithm>
#include <cmath>

namespace miqusunset {

namespace {

constexpr double kPi = 3.14159265358979323846;
constexpr double kDegToRad = kPi / 180.0;
constexpr double kRadToDeg = 180.0 / kPi;
constexpr double kZenithDeg = 90.833; // Official sunrise/sunset (refraction + solar radius)

bool is_leap_year(int year) {
    return (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0);
}

std::time_t make_local_time(const std::tm& base_local, int hour, int minute) {
    std::tm t = base_local;
    t.tm_hour = hour;
    t.tm_min = minute;
    t.tm_sec = 0;
    t.tm_isdst = -1;
    return std::mktime(&t);
}

} // namespace

SolarTimes compute_solar_times(std::time_t local_day_ref, double latitude_deg, double longitude_deg) {
    SolarTimes result;

    std::tm local_tm{};
    localtime_r(&local_day_ref, &local_tm);

    int year = local_tm.tm_year + 1900;
    double days_in_year = is_leap_year(year) ? 366.0 : 365.0;
    double day_of_year = static_cast<double>(local_tm.tm_yday) + 1.0;

    // Fractional year at solar noon (12:00)
    double gamma = (2.0 * kPi / days_in_year) * (day_of_year - 1.0);

    // Equation of time (minutes)
    double eqtime = 229.18 * (
        0.000075
        + 0.001868 * std::cos(gamma)
        - 0.032077 * std::sin(gamma)
        - 0.014615 * std::cos(2.0 * gamma)
        - 0.040849 * std::sin(2.0 * gamma)
    );

    // Solar declination (radians)
    double decl =
        0.006918
        - 0.399912 * std::cos(gamma)
        + 0.070257 * std::sin(gamma)
        - 0.006758 * std::cos(2.0 * gamma)
        + 0.000907 * std::sin(2.0 * gamma)
        - 0.002697 * std::cos(3.0 * gamma)
        + 0.001480 * std::sin(3.0 * gamma);

    double lat_rad = std::clamp(latitude_deg, -89.9, 89.9) * kDegToRad;
    double cos_ha =
        (std::cos(kZenithDeg * kDegToRad) / (std::cos(lat_rad) * std::cos(decl)))
        - (std::tan(lat_rad) * std::tan(decl));

    if (cos_ha > 1.0) {
        result.type = SolarDayType::AlwaysNight;
        return result;
    }
    if (cos_ha < -1.0) {
        result.type = SolarDayType::AlwaysDay;
        return result;
    }

    double ha_deg = std::acos(std::clamp(cos_ha, -1.0, 1.0)) * kRadToDeg;
    double sunrise_utc_min = 720.0 - 4.0 * (longitude_deg + ha_deg) - eqtime;
    double sunset_utc_min = 720.0 - 4.0 * (longitude_deg - ha_deg) - eqtime;

    std::tm utc_midnight{};
    utc_midnight.tm_year = local_tm.tm_year;
    utc_midnight.tm_mon = local_tm.tm_mon;
    utc_midnight.tm_mday = local_tm.tm_mday;
    utc_midnight.tm_hour = 0;
    utc_midnight.tm_min = 0;
    utc_midnight.tm_sec = 0;
    utc_midnight.tm_isdst = 0;

    std::time_t midnight_utc = timegm(&utc_midnight);
    result.type = SolarDayType::Normal;
    result.sunrise = midnight_utc + static_cast<std::time_t>(std::llround(sunrise_utc_min * 60.0));
    result.sunset = midnight_utc + static_cast<std::time_t>(std::llround(sunset_utc_min * 60.0));
    return result;
}

SolarTimes compute_fixed_times(std::time_t local_day_ref, int sunrise_h, int sunrise_m, int sunset_h, int sunset_m) {
    SolarTimes result;
    std::tm local_tm{};
    localtime_r(&local_day_ref, &local_tm);

    result.type = SolarDayType::Normal;
    result.sunrise = make_local_time(local_tm, sunrise_h, sunrise_m);
    result.sunset = make_local_time(local_tm, sunset_h, sunset_m);
    if (result.sunset <= result.sunrise) {
        result.sunset += 24 * 3600;
    }
    return result;
}

} // namespace miqusunset
