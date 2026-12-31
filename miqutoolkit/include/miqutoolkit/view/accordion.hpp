#pragma once

#include "miqutoolkit/view/view_group.hpp"
#include "miqutoolkit/view/view_builder.hpp"
#include <functional>
#include <memory>
#include <string>

namespace miqu {

class Accordion : public ViewGroup {
public:
    Accordion();
    explicit Accordion(std::string title, bool expanded = false);

    void set_title(std::string title) { m_title = std::move(title); request_redraw(); }
    const std::string& get_title() const { return m_title; }
    void set_subtitle(std::string subtitle) { m_subtitle = std::move(subtitle); request_redraw(); }
    const std::string& get_subtitle() const { return m_subtitle; }

    void set_expanded(bool expanded, bool notify = false);
    bool is_expanded() const { return m_expanded; }
    void toggle();

    void set_body(std::shared_ptr<View> body);
    std::shared_ptr<View> get_body() const { return m_body; }

    void set_header_height(int h) { m_header_height = std::max(28, h); }
    void set_on_toggle(std::function<void(bool expanded)> cb) { m_on_toggle = std::move(cb); }

    Size measure_size() const override { return measure_size(-1); }
    Size measure_size(int avail_width) const override;
    void draw(cairo_t* cr, const Rect& bounds) override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    bool on_key(const KeyPressEvent& event) override;
    void collect_focusable_views(std::vector<View*>& out) override;
    void on_focus_changed(bool focused) override { (void)focused; request_redraw(); }

private:
    std::string m_title;
    std::string m_subtitle;
    bool m_expanded = false;
    bool m_header_hovered = false;
    int m_header_height = 44;
    std::shared_ptr<View> m_body;
    std::function<void(bool)> m_on_toggle;
};

using Expander = Accordion;

class AccordionBuilder : public ViewGroupBuilder<AccordionBuilder, Accordion> {
public:
    using ViewGroupBuilder<AccordionBuilder, Accordion>::ViewGroupBuilder;

    static std::shared_ptr<AccordionBuilder> create(std::string title = "", bool expanded = false) {
        auto b = std::make_shared<AccordionBuilder>();
        if (!title.empty()) b->m_view->set_title(std::move(title));
        b->m_view->set_expanded(expanded, false);
        return b;
    }

    std::shared_ptr<AccordionBuilder> title(std::string t) { m_view->set_title(std::move(t)); return shared_from_this(); }
    std::shared_ptr<AccordionBuilder> subtitle(std::string s) { m_view->set_subtitle(std::move(s)); return shared_from_this(); }
    std::shared_ptr<AccordionBuilder> expanded(bool e = true) { m_view->set_expanded(e, false); return shared_from_this(); }
    std::shared_ptr<AccordionBuilder> body(std::shared_ptr<View> v) { m_view->set_body(std::move(v)); return shared_from_this(); }
    std::shared_ptr<AccordionBuilder> onToggle(std::function<void(bool)> cb) {
        m_view->set_on_toggle(std::move(cb));
        return shared_from_this();
    }
};

} // namespace miqu
