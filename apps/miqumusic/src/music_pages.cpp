#include "music_helpers.hpp"

namespace miqu {

void MusicApp::populate_library() {
    auto config = Config::get();
    if (!config || !m_sidebar_list) return;

    m_sidebar_list->clear_items();

    struct LibraryEntry {
        const char* title;
        const char* icon;
    };
    const LibraryEntry entries[] = {
        {"Now Playing", "media-playback-start"},
        {"Queue", "view-list-symbolic"},
        {"Playlists", "playlist"},
        {"Albums", "media-optical"},
        {"Database", "drive-harddisk"},
        {"Folders", "folder"},
    };

    for (const auto& entry : entries) {
        auto row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->padding(10, 6)
            ->spacing(10)
            ->gravity(Gravity::CenterVertical)
            ->build();

        auto icon = ImageViewBuilder::create()
            ->source(entry.icon)
            ->targetSize(18)
            ->fitMode(FitMode::Contain)
            ->autoTint(true)
            ->build();
        row->add_view(icon, LayoutParams(18, 18, Gravity::CenterVertical));

        auto label = TextViewBuilder::create(entry.title)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->ellipsize(true)
            ->maxLines(1)
            ->build();
        row->add_view(label, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));

        m_sidebar_list->add_item(row);
    }
    m_sidebar_list->set_selected_index(1);
}

void MusicApp::poll_mpd_status() {
    MpdStatus next = m_mpd.fetch_status();
    bool track_or_state_changed = !m_has_initial_sync ||
                                  (next.connected != m_status.connected) ||
                                  (next.song_id != m_status.song_id) ||
                                  (next.state != m_status.state);
    bool need_queue_refresh = track_or_state_changed ||
                              (next.queue_version != m_last_queue_version);

    m_status = next;
    m_last_queue_version = next.queue_version;
    m_has_initial_sync = true;
    if (m_status.volume > 0) m_last_nonzero_vol = m_status.volume;

    apply_status_to_ui(m_status);
    if (m_view_pager) {
        int page = m_view_pager->get_current_page();
        if (need_queue_refresh && page == 1) {
            refresh_queue();
        } else if (track_or_state_changed && page == 2 && !m_selected_playlist.empty()) {
            populate_playlists_list();
        } else if (track_or_state_changed && page == 3 && !m_selected_album.empty()) {
            populate_albums_list();
        } else if (track_or_state_changed && page == 4) {
            populate_database_list();
        }
    }
}

void MusicApp::apply_status_to_ui(const MpdStatus& st) {
    auto config = Config::get();
    if (!config) return;

    const bool playing = (st.state == MPD_STATE_PLAY);
    const bool paused = (st.state == MPD_STATE_PAUSE);
    const bool active_track = (playing || paused) && !st.current_track.title.empty();

    std::string state_str = "MPD Disconnected";
    if (st.connected) {
        if (playing) state_str = "Playing";
        else if (paused) state_str = "Paused";
        else state_str = "Stopped";
    }

    if (m_np_play_btn) {
        m_np_play_btn->set_icon(playing ? "media-playback-pause" : "media-playback-start");
    }

    if (m_np_title) {
        m_np_title->set_text(active_track ? st.current_track.title : (st.connected ? "Not Playing" : "MPD Disconnected"));
    }
    if (m_np_artist) {
        m_np_artist->set_text(active_track ? (st.current_track.artist + " \u2022 " + st.current_track.album)
                                           : (st.connected ? "Queue ready" : "Start mpd daemon to play"));
    }
    if (m_np_time_elapsed) {
        m_np_time_elapsed->set_text(MpdBackend::format_duration(st.elapsed_sec));
    }
    if (m_np_time_total) {
        m_np_time_total->set_text(MpdBackend::format_duration(st.total_sec));
    }
    if (m_np_seek_slider) {
        m_suppress_seek_sync = true;
        float progress = (st.total_sec > 0)
                             ? std::clamp(static_cast<float>(st.elapsed_sec) / static_cast<float>(st.total_sec), 0.0f, 1.0f)
                             : 0.0f;
        m_np_seek_slider->set_value(progress);
        m_suppress_seek_sync = false;
    }
    if (m_np_volume_slider && st.volume >= 0) {
        m_suppress_volume_sync = true;
        m_np_volume_slider->set_value(std::clamp(static_cast<float>(st.volume) / 100.0f, 0.0f, 1.0f));
        m_suppress_volume_sync = false;
        if (m_np_volume_icon) {
            if (st.volume <= 0) m_np_volume_icon->set_image_resource("audio-volume-muted");
            else if (st.volume < 34) m_np_volume_icon->set_image_resource("audio-volume-low");
            else if (st.volume < 67) m_np_volume_icon->set_image_resource("audio-volume-medium");
            else m_np_volume_icon->set_image_resource("audio-volume-high");
        }
    }

    // Page 0: Now Playing
    if (m_np_page_state) m_np_page_state->set_text(state_str);
    if (m_np_page_track) {
        m_np_page_track->set_text(active_track ? st.current_track.title : state_str);
    }
    if (m_np_page_artist) {
        m_np_page_artist->set_text(active_track ? (st.current_track.artist + " \u2022 " + st.current_track.album)
                                                : "Select a track from Queue, Albums, Database, or Folders");
    }
    if (m_np_page_uri) {
        m_np_page_uri->set_text(active_track ? st.current_track.uri : "");
    }

    auto update_mode_pill = [&](const ActionButtonRefs& refs, bool on) {
        if (!refs.btn) return;
        refs.btn->set_enabled(st.connected);
        refs.btn->set_selected(on && st.connected, config->colors.primary.with_alpha(0.22f));
        if (refs.icon) refs.icon->set_alpha(st.connected ? (on ? 1.0f : 0.65f) : 0.32f);
        if (refs.label) {
            refs.label->set_text_color(!st.connected
                                           ? config->colors.on_surface_variant.with_alpha(0.32f)
                                           : (on ? config->colors.primary : config->colors.on_surface));
        }
    };
    update_mode_pill(m_mode_repeat, st.repeat);
    update_mode_pill(m_mode_random, st.random);
    update_mode_pill(m_mode_single, st.single);
    update_mode_pill(m_mode_consume, st.consume);

    if (m_visualizer) {
        m_visualizer->set_playing(playing);
        set_action_state(m_vis_mode_btn, config, true, m_visualizer->get_mode_name());
    }
    update_album_art(st.current_track, active_track);
    update_visualizer_timer();
}

void MusicApp::refresh_active_page() {
    if (!m_view_pager) return;
    switch (m_view_pager->get_current_page()) {
        case 0: apply_status_to_ui(m_status); break;
        case 1: refresh_queue(); break;
        case 2: refresh_playlists(); break;
        case 3: refresh_albums(); break;
        case 4: refresh_database(); break;
        case 5: refresh_folders(); break;
        default: break;
    }
    update_visualizer_timer();
}

void MusicApp::refresh_queue() {
    m_queue_tracks = m_mpd.fetch_queue();
    populate_queue_list();
    update_queue_header();
}

void MusicApp::populate_queue_list() {
    auto config = Config::get();
    if (!config || !m_queue_list) return;

    auto prev_sel = m_queue_list->get_selected_indices();
    m_queue_list->clear_items();
    m_filtered_queue.clear();

    for (size_t i = 0; i < m_queue_tracks.size(); ++i) {
        if (!track_matches(m_queue_tracks[i], m_search_query)) continue;
        const bool is_active = (m_status.state == MPD_STATE_PLAY || m_status.state == MPD_STATE_PAUSE) &&
                               (m_queue_tracks[i].id == m_status.song_id);
        m_queue_list->add_item(make_track_row(config, i, m_queue_tracks[i], is_active,
                                              m_status.state == MPD_STATE_PAUSE));
        m_filtered_queue.push_back(i);
    }

    if (!prev_sel.empty()) {
        std::unordered_set<int> clamped;
        for (int idx : prev_sel) {
            if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_queue.size()) {
                clamped.insert(idx);
            }
        }
        if (!clamped.empty()) m_queue_list->set_selected_indices(clamped);
    }
}

void MusicApp::update_queue_header() {
    auto config = Config::get();
    if (!config) return;

    const size_t total = m_filtered_queue.size();
    const size_t selected = get_effective_selection(m_queue_list).size();

    if (m_queue_count_label) {
        if (total == 0) m_queue_count_label->set_text("0 tracks");
        else if (selected > 0) m_queue_count_label->set_text(std::to_string(selected) + " of " + std::to_string(total) + " selected");
        else m_queue_count_label->set_text(std::to_string(total) + (total == 1 ? " track" : " tracks"));
    }

    const bool has_tracks = (total > 0);
    const bool has_sel = (selected > 0);
    set_action_state(m_queue_play, config, has_tracks, has_sel ? "Play" : "Play All");
    set_action_state(m_queue_remove, config, has_sel,
                     selected > 1 ? ("Remove (" + std::to_string(selected) + ")") : "Remove");
    set_action_state(m_queue_clear, config, !m_queue_tracks.empty(), "Clear");
}

void MusicApp::play_queue_row(int filtered_index) {
    if (filtered_index < 0 || static_cast<size_t>(filtered_index) >= m_filtered_queue.size()) return;
    const auto& track = m_queue_tracks[m_filtered_queue[static_cast<size_t>(filtered_index)]];
    m_mpd.play_pos(track.pos);
    poll_mpd_status();
    refresh_queue();
}

void MusicApp::remove_selected_from_queue() {
    if (!m_queue_list) return;
    std::vector<unsigned> ids;
    for (int idx : get_effective_selection(m_queue_list)) {
        if (idx >= 0 && static_cast<size_t>(idx) < m_filtered_queue.size()) {
            ids.push_back(m_queue_tracks[m_filtered_queue[static_cast<size_t>(idx)]].id);
        }
    }
    if (ids.empty()) return;
    m_mpd.remove_queue_ids(ids);
    m_queue_list->clear_selection();
    poll_mpd_status();
    refresh_queue();
}

void MusicApp::clear_queue() {
    if (m_queue_tracks.empty()) return;
    m_mpd.clear_queue();
    if (m_queue_list) m_queue_list->clear_selection();
    poll_mpd_status();
    refresh_queue();
}

void MusicApp::refresh_playlists() {
    if (m_selected_playlist.empty()) {
        m_playlists = m_mpd.fetch_playlists();
    } else {
        m_playlist_tracks = m_mpd.fetch_playlist_tracks(m_selected_playlist);
    }
    populate_playlists_list();
    update_playlists_header();
}

void MusicApp::populate_playlists_list() {
    auto config = Config::get();
    if (!config || !m_playlists_list) return;

    m_playlists_list->clear_items();
    m_filtered_playlists.clear();
    m_filtered_playlist_tracks.clear();

    if (m_selected_playlist.empty()) {
        for (size_t i = 0; i < m_playlists.size(); ++i) {
            if (!icase_contains(m_playlists[i].name, m_search_query)) continue;
            m_playlists_list->add_item(make_icon_row(config, "playlist", m_playlists[i].name));
            m_filtered_playlists.push_back(i);
        }
    } else {
        for (size_t i = 0; i < m_playlist_tracks.size(); ++i) {
            if (!track_matches(m_playlist_tracks[i], m_search_query)) continue;
            const bool is_active = (m_status.state == MPD_STATE_PLAY || m_status.state == MPD_STATE_PAUSE) &&
                                   (m_playlist_tracks[i].uri == m_status.current_track.uri);
            m_playlists_list->add_item(make_track_row(config, i, m_playlist_tracks[i], is_active,
                                                      m_status.state == MPD_STATE_PAUSE));
            m_filtered_playlist_tracks.push_back(i);
        }
    }
}

void MusicApp::update_playlists_header() {
    auto config = Config::get();
    if (!config) return;
    const bool in_playlist = !m_selected_playlist.empty();
    const size_t total = in_playlist ? m_filtered_playlist_tracks.size() : m_filtered_playlists.size();
    const size_t sel = get_effective_selection(m_playlists_list).size();

    if (m_playlists_title) m_playlists_title->set_text(in_playlist ? m_selected_playlist : "Playlists");
    if (m_playlists_count_label) {
        if (sel > 0) m_playlists_count_label->set_text(std::to_string(sel) + " of " + std::to_string(total) + " selected");
        else if (in_playlist) m_playlists_count_label->set_text(std::to_string(total) + (total == 1 ? " track" : " tracks"));
        else m_playlists_count_label->set_text(std::to_string(total) + (total == 1 ? " playlist" : " playlists"));
    }
    set_action_state(m_pl_back, config, in_playlist, "Back");
    set_action_state(m_pl_load, config, in_playlist ? (total > 0) : (sel > 0),
                     sel > 1 ? ("Add (" + std::to_string(sel) + ")") : "Add");
    set_action_state(m_pl_play, config, in_playlist ? (total > 0) : (sel > 0),
                     (in_playlist && sel == 0) ? "Play All" : "Play");
    set_action_state(m_pl_delete, config, !in_playlist && sel > 0,
                     sel > 1 ? ("Delete (" + std::to_string(sel) + ")") : "Delete");
}

void MusicApp::refresh_albums() {
    if (m_selected_album.empty()) {
        m_albums = m_mpd.fetch_albums();
    } else {
        m_album_tracks = m_mpd.fetch_album_tracks(m_selected_album);
    }
    populate_albums_list();
    update_albums_header();
}

void MusicApp::populate_albums_list() {
    auto config = Config::get();
    if (!config || !m_albums_list) return;

    const int inner_rad = get_inner_radius(config);
    m_albums_list->clear_items();
    m_album_grid_tiles.clear();
    m_filtered_albums.clear();
    m_filtered_album_tracks.clear();

    if (m_selected_album.empty()) {
        if (m_albums_grid) m_albums_grid->set_visibility(Visibility::Visible);
        m_albums_list->set_visibility(Visibility::Gone);

        for (size_t i = 0; i < m_albums.size(); ++i) {
            if (!icase_contains(m_albums[i], m_search_query)) continue;
            m_filtered_albums.push_back(i);
        }
        m_album_grid_tiles.resize(m_filtered_albums.size());
        if (m_albums_grid) {
            m_albums_grid->set_item_provider(
                m_filtered_albums.size(),
                [this, config, inner_rad](size_t idx) -> std::shared_ptr<View> {
                    if (idx >= m_filtered_albums.size() || idx >= m_album_grid_tiles.size()) return nullptr;
                    if (!m_album_grid_tiles[idx]) {
                        const std::string& album_name = m_albums[m_filtered_albums[idx]];
                        std::string art_path = m_mpd.fetch_album_art_for_album(album_name);
                        m_album_grid_tiles[idx] = make_album_grid_tile(config, album_name, art_path, inner_rad);
                    }
                    return m_album_grid_tiles[idx];
                });
        }
    } else {
        if (m_albums_grid) m_albums_grid->set_visibility(Visibility::Gone);
        m_albums_list->set_visibility(Visibility::Visible);

        for (size_t i = 0; i < m_album_tracks.size(); ++i) {
            if (!track_matches(m_album_tracks[i], m_search_query)) continue;
            const bool is_active = (m_status.state == MPD_STATE_PLAY || m_status.state == MPD_STATE_PAUSE) &&
                                   (m_album_tracks[i].uri == m_status.current_track.uri);
            m_albums_list->add_item(make_track_row(config, i, m_album_tracks[i], is_active,
                                                   m_status.state == MPD_STATE_PAUSE));
            m_filtered_album_tracks.push_back(i);
        }
    }
    set_active_pillar(m_active_pillar);
}

void MusicApp::update_albums_header() {
    auto config = Config::get();
    if (!config) return;
    const bool in_album = !m_selected_album.empty();
    const size_t total = in_album ? m_filtered_album_tracks.size() : m_filtered_albums.size();
    const size_t sel = in_album
        ? get_effective_selection(m_albums_list).size()
        : get_effective_selection(m_albums_grid).size();

    if (m_albums_title) m_albums_title->set_text(in_album ? m_selected_album : "Albums");
    if (m_albums_count_label) {
        if (sel > 0) m_albums_count_label->set_text(std::to_string(sel) + " of " + std::to_string(total) + " selected");
        else if (in_album) m_albums_count_label->set_text(std::to_string(total) + (total == 1 ? " track" : " tracks"));
        else m_albums_count_label->set_text(std::to_string(total) + (total == 1 ? " album" : " albums"));
    }

    set_action_state(m_alb_back, config, in_album, "Back");
    set_action_state(m_alb_add, config, in_album ? (total > 0) : (sel > 0),
                     sel > 1 ? ("Add (" + std::to_string(sel) + ")") : "Add");
    set_action_state(m_alb_play, config, in_album ? (total > 0) : (sel > 0),
                     (in_album && sel == 0) ? "Play All" : "Play");
}

void MusicApp::refresh_database() {
    if (!m_db_loaded) {
        m_db_tracks = m_mpd.fetch_all_songs();
        m_db_loaded = true;
    }
    populate_database_list();
    update_database_header();
}

void MusicApp::populate_database_list() {
    auto config = Config::get();
    if (!config || !m_db_list) return;

    m_db_list->clear_items();
    m_filtered_db.clear();
    for (size_t i = 0; i < m_db_tracks.size(); ++i) {
        if (!track_matches(m_db_tracks[i], m_search_query)) continue;
        const bool is_active = (m_status.state == MPD_STATE_PLAY || m_status.state == MPD_STATE_PAUSE) &&
                               (m_db_tracks[i].uri == m_status.current_track.uri);
        m_db_list->add_item(make_track_row(config, m_filtered_db.size(), m_db_tracks[i], is_active,
                                           m_status.state == MPD_STATE_PAUSE));
        m_filtered_db.push_back(i);
    }
}

void MusicApp::update_database_header() {
    auto config = Config::get();
    if (!config) return;
    const size_t total = m_filtered_db.size();
    const size_t sel = get_effective_selection(m_db_list).size();

    if (m_db_count_label) {
        if (sel > 0) m_db_count_label->set_text(std::to_string(sel) + " of " + std::to_string(total) + " selected");
        else m_db_count_label->set_text(std::to_string(total) + (total == 1 ? " track" : " tracks"));
    }
    set_action_state(m_db_add, config, sel > 0, sel > 1 ? ("Add (" + std::to_string(sel) + ")") : "Add");
    set_action_state(m_db_play, config, sel > 0, "Play");
    set_action_state(m_db_rescan, config, m_status.connected, "Rescan");
}

void MusicApp::refresh_folders() {
    m_folder_entries = m_mpd.fetch_directory(m_current_dir);
    populate_folders_list();
    update_folders_header();
}

void MusicApp::populate_folders_list() {
    auto config = Config::get();
    if (!config || !m_folders_list) return;

    m_folders_list->clear_items();
    m_filtered_folders.clear();
    for (size_t i = 0; i < m_folder_entries.size(); ++i) {
        const auto& e = m_folder_entries[i];
        if (!icase_contains(e.name, m_search_query) && !icase_contains(e.uri, m_search_query)) continue;
        const char* icon = "audio-x-generic";
        std::string trailing;
        if (e.type == MpdBrowseEntry::Type::Directory) {
            icon = "folder";
        } else if (e.type == MpdBrowseEntry::Type::Playlist) {
            icon = "playlist";
        } else {
            trailing = MpdBackend::format_duration(e.track.duration_sec);
        }
        m_folders_list->add_item(make_icon_row(config, icon, e.name, trailing));
        m_filtered_folders.push_back(i);
    }
}

void MusicApp::update_folders_header() {
    auto config = Config::get();
    if (!config) return;
    const size_t total = m_filtered_folders.size();
    const size_t sel = get_effective_selection(m_folders_list).size();

    if (m_folders_title) {
        m_folders_title->set_text(m_current_dir.empty() ? "Folders" : ("Folders / " + m_current_dir));
    }
    if (m_folders_count_label) {
        if (sel > 0) m_folders_count_label->set_text(std::to_string(sel) + " of " + std::to_string(total) + " selected");
        else m_folders_count_label->set_text(std::to_string(total) + (total == 1 ? " item" : " items"));
    }
    set_action_state(m_fld_up, config, !m_current_dir.empty(), "Up");
    set_action_state(m_fld_add, config, sel > 0, sel > 1 ? ("Add (" + std::to_string(sel) + ")") : "Add");
    set_action_state(m_fld_play, config, sel > 0, "Play");
}

std::shared_ptr<ListView> MusicApp::get_active_content_list() const {
    if (!m_view_pager) return nullptr;
    switch (m_view_pager->get_current_page()) {
        case 1: return m_queue_list;
        case 2: return m_playlists_list;
        case 3: return m_albums_list;
        case 4: return m_db_list;
        case 5: return m_folders_list;
        default: return nullptr;
    }
}


} // namespace miqu
