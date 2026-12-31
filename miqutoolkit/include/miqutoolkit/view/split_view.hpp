#pragma once

#include "miqutoolkit/view/view_group.hpp"
#include "miqutoolkit/view/view_builder.hpp"
#include <algorithm>
#include <functional>
#include <memory>

namespace miqu {

class SplitView : public ViewGroup {
public:
    SplitView() = default;
    explicit SplitView(Orientation orientation, float ratio = 0.5f)
        : m_orientation(orientation), m_ratio(std::clamp(ratio, 0.05f, 0.95f)) {}

    void set_orientation(Orientation o) { m_orientation = o; request_redraw(); }
    Orientation get_orientation() const { return m_orientation; }

    void set_panes(std::shared_ptr<View> first, std::shared_ptr<View> second);
    std::shared_ptr<View> get_first() const { return m_first; }
    std::shared_ptr<View> get_second() const { return m_second; }

    void set_ratio(float r, bool notify = false);
    float get_ratio() const { return m_ratio; }
    void set_min_sizes(int min_first, int min_second) {
        m_min_first = std::max(0, min_first);
        m_min_second = std::max(0, min_second);
    }
    void set_divider_size(int px) { m_divider_size = std::max(4, px); }
    void set_on_ratio_changed(std::function<void(float)> cb) { m_on_ratio_changed = std::move(cb); }

    void draw(cairo_t* cr, const Rect& bounds) override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    PointerShape get_cursor_shape(int lx, int ly) const override;

private:
    Rect divider_rect(const Rect& bounds) const;

    Orientation m_orientation = Orientation::Horizontal;
    float m_ratio = 0.5f;
    int m_min_first = 120;
    int m_min_second = 120;
    int m_divider_size = 6;
    bool m_dragging = false;
    bool m_divider_hovered = false;
    std::shared_ptr<View> m_first;
    std::shared_ptr<View> m_second;
    std::function<void(float)> m_on_ratio_changed;
};

class SplitViewBuilder : public ViewGroupBuilder<SplitViewBuilder, SplitView> {
public:
    using ViewGroupBuilder<SplitViewBuilder, SplitView>::ViewGroupBuilder;

    static std::shared_ptr<SplitViewBuilder> create(Orientation o = Orientation::Horizontal, float ratio = 0.5f) {
        auto b = std::make_shared<SplitViewBuilder>();
        b->m_view->set_orientation(o);
        b->m_view->set_ratio(ratio, false);
        return b;
    }

    std::shared_ptr<SplitViewBuilder> panes(std::shared_ptr<View> first, std::shared_ptr<View> second) {
        m_view->set_panes(std::move(first), std::move(second));
        return shared_from_this();
    }

    std::shared_ptr<SplitViewBuilder> minSizes(int first, int second) {
        m_view->set_min_sizes(first, second);
        return shared_from_this();
    }

    std::shared_ptr<SplitViewBuilder> onRatioChanged(std::function<void(float)> cb) {
        m_view->set_on_ratio_changed(std::move(cb));
        return shared_from_this();
    }
};

} // namespace miqu
