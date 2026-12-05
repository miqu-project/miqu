#pragma once

#include "widget_container.hpp"
#include "desktop_scanner.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <vector>
#include <memory>
#include <string>
#include <unordered_set>
#include <filesystem>
#include <thread>
#include <mutex>
#include <condition_variable>
#include <atomic>

namespace miqudesk {

struct DesktopClipboard {
    std::vector<std::filesystem::path> paths;
    bool is_cut = false;
};

class CanvasRootView : public miqu::View {
public:
    CanvasRootView(class DesktopCanvas* canvas);

    void draw(cairo_t* cr, const miqu::Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, miqu::MouseButton button, bool pressed, const miqu::Rect& bounds) override;
    bool on_mouse_move(int lx, int ly, const miqu::Rect& bounds) override;

private:
    class DesktopCanvas* m_canvas;
    std::shared_ptr<WidgetContainer> m_captured_widget;
    miqu::MarqueeState m_marquee;
};

class DesktopCanvas {
public:
    DesktopCanvas(miqu::AppEngine* engine);
    ~DesktopCanvas();

    bool init();
    void add_widget(std::shared_ptr<Widget> widget, int x, int y, int width, int height);
    void bring_to_front(const std::shared_ptr<WidgetContainer>& widget);

    void tick();
    void schedule_redraw();

    bool is_edit_mode() const { return m_edit_mode; }
    void set_edit_mode(bool edit) { m_edit_mode = edit; schedule_redraw(); }
    void toggle_edit_mode() { set_edit_mode(!m_edit_mode); }

    const std::vector<std::shared_ptr<WidgetContainer>>& get_widgets() const { return m_widgets; }
    std::shared_ptr<miqu::Window> get_window() const { return m_window; }

    DesktopSortField get_sort_field() const { return m_sort_field; }
    bool is_sort_ascending() const { return m_sort_ascending; }
    bool is_folders_first() const { return m_folders_first; }
    void set_sort(DesktopSortField field);
    void set_sort(DesktopSortField field, bool ascending);
    void set_sort_direction(bool ascending);
    void set_folders_first(bool folders_first);

    void show_empty_context_menu(int lx, int ly);
    void show_item_context_menu(const DesktopShortcut& item, int lx, int ly);

    void load_config();
    void save_config();
    void reload_config();
    void reload_shortcuts(bool apply_saved_positions = true);
    void arrange_shortcuts();
    void place_shortcut_near(const std::filesystem::path& item_path, int lx, int ly);
    void resolve_unpositioned_shortcuts();
    void update_canvas_bounds(int width, int height);
    void sync_builtin_widgets();
    void request_reload();

private:
    void setup_timer();
    void setup_watcher();

    void populate_new_file_items(const std::shared_ptr<miqu::PopupMenuBuilder>& builder, const std::filesystem::path& dir, int lx = -1, int ly = -1);
    void show_name_prompt_popup(const std::string& title, const std::string& subtitle,
                                const std::string& icon_name, const std::string& initial_value,
                                const std::string& confirm_label, std::function<void(const std::string&)> on_confirm);
    void show_confirm_dialog(const std::string& title, const std::string& message,
                             const std::string& confirm_label, bool destructive, std::function<void()> on_confirm);
    void show_properties_popup(const std::filesystem::path& path, const std::string& display_name,
                               const std::string& icon_name, DesktopEntryType entry_type, int lx, int ly);

    void action_copy_item(const DesktopShortcut& item, bool is_cut);
    void action_paste_into(const std::filesystem::path& target_dir);
    void action_trash_item(const DesktopShortcut& item);
    void action_delete_item(const DesktopShortcut& item);
    void action_rename_item(const DesktopShortcut& item);
    void action_create_new_folder(const std::filesystem::path& dir, int lx = -1, int ly = -1);

    miqu::AppEngine* m_engine = nullptr;
    std::shared_ptr<miqu::Window> m_window;
    std::shared_ptr<CanvasRootView> m_root_view;

    std::vector<std::shared_ptr<WidgetContainer>> m_widgets;
    std::unordered_set<std::string> m_saved_widget_ids;
    bool m_edit_mode = false;
    DesktopSortField m_sort_field = DesktopSortField::Name;
    bool m_sort_ascending = true;
    bool m_folders_first = true;
    int m_last_canvas_width = 0;
    int m_last_canvas_height = 0;
    bool m_has_initial_layout = false;

    DesktopClipboard m_clipboard;
    std::shared_ptr<miqu::PopupMenu> m_context_menu;
    std::shared_ptr<miqu::PopupMenu> m_open_with_menu;
    std::shared_ptr<miqu::PopupWindow> m_dialog_popup;
    std::shared_ptr<miqu::PopupWindow> m_info_popup;

    int m_inotify_fd = -1;
    int m_reload_event_fd = -1;
    std::thread m_timer_thread;
    std::thread m_watcher_thread;
    std::mutex m_timer_mutex;
    std::condition_variable m_timer_cv;
    bool m_running = true;
    std::atomic<bool> m_reload_pending{false};
};

} // namespace miqudesk
