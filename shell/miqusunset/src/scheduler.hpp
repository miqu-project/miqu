#pragma once

#include "config.hpp"
#include "solar.hpp"

#include <ctime>

namespace miqusunset {

enum class Phase {
    Day,
    DuskTransition,
    Night,
    DawnTransition
};

struct ScheduleState {
    Phase phase = Phase::Day;
    int target_kelvin = 6500;
    std::time_t next_wake = 0;
    SolarTimes today_solar{};
};

// Evaluates the target color temperature and exact next transition wakeup time
// for `now`. Pure function with no side effects.
ScheduleState evaluate_schedule(const Config& config, std::time_t now);

const char* phase_to_string(Phase phase);

} // namespace miqusunset
