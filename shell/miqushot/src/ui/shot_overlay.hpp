#pragma once

#include "../capture/ipc_windows.hpp"
#include "../capture/screencopy.hpp"
#include "../editor/annotations.hpp"
#include <miqutoolkit/core/window.hpp>
#include <memory>
#include <string>
#include <vector>

namespace miqushot {

enum class OverlayStartMode {
    RegionSelect, // Interactive region/window selection + editor
    EditFull      // Pre-select entire desktop and open annotation editor immediately
};

/// Launch the interactive screenshot overlay across all captured outputs.
/// Returns true if windows were initialized.
bool launch_shot_overlay(
    std::vector<CapturedOutput> outputs,
    std::vector<WindowRect> windows,
    OverlayStartMode mode,
    const std::string& explicit_save_path = "",
    bool clipboard_only = false
);

} // namespace miqushot
