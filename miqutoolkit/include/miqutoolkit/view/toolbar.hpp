#pragma once

#include "miqutoolkit/view/linear_layout.hpp"
#include "miqutoolkit/view/divider_view.hpp"

namespace miqu {

class Toolbar : public LinearLayout {
public:
    Toolbar();
    void draw(cairo_t* cr, const Rect& bounds) override;
};

class ToolbarBuilder : public ViewGroupBuilder<ToolbarBuilder, Toolbar> {
public:
    using ViewGroupBuilder<ToolbarBuilder, Toolbar>::ViewGroupBuilder;

    static std::shared_ptr<ToolbarBuilder> create() {
        return std::make_shared<ToolbarBuilder>();
    }

    std::shared_ptr<ToolbarBuilder> spacing(int s) {
        m_view->set_divider_spacing(s);
        return shared_from_this();
    }
};

} // namespace miqu
