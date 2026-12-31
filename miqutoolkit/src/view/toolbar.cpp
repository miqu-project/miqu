#include "miqutoolkit/view/toolbar.hpp"
#include "miqutoolkit/core/config.hpp"

namespace miqu {

Toolbar::Toolbar() {
    set_orientation(Orientation::Horizontal);
    set_divider_spacing(6);
    set_padding(10, 6);
    set_gravity(Gravity::CenterVertical);
}

void Toolbar::draw(cairo_t* cr, const Rect& bounds) {
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
    auto cfg = Config::get();
    const auto& c = cfg->colors;
    bool had_bg = m_has_custom_bg;
    Color old_bg = m_background_color;
    if (!m_has_custom_bg) {
        m_background_color = c.surface_container_low;
        m_has_custom_bg = true;
    }
    LinearLayout::draw(cr, bounds);
    m_has_custom_bg = had_bg;
    m_background_color = old_bg;

    // Subtle bottom hairline
    cairo_save(cr);
    cairo_set_source_rgba(cr, c.outline_variant.r, c.outline_variant.g, c.outline_variant.b, 0.9);
    cairo_rectangle(cr, bounds.x, bounds.y + bounds.height - 1, bounds.width, 1);
    cairo_fill(cr);
    cairo_restore(cr);
}

} // namespace miqu
