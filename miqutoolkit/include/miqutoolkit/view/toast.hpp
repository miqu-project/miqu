#pragma once

#include "miqutoolkit/view/badge.hpp"
#include "miqutoolkit/view/view.hpp"
#include <cstdint>
#include <functional>
#include <memory>
#include <string>

namespace miqu {

class Window;

class ToastBanner : public View {
public:
    ToastBanner() = default;

    void show(const std::string& message, BadgeTone tone = BadgeTone::Neutral,
              int duration_ms = 3000, const std::string& action_label = "",
              std::function<void()> on_action = nullptr);
    void dismiss();
    bool is_showing() const { return m_visible_toast; }

    Size measure_size() const override;
    void draw(cairo_t* cr, const Rect& bounds) override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;

private:
    void cancel_timer();
    void arm_timer(int duration_ms);

    std::string m_message;
    std::string m_action_label;
    BadgeTone m_tone = BadgeTone::Neutral;
    std::function<void()> m_on_action;
    bool m_visible_toast = false;
    bool m_hovered = false;
    int m_pending_duration_ms = 0;
    uint64_t m_timer_id = 0;
    Rect m_action_rect;
};

} // namespace miqu
