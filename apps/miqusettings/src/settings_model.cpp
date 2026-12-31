#include "settings_model.hpp"
#include "wifi_backend.hpp"
#include "bluetooth_backend.hpp"
#include "display_backend.hpp"
#include "ethernet_backend.hpp"
#include "firewall_backend.hpp"
#include "dns_backend.hpp"
#include "monitor_backend.hpp"
#include "apps_backend.hpp"
#include "xdg_backend.hpp"
#include "battery_backend.hpp"
#include "plugin_backend.hpp"

namespace miqu {

std::shared_ptr<SettingItem> SettingItem::create_category(
    std::string id, std::string title, std::string icon,
    std::vector<std::shared_ptr<SettingItem>> children
) {
    auto item = std::make_shared<SettingItem>();
    item->id = std::move(id);
    item->title = std::move(title);
    item->subtitle = "";
    item->icon = std::move(icon);
    item->is_category = true;
    item->children = std::move(children);
    return item;
}

std::shared_ptr<SettingItem> SettingItem::create_leaf(
    std::string id, std::string title, std::string subtitle, std::string icon
) {
    auto item = std::make_shared<SettingItem>();
    item->id = std::move(id);
    item->title = std::move(title);
    item->subtitle = std::move(subtitle);
    item->icon = std::move(icon);
    item->is_category = false;
    return item;
}

std::vector<std::shared_ptr<SettingItem>> SettingsModel::build_default_tree() {
    std::vector<std::shared_ptr<SettingItem>> root;

    // ==============================================================================
    // 1. Connectivity Category (Depth 1)
    // ==============================================================================
    {
        // 1.1 Wi-Fi (Direct Leaf node with interactive UI)
        auto wifi = SettingItem::create_leaf("net_wifi", "Wi-Fi", "", "network-wireless");
        wifi->has_switch = true;
        wifi->switch_val = true;
        wifi->switch_label = "Wi-Fi";
        wifi->wifi_networks = {
            {"Miqu-Fiber-5G", "Connected", "network-wireless", true, "E4:70:B8:52:2F:BF", 92, "5 GHz", "36", "WPA3", "1200 Mbit/s", "WPA3 • 5 GHz (Ch 36) • 92% • 1200 Mbit/s • E4:70:B8:52:2F:BF"},
            {"Home-Mesh-Office", "Saved", "network-wireless", true, "A0:B1:C2:D3:E4:F5", 78, "5 GHz", "44", "WPA2", "866 Mbit/s", "WPA2 • 5 GHz (Ch 44) • 78% • 866 Mbit/s • A0:B1:C2:D3:E4:F5"},
            {"Miqu-Lab-Secure", "Saved", "network-wireless", true, "12:34:56:78:9A:BC", 60, "5 GHz", "149", "WPA2 Enterprise", "540 Mbit/s", "WPA2 Enterprise • 5 GHz (Ch 149) • 60% • 540 Mbit/s • 12:34:56:78:9A:BC"},
            {"Cafe-Express-WiFi", "Connect", "network-wireless", false, "FE:DC:BA:98:76:54", 85, "2.4 GHz", "6", "Open", "144 Mbit/s", "Open • 2.4 GHz (Ch 6) • 85% • 144 Mbit/s • FE:DC:BA:98:76:54"},
            {"Airport-Free-5G", "Connect", "network-wireless", false, "00:11:22:33:44:55", 52, "5 GHz", "157", "Open", "300 Mbit/s", "Open • 5 GHz (Ch 157) • 52% • 300 Mbit/s • 00:11:22:33:44:55"}
        };
        // 1.2 Bluetooth (Leaf)
        auto bt = SettingItem::create_leaf("net_bluetooth", "Bluetooth", "", "bluetooth");
        bt->has_switch = true;
        bt->switch_val = true;
        bt->switch_label = "Bluetooth";
        bt->bt_devices = {
            {"Sony WH-1000XM4", "Connected", "audio-headphones", "80%"},
            {"Logitech MX Master 3S", "Paired", "input-mouse", ""},
            {"Keychron K2 Pro", "Paired", "input-keyboard", ""},
            {"DualSense Wireless Controller", "Tap to pair", "input-gaming", ""}
        };

        // 1.3 Ethernet (Leaf)
        auto eth = SettingItem::create_leaf("net_ethernet", "Ethernet", "", "network-wired");
        eth->eth_profile = {
            "Wired Connection 1",
            "Connected",
            "192.168.1.105",
            "255.255.255.0",
            "192.168.1.1",
            "1.1.1.1, 8.8.8.8",
            "Automatic (DHCP)",
            "enp0s31f6",
            "e4:54:e8:1b:9a:2c",
            "24",
            "",
            1000,
            "Full Duplex",
            true,
            true,
            1500
        };

        // 1.4 VPN (Leaf)
        auto vpn = SettingItem::create_leaf("net_vpn", "VPN", "", "network-vpn");
        vpn->is_vpn = true;
        vpn->has_switch = true;
        vpn->switch_label = "VPN Tunnel";

        // 1.5 Airplane Mode (Leaf)
        auto airplane = SettingItem::create_leaf("net_airplane", "Airplane Mode", "", "airplane-mode");
        airplane->has_switch = true;
        airplane->switch_label = "Airplane Mode";

        // 1.6 Total Isolation (Leaf)
        auto isolation = SettingItem::create_leaf("net_isolation", "Total Isolation", "", "network-offline");
        isolation->has_switch = true;
        isolation->switch_label = "Total Isolation";

        // 1.6 Private DNS (Leaf)
        auto private_dns = SettingItem::create_leaf("net_private_dns", "Private DNS", "", "security-high");
        private_dns->is_private_dns = true;

        // 1.7 Firewall (Leaf)
        auto firewall = SettingItem::create_leaf("net_firewall", "Firewall", "", "security-high");
        firewall->is_firewall = true;
        firewall->firewall_cfg.enabled = true;
        firewall->firewall_cfg.incoming_policy = "Drop (Deny)";
        firewall->firewall_cfg.outgoing_policy = "Allow";
        firewall->firewall_cfg.selected_preset = "Home";
        firewall->firewall_cfg.allow_kdeconnect = true;
        firewall->firewall_cfg.allow_miqusync = true;
        firewall->firewall_cfg.allow_ssh = false;
        firewall->firewall_cfg.allow_samba = false;
        firewall->firewall_cfg.allow_cups = true;
        firewall->firewall_cfg.monitor_enabled = true;

        // 1.8 Per App Network Access (Leaf)
        auto per_app_net = SettingItem::create_leaf("net_per_app", "Network Access", "", "applications-system");
        per_app_net->is_per_app_network = true;

        root.push_back(SettingItem::create_category(
            "cat_connectivity", "Connectivity", "network-wireless",
            {wifi, bt, eth, vpn, airplane, isolation, private_dns, firewall, per_app_net}
        ));
    }

    // ==============================================================================
    // 2. Bindings (Depth 1)
    // ==============================================================================
    {
        // 3.1 Keybindings
        auto bind_keys = SettingItem::create_leaf("bind_keys", "Keybindings", "Global shortcuts & hotkeys", "preferences-desktop-keyboard-shortcuts");
        bind_keys->is_bindings_keys = true;
        bind_keys->config_file_cfg = std::make_shared<ConfigFileConfig>();
        bind_keys->config_file_cfg->filename = "keybindings.conf";
        bind_keys->config_file_cfg->hint = "# Enter keyboard shortcuts (e.g. bind = Super+T, kitty)...";

        // 3.2 Gesture Bindings
        auto bind_gestures = SettingItem::create_leaf("bind_gestures", "Gesture Bindings", "Touchpad & touchscreen gestures", "input-touchpad");
        bind_gestures->is_bindings_gestures = true;
        bind_gestures->config_file_cfg = std::make_shared<ConfigFileConfig>();
        bind_gestures->config_file_cfg->filename = "gesture_binding.conf";
        bind_gestures->config_file_cfg->hint = "# Enter touchpad gestures (e.g. gesture = swipe:3:left, next_ws)...";

        root.push_back(SettingItem::create_category(
            "cat_bindings", "Bindings", "preferences-desktop-keyboard-shortcuts",
            {bind_keys, bind_gestures}
        ));
    }

    // ==============================================================================
    // 3. Applications (Depth 1)
    // ==============================================================================
    {
        // 3.1 Apps (Category)
        auto cat_apps = SettingItem::create_category(
            "cat_apps", "Apps", "applications-system"
        );
        cat_apps->children_provider = []() {
            std::vector<std::shared_ptr<SettingItem>> desktop_items = AppsBackend::get_desktop_app_items();
            if (desktop_items.empty()) {
                auto app_firefox = SettingItem::create_leaf("app_firefox", "Firefox Web Browser", "", "firefox");
                app_firefox->is_installed_app = true;
                app_firefox->app_info.app_name = "Firefox Web Browser";
                app_firefox->app_info.desktop_file = "/usr/share/applications/firefox.desktop";
                app_firefox->app_info.binary_path = "/usr/bin/firefox";
                desktop_items.push_back(app_firefox);
            }
            return desktop_items;
        };

        // 3.2 App Defaults (Category)
        auto def_browser = SettingItem::create_leaf("def_browser", "Web Browser", XdgBackend::get_default_app_name("text/html", "Firefox"), "web-browser");
        def_browser->is_default_app_role = true;
        def_browser->default_app_role = {
            "Web Browser", "text/html, x-scheme-handler/http, x-scheme-handler/https",
            {}, "text/html", false
        };
        def_browser->telemetry = {
            {"MIME Types", "text/html, x-scheme-handler/http, x-scheme-handler/https"},
            {"Config File", "~/.config/mimeapps.list"},
            {"Specification", "XDG MIME Applications Specification v1.4"}
        };

        auto def_filemanager = SettingItem::create_leaf("def_filemanager", "File Manager", XdgBackend::get_default_app_name("inode/directory", "Miqu Files"), "system-file-manager");
        def_filemanager->is_default_app_role = true;
        def_filemanager->default_app_role = {
            "File Manager", "inode/directory",
            {}, "inode/directory", false
        };
        def_filemanager->telemetry = {
            {"MIME Types", "inode/directory"},
            {"Config File", "~/.config/mimeapps.list"},
            {"Specification", "XDG MIME Applications Specification v1.4"}
        };

        auto def_pdf = SettingItem::create_leaf("def_pdf", "PDF Reader", XdgBackend::get_default_app_name("application/pdf", "Document Viewer"), "application-pdf");
        def_pdf->is_default_app_role = true;
        def_pdf->default_app_role = {
            "PDF Reader", "application/pdf",
            {}, "application/pdf", false
        };
        def_pdf->telemetry = {
            {"MIME Types", "application/pdf"},
            {"Config File", "~/.config/mimeapps.list"},
            {"Specification", "XDG MIME Applications Specification v1.4"}
        };

        auto def_image = SettingItem::create_leaf("def_image", "Image Viewer", XdgBackend::get_default_app_name("image/png", "Gallery"), "image-x-generic");
        def_image->is_default_app_role = true;
        def_image->default_app_role = {
            "Image Viewer", "image/png, image/jpeg, image/webp, image/gif, image/svg+xml",
            {}, "image/png", false
        };
        def_image->telemetry = {
            {"MIME Types", "image/png, image/jpeg, image/webp, image/gif, image/svg+xml"},
            {"Config File", "~/.config/mimeapps.list"},
            {"Specification", "XDG MIME Applications Specification v1.4"}
        };

        auto def_editor = SettingItem::create_leaf("def_editor", "Text Editor", XdgBackend::get_default_app_name("text/plain", "Geany"), "accessories-text-editor");
        def_editor->is_default_app_role = true;
        def_editor->default_app_role = {
            "Text Editor", "text/plain, text/markdown",
            {}, "text/plain", false
        };
        def_editor->telemetry = {
            {"MIME Types", "text/plain, text/markdown"},
            {"Config File", "~/.config/mimeapps.list"},
            {"Specification", "XDG MIME Applications Specification v1.4"}
        };

        auto def_video = SettingItem::create_leaf("def_video", "Video Player", XdgBackend::get_default_app_name("video/mp4", "Celluloid"), "video-x-generic");
        def_video->is_default_app_role = true;
        def_video->default_app_role = {
            "Video Player", "video/mp4, video/mkv, video/webm, video/x-matroska",
            {}, "video/mp4", false
        };
        def_video->telemetry = {
            {"MIME Types", "video/mp4, video/mkv, video/webm, video/x-matroska"},
            {"Config File", "~/.config/mimeapps.list"},
            {"Specification", "XDG MIME Applications Specification v1.4"}
        };

        auto def_music = SettingItem::create_leaf("def_music", "Music Player", XdgBackend::get_default_app_name("audio/mpeg", "Miqu Music"), "audio-x-generic");
        def_music->is_default_app_role = true;
        def_music->default_app_role = {
            "Music Player", "audio/mpeg, audio/flac, audio/ogg, audio/wav",
            {}, "audio/mpeg", false
        };
        def_music->telemetry = {
            {"MIME Types", "audio/mpeg, audio/flac, audio/ogg, audio/wav"},
            {"Config File", "~/.config/mimeapps.list"},
            {"Specification", "XDG MIME Applications Specification v1.4"}
        };

        auto def_mail = SettingItem::create_leaf("def_mail", "Mail Reader", XdgBackend::get_default_app_name("x-scheme-handler/mailto", "Thunderbird"), "internet-mail");
        def_mail->is_default_app_role = true;
        def_mail->default_app_role = {
            "Mail Reader", "x-scheme-handler/mailto, message/rfc822",
            {}, "x-scheme-handler/mailto", false
        };
        def_mail->telemetry = {
            {"MIME Types", "x-scheme-handler/mailto, message/rfc822"},
            {"Config File", "~/.config/mimeapps.list"},
            {"Specification", "XDG MIME Applications Specification v1.4"}
        };

        auto def_terminal = SettingItem::create_leaf("def_terminal", "Terminal Emulator", "Kitty", "utilities-terminal");
        def_terminal->is_default_app_role = true;
        def_terminal->default_app_role = {
            "Terminal Emulator", "x-scheme-handler/terminal",
            {}, "x-scheme-handler/terminal", false
        };
        def_terminal->telemetry = {
            {"MIME Types", "x-scheme-handler/terminal"},
            {"Config File", "~/.config/mimeapps.list"},
            {"Specification", "XDG MIME Applications Specification v1.4"}
        };

        auto cat_app_defaults = SettingItem::create_category(
            "cat_app_defaults", "App Defaults", "preferences-desktop-default-applications",
            {def_browser, def_filemanager, def_pdf, def_image, def_editor, def_video, def_music, def_mail, def_terminal}
        );

        root.push_back(cat_apps);
        root.push_back(cat_app_defaults);
    }

    // ==============================================================================
    // 4. Startup (Depth 1)
    // ==============================================================================
    {
        auto autostart_leaf = SettingItem::create_leaf(
            "startup_autostart", "Autostart",
            "Session entry point & user startup commands", "system-run"
        );
        autostart_leaf->is_autostart_config = true;
        autostart_leaf->autostart_cfg = std::make_shared<AutostartConfig>();
        autostart_leaf->autostart_cfg->filename = "autostart.conf";
        autostart_leaf->autostart_cfg->hint = "# Enter autostart services and commands...";
        autostart_leaf->config_file_cfg = autostart_leaf->autostart_cfg;

        auto session_leaf = SettingItem::create_leaf(
            "startup_miqusession", "Miqusession",
            "Core desktop daemons & service supervision", "system-run"
        );
        session_leaf->config_file_cfg = std::make_shared<ConfigFileConfig>();
        session_leaf->config_file_cfg->app_name = "miqusession";
        session_leaf->config_file_cfg->filename = "miqusession.conf";
        session_leaf->config_file_cfg->hint = "# Configure supervised desktop services...";

        root.push_back(SettingItem::create_category(
            "cat_startup", "Startup", "system-run",
            {autostart_leaf, session_leaf}
        ));
    }

    // ==============================================================================
    // 5. Display (Depth 1)
    // ==============================================================================
    {
        // 5.1 Monitors
        auto cat_monitors = SettingItem::create_category("cat_monitors", "Monitors", "video-display");
        cat_monitors->children_provider = []() {
            std::vector<std::shared_ptr<SettingItem>> mon_items;
            auto connected_monitors = MonitorBackend::get_monitors();
            for (const auto& mon_info : connected_monitors) {
                std::string id = "mon_" + mon_info.name;
                std::string title = !mon_info.description.empty() ? mon_info.description : mon_info.name;
                auto mon_item = SettingItem::create_leaf(id, title, "", "video-display");
                MonitorBackend::sync_monitor_item(mon_item, mon_info);
                mon_items.push_back(mon_item);
            }

            if (mon_items.empty()) {
                auto def_item = SettingItem::create_leaf("mon_edp1", "eDP-1", "", "video-display");
                MonitorInfo def_info;
                MonitorBackend::sync_monitor_item(def_item, def_info);
                mon_items.push_back(def_item);
            }
            return mon_items;
        };

        // 5.2 Brightness
        auto disp_bright = SettingItem::create_leaf("disp_bright", "Brightness", "", "display-brightness");
        disp_bright->is_display_brightness = true;
        disp_bright->brightness_val = 0.85f;

        // 5.3 Screen Timeout & Lock (Unified Inactivity & Security)
        auto disp_timeout_lock = SettingItem::create_leaf("disp_timeout_lock", "Screen Timeout & Lock", "", "system-lock-screen");
        disp_timeout_lock->is_timeout_and_lock = true;
        disp_timeout_lock->timeout_lock_cfg.lock_timeout_minutes = 1;
        disp_timeout_lock->timeout_lock_cfg.display_off_minutes = 5;
        disp_timeout_lock->timeout_lock_cfg.sleep_minutes = 15;
        disp_timeout_lock->timeout_lock_cfg.hibernate_delay_minutes = 120;
        disp_timeout_lock->timeout_lock_cfg.sleep_mode = "Hybrid Sleep (Recommended)";
        disp_timeout_lock->timeout_lock_cfg.lid_action = "Sleep";
        disp_timeout_lock->timeout_lock_cfg.power_button_action = "Show power menu (miqupower)";
        disp_timeout_lock->timeout_lock_cfg.critical_battery_action = "Hibernate";
        disp_timeout_lock->timeout_lock_cfg.dim_screen = true;
        disp_timeout_lock->timeout_lock_cfg.prevent_sleep_media = true;
        disp_timeout_lock->timeout_lock_cfg.energy_saver_battery = true;
        disp_timeout_lock->timeout_lock_cfg.clamshell_mode = true;
        disp_timeout_lock->timeout_lock_cfg.lock_before_sleep = true;
        disp_timeout_lock->timeout_lock_cfg.lock_on_display_off = true;
        disp_timeout_lock->timeout_lock_cfg.require_password_immediately = true;
        disp_timeout_lock->timeout_lock_cfg.grace_period_seconds = 0;
        disp_timeout_lock->timeout_lock_cfg.lockscreen_show_power_actions = true;
        disp_timeout_lock->timeout_lock_cfg.lockscreen_24h_clock = true;

        // 5.4 Night Light
        auto disp_nightlight = SettingItem::create_leaf("disp_nightlight", "Night Light", "", "preferences-desktop-display");
        disp_nightlight->is_display_nightlight = true;

        root.push_back(cat_monitors);
        root.push_back(SettingItem::create_category(
            "cat_display", "Display", "video-display",
            {disp_bright, disp_timeout_lock, disp_nightlight}
        ));
    }

    // ==============================================================================
    // 6. Appearance (Depth 1)
    // ==============================================================================
    {
        auto ws_wallpaper = SettingItem::create_leaf("ws_wallpaper", "Wallpaper and Style", "", "preferences-desktop-wallpaper");
        ws_wallpaper->is_wallpaper = true;

        auto ws_icon_packs = SettingItem::create_leaf("ws_icon_packs", "Icon Packs", "", "preferences-desktop-icons");
        ws_icon_packs->is_icon_packs = true;

        auto ws_cursor = SettingItem::create_leaf("ws_cursor", "Cursor", "", "input-mouse");
        ws_cursor->is_cursor = true;

        auto ws_gaps_border = SettingItem::create_leaf("ws_gaps_border", "Window Gaps and Border", "", "preferences-system-windows");
        ws_gaps_border->is_gaps_border = true;

        auto ws_login_screen = SettingItem::create_leaf("ws_login_screen", "Login Screen", "", "system-lock-screen");
        ws_login_screen->is_login_screen = true;

        root.push_back(SettingItem::create_category(
            "cat_appearance", "Appearance", "preferences-desktop-theme",
            {ws_wallpaper, ws_icon_packs, ws_cursor, ws_gaps_border, ws_login_screen}
        ));
    }

    // ==============================================================================
    // 7. Plugins (Depth 1)
    // ==============================================================================
    {
        auto cat_plugins = SettingItem::create_category(
            "cat_plugins", "Plugins", "preferences-plugin"
        );
        cat_plugins->children_provider = []() {
            return PluginBackend::get_plugin_items();
        };

        root.push_back(cat_plugins);
    }

    // ==============================================================================
    // 3. Sound (Depth 1)
    // ==============================================================================
    {
        // 3.1 Speaker (Leaf)
        auto speaker = SettingItem::create_leaf("sound_speaker", "Speaker", "", "audio-volume-high");
        speaker->has_slider = true;
        speaker->slider_val = 0.70f;
        speaker->slider_label = "Volume";
        speaker->slider_unit = "%";
        speaker->has_switch = true;
        speaker->switch_val = false;
        speaker->switch_label = "Mute";
        speaker->has_secondary_switch = false;
        speaker->has_action = false;

        // 3.2 Mic (Leaf)
        auto mic = SettingItem::create_leaf("sound_mic", "Mic", "", "audio-input-microphone");
        mic->has_slider = true;
        mic->slider_val = 0.82f;
        mic->slider_label = "Gain";
        mic->slider_unit = "%";
        mic->has_switch = true;
        mic->switch_val = false;
        mic->switch_label = "Mute";
        mic->has_secondary_switch = false;
        mic->has_action = false;

        root.push_back(SettingItem::create_category(
            "cat_audio", "Sound", "audio-volume-high",
            {speaker, mic}
        ));
    }

    // ==============================================================================
    // 3b. AI & Runtimes (Depth 1)
    // ==============================================================================
    {
        auto ai_provider = SettingItem::create_leaf("ai_provider", "AI Provider", "", "applications-science");
        auto onnx_rt = SettingItem::create_leaf("ai_onnx_runtime", "ONNX Runtime", "", "applications-science");
        auto voice_models = SettingItem::create_leaf("sound_voice_models", "Voice Models", "", "preferences-desktop-sound");
        auto ocr_check = SettingItem::create_leaf("ai_ocr_check", "OCR (Tesseract)", "", "document-edit");

        root.push_back(SettingItem::create_category(
            "cat_ai_runtimes", "AI & Runtimes", "applications-science",
            {ai_provider, onnx_rt, voice_models, ocr_check}
        ));
    }

    // ==============================================================================
    // 3c. Location (Depth 1)
    // ==============================================================================
    {
        auto sys_location = SettingItem::create_leaf("sys_location", "Location", "", "mark-location");
        root.push_back(SettingItem::create_category(
            "cat_location", "Location", "mark-location",
            {sys_location}
        ));
    }

    // ==============================================================================
    // 9. Input (Depth 1) — Configures whole of input.conf
    // ==============================================================================
    {
        // 9.1 Keyboards & Layout (Leaf)
        auto in_kb = SettingItem::create_leaf("input_keyboards", "Keyboards & Layout", "", "input-keyboard");
        in_kb->is_input_keyboards = true;

        // 9.2 Typing & Repeat Speed (Leaf)
        auto in_rep = SettingItem::create_leaf("input_repeat", "Typing & Repeat Speed", "", "preferences-desktop-keyboard");
        in_rep->is_input_repeat = true;

        // 9.3 Touchpad (Leaf)
        auto in_tp = SettingItem::create_leaf("input_touchpad", "Touchpad", "", "input-touchpad");
        in_tp->is_input_pointers = true;

        // 9.4 Mouse (Leaf)
        auto in_mouse = SettingItem::create_leaf("input_mouse", "Mouse", "", "input-mouse");
        in_mouse->is_input_mouse = true;

        // 9.5 Touchscreen & Workspace Swipe (Leaf)
        auto in_touch = SettingItem::create_leaf("input_touch", "Touchscreen & Workspace Swipe", "", "input-touchpad");
        in_touch->is_input_touch = true;

        root.push_back(SettingItem::create_category(
            "cat_input", "Input", "input-keyboard",
            {in_kb, in_rep, in_tp, in_mouse, in_touch}
        ));
    }

    // ==============================================================================
    // 8. Storage (Depth 1)
    // ==============================================================================
    {
        auto stor_root = SettingItem::create_leaf("stor_root", "Root Filesystem (/)", "", "drive-harddisk");
        stor_root->has_slider = true;
        stor_root->slider_val = 0.42f;
        stor_root->slider_label = "Storage Used (42% • 420.5 GB of 1.0 TB)";
        stor_root->slider_unit = "%";
        stor_root->slider_read_only = true;
        stor_root->has_switch = true;
        stor_root->switch_val = true;
        stor_root->switch_label = "Periodic SSD TRIM (fstrim.timer)";
        stor_root->has_secondary_switch = true;
        stor_root->secondary_switch_val = true;
        stor_root->secondary_switch_label = "ZSTD Transparent Compression";
        stor_root->has_action = true;
        stor_root->action_label = "Run Drive Health Diagnostic (SMART)";

        auto stor_home = SettingItem::create_leaf("stor_home", "User Data (~/)", "", "folder");
        stor_home->has_slider = true;
        stor_home->slider_val = 0.28f;
        stor_home->slider_label = "User Directory Space (280.4 GB)";
        stor_home->slider_unit = "%";
        stor_home->slider_read_only = true;
        stor_home->has_switch = true;
        stor_home->switch_val = true;
        stor_home->switch_label = "Automatic Cache Cleaner";
        stor_home->has_secondary_switch = false;
        stor_home->has_action = true;
        stor_home->action_label = "Clean Package & App Cache";

        root.push_back(SettingItem::create_category(
            "cat_storage", "Storage", "drive-harddisk",
            {stor_root, stor_home}
        ));
    }

    // ==============================================================================
    // 7. Battery (Depth 1)
    // ==============================================================================
    {
        auto shared_battery_cfg = std::make_shared<BatteryConfig>();

        // 7.1 Battery Info (Leaf) - loaded lazily on visibility
        auto battery_info = SettingItem::create_leaf("bat_info", "Battery Info", "", "battery");
        battery_info->is_battery_info = true;
        battery_info->battery_cfg = shared_battery_cfg;

        // 7.2 Power & Performance Mode (Leaf) - loaded lazily on visibility
        auto power_mode = SettingItem::create_leaf("bat_power_mode", "Power & Performance Mode", "Balanced", "preferences-system-power");
        power_mode->is_power_mode = true;
        power_mode->battery_cfg = shared_battery_cfg;

        auto cat_battery = SettingItem::create_category(
            "cat_battery", "Battery", "battery",
            {battery_info, power_mode}
        );

        root.push_back(cat_battery);
    }

    // ==============================================================================
    // 8. System Info (Depth 1) — read-only hardware & software telemetry
    //    Strict 3-pillar contract:
    //      Pillar 1 → "System Info" root category in the sidebar
    //      Pillar 2 → direct leaves of System Info (About, This Device, …)
    //      Pillar 3 → content panel rendered for the selected leaf (with sections)
    //    No intermediate subcategory layer: that would push leaves to pillar 4.
    //    Grouping lives inside each leaf's content panel via labelled sections,
    //    not in the navigation tree.
    // ==============================================================================
    {
        // ── About ─────────────────────────────────────────────────────────────────
        // High-level identity card: OS name, desktop, ecosystem update action.
        // Direct pillar-2 leaf — one click from the sidebar, no drill-down.
        auto sys_about = SettingItem::create_leaf(
            "sys_about", "About", "Arch Linux • miquland desktop", "help-about");
        sys_about->has_action = true;
        sys_about->action_label = "Check for Ecosystem Updates";

        // ── This Device ───────────────────────────────────────────────────────────
        // "What machine is this, running what?" — board, firmware, and the OS/shell
        // version. Content panel renders sections:
        //   Computer & Motherboard | BIOS & Firmware | Operating System & Shell
        auto sysinfo_device = SettingItem::create_leaf(
            "sysinfo_device", "This Device", "", "computer");
        sysinfo_device->is_hardware_spec = true;

        // ── Processor & Memory ────────────────────────────────────────────────────
        // Compute-resource layer: CPU, RAM/swap, thermals, live uptime — all in the
        // same resource domain. Content panel sections:
        //   Processor (CPU) | Memory (RAM & Swap) | Thermals & Cooling |
        //   System Activity & Uptime
        auto sysinfo_compute = SettingItem::create_leaf(
            "sysinfo_compute", "Processor & Memory", "", "cpu");
        sysinfo_compute->is_hardware_spec = true;

        // ── Graphics & Display ────────────────────────────────────────────────────
        // GPU silicon, enumerated display outputs, backlight hardware.
        // Content panel sections:
        //   Graphics Processor (GPU) | Connected Displays | Backlight Controller
        auto sysinfo_graphics = SettingItem::create_leaf(
            "sysinfo_graphics", "Graphics & Display", "", "video-display");
        sysinfo_graphics->is_hardware_spec = true;

        // ── Audio ─────────────────────────────────────────────────────────────────
        // ALSA/PipeWire hardware layer and the PipeWire endpoint/node graph.
        // Content panel sections:
        //   Controllers & Codecs | Endpoints & Graph
        auto sysinfo_audio = SettingItem::create_leaf(
            "sysinfo_audio", "Audio", "", "audio-volume-high");
        sysinfo_audio->is_hardware_spec = true;

        // ── Connectivity ──────────────────────────────────────────────────────────
        // All network-layer adapters. Named "Connectivity" rather than "Network
        // Adapters" because Bluetooth is not a traditional network adapter.
        // Content panel sections:
        //   Wireless Interfaces | Ethernet Interfaces |
        //   Bluetooth Controllers | DNS & Routing
        auto sysinfo_connectivity = SettingItem::create_leaf(
            "sysinfo_connectivity", "Connectivity", "", "network-wireless");
        sysinfo_connectivity->is_hardware_spec = true;

        // ── Storage ───────────────────────────────────────────────────────────────
        // Block devices, filesystem mount topology, and in-memory compressed swap.
        // Content panel sections:
        //   Physical Drives | Filesystem Mounts | In-Memory Swap (ZRAM)
        auto sysinfo_storage = SettingItem::create_leaf(
            "sysinfo_storage", "Storage", "", "drive-harddisk");
        sysinfo_storage->is_hardware_spec = true;

        // ── Power ─────────────────────────────────────────────────────────────────
        // Battery telemetry, AC adapter identity, and the active platform power
        // profile (EPP / power_dpm_force_performance_level).
        // Content panel sections:
        //   Battery Telemetry | AC Power Adapter | Platform Power Profile
        auto sysinfo_power = SettingItem::create_leaf(
            "sysinfo_power", "Power", "", "battery");
        sysinfo_power->is_hardware_spec = true;

        // ── Input Devices ─────────────────────────────────────────────────────────
        // Enumerated input hardware: keyboards, pointer devices, touch digitizers,
        // and chassis switches (lid sensor, power key, volume rocker).
        // Content panel sections:
        //   Keyboards | Mice & Touchpads | Touchscreens & Digitizers |
        //   Chassis Switches
        auto sysinfo_input = SettingItem::create_leaf(
            "sysinfo_input", "Input Devices", "", "input-keyboard");
        sysinfo_input->is_hardware_spec = true;

        // ── Software & Services ───────────────────────────────────────────────────
        // Running software stack: daemons and the installed package ecosystem.
        // OS version identity lives in "This Device"; this leaf is the service layer.
        // Content panel sections:
        //   Desktop Daemons | Network Services | Security & Firewalls |
        //   Sound & Media | Power Daemons | Package Ecosystem
        auto sysinfo_software = SettingItem::create_leaf(
            "sysinfo_software", "Software & Services", "", "applications-system");
        sysinfo_software->is_hardware_spec = true;

        // ── Assemble System Info root ─────────────────────────────────────────────
        // Every entry is a direct pillar-2 leaf. The content panel (pillar 3) for
        // each leaf renders its information organised into labelled sections —
        // grouping happens in the view, not in the navigation tree.
        root.push_back(SettingItem::create_category(
            "cat_system_info", "System Info", "preferences-system",
            {
                sys_about,
                sysinfo_device,
                sysinfo_compute,
                sysinfo_graphics,
                sysinfo_audio,
                sysinfo_connectivity,
                sysinfo_storage,
                sysinfo_power,
                sysinfo_input,
                sysinfo_software,
            }
        ));
    }

    return root;
}

} // namespace miqu
