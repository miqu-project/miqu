#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <vector>

namespace miqushot {

struct WindowRect {
    uint64_t id = 0;
    std::string title;
    std::string app_id;
    int workspace_id = 0;
    bool focused = false;
    int x = 0;
    int y = 0;
    int width = 0;
    int height = 0;
};

/// Query active workspace ID from miquland via miquctl (-1 if unavailable).
int query_active_workspace_id();

/// Query all mapped windows on the active workspace (or all workspaces if active_only=false).
std::vector<WindowRect> query_windows(bool active_workspace_only = true);

/// Query currently focused window geometry.
std::optional<WindowRect> query_active_window();

} // namespace miqushot
