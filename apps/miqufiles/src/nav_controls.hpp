#pragma once

#include <memory>
#include <functional>

#include <miqutoolkit/miqutoolkit.hpp>

#include "explorer_view.hpp"
#include "preview_common.hpp"

namespace miqu {

struct NavControls : std::enable_shared_from_this<NavControls> {
    std::shared_ptr<HoverCardView> back_btn;
    std::shared_ptr<ImageView> back_icon;
    std::shared_ptr<HoverCardView> forward_btn;
    std::shared_ptr<ImageView> forward_icon;
    std::shared_ptr<HoverCardView> up_btn;
    std::shared_ptr<ImageView> up_icon;
    std::shared_ptr<EditText> path_edit;

    std::shared_ptr<ExplorerView> explorer;
    std::function<Window*()> get_window;
    std::function<void()> on_state_changed;

    void update_ui();
    void sync_theme(int corner_radius);
    void focus_path_edit();
    bool handle_shortcut(const KeyPressEvent& ev);

    static std::shared_ptr<NavControls> create(
        const std::shared_ptr<LinearLayout>& parent,
        int item_height,
        int corner_radius,
        const std::shared_ptr<ExplorerView>& explorer,
        std::function<Window*()> get_window,
        std::function<void()> on_state_changed = nullptr);
};

} // namespace miqu
