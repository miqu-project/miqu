#include "music_app.hpp"
#include "music_helpers.hpp"

#include <algorithm>
#include <cctype>
#include <unordered_set>

namespace miqu {

MusicApp::MusicApp(std::shared_ptr<AppEngine> engine)
    : m_engine(std::move(engine)) {}

MusicApp::~MusicApp() {
    if (m_engine && m_poll_timer_id != 0) {
        m_engine->cancel_timer(m_poll_timer_id);
        m_poll_timer_id = 0;
    }
    if (m_engine && m_vis_timer_id != 0) {
        m_engine->cancel_timer(m_vis_timer_id);
        m_vis_timer_id = 0;
    }
    m_mpd.disconnect();
}

bool MusicApp::init() {
    setup_ui();

    m_window = WindowBuilder::create()
        ->title("Miqu Music")
        ->appId("miqumusic")
        ->preferredSize(1020, 680)
        ->contentView(m_root_layout)
        ->onClose([this]() {
            if (m_engine) m_engine->quit();
        })
        ->onShortcut([this](const KeyPressEvent& ev) -> bool {
            if (!ev.pressed) return false;
            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_f || ev.keysym == XKB_KEY_F)) {
                if (m_search_view) {
                    if (m_search_view->is_focused()) {
                        m_search_view->set_focused(false);
                        if (m_window) m_window->clear_focus();
                    } else {
                        m_search_view->set_focused(true);
                        if (m_window) m_window->set_focused_view(m_search_view.get());
                    }
                }
                return true;
            }
            if (m_search_view && m_search_view->is_focused()) {
                if (ev.keysym == XKB_KEY_Escape) {
                    m_search_view->set_query("");
                    m_search_view->set_focused(false);
                    if (m_window) m_window->clear_focus();
                    return true;
                }
                if (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter) {
                    set_active_pillar(ActivePillar::Middle);
                    return true;
                }
            }
            if (!m_search_view || !m_search_view->is_focused()) {
                if (ev.keysym == XKB_KEY_Tab || ev.keysym == XKB_KEY_ISO_Left_Tab) {
                    set_active_pillar(m_active_pillar == ActivePillar::Left
                                          ? ActivePillar::Middle
                                          : ActivePillar::Left);
                    return true;
                }
                if (ev.keysym == XKB_KEY_p || ev.keysym == XKB_KEY_P ||
                    (ev.has_ctrl() && ev.keysym == XKB_KEY_space)) {
                    m_mpd.toggle_pause();
                    poll_mpd_status();
                    return true;
                }
                if (ev.keysym == XKB_KEY_m || ev.keysym == XKB_KEY_M) {
                    int target_vol = (m_status.volume > 0) ? 0 : m_last_nonzero_vol;
                    m_mpd.set_volume(target_vol);
                    poll_mpd_status();
                    return true;
                }
                if (m_active_pillar == ActivePillar::Left &&
                    (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter)) {
                    if (!ev.is_repeat) {
                        set_active_pillar(ActivePillar::Middle);
                    }
                    return true;
                }
                if (m_active_pillar == ActivePillar::Middle && m_view_pager) {
                    int page = m_view_pager->get_current_page();
                    if (page == 0 && (ev.keysym == XKB_KEY_v || ev.keysym == XKB_KEY_V)) {
                        if (m_visualizer) {
                            m_visualizer->cycle_mode();
                            auto cfg = Config::get();
                            if (cfg) set_action_state(m_vis_mode_btn, cfg, true, m_visualizer->get_mode_name());
                        }
                        return true;
                    }
                    if (ev.keysym == XKB_KEY_Delete) {
                        if (page == 1) {
                            remove_selected_from_queue();
                            return true;
                        }
                        if (page == 2 && m_selected_playlist.empty()) {
                            auto sel = get_effective_selection(m_playlists_list);
                            if (!sel.empty()) {
                                for (int idx : sel) {
                                    if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_playlists.size()) {
                                        m_mpd.delete_playlist(m_playlists[m_filtered_playlists[idx]].name);
                                    }
                                }
                                refresh_playlists();
                                return true;
                            }
                        }
                    }
                    if (ev.keysym == XKB_KEY_BackSpace) {
                        if (page == 2 || page == 3 || page == 5) {
                            go_back_in_page(page);
                            return true;
                        }
                    }
                    if (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter) {
                        activate_selected_row(page);
                        return true;
                    }
                }
            }
            return false;
        })
        ->build();

    if (!m_window) return false;
    m_window->show();
    set_active_pillar(ActivePillar::Middle);

    poll_mpd_status();
    refresh_queue();

    if (m_engine) {
        m_poll_timer_id = m_engine->add_repeating_timer(500, [this]() {
            poll_mpd_status();
        });
    }
    return true;
}

void MusicApp::setup_ui() {
    auto config = Config::get();
    if (!config) return;

    const int btn_rad = get_btn_radius(config);
    const int inner_rad = get_inner_radius(config);

    m_root_layout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(0)
        ->backgroundColor(Color::transparent())
        ->build();

    // 1. Top Header
    m_top_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(8)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_top_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_app_icon = ImageViewBuilder::create()
        ->source("multimedia-audio-player")
        ->targetSize(20)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();

    m_app_logo_box = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip("Miqu Music")
        ->addView(m_app_icon)
        ->build();
    m_app_icon->set_layout_params(LayoutParams(20, 20, Gravity::Center));
    m_app_logo_box->set_focusable(false);
    m_top_bar->add_view(m_app_logo_box, LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));

    auto spacer = LinearLayoutBuilder::create()->build();
    m_top_bar->add_view(spacer, LayoutParams(0, kToolbarItemH, 1.0f));

    m_search_view = SearchViewBuilder::create()
        ->hint("Filter...")
        ->cornerRadius(btn_rad)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->onQueryTextListener([this](const std::string& text) {
            m_search_query = text;
            refresh_active_page();
        })
        ->build();
    m_search_view->set_stroke(0, Color::transparent());
    m_top_bar->add_view(m_search_view, LayoutParams(240, kToolbarItemH, Gravity::CenterVertical));

    m_close_btn = ImageButtonBuilder::create()
        ->icon("system-shutdown")
        ->iconSize(18)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->tooltip("Quit Music")
        ->onClick([this]() {
            if (m_engine) m_engine->quit();
        })
        ->build();
    m_close_btn->set_focusable(false);
    m_top_bar->add_view(m_close_btn, LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));

    m_top_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_top_divider, LayoutParams(MATCH_PARENT, 1));

    // 2. Main Body (Left Sidebar + Divider + Middle Pillar Canvas)
    m_body_layout = std::make_shared<PillarBodyLayout>([this](int lx, int ly) {
        Point pt(lx, ly);
        if (m_content_pillar && m_content_pillar->get_bounds().contains(pt)) {
            set_active_pillar(ActivePillar::Middle);
        } else if (m_sidebar_pillar && m_sidebar_pillar->get_bounds().contains(pt)) {
            set_active_pillar(ActivePillar::Left);
        }
    });
    m_body_layout->set_orientation(Orientation::Horizontal);
    m_body_layout->set_background_color(Color::transparent());
    m_root_layout->add_view(m_body_layout, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    // Left Sidebar Pillar
    m_sidebar_pillar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(0, 0, 0, 10)
        ->spacing(4)
        ->cornerRadius(inner_rad)
        ->backgroundColor(Color::transparent())
        ->build();

    auto sidebar_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(12, 5, 12, 5)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();

    m_sidebar_header_title = TextViewBuilder::create("Library")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->verticalAlignment(TextVerticalAlignment::Center)
        ->build();
    m_sidebar_header_title->set_bold(true);
    sidebar_header->add_view(m_sidebar_header_title, LayoutParams(0, 28, 1.0f));
    m_sidebar_pillar->add_view(sidebar_header, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_sidebar_header_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.20f))
        ->build();
    m_sidebar_header_divider->set_margin(12, 0, 12, 0);
    m_sidebar_pillar->add_view(m_sidebar_header_divider, LayoutParams(MATCH_PARENT, 1));

    m_sidebar_list = ListViewBuilder::create()
        ->itemHeight(38)
        ->spacing(5)
        ->itemCornerRadius(inner_rad)
        ->scrollbar(false)
        ->selectionMode(SelectionMode::Single)
        ->keyboardNavigation(false)
        ->onItemClick([this](size_t, std::shared_ptr<View>) {
            set_active_pillar(ActivePillar::Left);
        })
        ->onCursorChanged([this](int idx) {
            if (idx < 0 || !m_view_pager) return;
            m_view_pager->set_current_page(idx);
            set_active_pillar(m_active_pillar);
            refresh_active_page();
        })
        ->build();
    m_sidebar_list->set_focusable(false);
    m_sidebar_list->set_margin(12, 4, 12, 0);
    populate_library();
    m_sidebar_list->set_selected_index(1);
    m_sidebar_pillar->add_view(m_sidebar_list, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    m_body_layout->add_view(m_sidebar_pillar, LayoutParams(190, MATCH_PARENT));

    m_sidebar_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Vertical)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_body_layout->add_view(m_sidebar_divider, LayoutParams(1, MATCH_PARENT));

    // Middle Pillar Canvas
    m_content_pillar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(0, 0, 0, 10)
        ->spacing(0)
        ->cornerRadius(inner_rad)
        ->backgroundColor(Color::transparent())
        ->build();
    m_body_layout->add_view(m_content_pillar, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    m_view_pager = ViewPagerBuilder::create()
        ->backgroundColor(Color::transparent())
        ->build();
    m_content_pillar->add_view(m_view_pager, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    auto make_page_shell = [&](const std::string& title_text,
                               std::shared_ptr<TextView>& title_out,
                               std::shared_ptr<TextView>& count_out,
                               std::shared_ptr<LinearLayout>& header_out) {
        auto page = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(0)
            ->backgroundColor(Color::transparent())
            ->build();

        header_out = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->gravity(Gravity::CenterVertical)
            ->padding(20, 12, 20, 12)
            ->spacing(10)
            ->backgroundColor(Color::transparent())
            ->build();
        page->add_view(header_out, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        title_out = TextViewBuilder::create(title_text)
            ->textSize(14)
            ->bold(true)
            ->ellipsize(true)
            ->textColor(config->colors.on_surface)
            ->build();
        header_out->add_view(title_out, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

        count_out = TextViewBuilder::create("")
            ->textSize(12)
            ->textColor(config->colors.on_surface_variant)
            ->build();
        count_out->set_margin(4, 0, 0, 0);
        header_out->add_view(count_out, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

        auto hdr_spacer = LinearLayoutBuilder::create()->build();
        header_out->add_view(hdr_spacer, LayoutParams(0, 1, 1.0f));

        auto div = DividerViewBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->thickness(1)
            ->color(config->colors.outline.with_alpha(0.20f))
            ->build();
        div->set_margin(12, 0, 12, 0);
        page->add_view(div, LayoutParams(MATCH_PARENT, 1));
        m_page_dividers.push_back(div);
        return page;
    };

    // Page 0: Now Playing
    {
        std::shared_ptr<LinearLayout> hdr;
        auto page = make_page_shell("Now Playing", m_np_page_title, m_np_page_state, hdr);

        auto body = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->gravity(Gravity::Center)
            ->padding(24, 16)
            ->spacing(12)
            ->build();
        page->add_view(body, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

        m_np_page_art = ImageViewBuilder::create()
            ->source("audio-x-generic")
            ->targetSize(164)
            ->fitMode(FitMode::Contain)
            ->autoTint(true)
            ->build();
        m_np_page_art->set_corner_radius(inner_rad);

        m_np_page_card = CardViewBuilder::create()
            ->cornerRadius(config->metrics.corner_radius)
            ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
            ->elevation(0)
            ->addView(m_np_page_art)
            ->build();
        m_np_page_art->set_layout_params(LayoutParams(56, 56, Gravity::Center));
        body->add_view(m_np_page_card, LayoutParams(164, 164));

        m_np_page_track = TextViewBuilder::create("Not Playing")
            ->textSize(18)
            ->bold(true)
            ->ellipsize(true)
            ->textAlignment(TextAlignment::Center)
            ->textColor(config->colors.on_surface)
            ->build();
        body->add_view(m_np_page_track, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        m_np_page_artist = TextViewBuilder::create("Select a track from Queue or Database")
            ->textSize(13)
            ->ellipsize(true)
            ->textAlignment(TextAlignment::Center)
            ->textColor(config->colors.on_surface_variant)
            ->build();
        body->add_view(m_np_page_artist, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        m_np_page_uri = TextViewBuilder::create("")
            ->textSize(11)
            ->ellipsize(true)
            ->textAlignment(TextAlignment::Center)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
            ->build();
        body->add_view(m_np_page_uri, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        auto modes_row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->gravity(Gravity::Center)
            ->spacing(8)
            ->build();
        body->add_view(modes_row, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

        m_mode_repeat = make_header_action(modes_row, config, "media-playlist-repeat", "Repeat", "Toggle Repeat", [this]() {
            m_mpd.set_repeat(!m_status.repeat);
            poll_mpd_status();
        });
        m_mode_random = make_header_action(modes_row, config, "media-playlist-shuffle", "Random", "Toggle Random", [this]() {
            m_mpd.set_random(!m_status.random);
            poll_mpd_status();
        });
        m_mode_single = make_header_action(modes_row, config, "media-playback-start", "Single", "Toggle Single", [this]() {
            m_mpd.set_single(!m_status.single);
            poll_mpd_status();
        });
        m_mode_consume = make_header_action(modes_row, config, "edit-clear-all", "Consume", "Toggle Consume", [this]() {
            m_mpd.set_consume(!m_status.consume);
            poll_mpd_status();
        });

        m_visualizer = std::make_shared<VisualizerView>("/tmp/mpd.fifo");
        m_vis_mode_btn = make_header_action(modes_row, config, "audio-x-generic", m_visualizer->get_mode_name(),
                                            "Cycle Visualizer Mode (V)", [this]() {
            if (!m_visualizer) return;
            m_visualizer->cycle_mode();
            auto cfg = Config::get();
            if (cfg) set_action_state(m_vis_mode_btn, cfg, true, m_visualizer->get_mode_name());
        });

        m_vis_card = CardViewBuilder::create()
            ->cornerRadius(inner_rad)
            ->backgroundColor(config->colors.surface_variant.with_alpha(0.22f))
            ->elevation(0)
            ->tooltip("Click to switch visualizer style (V)")
            ->addView(m_visualizer)
            ->build();
        m_vis_card->set_focusable(false);
        m_visualizer->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT));
        body->add_view(m_vis_card, LayoutParams(MATCH_PARENT, 110));

        m_view_pager->add_page(page);
    }

    // Page 1: Queue
    {
        std::shared_ptr<LinearLayout> hdr;
        auto page = make_page_shell("Queue", m_queue_title, m_queue_count_label, hdr);

        m_queue_play = make_header_action(hdr, config, "media-playback-start", "Play All",
                                          "Play selected or all tracks", [this]() {
            if (m_filtered_queue.empty()) return;
            auto sel = get_effective_selection(m_queue_list);
            if (!sel.empty()) {
                play_queue_row(*std::min_element(sel.begin(), sel.end()));
            } else {
                play_queue_row(0);
            }
        });
        m_queue_remove = make_header_action(hdr, config, "list-remove", "Remove",
                                            "Remove selected tracks from queue", [this]() {
            remove_selected_from_queue();
        });
        m_queue_clear = make_header_action(hdr, config, "edit-clear-all", "Clear",
                                           "Clear entire queue", [this]() {
            clear_queue();
        });

        m_queue_list = make_content_list(
            inner_rad, 58, SelectionMode::Multiple,
            [this]() { update_queue_header(); },
            [this]() { set_active_pillar(ActivePillar::Middle); },
            [this](size_t idx) {
                set_active_pillar(ActivePillar::Middle);
                play_queue_row(static_cast<int>(idx));
            });
        page->add_view(m_queue_list, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
        m_view_pager->add_page(page);
    }

    // Page 2: Playlists
    {
        std::shared_ptr<LinearLayout> hdr;
        auto page = make_page_shell("Playlists", m_playlists_title, m_playlists_count_label, hdr);

        m_pl_back = make_header_action(hdr, config, "go-previous", "Back",
                                       "Back to Playlists (Backspace)", [this]() {
            go_back_in_page(2);
        });
        m_pl_load = make_header_action(hdr, config, "list-add", "Add",
                                       "Append selected playlists or tracks to queue", [this]() {
            if (m_selected_playlist.empty()) {
                for (int idx : get_effective_selection(m_playlists_list)) {
                    if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_playlists.size()) {
                        m_mpd.load_playlist(m_playlists[m_filtered_playlists[idx]].name, false);
                    }
                }
            } else {
                std::vector<std::string> uris;
                auto sel = get_effective_selection(m_playlists_list);
                if (!sel.empty()) {
                    for (int idx : sel) {
                        if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_playlist_tracks.size()) {
                            uris.push_back(m_playlist_tracks[m_filtered_playlist_tracks[idx]].uri);
                        }
                    }
                } else {
                    for (size_t i : m_filtered_playlist_tracks) {
                        uris.push_back(m_playlist_tracks[i].uri);
                    }
                }
                if (!uris.empty()) m_mpd.add_uris(uris, false);
            }
            poll_mpd_status();
            refresh_queue();
        });
        m_pl_play = make_header_action(hdr, config, "media-playback-start", "Play",
                                       "Play selected playlist or tracks", [this]() {
            if (m_selected_playlist.empty()) {
                auto sel = get_effective_selection(m_playlists_list);
                if (sel.empty()) return;
                int first = *std::min_element(sel.begin(), sel.end());
                if (first >= 0 && static_cast<size_t>(first) < m_filtered_playlists.size()) {
                    m_mpd.load_playlist(m_playlists[m_filtered_playlists[first]].name, true);
                    poll_mpd_status();
                    refresh_queue();
                }
            } else {
                std::vector<std::string> uris;
                auto sel = get_effective_selection(m_playlists_list);
                if (!sel.empty()) {
                    for (int idx : sel) {
                        if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_playlist_tracks.size()) {
                            uris.push_back(m_playlist_tracks[m_filtered_playlist_tracks[idx]].uri);
                        }
                    }
                } else {
                    for (size_t i : m_filtered_playlist_tracks) {
                        uris.push_back(m_playlist_tracks[i].uri);
                    }
                }
                if (!uris.empty()) {
                    m_mpd.add_uris(uris, true);
                    poll_mpd_status();
                    refresh_queue();
                }
            }
        });
        m_pl_delete = make_header_action(hdr, config, "user-trash", "Delete",
                                         "Delete selected playlists", [this]() {
            if (!m_selected_playlist.empty()) return;
            auto sel = get_effective_selection(m_playlists_list);
            if (sel.empty()) return;
            for (int idx : sel) {
                if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_playlists.size()) {
                    m_mpd.delete_playlist(m_playlists[m_filtered_playlists[idx]].name);
                }
            }
            refresh_playlists();
        });

        m_playlists_list = make_content_list(
            inner_rad, 46, SelectionMode::Multiple,
            [this]() { update_playlists_header(); },
            [this]() { set_active_pillar(ActivePillar::Middle); },
            [this](size_t idx) {
                set_active_pillar(ActivePillar::Middle);
                if (m_selected_playlist.empty()) {
                    if (idx < m_filtered_playlists.size()) {
                        m_selected_playlist = m_playlists[m_filtered_playlists[idx]].name;
                        m_playlist_tracks = m_mpd.fetch_playlist_tracks(m_selected_playlist);
                        if (m_playlists_list) m_playlists_list->clear_selection();
                        populate_playlists_list();
                        update_playlists_header();
                    }
                } else if (idx < m_filtered_playlist_tracks.size()) {
                    m_mpd.add_uri(m_playlist_tracks[m_filtered_playlist_tracks[idx]].uri, true);
                    poll_mpd_status();
                    refresh_queue();
                }
            });
        page->add_view(m_playlists_list, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
        m_view_pager->add_page(page);
    }

    // Page 3: Albums
    {
        std::shared_ptr<LinearLayout> hdr;
        auto page = make_page_shell("Albums", m_albums_title, m_albums_count_label, hdr);

        m_alb_back = make_header_action(hdr, config, "go-previous", "Back",
                                        "Back to Albums (Backspace)", [this]() {
            go_back_in_page(3);
        });
        m_alb_add = make_header_action(hdr, config, "list-add", "Add",
                                       "Add selected album or tracks to queue", [this]() {
            std::vector<std::string> uris;
            if (m_selected_album.empty()) {
                for (int idx : get_effective_selection(m_albums_grid)) {
                    if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_albums.size()) {
                        for (const auto& t : m_mpd.fetch_album_tracks(m_albums[m_filtered_albums[idx]])) {
                            uris.push_back(t.uri);
                        }
                    }
                }
            } else {
                auto sel = get_effective_selection(m_albums_list);
                if (!sel.empty()) {
                    for (int idx : sel) {
                        if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_album_tracks.size()) {
                            uris.push_back(m_album_tracks[m_filtered_album_tracks[idx]].uri);
                        }
                    }
                } else {
                    for (size_t i : m_filtered_album_tracks) {
                        uris.push_back(m_album_tracks[i].uri);
                    }
                }
            }
            if (!uris.empty()) {
                m_mpd.add_uris(uris, false);
                poll_mpd_status();
                refresh_queue();
            }
        });
        m_alb_play = make_header_action(hdr, config, "media-playback-start", "Play",
                                        "Play selected album or tracks", [this]() {
            std::vector<std::string> uris;
            if (m_selected_album.empty()) {
                for (int idx : get_effective_selection(m_albums_grid)) {
                    if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_albums.size()) {
                        for (const auto& t : m_mpd.fetch_album_tracks(m_albums[m_filtered_albums[idx]])) {
                            uris.push_back(t.uri);
                        }
                    }
                }
            } else {
                auto sel = get_effective_selection(m_albums_list);
                if (!sel.empty()) {
                    for (int idx : sel) {
                        if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_album_tracks.size()) {
                            uris.push_back(m_album_tracks[m_filtered_album_tracks[idx]].uri);
                        }
                    }
                } else {
                    for (size_t i : m_filtered_album_tracks) {
                        uris.push_back(m_album_tracks[i].uri);
                    }
                }
            }
            if (!uris.empty()) {
                m_mpd.add_uris(uris, true);
                poll_mpd_status();
                refresh_queue();
            }
        });

        m_albums_grid = GridViewBuilder::create()
            ->autoFit(152)
            ->cellHeight(186)
            ->spacing(14, 14)
            ->selectionMode(SelectionMode::Multiple)
            ->clearSelectionOnEmptyClick(true)
            ->keyboardNavigation(false)
            ->selectionBorder(true)
            ->onSelectionChanged([this](const std::unordered_set<int>&) { update_albums_header(); })
            ->onCursorChanged([this](int) { update_albums_header(); })
            ->onItemClick([this](size_t, std::shared_ptr<View>) { set_active_pillar(ActivePillar::Middle); })
            ->onItemDoubleClick([this](size_t idx, std::shared_ptr<View>) {
                set_active_pillar(ActivePillar::Middle);
                if (idx < m_filtered_albums.size()) {
                    m_selected_album = m_albums[m_filtered_albums[idx]];
                    m_album_tracks = m_mpd.fetch_album_tracks(m_selected_album);
                    if (m_albums_list) m_albums_list->clear_selection();
                    populate_albums_list();
                    update_albums_header();
                }
            })
            ->build();
        m_albums_grid->set_focusable(false);
        m_albums_grid->set_margin(14, 10, 14, 6);
        page->add_view(m_albums_grid, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

        m_albums_list = make_content_list(
            inner_rad, 54, SelectionMode::Multiple,
            [this]() { update_albums_header(); },
            [this]() { set_active_pillar(ActivePillar::Middle); },
            [this](size_t idx) {
                set_active_pillar(ActivePillar::Middle);
                if (idx < m_filtered_album_tracks.size()) {
                    m_mpd.add_uri(m_album_tracks[m_filtered_album_tracks[idx]].uri, true);
                    poll_mpd_status();
                    refresh_queue();
                }
            });
        m_albums_list->set_visibility(Visibility::Gone);
        page->add_view(m_albums_list, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
        m_view_pager->add_page(page);
    }

    // Page 4: Database
    {
        std::shared_ptr<LinearLayout> hdr;
        auto page = make_page_shell("Database", m_db_title, m_db_count_label, hdr);

        m_db_add = make_header_action(hdr, config, "list-add", "Add",
                                      "Add selected tracks to queue", [this]() {
            std::vector<std::string> uris;
            for (int idx : get_effective_selection(m_db_list)) {
                if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_db.size()) {
                    uris.push_back(m_db_tracks[m_filtered_db[idx]].uri);
                }
            }
            if (!uris.empty()) {
                m_mpd.add_uris(uris, false);
                poll_mpd_status();
                refresh_queue();
            }
        });
        m_db_play = make_header_action(hdr, config, "media-playback-start", "Play",
                                       "Replace queue with selected tracks and play", [this]() {
            std::vector<std::string> uris;
            for (int idx : get_effective_selection(m_db_list)) {
                if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_db.size()) {
                    uris.push_back(m_db_tracks[m_filtered_db[idx]].uri);
                }
            }
            if (!uris.empty()) {
                m_mpd.add_uris(uris, true);
                poll_mpd_status();
                refresh_queue();
            }
        });
        m_db_rescan = make_header_action(hdr, config, "view-refresh", "Rescan",
                                         "Update MPD music database", [this]() {
            m_mpd.update_database();
            m_db_loaded = false;
            refresh_database();
        });

        m_db_list = make_content_list(
            inner_rad, 58, SelectionMode::Multiple,
            [this]() { update_database_header(); },
            [this]() { set_active_pillar(ActivePillar::Middle); },
            [this](size_t idx) {
                set_active_pillar(ActivePillar::Middle);
                if (idx < m_filtered_db.size()) {
                    m_mpd.add_uri(m_db_tracks[m_filtered_db[idx]].uri, true);
                    poll_mpd_status();
                    refresh_queue();
                }
            });
        page->add_view(m_db_list, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
        m_view_pager->add_page(page);
    }

    // Page 5: Folders
    {
        std::shared_ptr<LinearLayout> hdr;
        auto page = make_page_shell("Folders", m_folders_title, m_folders_count_label, hdr);

        m_fld_up = make_header_action(hdr, config, "go-up", "Up",
                                      "Go to parent folder (Backspace)", [this]() {
            go_back_in_page(5);
        });
        m_fld_add = make_header_action(hdr, config, "list-add", "Add",
                                       "Add selected items to queue", [this]() {
            std::vector<std::string> uris;
            for (int idx : get_effective_selection(m_folders_list)) {
                if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_folders.size()) {
                    const auto& e = m_folder_entries[m_filtered_folders[idx]];
                    if (e.type == MpdBrowseEntry::Type::Playlist) {
                        m_mpd.load_playlist(e.uri, false);
                    } else {
                        uris.push_back(e.uri);
                    }
                }
            }
            if (!uris.empty()) m_mpd.add_uris(uris, false);
            poll_mpd_status();
            refresh_queue();
        });
        m_fld_play = make_header_action(hdr, config, "media-playback-start", "Play",
                                        "Replace queue with selected items and play", [this]() {
            std::vector<std::string> uris;
            for (int idx : get_effective_selection(m_folders_list)) {
                if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_folders.size()) {
                    const auto& e = m_folder_entries[m_filtered_folders[idx]];
                    if (e.type != MpdBrowseEntry::Type::Playlist) {
                        uris.push_back(e.uri);
                    }
                }
            }
            if (!uris.empty()) m_mpd.add_uris(uris, true);
            poll_mpd_status();
            refresh_queue();
        });

        m_folders_list = make_content_list(
            inner_rad, 46, SelectionMode::Multiple,
            [this]() { update_folders_header(); },
            [this]() { set_active_pillar(ActivePillar::Middle); },
            [this](size_t idx) {
                set_active_pillar(ActivePillar::Middle);
                if (idx >= m_filtered_folders.size()) return;
                const auto& e = m_folder_entries[m_filtered_folders[idx]];
                if (e.type == MpdBrowseEntry::Type::Directory) {
                    m_current_dir = e.uri;
                    if (m_folders_list) m_folders_list->clear_selection();
                    refresh_folders();
                } else if (e.type == MpdBrowseEntry::Type::Song) {
                    m_mpd.add_uri(e.uri, true);
                    poll_mpd_status();
                    refresh_queue();
                } else if (e.type == MpdBrowseEntry::Type::Playlist) {
                    m_mpd.load_playlist(e.uri, true);
                    poll_mpd_status();
                    refresh_queue();
                }
            });
        page->add_view(m_folders_list, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
        m_view_pager->add_page(page);
    }

    m_view_pager->set_current_page(1);

    // 3. Full-width bottom divider & Now Playing bar
    m_bottom_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_bottom_divider, LayoutParams(MATCH_PARENT, 1));

    m_now_playing_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(12, 8, 12, 8)
        ->spacing(12)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_now_playing_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto np_left = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->spacing(10)
        ->build();
    m_now_playing_bar->add_view(np_left, LayoutParams(0, WRAP_CONTENT, 1.0f));

    m_np_art_icon = ImageViewBuilder::create()
        ->source("audio-x-generic")
        ->targetSize(40)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();
    m_np_art_icon->set_corner_radius(inner_rad);

    m_np_art_box = CardViewBuilder::create()
        ->cornerRadius(inner_rad)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->tooltip("Show Now Playing")
        ->onClick([this]() {
            unfocus_search_if_needed();
            if (m_sidebar_list) m_sidebar_list->set_selected_index(0);
            if (m_view_pager) m_view_pager->set_current_page(0);
            set_active_pillar(ActivePillar::Middle);
            refresh_active_page();
        })
        ->build();
    m_np_art_box->set_focusable(false);
    m_np_art_box->add_view(m_np_art_icon, LayoutParams(20, 20, Gravity::Center));
    np_left->add_view(m_np_art_box, LayoutParams(40, 40));

    auto np_track_info = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->gravity(Gravity::CenterVertical)
        ->spacing(2)
        ->build();
    np_left->add_view(np_track_info, LayoutParams(0, WRAP_CONTENT, 1.0f));

    m_np_title = TextViewBuilder::create("Not Playing")
        ->textSize(13)
        ->bold(true)
        ->ellipsize(true)
        ->textColor(config->colors.on_surface)
        ->build();
    np_track_info->add_view(m_np_title, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_np_artist = TextViewBuilder::create("MPD")
        ->textSize(11)
        ->ellipsize(true)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    np_track_info->add_view(m_np_artist, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto np_center = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->gravity(Gravity::CenterHorizontal)
        ->spacing(4)
        ->build();
    m_now_playing_bar->add_view(np_center, LayoutParams(0, WRAP_CONTENT, 1.6f));

    auto np_transport = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::Center)
        ->spacing(8)
        ->build();
    np_center->add_view(np_transport, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

    m_np_prev_btn = ImageButtonBuilder::create()
        ->icon("media-skip-backward")
        ->iconSize(16)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(Color::transparent())
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->onClick([this]() {
            unfocus_search_if_needed();
            m_mpd.previous();
            poll_mpd_status();
        })
        ->build();
    m_np_prev_btn->set_focusable(false);
    np_transport->add_view(m_np_prev_btn, LayoutParams(kToolbarItemH, kToolbarItemH));

    m_np_play_btn = ImageButtonBuilder::create()
        ->icon("media-playback-start")
        ->iconSize(18)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(config->colors.primary.with_alpha(0.20f))
        ->hoverColor(config->colors.primary.with_alpha(0.35f))
        ->onClick([this]() {
            unfocus_search_if_needed();
            m_mpd.toggle_pause();
            poll_mpd_status();
        })
        ->build();
    m_np_play_btn->set_focusable(false);
    np_transport->add_view(m_np_play_btn, LayoutParams(32, 32));

    m_np_next_btn = ImageButtonBuilder::create()
        ->icon("media-skip-forward")
        ->iconSize(16)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(Color::transparent())
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->onClick([this]() {
            unfocus_search_if_needed();
            m_mpd.next();
            poll_mpd_status();
        })
        ->build();
    m_np_next_btn->set_focusable(false);
    np_transport->add_view(m_np_next_btn, LayoutParams(kToolbarItemH, kToolbarItemH));

    auto np_seek_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->spacing(8)
        ->build();
    np_center->add_view(np_seek_row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_np_time_elapsed = TextViewBuilder::create("0:00")
        ->textSize(11)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    np_seek_row->add_view(m_np_time_elapsed, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

    m_np_seek_slider = SliderBuilder::create()
        ->value(0.0f)
        ->trackHeight(4)
        ->thumbRadius(5)
        ->trackColor(config->colors.surface_variant.with_alpha(0.60f))
        ->progressColor(config->colors.primary)
        ->thumbColor(config->colors.primary)
        ->build();
    m_np_seek_slider->set_on_value_changed_listener([this](float value, bool from_user) {
        if (!from_user || m_suppress_seek_sync) return;
        unfocus_search_if_needed();
        if (m_status.connected && m_status.song_pos >= 0 && m_status.total_sec > 0) {
            unsigned target = static_cast<unsigned>(value * static_cast<float>(m_status.total_sec));
            m_mpd.seek_pos(static_cast<unsigned>(m_status.song_pos), target);
            poll_mpd_status();
        }
    });
    np_seek_row->add_view(m_np_seek_slider, LayoutParams(0, 16, 1.0f));

    m_np_time_total = TextViewBuilder::create("0:00")
        ->textSize(11)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    np_seek_row->add_view(m_np_time_total, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

    auto np_right = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->spacing(8)
        ->build();
    m_now_playing_bar->add_view(np_right, LayoutParams(0, WRAP_CONTENT, 1.0f));

    auto right_spacer = LinearLayoutBuilder::create()->build();
    np_right->add_view(right_spacer, LayoutParams(0, 1, 1.0f));

    m_np_volume_icon = ImageViewBuilder::create()
        ->source("audio-volume-medium")
        ->targetSize(16)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();
    m_np_vol_btn = std::make_shared<QueueHoverCard>();
    m_np_vol_btn->set_corner_radius(btn_rad);
    m_np_vol_btn->set_default_background(Color::transparent());
    m_np_vol_btn->set_tooltip("Mute / Unmute (M)");
    m_np_vol_btn->set_focusable(false);
    m_np_vol_btn->set_on_click_listener([this]() {
        unfocus_search_if_needed();
        int target_vol = (m_status.volume > 0) ? 0 : m_last_nonzero_vol;
        m_mpd.set_volume(target_vol);
        poll_mpd_status();
    });
    m_np_vol_btn->add_view(m_np_volume_icon, LayoutParams(16, 16, Gravity::Center));
    np_right->add_view(m_np_vol_btn, LayoutParams(24, 24));

    m_np_volume_slider = SliderBuilder::create()
        ->value(0.75f)
        ->trackHeight(4)
        ->thumbRadius(5)
        ->trackColor(config->colors.surface_variant.with_alpha(0.60f))
        ->progressColor(config->colors.primary)
        ->thumbColor(config->colors.primary)
        ->build();
    m_np_volume_slider->set_on_value_changed_listener([this](float value, bool from_user) {
        if (!from_user || m_suppress_volume_sync) return;
        unfocus_search_if_needed();
        int vol = static_cast<int>(value * 100.0f + 0.5f);
        if (vol > 0) m_last_nonzero_vol = vol;
        m_mpd.set_volume(vol);
        if (m_np_volume_icon) {
            if (vol <= 0) m_np_volume_icon->set_image_resource("audio-volume-muted");
            else if (vol < 34) m_np_volume_icon->set_image_resource("audio-volume-low");
            else if (vol < 67) m_np_volume_icon->set_image_resource("audio-volume-medium");
            else m_np_volume_icon->set_image_resource("audio-volume-high");
        }
    });
    np_right->add_view(m_np_volume_slider, LayoutParams(90, 16));
}

void MusicApp::set_active_pillar(ActivePillar pillar) {
    m_active_pillar = pillar;
    update_pillar_borders();

    if (m_sidebar_list) {
        m_sidebar_list->set_keyboard_navigation_enabled(pillar == ActivePillar::Left);
    }
    const std::shared_ptr<ListView> content_lists[] = {
        m_queue_list, m_playlists_list, m_albums_list, m_db_list, m_folders_list
    };
    const bool on_album_grid = (pillar == ActivePillar::Middle && m_view_pager &&
                                m_view_pager->get_current_page() == 3 && m_selected_album.empty());
    auto active_content = (pillar == ActivePillar::Middle && !on_album_grid) ? get_active_content_list() : nullptr;
    for (const auto& list : content_lists) {
        if (list) list->set_keyboard_navigation_enabled(list == active_content);
    }
    if (m_albums_grid) {
        m_albums_grid->set_keyboard_navigation_enabled(on_album_grid);
    }

    if (m_search_view && m_search_view->is_focused()) {
        m_search_view->set_focused(false);
    }
    if (m_window) {
        m_window->clear_focus();
        m_window->schedule_redraw();
    }
}

void MusicApp::update_pillar_borders() {
    auto config = Config::get();
    if (!config) return;
    Color active_col = config->colors.primary.with_alpha(0.55f);
    if (m_sidebar_pillar) {
        bool active = (m_active_pillar == ActivePillar::Left);
        m_sidebar_pillar->set_stroke(active ? 1 : 0, active ? active_col : Color::transparent());
    }
    if (m_content_pillar) {
        bool active = (m_active_pillar == ActivePillar::Middle);
        m_content_pillar->set_stroke(active ? 1 : 0, active ? active_col : Color::transparent());
    }
}

void MusicApp::sync_theme() {
    auto config = Config::get();
    if (!config) return;

    const int btn_rad = get_btn_radius(config);
    const int inner_rad = get_inner_radius(config);

    if (m_root_layout) m_root_layout->set_background_color(Color::transparent());
    if (m_top_bar) m_top_bar->set_background_color(Color::transparent());

    if (m_app_icon) {
        m_app_icon->invalidate_surface_cache();
        m_app_icon->request_redraw();
    }
    if (m_app_logo_box) {
        m_app_logo_box->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_app_logo_box->set_corner_radius(btn_rad);
    }
    if (m_search_view) {
        m_search_view->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_search_view->set_stroke(0, Color::transparent());
    }
    if (m_close_btn) {
        m_close_btn->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_close_btn->set_hover_color(config->colors.surface_variant.with_alpha(0.70f));
        m_close_btn->set_corner_radius(btn_rad);
        m_close_btn->request_redraw();
    }
    if (m_top_divider) m_top_divider->set_color(config->colors.outline.with_alpha(0.25f));
    if (m_sidebar_header_title) m_sidebar_header_title->set_text_color(config->colors.on_surface_variant);
    if (m_sidebar_header_divider) m_sidebar_header_divider->set_color(config->colors.outline.with_alpha(0.20f));
    if (m_sidebar_divider) m_sidebar_divider->set_color(config->colors.outline.with_alpha(0.25f));
    if (m_sidebar_list) {
        int sel = m_sidebar_list->get_selected_index();
        m_sidebar_list->set_item_corner_radius(inner_rad);
        populate_library();
        if (sel >= 0) m_sidebar_list->set_selected_index(sel);
    }

    for (const auto& div : m_page_dividers) {
        if (div) div->set_color(config->colors.outline.with_alpha(0.20f));
    }

    auto sync_btn = [&](const ActionButtonRefs& refs) {
        if (refs.btn) refs.btn->set_corner_radius(btn_rad);
        if (refs.icon) refs.icon->clear_cache();
    };
    sync_btn(m_mode_repeat);
    sync_btn(m_mode_random);
    sync_btn(m_mode_single);
    sync_btn(m_mode_consume);
    sync_btn(m_vis_mode_btn);
    if (m_vis_card) {
        m_vis_card->set_corner_radius(inner_rad);
        m_vis_card->set_card_background_color(config->colors.surface_variant.with_alpha(0.22f));
    }
    if (m_visualizer) m_visualizer->request_redraw();
    sync_btn(m_queue_play);
    sync_btn(m_queue_remove);
    sync_btn(m_queue_clear);
    sync_btn(m_pl_back);
    sync_btn(m_pl_load);
    sync_btn(m_pl_play);
    sync_btn(m_pl_delete);
    sync_btn(m_alb_back);
    sync_btn(m_alb_add);
    sync_btn(m_alb_play);
    sync_btn(m_db_add);
    sync_btn(m_db_play);
    sync_btn(m_db_rescan);
    sync_btn(m_fld_up);
    sync_btn(m_fld_add);
    sync_btn(m_fld_play);

    if (m_np_page_title) m_np_page_title->set_text_color(config->colors.on_surface);
    if (m_np_page_state) m_np_page_state->set_text_color(config->colors.on_surface_variant);
    if (m_np_page_card) {
        m_np_page_card->set_corner_radius(config->metrics.corner_radius);
        m_np_page_card->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
    }
    if (m_np_page_art) m_np_page_art->clear_cache();
    if (m_np_page_track) m_np_page_track->set_text_color(config->colors.on_surface);
    if (m_np_page_artist) m_np_page_artist->set_text_color(config->colors.on_surface_variant);
    if (m_np_page_uri) m_np_page_uri->set_text_color(config->colors.on_surface_variant.with_alpha(0.7f));

    if (m_queue_title) m_queue_title->set_text_color(config->colors.on_surface);
    if (m_queue_count_label) m_queue_count_label->set_text_color(config->colors.on_surface_variant);
    if (m_playlists_title) m_playlists_title->set_text_color(config->colors.on_surface);
    if (m_playlists_count_label) m_playlists_count_label->set_text_color(config->colors.on_surface_variant);
    if (m_albums_title) m_albums_title->set_text_color(config->colors.on_surface);
    if (m_albums_count_label) m_albums_count_label->set_text_color(config->colors.on_surface_variant);
    if (m_db_title) m_db_title->set_text_color(config->colors.on_surface);
    if (m_db_count_label) m_db_count_label->set_text_color(config->colors.on_surface_variant);
    if (m_folders_title) m_folders_title->set_text_color(config->colors.on_surface);
    if (m_folders_count_label) m_folders_count_label->set_text_color(config->colors.on_surface_variant);

    for (const auto& list : {m_queue_list, m_playlists_list, m_albums_list, m_db_list, m_folders_list}) {
        if (list) list->set_item_corner_radius(inner_rad);
    }

    if (m_bottom_divider) m_bottom_divider->set_color(config->colors.outline.with_alpha(0.25f));
    if (m_np_art_box) {
        m_np_art_box->set_corner_radius(inner_rad);
        m_np_art_box->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
    }
    if (m_np_art_icon) m_np_art_icon->clear_cache();
    if (m_np_title) m_np_title->set_text_color(config->colors.on_surface);
    if (m_np_artist) m_np_artist->set_text_color(config->colors.on_surface_variant);
    if (m_np_prev_btn) {
        m_np_prev_btn->set_hover_color(config->colors.surface_variant.with_alpha(0.70f));
        m_np_prev_btn->set_corner_radius(btn_rad);
        m_np_prev_btn->request_redraw();
    }
    if (m_np_play_btn) {
        m_np_play_btn->set_corner_radius(btn_rad);
        m_np_play_btn->set_background_color(config->colors.primary.with_alpha(0.20f));
        m_np_play_btn->set_hover_color(config->colors.primary.with_alpha(0.35f));
        m_np_play_btn->request_redraw();
    }
    if (m_np_next_btn) {
        m_np_next_btn->set_hover_color(config->colors.surface_variant.with_alpha(0.70f));
        m_np_next_btn->set_corner_radius(btn_rad);
        m_np_next_btn->request_redraw();
    }
    if (m_np_time_elapsed) m_np_time_elapsed->set_text_color(config->colors.on_surface_variant);
    if (m_np_time_total) m_np_time_total->set_text_color(config->colors.on_surface_variant);
    if (m_np_seek_slider) {
        m_np_seek_slider->set_track_color(config->colors.surface_variant.with_alpha(0.60f));
        m_np_seek_slider->set_progress_color(config->colors.primary);
        m_np_seek_slider->set_thumb_color(config->colors.primary);
    }
    if (m_np_vol_btn) m_np_vol_btn->set_corner_radius(btn_rad);
    if (m_np_volume_icon) m_np_volume_icon->clear_cache();
    if (m_np_volume_slider) {
        m_np_volume_slider->set_track_color(config->colors.surface_variant.with_alpha(0.60f));
        m_np_volume_slider->set_progress_color(config->colors.primary);
        m_np_volume_slider->set_thumb_color(config->colors.primary);
    }

    apply_status_to_ui(m_status);
    refresh_active_page();
    update_pillar_borders();

    if (m_window) m_window->schedule_redraw();
}

void MusicApp::unfocus_search_if_needed() {
    if (m_search_view && m_search_view->is_focused()) {
        m_search_view->set_focused(false);
        if (m_window) m_window->clear_focus();
    }
}

void MusicApp::activate_selected_row(int page) {
    auto sel = (page == 3 && m_selected_album.empty())
        ? get_effective_selection(m_albums_grid)
        : get_effective_selection(get_active_content_list());
    if (sel.empty()) return;
    int first = *std::min_element(sel.begin(), sel.end());
    if (first < 0) return;
    const size_t idx = static_cast<size_t>(first);

    switch (page) {
        case 1:
            play_queue_row(first);
            break;
        case 2:
            if (m_selected_playlist.empty()) {
                if (idx < m_filtered_playlists.size()) {
                    m_selected_playlist = m_playlists[m_filtered_playlists[idx]].name;
                    m_playlist_tracks = m_mpd.fetch_playlist_tracks(m_selected_playlist);
                    if (m_playlists_list) m_playlists_list->clear_selection();
                    populate_playlists_list();
                    update_playlists_header();
                }
            } else if (idx < m_filtered_playlist_tracks.size()) {
                m_mpd.add_uri(m_playlist_tracks[m_filtered_playlist_tracks[idx]].uri, true);
                poll_mpd_status();
                refresh_queue();
            }
            break;
        case 3:
            if (m_selected_album.empty()) {
                if (idx < m_filtered_albums.size()) {
                    m_selected_album = m_albums[m_filtered_albums[idx]];
                    m_album_tracks = m_mpd.fetch_album_tracks(m_selected_album);
                    if (m_albums_list) m_albums_list->clear_selection();
                    populate_albums_list();
                    update_albums_header();
                }
            } else if (idx < m_filtered_album_tracks.size()) {
                m_mpd.add_uri(m_album_tracks[m_filtered_album_tracks[idx]].uri, true);
                poll_mpd_status();
                refresh_queue();
            }
            break;
        case 4:
            if (idx < m_filtered_db.size()) {
                m_mpd.add_uri(m_db_tracks[m_filtered_db[idx]].uri, true);
                poll_mpd_status();
                refresh_queue();
            }
            break;
        case 5:
            if (idx < m_filtered_folders.size()) {
                const auto& e = m_folder_entries[m_filtered_folders[idx]];
                if (e.type == MpdBrowseEntry::Type::Directory) {
                    m_current_dir = e.uri;
                    if (m_folders_list) m_folders_list->clear_selection();
                    refresh_folders();
                } else if (e.type == MpdBrowseEntry::Type::Song) {
                    m_mpd.add_uri(e.uri, true);
                    poll_mpd_status();
                    refresh_queue();
                } else if (e.type == MpdBrowseEntry::Type::Playlist) {
                    m_mpd.load_playlist(e.uri, true);
                    poll_mpd_status();
                    refresh_queue();
                }
            }
            break;
        default:
            break;
    }
}

void MusicApp::go_back_in_page(int page) {
    if (page == 2 && !m_selected_playlist.empty()) {
        m_selected_playlist.clear();
        m_playlist_tracks.clear();
        if (m_playlists_list) m_playlists_list->clear_selection();
        populate_playlists_list();
        update_playlists_header();
    } else if (page == 3 && !m_selected_album.empty()) {
        m_selected_album.clear();
        m_album_tracks.clear();
        if (m_albums_list) m_albums_list->clear_selection();
        populate_albums_list();
        update_albums_header();
    } else if (page == 5 && !m_current_dir.empty()) {
        auto slash = m_current_dir.find_last_of('/');
        m_current_dir = (slash == std::string::npos) ? "" : m_current_dir.substr(0, slash);
        if (m_folders_list) m_folders_list->clear_selection();
        refresh_folders();
    }
}

void MusicApp::update_album_art(const MpdTrack& track, bool active_track) {
    const std::string target_uri = active_track ? track.uri : "";
    if (target_uri == m_current_art_uri && m_has_initial_sync) {
        return;
    }
    m_current_art_uri = target_uri;
    m_current_art_path = target_uri.empty() ? "" : m_mpd.fetch_album_art_path(target_uri, track.album);

    const bool has_art = !m_current_art_path.empty();
    if (m_np_art_icon) {
        m_np_art_icon->set_auto_tint(!has_art);
        m_np_art_icon->set_fit_mode(has_art ? FitMode::Cover : FitMode::Contain);
        m_np_art_icon->set_target_size(has_art ? 40 : 20);
        m_np_art_icon->set_layout_params(
            has_art ? LayoutParams(40, 40, Gravity::Center)
                    : LayoutParams(20, 20, Gravity::Center));
        m_np_art_icon->set_image_resource(has_art ? m_current_art_path : "audio-x-generic");
    }
    if (m_np_page_art) {
        m_np_page_art->set_auto_tint(!has_art);
        m_np_page_art->set_fit_mode(has_art ? FitMode::Cover : FitMode::Contain);
        m_np_page_art->set_target_size(has_art ? 164 : 56);
        m_np_page_art->set_layout_params(
            has_art ? LayoutParams(164, 164, Gravity::Center)
                    : LayoutParams(56, 56, Gravity::Center));
        m_np_page_art->set_image_resource(has_art ? m_current_art_path : "audio-x-generic");
    }
}

void MusicApp::update_visualizer_timer() {
    if (!m_engine || !m_visualizer || !m_view_pager) return;
    const bool on_np = (m_view_pager->get_current_page() == 0);
    const bool need_timer = on_np && (m_visualizer->is_playing() || m_visualizer->has_residual_energy());

    if (need_timer && m_vis_timer_id == 0) {
        m_vis_timer_id = m_engine->add_repeating_timer(30, [this]() {
            if (!m_visualizer) return;
            bool active = m_visualizer->tick();
            if (!active || (m_view_pager && m_view_pager->get_current_page() != 0)) {
                if (m_engine && m_vis_timer_id != 0) {
                    m_engine->cancel_timer(m_vis_timer_id);
                    m_vis_timer_id = 0;
                }
            }
        });
    } else if (!need_timer && m_vis_timer_id != 0) {
        m_engine->cancel_timer(m_vis_timer_id);
        m_vis_timer_id = 0;
    }
}

} // namespace miqu
