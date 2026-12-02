#include "visualizer_view.hpp"

#include <algorithm>
#include <cerrno>
#include <cmath>
#include <complex>
#include <fcntl.h>
#include <unistd.h>
#include <vector>

namespace miqu {

namespace {

constexpr float kPi = 3.14159265358979323846f;

void fft_radix2(std::vector<std::complex<float>>& a) {
    const size_t n = a.size();
    for (size_t i = 1, j = 0; i < n; ++i) {
        size_t bit = n >> 1;
        for (; j & bit; bit >>= 1) {
            j ^= bit;
        }
        j ^= bit;
        if (i < j) std::swap(a[i], a[j]);
    }
    for (size_t len = 2; len <= n; len <<= 1) {
        float ang = -2.0f * kPi / static_cast<float>(len);
        std::complex<float> wlen(std::cos(ang), std::sin(ang));
        for (size_t i = 0; i < n; i += len) {
            std::complex<float> w(1.0f, 0.0f);
            for (size_t j = 0; j < len / 2; ++j) {
                std::complex<float> u = a[i + j];
                std::complex<float> v = a[i + j + len / 2] * w;
                a[i + j] = u + v;
                a[i + j + len / 2] = u - v;
                w *= wlen;
            }
        }
    }
}

void draw_rounded_rect(cairo_t* cr, double x, double y, double w, double h, double r) {
    if (w <= 0 || h <= 0) return;
    r = std::min({r, w * 0.5, h * 0.5});
    cairo_new_sub_path(cr);
    cairo_arc(cr, x + w - r, y + r, r, -kPi / 2.0, 0.0);
    cairo_arc(cr, x + w - r, y + h - r, r, 0.0, kPi / 2.0);
    cairo_arc(cr, x + r, y + h - r, r, kPi / 2.0, kPi);
    cairo_arc(cr, x + r, y + r, r, kPi, 1.5 * kPi);
    cairo_close_path(cr);
}

} // namespace

VisualizerView::VisualizerView(std::string fifo_path)
    : m_fifo_path(std::move(fifo_path)) {
    set_focusable(false);
}

VisualizerView::~VisualizerView() {
    close_fifo();
}

void VisualizerView::set_playing(bool playing) {
    if (m_playing == playing) return;
    m_playing = playing;
    if (m_playing) {
        ensure_fifo_open();
    }
    request_redraw();
}

bool VisualizerView::has_residual_energy() const {
    for (float v : m_bands) {
        if (v > 0.005f) return true;
    }
    for (float p : m_peaks) {
        if (p > 0.005f) return true;
    }
    return false;
}

void VisualizerView::cycle_mode() {
    switch (m_mode) {
        case VisualizerMode::Bars: m_mode = VisualizerMode::Mirrored; break;
        case VisualizerMode::Mirrored: m_mode = VisualizerMode::Waveform; break;
        case VisualizerMode::Waveform: m_mode = VisualizerMode::Bars; break;
    }
    request_redraw();
}

const char* VisualizerView::get_mode_name() const {
    switch (m_mode) {
        case VisualizerMode::Bars: return "Spectrum";
        case VisualizerMode::Mirrored: return "Mirrored";
        case VisualizerMode::Waveform: return "Waveform";
    }
    return "Spectrum";
}

void VisualizerView::ensure_fifo_open() {
    if (m_fifo_fd >= 0 || m_fifo_path.empty()) return;
    int fd = ::open(m_fifo_path.c_str(), O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd >= 0) {
        m_fifo_fd = fd;
    }
}

void VisualizerView::close_fifo() {
    if (m_fifo_fd >= 0) {
        ::close(m_fifo_fd);
        m_fifo_fd = -1;
    }
}

void VisualizerView::read_fifo_samples() {
    m_got_audio_this_tick = false;
    if (m_fifo_fd < 0) ensure_fifo_open();
    if (m_fifo_fd < 0) return;

    // 44100 Hz, 16-bit signed stereo = 4 bytes per frame.
    // Drain up to 16KB per tick so we always stay at the live edge.
    int16_t raw[4096];
    ssize_t last_bytes = 0;
    for (int iter = 0; iter < 4; ++iter) {
        ssize_t n = ::read(m_fifo_fd, raw, sizeof(raw));
        if (n > 0) {
            last_bytes = n;
            int frames = static_cast<int>(n / (2 * sizeof(int16_t)));
            for (int i = 0; i < frames; ++i) {
                float mono = (static_cast<float>(raw[i * 2]) + static_cast<float>(raw[i * 2 + 1])) * (0.5f / 32768.0f);
                m_pcm_ring[m_ring_pos] = mono;
                m_ring_pos = (m_ring_pos + 1) % kFftSize;
            }
            m_got_audio_this_tick = true;
            if (n < static_cast<ssize_t>(sizeof(raw))) break;
        } else if (n == 0) {
            close_fifo();
            break;
        } else {
            if (errno != EAGAIN && errno != EWOULDBLOCK) {
                close_fifo();
            }
            break;
        }
    }
    (void)last_bytes;
}

void VisualizerView::compute_spectrum() {
    std::vector<std::complex<float>> fft_buf(kFftSize);
    for (int i = 0; i < kFftSize; ++i) {
        float sample = m_pcm_ring[(m_ring_pos + i) % kFftSize];
        float hann = 0.5f * (1.0f - std::cos(2.0f * kPi * static_cast<float>(i) / static_cast<float>(kFftSize - 1)));
        fft_buf[i] = std::complex<float>(sample * hann, 0.0f);
    }
    fft_radix2(fft_buf);

    constexpr float kSampleRate = 44100.0f;
    constexpr float kMinFreq = 45.0f;
    constexpr float kMaxFreq = 14000.0f;
    const int nyquist_bin = kFftSize / 2;

    for (int b = 0; b < kBandCount; ++b) {
        float t0 = static_cast<float>(b) / static_cast<float>(kBandCount);
        float t1 = static_cast<float>(b + 1) / static_cast<float>(kBandCount);
        float f0 = kMinFreq * std::pow(kMaxFreq / kMinFreq, t0);
        float f1 = kMinFreq * std::pow(kMaxFreq / kMinFreq, t1);

        int bin0 = std::clamp(static_cast<int>(f0 * kFftSize / kSampleRate), 1, nyquist_bin - 1);
        int bin1 = std::clamp(static_cast<int>(std::ceil(f1 * kFftSize / kSampleRate)), bin0, nyquist_bin - 1);

        float mag_sum = 0.0f;
        int count = 0;
        for (int k = bin0; k <= bin1; ++k) {
            float m = std::abs(fft_buf[k]) / (static_cast<float>(kFftSize) * 0.25f);
            mag_sum += m;
            ++count;
        }
        float avg_mag = (count > 0) ? (mag_sum / static_cast<float>(count)) : 0.0f;
        // Slight high-frequency tilt + log compression
        float tilt = 1.0f + 1.4f * t0;
        float val = std::clamp(std::log1p(avg_mag * tilt * 14.0f) / std::log1p(14.0f), 0.0f, 1.0f);

        if (val > m_bands[b]) {
            m_bands[b] = m_bands[b] * 0.35f + val * 0.65f;
        } else {
            m_bands[b] = m_bands[b] * 0.78f + val * 0.22f;
        }

        if (m_bands[b] >= m_peaks[b]) {
            m_peaks[b] = m_bands[b];
            m_peak_vel[b] = 0.0f;
        } else {
            m_peak_vel[b] += 0.0045f;
            m_peaks[b] = std::max(0.0f, m_peaks[b] - m_peak_vel[b]);
        }
    }
}

void VisualizerView::decay_bands() {
    for (int i = 0; i < kBandCount; ++i) {
        m_bands[i] *= 0.82f;
        if (m_bands[i] < 0.002f) m_bands[i] = 0.0f;
        m_peaks[i] = std::max(0.0f, m_peaks[i] - 0.02f);
        m_peak_vel[i] = 0.0f;
    }
    for (float& s : m_pcm_ring) {
        s *= 0.80f;
    }
}

bool VisualizerView::tick() {
    if (m_playing) {
        read_fifo_samples();
        if (m_got_audio_this_tick) {
            compute_spectrum();
        } else {
            decay_bands();
        }
        request_redraw();
        return true;
    }

    if (has_residual_energy()) {
        decay_bands();
        request_redraw();
        return true;
    }
    return false;
}

bool VisualizerView::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (button == MouseButton::Left && pressed && bounds.contains(Point(lx, ly))) {
        cycle_mode();
        return true;
    }
    return View::on_mouse_button(lx, ly, button, pressed, bounds);
}

void VisualizerView::draw(cairo_t* cr, const Rect& bounds) {
    if (!cr || bounds.width <= 4 || bounds.height <= 4) return;
    auto config = Config::get();
    if (!config) return;

    const Color primary = config->colors.primary;
    const Color muted = config->colors.on_surface_variant;

    const double pad_x = 12.0;
    const double pad_y = 10.0;
    const double w = static_cast<double>(bounds.width) - 2.0 * pad_x;
    const double h = static_cast<double>(bounds.height) - 2.0 * pad_y;
    const double x0 = static_cast<double>(bounds.x) + pad_x;
    const double y0 = static_cast<double>(bounds.y) + pad_y;
    if (w <= 8 || h <= 8) return;

    if (m_mode == VisualizerMode::Waveform) {
        // Baseline
        cairo_set_source_rgba(cr, muted.r, muted.g, muted.b, 0.22);
        cairo_set_line_width(cr, 1.0);
        cairo_move_to(cr, x0, y0 + h * 0.5);
        cairo_line_to(cr, x0 + w, y0 + h * 0.5);
        cairo_stroke(cr);

        cairo_set_source_rgba(cr, primary.r, primary.g, primary.b, m_playing ? 0.90 : 0.40);
        cairo_set_line_width(cr, 2.0);
        cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
        cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);

        const int points = 128;
        for (int i = 0; i < points; ++i) {
            int idx = (m_ring_pos + (i * kFftSize) / points) % kFftSize;
            float s = std::clamp(m_pcm_ring[idx] * 1.8f, -1.0f, 1.0f);
            double px = x0 + (static_cast<double>(i) / static_cast<double>(points - 1)) * w;
            double py = y0 + h * 0.5 - static_cast<double>(s) * (h * 0.44);
            if (i == 0) cairo_move_to(cr, px, py);
            else cairo_line_to(cr, px, py);
        }
        cairo_stroke(cr);
        return;
    }

    const double slot = w / static_cast<double>(kBandCount);
    const double gap = std::max(2.0, slot * 0.28);
    const double bar_w = std::max(2.0, slot - gap);
    const double radius = std::min(bar_w * 0.5, 4.0);

    for (int i = 0; i < kBandCount; ++i) {
        double bx = x0 + static_cast<double>(i) * slot + gap * 0.5;
        double level = static_cast<double>(m_bands[i]);
        double bar_h = std::max(3.0, level * (h - 6.0));

        if (m_mode == VisualizerMode::Mirrored) {
            double cy = y0 + h * 0.5;
            double half_h = std::max(2.0, bar_h * 0.5);
            double alpha = 0.25 + 0.70 * level;
            cairo_set_source_rgba(cr, primary.r, primary.g, primary.b, alpha);
            draw_rounded_rect(cr, bx, cy - half_h, bar_w, half_h * 2.0, radius);
            cairo_fill(cr);
        } else {
            double by = y0 + h - bar_h;
            double alpha = 0.22 + 0.72 * level;
            cairo_set_source_rgba(cr, primary.r, primary.g, primary.b, alpha);
            draw_rounded_rect(cr, bx, by, bar_w, bar_h, radius);
            cairo_fill(cr);

            double peak_y = y0 + h - std::max(3.0, static_cast<double>(m_peaks[i]) * (h - 6.0)) - 3.0;
            if (m_peaks[i] > 0.04f) {
                cairo_set_source_rgba(cr, primary.r, primary.g, primary.b, 0.90);
                draw_rounded_rect(cr, bx, std::max(y0, peak_y), bar_w, 2.0, 1.0);
                cairo_fill(cr);
            }
        }
    }
}

} // namespace miqu
