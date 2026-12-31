#pragma once

#include "miqutoolkit/core/color.hpp"
#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <utility>
#include <vector>

namespace miqu {

class Config {
public:
    struct Colors {
        Color background = Color::from_hex("#fff7fc80");
        Color on_background = Color::from_hex("#201923");
        Color surface = Color::from_hex("#fff7fc");
        Color on_surface = Color::from_hex("#000000");
        Color surface_variant = Color::from_hex("#ebdfed");
        Color on_surface_variant = Color::from_hex("#312a35");
        Color primary = Color::from_hex("#540081");
        Color on_primary = Color::from_hex("#ffffff");
        Color primary_container = Color::from_hex("#9b00ea");
        Color on_primary_container = Color::from_hex("#ffffff");
        Color outline = Color::from_hex("#d8ccd9");
        Color outline_variant = Color::from_hex("#e4d7e5");
        Color backdrop = Color::from_hex("#00000080");
        // Extended semantic palette tokens (append-only for compatibility)
        Color secondary = Color::from_hex("#665a6f");
        Color on_secondary = Color::from_hex("#ffffff");
        Color secondary_container = Color::from_hex("#ede0f5");
        Color on_secondary_container = Color::from_hex("#221829");
        Color error = Color::from_hex("#d93025");
        Color on_error = Color::from_hex("#ffffff");
        Color error_container = Color::from_hex("#fadbd8");
        Color on_error_container = Color::from_hex("#5a120d");
        Color success = Color::from_hex("#15803d");
        Color warning = Color::from_hex("#b45309");
        Color info = Color::from_hex("#0369a1");
        Color surface_container_low = Color::from_hex("#fbf3f9");
        Color surface_container = Color::from_hex("#f4ebf4");
        Color surface_container_high = Color::from_hex("#ece1ee");
        Color shadow = Color::from_hex("#00000040");
        Color scrim = Color::from_hex("#00000066");
        Color focus_ring = Color::from_hex("#54008180");
    } colors;

    struct Metrics {
        int corner_radius = 18;
        int border_width = 1;
        std::string icon_theme = "hicolor";
        std::string font_family = "Sans";
        int font_size = 11;
        int h1_size = 20;
        int h2_size = 15;
        int h3_size = 13;
        int caption_size = 10;
        double card_elevation = 1.0;
        float tooltip_opacity = 0.90f;
        double tooltip_elevation = 1.5;
        // Extended motion tokens (append-only)
        bool animation_enabled = true;
        int animation_duration_ms = 180;
    } metrics;

    static std::shared_ptr<Config> get();
    bool load_from_file(const std::string& path);
    void init_toolkit_defaults();
    void set_colors(const Colors& new_colors) { colors = new_colors; }
    void set_metrics(const Metrics& new_metrics) { metrics = new_metrics; }

    const std::vector<std::string>& get_loaded_files() const { return m_loaded_files; }
    void add_change_listener(std::function<void()> listener) {
        if (!listener) return;
        m_change_listeners.emplace_back(m_next_listener_id++, std::move(listener));
    }
    uint64_t add_managed_change_listener(std::function<void()> listener) {
        if (!listener) return 0;
        uint64_t id = m_next_listener_id++;
        m_change_listeners.emplace_back(id, std::move(listener));
        return id;
    }
    void remove_change_listener(uint64_t id);
    void notify_changed();

    static std::string init_user_config(
        const std::string& app_name,
        const std::string& main_file = "",
        const std::vector<std::string>& additional_files = {}
    );

private:
    std::string m_app_config_file;
    std::vector<std::string> m_loaded_files;
    std::vector<std::pair<uint64_t, std::function<void()>>> m_change_listeners;
    uint64_t m_next_listener_id = 1;
};

} // namespace miqu

