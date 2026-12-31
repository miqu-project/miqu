#include "miqutoolkit/view/list_view.hpp"
#include "miqutoolkit/view/card_view.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/window.hpp"
#include <cmath>
#include <algorithm>

namespace miqu {

ListView::ListView() {
    set_focusable(true);
    set_selection_model(std::make_shared<SelectionModel>(SelectionMode::Single));
}

ListView::~ListView() {
    teardown_selection_model_listeners();
}

void ListView::setup_selection_model_listeners() {
    if (!m_selection_model) return;
    m_selection_listener_id = m_selection_model->add_selection_changed_listener([this](const std::unordered_set<int>& indices) {
        if (m_on_selection_changed) {
            m_on_selection_changed(indices);
        }
        request_redraw();
    });
    m_cursor_listener_id = m_selection_model->add_cursor_changed_listener([this](int cur) {
        if (m_on_cursor_changed) {
            m_on_cursor_changed(cur);
        }
        request_redraw();
    });
}

void ListView::teardown_selection_model_listeners() {
    if (!m_selection_model) return;
    if (m_selection_listener_id != 0) {
        m_selection_model->remove_selection_changed_listener(m_selection_listener_id);
        m_selection_listener_id = 0;
    }
    if (m_cursor_listener_id != 0) {
        m_selection_model->remove_cursor_changed_listener(m_cursor_listener_id);
        m_cursor_listener_id = 0;
    }
}

void ListView::set_selection_model(std::shared_ptr<SelectionModel> model) {
    if (m_selection_model == model) return;
    teardown_selection_model_listeners();
    m_selection_model = model ? std::move(model) : std::make_shared<SelectionModel>(SelectionMode::Single);
    setup_selection_model_listeners();
    request_redraw();
}

void ListView::set_selectable(bool selectable) {
    m_selectable = selectable;
    if (!m_selectable && m_selection_model) {
        m_selection_model->reset();
    }
    request_redraw();
}

void ListView::set_selection_mode(SelectionMode mode) {
    if (m_selection_model) {
        m_selection_model->set_mode(mode);
    }
    request_redraw();
}

SelectionMode ListView::get_selection_mode() const {
    return m_selection_model ? m_selection_model->mode() : SelectionMode::Single;
}

bool ListView::is_multi_select() const {
    return m_selection_model && m_selection_model->mode() == SelectionMode::Multiple;
}

const std::unordered_set<int>& ListView::get_selected_indices() const {
    static const std::unordered_set<int> empty;
    return m_selection_model ? m_selection_model->marks() : empty;
}

bool ListView::is_index_selected(int index) const {
    if (!m_selectable) return false;
    return m_selection_model && m_selection_model->is_selected(index);
}

size_t ListView::get_selected_count() const {
    if (!m_selectable || m_items.empty()) return 0;
    return m_selection_model ? m_selection_model->selection_count() : 0;
}

void ListView::set_selected_indices(const std::unordered_set<int>& indices) {
    if (m_selection_model) {
        m_selection_model->set_marks(indices);
    }
    request_redraw();
}

void ListView::add_selected_index(int index) {
    if (m_selection_model) {
        m_selection_model->select(index);
    }
    request_redraw();
}

void ListView::remove_selected_index(int index) {
    if (m_selection_model) {
        m_selection_model->deselect(index);
    }
    request_redraw();
}

void ListView::toggle_selected_index(int index) {
    if (m_selection_model) {
        m_selection_model->toggle(index);
    }
    request_redraw();
}

void ListView::select_range(int from, int to) {
    if (m_selection_model) {
        m_selection_model->select_range(from, to);
    }
    request_redraw();
}

void ListView::select_all() {
    if (m_selection_model) {
        m_selection_model->select_all(m_items.size());
    }
    request_redraw();
}

void ListView::clear_selection() {
    if (m_selection_model) {
        m_selection_model->clear_marks();
    }
    request_redraw();
}

int ListView::get_anchor_index() const {
    return m_selection_model ? m_selection_model->anchor() : -1;
}

void ListView::set_anchor_index(int index) {
    if (m_selection_model) {
        m_selection_model->set_anchor(index);
    }
}

void ListView::set_selected_index(int index) {
    if (!m_selectable || m_items.empty() || index < 0) {
        if (m_selection_model) {
            m_selection_model->reset();
        }
        request_redraw();
        return;
    }
    int clamped = std::clamp(index, 0, static_cast<int>(m_items.size()) - 1);
    if (m_selection_model) {
        m_selection_model->select_single(clamped);
    }
    if (m_last_height > 0) {
        ensure_visible(m_last_height);
    } else {
        m_scroll_to_selected = true;
    }
    request_redraw();
}

int ListView::get_selected_index() const {
    return m_selection_model ? m_selection_model->cursor() : -1;
}

std::shared_ptr<View> ListView::get_selected_item() const {
    if (!m_selectable || m_items.empty() || !m_selection_model) return nullptr;
    int cur = m_selection_model->cursor();
    if (cur >= 0 && cur < static_cast<int>(m_items.size())) {
        return m_items[cur];
    }
    return nullptr;
}

std::vector<std::shared_ptr<View>> ListView::get_selected_items() const {
    std::vector<std::shared_ptr<View>> result;
    if (!m_selectable || m_items.empty() || !m_selection_model) return result;
    auto indices = m_selection_model->effective_indices();
    result.reserve(indices.size());
    for (int idx : indices) {
        if (idx >= 0 && idx < static_cast<int>(m_items.size())) {
            result.push_back(m_items[idx]);
        }
    }
    return result;
}

void ListView::set_items(std::vector<std::shared_ptr<View>> items) {
    m_items = std::move(items);
    m_hovered_index = -1;
    m_pressed_child.reset();
    m_touched_child.reset();
    if (m_selection_model) {
        if (m_items.empty()) {
            m_selection_model->reset();
        } else if (m_selection_model->cursor() >= static_cast<int>(m_items.size())) {
            m_selection_model->set_cursor(static_cast<int>(m_items.size()) - 1);
        }
    }
    request_redraw();
}

void ListView::add_item(std::shared_ptr<View> item) {
    m_items.push_back(std::move(item));
    request_redraw();
}

void ListView::clear_items() {
    m_items.clear();
    m_hovered_index = -1;
    m_pressed_child.reset();
    m_touched_child.reset();
    if (m_selection_model) {
        m_selection_model->reset(false);
    }
    m_scroll_y = 0.0;
    request_redraw();
}

std::shared_ptr<View> ListView::get_item_at(size_t index) const {
    if (index < m_items.size()) {
        return m_items[index];
    }
    return nullptr;
}

void ListView::ensure_visible(int viewport_height) {
    if (!m_selection_model) return;
    int cur = m_selection_model->cursor();
    if (cur < 0 || cur >= static_cast<int>(m_items.size())) return;

    int row_stride = m_item_h + m_spacing;
    double item_top = cur * row_stride;
    double item_bottom = item_top + m_item_h;

    if (item_top < m_scroll_y) {
        m_scroll_y = item_top;
    } else if (item_bottom > m_scroll_y + viewport_height) {
        m_scroll_y = item_bottom - viewport_height;
    }

    double content_h = m_items.size() * row_stride - m_spacing;
    double max_scroll = std::max(0.0, content_h - viewport_height);
    m_scroll_y = std::clamp(m_scroll_y, 0.0, max_scroll);
}

Size ListView::measure_size() const {
    return measure_size(-1);
}

Size ListView::measure_size(int avail_width) const {
    int w = 0;
    if (m_layout_params.width >= 0) {
        w = m_layout_params.width;
    } else if (m_layout_params.width == static_cast<int>(LayoutDimension::WrapContent)) {
        constexpr int h_margin = 4;
        int max_row_limit = (avail_width > 0) ? std::max(0, avail_width - h_margin * 2) : 10000;
        int max_item_w = 0;
        for (size_t i = 0; i < m_items.size(); ++i) {
            if (m_item_content_width_fn) {
                max_item_w = std::max(max_item_w, m_item_content_width_fn(static_cast<int>(i), max_row_limit));
            } else if (m_items[i]) {
                max_item_w = std::max(max_item_w, m_items[i]->measure_size(-1).width);
            }
        }
        if (max_item_w > 0) {
            w = max_item_w + h_margin * 2;
            if (avail_width >= 0) {
                w = std::min(w, avail_width);
            }
        }
    } else {
        w = m_bounds.width;
    }

    int h = 0;
    if (m_layout_params.height >= 0) {
        h = m_layout_params.height;
    } else if (m_layout_params.height == static_cast<int>(LayoutDimension::WrapContent)) {
        if (!m_items.empty()) {
            h = static_cast<int>(m_items.size()) * (m_item_h + m_spacing) - m_spacing + m_bottom_padding;
        }
    } else {
        h = m_bounds.height;
    }

    return Size(w, h);
}

int ListView::item_content_width(int index, int max_row_width) const {
    if (index < 0 || index >= static_cast<int>(m_items.size()) || max_row_width <= 0) {
        return 0;
    }
    if (m_item_content_width_fn) {
        return std::clamp(m_item_content_width_fn(index, max_row_width), 0, max_row_width);
    }
    if (m_items[index]) {
        if (m_items[index]->get_layout_params().width == static_cast<int>(LayoutDimension::MatchParent)) {
            return max_row_width;
        }
        return std::clamp(m_items[index]->measure_size(-1).width, 0, max_row_width);
    }
    return max_row_width;
}

Rect ListView::item_rect_at(int index, const Rect& bounds) const {
    const int h_margin = 4;
    const int max_row_w = std::max(0, bounds.width - h_margin * 2);
    const int row_w = m_wrap_content_items ? item_content_width(index, max_row_w) : max_row_w;
    const int row_stride = m_item_h + m_spacing;
    const int item_y = bounds.y + index * row_stride - static_cast<int>(std::floor(m_scroll_y));
    return Rect(bounds.x + h_margin, item_y, row_w, m_item_h);
}

int ListView::item_at(int lx, int ly, const Rect& bounds) const {
    if (m_items.empty()) return -1;
    const int h_margin = 4;
    const int max_row_w = std::max(0, bounds.width - h_margin * 2);
    if (lx < bounds.x + h_margin || lx >= bounds.x + h_margin + max_row_w) return -1;

    double relative_y = ly - bounds.y + std::floor(m_scroll_y);
    if (relative_y < 0) return -1;

    int row_stride = m_item_h + m_spacing;
    int index = static_cast<int>(relative_y / row_stride);

    if (index >= 0 && index < static_cast<int>(m_items.size())) {
        double offset_in_row = relative_y - (index * row_stride);
        if (offset_in_row <= m_item_h) {
            if (m_wrap_content_items) {
                int row_w = item_content_width(index, max_row_w);
                if (lx >= bounds.x + h_margin + row_w) return -1;
            }
            return index;
        }
    }
    return -1;
}

void ListView::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || bounds.width <= 0 || bounds.height <= 0) return;
    m_last_height = bounds.height;

    if (m_scroll_to_selected) {
        ensure_visible(m_last_height);
        m_scroll_to_selected = false;
    }

    int row_stride_for_fling = m_item_h + m_spacing;
    double content_h_for_fling = m_items.empty() ? 0.0 : (m_items.size() * row_stride_for_fling - m_spacing + m_bottom_padding);
    double max_scroll_for_fling = std::max(0.0, content_h_for_fling - m_last_height);
    m_scroll_y = std::clamp(m_scroll_y, 0.0, max_scroll_for_fling);

    auto config = Config::get();
    if (!config) return;

    double scroll_floor = std::floor(m_scroll_y);
    double scroll_frac = m_scroll_y - scroll_floor;

    cairo_save(cr);
    cairo_rectangle(cr, bounds.x, bounds.y, bounds.width, bounds.height);
    cairo_clip(cr);
    cairo_translate(cr, 0.0, -scroll_frac);

    int row_stride = m_item_h + m_spacing;
    int start_idx = std::max(0, static_cast<int>(scroll_floor / row_stride));
    int end_idx = std::min(static_cast<int>(m_items.size()),
                           static_cast<int>((scroll_floor + bounds.height) / row_stride) + 2);

    double radius = m_corner_radius > 0 ? static_cast<double>(m_corner_radius) : 6.0;

    for (int i = start_idx; i < end_idx; ++i) {
        int item_y = bounds.y + i * row_stride - static_cast<int>(scroll_floor);
        int h_margin = 4;
        int max_row_w = std::max(0, bounds.width - (h_margin * 2));
        int row_w = m_wrap_content_items ? item_content_width(i, max_row_w) : max_row_w;
        Rect item_rect(bounds.x + h_margin, item_y, row_w, m_item_h);

        bool is_selected = (m_selectable && m_selection_model && m_selection_model->is_selected(i));
        bool is_cursor = (m_selectable && m_selection_model && m_selection_model->is_cursor(i));
        bool is_hovered = (i == m_hovered_index && !is_selected);

        // Background highlight
        if (is_selected) {
            CardView::draw_rounded_rect(cr, item_rect.x, item_rect.y, item_rect.width, item_rect.height, radius);
            cairo_set_source_rgba(cr, config->colors.primary_container.r,
                                      config->colors.primary_container.g,
                                      config->colors.primary_container.b,
                                      0.75f);
            cairo_fill(cr);

            CardView::draw_rounded_rect(cr, item_rect.x + 0.5, item_rect.y + 0.5,
                                        item_rect.width - 1.0, item_rect.height - 1.0, radius);
            cairo_set_source_rgba(cr, config->colors.primary.r,
                                      config->colors.primary.g,
                                      config->colors.primary.b,
                                      0.45f);
            cairo_set_line_width(cr, 1.0);
            cairo_stroke(cr);
        } else if (is_cursor) {
            CardView::draw_rounded_rect(cr, item_rect.x + 0.75, item_rect.y + 0.75,
                                        item_rect.width - 1.5, item_rect.height - 1.5, radius);
            cairo_set_source_rgba(cr, config->colors.primary.r,
                                      config->colors.primary.g,
                                      config->colors.primary.b,
                                      0.70f);
            cairo_set_line_width(cr, 1.5);
            cairo_stroke(cr);
        } else if (is_hovered) {
            CardView::draw_rounded_rect(cr, item_rect.x, item_rect.y, item_rect.width, item_rect.height, radius);
            cairo_set_source_rgba(cr, config->colors.on_surface.r,
                                      config->colors.on_surface.g,
                                      config->colors.on_surface.b,
                                      0.08f);
            cairo_fill(cr);
        }

        // Child item
        if (m_items[i]) {
            m_items[i]->draw(cr, item_rect);
        }

        // Divider
        if (m_show_dividers && i < static_cast<int>(m_items.size()) - 1) {
            int div_y = item_y + m_item_h + m_spacing / 2;
            cairo_set_source_rgba(cr, config->colors.outline_variant.r,
                                      config->colors.outline_variant.g,
                                      config->colors.outline_variant.b,
                                      0.3f);
            cairo_set_line_width(cr, 1.0);
            cairo_move_to(cr, bounds.x + 12, div_y + 0.5);
            cairo_line_to(cr, bounds.x + bounds.width - 12, div_y + 0.5);
            cairo_stroke(cr);
        }
    }

    // Scrollbar
    double content_h = m_items.empty() ? 0.0 : (m_items.size() * row_stride - m_spacing + m_bottom_padding);
    double max_scroll = std::max(0.0, content_h - bounds.height);
    if (m_scrollbar_enabled && max_scroll > 0.0) {
        double track_h = bounds.height - 8;
        double thumb_h = std::max(20.0, (bounds.height / content_h) * track_h);
        double thumb_y = bounds.y + 4 + (m_scroll_y / max_scroll) * (track_h - thumb_h);
        double thumb_x = bounds.x + bounds.width - 6;

        CardView::draw_rounded_rect(cr, thumb_x, thumb_y, 4, thumb_h, 2.0);
        cairo_set_source_rgba(cr, config->colors.on_surface.r,
                                  config->colors.on_surface.g,
                                  config->colors.on_surface.b,
                                  0.25f);
        cairo_fill(cr);
    }

    m_marquee.draw(cr, scroll_floor);

    cairo_restore(cr);
}

bool ListView::on_mouse_move(int lx, int ly, const Rect& bounds) {
    if (m_marquee.candidate) {
        bool was_active = m_marquee.active;
        bool active = m_marquee.update(lx, ly, m_scroll_y, bounds);
        if (active && !was_active) {
            m_marquee_pending_row = -1;
            m_last_click_index = -1;
            if (m_clear_on_empty_click && !m_marquee.shift && !m_marquee.ctrl &&
                m_selectable && m_selection_model) {
                m_selection_model->clear_marks();
                m_selection_model->set_cursor(-1);
            }
        }
        if (active && m_selectable && m_selection_model) {
            int row_stride = m_item_h + m_spacing;
            int count = static_cast<int>(m_items.size());
            int h_margin = 4;
            int max_row_w = std::max(0, bounds.width - h_margin * 2);
            double item_x1 = bounds.x + h_margin;
            double item_x2 = item_x1 + max_row_w;

            double rx1, ry1, rx2, ry2;
            m_marquee.normalized_content_rect(rx1, ry1, rx2, ry2);

            std::unordered_set<int> hits;
            if (count > 0 && rx1 < item_x2 && rx2 > item_x1) {
                int r_min = std::max(0, static_cast<int>(std::floor((ry1 - bounds.y) / row_stride)));
                int r_max = std::min(count - 1, static_cast<int>(std::floor((ry2 - bounds.y) / row_stride)));
                for (int i = r_min; i <= r_max; ++i) {
                    double iy1 = bounds.y + i * row_stride;
                    double iy2 = iy1 + m_item_h;
                    double row_x2 = item_x1 + (m_wrap_content_items ? item_content_width(i, max_row_w) : max_row_w);
                    if (MarqueeState::rects_intersect(rx1, ry1, rx2, ry2, item_x1, iy1, row_x2, iy2)) {
                        hits.insert(i);
                    }
                }
            }

            auto new_marks = m_marquee.combine_marks(hits);
            if (new_marks != m_selection_model->marks()) {
                m_selection_model->set_marks(new_marks);
            }
        }
        request_redraw();
        return true;
    }

    int old_hover = m_hovered_index;
    m_hovered_index = item_at(lx, ly, bounds);

    if (m_hovered_index != old_hover) {
        request_redraw();
        return true;
    }
    return false;
}

void ListView::handle_item_left_click(int idx, bool is_shift, bool is_ctrl) {
    int count = static_cast<int>(m_items.size());
    if (idx < 0 || idx >= count) return;

    auto now = std::chrono::steady_clock::now();
    bool is_double = (!is_shift && !is_ctrl && idx == m_last_click_index &&
                      std::chrono::duration_cast<std::chrono::milliseconds>(now - m_last_click_time).count() <= 400);

    if (is_double) {
        m_last_click_index = -1;
        if (m_selectable && m_selection_model) {
            m_selection_model->handle_click(idx, false, false, count);
        }
        if (m_on_item_double_click) {
            m_on_item_double_click(idx, m_items[idx]);
        } else if (m_on_item_click) {
            m_on_item_click(idx, m_items[idx]);
        }
        request_redraw();
        return;
    }

    m_last_click_index = idx;
    m_last_click_time = now;

    if (m_selectable && m_selection_model) {
        m_selection_model->handle_click(idx, is_shift, is_ctrl, count);
    }
    if (m_on_item_click) {
        m_on_item_click(idx, m_items[idx]);
    }
    request_redraw();
}

bool ListView::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    int count = static_cast<int>(m_items.size());

    if (button == MouseButton::Right && pressed) {
        if (m_items.empty()) {
            if (m_on_empty_context_click) {
                m_on_empty_context_click(lx, ly);
                request_redraw();
                return true;
            }
            return false;
        }
        int idx = item_at(lx, ly, bounds);
        if (idx >= 0 && idx < count) {
            if (m_selectable && m_selection_model) {
                m_selection_model->handle_context_click(idx);
            }
            if (m_on_item_context_click) {
                m_on_item_context_click(idx, m_items[idx], lx, ly);
                request_redraw();
                return true;
            }
        } else if (m_on_empty_context_click) {
            m_on_empty_context_click(lx, ly);
            request_redraw();
            return true;
        }
        return false;
    }

    if (m_items.empty()) return false;
    if (!m_selectable && !m_on_item_click && !m_on_item_double_click && !m_on_item_context_click) return false;

    if (button == MouseButton::Left && pressed) {
        int idx = item_at(lx, ly, bounds);
        Window* win = get_window();
        bool is_shift = win && win->has_shift();
        bool is_ctrl = win && win->has_ctrl();

        if (idx >= 0 && idx < count) {
            Rect item_rect = item_rect_at(idx, bounds);
            if (m_items[idx] && m_items[idx]->on_mouse_button(lx, ly, button, true, item_rect)) {
                m_pressed_child = m_items[idx];
                m_pressed_child_bounds = item_rect;
                request_redraw();
                return true;
            }
            if (!m_wrap_content_items && m_item_content_width_fn &&
                m_marquee_selection_enabled && m_selectable && m_selection_model &&
                m_selection_model->mode() == SelectionMode::Multiple) {
                const int h_margin = 4;
                const int max_row_w = std::max(0, bounds.width - h_margin * 2);
                const int content_w = item_content_width(idx, max_row_w);
                if (lx >= bounds.x + h_margin + content_w) {
                    m_marquee_pending_row = idx;
                    m_marquee.begin(lx, ly, m_scroll_y, is_shift, is_ctrl, &m_selection_model->marks());
                    request_redraw();
                    return true;
                }
            }
            handle_item_left_click(idx, is_shift, is_ctrl);
            return true;
        } else {
            m_last_click_index = -1;
            m_marquee_pending_row = -1;
            if (m_marquee_selection_enabled && m_selectable && m_selection_model && m_selection_model->mode() == SelectionMode::Multiple) {
                m_marquee.begin(lx, ly, m_scroll_y, is_shift, is_ctrl, &m_selection_model->marks());
                if (m_clear_on_empty_click && !is_shift && !is_ctrl) {
                    m_selection_model->clear_marks();
                    m_selection_model->set_cursor(-1);
                }
                request_redraw();
                return true;
            }
            if (m_clear_on_empty_click && !is_shift && !is_ctrl && m_selectable && m_selection_model) {
                m_selection_model->clear_marks();
                m_selection_model->set_cursor(-1);
                request_redraw();
                return true;
            }
        }
    } else if (button == MouseButton::Left && !pressed) {
        if (m_pressed_child) {
            auto child = std::move(m_pressed_child);
            Rect child_bounds = m_pressed_child_bounds;
            m_pressed_child.reset();
            child->on_mouse_button(lx, ly, button, false, child_bounds);
            request_redraw();
            return true;
        }
        if (m_marquee.candidate) {
            bool was_active = m_marquee.active;
            int pending_row = m_marquee_pending_row;
            m_marquee_pending_row = -1;
            m_marquee.end();
            if (!was_active && pending_row >= 0 && pending_row < count) {
                Window* win = get_window();
                handle_item_left_click(pending_row, win && win->has_shift(), win && win->has_ctrl());
            } else {
                request_redraw();
            }
            return true;
        }
    }
    return false;
}

bool ListView::on_scroll(double delta, uint32_t axis_source) {
    int row_stride = m_item_h + m_spacing;
    double content_h = m_items.empty() ? 0.0 : (m_items.size() * row_stride - m_spacing + m_bottom_padding);
    double max_scroll = std::max(0.0, content_h - m_last_height);
    if (max_scroll <= 0.0) return false;

    // WL_POINTER_AXIS_SOURCE_FINGER == 1: touchpad deltas are already in
    // surface pixels — use 1:1. Mouse wheel notches are ~10 px raw, so
    // multiply by 30 to scroll a comfortable distance per click.
    const double multiplier = (axis_source == WL_POINTER_AXIS_SOURCE_FINGER) ? 4.5 : 30.0;
    const double pixel_delta = delta * multiplier;

    double old_scroll = m_scroll_y;
    m_scroll_y = std::clamp(m_scroll_y + pixel_delta, 0.0, max_scroll);
    return std::abs(m_scroll_y - old_scroll) > 0.01;
}

bool ListView::on_scroll_stop(uint32_t /*axis_source*/) {
    return false;
}

bool ListView::on_key(const KeyPressEvent& event) {
    if (!is_visible() || !is_enabled()) return false;
    if (!event.pressed || !m_keyboard_navigation_enabled || !m_selectable || m_items.empty() || !m_selection_model) {
        return false;
    }
    int count = static_cast<int>(m_items.size());

    // Ctrl+A: Select All
    if (m_selection_model->mode() == SelectionMode::Multiple &&
        event.has_ctrl() && (event.keysym == XKB_KEY_a || event.keysym == XKB_KEY_A)) {
        if (m_selection_model->handle_select_all(count)) {
            request_redraw();
            return true;
        }
    }

    // Escape: Clear explicit marks
    if (event.keysym == XKB_KEY_Escape) {
        if (m_selection_model->handle_escape()) {
            request_redraw();
            return true;
        }
        return false;
    }

    // Space: Toggle selection
    if (event.keysym == XKB_KEY_space) {
        if (m_selection_model->handle_space(count, false)) {
            if (m_last_height > 0) {
                ensure_visible(m_last_height);
            }
            request_redraw();
            return true;
        }
        return false;
    }

    int old_cursor = m_selection_model->cursor();
    int target = old_cursor;

    const bool no_ctrl_alt = !event.has_ctrl() && !event.has_alt();
    switch (event.keysym) {
        case XKB_KEY_k:
        case XKB_KEY_K:
            if (!no_ctrl_alt) return false;
            [[fallthrough]];
        case XKB_KEY_Up:
            if (old_cursor > 0) target = old_cursor - 1;
            break;

        case XKB_KEY_j:
        case XKB_KEY_J:
            if (!no_ctrl_alt) return false;
            [[fallthrough]];
        case XKB_KEY_Down:
            if (old_cursor < count - 1) target = old_cursor + 1;
            break;

        case XKB_KEY_Page_Up: {
            int page_items = std::max(1, m_last_height / (m_item_h + m_spacing));
            target = std::max(0, old_cursor - page_items);
            break;
        }

        case XKB_KEY_Page_Down: {
            int page_items = std::max(1, m_last_height / (m_item_h + m_spacing));
            target = std::min(count - 1, old_cursor + page_items);
            break;
        }

        case XKB_KEY_Home:
            target = 0;
            break;

        case XKB_KEY_End:
            target = count - 1;
            break;

        case XKB_KEY_Return:
        case XKB_KEY_KP_Enter:
            if (event.is_repeat) return true;
            if (old_cursor >= 0 && old_cursor < count) {
                if (m_on_item_double_click) {
                    m_on_item_double_click(old_cursor, m_items[old_cursor]);
                    return true;
                }
                if (m_on_item_click) {
                    m_on_item_click(old_cursor, m_items[old_cursor]);
                    return true;
                }
            }
            return false;

        default:
            return false;
    }

    if (target != old_cursor) {
        m_selection_model->handle_nav(target, event.has_shift(), event.has_ctrl());
        if (m_last_height > 0) {
            ensure_visible(m_last_height);
        }
        request_redraw();
        return true;
    }

    return false;
}

bool ListView::on_touch(const TouchEvent& event, const Rect& bounds) {
    if (!is_visible() || !is_enabled()) return false;

    int row_stride = m_item_h + m_spacing;
    double content_h = m_items.size() * row_stride - m_spacing;
    double max_scroll = std::max(0.0, content_h - bounds.height);

    if (event.phase == TouchPhase::Down && !bounds.contains(Point(static_cast<int>(event.x), static_cast<int>(event.y)))) {
        return false;
    }

    switch (event.phase) {
        case TouchPhase::Down: {
            if (m_touch_id == -1) {
                m_touch_id = event.id;
                m_touch_start_x = event.x;
                m_touch_start_y = event.y;
                m_touch_last_y = event.y;
                m_touch_scrolling = false;
                m_touched_child.reset();
                int idx = item_at(static_cast<int>(event.x), static_cast<int>(event.y), bounds);
                m_hovered_index = idx;
                if (idx >= 0 && idx < static_cast<int>(m_items.size()) && m_items[idx]) {
                    Rect item_rect = item_rect_at(idx, bounds);
                    if (m_items[idx]->on_touch(event, item_rect)) {
                        m_touched_child = m_items[idx];
                        m_touched_child_bounds = item_rect;
                    }
                }
                request_redraw();
                return true;
            }
            break;
        }
        case TouchPhase::Motion: {
            if (event.id == m_touch_id) {
                double dy = event.y - m_touch_last_y;
                double total_dy = std::abs(event.y - m_touch_start_y);
                double total_dx = std::abs(event.x - m_touch_start_x);

                if (!m_touch_scrolling && total_dy > 8.0 && total_dy > total_dx) {
                    m_touch_scrolling = true;
                    m_hovered_index = -1;
                    if (m_touched_child) {
                        TouchEvent cancel_ev = event;
                        cancel_ev.phase = TouchPhase::Cancel;
                        cancel_ev.x = -1.0;
                        cancel_ev.y = -1.0;
                        auto child = std::move(m_touched_child);
                        Rect child_bounds = m_touched_child_bounds;
                        m_touched_child.reset();
                        child->on_touch(cancel_ev, child_bounds);
                    }
                }

                if (m_touch_scrolling) {
                    m_scroll_y = std::clamp(m_scroll_y - dy, 0.0, max_scroll);
                    request_redraw();
                } else if (m_touched_child) {
                    m_touched_child->on_touch(event, m_touched_child_bounds);
                }
                m_touch_last_y = event.y;
                return true;
            }
            break;
        }
        case TouchPhase::Up: {
            if (event.id == m_touch_id) {
                m_touch_id = -1;
                if (!m_touch_scrolling) {
                    if (m_touched_child) {
                        auto child = std::move(m_touched_child);
                        Rect child_bounds = m_touched_child_bounds;
                        m_touched_child.reset();
                        child->on_touch(event, child_bounds);
                    } else {
                        int idx = item_at(static_cast<int>(event.x), static_cast<int>(event.y), bounds);
                        if (idx >= 0 && idx < static_cast<int>(m_items.size())) {
                            handle_item_left_click(idx, false, false);
                        } else {
                            m_last_click_index = -1;
                        }
                    }
                } else {
                    m_touched_child.reset();
                }
                m_touch_scrolling = false;
                m_hovered_index = -1;
                request_redraw();
                return true;
            }
            break;
        }
        case TouchPhase::Cancel: {
            if (event.id == m_touch_id) {
                m_touch_id = -1;
                if (m_touched_child) {
                    TouchEvent cancel_ev = event;
                    cancel_ev.x = -1.0;
                    cancel_ev.y = -1.0;
                    auto child = std::move(m_touched_child);
                    Rect child_bounds = m_touched_child_bounds;
                    m_touched_child.reset();
                    child->on_touch(cancel_ev, child_bounds);
                }
                m_touch_scrolling = false;
                m_hovered_index = -1;
                request_redraw();
                return true;
            }
            break;
        }
    }
    return false;
}

} // namespace miqu
