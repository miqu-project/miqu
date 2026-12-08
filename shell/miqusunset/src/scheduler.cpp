#include "scheduler.hpp"

#include <algorithm>
#include <cmath>

namespace miqusunset {

namespace {

constexpr std::time_t kDaySeconds = 24 * 3600;
constexpr std::time_t kMinRampStepSeconds = 15;

SolarTimes resolve_times_for_day(const Config& config, std::time_t day_ref) {
    if (config.use_solar()) {
        return compute_solar_times(day_ref, config.latitude, config.longitude);
    }
    return compute_fixed_times(
        day_ref,
        config.sunrise_hour,
        config.sunrise_minute,
        config.sunset_hour,
        config.sunset_minute
    );
}

int interpolate_temp(int from_k, int to_k, double progress) {
    double t = std::clamp(progress, 0.0, 1.0);
    return static_cast<int>(std::llround(static_cast<double>(from_k) + (to_k - from_k) * t));
}

std::time_t next_ramp_step(std::time_t now, std::time_t ramp_start, std::time_t ramp_end, int from_k, int to_k) {
    std::time_t duration = ramp_end - ramp_start;
    if (duration <= 0) return ramp_end;

    int diff = std::abs(to_k - from_k);
    // Aim for ~50K steps, bounded so we never wake more often than every 15s
    int steps = std::max(1, diff / 50);
    std::time_t step_sec = std::max(kMinRampStepSeconds, duration / steps);
    std::time_t next = now + step_sec;
    return std::min(next, ramp_end);
}

} // namespace

const char* phase_to_string(Phase phase) {
    switch (phase) {
        case Phase::Day: return "Day";
        case Phase::DuskTransition: return "Dusk (Transitioning to Night)";
        case Phase::Night: return "Night";
        case Phase::DawnTransition: return "Dawn (Transitioning to Day)";
    }
    return "Unknown";
}

ScheduleState evaluate_schedule(const Config& config, std::time_t now) {
    ScheduleState state;
    SolarTimes today = resolve_times_for_day(config, now);
    state.today_solar = today;

    if (today.type == SolarDayType::AlwaysDay) {
        state.phase = Phase::Day;
        state.target_kelvin = config.day_temp;
        state.next_wake = now + kDaySeconds;
        return state;
    }
    if (today.type == SolarDayType::AlwaysNight) {
        state.phase = Phase::Night;
        state.target_kelvin = config.night_temp;
        state.next_wake = now + kDaySeconds;
        return state;
    }

    std::time_t half_trans = static_cast<std::time_t>(config.transition_minutes) * 30;
    std::time_t dawn_start = today.sunrise - half_trans;
    std::time_t dawn_end = today.sunrise + half_trans;
    std::time_t dusk_start = today.sunset - half_trans;
    std::time_t dusk_end = today.sunset + half_trans;

    // Prevent dawn and dusk ramps from overlapping on extreme latitudes
    if (dawn_end > dusk_start) {
        std::time_t mid = (today.sunrise + today.sunset) / 2;
        dawn_end = mid;
        dusk_start = mid;
    }

    if (now < dawn_start) {
        // Early morning before dawn ramp begins
        state.phase = Phase::Night;
        state.target_kelvin = config.night_temp;
        state.next_wake = dawn_start;
    } else if (now < dawn_end && dawn_end > dawn_start) {
        // Dawn transition: night_temp -> day_temp
        double progress = static_cast<double>(now - dawn_start) / static_cast<double>(dawn_end - dawn_start);
        state.phase = Phase::DawnTransition;
        state.target_kelvin = interpolate_temp(config.night_temp, config.day_temp, progress);
        state.next_wake = next_ramp_step(now, dawn_start, dawn_end, config.night_temp, config.day_temp);
    } else if (now < dusk_start) {
        // Daytime
        state.phase = Phase::Day;
        state.target_kelvin = config.day_temp;
        state.next_wake = dusk_start;
    } else if (now < dusk_end && dusk_end > dusk_start) {
        // Dusk transition: day_temp -> night_temp
        double progress = static_cast<double>(now - dusk_start) / static_cast<double>(dusk_end - dusk_start);
        state.phase = Phase::DuskTransition;
        state.target_kelvin = interpolate_temp(config.day_temp, config.night_temp, progress);
        state.next_wake = next_ramp_step(now, dusk_start, dusk_end, config.day_temp, config.night_temp);
    } else {
        // Nighttime after dusk ramp ends -> wake at tomorrow's dawn_start
        SolarTimes tomorrow = resolve_times_for_day(config, now + kDaySeconds);
        state.phase = Phase::Night;
        state.target_kelvin = config.night_temp;
        if (tomorrow.type == SolarDayType::Normal) {
            state.next_wake = tomorrow.sunrise - half_trans;
        } else {
            state.next_wake = now + kDaySeconds;
        }
    }

    // Ensure next_wake is strictly in the future
    if (state.next_wake <= now) {
        state.next_wake = now + 60;
    }

    return state;
}

} // namespace miqusunset
