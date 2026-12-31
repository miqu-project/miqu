#include "miqutoolkit/view/view_group.hpp"
#include "miqutoolkit/view/popup_menu.hpp"
#include "miqutoolkit/core/window.hpp"
#include "miqutoolkit/core/config.hpp"
#include <xkbcommon/xkbcommon-keysyms.h>
#include <cmath>
#include <algorithm>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

namespace miqu {

View::~View() {
    if (m_window) {
        m_window->notify_view_destroyed(this);
    }
}

void View::request_redraw() {
    if (m_window) {
        m_window->schedule_redraw();
    }
}

void View::request_focus() {
    if (!is_focusable()) return;
    if (m_window) {
        m_window->set_focused_view(this);
    }
}

void View::clear_focus() {
    if (m_window && m_window->get_focused_view() == this) {
        m_window->clear_focus();
    }
}

bool View::has_focus() const {
    return m_window && (m_window->get_focused_view() == this);
}

void View::draw_focus_ring_rect(cairo_t* cr, const Rect& bounds, double radius,
                                 double inset, double line_width,
                                 float stroke_alpha, float fill_alpha) {
    if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto config = Config::get();
    Color focus_color = config ? config->colors.primary : Color(0.2f, 0.6f, 1.0f);

    double x = bounds.x + inset;
    double y = bounds.y + inset;
    double w = bounds.width - (inset * 2.0);
    double h = bounds.height - (inset * 2.0);
    if (w <= 0 || h <= 0) return;
    double r = std::max(0.0, radius);

    cairo_save(cr);
    if (fill_alpha > 0.0f) {
        ViewGroup::draw_rounded_rect(cr, x, y, w, h, r);
        cairo_set_source_rgba(cr, focus_color.r, focus_color.g, focus_color.b, fill_alpha);
        cairo_fill(cr);
    }
    if (stroke_alpha > 0.0f && line_width > 0.0) {
        ViewGroup::draw_rounded_rect(cr, x, y, w, h, r);
        cairo_set_source_rgba(cr, focus_color.r, focus_color.g, focus_color.b, stroke_alpha);
        cairo_set_line_width(cr, line_width);
        cairo_stroke(cr);
    }
    cairo_restore(cr);
}

void View::draw_focus_ring(cairo_t* cr, const Rect& bounds) {
    if (!m_draw_focus_ring || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto config = Config::get();
    double r = (m_focus_ring_radius >= 0) ? m_focus_ring_radius : (config ? config->metrics.corner_radius : 8.0);
    draw_focus_ring_rect(cr, bounds, r);

    if (m_window) {
        m_window->notify_focus_ring_drawn();
    }
}

std::shared_ptr<View> View::find_view_at(int lx, int ly, Rect* out_bounds) {
    if (!is_visible()) return nullptr;
    Rect r = (m_bounds.width > 0 && m_bounds.height > 0) ? m_bounds : (out_bounds ? *out_bounds : Rect());
    if (!r.contains(Point(lx, ly))) return nullptr;
    if (out_bounds) *out_bounds = r;
    return shared_from_this();
}

void View::set_context_menu(std::shared_ptr<PopupMenu> menu) {
    m_context_menu = std::move(menu);
}

View* View::contextMenu(std::shared_ptr<PopupMenu> menu) {
    m_context_menu = std::move(menu);
    return this;
}

void View::set_context_menu_builder(std::function<std::shared_ptr<PopupMenu>(int, int)> builder) {
    m_context_menu_builder = std::move(builder);
}

View* View::contextMenuBuilder(std::function<std::shared_ptr<PopupMenu>(int, int)> builder) {
    m_context_menu_builder = std::move(builder);
    return this;
}

bool View::handle_context_click(int lx, int ly, const Rect& bounds) {
    (void)bounds;
    if (m_context_menu_builder) {
        auto menu = m_context_menu_builder(lx, ly);
        if (menu && m_window) {
            m_active_context_menu = menu;
            auto prev_cb = menu->get_on_dismiss();
            std::weak_ptr<View> weak_self = weak_from_this();
            menu->set_on_dismiss([weak_self, prev_cb]() {
                if (prev_cb) prev_cb();
                if (auto self = weak_self.lock()) {
                    self->m_active_context_menu = nullptr;
                }
            });
            menu->show_at_location(m_window, lx, ly);
            return true;
        }
    } else if (m_context_menu && m_window) {
        m_context_menu->show_at_location(m_window, lx, ly);
        return true;
    }
    if (m_on_context_click) {
        m_on_context_click(lx, ly);
        return true;
    }
    return false;
}

void ViewGroup::set_corner_radii(int top_left, int top_right, int bottom_right, int bottom_left) {
    m_corner_radii = {
        std::max(0, top_left),
        std::max(0, top_right),
        std::max(0, bottom_right),
        std::max(0, bottom_left)
    };
    m_has_per_corner_radii = true;
    m_corner_radius = std::max({m_corner_radii.top_left, m_corner_radii.top_right,
                                m_corner_radii.bottom_right, m_corner_radii.bottom_left});
}

void ViewGroup::draw_rounded_rect(cairo_t* cr, double x, double y, double w, double h, double r) {
    draw_rounded_rect(cr, x, y, w, h, r, r, r, r);
}

void ViewGroup::draw_rounded_rect(cairo_t* cr, double x, double y, double w, double h,
                                  double tl, double tr, double br, double bl) {
    tl = std::max(0.0, tl);
    tr = std::max(0.0, tr);
    br = std::max(0.0, br);
    bl = std::max(0.0, bl);
    if (tl <= 0.0 && tr <= 0.0 && br <= 0.0 && bl <= 0.0) {
        cairo_rectangle(cr, x, y, w, h);
        return;
    }
    double max_r = std::min(w, h) / 2.0;
    tl = std::min(tl, max_r);
    tr = std::min(tr, max_r);
    br = std::min(br, max_r);
    bl = std::min(bl, max_r);

    double deg = M_PI / 180.0;
    cairo_new_sub_path(cr);
    if (tr > 0.0) {
        cairo_arc(cr, x + w - tr, y + tr, tr, -90 * deg, 0 * deg);
    } else {
        cairo_move_to(cr, x + w, y);
    }
    if (br > 0.0) {
        cairo_arc(cr, x + w - br, y + h - br, br, 0 * deg, 90 * deg);
    } else {
        cairo_line_to(cr, x + w, y + h);
    }
    if (bl > 0.0) {
        cairo_arc(cr, x + bl, y + h - bl, bl, 90 * deg, 180 * deg);
    } else {
        cairo_line_to(cr, x, y + h);
    }
    if (tl > 0.0) {
        cairo_arc(cr, x + tl, y + tl, tl, 180 * deg, 270 * deg);
    } else {
        cairo_line_to(cr, x, y);
    }
    cairo_close_path(cr);
}

void ViewGroup::draw_background(cairo_t* cr, const Rect& bounds) const {
    if (!m_has_custom_bg || m_background_color.a <= 0.0f) return;

    cairo_save(cr);
    if (m_has_per_corner_radii) {
        draw_rounded_rect(cr, bounds.x, bounds.y, bounds.width, bounds.height,
                          m_corner_radii.top_left, m_corner_radii.top_right,
                          m_corner_radii.bottom_right, m_corner_radii.bottom_left);
    } else {
        draw_rounded_rect(cr, bounds.x, bounds.y, bounds.width, bounds.height, m_corner_radius);
    }
    cairo_set_source_rgba(cr, m_background_color.r, m_background_color.g, m_background_color.b, m_background_color.a);
    cairo_fill(cr);
    cairo_restore(cr);
}

void ViewGroup::draw_stroke(cairo_t* cr, const Rect& bounds) const {
    if (m_stroke_width > 0 && m_stroke_color.a > 0.0f) {
        cairo_save(cr);
        double offset = m_stroke_width / 2.0;
        if (m_has_per_corner_radii) {
            draw_rounded_rect(cr, bounds.x + offset, bounds.y + offset,
                              bounds.width - m_stroke_width, bounds.height - m_stroke_width,
                              std::max(0.0, static_cast<double>(m_corner_radii.top_left) - offset),
                              std::max(0.0, static_cast<double>(m_corner_radii.top_right) - offset),
                              std::max(0.0, static_cast<double>(m_corner_radii.bottom_right) - offset),
                              std::max(0.0, static_cast<double>(m_corner_radii.bottom_left) - offset));
        } else {
            double r = std::max(0.0, static_cast<double>(m_corner_radius) - offset);
            draw_rounded_rect(cr, bounds.x + offset, bounds.y + offset,
                              bounds.width - m_stroke_width, bounds.height - m_stroke_width, r);
        }
        cairo_set_source_rgba(cr, m_stroke_color.r, m_stroke_color.g, m_stroke_color.b, m_stroke_color.a);
        cairo_set_line_width(cr, m_stroke_width);
        cairo_stroke(cr);
        cairo_restore(cr);
    }

    if (has_focus() && should_draw_focus_ring()) {
        const_cast<ViewGroup*>(this)->draw_focus_ring(cr, bounds);
    }
}

void ViewGroup::draw_focus_ring(cairo_t* cr, const Rect& bounds) {
    if (!should_draw_focus_ring() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto config = Config::get();
    double r = (m_focus_ring_radius >= 0) ? m_focus_ring_radius :
               ((m_corner_radius > 0) ? m_corner_radius : (config ? config->metrics.corner_radius : 8.0));
    draw_focus_ring_rect(cr, bounds, r);

    if (m_window) {
        m_window->notify_focus_ring_drawn();
    }
}

void ViewGroup::add_view(std::shared_ptr<View> child) {
    if (!child) return;
    child->set_parent(this);
    if (m_window) child->set_window(m_window);
    m_children.push_back(std::move(child));
}

void ViewGroup::add_view(std::shared_ptr<View> child, const LayoutParams& params) {
    if (!child) return;
    child->set_layout_params(params);
    add_view(std::move(child));
}

void ViewGroup::remove_view(std::shared_ptr<View> child) {
    if (!child) return;
    if (m_mouse_target == child) {
        m_mouse_target = nullptr;
    }
    if (m_touch_target == child) {
        m_touch_target = nullptr;
        m_active_touch_ids.clear();
    }
    if (m_window) {
        for (View* p = m_window->get_focused_view(); p; p = p->get_parent()) {
            if (p == child.get()) {
                m_window->clear_focus();
                break;
            }
        }
    }
    child->set_window(nullptr);
    child->set_parent(nullptr);
    m_child_entries.erase(
        std::remove_if(m_child_entries.begin(), m_child_entries.end(),
                       [&child](const ChildEntry& e) { return e.view == child; }),
        m_child_entries.end());
    auto it = std::remove(m_children.begin(), m_children.end(), child);
    if (it != m_children.end()) {
        m_children.erase(it, m_children.end());
    }
}

void ViewGroup::clear_views() {
    m_touch_target = nullptr;
    m_active_touch_ids.clear();
    m_mouse_target = nullptr;
    if (m_window) {
        for (View* p = m_window->get_focused_view(); p; p = p->get_parent()) {
            if (p != this && p->get_parent() == this) {
                m_window->clear_focus();
                break;
            }
        }
    }
    for (auto& c : m_children) {
        if (c) {
            c->set_window(nullptr);
            c->set_parent(nullptr);
        }
    }
    m_children.clear();
    m_child_entries.clear();
}

void ViewGroup::set_window(Window* win) {
    View::set_window(win);
    for (auto& child : m_children) {
        if (child) child->set_window(win);
    }
}

bool ViewGroup::on_mouse_move(int lx, int ly, const Rect& bounds) {
    if (!is_visible()) return false;
    bool handled = false;

    if (m_mouse_target) {
        Rect target_bounds = m_mouse_target_bounds;
        for (const auto& entry : m_child_entries) {
            if (entry.view == m_mouse_target) {
                target_bounds = entry.allocated_bounds;
                break;
            }
        }
        handled = m_mouse_target->on_mouse_move(lx, ly, target_bounds);
    } else {
        for (auto& entry : m_child_entries) {
            if (entry.view && entry.view->is_visible()) {
                if (entry.view->on_mouse_move(lx, ly, entry.allocated_bounds)) {
                    handled = true;
                }
            }
        }
    }
    return handled;
}

bool ViewGroup::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!is_visible()) return false;
    auto self = shared_from_this();

    if (!pressed && m_mouse_target) {
        Rect target_bounds = m_mouse_target_bounds;
        for (const auto& entry : m_child_entries) {
            if (entry.view == m_mouse_target) {
                target_bounds = entry.allocated_bounds;
                break;
            }
        }
        auto target = m_mouse_target;
        m_mouse_target = nullptr;
        bool handled = target->on_mouse_button(lx, ly, button, false, target_bounds);
        if (m_pressed) {
            m_pressed = false;
        }
        return handled;
    }

    if (pressed) {
        m_mouse_target = nullptr;
        // Traverse top-to-bottom on a safe snapshot copy
        auto entries_copy = m_child_entries;
        for (auto it = entries_copy.rbegin(); it != entries_copy.rend(); ++it) {
            auto child = it->view;
            Rect child_bounds = it->allocated_bounds;
            if (child && child->is_visible()) {
                if (!child_bounds.contains(Point(lx, ly))) {
                    continue;
                }
                if (child->on_mouse_button(lx, ly, button, true, child_bounds)) {
                    // Check if child is still a member of this ViewGroup after event dispatch
                    for (const auto& cur : m_child_entries) {
                        if (cur.view == child) {
                            m_mouse_target = child;
                            m_mouse_target_bounds = cur.allocated_bounds;
                            break;
                        }
                    }
                    return true;
                }
            }
        }
    } else {
        auto entries_copy = m_child_entries;
        for (auto it = entries_copy.rbegin(); it != entries_copy.rend(); ++it) {
            auto child = it->view;
            Rect child_bounds = it->allocated_bounds;
            if (child && child->is_visible()) {
                if (!child_bounds.contains(Point(lx, ly))) {
                    continue;
                }
                if (child->on_mouse_button(lx, ly, button, false, child_bounds)) {
                    return true;
                }
            }
        }
    }

    if (m_on_click && button == MouseButton::Left && bounds.contains(Point(lx, ly))) {
        if (pressed) {
            m_pressed = true;
            return true;
        } else if (m_pressed) {
            m_pressed = false;
            auto cb = m_on_click;
            cb();
            return true;
        }
    }

    if (button == MouseButton::Right && pressed && bounds.contains(Point(lx, ly))) {
        if (handle_context_click(lx, ly, bounds)) {
            return true;
        }
    }

    if (!pressed) {
        m_pressed = false;
    }

    return false;
}

bool ViewGroup::on_key(const KeyPressEvent& event) {
    if (!is_visible() || !is_enabled()) return false;
    auto self = shared_from_this();

    // If this ViewGroup itself has focus and a click listener, handle Space/Enter
    if (has_focus() && event.pressed &&
        (event.keysym == XKB_KEY_space || event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter)) {
        if (m_on_click) {
            auto cb = m_on_click;
            request_redraw();
            cb();
            return true;
        }
    }

    for (auto& child : m_children) {
        if (child && child->is_visible()) {
            if (child->on_key(event)) {
                return true;
            }
        }
    }
    return false;
}

bool ViewGroup::on_scroll(double delta, uint32_t axis_source) {
    if (!is_visible()) return false;

    bool pointer_hit = false;
    if (m_window && m_window->is_pointer_inside()) {
        Point pt(static_cast<int>(m_window->get_last_pointer_x()), static_cast<int>(m_window->get_last_pointer_y()));
        auto entries_copy = m_child_entries;
        for (auto it = entries_copy.rbegin(); it != entries_copy.rend(); ++it) {
            if (it->view && it->view->is_visible() && it->allocated_bounds.contains(pt)) {
                pointer_hit = true;
                if (it->view->on_scroll(delta, axis_source)) {
                    return true;
                }
            }
        }
    }

    if (!pointer_hit) {
        for (auto& child : m_children) {
            if (child && child->is_visible()) {
                if (child->on_scroll(delta, axis_source)) {
                    return true;
                }
            }
        }
    }
    return false;
}

bool ViewGroup::on_scroll_2d(double dx, double dy, uint32_t axis_source) {
    if (!is_visible()) return false;

    bool pointer_hit = false;
    if (m_window && m_window->is_pointer_inside()) {
        Point pt(static_cast<int>(m_window->get_last_pointer_x()), static_cast<int>(m_window->get_last_pointer_y()));
        auto entries_copy = m_child_entries;
        for (auto it = entries_copy.rbegin(); it != entries_copy.rend(); ++it) {
            if (it->view && it->view->is_visible() && it->allocated_bounds.contains(pt)) {
                pointer_hit = true;
                if (it->view->on_scroll_2d(dx, dy, axis_source)) {
                    return true;
                }
            }
        }
    }

    if (!pointer_hit) {
        for (auto& child : m_children) {
            if (child && child->is_visible()) {
                if (child->on_scroll_2d(dx, dy, axis_source)) {
                    return true;
                }
            }
        }
    }
    return false;
}

bool ViewGroup::on_scroll_stop(uint32_t axis_source) {
    if (!is_visible()) return false;

    bool handled = false;
    for (auto& child : m_children) {
        if (child && child->is_visible()) {
            if (child->on_scroll_stop(axis_source)) {
                handled = true;
            }
        }
    }
    return handled;
}

bool ViewGroup::on_pinch_begin(int lx, int ly, uint32_t fingers) {
    if (!is_visible()) return false;

    for (auto it = m_children.rbegin(); it != m_children.rend(); ++it) {
        auto& child = *it;
        if (child && child->is_visible() && child->contains_point(lx, ly)) {
            if (child->on_pinch_begin(lx, ly, fingers)) {
                return true;
            }
        }
    }
    return false;
}

bool ViewGroup::on_pinch_update(int lx, int ly, double scale, double dx, double dy) {
    if (!is_visible()) return false;

    for (auto it = m_children.rbegin(); it != m_children.rend(); ++it) {
        auto& child = *it;
        if (child && child->is_visible()) {
            if (child->on_pinch_update(lx, ly, scale, dx, dy)) {
                return true;
            }
        }
    }
    return false;
}

bool ViewGroup::on_pinch_end(bool cancelled) {
    if (!is_visible()) return false;

    bool handled = false;
    for (auto& child : m_children) {
        if (child && child->is_visible()) {
            if (child->on_pinch_end(cancelled)) {
                handled = true;
            }
        }
    }
    return handled;
}

bool ViewGroup::on_touch(const TouchEvent& event, const Rect& bounds) {
    if (!is_visible()) return false;
    auto self = shared_from_this();

    auto resolve_target_bounds = [&](const std::shared_ptr<View>& target) {
        for (const auto& entry : m_child_entries) {
            if (entry.view == target) {
                return entry.allocated_bounds;
            }
        }
        return m_touch_target_bounds;
    };

    if (event.phase == TouchPhase::Down) {
        if (m_touch_target && !m_active_touch_ids.empty()) {
            if (std::find(m_active_touch_ids.begin(), m_active_touch_ids.end(), event.id) == m_active_touch_ids.end()) {
                m_active_touch_ids.push_back(event.id);
            }
            return m_touch_target->on_touch(event, resolve_target_bounds(m_touch_target));
        }

        m_touch_target = nullptr;
        m_active_touch_ids.clear();
        auto entries_copy = m_child_entries;
        for (auto it = entries_copy.rbegin(); it != entries_copy.rend(); ++it) {
            auto child = it->view;
            Rect child_bounds = it->allocated_bounds;
            if (child && child->is_visible()) {
                if (!child_bounds.contains(Point(static_cast<int>(event.x), static_cast<int>(event.y)))) {
                    continue;
                }
                if (child->on_touch(event, child_bounds)) {
                    for (const auto& cur : m_child_entries) {
                        if (cur.view == child) {
                            m_touch_target = child;
                            m_touch_target_bounds = cur.allocated_bounds;
                            m_active_touch_ids.push_back(event.id);
                            break;
                        }
                    }
                    return true;
                }
            }
        }
        if (m_on_click && bounds.contains(Point(static_cast<int>(event.x), static_cast<int>(event.y)))) {
            return View::on_touch(event, bounds);
        }
        return false;
    }

    if (m_touch_target) {
        auto target = m_touch_target;
        Rect target_bounds = resolve_target_bounds(target);
        if (event.phase == TouchPhase::Up) {
            m_active_touch_ids.erase(
                std::remove(m_active_touch_ids.begin(), m_active_touch_ids.end(), event.id),
                m_active_touch_ids.end());
            if (m_active_touch_ids.empty()) {
                m_touch_target = nullptr;
            }
        } else if (event.phase == TouchPhase::Cancel) {
            m_active_touch_ids.clear();
            m_touch_target = nullptr;
        }

        return target->on_touch(event, target_bounds);
    }

    if (m_on_click) {
        return View::on_touch(event, bounds);
    }

    return false;
}

std::shared_ptr<View> ViewGroup::find_view_at(int lx, int ly, Rect* out_bounds) {
    if (!is_visible()) return nullptr;

    for (auto it = m_child_entries.rbegin(); it != m_child_entries.rend(); ++it) {
        if (it->view && it->view->is_visible() && it->allocated_bounds.contains(Point(lx, ly))) {
            Rect child_bounds = it->allocated_bounds;
            auto found = it->view->find_view_at(lx, ly, &child_bounds);
            if (found) {
                if (found->has_tooltip()) {
                    if (out_bounds) *out_bounds = child_bounds;
                    return found;
                }
                if (has_tooltip()) {
                    if (out_bounds) *out_bounds = (m_bounds.width > 0 && m_bounds.height > 0) ? m_bounds : it->allocated_bounds;
                    return shared_from_this();
                }
                if (out_bounds) *out_bounds = child_bounds;
                return found;
            }
        }
    }

    if (m_bounds.contains(Point(lx, ly))) {
        if (out_bounds) *out_bounds = m_bounds;
        return shared_from_this();
    }
    return nullptr;
}

void ViewGroup::collect_focusable_views(std::vector<View*>& out) {
    if (!is_visible() || !is_enabled()) return;
    for (const auto& child : m_children) {
        if (!child || !child->is_visible() || !child->is_enabled()) continue;
        if (child->is_focusable()) {
            out.push_back(child.get());
        }
        if (auto group = std::dynamic_pointer_cast<ViewGroup>(child)) {
            group->collect_focusable_views(out);
        }
    }
}

} // namespace miqu
