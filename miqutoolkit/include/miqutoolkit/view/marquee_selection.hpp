#pragma once

#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/geometry.hpp"
#include "miqutoolkit/view/card_view.hpp"
#include <cairo.h>
#include <algorithm>
#include <cmath>
#include <unordered_set>

namespace miqu {

/**
 * Shared state and rendering helper for rectangular marquee (rubber-band) selection.
 */
struct MarqueeState {
    bool candidate = false;
    bool active = false;
    bool shift = false;
    bool ctrl = false;
    int start_x = 0;
    int start_view_y = 0;
    double start_content_y = 0.0;
    int cur_x = 0;
    int cur_view_y = 0;
    double cur_content_y = 0.0;
    std::unordered_set<int> base_marks;

    void begin(int lx, int ly, double scroll_y, bool is_shift, bool is_ctrl,
               const std::unordered_set<int>* existing_marks) {
        candidate = true;
        active = false;
        shift = is_shift;
        ctrl = is_ctrl;
        start_x = lx;
        start_view_y = ly;
        start_content_y = static_cast<double>(ly) + scroll_y;
        cur_x = lx;
        cur_view_y = ly;
        cur_content_y = start_content_y;
        if ((is_shift || is_ctrl) && existing_marks) {
            base_marks = *existing_marks;
        } else {
            base_marks.clear();
        }
    }

    bool update(int lx, int ly, double scroll_y, const Rect& bounds) {
        if (!candidate) return false;

        cur_x = std::clamp(lx, bounds.x, bounds.x + bounds.width);
        cur_view_y = std::clamp(ly, bounds.y, bounds.y + bounds.height);
        cur_content_y = static_cast<double>(cur_view_y) + scroll_y;

        if (!active && (std::abs(lx - start_x) >= 4 || std::abs(ly - start_view_y) >= 4)) {
            active = true;
        }
        return active;
    }

    void end() {
        candidate = false;
        active = false;
        base_marks.clear();
    }

    void normalized_content_rect(double& x1, double& y1, double& x2, double& y2) const {
        x1 = static_cast<double>(std::min(start_x, cur_x));
        x2 = static_cast<double>(std::max(start_x, cur_x));
        y1 = std::min(start_content_y, cur_content_y);
        y2 = std::max(start_content_y, cur_content_y);
    }

    void normalized_viewport_rect(double scroll_y, double& x, double& y, double& w, double& h) const {
        double x1, y1, x2, y2;
        normalized_content_rect(x1, y1, x2, y2);
        x = x1;
        y = y1 - scroll_y;
        w = x2 - x1;
        h = y2 - y1;
    }

    std::unordered_set<int> combine_marks(const std::unordered_set<int>& hit_indices) const {
        if (shift) {
            auto result = base_marks;
            result.insert(hit_indices.begin(), hit_indices.end());
            return result;
        }
        if (ctrl) {
            auto result = base_marks;
            for (int idx : hit_indices) {
                if (result.count(idx)) {
                    result.erase(idx);
                } else {
                    result.insert(idx);
                }
            }
            return result;
        }
        return hit_indices;
    }

    void draw(cairo_t* cr, double scroll_y) const {
        if (!active || !cr) return;

        double rx = 0.0, ry = 0.0, rw = 0.0, rh = 0.0;
        normalized_viewport_rect(scroll_y, rx, ry, rw, rh);
        if (rw < 1.0 && rh < 1.0) return;

        auto config = Config::get();
        if (!config) return;

        cairo_save(cr);
        CardView::draw_rounded_rect(cr, rx, ry, rw, rh, 2.0);
        cairo_set_source_rgba(cr, config->colors.primary.r,
                                  config->colors.primary.g,
                                  config->colors.primary.b,
                                  0.16f);
        cairo_fill_preserve(cr);

        cairo_set_source_rgba(cr, config->colors.primary.r,
                                  config->colors.primary.g,
                                  config->colors.primary.b,
                                  0.85f);
        cairo_set_line_width(cr, 1.2);
        cairo_stroke(cr);
        cairo_restore(cr);
    }

    static bool rects_intersect(double ax1, double ay1, double ax2, double ay2,
                                double bx1, double by1, double bx2, double by2) {
        return ax1 < bx2 && ax2 > bx1 && ay1 < by2 && ay2 > by1;
    }
};

} // namespace miqu
