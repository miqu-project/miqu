#include "miller_view.hpp"
#include "preview_common.hpp"
#include "process_utils.hpp"
#include <algorithm>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <sstream>

namespace fs = std::filesystem;

namespace miqu {

static const char* get_default_config_content(const std::string& filename) {
    if (filename == "keybindings.conf") {
        return
            "# ==============================================================================\n"
            "# KEYBINDINGS\n"
            "# ==============================================================================\n"
            "# Format: bind = <Modifiers>+<Key>, <Action/Command>\n"
            "# Modifiers: Super, Shift, Ctrl, Alt\n"
            "binds {\n"
            "    # --- System & Session Control ---\n"
            "    bind = Super+Shift+Q, miqupower\n"
            "    bind = Super+Shift+R, miquctl reload\n"
            "    bind = Super+Alt+L, miqulock\n"
            "    bind = Super+Tab, overview_toggle\n\n"
            "    # --- Core Applications ---\n"
            "    bind = Super+T, kitty --single-instance\n"
            "    bind = Super+Space, miqulauncher -list\n"
            "    bind = Super+S, miqulauncher -show search\n"
            "    bind = Alt+Space, miqulauncher -show search\n"
            "    bind = Super+I, miqusettings\n"
            "    bind = Super+N, miqunotify -t\n"
            "    bind = Super+F, /usr/lib/firefox/firefox\n"
            "    bind = Super+E, kitty -e yazi\n\n"
            "    # --- Window Management & Ergonomics ---\n"
            "    bind = Super+Q, close\n"
            "    bind = Super+V, toggle_floating\n"
            "    bind = Super+M, toggle_fullscreen\n"
            "    bind = Super+Shift+F, toggle_fullscreen\n"
            "    bind = Super+L, toggle_layout\n"
            "    bind = Super+Return, swap_main\n"
            "    bind = Super+Alt+Space, toggle_split\n\n"
            "    # --- Window Focus Navigation ---\n"
            "    bind = Super+J, next_window\n"
            "    bind = Super+K, prev_window\n"
            "    bind = Super+Left, prev_window\n"
            "    bind = Super+Right, next_window\n"
            "    bind = Super+Up, prev_window\n"
            "    bind = Super+Down, next_window\n"
            "    bind = Super+1, focus_win_1\n"
            "    bind = Super+2, focus_win_2\n\n"
            "    # --- Workspace Navigation ---\n"
            "    bind = Super+Shift+Left, prev_ws\n"
            "    bind = Super+Shift+Right, next_ws\n"
            "    bind = Super+Shift+1, ws_1\n"
            "    bind = Super+Shift+2, ws_2\n"
            "    bind = Super+Shift+3, ws_3\n"
            "    bind = Super+Shift+4, ws_4\n"
            "    bind = Super+Shift+5, ws_5\n"
            "    bind = Super+Shift+6, ws_6\n"
            "    bind = Super+Shift+7, ws_7\n"
            "    bind = Super+Shift+8, ws_8\n"
            "    bind = Super+Shift+9, ws_9\n"
            "    bind = Super+Shift+0, ws_10\n"
            "}\n";
    }

    if (filename == "gesture_binding.conf") {
        return
            "# ==============================================================================\n"
            "# GESTURE BINDINGS\n"
            "# ==============================================================================\n"
            "# Multi-finger trackpad and touchscreen discrete action shortcuts.\n"
            "# Format: gesture = swipe:<fingers>:<direction>, <action>\n"
            "# Supported directions: left, right, up, down\n"
            "gesture_binding {\n"
            "    # --- Workspace Navigation ---\n"
            "    gesture = swipe:3:left, next_ws\n"
            "    gesture = swipe:3:right, prev_ws\n\n"
            "    # --- Window Controls ---\n"
            "    gesture = swipe:3:up, toggle_fullscreen\n"
            "    gesture = swipe:3:down, toggle_floating\n\n"
            "    # --- System Shell Applets ---\n"
            "    gesture = swipe:4:up, miqulauncher -list\n"
            "    gesture = swipe:4:down, miqulock\n"
            "}\n";
    }

    // Default autostart.conf
    return
        "# ==============================================================================\n"
        "# autostart.conf — Session Startup & Daemons (Modular Sourced File)\n"
        "# ==============================================================================\n"
        "autostart {\n"
        "    # Miqu Desktop Ecosystem native components\n"
        "    miqupolkit\n"
        "    miqudesk\n"
        "    miquidle\n"
        "    miqubg\n\n"
        "    # System status bars & notification daemons\n"
        "    miqubar\n"
        "    miqunotify\n\n"
        "    # Network & system tray applets (starts after status bar is ready)\n"
        "    nm-applet\n\n"
        "    # Native clipboard persistence, primary-sync & history daemon\n"
        "    miquclip --daemon\n\n"
        "    # XDG Desktop Portal backend refresh\n"
        "    systemctl --user restart xdg-desktop-portal-wlr\n"
        "}\n\n"
        "# ==============================================================================\n"
        "# ON-RELOAD COMMANDS (OPTIONAL)\n"
        "# ==============================================================================\n"
        "# Commands executed every time configuration is reloaded.\n"
        "# on_reload {\n"
        "#     notify-send \"miquland\" \"Configuration reloaded\"\n"
        "# }\n";
}

void load_config_file(ConfigFileConfig& cfg) {
    if (cfg.loaded) return;
    if (cfg.filename.empty()) cfg.filename = "autostart.conf";

    std::string path;
    const char* home = std::getenv("HOME");
    if (home) {
        fs::path user_conf = fs::path(home) / ".config" / "miquland" / cfg.filename;
        std::error_code ec;
        if (fs::exists(user_conf, ec)) {
            path = user_conf.string();
        }
    }

    if (path.empty()) {
        std::vector<std::string> search_paths = {
            std::string("/usr/share/miquland/") + cfg.filename,
            std::string("/usr/local/share/miquland/") + cfg.filename,
            std::string("assets/") + cfg.filename,
            std::string("miquland/assets/") + cfg.filename
        };
        for (const auto& p : search_paths) {
            std::error_code ec;
            if (fs::exists(p, ec)) {
                path = p;
                break;
            }
        }
    }

    if (!path.empty()) {
        std::ifstream in(path);
        if (in.is_open()) {
            std::stringstream ss;
            ss << in.rdbuf();
            cfg.raw_content = ss.str();
        }
    }

    // Always point cfg.file_path at the writable user config path so saves never target /usr/share
    if (home) {
        cfg.file_path = (fs::path(home) / ".config" / "miquland" / cfg.filename).string();
    } else if (cfg.file_path.empty()) {
        cfg.file_path = path;
    }

    if (cfg.raw_content.empty()) {
        cfg.raw_content = get_default_config_content(cfg.filename);
    }

    cfg.loaded = true;
}

bool save_config_file(const ConfigFileConfig& cfg) {
    if (cfg.filename.empty()) return false;
    const char* home = std::getenv("HOME");
    if (!home) return false;

    fs::path miqu_dir = fs::path(home) / ".config" / "miquland";
    fs::path target_file = miqu_dir / cfg.filename;
    if (!cfg.file_path.empty() && cfg.file_path.rfind("/usr/", 0) != 0) {
        target_file = fs::path(cfg.file_path);
    }
    std::error_code ec;

    if (!fs::exists(miqu_dir, ec) || !fs::exists(target_file, ec)) {
        // Fresh install / missing config: initialize complete standard configuration via miquland
        exec_capture({"miquland", "--init-config"});
    }

    std::string write_err;
    if (!atomic_write_file(target_file.string(), cfg.raw_content, &write_err)) {
        return false;
    }

    // Notify miquland to reload configuration if running
    exec_detached({"miquctl", "reload"});
    return true;
}

void load_autostart_config(AutostartConfig& cfg) {
    if (cfg.filename.empty()) cfg.filename = "autostart.conf";
    if (cfg.hint.empty()) cfg.hint = "# Enter autostart services and commands...";
    load_config_file(cfg);
}

bool save_autostart_config(const std::string& content) {
    ConfigFileConfig tmp;
    tmp.filename = "autostart.conf";
    tmp.raw_content = content;
    return save_config_file(tmp);
}

void MillerView::render_config_editor_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    auto cfg_ptr = get_config_file_cfg(item);
    if (!item || !cfg_ptr) return;
    auto& cfg = *cfg_ptr;
    load_config_file(cfg);

    // ==========================================================================
    // Editor Card (Clean full-height multiline editor, controls placed on top ribbon)
    // ==========================================================================
    auto editor_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(8)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, cfg.is_editing ? config->colors.primary.with_alpha(0.85f)
                                   : config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    std::string hint_text = !cfg.hint.empty() ? cfg.hint : "# Enter configuration...";

    auto edit_view = EditTextBuilder::create()
        ->text(cfg.raw_content)
        ->fontFamily("Monospace")
        ->hint(hint_text)
        ->multiline(true)
        ->drawBackground(false)
        ->drawFocusRing(false)
        ->padding(8, 6)
        ->editable(cfg.is_editing)
        ->onTextChanged([cfg_ptr](std::shared_ptr<EditText> /*view*/, const std::string& new_text) {
            if (cfg_ptr) {
                cfg_ptr->raw_content = new_text;
            }
        })
        ->build();

    LayoutParams edit_lp(static_cast<int>(LayoutDimension::MatchParent),
                         static_cast<int>(LayoutDimension::WrapContent));
    editor_card->add_view(edit_view, edit_lp);

    add_preview_card(editor_card);

    if (cfg.is_editing) {
        edit_view->set_focused(true);
        if (m_window) {
            m_window->set_focused_view(edit_view.get());
        }
    }
}

void MillerView::render_autostart_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    render_config_editor_preview(item, config);
}

void MillerView::render_keybindings_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    render_config_editor_preview(item, config);
}

void MillerView::render_gesture_bindings_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    render_config_editor_preview(item, config);
}

} // namespace miqu
