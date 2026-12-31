#include "miller_view.hpp"
#include "preview_common.hpp"

#include <miqulocation/miqulocation.hpp>
#include <miqutoolkit/core/string_utils.hpp>

#include <iomanip>
#include <mutex>
#include <sstream>

namespace miqu {

namespace {

struct SharedLocationState {
    bool loaded = false;
    miqulocation::LocationConfig cfg;
    std::string status_msg;
    bool status_err = false;
    std::mutex mutex;
};

SharedLocationState& get_location_state() {
    static SharedLocationState s;
    return s;
}

std::string format_coord(double val) {
    std::ostringstream oss;
    oss << std::setprecision(6) << val;
    return oss.str();
}

} // namespace

void MillerView::render_location_preview(
    const std::shared_ptr<SettingItem>& item,
    const std::shared_ptr<Config>& config) {
    if (!item || !config) return;

    miqulocation::LocationConfig loc;
    std::string status_msg;
    bool status_err = false;
    {
        auto& st = get_location_state();
        std::lock_guard<std::mutex> lock(st.mutex);
        if (!st.loaded) {
            miqulocation::load_config(st.cfg);
            st.loaded = true;
        }
        loc = st.cfg;
        status_msg = st.status_msg;
        status_err = st.status_err;
    }

    const auto conf_path = miqulocation::shared_config_path();

    // 1. Overview card
    auto hero_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(6)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    hero_card->add_view(TextViewBuilder::create()
        ->text("Shared Location")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());

    hero_card->add_view(TextViewBuilder::create()
        ->text("Single source of truth for offline location-aware features (such as sunrise/sunset in MiquThalamus and future desktop apps).")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build());

    hero_card->add_view(TextViewBuilder::create()
        ->text("Config: " + conf_path.string() + " (via miqulocation, mode 0600)")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.75f))
        ->build());

    if (loc.has_location) {
        hero_card->add_view(TextViewBuilder::create()
            ->text("Active: " + format_coord(loc.latitude) + ", " + format_coord(loc.longitude)
                + (loc.timezone.empty() ? " (system timezone)" : (" · TZ: " + loc.timezone)))
            ->caption(true)
            ->textColor(config->colors.primary)
            ->build());
        hero_card->add_view(TextViewBuilder::create()
            ->text(miqulocation::compute_sun_time(loc.latitude, loc.longitude, true, true))
            ->caption(true)
            ->textColor(config->colors.on_surface_variant)
            ->build());
    } else {
        hero_card->add_view(TextViewBuilder::create()
            ->text("Not configured — enter coordinates below to enable offline sunrise/sunset times.")
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.8f))
            ->build());
    }

    add_preview_card(hero_card);

    // 2. Manual coordinates form card
    auto form_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(10)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    form_card->add_view(TextViewBuilder::create()
        ->text("Coordinates & Timezone")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());

    auto lat_edit = EditTextBuilder::create()
        ->hint("Latitude (-90 to 90, e.g. 26.1445)")
        ->text(loc.has_location ? format_coord(loc.latitude) : "")
        ->build();
    auto lon_edit = EditTextBuilder::create()
        ->hint("Longitude (-180 to 180, e.g. 91.7362)")
        ->text(loc.has_location ? format_coord(loc.longitude) : "")
        ->build();
    auto tz_edit = EditTextBuilder::create()
        ->hint("Optional IANA timezone (empty = system default)")
        ->text(loc.timezone)
        ->build();

    form_card->add_view(TextViewBuilder::create()->text("Latitude")->caption(true)->textColor(config->colors.on_surface_variant)->build());
    form_card->add_view(lat_edit);
    form_card->add_view(TextViewBuilder::create()->text("Longitude")->caption(true)->textColor(config->colors.on_surface_variant)->build());
    form_card->add_view(lon_edit);
    form_card->add_view(TextViewBuilder::create()->text("Timezone (optional)")->caption(true)->textColor(config->colors.on_surface_variant)->build());
    form_card->add_view(tz_edit);

    if (!status_msg.empty()) {
        form_card->add_view(TextViewBuilder::create()
            ->text(status_msg)
            ->caption(true)
            ->textColor(status_err ? Color(0.90f, 0.30f, 0.30f, 1.0f) : config->colors.primary)
            ->build());
    }

    auto btn_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->build();

    auto save_btn = ButtonBuilder::create()
        ->text("Save Location")
        ->primary(true)
        ->style(ButtonStyle::Primary)
        ->padding(14, 5)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, lat_edit, lon_edit, tz_edit]() {
            std::string lat_s = StringUtils::trim(lat_edit->get_text());
            std::string lon_s = StringUtils::trim(lon_edit->get_text());
            std::string tz_s = StringUtils::trim(tz_edit->get_text());

            auto& st = get_location_state();
            {
                std::lock_guard<std::mutex> lock(st.mutex);
                if (lat_s.empty() && lon_s.empty()) {
                    st.cfg.has_location = false;
                    st.cfg.timezone = tz_s;
                } else {
                    try {
                        double new_lat = std::stod(lat_s);
                        double new_lon = std::stod(lon_s);
                        if (new_lat < -90.0 || new_lat > 90.0 || new_lon < -180.0 || new_lon > 180.0) {
                            st.status_msg = "Latitude must be in [-90, 90] and longitude in [-180, 180].";
                            st.status_err = true;
                            goto done;
                        }
                        st.cfg.latitude = new_lat;
                        st.cfg.longitude = new_lon;
                        st.cfg.has_location = true;
                        st.cfg.timezone = tz_s;
                    } catch (...) {
                        st.status_msg = "Enter valid numeric latitude and longitude values.";
                        st.status_err = true;
                        goto done;
                    }
                }
                std::string err;
                if (miqulocation::save_config(st.cfg, &err)) {
                    st.status_msg = st.cfg.has_location
                        ? "Saved shared location to " + miqulocation::shared_config_path().string()
                        : "Cleared shared location.";
                    st.status_err = false;
                } else {
                    st.status_msg = "Failed to save: " + err;
                    st.status_err = true;
                }
            }
        done:
            rebuild_preview_column();
            notify_state_changed();
            request_redraw();
        })
        ->build();
    btn_row->add_view(save_btn);

    if (loc.has_location) {
        auto clear_btn = ButtonBuilder::create()
            ->text("Clear")
            ->style(ButtonStyle::Outlined)
            ->padding(14, 5)
            ->cornerRadius(get_btn_radius(config))
            ->onClick([this]() {
                auto& st = get_location_state();
                {
                    std::lock_guard<std::mutex> lock(st.mutex);
                    st.cfg = miqulocation::LocationConfig{};
                    std::string err;
                    if (miqulocation::save_config(st.cfg, &err)) {
                        st.status_msg = "Cleared shared location.";
                        st.status_err = false;
                    } else {
                        st.status_msg = "Failed to clear: " + err;
                        st.status_err = true;
                    }
                }
                rebuild_preview_column();
                notify_state_changed();
                request_redraw();
            })
            ->build();
        btn_row->add_view(clear_btn);
    }

    form_card->add_view(btn_row);
    add_preview_card(form_card);
}

} // namespace miqu
