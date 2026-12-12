#include "media_widget.hpp"
#include "core/desk_config.hpp"
#include <algorithm>
#include <cctype>

namespace miqudesk {

MediaWidget::MediaWidget() {
    const auto& cfg = DeskConfig::get();

    auto make_icon_btn = [](const char* icon, int icon_sz, int w, int h) {
        auto btn = miqu::ButtonBuilder::create()->text("")->icon(icon)->iconSize(icon_sz)->build();
        btn->set_flat(true);
        btn->set_layout_params(miqu::LayoutParams(w, h));
        btn->set_focusable(false);
        return btn;
    };

    m_badge_text = miqu::TextViewBuilder::create()
        ->text("NOW PLAYING")->fontFamily(cfg.font_family)
        ->textSize(std::max(8, cfg.font_size - 2))->bold(true)
        ->textColor(cfg.font_color.mix(cfg.accent_color, 0.35f))->padding(6, 2)->build();

    m_badge_card = miqu::CardViewBuilder::create()
        ->backgroundColor(cfg.widget_border_color.with_alpha(0.12f))
        ->stroke(1, cfg.widget_border_color)
        ->cornerRadius(std::max(4, cfg.widget_corner_radius / 3))
        ->addView(m_badge_text)->build();

    m_switch_btn = make_icon_btn("view-refresh-symbolic", 14, 24, 24);
    m_switch_btn->set_margin(8, 0, 0, 0);
    m_switch_btn->set_tooltip("Switch Player");
    m_switch_btn->set_on_click_listener([]() { miqu::MprisManager::get().cycle_player(); });

    auto header_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->gravity(miqu::Gravity::CenterVertical)
        ->addView(m_badge_card)->addView(m_switch_btn)->build();

    m_art_view = std::make_shared<miqu::ImageView>("audio-x-generic-symbolic");
    m_art_view->set_fit_mode(miqu::FitMode::Cover);
    m_art_view->set_corner_radius(10);
    m_art_view->set_target_size(54);
    m_art_view->set_layout_params(miqu::LayoutParams(54, 54));
    m_art_view->set_margin(0, 0, 12, 0);

    m_title_text = miqu::TextViewBuilder::create()
        ->text("No Media Playing")->fontFamily(cfg.font_family)
        ->textSize(std::max(11, cfg.font_size + 2))->bold(true)
        ->textColor(cfg.font_color)->ellipsize(true)->maxLines(1)->build();
    m_title_text->set_layout_params(miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::MatchParent),
                                                       static_cast<int>(miqu::LayoutDimension::WrapContent)));

    m_artist_text = miqu::TextViewBuilder::create()
        ->text("Start a media player")->fontFamily(cfg.font_family)
        ->textSize(cfg.font_size)->textColor(cfg.font_color_muted)
        ->ellipsize(true)->maxLines(1)->build();
    m_artist_text->set_layout_params(miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::MatchParent),
                                                        static_cast<int>(miqu::LayoutDimension::WrapContent)));
    m_artist_text->set_margin(0, 2, 0, 0);

    auto meta_col = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)->addView(m_title_text)->addView(m_artist_text)->build();
    meta_col->set_layout_params(miqu::LayoutParams(0, static_cast<int>(miqu::LayoutDimension::WrapContent), 1.0f));

    auto track_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)->gravity(miqu::Gravity::CenterVertical)
        ->addView(m_art_view)->addView(meta_col)->build();
    track_row->set_margin(0, 8, 0, 6);

    m_progress_slider = std::make_shared<miqu::Slider>();
    m_progress_slider->set_layout_params(miqu::LayoutParams(0, 18, 1.0f));
    m_progress_slider->set_on_value_changed_listener([this](float progress, bool from_user) {
        if (!from_user || !m_active.is_valid() || m_active.length_us <= 0 || !m_active.can_seek) return;
        miqu::MprisManager::get().set_position(
            static_cast<int64_t>(progress * static_cast<float>(m_active.length_us)), m_active.bus_name);
    });

    m_time_text = miqu::TextViewBuilder::create()
        ->text("0:00 / 0:00")->fontFamily(cfg.font_family)
        ->textSize(std::max(8, cfg.font_size - 2))->textColor(cfg.font_color_muted)->build();
    m_time_text->set_margin(8, 0, 0, 0);

    auto progress_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)->gravity(miqu::Gravity::CenterVertical)
        ->addView(m_progress_slider)->addView(m_time_text)->build();

    m_prev_btn = make_icon_btn("media-skip-backward-symbolic", 18, 34, 30);
    m_prev_btn->set_on_click_listener([this]() { miqu::MprisManager::get().previous(m_active.bus_name); });

    m_play_pause_btn = make_icon_btn("media-playback-start-symbolic", 20, 38, 30);
    m_play_pause_btn->set_margin(8, 0, 8, 0);
    m_play_pause_btn->set_on_click_listener([this]() { miqu::MprisManager::get().play_pause(m_active.bus_name); });

    m_next_btn = make_icon_btn("media-skip-forward-symbolic", 18, 34, 30);
    m_next_btn->set_on_click_listener([this]() { miqu::MprisManager::get().next(m_active.bus_name); });

    auto controls_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)->gravity(miqu::Gravity::Center)
        ->addView(m_prev_btn)->addView(m_play_pause_btn)->addView(m_next_btn)->build();
    controls_row->set_margin(0, 4, 0, 0);

    auto root = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)->padding(16, 12, 16, 12)
        ->addView(header_row)->addView(track_row)->addView(progress_row)->addView(controls_row)->build();

    m_card = miqu::CardViewBuilder::create()
        ->backgroundColor(cfg.widget_background)
        ->stroke(cfg.widget_border_width, cfg.widget_border_color)
        ->cornerRadius(cfg.widget_corner_radius)->addView(root)->build();

    auto& mgr = miqu::MprisManager::get();
    mgr.add_listener(this, [this](const miqu::MprisPlayerInfo& active,
                                  const std::vector<miqu::MprisPlayerInfo>& all) {
        update_ui(active, all);
    });
    update_ui(mgr.get_active_player(), mgr.get_players());
}

MediaWidget::~MediaWidget() {
    miqu::MprisManager::get().remove_listener(this);
}

void MediaWidget::update_ui(const miqu::MprisPlayerInfo& active,
                            const std::vector<miqu::MprisPlayerInfo>& all) {
    m_active = active;

    if (!active.is_valid()) {
        m_badge_text->set_text("NOW PLAYING");
        m_switch_btn->set_visibility(miqu::Visibility::Gone);
        m_title_text->set_text("No Media Playing");
        m_artist_text->set_text("Start a media player");
        m_art_view->set_image_resource("audio-x-generic-symbolic");
        m_loaded_art_path.clear();
        m_play_pause_btn->set_icon("media-playback-start-symbolic");
        m_prev_btn->set_enabled(false);
        m_play_pause_btn->set_enabled(false);
        m_next_btn->set_enabled(false);
        update_progress();
        if (m_card) m_card->request_redraw();
        return;
    }

    std::string badge = active.identity.empty() ? "NOW PLAYING" : active.identity;
    std::transform(badge.begin(), badge.end(), badge.begin(), [](unsigned char c) {
        return static_cast<char>(std::toupper(c));
    });
    m_badge_text->set_text(badge);
    m_switch_btn->set_visibility(all.size() > 1 ? miqu::Visibility::Visible : miqu::Visibility::Gone);
    m_title_text->set_text(active.title.empty() ? active.identity : active.title);
    m_artist_text->set_text(active.artist.empty() ? active.album : active.artist);

    std::string art_path = active.local_art_path();
    if (!art_path.empty()) {
        if (art_path != m_loaded_art_path) {
            m_loaded_art_path = art_path;
            m_art_view->set_image_resource(art_path);
        }
    } else if (!m_loaded_art_path.empty() || active.art_url.empty()) {
        m_loaded_art_path.clear();
        m_art_view->set_image_resource("audio-x-generic-symbolic");
    }

    bool is_playing = (active.status == miqu::MprisPlaybackStatus::Playing);
    m_play_pause_btn->set_icon(is_playing ? "media-playback-pause-symbolic" : "media-playback-start-symbolic");
    m_prev_btn->set_enabled(active.can_go_previous);
    m_play_pause_btn->set_enabled(active.can_play || active.can_pause || active.can_control);
    m_next_btn->set_enabled(active.can_go_next);

    update_progress();
    if (m_card) m_card->request_redraw();
}

void MediaWidget::update_progress() {
    if (!m_active.is_valid() || m_active.length_us <= 0) {
        m_progress_slider->set_progress(0.0f);
        m_time_text->set_text("0:00 / 0:00");
        return;
    }
    int64_t pos = m_active.estimated_position_us();
    m_progress_slider->set_progress(std::clamp(static_cast<float>(pos) / static_cast<float>(m_active.length_us), 0.0f, 1.0f));
    m_time_text->set_text(miqu::MprisPlayerInfo::format_duration(pos) + " / " +
                          miqu::MprisPlayerInfo::format_duration(m_active.length_us));
}

void MediaWidget::tick() {
    if (m_active.is_valid() && m_active.status == miqu::MprisPlaybackStatus::Playing) {
        update_progress();
        if (m_card) m_card->request_redraw();
    }
}

void MediaWidget::on_config_reload() {
    const auto& cfg = DeskConfig::get();
    if (m_card) {
        m_card->set_background_color(cfg.widget_background);
        m_card->set_stroke(cfg.widget_border_width, cfg.widget_border_color);
        m_card->set_corner_radius(cfg.widget_corner_radius);
    }
    if (m_badge_card) {
        m_badge_card->set_background_color(cfg.widget_border_color.with_alpha(0.12f));
        m_badge_card->set_stroke(1, cfg.widget_border_color);
        m_badge_card->set_corner_radius(std::max(4, cfg.widget_corner_radius / 3));
    }
    if (m_badge_text) {
        m_badge_text->set_font_family(cfg.font_family);
        m_badge_text->set_text_size(std::max(8, cfg.font_size - 2));
        m_badge_text->set_text_color(cfg.font_color.mix(cfg.accent_color, 0.35f));
    }
    if (m_title_text) {
        m_title_text->set_font_family(cfg.font_family);
        m_title_text->set_text_size(std::max(11, cfg.font_size + 2));
        m_title_text->set_text_color(cfg.font_color);
    }
    if (m_artist_text) {
        m_artist_text->set_font_family(cfg.font_family);
        m_artist_text->set_text_size(cfg.font_size);
        m_artist_text->set_text_color(cfg.font_color_muted);
    }
    if (m_time_text) {
        m_time_text->set_font_family(cfg.font_family);
        m_time_text->set_text_size(std::max(8, cfg.font_size - 2));
        m_time_text->set_text_color(cfg.font_color_muted);
    }
}

} // namespace miqudesk
