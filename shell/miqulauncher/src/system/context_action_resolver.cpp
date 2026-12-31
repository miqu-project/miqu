#include "context_action_resolver.hpp"
#include <miqutoolkit/system/app_manager.hpp>
#include <miqutoolkit/system/window_manager.hpp>
#include <algorithm>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <unistd.h>
#include <sys/wait.h>

namespace miqu {

namespace fs = std::filesystem;

static std::string trim(const std::string& s) {
    size_t start = s.find_first_not_of(" \t\r\n");
    if (start == std::string::npos) return "";
    size_t end = s.find_last_not_of(" \t\r\n");
    return s.substr(start, end - start + 1);
}

static std::string replace_all(std::string str, const std::string& from, const std::string& to) {
    if (from.empty()) return str;
    size_t pos = 0;
    while ((pos = str.find(from, pos)) != std::string::npos) {
        str.replace(pos, from.size(), to);
        pos += to.size();
    }
    return str;
}

static void set_item_env(const std::string& item_val,
                         const std::string& title_val,
                         const std::string& subtitle_val,
                         const std::string& exec_val,
                         const std::string& id_val,
                         const std::string& desktop_val,
                         const std::string& action_val) {
    setenv("MIQU_ITEM", item_val.c_str(), 1);
    setenv("MIQU_TITLE", title_val.c_str(), 1);
    setenv("MIQU_SUBTITLE", subtitle_val.c_str(), 1);
    setenv("MIQU_EXEC", exec_val.c_str(), 1);
    setenv("MIQU_ID", id_val.c_str(), 1);
    setenv("MIQU_DESKTOP", desktop_val.c_str(), 1);
    setenv("MIQU_ACTION", action_val.c_str(), 1);
}

static void spawn_shell_with_env(const std::string& cmd,
                                 bool wait_for_exit,
                                 const std::string& item_val,
                                 const std::string& title_val,
                                 const std::string& subtitle_val,
                                 const std::string& exec_val,
                                 const std::string& id_val,
                                 const std::string& desktop_val,
                                 const std::string& action_val) {
    if (cmd.empty()) return;
    pid_t pid = fork();
    if (pid == 0) {
        if (!wait_for_exit) setsid();
        set_item_env(item_val, title_val, subtitle_val, exec_val, id_val, desktop_val, action_val);
        execl("/bin/sh", "sh", "-c", cmd.c_str(), nullptr);
        _exit(127);
    } else if (pid > 0 && wait_for_exit) {
        int status = 0;
        while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    }
}

static void copy_to_clipboard(const std::string& text) {
    if (text.empty()) return;
    pid_t pid = fork();
    if (pid == 0) {
        setsid();
        setenv("MIQU_CLIP_TEXT", text.c_str(), 1);
        execl("/bin/sh", "sh", "-c",
              "if command -v miquclip >/dev/null 2>&1; then printf '%s' \"$MIQU_CLIP_TEXT\" | miquclip copy; "
              "elif command -v wl-copy >/dev/null 2>&1; then printf '%s' \"$MIQU_CLIP_TEXT\" | wl-copy; "
              "elif command -v xclip >/dev/null 2>&1; then printf '%s' \"$MIQU_CLIP_TEXT\" | xclip -selection clipboard; fi",
              nullptr);
        _exit(127);
    }
}

static bool command_exists(const std::string& name) {
    const char* path_env = getenv("PATH");
    if (!path_env) return false;
    std::string path_str(path_env);
    size_t start = 0;
    while (start <= path_str.size()) {
        size_t colon = path_str.find(':', start);
        std::string dir = (colon == std::string::npos) ? path_str.substr(start) : path_str.substr(start, colon - start);
        if (!dir.empty()) {
            fs::path p = fs::path(dir) / name;
            std::error_code ec;
            if (fs::exists(p, ec) && access(p.c_str(), X_OK) == 0) {
                return true;
            }
        }
        if (colon == std::string::npos) break;
        start = colon + 1;
    }
    return false;
}

std::string ContextActionResolver::get_desktop_dir() {
    const char* xdg_desk = getenv("XDG_DESKTOP_DIR");
    if (xdg_desk && *xdg_desk) return std::string(xdg_desk);

    const char* home = getenv("HOME");
    if (!home) return "";

    fs::path user_dirs = fs::path(home) / ".config" / "user-dirs.dirs";
    std::error_code ec;
    if (fs::exists(user_dirs, ec)) {
        std::ifstream f(user_dirs);
        std::string line;
        while (std::getline(f, line)) {
            line = trim(line);
            if (line.rfind("XDG_DESKTOP_DIR=", 0) == 0) {
                std::string val = line.substr(16);
                if (val.size() >= 2 && val.front() == '"' && val.back() == '"') {
                    val = val.substr(1, val.size() - 2);
                }
                val = replace_all(val, "$HOME", home);
                if (!val.empty()) return val;
            }
        }
    }
    return (fs::path(home) / "Desktop").string();
}

std::string ContextActionResolver::find_desktop_file(const std::string& app_id) {
    if (app_id.empty()) return "";
    std::string filename = app_id;
    if (filename.size() < 8 || filename.compare(filename.size() - 8, 8, ".desktop") != 0) {
        filename += ".desktop";
    }

    std::vector<fs::path> search_dirs;
    const char* home = getenv("HOME");
    const char* xdg_data_home = getenv("XDG_DATA_HOME");
    if (xdg_data_home && *xdg_data_home) {
        search_dirs.push_back(fs::path(xdg_data_home) / "applications");
        search_dirs.push_back(fs::path(xdg_data_home) / "flatpak" / "exports" / "share" / "applications");
    } else if (home) {
        search_dirs.push_back(fs::path(home) / ".local" / "share" / "applications");
        search_dirs.push_back(fs::path(home) / ".local" / "share" / "flatpak" / "exports" / "share" / "applications");
    }

    const char* xdg_data_dirs = getenv("XDG_DATA_DIRS");
    if (xdg_data_dirs && *xdg_data_dirs) {
        std::string dirs(xdg_data_dirs);
        size_t start = 0;
        while (start <= dirs.size()) {
            size_t colon = dirs.find(':', start);
            std::string dir = (colon == std::string::npos) ? dirs.substr(start) : dirs.substr(start, colon - start);
            if (!dir.empty()) {
                search_dirs.push_back(fs::path(dir) / "applications");
            }
            if (colon == std::string::npos) break;
            start = colon + 1;
        }
    } else {
        search_dirs.push_back("/usr/local/share/applications");
        search_dirs.push_back("/usr/share/applications");
    }
    search_dirs.push_back("/var/lib/flatpak/exports/share/applications");

    std::error_code ec;
    for (const auto& dir : search_dirs) {
        fs::path candidate = dir / filename;
        if (fs::exists(candidate, ec)) {
            return candidate.string();
        }
    }
    return "";
}

std::vector<ContextAction> ContextActionResolver::parse_inline_actions(const std::string& spec, char separator) {
    std::vector<ContextAction> actions;
    if (spec.empty()) return actions;

    size_t start = 0;
    while (start <= spec.size()) {
        size_t sep_pos = spec.find(separator, start);
        std::string entry = trim(sep_pos == std::string::npos ? spec.substr(start) : spec.substr(start, sep_pos - start));

        if (!entry.empty()) {
            if (entry == "---") {
                ContextAction sep;
                sep.is_separator = true;
                actions.push_back(std::move(sep));
            } else {
                ContextAction act;
                // Optional flags at end: @refresh, @keep
                auto strip_flag = [&entry](const std::string& flag) -> bool {
                    size_t pos = entry.find(flag);
                    if (pos != std::string::npos) {
                        entry.erase(pos, flag.size());
                        entry = trim(entry);
                        return true;
                    }
                    return false;
                };
                if (strip_flag("@refresh")) {
                    act.refresh = true;
                    act.keep_open = true;
                }
                if (strip_flag("@keep")) {
                    act.keep_open = true;
                }

                // Split optional inline command via "::"
                size_t cmd_sep = entry.find("::");
                std::string label_part = trim(cmd_sep == std::string::npos ? entry : entry.substr(0, cmd_sep));
                if (cmd_sep != std::string::npos) {
                    act.command = trim(entry.substr(cmd_sep + 2));
                }

                if (!label_part.empty() && label_part.back() == '!') {
                    act.destructive = true;
                    label_part.pop_back();
                    label_part = trim(label_part);
                }

                act.label = label_part;
                act.id = label_part;
                if (!act.label.empty()) {
                    actions.push_back(std::move(act));
                }
            }
        }

        if (sep_pos == std::string::npos) break;
        start = sep_pos + 1;
    }

    return actions;
}

static bool create_desktop_shortcut(const std::string& source_desktop_file,
                                    const std::string& desktop_dir,
                                    const fs::path& shortcut_path) {
    std::error_code dir_ec;
    fs::create_directories(desktop_dir, dir_ec);
    std::error_code link_ec;
    fs::create_symlink(source_desktop_file, shortcut_path, link_ec);
    if (!link_ec) return true;

    std::error_code copy_ec;
    return fs::copy_file(source_desktop_file, shortcut_path, fs::copy_options::overwrite_existing, copy_ec);
}

static void append_drun_actions(std::vector<ContextAction>& actions,
                                const LauncherItem& item,
                                const LauncherConfig& config,
                                const std::function<void()>& primary_activate_cb) {
    if (primary_activate_cb) {
        ContextAction open_act;
        open_act.label = "Open";
        open_act.icon = "media-playback-start";
        open_act.callback = primary_activate_cb;
        actions.push_back(std::move(open_act));
    }

    if (!item.exec_cmd.empty() && !item.terminal) {
        ContextAction term_act;
        term_act.label = "Open in Terminal";
        term_act.icon = "utilities-terminal";
        std::string cmd = item.exec_cmd;
        term_act.callback = [cmd]() {
            AppManager::launch_command(cmd, true);
        };
        actions.push_back(std::move(term_act));
    }

    std::string source_desktop_file = ContextActionResolver::find_desktop_file(item.id);
    std::string desktop_dir = ContextActionResolver::get_desktop_dir();
    if (!source_desktop_file.empty() && !desktop_dir.empty()) {
        std::string filename = fs::path(source_desktop_file).filename().string();
        fs::path shortcut_path = fs::path(desktop_dir) / filename;
        std::error_code ec;
        if (!fs::exists(shortcut_path, ec) && !fs::is_symlink(shortcut_path, ec)) {
            ContextAction shortcut_act;
            shortcut_act.label = "Create Desktop Shortcut";
            shortcut_act.icon = "user-desktop";
            shortcut_act.keep_open = true;
            shortcut_act.callback = [source_desktop_file, desktop_dir, shortcut_path]() {
                create_desktop_shortcut(source_desktop_file, desktop_dir, shortcut_path);
            };
            actions.push_back(std::move(shortcut_act));
        }
    }

    if (!item.exec_cmd.empty()) {
        ContextAction copy_act;
        copy_act.label = "Copy Command";
        copy_act.icon = "edit-copy";
        copy_act.keep_open = true;
        std::string exec_cmd = item.exec_cmd;
        copy_act.callback = [exec_cmd]() {
            copy_to_clipboard(exec_cmd);
        };
        actions.push_back(std::move(copy_act));
    }

    if (command_exists("miqusettings")) {
        ContextAction info_act;
        info_act.label = "App Info";
        info_act.icon = "dialog-information";
        std::string target_app = !item.id.empty() ? item.id : item.title;
        info_act.callback = [target_app]() {
            pid_t pid = fork();
            if (pid == 0) {
                setsid();
                execlp("miqusettings", "miqusettings", "--app-info", target_app.c_str(), nullptr);
                _exit(127);
            }
        };
        actions.push_back(std::move(info_act));
    }

    if (!config.drun_custom_actions.empty()) {
        ContextAction sep;
        sep.is_separator = true;
        actions.push_back(std::move(sep));
        for (const auto& custom : config.drun_custom_actions) {
            actions.push_back(custom);
        }
    }
}

std::vector<ContextAction> ContextActionResolver::build_actions(
    ModeType mode_type,
    const LauncherItem& item,
    const LauncherConfig& config,
    const std::function<void()>& primary_activate_cb
) {
    std::vector<ContextAction> actions;
    if (item.non_selectable) return actions;

    // Resolve effective item category for Search mode
    ModeType effective = mode_type;
    if (mode_type == ModeType::Search) {
        switch (item.category) {
            case ItemCategory::App:       effective = ModeType::App; break;
            case ItemCategory::Window:    effective = ModeType::Window; break;
            case ItemCategory::Workspace: effective = ModeType::Workspace; break;
            case ItemCategory::Run:       effective = ModeType::Run; break;
            default: break;
        }
    }

    switch (effective) {
        case ModeType::App: {
            append_drun_actions(actions, item, config, primary_activate_cb);
            break;
        }
        case ModeType::Window: {
            if (primary_activate_cb) {
                ContextAction focus_act;
                focus_act.label = "Focus Window";
                focus_act.icon = "window";
                focus_act.callback = primary_activate_cb;
                actions.push_back(std::move(focus_act));
            }
            ContextAction min_act;
            min_act.label = "Toggle Minimize";
            min_act.icon = "window-minimize";
            min_act.keep_open = true;
            min_act.refresh = true;
            std::string win_id = item.id;
            min_act.callback = [win_id]() {
                for (auto& w : WindowManager::get()->get_windows()) {
                    if (std::to_string(w.id) == win_id) {
                        w.set_minimized(!w.is_minimized);
                        break;
                    }
                }
            };
            actions.push_back(std::move(min_act));

            ContextAction max_act;
            max_act.label = "Toggle Maximize";
            max_act.icon = "window-maximize";
            max_act.keep_open = true;
            max_act.refresh = true;
            max_act.callback = [win_id]() {
                for (auto& w : WindowManager::get()->get_windows()) {
                    if (std::to_string(w.id) == win_id) {
                        w.set_maximized(!w.is_maximized);
                        break;
                    }
                }
            };
            actions.push_back(std::move(max_act));

            ContextAction sep;
            sep.is_separator = true;
            actions.push_back(std::move(sep));

            ContextAction close_act;
            close_act.label = "Close Window";
            close_act.icon = "window-close";
            close_act.destructive = true;
            close_act.keep_open = true;
            close_act.refresh = true;
            close_act.callback = [win_id]() {
                for (auto& w : WindowManager::get()->get_windows()) {
                    if (std::to_string(w.id) == win_id) {
                        w.close();
                        break;
                    }
                }
            };
            actions.push_back(std::move(close_act));
            break;
        }
        case ModeType::Run: {
            if (primary_activate_cb) {
                ContextAction run_act;
                run_act.label = "Run";
                run_act.icon = "system-run";
                run_act.callback = primary_activate_cb;
                actions.push_back(std::move(run_act));
            }
            if (!item.exec_cmd.empty()) {
                ContextAction term_act;
                term_act.label = "Run in Terminal";
                term_act.icon = "utilities-terminal";
                std::string cmd = item.exec_cmd;
                term_act.callback = [cmd]() {
                    AppManager::launch_command(cmd, true);
                };
                actions.push_back(std::move(term_act));

                ContextAction copy_act;
                copy_act.label = "Copy Command";
                copy_act.icon = "edit-copy";
                copy_act.keep_open = true;
                copy_act.callback = [cmd]() {
                    copy_to_clipboard(cmd);
                };
                actions.push_back(std::move(copy_act));
            }
            break;
        }
        case ModeType::Dmenu:
        case ModeType::Script: {
            // Priority: per-item \0actions\x1f... > --actions CLI > [menu.<profile>] > default Copy
            if (!item.custom_actions_spec.empty()) {
                actions = parse_inline_actions(item.custom_actions_spec, '|');
            } else if (!config.dmenu_actions.empty()) {
                actions = parse_inline_actions(config.dmenu_actions, ',');
            } else if (!config.menu_profile.empty()) {
                auto it = config.menu_profiles.find(config.menu_profile);
                if (it != config.menu_profiles.end()) {
                    actions = it->second;
                }
            }

            if (actions.empty()) {
                if (primary_activate_cb) {
                    ContextAction sel_act;
                    sel_act.label = "Select";
                    sel_act.icon = "emblem-default";
                    sel_act.callback = primary_activate_cb;
                    actions.push_back(std::move(sel_act));
                }
                ContextAction copy_act;
                copy_act.label = "Copy Value";
                copy_act.icon = "edit-copy";
                copy_act.keep_open = true;
                std::string val = item.return_value.empty() ? item.title : item.return_value;
                copy_act.callback = [val]() {
                    copy_to_clipboard(val);
                };
                actions.push_back(std::move(copy_act));
            }
            break;
        }
        default: {
            if (primary_activate_cb) {
                ContextAction act;
                act.label = "Open";
                act.icon = "media-playback-start";
                act.callback = primary_activate_cb;
                actions.push_back(std::move(act));
            }
            break;
        }
    }

    return actions;
}

ActionExecutionResult ContextActionResolver::execute(
    const ContextAction& action,
    const LauncherItem& item,
    const LauncherConfig& config
) {
    ActionExecutionResult res;
    res.keep_open = action.keep_open;
    res.refresh = action.refresh;

    if (action.callback) {
        action.callback();
        return res;
    }

    std::string item_val = item.return_value.empty() ? item.title : item.return_value;
    std::string desktop_path = find_desktop_file(item.id);

    auto expand_template = [&](std::string tmpl) {
        tmpl = replace_all(std::move(tmpl), "{item}", item_val);
        tmpl = replace_all(std::move(tmpl), "{title}", item.title);
        tmpl = replace_all(std::move(tmpl), "{subtitle}", item.subtitle);
        tmpl = replace_all(std::move(tmpl), "{exec}", item.exec_cmd);
        tmpl = replace_all(std::move(tmpl), "{id}", item.id);
        tmpl = replace_all(std::move(tmpl), "{desktop}", desktop_path);
        tmpl = replace_all(std::move(tmpl), "{action}", action.id.empty() ? action.label : action.id);
        return tmpl;
    };

    if (!action.command.empty()) {
        // Map placeholders to quoted env-var references to prevent shell injection.
        auto expand_shell_template = [](std::string tmpl) {
            auto sub = [&](const std::string& ph, const std::string& var) {
                std::string quoted = "\"" + var + "\"";
                tmpl = replace_all(std::move(tmpl), "'" + ph + "'", quoted);
                tmpl = replace_all(std::move(tmpl), "\"" + ph + "\"", quoted);
                tmpl = replace_all(std::move(tmpl), ph, quoted);
            };
            sub("{item}", "$MIQU_ITEM");
            sub("{title}", "$MIQU_TITLE");
            sub("{subtitle}", "$MIQU_SUBTITLE");
            sub("{exec}", "$MIQU_EXEC");
            sub("{id}", "$MIQU_ID");
            sub("{desktop}", "$MIQU_DESKTOP");
            sub("{action}", "$MIQU_ACTION");
            return tmpl;
        };
        std::string cmd = expand_shell_template(action.command);
        spawn_shell_with_env(cmd, action.refresh, item_val, item.title, item.subtitle,
                             item.exec_cmd, item.id, desktop_path,
                             action.id.empty() ? action.label : action.id);
        return res;
    }

    std::string out_tmpl = !action.stdout_text.empty() ? action.stdout_text : config.dmenu_action_format;
    std::cout << expand_template(out_tmpl) << std::endl;
    return res;
}

} // namespace miqu
