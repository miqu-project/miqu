#include "brightness_popup.hpp"
#include "../config/bar_config.hpp"
#include "../backend/backlight_backend.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/view/divider_view.hpp"
#include <algorithm>
#include <cstdlib>
#include <cstdio>
#include <cmath>
#include <fcntl.h>
#include <iostream>
#include <sys/wait.h>
#include <unistd.h>

using namespace miqu;

namespace miqubar {

namespace {
void run_miquctl_gamma(const std::string& arg) {
    pid_t pid = fork();
    if (pid == 0) {
        setsid();
        pid_t pid2 = fork();
        if (pid2 == 0) {
            int dn = open("/dev/null", O_RDWR);
            if (dn >= 0) {
                dup2(dn, STDIN_FILENO);
                dup2(dn, STDOUT_FILENO);
                dup2(dn, STDERR_FILENO);
                if (dn > STDERR_FILENO) close(dn);
            }
            execlp("miquctl", "miquctl", "gamma", arg.c_str(), nullptr);
            _exit(127);
        }
        _exit(0);
    } else if (pid > 0) {
        waitpid(pid, nullptr, 0);
    }
}
} // namespace

BrightnessControlPopupView::BrightnessControlPopupView(std::function<void()> on_close)
    : m_on_close(std::move(on_close)) {
    update_brightness_info();
    setup_ui();
}

void BrightnessControlPopupView::update_brightness_info() {
    auto info = BacklightBackend::get_info();
    m_brightness = info.percent;
    m_backlight_path = info.device_path;
}

void BrightnessControlPopupView::apply_gamma_kelvin(int kelvin, bool disable) {
    m_gamma_kelvin = std::clamp(kelvin, 2000, 6500);
    if (disable || m_gamma_kelvin >= 6500) {
        m_gamma_kelvin = 6500;
        run_miquctl_gamma("off");
        if (m_gamma_label) m_gamma_label->set_text("Night Light: Off (6500K)");
    } else {
        run_miquctl_gamma(std::to_string(m_gamma_kelvin));
        if (m_gamma_label) m_gamma_label->set_text("Night Light: " + std::to_string(m_gamma_kelvin) + "K");
    }
    if (m_gamma_slider) {
        m_gamma_slider->set_progress((m_gamma_kelvin - 2000) / 4500.0f);
    }
    request_redraw();
}

void BrightnessControlPopupView::set_brightness(int pct) {
    m_brightness = std::clamp(pct, 1, 100);
    BacklightBackend::set_brightness(m_brightness);

    if (m_label) {
        m_label->set_text("Brightness: " + std::to_string(m_brightness) + "%");
    }
    if (m_icon_btn) {
        std::string icon = "notification-display-brightness-full";
        if (m_brightness < 30) icon = "notification-display-brightness-low";
        else if (m_brightness < 70) icon = "notification-display-brightness-medium";
        else if (m_brightness < 95) icon = "notification-display-brightness-high";
        m_icon_btn->set_icon(icon);
    }
    request_redraw();
}

void BrightnessControlPopupView::setup_ui() {
    auto config = Config::get();

    // Root layout
    auto root_layout = std::make_shared<LinearLayout>(Orientation::Vertical);
    root_layout->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent),
        static_cast<int>(LayoutDimension::MatchParent)
    ));
    root_layout->set_padding(20, 20, 20, 20);

    int h2_font_size = config->metrics.h2_size > 0 ? config->metrics.h2_size : 15;

    // 1. Header Row (Title "Display Brightness" + Icon Button)
    auto header_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    header_row->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent),
        static_cast<int>(LayoutDimension::WrapContent)
    ));
    header_row->set_gravity(Gravity::CenterVertical);
    header_row->set_margin(0, 0, 0, 14);

    auto title = TextViewBuilder::create()
        ->text("Display Brightness")
        ->bold(true)
        ->textSize(h2_font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    title->set_layout_params(LayoutParams(0, static_cast<int>(LayoutDimension::WrapContent), 1.0f));
    header_row->add_view(title);

    std::string icon_name = "notification-display-brightness-full";
    if (m_brightness < 30) icon_name = "notification-display-brightness-low";
    else if (m_brightness < 70) icon_name = "notification-display-brightness-medium";
    else if (m_brightness < 95) icon_name = "notification-display-brightness-high";

    m_icon_btn = ButtonBuilder::create()
        ->text("")
        ->icon(icon_name)
        ->iconSize(22)
        ->build();
    m_icon_btn->set_flat(true);
    m_icon_btn->set_padding(4);
    m_icon_btn->set_layout_params(LayoutParams(34, 34));
    m_icon_btn->set_on_click_listener([this]() {
        // Preset: Toggle between 100% and 50%
        set_brightness(m_brightness > 75 ? 50 : 100);
        if (m_slider) {
            m_slider->set_progress(m_brightness / 100.0f);
        }
    });
    m_icon_btn->set_focusable(false);
    header_row->add_view(m_icon_btn);

    root_layout->add_view(header_row);

    // 2. Brightness Label & Slider
    m_label = TextViewBuilder::create()
        ->text("Brightness: " + std::to_string(m_brightness) + "%")
        ->caption(true)
        ->muted(true)
        ->build();
    m_label->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent),
        static_cast<int>(LayoutDimension::WrapContent)
    ));
    m_label->set_margin(0, 0, 0, 10);
    root_layout->add_view(m_label);

    m_slider = SliderBuilder::create()
        ->progress(std::clamp(m_brightness / 100.0f, 0.05f, 1.0f))
        ->trackHeight(8)
        ->thumbRadius(9)
        ->progressColor(config->colors.primary)
        ->thumbColor(config->colors.primary)
        ->focusable(false)
        ->build();
    m_slider->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent),
        static_cast<int>(LayoutDimension::WrapContent)
    ));
    m_slider->set_margin(2, 4, 2, 4);
    m_slider->set_on_value_changed_listener([this](float val, bool from_user) {
        int pct = static_cast<int>(std::round(val * 100.0f));
        pct = std::clamp(pct, 5, 100);
        if (from_user) {
            set_brightness(pct);
        } else {
            m_brightness = pct;
            if (m_label) {
                m_label->set_text("Brightness: " + std::to_string(m_brightness) + "%");
            }
        }
    });
    m_slider->set_focusable(false);
    root_layout->add_view(m_slider);

    // 3. Night Light / Color Temperature (Gamma) section via miquctl gamma
    auto divider = DividerViewBuilder::create()
        ->thickness(1)
        ->color(config->colors.outline_variant)
        ->margin(0, 14, 0, 12)
        ->build();
    root_layout->add_view(divider);

    m_gamma_label = TextViewBuilder::create()
        ->text("Night Light: Off (6500K)")
        ->caption(true)
        ->muted(true)
        ->build();
    m_gamma_label->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent),
        static_cast<int>(LayoutDimension::WrapContent)
    ));
    m_gamma_label->set_margin(0, 0, 0, 8);
    root_layout->add_view(m_gamma_label);

    m_gamma_slider = SliderBuilder::create()
        ->progress(1.0f)
        ->trackHeight(8)
        ->thumbRadius(9)
        ->progressColor(config->colors.warning)
        ->thumbColor(config->colors.warning)
        ->focusable(true)
        ->build();
    m_gamma_slider->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent),
        static_cast<int>(LayoutDimension::WrapContent)
    ));
    m_gamma_slider->set_margin(2, 2, 2, 8);
    m_gamma_slider->set_on_value_changed_listener([this](float val, bool from_user) {
        if (!from_user) return;
        int k = 2000 + static_cast<int>(std::round(val * 4500.0f));
        k = (k / 100) * 100;
        apply_gamma_kelvin(k, k >= 6450);
    });
    root_layout->add_view(m_gamma_slider);

    auto presets_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    presets_row->set_divider_spacing(6);
    presets_row->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent), 30));

    struct Preset { const char* label; int kelvin; bool off; };
    const Preset presets[] = {
        {"Off", 6500, true},
        {"Warm", 4500, false},
        {"Night", 3400, false},
        {"Candle", 2500, false},
    };
    for (const auto& p : presets) {
        auto btn = ButtonBuilder::create()
            ->text(p.label)
            ->textSize(config->metrics.caption_size)
            ->flat(true)
            ->padding(8, 4)
            ->onClick([this, k = p.kelvin, off = p.off]() {
                apply_gamma_kelvin(k, off);
            })
            ->build();
        btn->set_layout_params(LayoutParams(0, 28, 1.0f));
        presets_row->add_view(btn);
    }
    root_layout->add_view(presets_row);

    add_view(root_layout);
}

Size BrightnessControlPopupView::measure_size() const {
    return {340, 265};
}

} // namespace miqubar
