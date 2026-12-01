#pragma once

#include <miqutoolkit/miqutoolkit.hpp>
#include <algorithm>
#include <cstdint>
#include <memory>
#include <string>
#include <unordered_map>

namespace miqu {

inline std::unordered_map<std::string, bool>& monochrome_icon_cache() {
    static std::unordered_map<std::string, bool> cache;
    return cache;
}

inline void invalidate_monochrome_icon_cache() {
    monochrome_icon_cache().clear();
}

inline bool detect_monochrome_icon(ImageView& image, int sz, const std::string& icon_name) {
    if (icon_name.empty()) return false;
    if (icon_name.find("symbolic") != std::string::npos) {
        return true;
    }

    auto& cache = monochrome_icon_cache();
    if (auto it = cache.find(icon_name); it != cache.end()) {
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
    bool mono = (opaque_count > 0) && (max_chroma <= 28);
    if (cache.size() >= 512) {
        cache.clear();
    }
    cache[icon_name] = mono;
    return mono;
}

inline void draw_themed_icon(cairo_t* cr, ImageView& image, const Rect& dst,
                             const std::string& icon_name, bool& checked_mono, bool& is_mono,
                             const Color& tint_color, float native_alpha = 1.0f) {
    if (!checked_mono) {
        is_mono = detect_monochrome_icon(image, std::max(16, std::min(dst.width, dst.height)), icon_name);
        checked_mono = true;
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
        image.set_alpha(native_alpha);
        image.draw(cr, dst);
    }
}

class ThemedIconView : public View {
public:
    ThemedIconView() {
        m_image.set_fit_mode(FitMode::Contain);
        m_image.set_quality_mode(ImageQuality::FullOriginal);
    }

    void set_source(std::string source) {
        if (m_source != source) {
            m_source = std::move(source);
            m_image.set_image_resource(m_source);
            m_checked_mono = false;
            m_is_mono = false;
            request_redraw();
        }
    }

    void set_target_size(int sz) {
        if (m_size != sz) {
            m_size = sz;
            m_image.set_target_size(sz);
            request_redraw();
        }
    }

    void set_fit_mode(FitMode mode) {
        m_image.set_fit_mode(mode);
    }

    void set_alpha(float alpha) {
        m_alpha = std::clamp(alpha, 0.0f, 1.0f);
        request_redraw();
    }

    void invalidate_cache() {
        m_checked_mono = false;
        m_is_mono = false;
        m_image.invalidate_surface_cache();
        request_redraw();
    }

    Size measure_size() const override {
        return Size(m_size, m_size);
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0 || m_source.empty()) return;
        auto config = Config::get();
        Color base = config ? config->colors.on_surface : Color(0.92f, 0.92f, 0.95f);
        Color tint = base.with_alpha(0.92f * m_alpha);
        int sz = std::min({m_size, bounds.width, bounds.height});
        int ix = bounds.x + (bounds.width - sz) / 2;
        int iy = bounds.y + (bounds.height - sz) / 2;
        draw_themed_icon(cr, m_image, Rect(ix, iy, sz, sz), m_source, m_checked_mono, m_is_mono, tint, m_alpha);
    }

private:
    ImageView m_image;
    std::string m_source;
    int m_size = 20;
    float m_alpha = 1.0f;
    bool m_checked_mono = false;
    bool m_is_mono = false;
};

inline std::shared_ptr<ThemedIconView> make_themed_icon(const std::string& source, int size, float alpha = 1.0f) {
    auto view = std::make_shared<ThemedIconView>();
    view->set_source(source);
    view->set_target_size(size);
    view->set_alpha(alpha);
    return view;
}

} // namespace miqu
