#pragma once

#include <functional>
#include <string>

namespace miqu {

struct ContextAction {
    std::string id;
    std::string label;
    std::string icon;
    std::string command;     // Shell command template with {item}, {title}, {exec}, {id}, {desktop}
    std::string stdout_text; // Template printed to stdout (primarily for dmenu)
    bool destructive = false;
    bool keep_open = false;
    bool refresh = false;
    bool is_separator = false;
    bool requires_confirm = false;
    std::string confirm_prompt;
    std::function<void()> callback;
};

} // namespace miqu
