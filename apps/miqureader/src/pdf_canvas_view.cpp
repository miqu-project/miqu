#include "pdf_canvas_view.hpp"

#include <algorithm>
#include <cmath>
#include <xkbcommon/xkbcommon-keysyms.h>

namespace miqu {

PdfCanvasView::PdfCanvasView() {
    m_focusable = true;
}

PdfCanvasView::~PdfCanvasView() {
    clear_caches();
}

void PdfCanvasView::set_colors(const Color& backdrop,
                               const Color& page_border,
                               const Color& accent,
                               const Color& on_surface_variant) {
    m_backdrop_color = backdrop;
    m_border_color = page_border;
    m_accent_color = accent;
    m_muted_color = on_surface_variant;
    request_redraw();
}

void PdfCanvasView::clear_caches() {
    m_lru_order.clear();
    m_bitmap_cache.clear();
    m_in_flight.clear();
    m_links_cache.clear();
}

void PdfCanvasView::set_document(std::shared_ptr<pdf::PdfDocument> doc,
                                 std::vector<pdf::PdfPageSize> page_sizes) {
    ++m_doc_generation;
    clear_caches();
    m_doc = std::move(doc);
    m_page_sizes = std::move(page_sizes);
    m_current_page = 0;
    m_scroll_x = 0.0;
    m_scroll_y = 0.0;
    m_matches.clear();
    m_active_match = -1;
    m_selection = {};
    m_last_layout_w = -1;
    if (m_on_page_changed) {
        m_on_page_changed(m_current_page, get_page_count());
    }
    request_redraw();
}

void PdfCanvasView::clear_document() {
    ++m_doc_generation;
    clear_caches();
    m_doc.reset();
    m_page_sizes.clear();
    m_layouts.clear();
    m_matches.clear();
    m_active_match = -1;
    m_selection = {};
    m_current_page = 0;
    m_scroll_x = 0.0;
    m_scroll_y = 0.0;
    m_last_layout_w = -1;
    request_redraw();
}

void PdfCanvasView::go_to_page(int page_index, bool reset_sub_offset) {
    if (m_page_sizes.empty()) return;
    int target = std::clamp(page_index, 0, static_cast<int>(m_page_sizes.size()) - 1);
    const bool changed = (target != m_current_page);
    m_current_page = target;

    const Rect& bounds = get_bounds();
    if (bounds.width > 0 && bounds.height > 0) {
        rebuild_layout(bounds);
        if (m_single_page) {
            if (reset_sub_offset) {
                m_scroll_x = 0.0;
                m_scroll_y = 0.0;
            }
        } else if (target < static_cast<int>(m_layouts.size())) {
            m_scroll_y = std::max(0.0, m_layouts[target].y - kOuterPad);
            clamp_scroll(bounds);
        }
    }

    if (changed && m_on_page_changed) {
        m_on_page_changed(m_current_page, get_page_count());
    }
    request_redraw();
}

void PdfCanvasView::set_single_page_mode(bool single) {
    if (m_single_page == single) return;
    m_single_page = single;
    m_last_layout_w = -1;
    m_scroll_x = 0.0;
    m_scroll_y = 0.0;
    const Rect& bounds = get_bounds();
    if (bounds.width > 0 && bounds.height > 0) {
        rebuild_layout(bounds);
        if (!m_single_page && m_current_page < static_cast<int>(m_layouts.size())) {
            m_scroll_y = std::max(0.0, m_layouts[m_current_page].y - kOuterPad);
            clamp_scroll(bounds);
        }
    }
    request_redraw();
}

void PdfCanvasView::set_night_mode(bool night) {
    if (m_night_mode == night) return;
    m_night_mode = night;
    request_redraw();
}

void PdfCanvasView::set_zoom(double zoom) {
    double clamped = std::clamp(zoom, 0.35, 5.0);
    if (std::abs(clamped - m_zoom) < 1e-4) return;

    const Rect& bounds = get_bounds();
    double old_total = std::max(1.0, m_total_height);
    double center_ratio = (bounds.height > 0)
        ? (m_scroll_y + bounds.height * 0.5) / old_total
        : 0.0;

    m_zoom = clamped;
    m_last_layout_w = -1;

    if (bounds.width > 0 && bounds.height > 0) {
        rebuild_layout(bounds);
        if (!m_single_page) {
            m_scroll_y = center_ratio * m_total_height - bounds.height * 0.5;
        }
        clamp_scroll(bounds);
    }

    if (m_on_zoom_changed) {
        m_on_zoom_changed(m_zoom);
    }
    request_redraw();
}

void PdfCanvasView::zoom_in() {
    set_zoom(m_zoom * 1.18);
}

void PdfCanvasView::zoom_out() {
    set_zoom(m_zoom / 1.18);
}

void PdfCanvasView::fit_width() {
    set_zoom(1.0);
}

void PdfCanvasView::set_search_matches(std::vector<pdf::PdfSearchMatch> matches, int active_index) {
    m_matches = std::move(matches);
    m_active_match = active_index;
    request_redraw();
}

void PdfCanvasView::set_active_match_index(int active_index) {
    m_active_match = active_index;
    request_redraw();
}

void PdfCanvasView::clear_search_matches() {
    m_matches.clear();
    m_active_match = -1;
    request_redraw();
}

void PdfCanvasView::set_selection(const pdf::PdfSelection& sel) {
    m_selection = sel;
    if (m_on_selection_changed) {
        m_on_selection_changed(m_selection.text);
    }
    request_redraw();
}

void PdfCanvasView::clear_selection() {
    if (m_selection.text.empty() && m_selection.rects.empty()) return;
    m_selection = {};
    if (m_on_selection_changed) {
        m_on_selection_changed("");
    }
    request_redraw();
}

void PdfCanvasView::scroll_to_match(const pdf::PdfSearchMatch& match) {
    if (match.page_index < 0 || match.page_index >= static_cast<int>(m_page_sizes.size())) return;

    const Rect& bounds = get_bounds();
    if (m_single_page) {
        go_to_page(match.page_index, false);
    } else if (m_current_page != match.page_index) {
        m_current_page = match.page_index;
        if (m_on_page_changed) {
            m_on_page_changed(m_current_page, get_page_count());
        }
    }

    if (bounds.width <= 0 || bounds.height <= 0) return;
    rebuild_layout(bounds);

    if (match.page_index < static_cast<int>(m_layouts.size()) && !match.rects.empty()) {
        const auto& layout = m_layouts[match.page_index];
        const auto& r = match.rects.front();
        double target_y = layout.y + ((r.top + r.bottom) * 0.5) * layout.h;
        double target_x = layout.x + ((r.left + r.right) * 0.5) * layout.w;
        m_scroll_y = target_y - bounds.height * 0.45;
        m_scroll_x = target_x - bounds.width * 0.5;
        clamp_scroll(bounds);
    }
    request_redraw();
}

void PdfCanvasView::scroll_by(double dx, double dy) {
    const Rect& bounds = get_bounds();
    if (m_single_page) {
        if (m_scroll_y + dy < -20.0 && m_current_page > 0) {
            go_to_page(m_current_page - 1, true);
            return;
        }
        double max_y = std::max(0.0, m_total_height - bounds.height);
        if (m_scroll_y + dy > max_y + 20.0 && m_current_page + 1 < get_page_count()) {
            go_to_page(m_current_page + 1, true);
            return;
        }
    }
    m_scroll_x += dx;
    m_scroll_y += dy;
    clamp_scroll(bounds);
    update_current_page_from_scroll(bounds);
    request_redraw();
}

void PdfCanvasView::rebuild_layout(const Rect& bounds) {
    if (m_last_layout_w == bounds.width &&
        m_last_layout_h == bounds.height &&
        std::abs(m_last_layout_zoom - m_zoom) < 1e-4 &&
        m_last_layout_single == m_single_page &&
        (!m_single_page || m_last_layout_page == m_current_page)) {
        return;
    }

    m_last_layout_w = bounds.width;
    m_last_layout_h = bounds.height;
    m_last_layout_zoom = m_zoom;
    m_last_layout_single = m_single_page;
    m_last_layout_page = m_current_page;

    const int n = static_cast<int>(m_page_sizes.size());
    m_layouts.assign(static_cast<size_t>(n), PageLayout{});
    m_total_height = 0.0;
    m_max_page_width = 0.0;
    if (n == 0 || bounds.width <= 0 || bounds.height <= 0) return;

    // Fit width baseline capped nicely on very wide monitors.
    const double avail_w = std::max(120.0, static_cast<double>(bounds.width) - kOuterPad * 2.0);
    const double fit_target_w = std::min(avail_w, 1080.0);

    if (m_single_page) {
        const auto& sz = m_page_sizes[m_current_page];
        const double pw = std::max(1.0, sz.width);
        const double ph = std::max(1.0, sz.height);
        const double avail_h = std::max(120.0, static_cast<double>(bounds.height) - kOuterPad * 2.0);
        const double base_scale = std::min(fit_target_w / pw, avail_h / ph);
        const double scale = base_scale * m_zoom;
        const double w = pw * scale;
        const double h = ph * scale;
        const double x = std::max(kOuterPad, (bounds.width - w) * 0.5);
        const double y = std::max(kOuterPad, (bounds.height - h) * 0.5);
        m_layouts[m_current_page] = {x, y, w, h};
        m_total_height = h + kOuterPad * 2.0;
        m_max_page_width = w + kOuterPad * 2.0;
        return;
    }

    double y = kOuterPad;
    for (int i = 0; i < n; ++i) {
        const auto& sz = m_page_sizes[i];
        const double pw = std::max(1.0, sz.width);
        const double ph = std::max(1.0, sz.height);
        const double scale = (fit_target_w / pw) * m_zoom;
        const double w = pw * scale;
        const double h = ph * scale;
        const double x = std::max(kOuterPad, (bounds.width - w) * 0.5);
        m_layouts[i] = {x, y, w, h};
        m_max_page_width = std::max(m_max_page_width, w + kOuterPad * 2.0);
        y += h + kPageGap;
    }
    m_total_height = y - kPageGap + kOuterPad;
}

void PdfCanvasView::clamp_scroll(const Rect& bounds) {
    double max_y = std::max(0.0, m_total_height - bounds.height);
    double max_x = std::max(0.0, m_max_page_width - bounds.width);
    m_scroll_y = std::clamp(m_scroll_y, 0.0, max_y);
    m_scroll_x = std::clamp(m_scroll_x, 0.0, max_x);
}

void PdfCanvasView::update_current_page_from_scroll(const Rect& bounds) {
    if (m_single_page || m_layouts.empty()) return;
    double view_mid = m_scroll_y + bounds.height * 0.4;
    int best = m_current_page;
    for (int i = 0; i < static_cast<int>(m_layouts.size()); ++i) {
        const auto& l = m_layouts[i];
        if (l.y <= view_mid && view_mid <= l.y + l.h + kPageGap) {
            best = i;
            break;
        }
        if (l.y > view_mid) {
            best = std::max(0, i - 1);
            break;
        }
        best = i;
    }
    if (best != m_current_page) {
        m_current_page = best;
        if (m_on_page_changed) {
            m_on_page_changed(m_current_page, get_page_count());
        }
    }
}

std::shared_ptr<CachedPageBitmap> PdfCanvasView::lookup_exact_or_fallback(int page_index,
                                                                          int target_w,
                                                                          int target_h) {
    CacheKey exact{page_index, target_w, target_h, m_night_mode};
    auto it = m_bitmap_cache.find(exact);
    if (it != m_bitmap_cache.end()) {
        m_lru_order.remove(exact);
        m_lru_order.push_front(exact);
        return it->second;
    }

    // Fallback: any already-rendered bitmap for this page & night_mode while crisp zoom renders
    for (const auto& k : m_lru_order) {
        if (k.page == page_index && k.night == m_night_mode) {
            return m_bitmap_cache[k];
        }
    }
    return nullptr;
}

void PdfCanvasView::request_page_render(int page_index, int target_w, int target_h) {
    if (!m_doc || target_w <= 0 || target_h <= 0) return;
    // Clamp extreme bitmap sizes to guard RAM on high zoom.
    const int max_dim = 3200;
    if (target_w > max_dim || target_h > max_dim) {
        double s = std::min(static_cast<double>(max_dim) / target_w,
                            static_cast<double>(max_dim) / target_h);
        target_w = std::max(1, static_cast<int>(std::round(target_w * s)));
        target_h = std::max(1, static_cast<int>(std::round(target_h * s)));
    }

    CacheKey key{page_index, target_w, target_h, m_night_mode};
    if (m_bitmap_cache.count(key) || m_in_flight.count(key)) return;
    m_in_flight[key] = true;

    auto doc = m_doc;
    uint64_t gen = m_doc_generation;
    bool night = m_night_mode;
    std::weak_ptr<View> weak_self = weak_from_this();

    auto job = [this, weak_self, doc, gen, key, night]() {
        auto bmp = std::make_shared<CachedPageBitmap>();
        bmp->page_index = key.page;
        bmp->width = key.w;
        bmp->height = key.h;
        bmp->night_mode = night;
        bmp->stride = key.w * 4;
        bmp->pixels.resize(static_cast<size_t>(bmp->stride) * static_cast<size_t>(bmp->height));

        bool ok = doc->render_region(key.page, key.w, key.h, 0, 0, key.w, key.h,
                                     bmp->pixels.data(), bmp->stride,
                                     pdf::PixelFormat::BGRA, night, true);

        auto deliver = [this, weak_self, gen, key, bmp, ok]() {
            if (weak_self.expired()) return;
            m_in_flight.erase(key);
            if (gen != m_doc_generation || !ok) return;

            bmp->surface = cairo_image_surface_create_for_data(
                bmp->pixels.data(),
                CAIRO_FORMAT_ARGB32,
                bmp->width,
                bmp->height,
                bmp->stride);

            m_bitmap_cache[key] = bmp;
            m_lru_order.push_front(key);
            while (m_lru_order.size() > kMaxCachedPages) {
                CacheKey victim = m_lru_order.back();
                m_lru_order.pop_back();
                m_bitmap_cache.erase(victim);
            }
            request_redraw();
        };

        if (auto* engine = AppEngine::instance()) {
            engine->post(std::move(deliver));
        }
    };

    if (m_render_dispatcher) {
        m_render_dispatcher(std::move(job));
    } else {
        job();
    }
}

void PdfCanvasView::draw(cairo_t* cr, const Rect& bounds) {
    cairo_save(cr);
    cairo_rectangle(cr, bounds.x, bounds.y, bounds.width, bounds.height);
    cairo_clip(cr);

    cairo_set_source_rgba(cr, m_backdrop_color.r, m_backdrop_color.g, m_backdrop_color.b, m_backdrop_color.a);
    cairo_paint(cr);

    if (!m_doc || m_page_sizes.empty()) {
        cairo_restore(cr);
        return;
    }

    rebuild_layout(bounds);
    clamp_scroll(bounds);

    const int start_p = m_single_page ? m_current_page : 0;
    const int end_p = m_single_page ? m_current_page + 1 : static_cast<int>(m_layouts.size());

    for (int i = start_p; i < end_p; ++i) {
        const auto& l = m_layouts[i];
        const double sx = bounds.x + l.x - m_scroll_x;
        const double sy = bounds.y + l.y - m_scroll_y;

        if (sy + l.h < bounds.y - 40.0 || sy > bounds.y + bounds.height + 40.0) {
            continue;
        }

        // Page shadow & paper background
        cairo_set_source_rgba(cr, 0.0, 0.0, 0.0, 0.16);
        cairo_rectangle(cr, sx + 2.0, sy + 4.0, l.w, l.h);
        cairo_fill(cr);

        if (m_night_mode) {
            cairo_set_source_rgb(cr, 0.09, 0.09, 0.10);
        } else {
            cairo_set_source_rgb(cr, 1.0, 1.0, 1.0);
        }
        cairo_rectangle(cr, sx, sy, l.w, l.h);
        cairo_fill(cr);

        const int target_w = std::max(1, static_cast<int>(std::round(l.w)));
        const int target_h = std::max(1, static_cast<int>(std::round(l.h)));
        auto bmp = lookup_exact_or_fallback(i, target_w, target_h);
        if (!bmp || bmp->width != target_w || bmp->height != target_h) {
            request_page_render(i, target_w, target_h);
        }

        if (bmp && bmp->surface) {
            cairo_save(cr);
            cairo_translate(cr, sx, sy);
            cairo_scale(cr, l.w / bmp->width, l.h / bmp->height);
            cairo_set_source_surface(cr, bmp->surface, 0.0, 0.0);
            cairo_pattern_set_filter(cairo_get_source(cr), CAIRO_FILTER_BILINEAR);
            cairo_paint(cr);
            cairo_restore(cr);
        }

        // Crisp subtle border around page
        cairo_set_source_rgba(cr, m_border_color.r, m_border_color.g, m_border_color.b, 0.5);
        cairo_set_line_width(cr, 1.0);
        cairo_rectangle(cr, sx + 0.5, sy + 0.5, l.w - 1.0, l.h - 1.0);
        cairo_stroke(cr);

        // Text selection highlight
        if (m_selection.page_index == i && !m_selection.rects.empty()) {
            cairo_set_source_rgba(cr, m_accent_color.r, m_accent_color.g, m_accent_color.b, 0.28);
            for (const auto& r : m_selection.rects) {
                cairo_rectangle(cr,
                                sx + r.left * l.w,
                                sy + r.top * l.h,
                                (r.right - r.left) * l.w,
                                (r.bottom - r.top) * l.h);
                cairo_fill(cr);
            }
        }

        // Search highlights (yellow all, orange + border active — matches mobile/reader)
        for (int m = 0; m < static_cast<int>(m_matches.size()); ++m) {
            const auto& match = m_matches[m];
            if (match.page_index != i) continue;
            const bool is_active = (m == m_active_match);
            for (const auto& r : match.rects) {
                double rx = sx + r.left * l.w;
                double ry = sy + r.top * l.h;
                double rw = std::max(2.0, (r.right - r.left) * l.w);
                double rh = std::max(2.0, (r.bottom - r.top) * l.h);
                if (is_active) {
                    cairo_set_source_rgba(cr, 1.0, 0.60, 0.0, 0.55);
                    cairo_rectangle(cr, rx, ry, rw, rh);
                    cairo_fill_preserve(cr);
                    cairo_set_source_rgba(cr, 0.90, 0.32, 0.0, 0.95);
                    cairo_set_line_width(cr, 1.8);
                    cairo_stroke(cr);
                } else {
                    cairo_set_source_rgba(cr, 1.0, 0.92, 0.23, 0.38);
                    cairo_rectangle(cr, rx, ry, rw, rh);
                    cairo_fill(cr);
                }
            }
        }
    }

    // Minimal floating scrollbar thumb (right edge, continuous mode)
    if (!m_single_page && m_total_height > bounds.height + 1.0) {
        double track_h = std::max(40.0, static_cast<double>(bounds.height) - 16.0);
        double thumb_h = std::max(28.0, track_h * (bounds.height / m_total_height));
        double ratio = m_scroll_y / std::max(1.0, m_total_height - bounds.height);
        double thumb_y = bounds.y + 8.0 + ratio * (track_h - thumb_h);
        cairo_set_source_rgba(cr, m_muted_color.r, m_muted_color.g, m_muted_color.b, 0.45);
        double tx = bounds.x + bounds.width - 8.0;
        cairo_rectangle(cr, tx, thumb_y, 5.0, thumb_h);
        cairo_fill(cr);
    }

    cairo_restore(cr);
}

bool PdfCanvasView::hit_test_page(int lx, int ly, const Rect& bounds, int& out_page, double& out_nx, double& out_ny) {
    if (!m_doc || m_layouts.empty()) return false;
    const int start_p = m_single_page ? m_current_page : 0;
    const int end_p = m_single_page ? m_current_page + 1 : static_cast<int>(m_layouts.size());
    for (int i = start_p; i < end_p; ++i) {
        const auto& l = m_layouts[i];
        double sx = bounds.x + l.x - m_scroll_x;
        double sy = bounds.y + l.y - m_scroll_y;
        if (lx >= sx && lx <= sx + l.w && ly >= sy && ly <= sy + l.h) {
            out_page = i;
            out_nx = std::clamp((lx - sx) / std::max(1.0, l.w), 0.0, 1.0);
            out_ny = std::clamp((ly - sy) / std::max(1.0, l.h), 0.0, 1.0);
            return true;
        }
    }
    return false;
}

void PdfCanvasView::ensure_links_loaded(int page_index) {
    if (!m_doc || m_links_cache.count(page_index)) return;
    m_links_cache[page_index] = m_doc->page_links(page_index);
}

const pdf::PdfLink* PdfCanvasView::find_link_at(int page_index, double nx, double ny) {
    ensure_links_loaded(page_index);
    auto it = m_links_cache.find(page_index);
    if (it == m_links_cache.end()) return nullptr;
    for (const auto& link : it->second) {
        if (nx >= link.rect.left && nx <= link.rect.right &&
            ny >= link.rect.top && ny <= link.rect.bottom) {
            return &link;
        }
    }
    return nullptr;
}

bool PdfCanvasView::on_mouse_move(int lx, int ly, const Rect& bounds) {
    m_last_mouse_x = lx;
    m_last_mouse_y = ly;

    if (m_selecting_text && m_doc && m_select_page >= 0) {
        int page = -1;
        double nx = 0.0, ny = 0.0;
        if (hit_test_page(lx, ly, bounds, page, nx, ny) && page == m_select_page) {
            set_selection(m_doc->select_text_between(m_select_page, m_select_start_nx, m_select_start_ny, nx, ny));
            return true;
        }
    }

    if (m_panning) {
        int dx = lx - m_drag_start_x;
        int dy = ly - m_drag_start_y;
        if (std::abs(dx) > 3 || std::abs(dy) > 3) {
            m_press_moved = true;
        }
        m_scroll_x = m_drag_start_scroll_x - dx;
        m_scroll_y = m_drag_start_scroll_y - dy;
        clamp_scroll(bounds);
        update_current_page_from_scroll(bounds);
        request_redraw();
        return true;
    }

    return false;
}

bool PdfCanvasView::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!is_visible() || !is_enabled()) return false;

    if (button == MouseButton::Left) {
        if (pressed) {
            if (!bounds.contains(Point(lx, ly))) return false;
            request_focus();
            m_drag_start_x = lx;
            m_drag_start_y = ly;
            m_drag_start_scroll_x = m_scroll_x;
            m_drag_start_scroll_y = m_scroll_y;
            m_press_moved = false;

            bool shift = get_window() && get_window()->has_shift();
            if (shift && m_doc) {
                int page = -1;
                double nx = 0.0, ny = 0.0;
                if (hit_test_page(lx, ly, bounds, page, nx, ny)) {
                    m_selecting_text = true;
                    m_select_page = page;
                    m_select_start_nx = nx;
                    m_select_start_ny = ny;
                    return true;
                }
            }

            m_panning = true;
            return true;
        }

        if (m_selecting_text) {
            m_selecting_text = false;
            return true;
        }

        if (m_panning) {
            m_panning = false;
            if (!m_press_moved && m_doc) {
                int page = -1;
                double nx = 0.0, ny = 0.0;
                if (hit_test_page(lx, ly, bounds, page, nx, ny)) {
                    if (const auto* link = find_link_at(page, nx, ny)) {
                        if (m_on_link_clicked) {
                            m_on_link_clicked(*link);
                        }
                        return true;
                    }
                    // Click on word selects it (matching long-press/word select goal)
                    auto sel = m_doc->select_word_at(page, nx, ny);
                    if (!sel.text.empty()) {
                        set_selection(sel);
                    } else {
                        clear_selection();
                    }
                }
            }
            return true;
        }
    }

    return View::on_mouse_button(lx, ly, button, pressed, bounds);
}

bool PdfCanvasView::on_scroll_2d(double dx, double dy, uint32_t /*axis_source*/) {
    if (!is_visible() || !is_enabled()) return false;
    bool ctrl = get_window() && get_window()->has_ctrl();
    if (ctrl) {
        if (std::abs(dy) < 1e-4) return false;
        set_zoom(m_zoom * std::pow(1.12, -dy / 10.0));
        return true;
    }
    scroll_by(dx * 2.5, dy * 3.0);
    return true;
}

bool PdfCanvasView::on_pinch_begin(int /*lx*/, int /*ly*/, uint32_t /*fingers*/) {
    m_pinch_active = true;
    m_pinch_start_zoom = m_zoom;
    return true;
}

bool PdfCanvasView::on_pinch_update(int /*lx*/, int /*ly*/, double scale, double /*dx*/, double /*dy*/) {
    if (!m_pinch_active || !std::isfinite(scale) || scale <= 0.0) return false;
    set_zoom(m_pinch_start_zoom * scale);
    return true;
}

bool PdfCanvasView::on_pinch_end(bool cancelled) {
    if (!m_pinch_active) return false;
    m_pinch_active = false;
    if (cancelled) {
        set_zoom(m_pinch_start_zoom);
    }
    return true;
}

bool PdfCanvasView::on_key(const KeyPressEvent& event) {
    if (!event.pressed || !is_visible() || !is_enabled()) return false;
    const double step = 64.0;
    const double page_step = std::max(200.0, get_bounds().height * 0.85);

    switch (event.keysym) {
        case XKB_KEY_Down:
        case XKB_KEY_j:
            scroll_by(0.0, step);
            return true;
        case XKB_KEY_Up:
        case XKB_KEY_k:
            scroll_by(0.0, -step);
            return true;
        case XKB_KEY_Left:
        case XKB_KEY_h:
            if (m_single_page) {
                go_to_page(m_current_page - 1, true);
            } else {
                scroll_by(-step, 0.0);
            }
            return true;
        case XKB_KEY_Right:
        case XKB_KEY_l:
            if (m_single_page) {
                go_to_page(m_current_page + 1, true);
            } else {
                scroll_by(step, 0.0);
            }
            return true;
        case XKB_KEY_Page_Down:
        case XKB_KEY_space:
            if (m_single_page) {
                go_to_page(m_current_page + 1, true);
            } else {
                scroll_by(0.0, page_step);
            }
            return true;
        case XKB_KEY_Page_Up:
            if (m_single_page) {
                go_to_page(m_current_page - 1, true);
            } else {
                scroll_by(0.0, -page_step);
            }
            return true;
        case XKB_KEY_Home:
            go_to_page(0, true);
            return true;
        case XKB_KEY_End:
            go_to_page(get_page_count() - 1, true);
            return true;
        case XKB_KEY_plus:
        case XKB_KEY_equal:
        case XKB_KEY_KP_Add:
            zoom_in();
            return true;
        case XKB_KEY_minus:
        case XKB_KEY_KP_Subtract:
            zoom_out();
            return true;
        case XKB_KEY_0:
        case XKB_KEY_KP_0:
            fit_width();
            return true;
        default:
            return false;
    }
}

} // namespace miqu
