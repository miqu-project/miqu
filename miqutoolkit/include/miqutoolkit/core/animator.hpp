#pragma once

#include <chrono>
#include <cstdint>
#include <functional>
#include <vector>

namespace miqu {

enum class Easing {
    Linear,
    EaseOutCubic,
    EaseInOutCubic,
    EaseOutQuint,
    Spring
};

class AnimationController {
public:
    using UpdateFn = std::function<void(float value)>;
    using DoneFn = std::function<void()>;

    // Schedules a float tween in [from, to]. Returns 0 if animation is disabled
    // (in which case on_update(to) and on_done() run synchronously).
    uint64_t animate(float from, float to, int duration_ms, Easing easing,
                     UpdateFn on_update, DoneFn on_done = nullptr,
                     bool respect_config = true);

    void cancel(uint64_t id);
    void clear();

    // Advances all active animations using steady_clock (dt clamped to [1ms, 50ms]).
    // Returns true if any animations remain active (frame loop should keep ticking).
    bool step();

    bool has_active() const { return !m_entries.empty(); }

    static float evaluate_easing(Easing easing, float t);

private:
    struct Entry {
        uint64_t id = 0;
        float from = 0.0f;
        float to = 1.0f;
        float elapsed_ms = 0.0f;
        float duration_ms = 180.0f;
        Easing easing = Easing::EaseOutCubic;
        UpdateFn on_update;
        DoneFn on_done;
        // Spring state (used when easing == Easing::Spring)
        float spring_val = 0.0f;
        float spring_vel = 0.0f;
    };

    std::vector<Entry> m_entries;
    uint64_t m_next_id = 1;
    bool m_clock_active = false;
    std::chrono::steady_clock::time_point m_last_tick{};
};

} // namespace miqu
