#pragma once

#include <cairo.h>
#include <wayland-client.h>
#include <cstdint>
#include <memory>
#include <optional>
#include <string>
#include <vector>

struct ext_image_copy_capture_manager_v1;
struct ext_output_image_capture_source_manager_v1;

namespace miqushot {

struct CairoSurfaceDeleter {
    void operator()(cairo_surface_t* s) const {
        if (s) cairo_surface_destroy(s);
    }
};
using CairoSurfacePtr = std::unique_ptr<cairo_surface_t, CairoSurfaceDeleter>;

struct CairoDeleter {
    void operator()(cairo_t* cr) const {
        if (cr) cairo_destroy(cr);
    }
};
using CairoPtr = std::unique_ptr<cairo_t, CairoDeleter>;

struct CapturedOutput {
    std::string name;
    int logical_x = 0;
    int logical_y = 0;
    int logical_w = 0;
    int logical_h = 0;
    int pixel_w = 0;
    int pixel_h = 0;
    int scale = 1;
    int transform = 0;
    struct wl_output* wl_output = nullptr;
    CairoSurfacePtr surface; // CAIRO_FORMAT_ARGB32, top-down, opaque alpha
};

class ScreenCapturer {
public:
    ScreenCapturer(struct wl_display* display, struct wl_shm* shm);
    ~ScreenCapturer();

    ScreenCapturer(const ScreenCapturer&) = delete;
    ScreenCapturer& operator=(const ScreenCapturer&) = delete;

    bool is_supported() const { return m_capture_mgr != nullptr && m_source_mgr != nullptr; }

    std::vector<CapturedOutput> capture_all_outputs(bool include_cursor);
    std::optional<CapturedOutput> capture_output_by_name(const std::string& name, bool include_cursor);

    /// Composite a global logical rectangle across all captured outputs into a single ARGB32 surface.
    static CairoSurfacePtr composite_region(
        const std::vector<CapturedOutput>& outputs,
        int logical_x,
        int logical_y,
        int logical_w,
        int logical_h
    );

    /// Composite all outputs into a single full-desktop ARGB32 surface and return its global origin.
    static CairoSurfacePtr composite_all(
        const std::vector<CapturedOutput>& outputs,
        int& out_min_x,
        int& out_min_y
    );

    /// Sample an exact RGB pixel at global logical coordinates.
    static bool sample_pixel(
        const std::vector<CapturedOutput>& outputs,
        int logical_x,
        int logical_y,
        uint8_t& r,
        uint8_t& g,
        uint8_t& b
    );

private:
    std::optional<CapturedOutput> capture_single_output(
        const std::string& name,
        int lx, int ly, int lw, int lh,
        int scale, int transform,
        struct wl_output* wl_out,
        bool include_cursor
    );

    struct wl_display* m_display = nullptr;
    struct wl_shm* m_shm = nullptr;
    struct wl_registry* m_registry = nullptr;
    struct ext_image_copy_capture_manager_v1* m_capture_mgr = nullptr;
    struct ext_output_image_capture_source_manager_v1* m_source_mgr = nullptr;
};

} // namespace miqushot
