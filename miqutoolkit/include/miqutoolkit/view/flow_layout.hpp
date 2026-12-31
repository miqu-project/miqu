#pragma once

#include "miqutoolkit/view/view_group.hpp"
#include "miqutoolkit/view/view_builder.hpp"

namespace miqu {

class FlowLayout : public ViewGroup {
public:
    FlowLayout() = default;

    void set_horizontal_spacing(int s) { m_h_spacing = std::max(0, s); }
    int get_horizontal_spacing() const { return m_h_spacing; }
    void set_vertical_spacing(int s) { m_v_spacing = std::max(0, s); }
    int get_vertical_spacing() const { return m_v_spacing; }
    void set_spacing(int s) { m_h_spacing = m_v_spacing = std::max(0, s); }

    Size measure_size() const override { return measure_size(-1); }
    Size measure_size(int avail_width) const override;
    void draw(cairo_t* cr, const Rect& bounds) override;

private:
    int m_h_spacing = 8;
    int m_v_spacing = 8;
};

class FlowLayoutBuilder : public ViewGroupBuilder<FlowLayoutBuilder, FlowLayout> {
public:
    using ViewGroupBuilder<FlowLayoutBuilder, FlowLayout>::ViewGroupBuilder;

    static std::shared_ptr<FlowLayoutBuilder> create() {
        return std::make_shared<FlowLayoutBuilder>();
    }

    std::shared_ptr<FlowLayoutBuilder> spacing(int s) {
        m_view->set_spacing(s);
        return shared_from_this();
    }

    std::shared_ptr<FlowLayoutBuilder> horizontalSpacing(int s) {
        m_view->set_horizontal_spacing(s);
        return shared_from_this();
    }

    std::shared_ptr<FlowLayoutBuilder> verticalSpacing(int s) {
        m_view->set_vertical_spacing(s);
        return shared_from_this();
    }
};

} // namespace miqu
