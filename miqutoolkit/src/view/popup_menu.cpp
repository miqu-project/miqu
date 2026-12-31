#include "miqutoolkit/view/popup_menu.hpp"
#include "miqutoolkit/view/card_view.hpp"
#include "miqutoolkit/view/image_view.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/window.hpp"
#include "miqutoolkit/core/app_engine.hpp"
#include <pango/pangocairo.h>
#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>
#include <cmath>
#include <mutex>
#include <poll.h>
#include <unordered_map>

namespace miqu {

namespace {

using PangoLayoutPtr = std::unique_ptr<PangoLayout, decltype(&g_object_unref)>;
using PangoFontDescPtr = std::unique_ptr<PangoFontDescription, decltype(&pango_font_description_free)>;

Color get_danger_color() {
    auto cfg = Config::get();
    return cfg ? cfg->colors.error : Color(0.85f, 0.19f, 0.15f, 1.0f);
}
#define DANGER_COLOR get_danger_color()
constexpr int SEPARATOR_HEIGHT = 9;
constexpr int SECTION_HEADER_HEIGHT = 24;

bool detect_monochrome_menu_icon(const std::string& cache_key, ImageView& img, int size) {
    if (cache_key.find("symbolic") != std::string::npos) {
        return true;
    }
    static std::mutex s_mutex;
    static std::unordered_map<std::string, bool> s_cache;
    {
        std::lock_guard<std::mutex> lock(s_mutex);
        auto it = s_cache.find(cache_key);
        if (it != s_cache.end()) {
            return it->second;
        }
    }

    cairo_surface_t* surf = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, size, size);
    cairo_t* test_cr = cairo_create(surf);
    img.draw(test_cr, Rect(0, 0, size, size));
    cairo_destroy(test_cr);
    cairo_surface_flush(surf);

    const unsigned char* data = cairo_image_surface_get_data(surf);
    int stride = cairo_image_surface_get_stride(surf);
    int visible = 0;
    int max_chroma = 0;
    int min_r = 255, max_r = 0;
    int min_g = 255, max_g = 0;
    int min_b = 255, max_b = 0;

    for (int y = 0; y < size; ++y) {
        const uint32_t* row = reinterpret_cast<const uint32_t*>(data + y * stride);
        for (int x = 0; x < size; ++x) {
            uint32_t px = row[x];
            int a = (px >> 24) & 0xFF;
            if (a < 24) continue;
            int r = std::min(255, static_cast<int>(((px >> 16) & 0xFF) * 255 / a));
            int g = std::min(255, static_cast<int>(((px >> 8) & 0xFF) * 255 / a));
            int b = std::min(255, static_cast<int>((px & 0xFF) * 255 / a));
            ++visible;
            max_chroma = std::max(max_chroma, std::max({r, g, b}) - std::min({r, g, b}));
            min_r = std::min(min_r, r); max_r = std::max(max_r, r);
            min_g = std::min(min_g, g); max_g = std::max(max_g, g);
            min_b = std::min(min_b, b); max_b = std::max(max_b, b);
        }
    }
    cairo_surface_destroy(surf);

    bool is_mono = (visible == 0) ||
                   (max_chroma <= 28 && (max_r - min_r) <= 40 && (max_g - min_g) <= 40 && (max_b - min_b) <= 40);
    {
        std::lock_guard<std::mutex> lock(s_mutex);
        s_cache[cache_key] = is_mono;
    }
    return is_mono;
}

/**
 * @brief Internal view rendering the menu list, keyboard navigation,
 * hover pills, icons, titles, shortcuts, and checkmark indicators.
 */
class PopupMenuView : public View {
public:
    int get_hovered_index() const { return m_hovered_index; }

    PopupMenuView(std::weak_ptr<PopupMenu> menu,
                  int item_height,
                  int max_visible_items)
        : m_menu(std::move(menu)),
          m_item_height(item_height),
          m_max_visible_items(max_visible_items) {
        set_layout_params(LayoutParams(
            static_cast<int>(LayoutDimension::MatchParent),
            static_cast<int>(LayoutDimension::MatchParent)
        ));

        // Initial hover on the selected item if valid, or first actionable item
        if (auto menu_sp = m_menu.lock()) {
            int sel = menu_sp->get_selected_index();
            if (sel >= 0 && sel < static_cast<int>(menu_sp->get_items().size()) &&
                menu_sp->get_items()[sel].is_actionable()) {
                m_hovered_index = sel;
            } else {
                m_hovered_index = find_next_actionable(-1, 1);
            }
        }
        ensure_visible(m_hovered_index);
    }

    int get_row_height(const MenuItem& item) const {
        if (item.get_type() == MenuItemType::Separator) return SEPARATOR_HEIGHT;
        if (item.get_type() == MenuItemType::SectionHeader) return SECTION_HEADER_HEIGHT;
        return m_item_height;
    }

    int get_total_content_height() const {
        auto menu_sp = m_menu.lock();
        if (!menu_sp) return 0;
        int total = 8; // top and bottom margin
        for (const auto& item : menu_sp->get_items()) {
            total += get_row_height(item);
        }
        return total;
    }

    Size measure_size() const override {
        return measure_size(-1);
    }

    Size measure_size(int) const override {
        auto menu_sp = m_menu.lock();
        if (!menu_sp) return Size(160, 40);

        auto config = Config::get();
        int font_size = config->metrics.font_size > 0 ? config->metrics.font_size : 11;
        int max_w = menu_sp->get_min_width();

        int max_title_chars = 0;
        int max_shortcut_chars = 0;
        bool any_icon = false;
        bool any_check = false;
        bool any_submenu = false;

        for (const auto& item : menu_sp->get_items()) {
            max_title_chars = std::max(max_title_chars, static_cast<int>(item.get_title().size()));
            if (!item.get_shortcut().empty()) {
                max_shortcut_chars = std::max(max_shortcut_chars, static_cast<int>(item.get_shortcut().size()));
            }
            if (!item.get_icon().empty()) any_icon = true;
            if (item.get_type() == MenuItemType::Checkable || item.get_type() == MenuItemType::Radio || item.is_checked()) {
                any_check = true;
            }
            if (item.get_type() == MenuItemType::Submenu) {
                any_submenu = true;
            }
        }

        int approx_title_w = max_title_chars * (font_size * 0.7);
        int approx_shortcut_w = max_shortcut_chars > 0 ? (max_shortcut_chars * (font_size * 0.65) + 16) : 0;
        int icon_col_w = any_icon ? 28 : 0;
        int check_col_w = any_check ? 24 : 0;
        int sub_col_w = any_submenu ? 18 : 0;
        int pad_w = 32;

        int calculated_w = icon_col_w + approx_title_w + approx_shortcut_w + check_col_w + sub_col_w + pad_w;
        max_w = std::max(max_w, calculated_w);

        // Height calculation using actual row heights (separators and section headers are shorter)
        int total_content_h = get_total_content_height();
        int max_visible_h = (m_max_visible_items * m_item_height) + 8;
        int approx_h = std::min(total_content_h, max_visible_h);

        return Size(max_w, approx_h);
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        auto menu_sp = m_menu.lock();
        if (!cr || !menu_sp || bounds.width <= 0 || bounds.height <= 0) return;

        auto config = Config::get();
        cairo_save(cr);

        std::string font_family = !config->metrics.font_family.empty() ? config->metrics.font_family : "Sans";
        int font_size = config->metrics.font_size > 0 ? config->metrics.font_size : 11;

        const auto& items = menu_sp->get_items();
        int total_items = static_cast<int>(items.size());
        int curr_y = bounds.y + 4;

        bool any_icon = false;
        for (const auto& it : items) {
            if (!it.get_icon().empty()) { any_icon = true; break; }
        }

        for (int i = 0; i < total_items; ++i) {
            const auto& item = items[i];
            int row_h = get_row_height(item);
            int item_draw_y = curr_y - m_scroll_offset;
            curr_y += row_h;

            // Cull off-screen rows
            if (item_draw_y + row_h < bounds.y || item_draw_y > bounds.y + bounds.height) {
                continue;
            }

            Rect item_rect(bounds.x + 4, item_draw_y, bounds.width - 8, row_h);

            if (item.get_type() == MenuItemType::Separator) {
                draw_separator(cr, item_rect, config);
            } else if (item.get_type() == MenuItemType::SectionHeader) {
                draw_section_header(cr, item_rect, item, font_family, font_size, config);
            } else {
                draw_menu_action(cr, item_rect, item, i, font_family, font_size, config, menu_sp, any_icon);
            }
        }

        cairo_restore(cr);
    }

    bool on_mouse_move(int lx, int ly, const Rect& bounds) override {
        auto menu_sp = m_menu.lock();
        if (!menu_sp) return false;
        bool inside = bounds.contains(lx, ly);
        int idx = hit_test_item(lx, ly, bounds);
        if (idx >= 0 && idx < static_cast<int>(menu_sp->get_items().size())) {
            if (!menu_sp->get_items()[idx].is_actionable()) {
                idx = -1;
            }
        }

        bool changed = (idx != m_hovered_index);
        if (changed) {
            m_hovered_index = idx;
            if (inside && idx >= 0) {
                const auto& item = menu_sp->get_items()[idx];
                if (item.get_type() == MenuItemType::Submenu && item.is_enabled()) {
                    menu_sp->schedule_submenu_for(idx, compute_item_rect(idx, bounds));
                } else {
                    menu_sp->cancel_pending_submenu();
                    menu_sp->close_active_submenu();
                }
            } else if (inside) {
                menu_sp->cancel_pending_submenu();
                menu_sp->close_active_submenu();
            } else {
                menu_sp->cancel_pending_submenu();
            }
            if (menu_sp->is_showing()) {
                request_redraw();
            }
        }
        return changed;
    }

    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override {
        if (button != MouseButton::Left || !pressed) return false;
        auto menu_sp = m_menu.lock();
        if (!menu_sp) return false;
        menu_sp->cancel_pending_submenu();

        int idx = hit_test_item(lx, ly, bounds);
        if (idx >= 0 && idx < static_cast<int>(menu_sp->get_items().size())) {
            const auto& item = menu_sp->get_items()[idx];
            if (item.get_type() == MenuItemType::Submenu && item.is_enabled()) {
                menu_sp->open_submenu_for(idx, compute_item_rect(idx, bounds));
                return true;
            }
            if (item.is_actionable()) {
                menu_sp->handle_item_triggered(idx);
                return true;
            }
        }
        return false;
    }

    bool on_scroll(double delta, uint32_t axis_source = 0) override {
        int content_h = get_total_content_height() - 8;
        int visible_h = m_max_visible_items * m_item_height;
        int max_scroll = std::max(0, content_h - visible_h);
        if (max_scroll <= 0) return false;

        // For touchpad (finger), delta is in surface pixels — a small divisor
        // avoids overshooting individual menu items. For wheel, one notch (~10px
        // raw) × item_height gives a natural one-item-per-click feel.
        int scroll_step = (axis_source == WL_POINTER_AXIS_SOURCE_FINGER)
                          ? 1 : m_item_height;
        int new_offset = m_scroll_offset + static_cast<int>(delta * scroll_step);
        new_offset = std::clamp(new_offset, 0, max_scroll);

        if (new_offset != m_scroll_offset) {
            m_scroll_offset = new_offset;
            request_redraw();
            return true;
        }
        return false;
    }

    bool on_key(const KeyPressEvent& event) override {
        if (!event.pressed) return false;
        auto menu_sp = m_menu.lock();
        if (!menu_sp || menu_sp->get_items().empty()) return false;

        if (event.keysym == XKB_KEY_Up) {
            int next = find_next_actionable(m_hovered_index, -1);
            if (next >= 0) {
                m_hovered_index = next;
                ensure_visible(m_hovered_index);
                request_redraw();
                return true;
            }
        } else if (event.keysym == XKB_KEY_Down) {
            int next = find_next_actionable(m_hovered_index, 1);
            if (next >= 0) {
                m_hovered_index = next;
                ensure_visible(m_hovered_index);
                request_redraw();
                return true;
            }
        } else if (event.keysym == XKB_KEY_Home) {
            int next = find_next_actionable(-1, 1);
            if (next >= 0) {
                m_hovered_index = next;
                ensure_visible(m_hovered_index);
                request_redraw();
                return true;
            }
        } else if (event.keysym == XKB_KEY_End) {
            int next = find_next_actionable(static_cast<int>(menu_sp->get_items().size()), -1);
            if (next >= 0) {
                m_hovered_index = next;
                ensure_visible(m_hovered_index);
                request_redraw();
                return true;
            }
        } else if (event.keysym == XKB_KEY_Right) {
            if (m_hovered_index >= 0 && m_hovered_index < static_cast<int>(menu_sp->get_items().size())) {
                const auto& item = menu_sp->get_items()[m_hovered_index];
                if (item.get_type() == MenuItemType::Submenu && item.is_enabled()) {
                    menu_sp->open_submenu_for(m_hovered_index, compute_item_rect(m_hovered_index, get_bounds()));
                    return true;
                }
            }
        } else if (event.keysym == XKB_KEY_Left) {
            if (menu_sp->has_parent_menu()) {
                menu_sp->dismiss();
                return true;
            }
        } else if (event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
            if (m_hovered_index >= 0 && m_hovered_index < static_cast<int>(menu_sp->get_items().size())) {
                const auto& item = menu_sp->get_items()[m_hovered_index];
                if (item.get_type() == MenuItemType::Submenu && item.is_enabled()) {
                    menu_sp->open_submenu_for(m_hovered_index, compute_item_rect(m_hovered_index, get_bounds()));
                    return true;
                }
                if (item.is_actionable()) {
                    menu_sp->handle_item_triggered(m_hovered_index);
                    return true;
                }
            }
        } else if (event.keysym == XKB_KEY_Escape) {
            menu_sp->dismiss();
            return true;
        }

        return false;
    }

private:
    void draw_separator(cairo_t* cr, const Rect& rect, const std::shared_ptr<Config>& config) const {
        double line_y = rect.y + rect.height / 2.0;
        cairo_set_source_rgba(cr, config->colors.outline_variant.r,
                                  config->colors.outline_variant.g,
                                  config->colors.outline_variant.b,
                                  0.45f);
        cairo_set_line_width(cr, 1.0);
        cairo_move_to(cr, rect.x + 8, line_y);
        cairo_line_to(cr, rect.x + rect.width - 8, line_y);
        cairo_stroke(cr);
    }

    void draw_section_header(cairo_t* cr, const Rect& rect, const MenuItem& item,
                             const std::string& font_family, int font_size,
                             const std::shared_ptr<Config>& config) const {
        PangoLayoutPtr layout(pango_cairo_create_layout(cr), g_object_unref);
        pango_layout_set_text(layout.get(), item.get_title().c_str(), -1);

        int header_font_size = std::max(9, font_size - 1);
        std::string desc_str = font_family + " Bold " + std::to_string(header_font_size);
        PangoFontDescPtr desc(pango_font_description_from_string(desc_str.c_str()), pango_font_description_free);
        pango_layout_set_font_description(layout.get(), desc.get());

        int tw = 0, th = 0;
        pango_layout_get_pixel_size(layout.get(), &tw, &th);

        int text_x = rect.x + 12;
        int text_y = rect.y + (rect.height - th) / 2;

        cairo_move_to(cr, text_x, text_y);
        cairo_set_source_rgba(cr, config->colors.on_surface_variant.r,
                                  config->colors.on_surface_variant.g,
                                  config->colors.on_surface_variant.b,
                                  0.75f);
        pango_cairo_show_layout(cr, layout.get());
    }

    void draw_menu_action(cairo_t* cr, const Rect& rect, const MenuItem& item,
                          int index, const std::string& font_family, int font_size,
                          const std::shared_ptr<Config>& config,
                          const std::shared_ptr<PopupMenu>& menu,
                          bool any_icon) const {
        bool is_hovered = (index == m_hovered_index) || (index == menu->get_active_submenu_index());
        bool is_selected = (index == menu->get_selected_index()) || item.is_checked();
        bool is_destructive = (item.get_type() == MenuItemType::DestructiveAction);
        bool is_enabled = item.is_enabled();

        // 1. Pill Background
        if (is_hovered && is_enabled) {
            CardView::draw_rounded_rect(cr, rect.x, rect.y, rect.width, rect.height, 6);
            if (is_destructive) {
                cairo_set_source_rgba(cr, DANGER_COLOR.r,
                                          DANGER_COLOR.g,
                                          DANGER_COLOR.b,
                                          0.18f);
            } else {
                cairo_set_source_rgba(cr, config->colors.surface_variant.r,
                                          config->colors.surface_variant.g,
                                          config->colors.surface_variant.b,
                                          0.80f);
            }
            cairo_fill(cr);
        } else if (is_selected && is_enabled && item.get_type() != MenuItemType::Checkable) {
            CardView::draw_rounded_rect(cr, rect.x, rect.y, rect.width, rect.height, 6);
            cairo_set_source_rgba(cr, config->colors.primary.r,
                                      config->colors.primary.g,
                                      config->colors.primary.b,
                                      0.16f);
            cairo_fill(cr);
        }

        // Color selection
        Color text_col = config->colors.on_surface;
        if (!is_enabled) {
            text_col = config->colors.on_surface.with_alpha(0.38f);
        } else if (is_destructive) {
            text_col = DANGER_COLOR;
        } else if (is_selected) {
            text_col = config->colors.primary;
        }

        int curr_x = rect.x + 12;

        // 2. Icon (if present or column alignment)
        if (!item.get_icon().empty()) {
            std::string res_path = ImageView::resolve_icon_path(item.get_icon());
            bool is_img_icon = !res_path.empty() || item.get_icon().starts_with('/') ||
                               item.get_icon().ends_with(".png") || item.get_icon().ends_with(".svg");

            if (is_img_icon) {
                int icon_sz = 16;
                int icon_y = rect.y + (rect.height - icon_sz) / 2;
                std::string resolved_source = !res_path.empty() ? res_path : item.get_icon();

                ImageView temp_img(resolved_source);
                temp_img.set_target_size(icon_sz);
                bool is_mono = detect_monochrome_menu_icon(resolved_source, temp_img, icon_sz);

                if (is_mono) {
                    cairo_save(cr);
                    cairo_push_group(cr);
                    temp_img.draw(cr, Rect(curr_x, icon_y, icon_sz, icon_sz));
                    cairo_pattern_t* icon_pattern = cairo_pop_group(cr);

                    cairo_set_source_rgba(cr, text_col.r, text_col.g, text_col.b, text_col.a);
                    cairo_mask(cr, icon_pattern);
                    cairo_pattern_destroy(icon_pattern);
                    cairo_restore(cr);
                } else if (!is_enabled) {
                    cairo_save(cr);
                    cairo_push_group(cr);
                    temp_img.draw(cr, Rect(curr_x, icon_y, icon_sz, icon_sz));
                    cairo_pop_group_to_source(cr);
                    cairo_paint_with_alpha(cr, 0.38);
                    cairo_restore(cr);
                } else {
                    temp_img.draw(cr, Rect(curr_x, icon_y, icon_sz, icon_sz));
                }
                curr_x += 24;
            } else if (item.get_icon().size() <= 8) {
                // Short emoji or single glyph symbol
                PangoLayoutPtr icon_layout(pango_cairo_create_layout(cr), g_object_unref);
                pango_layout_set_text(icon_layout.get(), item.get_icon().c_str(), -1);

                std::string icon_desc = font_family + " " + std::to_string(font_size);
                PangoFontDescPtr idesc(pango_font_description_from_string(icon_desc.c_str()), pango_font_description_free);
                pango_layout_set_font_description(icon_layout.get(), idesc.get());

                int iw = 0, ih = 0;
                pango_layout_get_pixel_size(icon_layout.get(), &iw, &ih);
                int icon_x = curr_x + std::max(0, (16 - iw) / 2);
                int icon_y = rect.y + (rect.height - ih) / 2;

                cairo_move_to(cr, icon_x, icon_y);
                cairo_set_source_rgba(cr, text_col.r, text_col.g, text_col.b, text_col.a);
                pango_cairo_show_layout(cr, icon_layout.get());
                curr_x += 24;
            }
        } else if (any_icon && item.get_type() != MenuItemType::Checkable && item.get_type() != MenuItemType::Radio) {
            curr_x += 24;
        }

        // 3. Indicator for checkable/radio items
        if (item.get_type() == MenuItemType::Checkable) {
            int chk_sz = 14;
            int chk_y = rect.y + (rect.height - chk_sz) / 2;
            CardView::draw_rounded_rect(cr, curr_x, chk_y, chk_sz, chk_sz, 3);
            if (item.is_checked()) {
                cairo_set_source_rgba(cr, config->colors.primary.r,
                                          config->colors.primary.g,
                                          config->colors.primary.b,
                                          config->colors.primary.a);
                cairo_fill(cr);

                // Small check symbol
                cairo_set_source_rgba(cr, config->colors.on_primary.r,
                                          config->colors.on_primary.g,
                                          config->colors.on_primary.b,
                                          1.0f);
                cairo_set_line_width(cr, 1.8);
                cairo_move_to(cr, curr_x + 3, chk_y + 7);
                cairo_line_to(cr, curr_x + 6, chk_y + 10);
                cairo_line_to(cr, curr_x + 11, chk_y + 4);
                cairo_stroke(cr);
            } else {
                cairo_set_source_rgba(cr, config->colors.outline.r,
                                          config->colors.outline.g,
                                          config->colors.outline.b,
                                          0.60f);
                cairo_set_line_width(cr, 1.2);
                cairo_stroke(cr);
            }
            curr_x += chk_sz + 8;
        } else if (item.get_type() == MenuItemType::Radio) {
            int rad_sz = 14;
            double center_x = curr_x + rad_sz / 2.0;
            double center_y = rect.y + rect.height / 2.0;
            double radius = rad_sz / 2.0;

            cairo_new_sub_path(cr);
            cairo_arc(cr, center_x, center_y, radius, 0, 2 * M_PI);
            if (item.is_checked()) {
                cairo_set_source_rgba(cr, config->colors.primary.r,
                                          config->colors.primary.g,
                                          config->colors.primary.b,
                                          config->colors.primary.a);
                cairo_set_line_width(cr, 1.8);
                cairo_stroke(cr);

                cairo_new_sub_path(cr);
                cairo_arc(cr, center_x, center_y, radius * 0.5, 0, 2 * M_PI);
                cairo_set_source_rgba(cr, config->colors.primary.r,
                                          config->colors.primary.g,
                                          config->colors.primary.b,
                                          config->colors.primary.a);
                cairo_fill(cr);
            } else {
                cairo_set_source_rgba(cr, config->colors.outline.r,
                                          config->colors.outline.g,
                                          config->colors.outline.b,
                                          0.60f);
                cairo_set_line_width(cr, 1.2);
                cairo_stroke(cr);
            }
            curr_x += rad_sz + 8;
        }

        int right_x = rect.x + rect.width - 12;

        // 4. Submenu Chevron OR Shortcut Text (Right-aligned)
        if (item.get_type() == MenuItemType::Submenu) {
            double cx = right_x - 4.0;
            double cy = rect.y + rect.height / 2.0;
            cairo_save(cr);
            cairo_set_source_rgba(cr, text_col.r, text_col.g, text_col.b, text_col.a * 0.85f);
            cairo_set_line_width(cr, 1.5);
            cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
            cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);
            cairo_move_to(cr, cx - 3.5, cy - 4.0);
            cairo_line_to(cr, cx + 1.0, cy);
            cairo_line_to(cr, cx - 3.5, cy + 4.0);
            cairo_stroke(cr);
            cairo_restore(cr);
            right_x -= 16;
        } else if (!item.get_shortcut().empty()) {
            PangoLayoutPtr sc_layout(pango_cairo_create_layout(cr), g_object_unref);
            pango_layout_set_text(sc_layout.get(), item.get_shortcut().c_str(), -1);

            int sc_font_size = std::max(9, font_size - 1);
            std::string sc_desc_str = font_family + " " + std::to_string(sc_font_size);
            PangoFontDescPtr sc_desc(pango_font_description_from_string(sc_desc_str.c_str()), pango_font_description_free);
            pango_layout_set_font_description(sc_layout.get(), sc_desc.get());

            int sw = 0, sh = 0;
            pango_layout_get_pixel_size(sc_layout.get(), &sw, &sh);
            right_x -= sw;
            int sc_y = rect.y + (rect.height - sh) / 2;

            Color sc_col = is_enabled ? config->colors.on_surface_variant.with_alpha(0.70f)
                                      : config->colors.on_surface.with_alpha(0.30f);
            cairo_move_to(cr, right_x, sc_y);
            cairo_set_source_rgba(cr, sc_col.r, sc_col.g, sc_col.b, sc_col.a);
            pango_cairo_show_layout(cr, sc_layout.get());
            right_x -= 12;
        }

        // 5. Title Text (Ellipsized between curr_x and right_x)
        int avail_title_w = std::max(20, right_x - curr_x);
        PangoLayoutPtr title_layout(pango_cairo_create_layout(cr), g_object_unref);
        pango_layout_set_text(title_layout.get(), item.get_title().c_str(), -1);

        std::string title_desc = font_family + " " + std::to_string(font_size);
        if (is_selected && item.get_type() != MenuItemType::Checkable) title_desc += " Bold";
        PangoFontDescPtr tdesc(pango_font_description_from_string(title_desc.c_str()), pango_font_description_free);
        pango_layout_set_font_description(title_layout.get(), tdesc.get());

        pango_layout_set_width(title_layout.get(), avail_title_w * PANGO_SCALE);
        pango_layout_set_ellipsize(title_layout.get(), PANGO_ELLIPSIZE_END);

        int tw = 0, th = 0;
        pango_layout_get_pixel_size(title_layout.get(), &tw, &th);
        int title_y = rect.y + (rect.height - th) / 2;

        cairo_move_to(cr, curr_x, title_y);
        cairo_set_source_rgba(cr, text_col.r, text_col.g, text_col.b, text_col.a);
        pango_cairo_show_layout(cr, title_layout.get());
    }

    Rect compute_item_rect(int index, const Rect& bounds) const {
        auto menu_sp = m_menu.lock();
        if (!menu_sp || index < 0 || index >= static_cast<int>(menu_sp->get_items().size())) {
            return bounds;
        }
        int curr_y = bounds.y + 4;
        const auto& items = menu_sp->get_items();
        for (int i = 0; i < index; ++i) {
            curr_y += get_row_height(items[i]);
        }
        int row_h = get_row_height(items[index]);
        return Rect(bounds.x, curr_y - m_scroll_offset, bounds.width, row_h);
    }

    int hit_test_item(int lx, int ly, const Rect& bounds) const {
        auto menu_sp = m_menu.lock();
        if (!menu_sp) return -1;
        if (lx < bounds.x || lx >= bounds.x + bounds.width ||
            ly < bounds.y || ly >= bounds.y + bounds.height) {
            return -1;
        }
        int rel_y = ly - (bounds.y + 4) + m_scroll_offset;
        if (rel_y < 0) return -1;

        int curr_y = 0;
        const auto& items = menu_sp->get_items();
        for (size_t i = 0; i < items.size(); ++i) {
            int h = get_row_height(items[i]);
            if (rel_y >= curr_y && rel_y < curr_y + h) {
                return static_cast<int>(i);
            }
            curr_y += h;
        }
        return -1;
    }

    int find_next_actionable(int from_idx, int direction) const {
        auto menu_sp = m_menu.lock();
        if (!menu_sp || menu_sp->get_items().empty()) return -1;
        int count = static_cast<int>(menu_sp->get_items().size());
        int curr = from_idx + direction;

        for (int step = 0; step < count; ++step) {
            if (curr < 0) curr = count - 1;
            else if (curr >= count) curr = 0;

            if (menu_sp->get_items()[curr].is_actionable()) {
                return curr;
            }
            curr += direction;
        }
        return -1;
    }

    void ensure_visible(int index) {
        auto menu_sp = m_menu.lock();
        if (!menu_sp || index < 0 || index >= static_cast<int>(menu_sp->get_items().size())) return;

        int item_top = 0;
        const auto& items = menu_sp->get_items();
        for (int i = 0; i < index; ++i) {
            item_top += get_row_height(items[i]);
        }
        int item_bottom = item_top + get_row_height(items[index]);
        int visible_h = m_max_visible_items * m_item_height;

        if (item_top < m_scroll_offset) {
            m_scroll_offset = item_top;
        } else if (item_bottom > m_scroll_offset + visible_h) {
            m_scroll_offset = item_bottom - visible_h;
        }
    }

    std::weak_ptr<PopupMenu> m_menu;
    int m_hovered_index = -1;
    int m_scroll_offset = 0;
    int m_item_height = 36;
    int m_max_visible_items = 8;
};

} // anonymous namespace

// =============================================================================
// MenuItem Implementation
// =============================================================================

MenuItem::MenuItem(std::string title, std::function<void()> on_click)
    : m_type(MenuItemType::Action), m_title(std::move(title)), m_on_click(std::move(on_click)) {}

MenuItem::MenuItem(std::string title, std::string icon, std::function<void()> on_click)
    : m_type(MenuItemType::Action), m_title(std::move(title)), m_icon(std::move(icon)), m_on_click(std::move(on_click)) {}

MenuItem::MenuItem(std::string title, std::string icon, std::string shortcut, std::function<void()> on_click)
    : m_type(MenuItemType::Action), m_title(std::move(title)), m_icon(std::move(icon)), m_shortcut(std::move(shortcut)), m_on_click(std::move(on_click)) {}

void MenuItem::trigger() {
    if (!m_enabled) return;

    if (m_type == MenuItemType::Checkable) {
        m_checked = (m_group_id > 0) ? true : !m_checked;
        if (m_on_toggled) m_on_toggled(m_checked);
    } else if (m_type == MenuItemType::Radio) {
        m_checked = true;
        if (m_on_toggled) m_on_toggled(m_checked);
    }

    if (m_on_click) {
        m_on_click();
    }
}

// =============================================================================
// PopupMenu Implementation
// =============================================================================

PopupMenu::PopupMenu() = default;

PopupMenu::~PopupMenu() {
    dismiss();
}

void PopupMenu::add_item(MenuItem item) {
    m_items.push_back(std::move(item));
}

void PopupMenu::add_item(std::string title, std::function<void()> on_click) {
    m_items.emplace_back(std::move(title), std::move(on_click));
}

void PopupMenu::add_item(std::string title, std::string icon, std::function<void()> on_click) {
    m_items.emplace_back(std::move(title), std::move(icon), std::move(on_click));
}

void PopupMenu::add_item(std::string title, std::string icon, std::string shortcut, std::function<void()> on_click) {
    m_items.emplace_back(std::move(title), std::move(icon), std::move(shortcut), std::move(on_click));
}

void PopupMenu::add_checkable_item(std::string title, bool checked, std::function<void(bool)> on_toggled, int group_id) {
    MenuItem item(std::move(title), nullptr);
    item.set_type(MenuItemType::Checkable);
    item.set_group_id(group_id);
    item.set_checked(checked);
    item.set_on_toggled(std::move(on_toggled));
    m_items.push_back(std::move(item));
}

void PopupMenu::add_radio_item(std::string title, int group_id, bool checked, std::function<void(bool)> on_toggled) {
    MenuItem item(std::move(title), nullptr);
    item.set_type(MenuItemType::Radio);
    item.set_group_id(group_id);
    item.set_checked(checked);
    item.set_on_toggled(std::move(on_toggled));
    m_items.push_back(std::move(item));
}

void PopupMenu::add_destructive_item(std::string title, std::string icon, std::function<void()> on_click) {
    MenuItem item(std::move(title), std::move(icon), std::move(on_click));
    item.set_type(MenuItemType::DestructiveAction);
    m_items.push_back(std::move(item));
}

void PopupMenu::add_submenu(std::string title, std::string icon, std::shared_ptr<PopupMenu> submenu) {
    MenuItem item(std::move(title), std::move(icon), nullptr);
    item.set_type(MenuItemType::Submenu);
    item.set_submenu(std::move(submenu));
    m_items.push_back(std::move(item));
}

void PopupMenu::add_submenu(std::string title, std::string icon, std::function<std::shared_ptr<PopupMenu>()> builder) {
    MenuItem item(std::move(title), std::move(icon), nullptr);
    item.set_type(MenuItemType::Submenu);
    item.set_submenu_builder(std::move(builder));
    m_items.push_back(std::move(item));
}

void PopupMenu::add_separator() {
    MenuItem item;
    item.set_type(MenuItemType::Separator);
    item.set_enabled(false);
    m_items.push_back(std::move(item));
}

void PopupMenu::add_section_header(std::string title) {
    MenuItem item;
    item.set_title(std::move(title));
    item.set_type(MenuItemType::SectionHeader);
    item.set_enabled(false);
    m_items.push_back(std::move(item));
}

void PopupMenu::clear_items() {
    m_items.clear();
    m_selected_index = -1;
    dismiss();
}

void PopupMenu::set_selected_index(int index) {
    if (index >= -1 && index < static_cast<int>(m_items.size())) {
        m_selected_index = index;
        if (m_menu_view) {
            m_menu_view->request_redraw();
        }
    }
}

void PopupMenu::handle_item_triggered(int index) {
    auto self = shared_from_this();
    cancel_pending_submenu();
    if (index < 0 || index >= static_cast<int>(m_items.size())) return;

    auto& item = m_items[index];
    if (!item.is_actionable()) return;

    // Radio button or grouped checkable unchecks others in the same group
    if (item.get_type() == MenuItemType::Radio ||
        (item.get_type() == MenuItemType::Checkable && item.get_group_id() > 0)) {
        MenuItemType match_type = item.get_type();
        int gid = item.get_group_id();
        for (size_t i = 0; i < m_items.size(); ++i) {
            if (static_cast<int>(i) != index && m_items[i].get_type() == match_type &&
                m_items[i].get_group_id() == gid) {
                m_items[i].set_checked(false);
            }
        }
    }

    set_selected_index(index);
    if (m_dismiss_on_select && item.get_type() != MenuItemType::Checkable) {
        // Dismiss before triggering so actions opening another popup/dialog
        // do not collide with this menu's active xdg_popup grab or close it mid-callback.
        MenuItem item_copy = item;
        auto on_selected = m_on_item_selected;
        dismiss_chain();
        item_copy.trigger();
        if (on_selected) {
            on_selected(index, item_copy);
        }
        return;
    }

    item.trigger();

    if (m_on_item_selected) {
        m_on_item_selected(index, item);
    }

    if (m_menu_view) {
        m_menu_view->request_redraw();
    }
}

void PopupMenu::cancel_pending_submenu() {
    if (m_submenu_timer_id != 0) {
        if (auto* engine = AppEngine::instance()) {
            engine->cancel_delayed(m_submenu_timer_id);
        }
        m_submenu_timer_id = 0;
    }
    m_pending_submenu_index = -1;
}

void PopupMenu::schedule_submenu_for(int index, const Rect& item_rect) {
    if (index < 0 || index >= static_cast<int>(m_items.size())) return;
    const auto& item = m_items[index];
    if (item.get_type() != MenuItemType::Submenu || !item.is_enabled()) return;

    if (m_active_submenu_index == index && m_active_submenu && m_active_submenu->is_showing()) {
        cancel_pending_submenu();
        return;
    }
    if (m_submenu_timer_id != 0 && m_pending_submenu_index == index) {
        return;
    }

    cancel_pending_submenu();
    m_pending_submenu_index = index;

    if (auto* engine = AppEngine::instance()) {
        std::weak_ptr<PopupMenu> weak_self = weak_from_this();
        m_submenu_timer_id = engine->post_delayed(300, [weak_self, index, item_rect]() {
            auto self = weak_self.lock();
            if (!self) return;
            self->m_submenu_timer_id = 0;
            if (self->m_pending_submenu_index != index || !self->is_showing()) return;
            self->m_pending_submenu_index = -1;
            self->open_submenu_for(index, item_rect);
        });
    } else {
        open_submenu_for(index, item_rect);
    }
}

void PopupMenu::open_submenu_for(int index, const Rect& item_rect) {
    auto self = shared_from_this();
    cancel_pending_submenu();
    if (index < 0 || index >= static_cast<int>(m_items.size())) return;
    const auto& item = m_items[index];
    if (item.get_type() != MenuItemType::Submenu || !item.is_enabled()) return;

    if (m_active_submenu_index == index && m_active_submenu && m_active_submenu->is_showing()) {
        return;
    }
    close_active_submenu();

    std::shared_ptr<PopupMenu> sub = item.get_submenu();
    if (!sub && item.get_submenu_builder()) {
        sub = item.get_submenu_builder()();
    }

    // Drain any pointer motion/click that arrived while building the submenu
    // so we don't map a stale submenu after the cursor has already moved away.
    if (auto* engine = AppEngine::instance(); engine && engine->get_display()) {
        struct wl_display* dpy = engine->get_display();
        bool prepared = false;
        while (!(prepared = (wl_display_prepare_read(dpy) == 0))) {
            if (wl_display_dispatch_pending(dpy) < 0) break;
        }
        if (prepared) {
            struct pollfd pfd{wl_display_get_fd(dpy), POLLIN, 0};
            if (poll(&pfd, 1, 0) > 0 && (pfd.revents & POLLIN)) {
                wl_display_read_events(dpy);
            } else {
                wl_display_cancel_read(dpy);
            }
        }
        wl_display_dispatch_pending(dpy);
    }

    if (!sub || sub->get_items().empty() || !m_host_window || !is_showing()) return;
    if (auto* mv = dynamic_cast<PopupMenuView*>(m_menu_view.get()); !mv || mv->get_hovered_index() != index) {
        return;
    }

    m_active_submenu = sub;
    m_active_submenu_index = index;
    Window* parent_win = (m_popup_window && m_popup_window->get_popup_window())
        ? m_popup_window->get_popup_window()
        : m_host_window;
    sub->show_as_submenu(parent_win, item_rect, weak_from_this());
    if (is_showing()) {
        if (auto* mv = dynamic_cast<PopupMenuView*>(m_menu_view.get()); !mv || mv->get_hovered_index() != index) {
            close_active_submenu();
        } else if (m_menu_view) {
            m_menu_view->request_redraw();
        }
    }
}

void PopupMenu::close_active_submenu() {
    if (m_active_submenu) {
        auto sub = std::move(m_active_submenu);
        m_active_submenu_index = -1;
        sub->dismiss();
        if (m_menu_view) {
            m_menu_view->request_redraw();
        }
    } else {
        m_active_submenu_index = -1;
    }
}

void PopupMenu::ensure_popup_window(Window* win) {
    if (m_popup_window) return;

    m_menu_view = std::make_shared<PopupMenuView>(weak_from_this(), m_item_height, m_max_visible_items);

    Size measured = m_menu_view->measure_size();
    int popup_w = std::max(m_min_width, measured.width);
    int popup_h = measured.height;

    m_popup_window = PopupWindowBuilder::create()
        ->content(m_menu_view)
        ->size(popup_w, popup_h)
        ->elevation(5)
        ->autoFlip(true)
        ->autoClamp(true)
        ->onDismiss([weak_self = weak_from_this()]() {
            if (auto self = weak_self.lock()) {
                self->cancel_pending_submenu();
                self->close_active_submenu();
                self->m_self_ref = nullptr;
                self->m_popup_window = nullptr;
                self->m_menu_view = nullptr;
                self->m_active_submenu = nullptr;
                self->m_active_submenu_index = -1;
                self->m_host_window = nullptr;
                if (auto parent = self->m_parent_menu.lock()) {
                    if (parent->m_active_submenu == self) {
                        parent->m_active_submenu = nullptr;
                        parent->m_active_submenu_index = -1;
                        if (parent->m_menu_view) {
                            parent->m_menu_view->request_redraw();
                        }
                    }
                }
                if (self->m_on_dismiss) {
                    auto cb = std::move(self->m_on_dismiss);
                    self->m_on_dismiss = nullptr;
                    cb();
                }
            }
        })
        ->build();

    if (m_popup_window) {
        m_popup_window->set_on_before_dismiss([weak_self = weak_from_this()]() {
            if (auto self = weak_self.lock()) {
                self->close_active_submenu();
            }
        });
    }
}

void PopupMenu::show_as_dropdown(const std::shared_ptr<View>& anchor,
                                 PopupGravity gravity,
                                 int x_offset, int y_offset) {
    if (!anchor) return;
    show_as_dropdown(anchor.get(), gravity, x_offset, y_offset);
}

void PopupMenu::show_as_dropdown(View* anchor,
                                 PopupGravity gravity,
                                 int x_offset, int y_offset) {
    if (!anchor || m_items.empty()) return;
    Window* win = anchor->get_window();
    if (!win) return;

    // If anchor is wider than min_width, match anchor width
    Rect anchor_rect = anchor->get_bounds();
    if (anchor_rect.width > m_min_width) {
        m_min_width = anchor_rect.width;
    }

    m_host_window = win;
    m_parent_menu.reset();
    ensure_popup_window(win);
    m_self_ref = shared_from_this();
    m_popup_window->show_as_dropdown(anchor, gravity, x_offset, y_offset);
}

void PopupMenu::show_at_location(Window* window, int x, int y) {
    if (!window || m_items.empty()) return;
    m_host_window = window;
    m_parent_menu.reset();
    ensure_popup_window(window);
    m_self_ref = shared_from_this();
    m_popup_window->show_at_location(window, x, y);
}

void PopupMenu::show_as_submenu(Window* window, const Rect& anchor_rect, std::weak_ptr<PopupMenu> parent) {
    if (!window || m_items.empty()) return;
    m_host_window = window;
    m_parent_menu = std::move(parent);
    ensure_popup_window(window);
    m_self_ref = shared_from_this();
    m_popup_window->show_as_submenu(window, anchor_rect);
}

void PopupMenu::dismiss() {
    cancel_pending_submenu();
    close_active_submenu();
    m_self_ref = nullptr;
    m_host_window = nullptr;
    if (m_popup_window) {
        auto win = m_popup_window;
        m_popup_window = nullptr;
        m_menu_view = nullptr;
        win->dismiss();
    }
}

void PopupMenu::dismiss_chain() {
    auto root = shared_from_this();
    while (auto parent = root->m_parent_menu.lock()) {
        root = parent;
    }
    root->dismiss();
}

bool PopupMenu::is_showing() const {
    return m_popup_window && m_popup_window->is_showing();
}

// =============================================================================
// PopupMenuBuilder Implementation
// =============================================================================

PopupMenuBuilder::PopupMenuBuilder()
    : m_menu(std::make_shared<PopupMenu>()) {}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::create() {
    return std::make_shared<PopupMenuBuilder>();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::item(std::string title, std::function<void()> on_click) {
    m_menu->add_item(std::move(title), std::move(on_click));
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::item(std::string title, std::string icon, std::function<void()> on_click) {
    m_menu->add_item(std::move(title), std::move(icon), std::move(on_click));
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::item(std::string title, std::string icon, std::string shortcut, std::function<void()> on_click) {
    m_menu->add_item(std::move(title), std::move(icon), std::move(shortcut), std::move(on_click));
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::checkable(std::string title, bool checked, std::function<void(bool)> on_toggled, int group_id) {
    m_menu->add_checkable_item(std::move(title), checked, std::move(on_toggled), group_id);
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::radio(std::string title, int group_id, bool checked, std::function<void(bool)> on_toggled) {
    m_menu->add_radio_item(std::move(title), group_id, checked, std::move(on_toggled));
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::destructive(std::string title, std::string icon, std::function<void()> on_click) {
    m_menu->add_destructive_item(std::move(title), std::move(icon), std::move(on_click));
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::submenu(std::string title, std::string icon, std::shared_ptr<PopupMenu> submenu) {
    m_menu->add_submenu(std::move(title), std::move(icon), std::move(submenu));
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::submenu(std::string title, std::string icon, std::function<std::shared_ptr<PopupMenu>()> builder) {
    m_menu->add_submenu(std::move(title), std::move(icon), std::move(builder));
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::separator() {
    m_menu->add_separator();
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::section(std::string title) {
    m_menu->add_section_header(std::move(title));
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::minWidth(int width) {
    m_menu->set_min_width(width);
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::maxVisibleItems(int count) {
    m_menu->set_max_visible_items(count);
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::itemHeight(int height) {
    m_menu->set_item_height(height);
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::dismissOnSelect(bool dismiss) {
    m_menu->set_dismiss_on_select(dismiss);
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::onDismiss(std::function<void()> listener) {
    m_menu->set_on_dismiss(std::move(listener));
    return shared_from_this();
}

std::shared_ptr<PopupMenuBuilder> PopupMenuBuilder::onItemSelected(std::function<void(int, const MenuItem&)> listener) {
    m_menu->set_on_item_selected(std::move(listener));
    return shared_from_this();
}

std::shared_ptr<PopupMenu> PopupMenuBuilder::build() {
    return m_menu;
}

} // namespace miqu
