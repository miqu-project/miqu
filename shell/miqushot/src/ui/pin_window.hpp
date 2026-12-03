#pragma once

#include "../capture/screencopy.hpp"
#include <miqutoolkit/core/window.hpp>
#include <memory>

namespace miqushot {

void show_pin_window(CairoSurfacePtr surface, int logical_w, int logical_h);

} // namespace miqushot
