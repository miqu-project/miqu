#pragma once

#include <string>

namespace miqu {

enum class ItemCategory {
    Default,
    App,
    Window,
    Workspace,
    Run,
    File,
    Calc,
    Web
};

struct LauncherItem {
    std::string id;
    std::string title;
    std::string subtitle;
    std::string icon_name;
    std::string icon_path;
    std::string badge;
    std::string exec_cmd;
    std::string return_value;
    std::string meta_tags;
    std::string keywords;
    std::string custom_actions_spec; // Optional per-item actions metadata (e.g. from \0actions\x1f...)
    ItemCategory category = ItemCategory::Default;
    bool is_image = false;
    bool non_selectable = false;
    bool terminal = false;
    bool is_active = false;
};

} // namespace miqu
