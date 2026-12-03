#pragma once

#include <miqutoolkit/core/color.hpp>
#include <string>

namespace miqushot {

struct ShotConfig {
    std::string save_dir = "~/Pictures/Screenshots";
    std::string filename_format = "miqushot_%Y%m%d_%H%M%S.png";
    bool include_cursor = false;
    bool copy_on_save = false;
    bool notify_on_capture = true;
    bool show_magnifier = true;
    bool show_window_snap = true;
    double backdrop_opacity = 0.45;
    double default_stroke_width = 3.0;
    int pixelate_block_size = 12;
    miqu::Color default_annotation_color = miqu::Color::from_hex("#ff4757");

    // Theme tokens synced from miqutoolkit::Config
    miqu::Color surface;
    miqu::Color on_surface;
    miqu::Color surface_variant;
    miqu::Color primary;
    miqu::Color on_primary;
    miqu::Color outline;
    std::string font_family = "Sans";
    int font_size = 11;
    int corner_radius = 14;

    static ShotConfig& get();
    void load(const std::string& custom_path = "");
    void sync_theme();

private:
    ShotConfig() = default;
    std::string m_active_conf_path;
};

} // namespace miqushot
