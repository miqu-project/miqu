#pragma once

#include "model/context_action.hpp"
#include <map>
#include <string>
#include <vector>

namespace miqu {

enum class ModeType {
    App,
    Window,
    Workspace,
    Run,
    Script,
    Dmenu,
    Search
};

struct ModeSpec {
    ModeType type = ModeType::App;
    std::string name;          // e.g. "drun", "window", "workspaces", "run", or custom name
    std::string display_label; // Shown in SearchView pill, e.g. "apps", "window", "power"
    std::string hint;          // Placeholder in search input
    std::string script_path;   // Used if type == ModeType::Script
};

struct LauncherConfig {
    std::vector<ModeSpec> modes;
    size_t active_mode_index = 0;
    bool allow_mode_switch = true;  // true for multi-mode, false for single -show or -dmenu
    std::string initial_query = ""; // from -filter or -q
    bool dmenu_mode = false;

    // Window & Grid dimensions
    int width = 800;
    int height = 460;
    int cell_size = 100;
    int spacing = 10;
    int edge_padding = 24;
    bool show_subtitles = true;
    bool selection_border = false;
    bool search_focus_border = true;
    int search_width_percent = 55;
    int search_height = 42;
    int search_elevation = 1;
    std::string view_mode = "grid"; // "grid" or "list"
    std::string search_view_mode = "inherit"; // "inherit", "list", or "grid"
    std::string icon_theme = "";
    std::string config_path = "";

    // Context menu customization
    std::string dmenu_actions = "";
    std::string dmenu_action_format = "{action}\t{item}";
    std::string menu_profile = "";
    std::map<std::string, std::vector<ContextAction>> menu_profiles;
    std::vector<ContextAction> drun_custom_actions;
};

} // namespace miqu
