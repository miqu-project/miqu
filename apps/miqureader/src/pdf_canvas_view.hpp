#pragma once

#include <miqupdf/miqupdf.hpp>
#include <miqutoolkit/miqutoolkit.hpp>

#include <cairo.h>
#include <cstdint>
#include <functional>
#include <list>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace miqu {

struct CachedPageBitmap {
    int page_index = -1;
    int width = 0;
    int height = 0;
    bool night_mode = false;
    std::vector<uint8_t> pixels;
    int stride = 0;
    cairo_surface_t* surface = nullptr;

    ~CachedPageBitmap() {
        if (surface) {
            cairo_surface_destroy(surface);
            surface = nullptr;
        }
    }
    CachedPageBitmap() = default;
    CachedPageBitmap(const CachedPageBitmap&) = delete;
    CachedPageBitmap& operator=(const CachedPageBitmap&) = delete;
};

struct PageLayout {
    double x = 0.0;
    double y = 0.0;
    double w = 0.0;
    double h = 0.0;
};

class PdfCanvasView : public View {
public:
    PdfCanvasView();
    ~PdfCanvasView() override;

    void set_document(std::shared_ptr<pdf::PdfDocument> doc,
                      std::vector<pdf::PdfPageSize> page_sizes);
    void clear_document();
    bool has_document() const { return m_doc != nullptr; }

    int get_page_count() const { return static_cast<int>(m_page_sizes.size()); }
    int get_current_page() const { return m_current_page; }
    void go_to_page(int page_index, bool reset_sub_offset = true);

    void set_single_page_mode(bool single);
    bool is_single_page_mode() const { return m_single_page; }

    void set_night_mode(bool night);
    bool is_night_mode() const { return m_night_mode; }

    void set_zoom(double zoom);
    double get_zoom() const { return m_zoom; }
    void zoom_in();
    void zoom_out();
    void fit_width();

    void set_search_matches(std::vector<pdf::PdfSearchMatch> matches, int active_index);
    void set_active_match_index(int active_index);
    void clear_search_matches();

    void set_selection(const pdf::PdfSelection& sel);
    void clear_selection();
    const std::string& get_selected_text() const { return m_selection.text; }

    void scroll_to_match(const pdf::PdfSearchMatch& match);
    void scroll_by(double dx, double dy);

    void set_colors(const Color& backdrop,
                    const Color& page_border,
                    const Color& accent,
                    const Color& on_surface_variant);

    void set_on_page_changed(std::function<void(int page_index, int total)> cb) {
        m_on_page_changed = std::move(cb);
    }
    void set_on_link_clicked(std::function<void(const pdf::PdfLink& link)> cb) {
        m_on_link_clicked = std::move(cb);
    }
    void set_on_selection_changed(std::function<void(const std::string& text)> cb) {
        m_on_selection_changed = std::move(cb);
    }
    void set_on_zoom_changed(std::function<void(double zoom)> cb) {
        m_on_zoom_changed = std::move(cb);
    }
    void set_render_dispatcher(std::function<void(std::function<void()>)> dispatcher) {
        m_render_dispatcher = std::move(dispatcher);
    }

    void draw(cairo_t* cr, const Rect& bounds) override;
    Size measure_size() const override { return Size(400, 400); }

    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    bool on_scroll_2d(double dx, double dy, uint32_t axis_source = 0) override;
    bool on_pinch_begin(int lx, int ly, uint32_t fingers) override;
    bool on_pinch_update(int lx, int ly, double scale, double dx, double dy) override;
    bool on_pinch_end(bool cancelled) override;
    bool on_key(const KeyPressEvent& event) override;

private:
    struct CacheKey {
        int page = -1;
        int w = 0;
        int h = 0;
        bool night = false;
        bool operator==(const CacheKey& o) const {
            return page == o.page && w == o.w && h == o.h && night == o.night;
        }
    };
    struct CacheKeyHash {
        size_t operator()(const CacheKey& k) const {
            size_t h = std::hash<int>{}(k.page);
            h ^= std::hash<int>{}(k.w) + 0x9e3779b9 + (h << 6) + (h >> 2);
            h ^= std::hash<int>{}(k.h) + 0x9e3779b9 + (h << 6) + (h >> 2);
            h ^= std::hash<bool>{}(k.night) + 0x9e3779b9 + (h << 6) + (h >> 2);
            return h;
        }
    };

    void rebuild_layout(const Rect& bounds);
    void clamp_scroll(const Rect& bounds);
    void update_current_page_from_scroll(const Rect& bounds);
    void clear_caches();
    void request_page_render(int page_index, int target_w, int target_h);
    std::shared_ptr<CachedPageBitmap> lookup_exact_or_fallback(int page_index, int target_w, int target_h);
    bool hit_test_page(int lx, int ly, const Rect& bounds, int& out_page, double& out_nx, double& out_ny);
    void ensure_links_loaded(int page_index);
    const pdf::PdfLink* find_link_at(int page_index, double nx, double ny);

    std::shared_ptr<pdf::PdfDocument> m_doc;
    std::vector<pdf::PdfPageSize> m_page_sizes;
    std::vector<PageLayout> m_layouts;
    double m_total_height = 0.0;
    double m_max_page_width = 0.0;
    int m_last_layout_w = -1;
    int m_last_layout_h = -1;
    double m_last_layout_zoom = -1.0;
    bool m_last_layout_single = false;
    int m_last_layout_page = -1;

    int m_current_page = 0;
    bool m_single_page = false;
    bool m_night_mode = false;
    double m_zoom = 1.0;
    double m_scroll_x = 0.0;
    double m_scroll_y = 0.0;
    uint64_t m_doc_generation = 0;

    static constexpr double kPageGap = 16.0;
    static constexpr double kOuterPad = 24.0;
    static constexpr size_t kMaxCachedPages = 16;

    // LRU bitmap cache (main thread only)
    std::list<CacheKey> m_lru_order;
    std::unordered_map<CacheKey, std::shared_ptr<CachedPageBitmap>, CacheKeyHash> m_bitmap_cache;
    std::unordered_map<CacheKey, bool, CacheKeyHash> m_in_flight;
    std::unordered_map<int, std::vector<pdf::PdfLink>> m_links_cache;

    // Search & Selection
    std::vector<pdf::PdfSearchMatch> m_matches;
    int m_active_match = -1;
    pdf::PdfSelection m_selection;

    // Pointer interaction
    bool m_panning = false;
    int m_drag_start_x = 0;
    int m_drag_start_y = 0;
    double m_drag_start_scroll_x = 0.0;
    double m_drag_start_scroll_y = 0.0;
    int m_last_mouse_x = 0;
    int m_last_mouse_y = 0;
    bool m_press_moved = false;
    bool m_selecting_text = false;
    int m_select_page = -1;
    double m_select_start_nx = 0.0;
    double m_select_start_ny = 0.0;

    // Pinch gesture
    bool m_pinch_active = false;
    double m_pinch_start_zoom = 1.0;

    // Theme tokens
    Color m_backdrop_color;
    Color m_border_color;
    Color m_accent_color;
    Color m_muted_color;

    // Callbacks
    std::function<void(int, int)> m_on_page_changed;
    std::function<void(const pdf::PdfLink&)> m_on_link_clicked;
    std::function<void(const std::string&)> m_on_selection_changed;
    std::function<void(double)> m_on_zoom_changed;
    std::function<void(std::function<void()>)> m_render_dispatcher;
};

} // namespace miqu
