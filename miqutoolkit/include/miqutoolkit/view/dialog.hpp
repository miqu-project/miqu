#pragma once

#include "miqutoolkit/view/popup_window.hpp"
#include "miqutoolkit/view/badge.hpp"
#include <functional>
#include <memory>
#include <string>

namespace miqu {

class Window;
class EditText;

class Dialog {
public:
    static std::shared_ptr<PopupWindow> alert(
        Window* parent,
        const std::string& title,
        const std::string& message,
        const std::string& ok_label = "OK",
        std::function<void()> on_ok = nullptr
    );

    static std::shared_ptr<PopupWindow> confirm(
        Window* parent,
        const std::string& title,
        const std::string& message,
        const std::string& confirm_label = "Confirm",
        const std::string& cancel_label = "Cancel",
        bool destructive = false,
        std::function<void()> on_confirm = nullptr,
        std::function<void()> on_cancel = nullptr
    );

    static std::shared_ptr<PopupWindow> input(
        Window* parent,
        const std::string& title,
        const std::string& placeholder,
        const std::string& initial_value = "",
        const std::string& submit_label = "OK",
        const std::string& cancel_label = "Cancel",
        std::function<void(const std::string& value)> on_submit = nullptr,
        std::function<void()> on_cancel = nullptr
    );

    static std::shared_ptr<PopupWindow> custom(
        Window* parent,
        const std::string& title,
        std::shared_ptr<View> content,
        int width = 420
    );
};

} // namespace miqu
