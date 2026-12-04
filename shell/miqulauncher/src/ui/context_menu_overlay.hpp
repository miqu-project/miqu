#pragma once

#include "model/context_action.hpp"
#include <miqutoolkit/view/view.hpp>
#include <functional>
#include <string>
#include <vector>

namespace miqu {

class ContextMenuOverlay : public View {
public:
    ContextMenuOverlay();
    ~ContextMenuOverlay() override = default;

    void open(std::string header_title,
              std::vector<ContextAction> actions,
              int anchor_x,
              int anchor_y,
              std::function<void(const ContextAction&)> on_select);

    void dismiss();
    bool is_open() const { return get_visibility() == Visibility::Visible && !m_actions.empty(); }

    void draw(cairo_t* cr, const Rect& bounds) override;
    Size measure_size() const override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    bool on_key(const KeyPressEvent& event) override;
    bool on_scroll(double delta, uint32_t axis_source = 0) override;

private:
    struct RowLayout {
        int index = -1;
        Rect rect;
    };

    Rect compute_menu_rect(const Rect& bounds) const;
    std::vector<RowLayout> compute_rows(const Rect& menu_rect) const;
    int first_selectable_index() const;
    void move_selection(int delta);
    void trigger_index(int index);

    std::string m_header_title;
    std::vector<ContextAction> m_actions;
    int m_anchor_x = 0;
    int m_anchor_y = 0;
    int m_selected_index = -1;
    bool m_confirm_mode = false;
    ContextAction m_pending_confirm_action;
    std::function<void(const ContextAction&)> m_on_select;
};

} // namespace miqu
