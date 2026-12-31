#pragma once

#include "miqutoolkit/view/view.hpp"
#include "miqutoolkit/view/view_builder.hpp"
#include <functional>
#include <string>

namespace miqu {

enum class CheckState {
    Unchecked,
    Checked,
    Indeterminate
};

class CheckBox : public View {
public:
    CheckBox();

    void set_label(std::string label);
    const std::string& get_label() const { return m_label; }

    void set_checked(bool checked, bool notify = false);
    bool is_checked() const { return m_state == CheckState::Checked; }

    void set_state(CheckState state, bool notify = false);
    CheckState get_state() const { return m_state; }

    void set_tristate(bool tristate) { m_tristate = tristate; }
    bool is_tristate() const { return m_tristate; }

    void set_text_size(int size) { m_text_size = size; }
    void set_on_change_listener(std::function<void(CheckState)> cb) { m_on_state_change = std::move(cb); }
    void set_on_checked_changed(std::function<void(bool)> cb) { m_on_checked_change = std::move(cb); }

    void toggle();

    Size measure_size() const override;
    void draw(cairo_t* cr, const Rect& bounds) override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    bool on_key(const KeyPressEvent& event) override;
    void on_focus_changed(bool focused) override { (void)focused; request_redraw(); }
    PointerShape get_cursor_shape(int lx, int ly) const override {
        (void)lx; (void)ly;
        return is_enabled() ? PointerShape::Pointer : PointerShape::Default;
    }

private:
    std::string m_label;
    CheckState m_state = CheckState::Unchecked;
    bool m_tristate = false;
    bool m_hovered = false;
    bool m_pressed = false;
    int m_text_size = -1;
    std::function<void(CheckState)> m_on_state_change;
    std::function<void(bool)> m_on_checked_change;
};

class CheckBoxBuilder : public ViewBuilder<CheckBoxBuilder, CheckBox> {
public:
    using ViewBuilder<CheckBoxBuilder, CheckBox>::ViewBuilder;

    static std::shared_ptr<CheckBoxBuilder> create(std::string label = "") {
        auto b = std::make_shared<CheckBoxBuilder>();
        if (!label.empty()) b->m_view->set_label(std::move(label));
        return b;
    }

    std::shared_ptr<CheckBoxBuilder> label(std::string l) {
        m_view->set_label(std::move(l));
        return shared_from_this();
    }

    std::shared_ptr<CheckBoxBuilder> checked(bool c) {
        m_view->set_checked(c, false);
        return shared_from_this();
    }

    std::shared_ptr<CheckBoxBuilder> state(CheckState s) {
        m_view->set_state(s, false);
        return shared_from_this();
    }

    std::shared_ptr<CheckBoxBuilder> tristate(bool t = true) {
        m_view->set_tristate(t);
        return shared_from_this();
    }

    std::shared_ptr<CheckBoxBuilder> textSize(int s) {
        m_view->set_text_size(s);
        return shared_from_this();
    }

    std::shared_ptr<CheckBoxBuilder> onChanged(std::function<void(bool)> cb) {
        m_view->set_on_checked_changed(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<CheckBoxBuilder> onStateChanged(std::function<void(CheckState)> cb) {
        m_view->set_on_change_listener(std::move(cb));
        return shared_from_this();
    }
};

} // namespace miqu
