#include "media_popup.hpp"
#include "miqutoolkit/core/app_engine.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/view/linear_layout.hpp"
#include <algorithm>

using namespace miqu;

namespace miqubar {

MediaPopupView::MediaPopupView(std::function<void()> on_close)
    : m_on_close(std::move(on_close)) {
    setup_ui();

    auto& mgr = MprisManager::get();
    mgr.add_listener(this, [this](const MprisPlayerInfo& active, const std::vector<MprisPlayerInfo>& all) {
        update_ui(active, all);
    });
    update_ui(mgr.get_active_player(), mgr.get_players());
}

MediaPopupView::~MediaPopupView() {
    MprisManager::get().remove_listener(this);
    sync_progress_timer(false);
}

void MediaPopupView::sync_progress_timer(bool should_run) {
    auto* eng = AppEngine::instance();
    if (!eng) return;

    if (should_run && m_progress_timer_id == 0) {
        m_progress_timer_id = eng->add_repeating_timer(1000, [this]() {
            if (m_active.is_valid() && m_active.status == MprisPlaybackStatus::Playing) {
                update_progress();
                request_redraw();
            }
        });
    } else if (!should_run && m_progress_timer_id != 0) {
        eng->cancel_timer(m_progress_timer_id);
        m_progress_timer_id = 0;
    }
}

void MediaPopupView::setup_ui() {
    auto config = Config::get();
    int h2_size = config->metrics.h2_size > 0 ? config->metrics.h2_size : 15;
    int body_size = config->metrics.font_size > 0 ? config->metrics.font_size : 12;
    int small_size = std::max(10, body_size - 1);

    auto make_icon_btn = [](const char* icon, int icon_sz, int w, int h, bool flat) {
        auto btn = ButtonBuilder::create()->text("")->icon(icon)->iconSize(icon_sz)->build();
        btn->set_flat(flat);
        btn->set_layout_params(LayoutParams(w, h));
        btn->set_focusable(false);
        return btn;
    };

    auto make_meta_label = [&](int sz, bool bold, Color col) {
        auto tv = TextViewBuilder::create()
            ->text("")->bold(bold)->textSize(sz)->textColor(col)
            ->ellipsize(true)->maxLines(1)->build();
        tv->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                           static_cast<int>(LayoutDimension::WrapContent)));
        return tv;
    };

    auto root = std::make_shared<LinearLayout>(Orientation::Vertical);
    root->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                         static_cast<int>(LayoutDimension::MatchParent)));
    root->set_padding(18, 16, 18, 16);

    // Header
    auto header = std::make_shared<LinearLayout>(Orientation::Horizontal);
    header->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                           static_cast<int>(LayoutDimension::WrapContent)));
    header->set_gravity(Gravity::CenterVertical);
    header->set_margin(0, 0, 0, 12);

    m_player_label = TextViewBuilder::create()
        ->text("Media Player")->bold(true)->textSize(h2_size)->textColor(config->colors.on_surface)->build();
    m_player_label->set_layout_params(LayoutParams(0, static_cast<int>(LayoutDimension::WrapContent), 1.0f));
    header->add_view(m_player_label);

    m_switch_btn = make_icon_btn("view-refresh-symbolic", 16, 28, 28, true);
    m_switch_btn->set_tooltip("Switch Player");
    m_switch_btn->set_on_click_listener([]() { MprisManager::get().cycle_player(); });
    header->add_view(m_switch_btn);

    m_raise_btn = make_icon_btn("window-new-symbolic", 16, 28, 28, true);
    m_raise_btn->set_margin(4, 0, 0, 0);
    m_raise_btn->set_tooltip("Focus Player");
    m_raise_btn->set_on_click_listener([this]() {
        MprisManager::get().raise(m_active.bus_name);
        if (m_on_close) m_on_close();
    });
    header->add_view(m_raise_btn);
    root->add_view(header);

    // Track info
    auto track_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    track_row->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                              static_cast<int>(LayoutDimension::WrapContent)));
    track_row->set_gravity(Gravity::CenterVertical);
    track_row->set_margin(0, 0, 0, 12);

    m_art_view = std::make_shared<ImageView>("audio-x-generic-symbolic");
    m_art_view->set_fit_mode(FitMode::Cover);
    m_art_view->set_corner_radius(8);
    m_art_view->set_target_size(56);
    m_art_view->set_layout_params(LayoutParams(56, 56));
    m_art_view->set_margin(0, 0, 12, 0);
    track_row->add_view(m_art_view);

    auto meta_col = std::make_shared<LinearLayout>(Orientation::Vertical);
    meta_col->set_layout_params(LayoutParams(0, static_cast<int>(LayoutDimension::WrapContent), 1.0f));
    m_title_label = make_meta_label(body_size + 1, true, config->colors.on_surface);
    m_artist_label = make_meta_label(small_size, false, config->colors.on_surface_variant);
    m_artist_label->set_margin(0, 2, 0, 0);
    m_album_label = make_meta_label(small_size, false, config->colors.on_surface_variant);
    m_album_label->set_margin(0, 2, 0, 0);
    meta_col->add_view(m_title_label);
    meta_col->add_view(m_artist_label);
    meta_col->add_view(m_album_label);
    track_row->add_view(meta_col);
    root->add_view(track_row);

    // Progress slider + timestamps
    m_progress_slider = std::make_shared<Slider>();
    m_progress_slider->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent), 20));
    m_progress_slider->set_on_value_changed_listener([this](float progress, bool from_user) {
        if (!from_user || !m_active.is_valid() || m_active.length_us <= 0 || !m_active.can_seek) return;
        MprisManager::get().set_position(static_cast<int64_t>(progress * static_cast<float>(m_active.length_us)),
                                         m_active.bus_name);
    });
    root->add_view(m_progress_slider);

    auto time_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    time_row->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                             static_cast<int>(LayoutDimension::WrapContent)));
    time_row->set_margin(0, 2, 0, 10);
    m_pos_label = TextViewBuilder::create()->text("0:00")->textSize(small_size)->textColor(config->colors.on_surface_variant)->build();
    m_pos_label->set_layout_params(LayoutParams(0, static_cast<int>(LayoutDimension::WrapContent), 1.0f));
    m_dur_label = TextViewBuilder::create()->text("0:00")->textSize(small_size)->textColor(config->colors.on_surface_variant)->build();
    time_row->add_view(m_pos_label);
    time_row->add_view(m_dur_label);
    root->add_view(time_row);

    // Transport controls
    auto controls = std::make_shared<LinearLayout>(Orientation::Horizontal);
    controls->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                             static_cast<int>(LayoutDimension::WrapContent)));
    controls->set_gravity(Gravity::Center);

    m_prev_btn = make_icon_btn("media-skip-backward-symbolic", 20, 40, 36, true);
    m_prev_btn->set_on_click_listener([this]() { MprisManager::get().previous(m_active.bus_name); });

    m_play_pause_btn = make_icon_btn("media-playback-start-symbolic", 22, 46, 38, false);
    m_play_pause_btn->set_margin(12, 0, 12, 0);
    m_play_pause_btn->set_on_click_listener([this]() { MprisManager::get().play_pause(m_active.bus_name); });

    m_next_btn = make_icon_btn("media-skip-forward-symbolic", 20, 40, 36, true);
    m_next_btn->set_on_click_listener([this]() { MprisManager::get().next(m_active.bus_name); });

    controls->add_view(m_prev_btn);
    controls->add_view(m_play_pause_btn);
    controls->add_view(m_next_btn);
    root->add_view(controls);
    add_view(root);
}

void MediaPopupView::update_ui(const MprisPlayerInfo& active, const std::vector<MprisPlayerInfo>& all) {
    m_active = active;

    if (!active.is_valid()) {
        sync_progress_timer(false);
        m_player_label->set_text("Media Player");
        m_switch_btn->set_visibility(Visibility::Gone);
        m_raise_btn->set_visibility(Visibility::Gone);
        m_title_label->set_text("No Media Playing");
        m_artist_label->set_text("Start a player to control playback");
        m_album_label->set_text("");
        m_art_view->set_image_resource("audio-x-generic-symbolic");
        m_loaded_art_path.clear();
        m_play_pause_btn->set_icon("media-playback-start-symbolic");
        m_prev_btn->set_enabled(false);
        m_play_pause_btn->set_enabled(false);
        m_next_btn->set_enabled(false);
        update_progress();
        request_redraw();
        return;
    }

    m_player_label->set_text(active.identity.empty() ? "Media Player" : active.identity);
    m_switch_btn->set_visibility(all.size() > 1 ? Visibility::Visible : Visibility::Gone);
    m_raise_btn->set_visibility(Visibility::Visible);
    m_title_label->set_text(active.title.empty() ? active.identity : active.title);
    m_artist_label->set_text(active.artist);
    m_album_label->set_text(active.album);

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

    bool is_playing = (active.status == MprisPlaybackStatus::Playing);
    m_play_pause_btn->set_icon(is_playing ? "media-playback-pause-symbolic" : "media-playback-start-symbolic");
    m_prev_btn->set_enabled(active.can_go_previous);
    m_play_pause_btn->set_enabled(active.can_play || active.can_pause || active.can_control);
    m_next_btn->set_enabled(active.can_go_next);

    sync_progress_timer(is_playing && active.length_us > 0);
    update_progress();
    request_redraw();
}

void MediaPopupView::update_progress() {
    if (!m_active.is_valid() || m_active.length_us <= 0) {
        m_progress_slider->set_progress(0.0f);
        m_pos_label->set_text("0:00");
        m_dur_label->set_text("0:00");
        return;
    }
    int64_t pos = m_active.estimated_position_us();
    m_progress_slider->set_progress(std::clamp(static_cast<float>(pos) / static_cast<float>(m_active.length_us), 0.0f, 1.0f));
    m_pos_label->set_text(MprisPlayerInfo::format_duration(pos));
    m_dur_label->set_text(MprisPlayerInfo::format_duration(m_active.length_us));
}

} // namespace miqubar
