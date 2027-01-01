#pragma once

#include "files_model.hpp"
#include "udisks2_client.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <filesystem>
#include <memory>
#include <vector>
#include <string>
#include <functional>
#include <unordered_set>
#include <atomic>

namespace miqu {

enum class ExplorerViewMode {
    Grid,
    List,
    Details
};

enum class ActivePillar {
    Left,
    Middle,
    Right
};

enum class SortField {
    Name,
    Modified,
    Type,
    Size
};

enum class SearchScope {
    CurrentFolder,
    Everywhere
};

struct PlaceEntry {
    std::string title;
    std::string icon;
    std::filesystem::path path;
    std::string object_path;       // UDisks2 block object path
    std::string drive_object_path; // UDisks2 drive object path
    std::string device_path;
    bool is_volume = false;
    bool is_mounted = false;
    bool is_removable = false;
    bool is_optical = false;
    bool can_power_off = false;
};

struct FilesClipboard {
    std::vector<std::filesystem::path> paths;
    bool is_cut = false;
    bool empty() const { return paths.empty(); }
    void clear() { paths.clear(); is_cut = false; }
};

struct PickerConfig {
    bool enabled = false;
    bool allow_multiple = false;
    bool directory_only = false;
    std::function<bool(const std::filesystem::path&, bool is_dir)> filter;
    std::function<void(const std::vector<std::filesystem::path>&)> on_activate;
};

struct FileOpProgressState;

class ExplorerView : public LinearLayout {
public:
    explicit ExplorerView(const std::string& start_path = "", bool show_hidden = false);
    ~ExplorerView() override {
        m_udisks2.stop_monitor();
        if (m_alive) m_alive->store(false);
        if (m_progress_popup && m_progress_popup->is_showing()) {
            m_progress_popup->dismiss();
        }
        if (m_preview_debounce_timer != 0) {
            if (auto* eng = AppEngine::instance()) {
                eng->cancel_delayed(m_preview_debounce_timer);
            }
            m_preview_debounce_timer = 0;
        }
    }

    void set_explorer_window(std::shared_ptr<Window> window) { m_window = std::move(window); }
    void set_on_state_changed(std::function<void()> cb) { m_on_state_changed = std::move(cb); }
    void set_on_selection_changed(std::function<void()> cb) { m_on_selection_changed = std::move(cb); }
    void set_picker_mode(PickerConfig config);
    void refresh_filter() { apply_sort_and_filter(); }
    std::vector<std::shared_ptr<FileItem>> get_selected_items() const { return get_selected_or_cursor_items(); }

    // Navigation & History
    void navigate_to_dir(const std::filesystem::path& dir, bool push_history = true, const std::string& select_path = "");
    bool navigate_back();
    bool navigate_forward();
    bool navigate_up();
    bool navigate_enter();

    bool can_navigate_back() const { return !m_back_stack.empty(); }
    bool can_navigate_forward() const { return !m_forward_stack.empty(); }
    bool can_navigate_up() const {
        return !m_current_dir.empty() && m_current_dir.has_parent_path() && m_current_dir != m_current_dir.parent_path();
    }

    const std::filesystem::path& get_current_dir() const { return m_current_dir; }
    std::string get_current_dir_title() const;

    // View Modes & Panes
    void set_view_mode(ExplorerViewMode mode);
    ExplorerViewMode get_view_mode() const { return m_view_mode; }

    void set_preview_visible(bool visible);
    bool is_preview_visible() const { return m_preview_visible; }
    void toggle_preview() { set_preview_visible(!m_preview_visible); }

    void set_sidebar_visible(bool visible);
    bool is_sidebar_visible() const { return m_sidebar_visible; }
    void toggle_sidebar() { set_sidebar_visible(!m_sidebar_visible); }

    void set_active_pillar(ActivePillar pillar, bool auto_select = true);
    ActivePillar get_active_pillar() const { return m_active_pillar; }
    void cycle_active_pillar(bool reverse = false);
    bool is_sidebar_focused() const { return m_active_pillar == ActivePillar::Left; }
    bool is_preview_focused() const { return m_active_pillar == ActivePillar::Right; }
    void set_sidebar_focused(bool focused) {
        set_active_pillar(focused ? ActivePillar::Left : ActivePillar::Middle);
    }

    // Sorting
    void set_sort(SortField field);
    void set_sort(SortField field, bool ascending);
    void set_sort_direction(bool ascending);
    void set_folders_first(bool folders_first);
    std::shared_ptr<PopupMenu> build_sort_menu();
    std::shared_ptr<PopupMenu> build_view_menu();
    SortField get_sort_field() const { return m_sort_field; }
    bool is_sort_ascending() const { return m_sort_ascending; }
    bool is_folders_first() const { return m_folders_first; }

    // Search & Hidden
    void set_search_query(const std::string& query);
    void submit_search(const std::string& query);
    void focus_results();
    const std::string& get_search_query() const { return m_search_query; }
    void set_search_scope(SearchScope scope);
    SearchScope get_search_scope() const { return m_search_scope; }
    bool is_searching() const { return !m_search_query.empty(); }
    void set_show_hidden(bool show);
    bool get_show_hidden() const { return m_show_hidden; }

    // Command Bar State & Actions
    bool has_selection() const;
    size_t get_selection_count() const;
    bool can_paste() const { return !m_clipboard.empty() && !m_current_dir.empty(); }
    bool can_create_in_current_dir() const;
    bool can_open_selection() const;
    bool can_open_with_selection() const;
    bool can_run_python_selection() const;
    bool can_set_wallpaper_selection() const;
    bool can_extract_selection() const;
    bool can_send_to_selection() const;

    void create_new_folder();
    void show_new_menu_dropdown(const std::shared_ptr<View>& anchor);
    void trigger_open(const std::shared_ptr<View>& anchor = nullptr);
    void trigger_open_with(const std::shared_ptr<View>& anchor = nullptr);
    void trigger_run_python();
    void trigger_set_wallpaper();
    void trigger_extract(const std::shared_ptr<View>& anchor = nullptr);
    void trigger_send_to(const std::shared_ptr<View>& anchor = nullptr);
    void trigger_cut();
    void trigger_copy();
    void trigger_copy_path();
    void trigger_open_terminal();
    void trigger_paste();
    void trigger_rename();
    void trigger_trash();
    void trigger_delete_permanently();
    void trigger_select_all();
    void show_properties_for_current();

    // Keyboard, Mouse & Theme
    bool is_inline_renaming() const { return m_editing_item != nullptr; }
    bool handle_key(const KeyPressEvent& event);
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    void sync_theme();
    bool check_and_update_click_debounce();

    // Directory reload
    void reload_current_directory(const std::string& select_path = "");

    // Static utilities
    static std::string resolve_terminal_emulator();
    static bool open_terminal_in(const std::filesystem::path& dir);
    static bool run_in_terminal(const std::filesystem::path& working_dir, const std::string& shell_command);
    static void copy_text_to_clipboard(const std::string& text, const std::string& mime_type = "text/plain");

private:
    void setup_ui();
    void setup_bookmarks();
    void setup_devices();
    void setup_places();
    void rebuild_devices_ui(const std::shared_ptr<Config>& config);
    void sync_sidebar_selection();
    void setup_context_menus();
    void start_directory_load(const std::filesystem::path& dir, const std::string& select_path = "");
    void apply_sort_and_filter(const std::string& select_path = "");
    void rebuild_active_items();
    void update_details_header();
    void update_status_bar();
    void schedule_preview_rebuild();
    void rebuild_preview_pane();
    void notify_state_changed();
    void notify_selection_changed();

    // Row / Tile builders
    std::shared_ptr<View> create_grid_tile(size_t idx, const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config);
    std::shared_ptr<View> create_list_row(const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config);
    std::shared_ptr<View> create_details_row(const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config);
    std::shared_ptr<View> create_sidebar_row(const PlaceEntry& place, const std::shared_ptr<Config>& config);

    // Removable drive / udisks2 management
    void refresh_places();
    void mount_place(const PlaceEntry& place, bool navigate_after = true);
    void unmount_place(const PlaceEntry& place, bool power_off = false);

    // Selection helpers
    int get_cursor_index() const;
    void set_cursor_index(int index);
    std::vector<std::shared_ptr<FileItem>> get_selected_or_cursor_items() const;
    std::shared_ptr<FileItem> get_preview_target_item() const;
    void open_item(const std::shared_ptr<FileItem>& item);

    // Preview renderers (bare-metal)
    void render_empty_preview(const std::shared_ptr<Config>& config);
    void render_multi_preview(const std::vector<std::shared_ptr<FileItem>>& items, const std::shared_ptr<Config>& config);
    void render_image_preview(const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config);
    void render_text_preview(const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config);
    void render_metadata_preview(const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config);
    void show_file_info_popup(const std::shared_ptr<FileItem>& item, int lx = -1, int ly = -1);

    // Context menu & file operations (context_menu.cpp)
    void show_item_context_menu(const std::shared_ptr<FileItem>& item, int lx, int ly);
    void show_empty_context_menu(const std::filesystem::path& dir, int lx, int ly);
    void populate_new_file_items(const std::shared_ptr<PopupMenuBuilder>& builder, const std::filesystem::path& dir);
    void create_new_folder_in(const std::filesystem::path& dir);
    void rename_item(const std::shared_ptr<FileItem>& item);
    void start_inline_rename(const std::shared_ptr<FileItem>& item);
    void commit_inline_rename(const std::shared_ptr<FileItem>& item, const std::string& new_name);
    void cancel_inline_rename();
    void refresh_item_view(const std::shared_ptr<FileItem>& item);
    std::shared_ptr<EditText> create_inline_rename_edit(const std::shared_ptr<FileItem>& item,
                                                        const std::shared_ptr<Config>& config, bool centered);
    void show_text_input_dialog(const std::string& title, const std::string& initial_value,
                                const std::string& confirm_label, std::function<void(const std::string&)> on_confirm);
    void show_confirm_dialog(const std::string& title, const std::string& message,
                             const std::string& confirm_label, bool destructive, std::function<void()> on_confirm);
    void show_progress_popup(const std::shared_ptr<FileOpProgressState>& state);
    void update_progress_popup(const std::shared_ptr<FileOpProgressState>& state);
    void dismiss_progress_popup(const std::shared_ptr<FileOpProgressState>& state);
    void start_file_operation(const std::string& title,
                              std::function<void(const std::shared_ptr<FileOpProgressState>&)> worker,
                              std::function<void(bool cancelled)> on_complete);

    void action_copy_items(const std::vector<std::shared_ptr<FileItem>>& items, bool is_cut);
    void action_paste_into(const std::filesystem::path& target_dir);
    void action_trash_items(const std::vector<std::shared_ptr<FileItem>>& items);
    void action_delete_items(const std::vector<std::shared_ptr<FileItem>>& items);
    void confirm_delete_items(const std::vector<std::shared_ptr<FileItem>>& items);
    void action_add_to_desktop(const std::vector<std::shared_ptr<FileItem>>& items);
    void action_copy_to_desktop(const std::vector<std::shared_ptr<FileItem>>& items);
    void action_move_to_desktop(const std::vector<std::shared_ptr<FileItem>>& items);
    void action_set_as_wallpaper(const std::shared_ptr<FileItem>& item);
    void action_extract_here(const std::filesystem::path& archive_path);
    void action_extract_to(const std::filesystem::path& archive_path);
    std::shared_ptr<PopupMenu> build_extract_menu(const std::filesystem::path& archive_path);
    std::shared_ptr<PopupMenu> build_send_to_menu(const std::vector<std::shared_ptr<FileItem>>& items);

    // State
    std::shared_ptr<Window> m_window;
    std::function<void()> m_on_state_changed;
    std::function<void()> m_on_selection_changed;

    std::filesystem::path m_current_dir;
    std::vector<std::filesystem::path> m_back_stack;
    std::vector<std::filesystem::path> m_forward_stack;

    void cancel_global_search();
    void start_global_search(const std::string& query, bool immediate = false);

    bool m_show_hidden = false;
    std::string m_search_query;
    SearchScope m_search_scope = SearchScope::CurrentFolder;
    bool m_global_search_active = false;
    bool m_global_search_in_progress = false;
    bool m_global_search_truncated = false;
    std::filesystem::path m_global_search_root;
    bool m_focus_first_on_search_result = false;
    std::vector<std::shared_ptr<FileItem>> m_global_search_items;
    std::shared_ptr<std::atomic<uint64_t>> m_global_search_gen = std::make_shared<std::atomic<uint64_t>>(0);
    uint64_t m_global_search_debounce_timer = 0;
    ExplorerViewMode m_view_mode = ExplorerViewMode::Grid;
    SortField m_sort_field = SortField::Name;
    bool m_sort_ascending = true;
    bool m_folders_first = true;
    bool m_preview_visible = true;
    bool m_sidebar_visible = true;
    ActivePillar m_active_pillar = ActivePillar::Middle;
    PickerConfig m_picker;

    std::vector<PlaceEntry> m_bookmarks;
    std::vector<PlaceEntry> m_devices;
    std::vector<std::shared_ptr<FileItem>> m_all_items;
    std::vector<std::shared_ptr<FileItem>> m_displayed_items;
    std::vector<std::shared_ptr<View>> m_grid_tiles;
    std::shared_ptr<SelectionModel> m_selection_model;
    std::shared_ptr<FileItem> m_editing_item;
    std::shared_ptr<EditText> m_inline_edit;
    std::string m_pending_rename_path;

    // UI Components
    std::shared_ptr<LinearLayout> m_sidebar_pillar;
    std::shared_ptr<LinearLayout> m_sidebar_header;
    std::shared_ptr<TextView> m_sidebar_header_title;
    std::shared_ptr<DividerView> m_sidebar_header_divider;
    std::shared_ptr<ListView> m_bookmarks_list;
    std::shared_ptr<LinearLayout> m_devices_header;
    std::shared_ptr<TextView> m_devices_header_title;
    std::shared_ptr<DividerView> m_devices_header_divider;
    std::shared_ptr<TextView> m_devices_empty_label;
    std::shared_ptr<ListView> m_devices_list;
    std::shared_ptr<DividerView> m_sidebar_divider;
    Udisks2Client m_udisks2;

    std::shared_ptr<LinearLayout> m_content_pillar;
    std::shared_ptr<LinearLayout> m_details_header;
    std::shared_ptr<TextView> m_hdr_name_lbl;
    std::shared_ptr<TextView> m_hdr_mod_lbl;
    std::shared_ptr<TextView> m_hdr_type_lbl;
    std::shared_ptr<TextView> m_hdr_size_lbl;
    std::shared_ptr<DividerView> m_content_header_divider;

    std::shared_ptr<GridView> m_grid_view;
    std::shared_ptr<ListView> m_list_view;
    std::shared_ptr<LinearLayout> m_status_bar;
    std::shared_ptr<TextView> m_status_label;

    std::shared_ptr<DividerView> m_preview_divider;
    std::shared_ptr<LinearLayout> m_preview_pillar;
    std::shared_ptr<LinearLayout> m_preview_header;
    std::shared_ptr<TextView> m_preview_header_title;
    std::shared_ptr<DividerView> m_preview_header_divider;
    std::shared_ptr<ScrollView> m_preview_scroll;
    std::shared_ptr<LinearLayout> m_preview_content;

    // Popups & async guards
    std::shared_ptr<PopupMenu> m_context_menu;
    std::shared_ptr<PopupMenu> m_open_with_menu;
    std::shared_ptr<PopupMenu> m_extract_menu;
    std::shared_ptr<PopupMenu> m_send_to_menu;
    std::shared_ptr<PopupWindow> m_info_popup;
    std::shared_ptr<PopupWindow> m_dialog_popup;
    std::shared_ptr<PopupWindow> m_progress_popup;
    std::shared_ptr<FileOpProgressState> m_active_file_op;
    FilesClipboard m_clipboard;
    uint64_t m_preview_load_gen = 0;
    uint64_t m_preview_debounce_timer = 0;
    uint64_t m_dir_load_gen = 0;
    std::shared_ptr<std::atomic<bool>> m_alive = std::make_shared<std::atomic<bool>>(true);
    uint64_t m_last_click_ms = 0;
};

} // namespace miqu
