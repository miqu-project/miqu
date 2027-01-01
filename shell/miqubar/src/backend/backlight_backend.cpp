#include "backlight_backend.hpp"
#include <miqubacklight/backlight.hpp>

namespace miqubar {

BacklightInfo BacklightBackend::get_info() {
    auto s = miqubacklight::get_info();
    return {s.percent, s.device_path};
}

void BacklightBackend::set_brightness(int percent) {
    miqubacklight::set_brightness(percent);
}

} // namespace miqubar
