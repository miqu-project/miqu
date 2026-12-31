#include "screencopy.hpp"
#include "ext-image-copy-capture-v1-client-protocol.h"
#include "ext-image-capture-source-v1-client-protocol.h"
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
    struct ext_image_copy_capture_session_v1* session = nullptr;
    struct ext_image_copy_capture_frame_v1* frame = nullptr;
    uint32_t format = 0;
    uint32_t width = 0;
    uint32_t height = 0;
    uint32_t stride = 0;
    uint32_t frame_transform = WL_OUTPUT_TRANSFORM_NORMAL;
    bool has_size = false;
    bool has_shm_format = false;
    bool constraints_done = false;
    bool capture_sent = false;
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

void frame_handle_transform(void* data, struct ext_image_copy_capture_frame_v1*, uint32_t transform) {
    auto* st = static_cast<FrameCaptureState*>(data);
    st->frame_transform = transform;
}

void frame_handle_damage(void*, struct ext_image_copy_capture_frame_v1*,
                         int32_t, int32_t, int32_t, int32_t) {}

void frame_handle_presentation_time(void*, struct ext_image_copy_capture_frame_v1*,
                                    uint32_t, uint32_t, uint32_t) {}

void frame_handle_ready(void* data, struct ext_image_copy_capture_frame_v1*) {
    auto* st = static_cast<FrameCaptureState*>(data);
    st->done = true;
}

void frame_handle_failed(void* data, struct ext_image_copy_capture_frame_v1*, uint32_t) {
    auto* st = static_cast<FrameCaptureState*>(data);
    st->failed = true;
    st->done = true;
}

const struct ext_image_copy_capture_frame_v1_listener kFrameListener = {
    .transform = frame_handle_transform,
    .damage = frame_handle_damage,
    .presentation_time = frame_handle_presentation_time,
    .ready = frame_handle_ready,
    .failed = frame_handle_failed,
};

void trigger_capture(FrameCaptureState* st) {
    if (st->capture_sent || !st->has_size || !st->has_shm_format || !st->shm || !st->session) return;
    if (st->width == 0 || st->height == 0) {
        st->failed = true;
        st->done = true;
        return;
    }
    st->capture_sent = true;
    st->stride = st->width * 4;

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

    st->frame = ext_image_copy_capture_session_v1_create_frame(st->session);
    if (!st->frame) {
        st->failed = true;
        st->done = true;
        return;
    }
    ext_image_copy_capture_frame_v1_add_listener(st->frame, &kFrameListener, st);
    ext_image_copy_capture_frame_v1_attach_buffer(st->frame, st->shm_guard.buffer);
    ext_image_copy_capture_frame_v1_damage_buffer(
        st->frame, 0, 0, static_cast<int32_t>(st->width), static_cast<int32_t>(st->height)
    );
    ext_image_copy_capture_frame_v1_capture(st->frame);
}

void session_handle_buffer_size(void* data, struct ext_image_copy_capture_session_v1*,
                                uint32_t width, uint32_t height) {
    auto* st = static_cast<FrameCaptureState*>(data);
    st->width = width;
    st->height = height;
    st->has_size = true;
}

void session_handle_shm_format(void* data, struct ext_image_copy_capture_session_v1*,
                               uint32_t format) {
    auto* st = static_cast<FrameCaptureState*>(data);
    if (!st->has_shm_format && is_supported_shm_format(format)) {
        st->format = format;
        st->has_shm_format = true;
    }
}

void session_handle_dmabuf_device(void*, struct ext_image_copy_capture_session_v1*,
                                  struct wl_array*) {}

void session_handle_dmabuf_format(void*, struct ext_image_copy_capture_session_v1*,
                                  uint32_t, struct wl_array*) {}

void session_handle_done(void* data, struct ext_image_copy_capture_session_v1*) {
    auto* st = static_cast<FrameCaptureState*>(data);
    st->constraints_done = true;
    if (!st->has_size || !st->has_shm_format) {
        st->failed = true;
        st->done = true;
        return;
    }
    trigger_capture(st);
}

void session_handle_stopped(void* data, struct ext_image_copy_capture_session_v1*) {
    auto* st = static_cast<FrameCaptureState*>(data);
    if (!st->done) {
        st->failed = true;
        st->done = true;
    }
}

const struct ext_image_copy_capture_session_v1_listener kSessionListener = {
    .buffer_size = session_handle_buffer_size,
    .shm_format = session_handle_shm_format,
    .dmabuf_device = session_handle_dmabuf_device,
    .dmabuf_format = session_handle_dmabuf_format,
    .done = session_handle_done,
    .stopped = session_handle_stopped,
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
    bool y_invert = (st.frame_transform == WL_OUTPUT_TRANSFORM_FLIPPED_180);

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
            // Little-endian memory bytes: [X, R, G, B] -> 0xBBGGRRXX
            for (int x = 0; x < w; ++x) {
                uint32_t p = src_row[x];
                uint32_t r = (p >> 8) & 0xFFu;
                uint32_t g = (p >> 16) & 0xFFu;
                uint32_t b = (p >> 24) & 0xFFu;
                dst_row[x] = 0xFF000000u | (r << 16) | (g << 8) | b;
            }
        } else if (st.format == WL_SHM_FORMAT_RGBX8888) {
            // Little-endian memory bytes: [X, B, G, R] -> 0xRRGGBBXX
            for (int x = 0; x < w; ++x) {
                uint32_t p = src_row[x];
                uint32_t b = (p >> 8) & 0xFFu;
                uint32_t g = (p >> 16) & 0xFFu;
                uint32_t r = (p >> 24) & 0xFFu;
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
            if (std::strcmp(iface, ext_image_copy_capture_manager_v1_interface.name) == 0) {
                self->m_capture_mgr = static_cast<struct ext_image_copy_capture_manager_v1*>(
                    wl_registry_bind(reg, name, &ext_image_copy_capture_manager_v1_interface, std::min(version, 1u))
                );
            } else if (std::strcmp(iface, ext_output_image_capture_source_manager_v1_interface.name) == 0) {
                self->m_source_mgr = static_cast<struct ext_output_image_capture_source_manager_v1*>(
                    wl_registry_bind(reg, name, &ext_output_image_capture_source_manager_v1_interface, std::min(version, 1u))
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
    if (m_source_mgr) ext_output_image_capture_source_manager_v1_destroy(m_source_mgr);
    if (m_capture_mgr) ext_image_copy_capture_manager_v1_destroy(m_capture_mgr);
    if (m_registry) wl_registry_destroy(m_registry);
}

std::optional<CapturedOutput> ScreenCapturer::capture_single_output(
    const std::string& name,
    int lx, int ly, int lw, int lh,
    int scale, int transform,
    struct wl_output* wl_out,
    bool include_cursor
) {
    if (!m_capture_mgr || !m_source_mgr || !m_shm || !wl_out) return std::nullopt;

    struct ext_image_capture_source_v1* source =
        ext_output_image_capture_source_manager_v1_create_source(m_source_mgr, wl_out);
    if (!source) return std::nullopt;

    uint32_t options = include_cursor ? EXT_IMAGE_COPY_CAPTURE_MANAGER_V1_OPTIONS_PAINT_CURSORS : 0;
    struct ext_image_copy_capture_session_v1* session =
        ext_image_copy_capture_manager_v1_create_session(m_capture_mgr, source, options);
    if (!session) {
        ext_image_capture_source_v1_destroy(source);
        return std::nullopt;
    }

    FrameCaptureState st;
    st.shm = m_shm;
    st.session = session;
    ext_image_copy_capture_session_v1_add_listener(session, &kSessionListener, &st);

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

    if (st.frame) ext_image_copy_capture_frame_v1_destroy(st.frame);
    ext_image_copy_capture_session_v1_destroy(session);
    ext_image_capture_source_v1_destroy(source);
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
