#include "miqutoolkit/view/split_view.hpp"
#include "miqutoolkit/core/config.hpp"

namespace miqu {

void SplitView::set_panes(std::shared_ptr<View> first, std::shared_ptr<View> second) {
    clear_views();
    m_first = std::move(first);
    m_second = std::move(second);
    if (m_first) add_view(m_first);
    if (m_second) add_view(m_second);
    request_redraw();
}

void SplitView::set_ratio(float r, bool notify) {
    float clamped = std::clamp(r, 0.05f, 0.95f);
    if (std::abs(clamped - m_ratio) < 1e-4f) return;
    m_ratio = clamped;
    request_redraw();
    if (notify && m_on_ratio_changed) {
        auto cb = m_on_ratio_changed;
        cb(m_ratio);
    }
}

Rect SplitView::divider_rect(const Rect& bounds) const {
    if (m_orientation == Orientation::Horizontal) {
        int usable = std::max(0, bounds.width - m_divider_size);
        int first_w = static_cast<int>(usable * m_ratio);
        int max_first = std::max(0, usable - m_min_second);
        first_w = std::clamp(first_w, std::min(m_min_first, max_first), max_first);
        return Rect(bounds.x + first_w, bounds.y, m_divider_size, bounds.height);
    }
    int usable = std::max(0, bounds.height - m_divider_size);
    int first_h = static_cast<int>(usable * m_ratio);
    int max_first = std::max(0, usable - m_min_second);
    first_h = std::clamp(first_h, std::min(m_min_first, max_first), max_first);
    return Rect(bounds.x, bounds.y + first_h, bounds.width, m_divider_size);
}

PointerShape SplitView::get_cursor_shape(int lx, int ly) const {
    if (m_dragging || divider_rect(m_bounds).contains(Point(lx, ly))) {
        return (m_orientation == Orientation::Horizontal)
            ? PointerShape::ResizeHorizontal
            : PointerShape::ResizeVertical;
    }
    return PointerShape::Default;
}

void SplitView::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    draw_background(cr, bounds);
    m_child_entries.clear();

    Rect div = divider_rect(bounds);
    Rect first_b, second_b;
    if (m_orientation == Orientation::Horizontal) {
        first_b = Rect(bounds.x, bounds.y, std::max(0, div.x - bounds.x), bounds.height);
        second_b = Rect(div.x + div.width, bounds.y,
                        std::max(0, bounds.x + bounds.width - (div.x + div.width)), bounds.height);
    } else {
        first_b = Rect(bounds.x, bounds.y, bounds.width, std::max(0, div.y - bounds.y));
        second_b = Rect(bounds.x, div.y + div.height, bounds.width,
                        std::max(0, bounds.y + bounds.height - (div.y + div.height)));
    }

    if (m_first && m_first->is_visible() && first_b.width > 0 && first_b.height > 0) {
        m_first->set_bounds(first_b);
        m_child_entries.push_back({m_first, first_b});
        m_first->draw(cr, first_b);
    }
    if (m_second && m_second->is_visible() && second_b.width > 0 && second_b.height > 0) {
        m_second->set_bounds(second_b);
        m_child_entries.push_back({m_second, second_b});
        m_second->draw(cr, second_b);
    }

    // Divider line + subtle grip pill on hover/drag
    auto cfg = Config::get();
    const auto& c = cfg->colors;
    cairo_save(cr);
    Color line_col = (m_dragging || m_divider_hovered) ? c.primary : c.outline_variant;
    cairo_set_source_rgba(cr, line_col.r, line_col.g, line_col.b, m_dragging ? 0.9f : (m_divider_hovered ? 0.7f : 0.8f));
    if (m_orientation == Orientation::Horizontal) {
        double cx = div.x + div.width / 2.0;
        cairo_rectangle(cr, cx - 0.5, div.y, 1.0, div.height);
        cairo_fill(cr);
        if (m_dragging || m_divider_hovered) {
            draw_rounded_rect(cr, cx - 2.0, div.y + div.height / 2.0 - 20.0, 4.0, 40.0, 2.0);
            cairo_fill(cr);
        }
    } else {
        double cy = div.y + div.height / 2.0;
        cairo_rectangle(cr, div.x, cy - 0.5, div.width, 1.0);
        cairo_fill(cr);
        if (m_dragging || m_divider_hovered) {
            draw_rounded_rect(cr, div.x + div.width / 2.0 - 20.0, cy - 2.0, 40.0, 4.0, 2.0);
            cairo_fill(cr);
        }
    }
    cairo_restore(cr);

    draw_stroke(cr, bounds);
}

bool SplitView::on_mouse_move(int lx, int ly, const Rect& bounds) {
    if (m_dragging) {
        if (m_orientation == Orientation::Horizontal) {
            int usable = std::max(1, bounds.width - m_divider_size);
            set_ratio(static_cast<float>(lx - bounds.x - m_divider_size / 2) / static_cast<float>(usable), true);
        } else {
            int usable = std::max(1, bounds.height - m_divider_size);
            set_ratio(static_cast<float>(ly - bounds.y - m_divider_size / 2) / static_cast<float>(usable), true);
        }
        return true;
    }
    bool hov = is_visible() && is_enabled() && divider_rect(bounds).contains(Point(lx, ly));
    if (hov != m_divider_hovered) {
        m_divider_hovered = hov;
        request_redraw();
    }
    return ViewGroup::on_mouse_move(lx, ly, bounds) || hov;
}

bool SplitView::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!is_visible() || !is_enabled()) return false;
    if (button == MouseButton::Left) {
        if (pressed && divider_rect(bounds).contains(Point(lx, ly))) {
            m_dragging = true;
            request_redraw();
            return true;
        }
        if (!pressed && m_dragging) {
            m_dragging = false;
            request_redraw();
            return true;
        }
    }
    return ViewGroup::on_mouse_button(lx, ly, button, pressed, bounds);
}

} // namespace miqu
