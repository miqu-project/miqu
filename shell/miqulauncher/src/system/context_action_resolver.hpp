#pragma once

#include "model/context_action.hpp"
#include "model/launcher_item.hpp"
#include "model/launcher_mode.hpp"
#include <functional>
#include <string>
#include <vector>

namespace miqu {

struct ActionExecutionResult {
    bool keep_open = false;
    bool refresh = false;
};

class ContextActionResolver {
public:
    static std::vector<ContextAction> build_actions(
        ModeType mode_type,
        const LauncherItem& item,
        const LauncherConfig& config,
        const std::function<void()>& primary_activate_cb
    );

    static ActionExecutionResult execute(
        const ContextAction& action,
        const LauncherItem& item,
        const LauncherConfig& config
    );

    static std::vector<ContextAction> parse_inline_actions(
        const std::string& spec,
        char separator = ','
    );

    static std::string find_desktop_file(const std::string& app_id);
    static std::string get_desktop_dir();
};

} // namespace miqu
