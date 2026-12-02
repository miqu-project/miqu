#pragma once

#include <miqutoolkit/miqutoolkit.hpp>
#include <array>
#include <cstdint>
#include <string>

namespace miqu {

enum class VisualizerMode {
    Bars,
    Mirrored,
    Waveform,
};

class VisualizerView : public View {
public:
    explicit VisualizerView(std::string fifo_path = "/tmp/mpd.fifo");
    ~VisualizerView() override;

    void set_playing(bool playing);
    bool is_playing() const { return m_playing; }
    bool has_residual_energy() const;

    void cycle_mode();
    VisualizerMode get_mode() const { return m_mode; }
    const char* get_mode_name() const;

    // Advances audio read + smoothing; returns true if redraw was requested.
    bool tick();

    void draw(cairo_t* cr, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    Size measure_size() const override { return Size(320, 110); }
    Size measure_size(int) const override { return Size(320, 110); }

private:
    static constexpr int kFftSize = 512;
    static constexpr int kBandCount = 36;

    void ensure_fifo_open();
    void close_fifo();
    void read_fifo_samples();
    void compute_spectrum();
    void decay_bands();

    std::string m_fifo_path;
    int m_fifo_fd = -1;
    bool m_playing = false;
    VisualizerMode m_mode = VisualizerMode::Bars;

    std::array<float, kFftSize> m_pcm_ring{};
    int m_ring_pos = 0;
    std::array<float, kBandCount> m_bands{};
    std::array<float, kBandCount> m_peaks{};
    std::array<float, kBandCount> m_peak_vel{};
    bool m_got_audio_this_tick = false;
};

} // namespace miqu
