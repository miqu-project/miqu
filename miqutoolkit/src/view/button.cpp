#include "miqutoolkit/view/button.hpp"
#include "miqutoolkit/view/card_view.hpp"
#include "miqutoolkit/view/image_view.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/window.hpp"
#include "miqutoolkit/core/app_engine.hpp"
#include <xkbcommon/xkbcommon-keysyms.h>
#include <pango/pangocairo.h>
#include <algorithm>
#include <cstdint>
#include <iostream>
#include <unordered_map>

namespace miqu {

namespace {

bool detect_monochrome_button_icon(ImageView& image, int sz, const std::string& icon_name,
                                   const std::string& icon_theme, bool& checked_mono) {
    if (icon_name.empty()) {
        checked_mono = true;
        return false;
    }
    if (icon_name.find("symbolic") != std::string::npos) {
        checked_mono = true;
        return true;
    }

    static std::unordered_map<std::string, bool> cache;
    std::string cache_key = icon_theme + ":" + icon_name;
    if (auto it = cache.find(cache_key); it != cache.end()) {
        checked_mono = true;
        return it->second;
    }

    int probe_sz = std::clamp(sz, 16, 48);
    cairo_surface_t* surf = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, probe_sz, probe_sz);
    if (!surf || cairo_surface_status(surf) != CAIRO_STATUS_SUCCESS) {
        if (surf) cairo_surface_destroy(surf);
        return false;
    }

    cairo_t* pcr = cairo_create(surf);
    cairo_set_operator(pcr, CAIRO_OPERATOR_CLEAR);
    cairo_paint(pcr);
    cairo_set_operator(pcr, CAIRO_OPERATOR_OVER);
    image.set_alpha(1.0f);
    image.draw(pcr, Rect(0, 0, probe_sz, probe_sz));
    cairo_destroy(pcr);
    cairo_surface_flush(surf);

    const uint8_t* data = cairo_image_surface_get_data(surf);
    int stride = cairo_image_surface_get_stride(surf);
    int max_chroma = 0;
    int opaque_count = 0;

    if (data) {
        for (int y = 0; y < probe_sz; ++y) {
            const uint32_t* row = reinterpret_cast<const uint32_t*>(data + y * stride);
            for (int x = 0; x < probe_sz; ++x) {
                uint32_t px = row[x];
                uint8_t a = (px >> 24) & 0xFF;
                if (a < 24) continue;
                opaque_count++;
                uint8_t r = static_cast<uint8_t>(std::min<uint32_t>(255u, (((px >> 16) & 0xFFu) * 255u) / a));
                uint8_t g = static_cast<uint8_t>(std::min<uint32_t>(255u, (((px >> 8) & 0xFFu) * 255u) / a));
                uint8_t b = static_cast<uint8_t>(std::min<uint32_t>(255u, ((px & 0xFFu) * 255u) / a));
                int hi = std::max({r, g, b});
                int lo = std::min({r, g, b});
                max_chroma = std::max(max_chroma, hi - lo);
            }
        }
    }

    cairo_surface_destroy(surf);
    if (opaque_count == 0) {
        return false;
    }

    bool mono = (max_chroma <= 28);
    if (cache.size() >= 512) {
        cache.clear();
    }
    cache[cache_key] = mono;
    checked_mono = true;
    return mono;
}

void draw_themed_button_icon(cairo_t* cr, ImageView& image, const Rect& dst,
                             const std::string& icon_name, const std::string& icon_theme,
                             bool& checked_mono, bool& is_mono, const Color& tint_color) {
    if (!checked_mono) {
        is_mono = detect_monochrome_button_icon(
            image, std::max(16, std::min(dst.width, dst.height)), icon_name, icon_theme, checked_mono);
    }

    if (is_mono) {
        cairo_push_group(cr);
        image.set_alpha(1.0f);
        image.draw(cr, dst);
        cairo_pattern_t* mask = cairo_pop_group(cr);
        cairo_set_source_rgba(cr, tint_color.r, tint_color.g, tint_color.b, tint_color.a);
        cairo_mask(cr, mask);
        cairo_pattern_destroy(mask);
    } else {
        image.set_alpha(1.0f);
        image.draw(cr, dst);
    }
}

} // namespace

Size Button::measure_size() const {
    cairo_surface_t* temp_surf = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, 1, 1);
    cairo_t* cr = cairo_create(temp_surf);

    PangoLayout* layout = pango_cairo_create_layout(cr);
    pango_layout_set_text(layout, m_text.c_str(), -1);

    auto config = Config::get();
    std::string font_family = !m_font_family.empty() ? m_font_family : config->metrics.font_family;
    if (font_family.empty()) font_family = "Sans";
    int font_size = m_font_size > 0 ? m_font_size : config->metrics.font_size;
    if (font_size <= 0) font_size = 11;

    std::string font_desc_str = font_family + " " + std::to_string(font_size);
    bool is_bold = m_font_bold || (m_style == ButtonStyle::Primary);
    if (is_bold) font_desc_str += " Bold";

    PangoFontDescription* desc = pango_font_description_from_string(font_desc_str.c_str());
    pango_layout_set_font_description(layout, desc);
    pango_font_description_free(desc);

    int text_w = 0, text_h = 0;
    pango_layout_get_pixel_size(layout, &text_w, &text_h);

    g_object_unref(layout);
    cairo_destroy(cr);
    cairo_surface_destroy(temp_surf);

    int icon_s = m_icon_size > 0 ? m_icon_size : (font_size > 0 ? font_size + 4 : 20);
    int icon_space = m_icon.empty() ? 0 : (icon_s + 8);
    int pad_h = m_padding.left + m_padding.right > 0 ? (m_padding.left + m_padding.right) : 24;
    int pad_v = m_padding.top + m_padding.bottom > 0 ? (m_padding.top + m_padding.bottom) : 12;

    int total_w = text_w + icon_space + pad_h;
    int total_h = std::max(std::max(text_h, icon_s), 20) + pad_v;

    return Size(total_w, total_h);
}

void Button::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;

    m_bounds = bounds;
    auto config = Config::get();

    int draw_x = bounds.x;
    int draw_y = bounds.y;
    int draw_w = bounds.width;
    int draw_h = bounds.height;

    if (draw_w <= 0 || draw_h <= 0) return;

    Color bg_color = Color::transparent();
    Color fg_color = config->colors.on_surface;
    Color border_color = Color::transparent();
    double border_width = 0.0;

    if (m_use_custom_colors) {
        bg_color = m_custom_bg;
        fg_color = m_custom_fg;
    } else if (m_selected) {
        bg_color = config->colors.primary_container;
        fg_color = config->colors.on_primary_container;
        border_color = config->colors.primary;
        border_width = 1.0;
    } else {
        switch (m_style) {
            case ButtonStyle::Primary:
                if (m_pressed) {
                    bg_color = config->colors.primary.with_alpha(0.70f);
                } else if (m_hovered) {
                    bg_color = config->colors.primary.with_alpha(0.88f);
                } else {
                    bg_color = config->colors.primary;
                }
                fg_color = config->colors.on_primary;
                break;

            case ButtonStyle::Outlined:
                if (m_pressed) {
                    bg_color = config->colors.primary.with_alpha(0.20f);
                } else if (m_hovered) {
                    bg_color = config->colors.surface_variant.with_alpha(0.60f);
                } else {
                    bg_color = Color::transparent();
                }
                fg_color = config->colors.primary;
                border_color = config->colors.outline;
                border_width = 1.0;
                break;

            case ButtonStyle::Flat:
                if (m_pressed) {
                    bg_color = config->colors.primary.with_alpha(0.25f);
                    fg_color = config->colors.primary;
                } else if (m_hovered) {
                    bg_color = config->colors.surface_variant.with_alpha(0.60f);
                    fg_color = config->colors.on_surface;
                } else {
                    bg_color = Color::transparent();
                    fg_color = config->colors.on_surface;
                }
                break;

            case ButtonStyle::Standard:
            default:
                if (m_pressed) {
                    bg_color = config->colors.primary.with_alpha(0.30f);
                    fg_color = config->colors.primary;
                    border_color = config->colors.outline;
                    border_width = 1.0;
                } else if (m_hovered) {
                    bg_color = config->colors.surface_variant;
                    fg_color = config->colors.on_surface;
                    border_color = config->colors.outline;
                    border_width = 1.0;
                } else {
                    bg_color = config->colors.surface_variant.with_alpha(0.65f);
                    fg_color = config->colors.on_surface;
                    border_color = config->colors.outline_variant;
                    border_width = 1.0;
                }
                break;
        }
    }

    if (m_has_custom_bg && !m_hovered && !m_pressed) {
        bg_color = m_custom_bg;
    }
    if (m_has_custom_text_color && !m_hovered && !m_pressed) {
        fg_color = m_custom_fg;
    }
    if (m_has_custom_border_color) {
        if (m_hovered) {
            border_color = m_custom_border_color.with_alpha(std::min(1.0f, m_custom_border_color.a + 0.25f));
        } else if (!m_pressed) {
            border_color = m_custom_border_color;
        }
        if (border_width <= 0.0 && m_border_width < 0.0) {
            border_width = 1.0;
        }
    }

    if (m_border_width >= 0.0) {
        border_width = m_border_width;
    }

    int radius = (m_corner_radius >= 0) ? m_corner_radius : config->metrics.corner_radius;

    cairo_save(cr);

    // Background
    if (bg_color.a > 0.0f) {
        CardView::draw_rounded_rect(cr, draw_x, draw_y, draw_w, draw_h, radius);
        cairo_set_source_rgba(cr, bg_color.r, bg_color.g, bg_color.b, bg_color.a);
        cairo_fill(cr);
    }

    // Border
    if (border_width > 0.0 && border_color.a > 0.0f) {
        CardView::draw_rounded_rect(cr, draw_x + 0.5, draw_y + 0.5, draw_w - 1.0, draw_h - 1.0, std::max(0, radius - 1));
        cairo_set_source_rgba(cr, border_color.r, border_color.g, border_color.b, border_color.a);
        cairo_set_line_width(cr, border_width);
        cairo_stroke(cr);
    }

    int pad_l = (m_padding.left >= 0) ? m_padding.left : 12;
    int pad_r = (m_padding.right >= 0) ? m_padding.right : 12;
    int avail_content_w = std::max(0, draw_w - pad_l - pad_r);

    int font_size = m_font_size > 0 ? m_font_size : config->metrics.font_size;
    if (font_size <= 0) font_size = 11;
    int icon_size = m_icon_size > 0 ? m_icon_size : (font_size + 4);
    int icon_w = m_icon.empty() ? 0 : icon_size;
    int gap = (!m_icon.empty() && !m_text.empty()) ? 8 : 0;

    PangoLayout* text_layout = nullptr;
    int text_w = 0, text_h = 0;
    if (!m_text.empty()) {
        text_layout = pango_cairo_create_layout(cr);
        pango_layout_set_text(text_layout, m_text.c_str(), -1);

        std::string font_family = !m_font_family.empty() ? m_font_family : config->metrics.font_family;
        if (font_family.empty()) font_family = "Sans";

        std::string font_desc_str = font_family + " " + std::to_string(font_size);
        bool is_bold = m_font_bold || (m_style == ButtonStyle::Primary);
        if (is_bold) font_desc_str += " Bold";

        PangoFontDescription* desc = pango_font_description_from_string(font_desc_str.c_str());
        pango_layout_set_font_description(text_layout, desc);
        pango_font_description_free(desc);

        if (m_text_alignment == TextAlignment::Center) {
            pango_layout_set_alignment(text_layout, PANGO_ALIGN_CENTER);
        } else if (m_text_alignment == TextAlignment::Right) {
            pango_layout_set_alignment(text_layout, PANGO_ALIGN_RIGHT);
        } else if (m_text_alignment == TextAlignment::Justify) {
            pango_layout_set_alignment(text_layout, PANGO_ALIGN_LEFT);
            pango_layout_set_justify(text_layout, TRUE);
        } else {
            pango_layout_set_alignment(text_layout, PANGO_ALIGN_LEFT);
        }

        int unconstrained_w = 0, unconstrained_h = 0;
        pango_layout_get_pixel_size(text_layout, &unconstrained_w, &unconstrained_h);

        int max_text_w = std::max(0, avail_content_w - icon_w - gap);
        if (unconstrained_w > max_text_w) {
            pango_layout_set_width(text_layout, max_text_w * PANGO_SCALE);
            pango_layout_set_ellipsize(text_layout, PANGO_ELLIPSIZE_END);
            pango_layout_get_pixel_size(text_layout, &text_w, &text_h);
        } else {
            text_w = unconstrained_w;
            text_h = unconstrained_h;
            pango_layout_set_width(text_layout, text_w * PANGO_SCALE);
        }
    }

    int total_content_w = icon_w + gap + text_w;
    int content_start_x;
    if (m_content_gravity & Gravity::Left) {
        content_start_x = draw_x + pad_l;
    } else if (m_content_gravity & Gravity::Right) {
        content_start_x = draw_x + draw_w - pad_r - total_content_w;
    } else {
        content_start_x = m_text.empty() ? (draw_x + (draw_w - icon_w) / 2)
                                         : (draw_x + pad_l + std::max(0, (avail_content_w - total_content_w) / 2));
    }

    if (!m_icon.empty()) {
        int icon_x = content_start_x;
        int icon_y = draw_y + (draw_h - icon_size) / 2;
        Rect icon_rect(icon_x, icon_y, icon_size, icon_size);

        if (m_cached_icon_theme != config->metrics.icon_theme) {
            m_cached_icon_theme = config->metrics.icon_theme;
            m_icon_checked_mono = false;
            m_icon_is_mono = false;
            m_icon_image.invalidate_surface_cache();
        }
        m_icon_image.set_fit_mode(FitMode::Contain);
        m_icon_image.set_target_size(icon_size);
        draw_themed_button_icon(cr, m_icon_image, icon_rect, m_icon, config->metrics.icon_theme,
                                m_icon_checked_mono, m_icon_is_mono, fg_color);

        content_start_x += icon_w + gap;
    }

    if (text_layout) {
        double label_y = draw_y + (draw_h - text_h) / 2.0;
        cairo_move_to(cr, content_start_x, label_y);
        cairo_set_source_rgba(cr, fg_color.r, fg_color.g, fg_color.b, fg_color.a);
        pango_cairo_show_layout(cr, text_layout);
        g_object_unref(text_layout);
    }

    cairo_restore(cr);

    if (has_focus() && should_draw_focus_ring()) {
        draw_focus_ring(cr, bounds);
    }
}

void Button::draw_focus_ring(cairo_t* cr, const Rect& bounds) {
    if (!should_draw_focus_ring() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto config = Config::get();
    Color focus_color = config ? config->colors.primary : Color(0.2f, 0.6f, 1.0f);

    cairo_save(cr);
    double r = (m_corner_radius >= 0) ? m_corner_radius : (config ? config->metrics.corner_radius : 8.0);

    if (m_style == ButtonStyle::Primary) {
        // Outer halo & outer ring for primary button to contrast against filled primary background
        double halo = 3.5;
        CardView::draw_rounded_rect(cr, bounds.x - halo, bounds.y - halo,
                                    bounds.width + halo * 2.0, bounds.height + halo * 2.0, r + halo);
        cairo_set_source_rgba(cr, focus_color.r, focus_color.g, focus_color.b, 0.25f);
        cairo_fill(cr);

        double ring = 2.0;
        CardView::draw_rounded_rect(cr, bounds.x - ring, bounds.y - ring,
                                    bounds.width + ring * 2.0, bounds.height + ring * 2.0, r + ring);
        cairo_set_source_rgba(cr, focus_color.r, focus_color.g, focus_color.b, 0.95f);
        cairo_set_line_width(cr, 2.0);
        cairo_stroke(cr);
    } else {
        // Standard, outlined, or flat button
        CardView::draw_rounded_rect(cr, bounds.x + 1.0, bounds.y + 1.0,
                                    bounds.width - 2.0, bounds.height - 2.0, r);
        cairo_set_source_rgba(cr, focus_color.r, focus_color.g, focus_color.b, 0.95f);
        cairo_set_line_width(cr, 2.0);
        cairo_stroke(cr);
    }
    cairo_restore(cr);

    if (m_window) {
        m_window->notify_focus_ring_drawn();
    }
}

bool Button::on_key(const KeyPressEvent& event) {
    if (!is_visible() || !is_enabled() || !has_focus()) return false;
    if (event.pressed && (event.keysym == XKB_KEY_space || event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter)) {
        if (m_on_click) {
            auto self = shared_from_this();
            m_pressed = true;
            request_redraw();
            if (auto* eng = AppEngine::instance()) {
                eng->post_delayed(80, [this, self]() {
                    m_pressed = false;
                    request_redraw();
                });
            }
            m_on_click();
            return true;
        }
    }
    return false;
}

bool Button::on_mouse_move(int lx, int ly, const Rect& bounds) {
    bool hovered = bounds.contains(Point(lx, ly));
    if (hovered != m_hovered) {
        m_hovered = hovered;
        if (m_window) m_window->schedule_redraw();
        return true;
    }
    return false;
}

bool Button::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    bool contains = bounds.contains(Point(lx, ly));
    if (button == MouseButton::Right && pressed && contains) {
        if (handle_context_click(lx, ly, bounds)) return true;
    }
    if (button != MouseButton::Left) return false;
    if (pressed) {
        if (contains) {
            m_pressed = true;
            if (is_focusable()) request_focus();
            if (m_window) m_window->schedule_redraw();
            return true;
        }
    } else {
        if (m_pressed) {
            m_pressed = false;
            if (m_window) m_window->schedule_redraw();
            if (contains && m_on_click) {
                m_on_click();
            }
            return true;
        }
    }
    return false;
}

} // namespace miqu
