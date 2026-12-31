#pragma once

#include "settings_model.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <vector>
#include <memory>
#include <functional>
#include <string>
#include <unordered_map>

namespace miqu {

class BluetoothAgent;
struct SoundState;
struct SoundDevice;

enum class ActivePillar {
    Left,
    Middle,
    Right
};

class MillerView : public LinearLayout {
public:
    MillerView();
    ~MillerView() override;

    void init();
    void sync_theme();

    bool on_key(const KeyPressEvent& event) override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    bool on_scroll(double delta, uint32_t axis_source = 0) override;
    bool on_scroll_2d(double dx, double dy, uint32_t axis_source = 0) override;
    bool on_scroll_stop(uint32_t axis_source = 0) override;

    void set_active_pillar(ActivePillar pillar);
    ActivePillar get_active_pillar() const { return m_active_pillar; }
    void cycle_active_pillar(bool reverse = false);

    void set_preview_focused(bool focused);
    void set_preview_expanded(bool expanded);
    bool is_preview_expanded() const { return m_preview_expanded; }

    // Navigation Controls
    bool navigate_up();
    bool navigate_down();
    bool navigate_enter();
    bool navigate_back();
    void navigate_to_depth(size_t depth);
    bool navigate_to_target(const std::string& category_query, const std::string& item_query, bool expand_leaf = false);
    bool focus_first_preview_control();
    bool focus_next_preview_control();
    bool focus_prev_preview_control();
    bool focus_next_ribbon_control();
    bool focus_prev_ribbon_control();
    bool focus_preview_ribbon();
    bool focus_preview_content();
    bool is_preview_content_focused() const;
    bool is_preview_ribbon_focused() const;
    bool scroll_preview(double delta);
    bool is_preview_scroll_at_top() const;
    bool trigger_active_action();

    // State Inspection
    const std::vector<std::shared_ptr<SettingItem>>& get_path() const { return m_path; }
    bool can_navigate_back() const { return !m_search_query.empty() || m_preview_expanded; }
    void set_search_query(const std::string& query);
    const std::string& get_search_query() const { return m_search_query; }
    bool is_searching() const { return !m_search_query.empty(); }
    bool is_preview_focused() const { return m_active_pillar == ActivePillar::Right; }
    bool is_editor_focused() const;
    std::shared_ptr<SettingItem> get_current_selected_item() const;
    void save_editing();
    void cancel_editing();

    bool check_and_update_click_debounce();

    void set_on_state_changed(std::function<void()> cb) {
        m_on_state_changed = std::move(cb);
    }

    void update_preview_ribbon();
    void rebuild_preview_column();

private:
    void rebuild_columns();
    void update_pillar_styles();
    void rebuild_parent_column();
    void rebuild_current_column();
    void deferred_rebuild_preview(int delay_ms = 15);

    template <typename Fn>
    void post_ui_safe(int delay_ms, Fn&& fn) {
        if (auto* eng = AppEngine::instance()) {
            std::weak_ptr<bool> weak_alive = m_alive;
            eng->post_delayed(delay_ms, [weak_alive, fn = std::forward<Fn>(fn)]() mutable {
                if (auto a = weak_alive.lock(); a && *a) {
                    fn();
                }
            });
        }
    }
    void add_preview_card(std::shared_ptr<View> card);

    void update_parent_pillar_visibility();
    std::shared_ptr<View> create_empty_search_box(const std::shared_ptr<Config>& config);
    std::shared_ptr<View> create_list_row_item(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);

    // Reusable Form Builders
    std::shared_ptr<LinearLayout> create_form_card(const std::shared_ptr<Config>& config);
    void add_form_divider(const std::shared_ptr<LinearLayout>& card, const std::shared_ptr<Config>& config);
    void add_form_toggle(const std::shared_ptr<LinearLayout>& card, const std::shared_ptr<Config>& config,
                        const std::string& title, const std::string& hint, bool checked,
                        std::function<void(bool)> on_toggle);
    void add_form_slider(const std::shared_ptr<LinearLayout>& card, const std::shared_ptr<Config>& config,
                        const std::string& title, const std::string& hint, float initial_val,
                        const std::string& initial_label, std::function<std::string(float)> on_change);
    void add_form_spinner(const std::shared_ptr<LinearLayout>& card, const std::shared_ptr<Config>& config,
                         const std::string& title, const std::string& hint,
                         const std::vector<std::string>& items, int cur_idx,
                         std::function<void(int, const std::string&)> on_select);

    // Modular Domain Preview Renderers (preview_renderers.cpp)
    void render_empty_preview(const std::shared_ptr<Config>& config);
    void render_category_children_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_sound_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_voice_models_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_onnx_runtime_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_ocr_check_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_location_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_ai_provider_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    std::shared_ptr<View> create_sound_volume_card(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config, const SoundState& state, bool is_speaker);
    std::shared_ptr<View> create_sound_presets_card(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config, int current_pct, bool is_speaker);
    std::shared_ptr<View> create_sound_mute_card(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config, bool is_muted, bool is_speaker);
    std::shared_ptr<View> create_sound_devices_card(const std::shared_ptr<Config>& config, const std::vector<SoundDevice>& devices, bool is_speaker);
    void render_wifi_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_bluetooth_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_ethernet_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_vpn_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_airplane_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_isolation_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_dns_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_firewall_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_app_network_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_brightness_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_wallpaper_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_icon_packs_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_cursor_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_gaps_border_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_login_screen_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_config_editor_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_keybindings_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_gesture_bindings_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_timeout_lock_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_night_light_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_battery_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_power_mode_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_monitors_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_plugin_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_installed_app_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_show_system_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_default_app_role_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_autostart_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_keyboards_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_repeat_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_pointers_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_mouse_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_touch_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_hardware_spec_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void render_generic_fallback_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config);
    void collect_preview_focusable_views(std::vector<View*>& out);

    const std::vector<std::shared_ptr<SettingItem>>& get_current_list() const;
    void notify_state_changed();

    void handle_parent_item_click(size_t idx);
    void execute_sibling_swap(const std::shared_ptr<SettingItem>& item, size_t index);
    bool is_apps_view() const;
    void select_current_item(const std::shared_ptr<SettingItem>& item);
    void set_show_system_apps(bool show);
    void set_wifi_enabled(const std::shared_ptr<SettingItem>& item, bool enabled);
    void set_bluetooth_enabled(const std::shared_ptr<SettingItem>& item, bool enabled);
    void set_airplane_enabled(const std::shared_ptr<SettingItem>& item, bool enabled);
    void set_isolation_enabled(const std::shared_ptr<SettingItem>& item, bool enabled);
    void set_nightlight_enabled(const std::shared_ptr<SettingItem>& item, bool enabled);
    void set_plugin_enabled(const std::shared_ptr<SettingItem>& item, bool enabled);
    void rebuild_combined_apps_list();

    uint64_t m_last_click_time_ms = 0;
    uint64_t m_last_navigate_enter_time_ms = 0;
    uint64_t m_last_navigate_back_time_ms = 0;

    std::vector<std::shared_ptr<SettingItem>> m_root_tree;

    // Active category path (always depth 1 in fixed 3-pillar layout)
    std::vector<std::shared_ptr<SettingItem>> m_path;
    int m_left_index = 0;
    int m_current_index = 0;
    bool m_show_system_apps = false;
    bool m_system_packages_loading = false;

    // Focus state: which of the 3 fixed pillars is currently active
    ActivePillar m_active_pillar = ActivePillar::Left;
    bool m_preview_expanded = false;
    int m_last_mouse_x = -1;
    int m_last_mouse_y = -1;

    std::function<void()> m_on_state_changed;

    // UI containers (Backgroundless LinearLayout pillars with ListView / ScrollView)
    std::shared_ptr<LinearLayout> m_parent_pillar;
    std::shared_ptr<LinearLayout> m_parent_header;
    std::shared_ptr<TextView> m_parent_header_title;
    std::shared_ptr<DividerView> m_parent_divider;
    std::shared_ptr<ListView> m_parent_list;

    std::shared_ptr<LinearLayout> m_current_pillar;
    std::shared_ptr<LinearLayout> m_current_header;
    std::shared_ptr<TextView> m_current_header_title;
    std::shared_ptr<DividerView> m_current_divider;
    std::shared_ptr<Switch> m_show_system_switch;
    std::shared_ptr<SettingItem> m_show_system_item;
    std::shared_ptr<Switch> m_wifi_switch;
    std::shared_ptr<Switch> m_bluetooth_switch;
    std::shared_ptr<Switch> m_airplane_switch;
    std::shared_ptr<Switch> m_isolation_switch;
    std::shared_ptr<Switch> m_nightlight_switch;
    std::unordered_map<std::string, std::shared_ptr<Switch>> m_plugin_switches;
    std::shared_ptr<ListView> m_current_list;
    std::shared_ptr<View> m_empty_search_box;

    std::shared_ptr<LinearLayout> m_preview_pillar;
    std::shared_ptr<LinearLayout> m_preview_ribbon;
    std::shared_ptr<DividerView> m_preview_divider;
    std::shared_ptr<CardView> m_preview_edit_btn;
    std::shared_ptr<View> m_preview_edit_icon;
    std::shared_ptr<CardView> m_preview_open_btn;
    std::shared_ptr<View> m_preview_open_icon;
    std::shared_ptr<CardView> m_preview_open_with_btn;
    std::shared_ptr<PopupMenu> m_open_with_menu;
    std::shared_ptr<CardView> m_preview_refresh_btn;
    std::shared_ptr<View> m_preview_refresh_icon;
    std::shared_ptr<CardView> m_preview_toggle_btn;
    std::shared_ptr<View> m_preview_toggle_icon;
    std::shared_ptr<TextView> m_preview_title;

    std::shared_ptr<ListView> m_category_list;
    std::shared_ptr<ScrollView> m_preview_scroll;
    std::shared_ptr<LinearLayout> m_preview_layout;

    std::vector<std::shared_ptr<SettingItem>> m_displayed_parent_items;
    std::vector<std::shared_ptr<SettingItem>> m_displayed_current_items;
    std::vector<std::shared_ptr<SettingItem>> m_system_packages;
    std::vector<std::shared_ptr<SettingItem>> m_combined_apps;
    std::vector<std::shared_ptr<SettingItem>> m_displayed_category_items;

    // Reference to active widgets for direct manipulation
    std::shared_ptr<Slider> m_active_slider;
    std::shared_ptr<TextView> m_active_slider_label;
    std::shared_ptr<TextView> m_active_action_feedback;
    std::string m_search_query;
    std::vector<std::shared_ptr<SettingItem>> m_search_results;
    std::shared_ptr<PopupWindow> m_active_popup;
    std::shared_ptr<PopupWindow> m_active_pairing_popup;
    uint64_t m_preview_load_gen = 0;
    int m_latched_current_width = 0;
    std::shared_ptr<SettingItem> m_loading_children_item;
    const SettingItem* m_last_wallpaper_item = nullptr;
    bool m_wallpaper_ready = false;

    void init_bluetooth_agent();
    void show_numeric_comparison_dialog(const std::string& dev_name, const std::string& mac, uint32_t passkey, std::function<void(bool)> cb);
    void show_passkey_display_dialog(const std::string& dev_name, const std::string& mac, uint32_t passkey);
    void show_authorization_dialog(const std::string& dev_name, const std::string& mac, std::function<void(bool)> cb);
    void show_pin_request_dialog(const std::string& dev_name, const std::string& mac, std::function<void(const std::string&)> cb);
    void show_first_time_theming_note_popup();
    void maybe_setup_miqutoolkit_source_and_notify(int delay_ms = 0);

    bool m_shown_first_time_theming_note = false;
    std::unique_ptr<BluetoothAgent> m_bt_agent;
    std::shared_ptr<bool> m_alive = std::make_shared<bool>(true);
};

} // namespace miqu
