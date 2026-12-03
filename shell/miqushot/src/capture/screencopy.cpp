#include "screencopy.hpp"
#include "wlr-screencopy-unstable-v1-client-protocol.h"
#include <miqutoolkit/system/output_manager.hpp>

#include <algorithm>
#include <cstring>
#include <iostream>
#include <sys/mman.h>
#include <unistd.h>

namespace miqushot {

namespace {

struct ShmBufferGuard {
    int fd = -1;
    void* data = MAP_FAILED;
    size_t size = 0;
    struct wl_shm_pool* pool = nullptr;
    struct wl_buffer* buffer = nullptr;

    ~ShmBufferGuard() {
        if (buffer) wl_buffer_destroy(buffer);
        if (pool) wl_shm_pool_destroy(pool);
        if (data != MAP_FAILED && data != nullptr) munmap(data, size);
        if (fd >= 0) close(fd);
    }
};

struct FrameCaptureState {
    struct wl_shm* shm = nullptr;
    struct zwlr_screencopy_frame_v1* frame = nullptr;
    uint32_t format = 0;
    uint32_t width = 0;
    uint32_t height = 0;
    uint32_t stride = 0;
    uint32_t flags = 0;
    bool has_shm_info = false;
    bool copy_sent = false;
    bool done = false;
    bool failed = false;
    ShmBufferGuard shm_guard;
};

bool is_supported_shm_format(uint32_t fmt) {
    switch (fmt) {
        case WL_SHM_FORMAT_ARGB8888:
        case WL_SHM_FORMAT_XRGB8888:
        case WL_SHM_FORMAT_ABGR8888:
        case WL_SHM_FORMAT_XBGR8888:
        case WL_SHM_FORMAT_BGRX8888:
        case WL_SHM_FORMAT_RGBX8888:
            return true;
        default:
            return false;
    }
}

void trigger_copy(FrameCaptureState* st) {
    if (st->copy_sent || !st->has_shm_info || !st->shm) return;
    st->copy_sent = true;

    size_t size = static_cast<size_t>(st->stride) * st->height;
    int fd = memfd_create("miqushot-shm", MFD_CLOEXEC);
    if (fd < 0 || ftruncate(fd, static_cast<off_t>(size)) < 0) {
        if (fd >= 0) close(fd);
        st->failed = true;
        st->done = true;
        return;
    }

    void* data = mmap(nullptr, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (data == MAP_FAILED) {
        close(fd);
        st->failed = true;
        st->done = true;
        return;
    }

    st->shm_guard.fd = fd;
    st->shm_guard.data = data;
    st->shm_guard.size = size;
    st->shm_guard.pool = wl_shm_create_pool(st->shm, fd, static_cast<int32_t>(size));
    st->shm_guard.buffer = wl_shm_pool_create_buffer(
        st->shm_guard.pool, 0,
        static_cast<int32_t>(st->width),
        static_cast<int32_t>(st->height),
        static_cast<int32_t>(st->stride),
        st->format
    );

    zwlr_screencopy_frame_v1_copy(st->frame, st->shm_guard.buffer);
}

void frame_handle_buffer(void* data, struct zwlr_screencopy_frame_v1* frame,
                         uint32_t format, uint32_t width, uint32_t height, uint32_t stride) {
    auto* st = static_cast<FrameCaptureState*>(data);
    if (!st->has_shm_info && is_supported_shm_format(format)) {
        st->format = format;
        st->width = width;
        st->height = height;
        st->stride = stride;
        st->has_shm_info = true;
    }
    // For protocol version < 3, buffer_done is never sent; copy immediately.
    if (zwlr_screencopy_frame_v1_get_version(frame) < 3) {
        trigger_copy(st);
    }
}

void frame_handle_flags(void* data, struct zwlr_screencopy_frame_v1*, uint32_t flags) {
    auto* st = static_cast<FrameCaptureState*>(data);
    st->flags = flags;
}

void frame_handle_ready(void* data, struct zwlr_screencopy_frame_v1*,
                        uint32_t, uint32_t, uint32_t) {
    auto* st = static_cast<FrameCaptureState*>(data);
    st->done = true;
}

void frame_handle_failed(void* data, struct zwlr_screencopy_frame_v1*) {
    auto* st = static_cast<FrameCaptureState*>(data);
    st->failed = true;
    st->done = true;
}

void frame_handle_damage(void*, struct zwlr_screencopy_frame_v1*,
                         uint32_t, uint32_t, uint32_t, uint32_t) {}

void frame_handle_linux_dmabuf(void*, struct zwlr_screencopy_frame_v1*,
                               uint32_t, uint32_t, uint32_t) {}

void frame_handle_buffer_done(void* data, struct zwlr_screencopy_frame_v1*) {
    auto* st = static_cast<FrameCaptureState*>(data);
    if (!st->has_shm_info) {
        st->failed = true;
        st->done = true;
        return;
    }
    trigger_copy(st);
}

const struct zwlr_screencopy_frame_v1_listener kFrameListener = {
    .buffer = frame_handle_buffer,
    .flags = frame_handle_flags,
    .ready = frame_handle_ready,
    .failed = frame_handle_failed,
    .damage = frame_handle_damage,
    .linux_dmabuf = frame_handle_linux_dmabuf,
    .buffer_done = frame_handle_buffer_done,
};

CairoSurfacePtr convert_shm_to_cairo(const FrameCaptureState& st) {
    int w = static_cast<int>(st.width);
    int h = static_cast<int>(st.height);
    CairoSurfacePtr surf(cairo_image_surface_create(CAIRO_FORMAT_ARGB32, w, h));
    if (cairo_surface_status(surf.get()) != CAIRO_STATUS_SUCCESS) {
        return nullptr;
    }

    cairo_surface_flush(surf.get());
    uint8_t* dst_base = cairo_image_surface_get_data(surf.get());
    int dst_stride = cairo_image_surface_get_stride(surf.get());
    const uint8_t* src_base = static_cast<const uint8_t*>(st.shm_guard.data);
    bool y_invert = (st.flags & ZWLR_SCREENCOPY_FRAME_V1_FLAGS_Y_INVERT) != 0;

    for (int y = 0; y < h; ++y) {
        int src_y = y_invert ? (h - 1 - y) : y;
        const uint32_t* src_row = reinterpret_cast<const uint32_t*>(src_base + static_cast<size_t>(src_y) * st.stride);
        uint32_t* dst_row = reinterpret_cast<uint32_t*>(dst_base + static_cast<size_t>(y) * dst_stride);

        if (st.format == WL_SHM_FORMAT_ARGB8888 || st.format == WL_SHM_FORMAT_XRGB8888) {
            for (int x = 0; x < w; ++x) {
                dst_row[x] = src_row[x] | 0xFF000000u;
            }
        } else if (st.format == WL_SHM_FORMAT_ABGR8888 || st.format == WL_SHM_FORMAT_XBGR8888) {
            for (int x = 0; x < w; ++x) {
                uint32_t p = src_row[x];
                uint32_t r = p & 0xFFu;
                uint32_t g = (p >> 8) & 0xFFu;
                uint32_t b = (p >> 16) & 0xFFu;
                dst_row[x] = 0xFF000000u | (r << 16) | (g << 8) | b;
            }
        } else if (st.format == WL_SHM_FORMAT_BGRX8888) {
            for (int x = 0; x < w; ++x) {
                uint32_t p = src_row[x];
                uint32_t b = (p >> 8) & 0xFFu;
                uint32_t g = (p >> 16) & 0xFFu;
                uint32_t r = (p >> 24) & 0xFFu;
                dst_row[x] = 0xFF000000u | (r << 16) | (g << 8) | b;
            }
        } else if (st.format == WL_SHM_FORMAT_RGBX8888) {
            for (int x = 0; x < w; ++x) {
                uint32_t p = src_row[x];
                uint32_t r = (p >> 8) & 0xFFu;
                uint32_t g = (p >> 16) & 0xFFu;
                uint32_t b = (p >> 24) & 0xFFu;
                dst_row[x] = 0xFF000000u | (r << 16) | (g << 8) | b;
            }
        }
    }

    cairo_surface_mark_dirty(surf.get());
    return surf;
}

} // namespace

ScreenCapturer::ScreenCapturer(struct wl_display* display, struct wl_shm* shm)
    : m_display(display), m_shm(shm) {
    if (!m_display) return;

    m_registry = wl_display_get_registry(m_display);
    static const struct wl_registry_listener reg_listener = {
        .global = [](void* data, struct wl_registry* reg, uint32_t name,
                     const char* iface, uint32_t version) {
            auto* self = static_cast<ScreenCapturer*>(data);
            if (std::strcmp(iface, zwlr_screencopy_manager_v1_interface.name) == 0) {
                self->m_screencopy_mgr = static_cast<struct zwlr_screencopy_manager_v1*>(
                    wl_registry_bind(reg, name, &zwlr_screencopy_manager_v1_interface, std::min(version, 3u))
                );
            }
        },
        .global_remove = [](void*, struct wl_registry*, uint32_t) {}
    };
    wl_registry_add_listener(m_registry, &reg_listener, this);
    wl_display_roundtrip(m_display);
    wl_display_roundtrip(m_display);
}

ScreenCapturer::~ScreenCapturer() {
    if (m_screencopy_mgr) zwlr_screencopy_manager_v1_destroy(m_screencopy_mgr);
    if (m_registry) wl_registry_destroy(m_registry);
}

std::optional<CapturedOutput> ScreenCapturer::capture_single_output(
    const std::string& name,
    int lx, int ly, int lw, int lh,
    int scale, int transform,
    struct wl_output* wl_out,
    bool include_cursor
) {
    if (!m_screencopy_mgr || !m_shm || !wl_out) return std::nullopt;

    FrameCaptureState st;
    st.shm = m_shm;
    st.frame = zwlr_screencopy_manager_v1_capture_output(
        m_screencopy_mgr, include_cursor ? 1 : 0, wl_out
    );
    if (!st.frame) return std::nullopt;

    zwlr_screencopy_frame_v1_add_listener(st.frame, &kFrameListener, &st);

    while (!st.done && wl_display_dispatch(m_display) != -1) {}

    std::optional<CapturedOutput> result;
    if (st.done && !st.failed && st.shm_guard.data != MAP_FAILED) {
        auto surf = convert_shm_to_cairo(st);
        if (surf) {
            CapturedOutput out;
            out.name = name;
            out.logical_x = lx;
            out.logical_y = ly;
            out.scale = scale > 0 ? scale : 1;
            out.transform = transform;
            out.pixel_w = static_cast<int>(st.width);
            out.pixel_h = static_cast<int>(st.height);
            out.logical_w = lw > 0 ? lw : (out.pixel_w / out.scale);
            out.logical_h = lh > 0 ? lh : (out.pixel_h / out.scale);
            out.wl_output = wl_out;
            out.surface = std::move(surf);
            result = std::move(out);
        }
    }

    zwlr_screencopy_frame_v1_destroy(st.frame);
    return result;
}

std::vector<CapturedOutput> ScreenCapturer::capture_all_outputs(bool include_cursor) {
    std::vector<CapturedOutput> results;
    auto outputs = miqu::OutputManager::get()->get_outputs();
    for (const auto& info : outputs) {
        if (!info.wl_output) continue;
        int lw = info.width / (info.scale > 0 ? info.scale : 1);
        int lh = info.height / (info.scale > 0 ? info.scale : 1);
        auto cap = capture_single_output(
            info.name, info.x, info.y, lw, lh,
            info.scale, info.transform, info.wl_output, include_cursor
        );
        if (cap) {
            results.push_back(std::move(*cap));
        }
    }
    return results;
}

std::optional<CapturedOutput> ScreenCapturer::capture_output_by_name(
    const std::string& name, bool include_cursor
) {
    auto outputs = miqu::OutputManager::get()->get_outputs();
    for (const auto& info : outputs) {
        if (info.name == name && info.wl_output) {
            int lw = info.width / (info.scale > 0 ? info.scale : 1);
            int lh = info.height / (info.scale > 0 ? info.scale : 1);
            return capture_single_output(
                info.name, info.x, info.y, lw, lh,
                info.scale, info.transform, info.wl_output, include_cursor
            );
        }
    }
    return std::nullopt;
}

CairoSurfacePtr ScreenCapturer::composite_region(
    const std::vector<CapturedOutput>& outputs,
    int logical_x,
    int logical_y,
    int logical_w,
    int logical_h
) {
    if (logical_w <= 0 || logical_h <= 0 || outputs.empty()) return nullptr;

    int max_scale = 1;
    for (const auto& o : outputs) {
        if (o.logical_x < logical_x + logical_w && o.logical_x + o.logical_w > logical_x &&
            o.logical_y < logical_y + logical_h && o.logical_y + o.logical_h > logical_y) {
            max_scale = std::max(max_scale, o.scale);
        }
    }

    int out_pw = logical_w * max_scale;
    int out_ph = logical_h * max_scale;
    CairoSurfacePtr dst(cairo_image_surface_create(CAIRO_FORMAT_ARGB32, out_pw, out_ph));
    if (cairo_surface_status(dst.get()) != CAIRO_STATUS_SUCCESS) return nullptr;

    CairoPtr cr(cairo_create(dst.get()));
    cairo_set_source_rgb(cr.get(), 0.0, 0.0, 0.0);
    cairo_paint(cr.get());

    for (const auto& o : outputs) {
        if (!o.surface) continue;
        if (o.logical_x >= logical_x + logical_w || o.logical_x + o.logical_w <= logical_x ||
            o.logical_y >= logical_y + logical_h || o.logical_y + o.logical_h <= logical_y) {
            continue;
        }
        cairo_save(cr.get());
        double scale_x = static_cast<double>(o.logical_w) / std::max(1, o.pixel_w);
        double scale_y = static_cast<double>(o.logical_h) / std::max(1, o.pixel_h);
        cairo_scale(cr.get(), max_scale, max_scale);
        cairo_translate(cr.get(), o.logical_x - logical_x, o.logical_y - logical_y);
        cairo_scale(cr.get(), scale_x, scale_y);
        cairo_set_source_surface(cr.get(), o.surface.get(), 0, 0);
        cairo_pattern_set_filter(cairo_get_source(cr.get()), CAIRO_FILTER_BILINEAR);
        cairo_paint(cr.get());
        cairo_restore(cr.get());
    }

    return dst;
}

CairoSurfacePtr ScreenCapturer::composite_all(
    const std::vector<CapturedOutput>& outputs,
    int& out_min_x,
    int& out_min_y
) {
    if (outputs.empty()) return nullptr;
    int min_x = outputs[0].logical_x;
    int min_y = outputs[0].logical_y;
    int max_x = outputs[0].logical_x + outputs[0].logical_w;
    int max_y = outputs[0].logical_y + outputs[0].logical_h;

    for (size_t i = 1; i < outputs.size(); ++i) {
        min_x = std::min(min_x, outputs[i].logical_x);
        min_y = std::min(min_y, outputs[i].logical_y);
        max_x = std::max(max_x, outputs[i].logical_x + outputs[i].logical_w);
        max_y = std::max(max_y, outputs[i].logical_y + outputs[i].logical_h);
    }

    out_min_x = min_x;
    out_min_y = min_y;
    return composite_region(outputs, min_x, min_y, max_x - min_x, max_y - min_y);
}

bool ScreenCapturer::sample_pixel(
    const std::vector<CapturedOutput>& outputs,
    int logical_x,
    int logical_y,
    uint8_t& r,
    uint8_t& g,
    uint8_t& b
) {
    for (const auto& o : outputs) {
        if (!o.surface) continue;
        if (logical_x >= o.logical_x && logical_x < o.logical_x + o.logical_w &&
            logical_y >= o.logical_y && logical_y < o.logical_y + o.logical_h) {
            int px = static_cast<int>((static_cast<double>(logical_x - o.logical_x) / std::max(1, o.logical_w)) * o.pixel_w);
            int py = static_cast<int>((static_cast<double>(logical_y - o.logical_y) / std::max(1, o.logical_h)) * o.pixel_h);
            px = std::clamp(px, 0, o.pixel_w - 1);
            py = std::clamp(py, 0, o.pixel_h - 1);

            cairo_surface_flush(o.surface.get());
            const uint8_t* data = cairo_image_surface_get_data(o.surface.get());
            int stride = cairo_image_surface_get_stride(o.surface.get());
            const uint32_t* row = reinterpret_cast<const uint32_t*>(data + static_cast<size_t>(py) * stride);
            uint32_t pixel = row[px];
            r = static_cast<uint8_t>((pixel >> 16) & 0xFFu);
            g = static_cast<uint8_t>((pixel >> 8) & 0xFFu);
            b = static_cast<uint8_t>(pixel & 0xFFu);
            return true;
        }
    }
    return false;
}

} // namespace miqushot
