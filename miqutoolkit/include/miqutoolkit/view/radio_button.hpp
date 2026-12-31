#pragma once

#include "miqutoolkit/view/view.hpp"
#include "miqutoolkit/view/view_builder.hpp"
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace miqu {

class RadioButton;

class RadioGroup {
public:
    void add(const std::shared_ptr<RadioButton>& btn);
    void select(RadioButton* target, bool notify = true);
    RadioButton* selected() const { return m_selected; }
    void set_on_change_listener(std::function<void(int index, const std::string& label)> cb) {
        m_on_change = std::move(cb);
    }

    bool cycle(int delta);

private:
    std::vector<std::weak_ptr<RadioButton>> m_buttons;
    RadioButton* m_selected = nullptr;
    std::function<void(int, const std::string&)> m_on_change;
};

class RadioButton : public View {
public:
    RadioButton();

    void set_label(std::string label) { m_label = std::move(label); request_redraw(); }
    const std::string& get_label() const { return m_label; }

    void set_group(std::shared_ptr<RadioGroup> group);
    std::shared_ptr<RadioGroup> get_group() const { return m_group; }

    void set_selected(bool selected, bool notify = false);
    bool is_selected() const { return m_selected; }

    void set_text_size(int size) { m_text_size = size; }
    void set_on_selected(std::function<void()> cb) { m_on_selected = std::move(cb); }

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
    friend class RadioGroup;
    std::string m_label;
    bool m_selected = false;
    bool m_hovered = false;
    bool m_pressed = false;
    int m_text_size = -1;
    std::shared_ptr<RadioGroup> m_group;
    std::function<void()> m_on_selected;
};

class RadioButtonBuilder : public ViewBuilder<RadioButtonBuilder, RadioButton> {
public:
    using ViewBuilder<RadioButtonBuilder, RadioButton>::ViewBuilder;

    static std::shared_ptr<RadioButtonBuilder> create(std::string label = "") {
        auto b = std::make_shared<RadioButtonBuilder>();
        if (!label.empty()) b->m_view->set_label(std::move(label));
        return b;
    }

    std::shared_ptr<RadioButtonBuilder> label(std::string l) {
        m_view->set_label(std::move(l));
        return shared_from_this();
    }

    std::shared_ptr<RadioButtonBuilder> group(std::shared_ptr<RadioGroup> g) {
        m_view->set_group(std::move(g));
        return shared_from_this();
    }

    std::shared_ptr<RadioButtonBuilder> selected(bool s) {
        m_view->set_selected(s, false);
        return shared_from_this();
    }

    std::shared_ptr<RadioButtonBuilder> onSelected(std::function<void()> cb) {
        m_view->set_on_selected(std::move(cb));
        return shared_from_this();
    }
};

} // namespace miqu
