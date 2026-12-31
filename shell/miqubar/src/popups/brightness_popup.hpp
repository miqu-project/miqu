#pragma once

#include "miqutoolkit/view/frame_layout.hpp"
#include "miqutoolkit/view/linear_layout.hpp"
#include "miqutoolkit/view/button.hpp"
#include "miqutoolkit/view/slider.hpp"
#include "miqutoolkit/view/text_view.hpp"
#include <memory>
#include <functional>
#include <string>

namespace miqubar {

class BrightnessControlPopupView : public miqu::FrameLayout {
public:
    explicit BrightnessControlPopupView(std::function<void()> on_close);
    ~BrightnessControlPopupView() override = default;

    miqu::Size measure_size() const override;

private:
    void setup_ui();
    void update_brightness_info();
    void set_brightness(int pct);
    void apply_gamma_kelvin(int kelvin, bool disable = false);

    int m_brightness = 100;
    int m_gamma_kelvin = 6500;
    std::string m_backlight_path;

    std::shared_ptr<miqu::TextView> m_label;
    std::shared_ptr<miqu::Slider> m_slider;
    std::shared_ptr<miqu::Button> m_icon_btn;
    std::shared_ptr<miqu::TextView> m_gamma_label;
    std::shared_ptr<miqu::Slider> m_gamma_slider;

    std::function<void()> m_on_close;
};

} // namespace miqubar
