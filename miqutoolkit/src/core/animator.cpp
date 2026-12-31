#include "miqutoolkit/core/animator.hpp"
#include "miqutoolkit/core/config.hpp"
#include <algorithm>
#include <cmath>

namespace miqu {

float AnimationController::evaluate_easing(Easing easing, float t) {
    t = std::clamp(t, 0.0f, 1.0f);
    switch (easing) {
        case Easing::Linear:
            return t;
        case Easing::EaseOutCubic: {
            float inv = 1.0f - t;
            return 1.0f - inv * inv * inv;
        }
        case Easing::EaseInOutCubic:
            return (t < 0.5f)
                ? 4.0f * t * t * t
                : 1.0f - std::pow(-2.0f * t + 2.0f, 3.0f) / 2.0f;
        case Easing::EaseOutQuint: {
            float inv = 1.0f - t;
            return 1.0f - inv * inv * inv * inv * inv;
        }
        case Easing::Spring:
            return t; // Handled analytically via spring integrator in step()
    }
    return t;
}

uint64_t AnimationController::animate(float from, float to, int duration_ms, Easing easing,
                                      UpdateFn on_update, DoneFn on_done,
                                      bool respect_config) {
    auto cfg = Config::get();
    bool enabled = !respect_config || (cfg && cfg->metrics.animation_enabled);
    if (!enabled || duration_ms <= 0 || std::fabs(to - from) < 1e-5f) {
        if (on_update) on_update(to);
        if (on_done) on_done();
        return 0;
    }

    if (m_entries.empty()) {
        m_last_tick = std::chrono::steady_clock::now();
        m_clock_active = true;
    }

    Entry e;
    e.id = m_next_id++;
    e.from = from;
    e.to = to;
    e.elapsed_ms = 0.0f;
    e.duration_ms = static_cast<float>(std::max(1, duration_ms));
    e.easing = easing;
    e.on_update = std::move(on_update);
    e.on_done = std::move(on_done);
    e.spring_val = from;
    e.spring_vel = 0.0f;

    uint64_t id = e.id;
    m_entries.push_back(std::move(e));
    return id;
}

void AnimationController::cancel(uint64_t id) {
    if (id == 0) return;
    m_entries.erase(
        std::remove_if(m_entries.begin(), m_entries.end(),
                       [id](const Entry& e) { return e.id == id; }),
        m_entries.end());
    if (m_entries.empty()) {
        m_clock_active = false;
    }
}

void AnimationController::clear() {
    m_entries.clear();
    m_clock_active = false;
}

bool AnimationController::step() {
    if (m_entries.empty()) {
        m_clock_active = false;
        return false;
    }

    auto now = std::chrono::steady_clock::now();
    float dt_ms = m_clock_active
        ? std::chrono::duration<float, std::milli>(now - m_last_tick).count()
        : 16.0f;
    m_last_tick = now;
    m_clock_active = true;
    dt_ms = std::clamp(dt_ms, 1.0f, 50.0f);
    float dt_sec = dt_ms / 1000.0f;

    struct PendingCall {
        UpdateFn update;
        float val = 0.0f;
        DoneFn done;
    };
    std::vector<PendingCall> calls;
    calls.reserve(m_entries.size());

    auto it = m_entries.begin();
    while (it != m_entries.end()) {
        it->elapsed_ms += dt_ms;
        bool finished = false;
        float val = it->to;

        if (it->easing == Easing::Spring) {
            // Critically-damped spring (zeta = 1.0, omega scaled by duration_ms)
            float omega = std::clamp(6000.0f / it->duration_ms, 8.0f, 40.0f);
            float disp = it->spring_val - it->to;
            float acc = -omega * omega * disp - 2.0f * omega * it->spring_vel;
            it->spring_vel += acc * dt_sec;
            it->spring_val += it->spring_vel * dt_sec;
            val = it->spring_val;
            if ((std::fabs(val - it->to) < 0.001f && std::fabs(it->spring_vel) < 0.01f) ||
                it->elapsed_ms > it->duration_ms * 4.0f) {
                val = it->to;
                finished = true;
            }
        } else {
            float t = std::clamp(it->elapsed_ms / it->duration_ms, 0.0f, 1.0f);
            float eased = evaluate_easing(it->easing, t);
            val = it->from + (it->to - it->from) * eased;
            finished = (t >= 1.0f);
        }

        calls.push_back({it->on_update, val, finished ? std::move(it->on_done) : DoneFn{}});
        if (finished) {
            it = m_entries.erase(it);
        } else {
            ++it;
        }
    }

    if (m_entries.empty()) {
        m_clock_active = false;
    }

    for (auto& c : calls) {
        if (c.update) c.update(c.val);
        if (c.done) c.done();
    }

    return !m_entries.empty();
}

} // namespace miqu
