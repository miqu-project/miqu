#pragma once

#include <miqutoolkit/miqutoolkit.hpp>
#include <atomic>
#include <filesystem>
#include <memory>
#include <string>
#include <vector>

namespace miqu {

class ZoomableImageView;
class HoverCardView;
class CommandIconView;

struct ImageFolderEntry {
    std::filesystem::path dir;
    std::string name;
    std::string preview_image;
    size_t image_count = 0;
};

class GalleryApp {
public:
    explicit GalleryApp(std::shared_ptr<AppEngine> engine, const std::string& image_path = "");
    ~GalleryApp();

    bool init();
    void sync_theme();

    std::shared_ptr<Window> get_window() const { return m_window; }

private:
    void setup_ui();
    void build_home_page();
    void build_gallery_page();
    void build_viewer_page();

    void scan_folders_async();
    void populate_home_views();
    void open_folder(const std::filesystem::path& dir, bool push_page = true);
    void populate_gallery_views();
    void open_viewer(size_t idx, bool push_page = true);
    void step_image(int delta);
    void toggle_view_mode();
    void update_nav_chrome();

    void load_image();
    void update_title();
    void update_command_bar_state();
    void rotate_by(int delta_degrees);
    void set_as_wallpaper();
    void copy_image_path();
    void show_properties_popup();
    void show_context_menu(int lx, int ly);
    bool has_valid_image() const;

    std::shared_ptr<AppEngine> m_engine;
    std::filesystem::path m_initial_arg;
    std::filesystem::path m_image_path;
    std::shared_ptr<Window> m_window;

    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<LinearLayout> m_top_bar;
    std::shared_ptr<ImageButton> m_back_btn;
    std::shared_ptr<ImageView> m_app_icon;
    std::shared_ptr<CardView> m_app_logo_box;
    std::shared_ptr<TextView> m_title_label;
    std::shared_ptr<ImageButton> m_view_mode_btn;
    std::shared_ptr<ImageButton> m_refresh_btn;
    std::shared_ptr<ImageButton> m_close_btn;
    std::shared_ptr<DividerView> m_top_divider;

    std::shared_ptr<NavigationView> m_nav_view;

    // Page 1: Home (Folders with images)
    std::shared_ptr<LinearLayout> m_home_page;
    std::shared_ptr<GridView> m_home_grid;
    std::shared_ptr<ListView> m_home_list;
    std::shared_ptr<TextView> m_home_status;
    std::vector<ImageFolderEntry> m_folders;
    bool m_scanning_folders = false;

    // Page 2: Gallery View (Images in selected folder)
    std::shared_ptr<LinearLayout> m_gallery_page;
    std::shared_ptr<GridView> m_gallery_grid;
    std::shared_ptr<ListView> m_gallery_list;
    std::shared_ptr<TextView> m_gallery_status;
    std::filesystem::path m_current_folder;
    std::vector<std::filesystem::path> m_folder_images;
    int m_current_image_idx = -1;

    // Page 3: Viewer
    std::shared_ptr<LinearLayout> m_viewer_page;
    std::shared_ptr<LinearLayout> m_command_bar;
    std::shared_ptr<HoverCardView> m_prev_btn;
    std::shared_ptr<CommandIconView> m_prev_icon;
    std::shared_ptr<HoverCardView> m_next_btn;
    std::shared_ptr<CommandIconView> m_next_icon;
    std::shared_ptr<DividerView> m_cmd_sep0;
    std::shared_ptr<HoverCardView> m_zoom_out_btn;
    std::shared_ptr<CommandIconView> m_zoom_out_icon;
    std::shared_ptr<HoverCardView> m_zoom_in_btn;
    std::shared_ptr<CommandIconView> m_zoom_in_icon;
    std::shared_ptr<HoverCardView> m_zoom_fit_btn;
    std::shared_ptr<CommandIconView> m_zoom_fit_icon;
    std::shared_ptr<HoverCardView> m_zoom_native_btn;
    std::shared_ptr<CommandIconView> m_zoom_native_icon;
    std::shared_ptr<DividerView> m_cmd_sep1;
    std::shared_ptr<HoverCardView> m_rotate_left_btn;
    std::shared_ptr<CommandIconView> m_rotate_left_icon;
    std::shared_ptr<HoverCardView> m_rotate_right_btn;
    std::shared_ptr<CommandIconView> m_rotate_right_icon;
    std::shared_ptr<DividerView> m_cmd_sep2;
    std::shared_ptr<HoverCardView> m_wallpaper_btn;
    std::shared_ptr<CommandIconView> m_wallpaper_icon;
    std::shared_ptr<HoverCardView> m_copy_path_btn;
    std::shared_ptr<CommandIconView> m_copy_path_icon;
    std::shared_ptr<HoverCardView> m_properties_btn;
    std::shared_ptr<CommandIconView> m_properties_icon;
    std::shared_ptr<DividerView> m_command_divider;

    std::shared_ptr<FrameLayout> m_canvas_frame;
    std::shared_ptr<ZoomableImageView> m_image_view;
    std::shared_ptr<PopupMenu> m_context_menu;
    std::shared_ptr<PopupWindow> m_properties_popup;
    int m_rotation_deg = 0;
    bool m_is_grid_mode = true;
    std::shared_ptr<std::atomic<bool>> m_alive = std::make_shared<std::atomic<bool>>(true);
};

} // namespace miqu
