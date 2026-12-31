#include "miqutoolkit/view/flow_layout.hpp"
#include <algorithm>

namespace miqu {

Size FlowLayout::measure_size(int avail_width) const {
    int inner_w = (avail_width >= 0) ? std::max(0, avail_width - m_padding.left - m_padding.right) : -1;
    int cur_x = 0;
    int cur_y = 0;
    int row_h = 0;
    int max_w = 0;

    for (const auto& child : m_children) {
        if (!child || child->get_visibility() == Visibility::Gone) continue;
        const auto& p = child->get_layout_params();
        const auto& m = child->get_margin();
        Size ms = child->measure_size();
        int cw = (p.width >= 0) ? p.width : ms.width;
        int ch = (p.height >= 0) ? p.height : ms.height;
        int item_w = cw + m.left + m.right;
        int item_h = ch + m.top + m.bottom;

        if (inner_w > 0 && cur_x > 0 && cur_x + m_h_spacing + item_w > inner_w) {
            max_w = std::max(max_w, cur_x);
            cur_y += row_h + m_v_spacing;
            cur_x = item_w;
            row_h = item_h;
        } else {
            if (cur_x > 0) cur_x += m_h_spacing;
            cur_x += item_w;
            row_h = std::max(row_h, item_h);
        }
    }

    max_w = std::max(max_w, cur_x);
    int total_h = cur_y + row_h;
    return Size(max_w + m_padding.left + m_padding.right, total_h + m_padding.top + m_padding.bottom);
}

void FlowLayout::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;

    draw_background(cr, bounds);
    m_child_entries.clear();

    Rect content = get_content_rect(bounds);
    if (content.width <= 0 || content.height <= 0) {
        draw_stroke(cr, bounds);
        return;
    }

    int cur_x = 0;
    int cur_y = 0;
    int row_h = 0;

    for (const auto& child : m_children) {
        if (!child || child->get_visibility() == Visibility::Gone) continue;
        const auto& p = child->get_layout_params();
        const auto& m = child->get_margin();
        Size ms = child->measure_size();
        int cw = (p.width >= 0) ? p.width : ms.width;
        int ch = (p.height >= 0) ? p.height : ms.height;
        cw = std::min(cw, std::max(0, content.width - m.left - m.right));
        int item_w = cw + m.left + m.right;
        int item_h = ch + m.top + m.bottom;

        if (cur_x > 0 && cur_x + m_h_spacing + item_w > content.width) {
            cur_y += row_h + m_v_spacing;
            cur_x = 0;
            row_h = 0;
        }
        int cx = content.x + cur_x + (cur_x > 0 ? m_h_spacing : 0) + m.left;
        int cy = content.y + cur_y + m.top;
        Rect child_bounds(cx, cy, cw, ch);
        child->set_bounds(child_bounds);
        m_child_entries.push_back({child, child_bounds});
        child->draw(cr, child_bounds);

        if (cur_x > 0) cur_x += m_h_spacing;
        cur_x += item_w;
        row_h = std::max(row_h, item_h);
    }

    draw_stroke(cr, bounds);
}

} // namespace miqu
