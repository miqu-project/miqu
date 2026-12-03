#pragma once

#include <miqutoolkit/core/color.hpp>
#include <cstdint>
#include <string>

namespace miqupicker {

enum class ColorFormat {
    Hex = 0,
    Rgb,
    Rgba,
    Hsl,
    Hsv
};

struct PickerConfig {
    ColorFormat default_format = ColorFormat::Hex;
    bool uppercase_hex = true;
    int zoom_level = 10;     // pixel cell size in loupe (4..24)
    int grid_size = 15;      // odd number of pixels in loupe (7..25)
    bool copy_to_clipboard = true;
    bool notify_on_pick = true;
    bool persistent = false;

    // Theme tokens synced from miqutoolkit::Config
    miqu::Color surface;
    miqu::Color on_surface;
    miqu::Color surface_variant;
    miqu::Color primary;
    miqu::Color outline;
    std::string font_family = "Sans";
    int corner_radius = 14;

    static PickerConfig& get();
    void load(const std::string& custom_path = "");
    void sync_theme();

    static ColorFormat parse_format(const std::string& s);
    static std::string format_name(ColorFormat fmt);
    static std::string format_color(uint8_t r, uint8_t g, uint8_t b, ColorFormat fmt, bool uppercase_hex);

private:
    PickerConfig() = default;
};

} // namespace miqupicker
