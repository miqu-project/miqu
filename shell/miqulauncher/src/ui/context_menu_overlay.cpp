#include "context_menu_overlay.hpp"
#include <miqutoolkit/core/config.hpp>
#include <miqutoolkit/view/image_view.hpp>
#include <pango/pangocairo.h>
#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>

namespace miqu {

namespace {
constexpr int kMenuMinWidth = 210;
constexpr int kMenuMaxWidth = 300;
constexpr int kMenuPad = 6;
constexpr int kHeaderHeight = 30;
constexpr int kRowHeight = 34;
constexpr int kSepHeight = 9;
constexpr int kIconSize = 16;
constexpr int kEdgeMargin = 12;

void draw_rounded_rect(cairo_t* cr, double x, double y, double w, double h, double r) {
    double rad = std::min({r, w / 2.0, h / 2.0});
    if (rad <= 0.0) {
        cairo_rectangle(cr, x, y, w, h);
        return;
    }
    constexpr double kDeg = 3.14159265358979323846 / 180.0;
    cairo_new_sub_path(cr);
    cairo_arc(cr, x + w - rad, y + rad, rad, -90 * kDeg, 0);
    cairo_arc(cr, x + w - rad, y + h - rad, rad, 0, 90 * kDeg);
    cairo_arc(cr, x + rad, y + h - rad, rad, 90 * kDeg, 180 * kDeg);
    cairo_arc(cr, x + rad, y + rad, rad, 180 * kDeg, 270 * kDeg);
    cairo_close_path(cr);
}
} // namespace

ContextMenuOverlay::ContextMenuOverlay() {
    set_visibility(Visibility::Gone);
}

void ContextMenuOverlay::open(std::string header_title,
                              std::vector<ContextAction> actions,
                              int anchor_x,
                              int anchor_y,
                              std::function<void(const ContextAction&)> on_select) {
    m_header_title = std::move(header_title);
    m_actions = std::move(actions);
    m_anchor_x = anchor_x;
    m_anchor_y = anchor_y;
    m_on_select = std::move(on_select);
    m_confirm_mode = false;
    m_selected_index = first_selectable_index();
    set_visibility(m_actions.empty() ? Visibility::Gone : Visibility::Visible);
    request_redraw();
}

void ContextMenuOverlay::dismiss() {
    m_actions.clear();
    m_confirm_mode = false;
    m_selected_index = -1;
    set_visibility(Visibility::Gone);
    request_redraw();
}

Size ContextMenuOverlay::measure_size() const {
    return Size(0, 0);
}

int ContextMenuOverlay::first_selectable_index() const {
    for (size_t i = 0; i < m_actions.size(); ++i) {
        if (!m_actions[i].is_separator) return static_cast<int>(i);
    }
    return -1;
}

void ContextMenuOverlay::move_selection(int delta) {
    if (m_actions.empty()) return;
    int count = static_cast<int>(m_actions.size());
    int cur = m_selected_index;
    if (cur < 0 || cur >= count) {
        m_selected_index = first_selectable_index();
        request_redraw();
        return;
    }

    for (int step = 0; step < count; ++step) {
        cur = (cur + delta + count) % count;
        if (!m_actions[cur].is_separator) {
            m_selected_index = cur;
            request_redraw();
            return;
        }
    }
}

void ContextMenuOverlay::trigger_index(int index) {
    if (index < 0 || index >= static_cast<int>(m_actions.size())) return;
    const auto act = m_actions[index];
    if (act.is_separator) return;

    if (act.requires_confirm && !m_confirm_mode) {
        m_confirm_mode = true;
        m_pending_confirm_action = act;
        m_pending_confirm_action.requires_confirm = false;

        m_header_title = act.confirm_prompt.empty() ? ("Confirm " + act.label + "?") : act.confirm_prompt;
        m_actions.clear();

        ContextAction confirm_btn = m_pending_confirm_action;
        confirm_btn.label = "Confirm " + act.label;
        confirm_btn.destructive = true;
        m_actions.push_back(std::move(confirm_btn));

        ContextAction cancel_btn;
        cancel_btn.label = "Cancel";
        cancel_btn.icon = "dialog-cancel";
        cancel_btn.keep_open = true;
        cancel_btn.callback = []() {};
        m_actions.push_back(std::move(cancel_btn));

        m_selected_index = 1; // Default to Cancel for safety
        request_redraw();
        return;
    }

    auto cb = m_on_select;
    dismiss();
    if (cb) {
        cb(act);
    }
}

Rect ContextMenuOverlay::compute_menu_rect(const Rect& bounds) const {
    int width = kMenuMinWidth;
    for (const auto& act : m_actions) {
        if (act.is_separator) continue;
        int approx = 56 + static_cast<int>(act.label.size()) * 8;
        width = std::max(width, approx);
    }
    if (!m_header_title.empty()) {
        int header_approx = 32 + static_cast<int>(m_header_title.size()) * 8;
        width = std::max(width, header_approx);
    }
    width = std::clamp(width, kMenuMinWidth, std::min(kMenuMaxWidth, std::max(kMenuMinWidth, bounds.width - kEdgeMargin * 2)));

    int height = kMenuPad * 2;
    if (!m_header_title.empty()) {
        height += kHeaderHeight + 1;
    }
    for (const auto& act : m_actions) {
        height += act.is_separator ? kSepHeight : kRowHeight;
    }

    int x = m_anchor_x;
    int y = m_anchor_y;

    if (x + width > bounds.x + bounds.width - kEdgeMargin) {
        x = std::max(bounds.x + kEdgeMargin, m_anchor_x - width);
    }
    if (x < bounds.x + kEdgeMargin) {
        x = bounds.x + kEdgeMargin;
    }
    if (y + height > bounds.y + bounds.height - kEdgeMargin) {
        y = std::max(bounds.y + kEdgeMargin, bounds.y + bounds.height - height - kEdgeMargin);
    }
    if (y < bounds.y + kEdgeMargin) {
        y = bounds.y + kEdgeMargin;
    }

    return Rect(x, y, width, height);
}

std::vector<ContextMenuOverlay::RowLayout> ContextMenuOverlay::compute_rows(const Rect& menu_rect) const {
    std::vector<RowLayout> rows;
    int cur_y = menu_rect.y + kMenuPad;
    if (!m_header_title.empty()) {
        cur_y += kHeaderHeight + 1;
    }

    for (size_t i = 0; i < m_actions.size(); ++i) {
        int h = m_actions[i].is_separator ? kSepHeight : kRowHeight;
        rows.push_back(RowLayout{
            static_cast<int>(i),
            Rect(menu_rect.x + kMenuPad, cur_y, menu_rect.width - kMenuPad * 2, h)
        });
        cur_y += h;
    }
    return rows;
}

void ContextMenuOverlay::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_open() || !cr || bounds.width <= 0 || bounds.height <= 0) return;

    auto config = Config::get();
    double radius = std::clamp(static_cast<double>(config->metrics.corner_radius), 8.0, 14.0);

    // Subtle dim over launcher content behind context menu
    cairo_save(cr);
    draw_rounded_rect(cr, bounds.x, bounds.y, bounds.width, bounds.height, config->metrics.corner_radius);
    cairo_set_source_rgba(cr, 0.0, 0.0, 0.0, 0.18);
    cairo_fill(cr);
    cairo_restore(cr);

    Rect menu_rect = compute_menu_rect(bounds);

    // Soft drop shadow
    cairo_save(cr);
    for (int i = 3; i >= 1; --i) {
        draw_rounded_rect(cr,
                          menu_rect.x - i,
                          menu_rect.y + i,
                          menu_rect.width + i * 2,
                          menu_rect.height + i * 2,
                          radius + i);
        cairo_set_source_rgba(cr, 0.0, 0.0, 0.0, 0.07);
        cairo_fill(cr);
    }
    cairo_restore(cr);

    // Menu card background & border
    cairo_save(cr);
    draw_rounded_rect(cr, menu_rect.x, menu_rect.y, menu_rect.width, menu_rect.height, radius);
    const auto& bg = config->colors.surface;
    cairo_set_source_rgba(cr, bg.r, bg.g, bg.b, std::max(0.96f, bg.a));
    cairo_fill_preserve(cr);
    const auto& ol = config->colors.outline;
    cairo_set_source_rgba(cr, ol.r, ol.g, ol.b, ol.a);
    cairo_set_line_width(cr, 1.0);
    cairo_stroke(cr);
    cairo_restore(cr);

    PangoFontDescription* desc = pango_font_description_new();
    pango_font_description_set_family(desc, config->metrics.font_family.c_str());
    pango_font_description_set_size(desc, static_cast<int>((config->metrics.font_size > 0 ? config->metrics.font_size : 11) * PANGO_SCALE));

    int cur_y = menu_rect.y + kMenuPad;
    if (!m_header_title.empty()) {
        PangoLayout* h_layout = pango_cairo_create_layout(cr);
        PangoFontDescription* h_desc = pango_font_description_copy(desc);
        pango_font_description_set_weight(h_desc, PANGO_WEIGHT_SEMIBOLD);
        pango_layout_set_font_description(h_layout, h_desc);
        pango_layout_set_text(h_layout, m_header_title.c_str(), -1);
        pango_layout_set_width(h_layout, (menu_rect.width - 24) * PANGO_SCALE);
        pango_layout_set_ellipsize(h_layout, PANGO_ELLIPSIZE_END);

        int tw = 0, th = 0;
        pango_layout_get_pixel_size(h_layout, &tw, &th);

        const auto& hdr_col = config->colors.on_surface_variant;
        cairo_set_source_rgba(cr, hdr_col.r, hdr_col.g, hdr_col.b, hdr_col.a);
        cairo_move_to(cr, menu_rect.x + 12, cur_y + (kHeaderHeight - th) / 2.0);
        pango_cairo_show_layout(cr, h_layout);

        g_object_unref(h_layout);
        pango_font_description_free(h_desc);

        cur_y += kHeaderHeight;
        cairo_set_source_rgba(cr, ol.r, ol.g, ol.b, 0.35);
        cairo_set_line_width(cr, 1.0);
        cairo_move_to(cr, menu_rect.x + 8, cur_y + 0.5);
        cairo_line_to(cr, menu_rect.x + menu_rect.width - 8, cur_y + 0.5);
        cairo_stroke(cr);
    }

    auto rows = compute_rows(menu_rect);
    double row_radius = std::max(4.0, radius - 4.0);
    Color danger_col = Color::rgba(0.92f, 0.34f, 0.34f, 1.0f);

    for (const auto& row : rows) {
        const auto& act = m_actions[row.index];
        if (act.is_separator) {
            double sep_y = row.rect.y + row.rect.height / 2.0;
            cairo_set_source_rgba(cr, ol.r, ol.g, ol.b, 0.35);
            cairo_set_line_width(cr, 1.0);
            cairo_move_to(cr, row.rect.x + 6, sep_y);
            cairo_line_to(cr, row.rect.x + row.rect.width - 6, sep_y);
            cairo_stroke(cr);
            continue;
        }

        bool is_sel = (row.index == m_selected_index);
        if (is_sel) {
            cairo_save(cr);
            draw_rounded_rect(cr, row.rect.x, row.rect.y, row.rect.width, row.rect.height, row_radius);
            if (act.destructive) {
                cairo_set_source_rgba(cr, danger_col.r, danger_col.g, danger_col.b, 0.16);
            } else {
                const auto& sv = config->colors.surface_variant;
                cairo_set_source_rgba(cr, sv.r, sv.g, sv.b, 0.85);
            }
            cairo_fill(cr);
            cairo_restore(cr);
        }

        int text_x = row.rect.x + 10;
        if (!act.icon.empty()) {
            std::string res_path = ImageView::resolve_icon_path(act.icon);
            std::string icon_src = !res_path.empty() ? res_path : act.icon;
            if (!icon_src.empty()) {
                ImageView img;
                img.set_image_resource(icon_src);
                img.set_target_size(kIconSize);
                int icon_y = row.rect.y + (row.rect.height - kIconSize) / 2;
                img.draw(cr, Rect(text_x, icon_y, kIconSize, kIconSize));
            }
            text_x += kIconSize + 10;
        }

        PangoLayout* layout = pango_cairo_create_layout(cr);
        pango_layout_set_font_description(layout, desc);
        pango_layout_set_text(layout, act.label.c_str(), -1);
        pango_layout_set_width(layout, (row.rect.x + row.rect.width - text_x - 8) * PANGO_SCALE);
        pango_layout_set_ellipsize(layout, PANGO_ELLIPSIZE_END);

        int tw = 0, th = 0;
        pango_layout_get_pixel_size(layout, &tw, &th);

        const Color& fg = act.destructive ? danger_col : config->colors.on_surface;
        cairo_set_source_rgba(cr, fg.r, fg.g, fg.b, fg.a);
        cairo_move_to(cr, text_x, row.rect.y + (row.rect.height - th) / 2.0);
        pango_cairo_show_layout(cr, layout);
        g_object_unref(layout);
    }

    pango_font_description_free(desc);
}

bool ContextMenuOverlay::on_mouse_move(int lx, int ly, const Rect& bounds) {
    if (!is_open()) return false;
    Rect menu_rect = compute_menu_rect(bounds);
    auto rows = compute_rows(menu_rect);

    int new_sel = -1;
    for (const auto& row : rows) {
        if (!m_actions[row.index].is_separator && row.rect.contains(lx, ly)) {
            new_sel = row.index;
            break;
        }
    }

    if (new_sel != -1 && new_sel != m_selected_index) {
        m_selected_index = new_sel;
        request_redraw();
    }
    return true;
}

bool ContextMenuOverlay::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!is_open()) return false;
    if (!pressed) return true;

    Rect menu_rect = compute_menu_rect(bounds);
    if (!menu_rect.contains(lx, ly)) {
        dismiss();
        return true;
    }

    if (button == MouseButton::Left) {
        auto rows = compute_rows(menu_rect);
        for (const auto& row : rows) {
            if (!m_actions[row.index].is_separator && row.rect.contains(lx, ly)) {
                trigger_index(row.index);
                return true;
            }
        }
    }
    return true;
}

bool ContextMenuOverlay::on_key(const KeyPressEvent& event) {
    if (!is_open() || !event.pressed) return false;

    if (event.keysym == XKB_KEY_Escape) {
        dismiss();
        return true;
    }
    if (event.keysym == XKB_KEY_Down || event.keysym == XKB_KEY_KP_Down ||
        event.keysym == XKB_KEY_j || event.keysym == XKB_KEY_J ||
        (event.has_ctrl() && (event.keysym == XKB_KEY_n || event.keysym == XKB_KEY_N))) {
        move_selection(1);
        return true;
    }
    if (event.keysym == XKB_KEY_Up || event.keysym == XKB_KEY_KP_Up ||
        event.keysym == XKB_KEY_k || event.keysym == XKB_KEY_K ||
        (event.has_ctrl() && (event.keysym == XKB_KEY_p || event.keysym == XKB_KEY_P))) {
        move_selection(-1);
        return true;
    }
    if (event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter || event.keysym == XKB_KEY_space) {
        trigger_index(m_selected_index);
        return true;
    }
    return true;
}

bool ContextMenuOverlay::on_scroll(double, uint32_t) {
    return is_open();
}

} // namespace miqu
