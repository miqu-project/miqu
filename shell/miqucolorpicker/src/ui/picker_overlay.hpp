#pragma once

#include "../config/picker_config.hpp"
#include "../../../miqushot/src/capture/screencopy.hpp"
#include <vector>

namespace miqupicker {

bool launch_picker_overlay(
    std::vector<miqushot::CapturedOutput> outputs,
    ColorFormat initial_format,
    bool uppercase_hex,
    bool persistent,
    bool copy_to_clipboard,
    bool notify_on_pick
);

} // namespace miqupicker
