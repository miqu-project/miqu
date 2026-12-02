#pragma once

#include "mpd_backend.hpp"
#include "visualizer_view.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace miqu {

class QueueHoverCard : public CardView {
public:
    QueueHoverCard() { update_visual_state(); }
    ~QueueHoverCard() override = default;

    void set_default_background(const Color& bg) {
        m_default_bg = bg;
        update_visual_state();
    }

    void set_selected(bool selected, const Color& bg) {
        m_selected = selected;
        m_selected_bg = bg;
        update_visual_state();
    }

    void set_enabled(bool enabled) {
        if (m_enabled == enabled) return;
        m_enabled = enabled;
        if (!m_enabled) m_hovered = false;
        update_visual_state();
        request_redraw();
    }
    bool is_enabled() const { return m_enabled; }

    bool on_mouse_move(int lx, int ly, const Rect& bounds) override {
        bool was_hovered = m_hovered;
        m_hovered = m_enabled && bounds.contains(Point(lx, ly));
        if (m_hovered != was_hovered) {
            update_visual_state();
            request_redraw();
        }
        CardView::on_mouse_move(lx, ly, bounds);
        return (m_hovered != was_hovered) || m_hovered;
    }

private:
    void update_visual_state() {
        auto config = Config::get();
        if (m_selected) {
            set_card_background_color(m_selected_bg);
        } else if (m_enabled && m_hovered) {
            Color hover_col = config ? config->colors.on_surface.with_alpha(0.08f) : Color(1, 1, 1, 0.08f);
            set_card_background_color(hover_col);
        } else {
            set_card_background_color(m_default_bg);
        }
        set_stroke(0, Color::transparent());
        set_style(CardStyle::Filled);
    }

    Color m_default_bg = Color::transparent();
    Color m_selected_bg = Color::transparent();
    bool m_selected = false;
    bool m_hovered = false;
    bool m_enabled = true;
};

class PillarBodyLayout : public LinearLayout {
public:
    explicit PillarBodyLayout(std::function<void(int, int)> on_press)
        : m_on_press(std::move(on_press)) {}
    ~PillarBodyLayout() override = default;

    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override {
        if (button == MouseButton::Left && pressed && m_on_press) {
            m_on_press(lx, ly);
        }
        return LinearLayout::on_mouse_button(lx, ly, button, pressed, bounds);
    }

private:
    std::function<void(int, int)> m_on_press;
};

struct ActionButtonRefs {
    std::shared_ptr<QueueHoverCard> btn;
    std::shared_ptr<ImageView> icon;
    std::shared_ptr<TextView> label;
};

class MusicApp {
public:
    explicit MusicApp(std::shared_ptr<AppEngine> engine);
    ~MusicApp();

    bool init();
    void sync_theme();

    std::shared_ptr<Window> get_window() const { return m_window; }

private:
    enum class ActivePillar { Left, Middle };

    void setup_ui();
    void populate_library();

    void poll_mpd_status();
    void apply_status_to_ui(const MpdStatus& st);
    void refresh_active_page();

    void refresh_queue();
    void populate_queue_list();
    void update_queue_header();
    void play_queue_row(int filtered_index);
    void remove_selected_from_queue();
    void clear_queue();

    void refresh_playlists();
    void populate_playlists_list();
    void update_playlists_header();

    void refresh_albums();
    void populate_albums_list();
    void update_albums_header();

    void refresh_database();
    void populate_database_list();
    void update_database_header();

    void refresh_folders();
    void populate_folders_list();
    void update_folders_header();

    void set_active_pillar(ActivePillar pillar);
    void update_pillar_borders();
    std::shared_ptr<ListView> get_active_content_list() const;
    void unfocus_search_if_needed();
    void activate_selected_row(int page);
    void go_back_in_page(int page);
    void update_album_art(const MpdTrack& track, bool active_track);
    void update_visualizer_timer();

    std::shared_ptr<AppEngine> m_engine;
    std::shared_ptr<Window> m_window;
    MpdBackend m_mpd;
    uint64_t m_poll_timer_id = 0;
    uint64_t m_vis_timer_id = 0;

    MpdStatus m_status;
    unsigned m_last_queue_version = 0;
    bool m_has_initial_sync = false;
    bool m_suppress_seek_sync = false;
    bool m_suppress_volume_sync = false;
    int m_last_nonzero_vol = 75;
    std::string m_search_query;
    std::string m_current_art_uri;
    std::string m_current_art_path;

    // Top bar
    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<LinearLayout> m_top_bar;
    std::shared_ptr<ImageView> m_app_icon;
    std::shared_ptr<CardView> m_app_logo_box;
    std::shared_ptr<SearchView> m_search_view;
    std::shared_ptr<ImageButton> m_close_btn;
    std::shared_ptr<DividerView> m_top_divider;

    // Body + Pillars
    std::shared_ptr<PillarBodyLayout> m_body_layout;
    std::shared_ptr<LinearLayout> m_sidebar_pillar;
    std::shared_ptr<TextView> m_sidebar_header_title;
    std::shared_ptr<DividerView> m_sidebar_header_divider;
    std::shared_ptr<ListView> m_sidebar_list;
    std::shared_ptr<DividerView> m_sidebar_divider;
    std::shared_ptr<LinearLayout> m_content_pillar;
    std::shared_ptr<ViewPager> m_view_pager;
    ActivePillar m_active_pillar = ActivePillar::Middle;
    std::vector<std::shared_ptr<DividerView>> m_page_dividers;

    // Page 0: Now Playing
    std::shared_ptr<TextView> m_np_page_title;
    std::shared_ptr<TextView> m_np_page_state;
    std::shared_ptr<CardView> m_np_page_card;
    std::shared_ptr<ImageView> m_np_page_art;
    std::shared_ptr<TextView> m_np_page_track;
    std::shared_ptr<TextView> m_np_page_artist;
    std::shared_ptr<TextView> m_np_page_uri;
    ActionButtonRefs m_mode_repeat;
    ActionButtonRefs m_mode_random;
    ActionButtonRefs m_mode_single;
    ActionButtonRefs m_mode_consume;
    ActionButtonRefs m_vis_mode_btn;
    std::shared_ptr<CardView> m_vis_card;
    std::shared_ptr<VisualizerView> m_visualizer;

    // Page 1: Queue
    std::shared_ptr<TextView> m_queue_title;
    std::shared_ptr<TextView> m_queue_count_label;
    ActionButtonRefs m_queue_play;
    ActionButtonRefs m_queue_remove;
    ActionButtonRefs m_queue_clear;
    std::shared_ptr<ListView> m_queue_list;
    std::vector<MpdTrack> m_queue_tracks;
    std::vector<size_t> m_filtered_queue;

    // Page 2: Playlists
    std::shared_ptr<TextView> m_playlists_title;
    std::shared_ptr<TextView> m_playlists_count_label;
    ActionButtonRefs m_pl_back;
    ActionButtonRefs m_pl_load;
    ActionButtonRefs m_pl_play;
    ActionButtonRefs m_pl_delete;
    std::shared_ptr<ListView> m_playlists_list;
    std::vector<MpdPlaylistInfo> m_playlists;
    std::vector<size_t> m_filtered_playlists;
    std::vector<MpdTrack> m_playlist_tracks;
    std::vector<size_t> m_filtered_playlist_tracks;
    std::string m_selected_playlist;

    // Page 3: Albums
    std::shared_ptr<TextView> m_albums_title;
    std::shared_ptr<TextView> m_albums_count_label;
    ActionButtonRefs m_alb_back;
    ActionButtonRefs m_alb_add;
    ActionButtonRefs m_alb_play;
    std::shared_ptr<GridView> m_albums_grid;
    std::vector<std::shared_ptr<View>> m_album_grid_tiles;
    std::shared_ptr<ListView> m_albums_list;
    std::vector<std::string> m_albums;
    std::vector<size_t> m_filtered_albums;
    std::vector<MpdTrack> m_album_tracks;
    std::vector<size_t> m_filtered_album_tracks;
    std::string m_selected_album;

    // Page 4: Database
    std::shared_ptr<TextView> m_db_title;
    std::shared_ptr<TextView> m_db_count_label;
    ActionButtonRefs m_db_add;
    ActionButtonRefs m_db_play;
    ActionButtonRefs m_db_rescan;
    std::shared_ptr<ListView> m_db_list;
    std::vector<MpdTrack> m_db_tracks;
    std::vector<size_t> m_filtered_db;
    bool m_db_loaded = false;

    // Page 5: Folders
    std::shared_ptr<TextView> m_folders_title;
    std::shared_ptr<TextView> m_folders_count_label;
    ActionButtonRefs m_fld_up;
    ActionButtonRefs m_fld_add;
    ActionButtonRefs m_fld_play;
    std::shared_ptr<ListView> m_folders_list;
    std::vector<MpdBrowseEntry> m_folder_entries;
    std::vector<size_t> m_filtered_folders;
    std::string m_current_dir;

    // Bottom Now Playing bar
    std::shared_ptr<DividerView> m_bottom_divider;
    std::shared_ptr<LinearLayout> m_now_playing_bar;
    std::shared_ptr<CardView> m_np_art_box;
    std::shared_ptr<ImageView> m_np_art_icon;
    std::shared_ptr<TextView> m_np_title;
    std::shared_ptr<TextView> m_np_artist;
    std::shared_ptr<ImageButton> m_np_prev_btn;
    std::shared_ptr<ImageButton> m_np_play_btn;
    std::shared_ptr<ImageButton> m_np_next_btn;
    std::shared_ptr<TextView> m_np_time_elapsed;
    std::shared_ptr<Slider> m_np_seek_slider;
    std::shared_ptr<TextView> m_np_time_total;
    std::shared_ptr<QueueHoverCard> m_np_vol_btn;
    std::shared_ptr<ImageView> m_np_volume_icon;
    std::shared_ptr<Slider> m_np_volume_slider;
};

} // namespace miqu
