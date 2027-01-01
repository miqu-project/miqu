#pragma once

#include <memory>
#include <functional>

#include <miqutoolkit/miqutoolkit.hpp>

#include "explorer_view.hpp"
#include "preview_common.hpp"

namespace miqu {

struct SearchControls : std::enable_shared_from_this<SearchControls> {
    std::shared_ptr<SearchView> search_view;
    std::shared_ptr<HoverCardView> scope_toggle;
    std::shared_ptr<Switch> scope_switch;
    std::shared_ptr<TextView> scope_label;

    std::shared_ptr<ExplorerView> explorer;
    std::function<Window*()> get_window;
    std::function<void()> on_focus_results;

    void set_scope(SearchScope scope);
    void update_ui();
    void focus_results();
    bool handle_shortcut(const KeyPressEvent& ev);

    static std::shared_ptr<SearchControls> create(
        const std::shared_ptr<ExplorerView>& explorer,
        int corner_radius,
        std::function<Window*()> get_window,
        std::function<void()> on_focus_results = nullptr);
};

} // namespace miqu
