#include "desktop_canvas.hpp"
#include "desk_config.hpp"
#include "widgets/app_shortcut_widget.hpp"
#include <miqutoolkit/core/file_opener.hpp>
#include <algorithm>
#include <cctype>
#include <chrono>
#include <cstdlib>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <sstream>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

namespace miqudesk {

namespace fs = std::filesystem;

static constexpr int MATCH_PARENT = static_cast<int>(miqu::LayoutDimension::MatchParent);
static constexpr int WRAP_CONTENT = static_cast<int>(miqu::LayoutDimension::WrapContent);

namespace {

int get_card_radius(const std::shared_ptr<miqu::Config>& config) {
    return (config && config->metrics.corner_radius > 0) ? config->metrics.corner_radius : 12;
}

int get_dialog_btn_radius(const std::shared_ptr<miqu::Config>& config) {
    return (config && config->metrics.corner_radius > 0)
        ? std::max(4, config->metrics.corner_radius / 2)
        : 6;
}

std::string to_lower_str(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return std::tolower(c); });
    return s;
}

bool is_image_extension(const fs::path& p) {
    std::string ext = to_lower_str(p.extension().string());
    return ext == ".png" || ext == ".jpg" || ext == ".jpeg" || ext == ".webp" ||
           ext == ".bmp" || ext == ".gif" || ext == ".svg" || ext == ".avif" ||
           ext == ".tiff" || ext == ".tif";
}

bool is_archive_extension(const fs::path& p) {
    std::string ext = to_lower_str(p.extension().string());
    return ext == ".zip" || ext == ".tar" || ext == ".gz"  || ext == ".tgz"  ||
           ext == ".bz2" || ext == ".tbz2"|| ext == ".xz"  || ext == ".txz"  ||
           ext == ".zst" || ext == ".tzst"|| ext == ".7z"  || ext == ".rar"  ||
           ext == ".iso" || ext == ".deb" || ext == ".rpm" || ext == ".cab";
}

std::string url_encode_path(const std::string& path) {
    std::ostringstream oss;
    oss << std::uppercase << std::hex;
    for (unsigned char c : path) {
        if (std::isalnum(c) || c == '/' || c == '-' || c == '_' || c == '.' || c == '~') {
            oss << c;
        } else {
            oss << '%' << std::setw(2) << std::setfill('0') << static_cast<int>(c);
        }
    }
    return oss.str();
}

std::string current_iso_timestamp() {
    auto now = std::chrono::system_clock::now();
    std::time_t tt = std::chrono::system_clock::to_time_t(now);
    std::tm tm_buf{};
    localtime_r(&tt, &tm_buf);
    char buf[32];
    std::strftime(buf, sizeof(buf), "%Y-%m-%dT%H:%M:%S", &tm_buf);
    return std::string(buf);
}

fs::path get_trash_dir() {
    if (const char* xdg = std::getenv("XDG_DATA_HOME")) {
        if (*xdg) return fs::path(xdg) / "Trash";
    }
    if (const char* home = std::getenv("HOME")) {
        if (*home) return fs::path(home) / ".local" / "share" / "Trash";
    }
    return {};
}

fs::path make_unique_path(const fs::path& dir, const std::string& base_name) {
    fs::path candidate = dir / base_name;
    std::error_code ec;
    if (!fs::exists(candidate, ec) && !fs::is_symlink(candidate, ec)) {
        return candidate;
    }

    fs::path p(base_name);
    std::string stem = p.stem().string();
    std::string ext = p.extension().string();
    for (int idx = 1; idx < 10000; ++idx) {
        std::string tag = " (" + std::to_string(idx) + ")";
        candidate = dir / (stem + tag + ext);
        if (!fs::exists(candidate, ec) && !fs::is_symlink(candidate, ec)) {
            return candidate;
        }
    }
    return candidate;
}

bool is_subpath_of(const fs::path& child, const fs::path& parent) {
    std::error_code ec;
    fs::path c = fs::weakly_canonical(child, ec);
    fs::path p = fs::weakly_canonical(parent, ec);
    if (ec) return false;
    auto c_it = c.begin();
    auto p_it = p.begin();
    for (; p_it != p.end(); ++p_it, ++c_it) {
        if (c_it == c.end() || *c_it != *p_it) return false;
    }
    return true;
}

bool spawn_in_dir(const fs::path& dir, const std::vector<std::string>& argv) {
    if (argv.empty()) return false;
    pid_t pid = fork();
    if (pid < 0) return false;
    if (pid == 0) {
        setsid();
        pid_t grandchild = fork();
        if (grandchild < 0) _exit(127);
        if (grandchild > 0) _exit(0);
        if (!dir.empty()) {
            (void)chdir(dir.c_str());
        }
        std::vector<char*> c_args;
        c_args.reserve(argv.size() + 1);
        for (const auto& s : argv) {
            c_args.push_back(const_cast<char*>(s.c_str()));
        }
        c_args.push_back(nullptr);
        execvp(c_args[0], c_args.data());
        _exit(127);
    }
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    return true;
}

std::string resolve_terminal_emulator() {
    if (const char* term = std::getenv("TERMINAL")) {
        if (*term) return term;
    }
    static constexpr const char* candidates[] = {
        "miquterm", "kitty", "alacritty", "foot", "wezterm", "gnome-terminal", "xterm"
    };
    const char* path_env = std::getenv("PATH");
    if (!path_env) return "xterm";

    std::stringstream ss(path_env);
    std::string dir;
    std::vector<std::string> path_dirs;
    while (std::getline(ss, dir, ':')) {
        if (!dir.empty()) path_dirs.push_back(dir);
    }

    for (const char* candidate : candidates) {
        for (const auto& pdir : path_dirs) {
            fs::path full = fs::path(pdir) / candidate;
            if (access(full.c_str(), X_OK) == 0) {
                return candidate;
            }
        }
    }
    return "xterm";
}

bool open_terminal_in(const fs::path& dir) {
    std::string term = resolve_terminal_emulator();
    fs::path target = dir;
    std::error_code ec;
    if (!fs::exists(target, ec) || !fs::is_directory(target, ec)) {
        target = fs::current_path(ec);
    }
    return spawn_in_dir(target, {term});
}

bool run_in_terminal(const fs::path& working_dir, const std::string& shell_command) {
    std::string term = resolve_terminal_emulator();
    std::string wrapped = shell_command + "; echo \"\"; printf 'Press Enter to close...'; read _";
    return spawn_in_dir(working_dir, {term, "-e", "sh", "-c", wrapped});
}

void copy_text_to_clipboard(const std::string& text, const std::string& mime_type = "text/plain;charset=utf-8") {
    int pipefd[2];
    if (pipe(pipefd) != 0) return;

    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        return;
    }
    if (pid == 0) {
        close(pipefd[1]);
        setsid();
        pid_t grandchild = fork();
        if (grandchild < 0) _exit(127);
        if (grandchild > 0) _exit(0);
        dup2(pipefd[0], STDIN_FILENO);
        close(pipefd[0]);
        execlp("miquclip", "miquclip", "copy", "--type", mime_type.c_str(), nullptr);
        _exit(127);
    }

    close(pipefd[0]);
    size_t written = 0;
    while (written < text.size()) {
        ssize_t n = write(pipefd[1], text.data() + written, text.size() - written);
        if (n < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (n == 0) break;
        written += static_cast<size_t>(n);
    }
    close(pipefd[1]);
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
}

std::string format_size(uintmax_t bytes) {
    static constexpr const char* units[] = {"B", "KB", "MB", "GB", "TB"};
    double val = static_cast<double>(bytes);
    int unit_idx = 0;
    while (val >= 1024.0 && unit_idx < 4) {
        val /= 1024.0;
        ++unit_idx;
    }
    std::ostringstream oss;
    if (unit_idx == 0) {
        oss << bytes << " B";
    } else {
        oss << std::fixed << std::setprecision(1) << val << " " << units[unit_idx];
    }
    return oss.str();
}

std::string format_mtime(const fs::path& p) {
    struct stat st{};
    if (lstat(p.c_str(), &st) != 0) return "";
    std::tm tm_buf{};
    localtime_r(&st.st_mtime, &tm_buf);
    char buf[64];
    std::strftime(buf, sizeof(buf), "%Y-%m-%d %H:%M", &tm_buf);
    return std::string(buf);
}

std::string format_perms(fs::perms perms) {
    auto bit = [&](fs::perms mask, char ch) {
        return ((perms & mask) != fs::perms::none) ? ch : '-';
    };
    std::string out;
    out += bit(fs::perms::owner_read, 'r');
    out += bit(fs::perms::owner_write, 'w');
    out += bit(fs::perms::owner_exec, 'x');
    out += bit(fs::perms::group_read, 'r');
    out += bit(fs::perms::group_write, 'w');
    out += bit(fs::perms::group_exec, 'x');
    out += bit(fs::perms::others_read, 'r');
    out += bit(fs::perms::others_write, 'w');
    out += bit(fs::perms::others_exec, 'x');
    return out;
}

std::string describe_kind(const fs::path& p, DesktopEntryType type) {
    if (type == DesktopEntryType::Directory) return "Folder";
    if (type == DesktopEntryType::Application) return "Application Shortcut";
    std::string ext = to_lower_str(p.extension().string());
    if (ext == ".py") return "Python Script";
    if (ext == ".sh") return "Shell Script";
    if (ext == ".cpp" || ext == ".cc" || ext == ".cxx") return "C++ Source";
    if (ext == ".hpp" || ext == ".h") return "Header File";
    if (ext == ".md") return "Markdown Document";
    if (ext == ".json") return "JSON File";
    if (ext == ".txt") return "Plain Text";
    if (is_image_extension(p)) return "Image";
    return "File";
}

} // namespace

void DesktopCanvas::set_sort(DesktopSortField field) {
    m_sort_field = field;
    reload_shortcuts(false);
    save_config();
    schedule_redraw();
}

void DesktopCanvas::set_sort(DesktopSortField field, bool ascending) {
    m_sort_field = field;
    m_sort_ascending = ascending;
    reload_shortcuts(false);
    save_config();
    schedule_redraw();
}

void DesktopCanvas::set_sort_direction(bool ascending) {
    m_sort_ascending = ascending;
    reload_shortcuts(false);
    save_config();
    schedule_redraw();
}

void DesktopCanvas::set_folders_first(bool folders_first) {
    m_folders_first = folders_first;
    reload_shortcuts(false);
    save_config();
    schedule_redraw();
}

void DesktopCanvas::show_empty_context_menu(int lx, int ly) {
    if (!m_window) return;

    fs::path desktop_dir = DesktopScanner::get_desktop_dir();
    std::error_code ec;
    bool has_dir = !desktop_dir.empty() && fs::exists(desktop_dir, ec) && fs::is_directory(desktop_dir, ec);

    auto builder = miqu::ActionMenuBuilder::create()
        ->minWidth(220)
        ->maxVisibleItems(16)
        ->itemHeight(34);

    if (has_dir) {
        builder->item("New Folder...", "folder-new", [this, desktop_dir, lx, ly]() {
            action_create_new_folder(desktop_dir, lx, ly);
        })
        ->submenu("New File", "document-new", [this, desktop_dir, lx, ly]() -> std::shared_ptr<miqu::PopupMenu> {
            auto nb = miqu::ActionMenuBuilder::create()
                ->minWidth(210)
                ->maxVisibleItems(10)
                ->itemHeight(34);
            populate_new_file_items(nb, desktop_dir, lx, ly);
            return nb->build();
        });

        if (!m_clipboard.paths.empty()) {
            std::string paste_label = "Paste (" + std::to_string(m_clipboard.paths.size()) + ")";
            builder->item(paste_label, "edit-paste", [this, desktop_dir]() {
                action_paste_into(desktop_dir);
            });
        }

        builder->separator()
            ->item("Copy Desktop Path", "edit-copy", [desktop_dir]() {
                copy_text_to_clipboard(desktop_dir.string());
            })
            ->item("Open Terminal Here", "utilities-terminal", [desktop_dir]() {
                open_terminal_in(desktop_dir);
            })
            ->item("Open in File Manager", "system-file-manager", [desktop_dir]() {
                miqu::FileOpener::spawn_detached({"miqufiles", desktop_dir.string()});
            });
    } else {
        builder->item("Open Terminal", "utilities-terminal", []() {
            open_terminal_in({});
        })
        ->item("Open File Manager", "system-file-manager", []() {
            miqu::FileOpener::spawn_detached({"miqufiles"});
        });
    }

    builder->separator()
        ->submenu("Sort by", "view-sort-ascending", [this]() -> std::shared_ptr<miqu::PopupMenu> {
            DesktopSortField cur = m_sort_field;
            bool asc = m_sort_ascending;
            auto sb = miqu::ActionMenuBuilder::create()
                ->minWidth(200)
                ->maxVisibleItems(10)
                ->itemHeight(34)
                ->checkable("Name", cur == DesktopSortField::Name, [this](bool) {
                    set_sort(DesktopSortField::Name);
                }, 1)
                ->checkable("Kind", cur == DesktopSortField::Kind, [this](bool) {
                    set_sort(DesktopSortField::Kind);
                }, 1)
                ->checkable("Size", cur == DesktopSortField::Size, [this](bool) {
                    set_sort(DesktopSortField::Size);
                }, 1)
                ->checkable("Modified", cur == DesktopSortField::Modified, [this](bool) {
                    set_sort(DesktopSortField::Modified);
                }, 1)
                ->separator()
                ->checkable("Ascending", asc, [this](bool) {
                    set_sort_direction(true);
                }, 2)
                ->checkable("Descending", !asc, [this](bool) {
                    set_sort_direction(false);
                }, 2)
                ->separator()
                ->checkable("Folders First", m_folders_first, [this](bool checked) {
                    set_folders_first(checked);
                });
            return sb->build();
        })
        ->item("Refresh", "view-refresh", [this]() {
            reload_shortcuts();
            schedule_redraw();
        })
        ->separator()
        ->item(m_edit_mode ? "Lock Widgets" : "Edit Widgets", "preferences-desktop", [this]() {
            toggle_edit_mode();
        })
        ->item("Change Appearance", "preferences-desktop-wallpaper", []() {
            miqu::FileOpener::spawn_detached({"miqusettings"});
        });

    if (has_dir) {
        builder->separator()
            ->item("Properties", "dialog-information", [this, desktop_dir, lx, ly]() {
                show_properties_popup(desktop_dir, "Desktop", "user-desktop", DesktopEntryType::Directory, lx, ly);
            });
    }

    m_context_menu = builder->build();
    m_context_menu->show_at_location(m_window.get(), lx, ly);
}

void DesktopCanvas::show_item_context_menu(const DesktopShortcut& item, int lx, int ly) {
    if (!m_window) return;

    auto builder = miqu::ActionMenuBuilder::create()
        ->minWidth(220)
        ->maxVisibleItems(18)
        ->itemHeight(34);

    bool is_dir = (item.type == DesktopEntryType::Directory);
    bool is_app = (item.type == DesktopEntryType::Application);
    bool has_path = !item.path.empty();

    if (!item.is_broken_symlink) {
        if (is_dir) {
            builder->item("Open", "folder-open", [item]() {
                if (!item.path.empty()) {
                    miqu::FileOpener::spawn_detached({"miqufiles", item.path.string()});
                }
            });
        } else if (is_app) {
            builder->item("Open", "document-open", [item]() {
                if (item.exec.empty()) return;
                std::string cmd = item.exec;
                if (item.terminal) {
                    std::string term = resolve_terminal_emulator();
                    cmd = term + " -e " + cmd;
                }
                pid_t pid = fork();
                if (pid == 0) {
                    setsid();
                    execl("/bin/sh", "sh", "-c", cmd.c_str(), nullptr);
                    _exit(1);
                }
            });
            if (has_path) {
                builder->submenu("Open With", "system-run", [path = item.path]() -> std::shared_ptr<miqu::PopupMenu> {
                    return miqu::FileOpener::build_open_with_menu(path);
                });
            }
        } else {
            builder->item("Open", "document-open", [this, item, lx, ly]() {
                if (item.path.empty()) return;
                if (miqu::FileOpener::is_executable_file(item.path) || !miqu::FileOpener::launch_default(item.path)) {
                    if (!m_window) return;
                    m_open_with_menu = miqu::FileOpener::build_open_with_menu(item.path);
                    if (m_open_with_menu) {
                        m_open_with_menu->show_at_location(m_window.get(), lx, ly);
                    }
                }
            });
            if (has_path) {
                builder->submenu("Open With", "system-run", [path = item.path]() -> std::shared_ptr<miqu::PopupMenu> {
                    return miqu::FileOpener::build_open_with_menu(path);
                });
            }
        }

        if (item.is_symlink && !item.symlink_target.empty()) {
            builder->item("Open Target Location", "folder-open", [item]() {
                fs::path resolved = item.symlink_target.is_absolute()
                    ? item.symlink_target
                    : (item.path.parent_path() / item.symlink_target);
                fs::path parent = resolved.parent_path();
                if (!parent.empty()) {
                    miqu::FileOpener::spawn_detached({"miqufiles", parent.string()});
                }
            });
        }

        if (!is_dir && has_path && to_lower_str(item.path.extension().string()) == ".py") {
            builder->item("Run in Python", "media-playback-start", [item]() {
                if (item.path.empty()) return;
                std::string quoted = "'";
                for (char c : item.path.string()) {
                    if (c == '\'') quoted += "'\\''";
                    else quoted += c;
                }
                quoted += "'";
                run_in_terminal(item.path.parent_path(), "python3 " + quoted);
            });
        }

        if (!is_dir && has_path && is_image_extension(item.path)) {
            builder->item("Set as Wallpaper", "preferences-desktop-wallpaper", [item]() {
                miqu::FileOpener::spawn_detached({"miqubg", "img", item.path.string()});
            });
        }

        if (!is_dir && !is_app && has_path && is_archive_extension(item.path)) {
            builder->submenu("Extract", "package-x-generic", [path = item.path]() -> std::shared_ptr<miqu::PopupMenu> {
                return miqu::ActionMenuBuilder::create()
                    ->minWidth(190)
                    ->itemHeight(34)
                    ->item("Extract Here", "package-x-generic", [path]() {
                        miqu::FileOpener::spawn_detached({"miquarchive", "--extract-here", path.string()});
                    })
                    ->item("Extract To...", "folder-open", [path]() {
                        miqu::FileOpener::spawn_detached({"miquarchive", "--extract-to", path.string()});
                    })
                    ->build();
            });
        }
    }

    if (has_path) {
        fs::path desktop_dir = DesktopScanner::get_desktop_dir();

        builder->separator()
            ->item("Cut", "edit-cut", [this, item]() {
                action_copy_item(item, true);
            })
            ->item("Copy", "edit-copy", [this, item]() {
                action_copy_item(item, false);
            })
            ->item("Copy as Path", "edit-copy", [item]() {
                copy_text_to_clipboard(item.path.string());
            });

        if (!m_clipboard.paths.empty() && !desktop_dir.empty()) {
            std::string paste_label = "Paste (" + std::to_string(m_clipboard.paths.size()) + ") Here";
            builder->item(paste_label, "edit-paste", [this, desktop_dir]() {
                action_paste_into(desktop_dir);
            });
        }

        if (is_dir && !m_clipboard.paths.empty()) {
            builder->item("Paste Into Folder", "edit-paste", [this, item]() {
                action_paste_into(item.path);
            });
        }

        builder->item("Rename...", "edit-rename", [this, item]() {
            action_rename_item(item);
        });

        builder->separator()
            ->item("Open Terminal Here", "utilities-terminal", [item]() {
                fs::path target_dir = (item.type == DesktopEntryType::Directory)
                    ? item.path
                    : item.path.parent_path();
                open_terminal_in(target_dir);
            });
    }

    auto menu = builder->build();

    if (has_path) {
        menu->add_separator();
        menu->add_item("Move to Trash", "user-trash", [this, item]() {
            action_trash_item(item);
        });
        menu->add_destructive_item("Delete Permanently", "edit-delete", [this, item]() {
            std::string title = item.is_symlink ? "Remove Shortcut?" : "Delete Permanently?";
            std::string msg = item.is_symlink
                ? ("Remove shortcut \"" + item.name + "\" from Desktop? The original target will not be deleted.")
                : ("Permanently delete \"" + item.name + "\"? This cannot be undone.");
            std::string btn = item.is_symlink ? "Remove" : "Delete";
            show_confirm_dialog(
                title, msg, btn, true, [this, item]() {
                    action_delete_item(item);
                });
        });
        menu->add_separator();
        menu->add_item("Properties", "dialog-information", [this, item, lx, ly]() {
            show_properties_popup(item.path, item.name, item.icon, item.type, lx, ly);
        });
    }

    m_context_menu = menu;
    m_context_menu->show_at_location(m_window.get(), lx, ly);
}

void DesktopCanvas::populate_new_file_items(const std::shared_ptr<miqu::PopupMenuBuilder>& builder, const fs::path& dir, int lx, int ly) {
    if (!builder || dir.empty()) return;

    struct FileTemplate {
        const char* label;
        const char* icon;
        const char* default_name;
        const char* initial_content;
    };

    static constexpr FileTemplate templates[] = {
        {"Plain Text (.txt)",   "text-x-generic",  "untitled.txt",  ""},
        {"Python Script (.py)", "text-x-python",   "script.py",     "#!/usr/bin/env python3\n\n"},
        {"C++ Source (.cpp)",   "text-x-c++src",   "main.cpp",      "#include <iostream>\n\nint main() {\n    return 0;\n}\n"},
        {"C++ Header (.hpp)",   "text-x-c++hdr",   "header.hpp",    "#pragma once\n\n"},
        {"Shell Script (.sh)",  "text-x-script",   "script.sh",     "#!/usr/bin/env bash\n\n"},
        {"Markdown (.md)",      "text-markdown",   "README.md",     "# Title\n\n"},
        {"JSON (.json)",        "application-json","data.json",     "{\n}\n"},
        {"Custom File...",      "document-new",    "newfile",       ""},
    };

    for (const auto& tmpl : templates) {
        std::string label = tmpl.label;
        std::string icon = tmpl.icon;
        std::string def_name = tmpl.default_name;
        std::string content = tmpl.initial_content;
        builder->item(label, icon, [this, dir, def_name, content, lx, ly]() {
            std::string initial_name = make_unique_path(dir, def_name).filename().string();
            show_name_prompt_popup(
                "New File",
                "Enter a name for the new file",
                "document-new",
                initial_name,
                "Create",
                [this, dir, content, lx, ly](const std::string& raw_name) {
                    if (raw_name.empty() || raw_name == "." || raw_name == ".." ||
                        raw_name.find('/') != std::string::npos) {
                        return;
                    }
                    fs::path target = dir / raw_name;
                    std::error_code ec;
                    if (fs::exists(target, ec) || fs::is_symlink(target, ec)) return;
                    std::ofstream ofs(target);
                    if (ofs.is_open()) {
                        if (!content.empty()) ofs << content;
                        ofs.close();
                        reload_shortcuts();
                        place_shortcut_near(target, lx, ly);
                    }
                });
        });
    }
}

void DesktopCanvas::action_create_new_folder(const fs::path& dir, int lx, int ly) {
    if (dir.empty()) return;
    std::string initial_name = make_unique_path(dir, "New Folder").filename().string();
    show_name_prompt_popup(
        "New Folder",
        "Enter a name for the new folder",
        "folder-new",
        initial_name,
        "Create",
        [this, dir, lx, ly](const std::string& raw_name) {
            if (raw_name.empty() || raw_name == "." || raw_name == ".." ||
                raw_name.find('/') != std::string::npos) {
                return;
            }
            fs::path target = dir / raw_name;
            std::error_code ec;
            if (fs::exists(target, ec) || fs::is_symlink(target, ec)) return;
            if (fs::create_directory(target, ec)) {
                reload_shortcuts();
                place_shortcut_near(target, lx, ly);
            }
        });
}

void DesktopCanvas::action_rename_item(const DesktopShortcut& item) {
    if (item.path.empty()) return;
    std::error_code ec;
    bool is_dir = fs::is_directory(item.path, ec);
    std::string current_name = item.path.filename().string();
    show_name_prompt_popup(
        is_dir ? "Rename Folder" : "Rename File",
        "Press Enter to save, Esc to cancel",
        is_dir ? "folder" : "edit-rename",
        current_name,
        "Rename",
        [this, old_path = item.path, current_name](const std::string& new_name) {
            if (new_name.empty() || new_name == current_name || new_name == "." || new_name == ".." ||
                new_name.find('/') != std::string::npos) {
                return;
            }
            fs::path dst = old_path.parent_path() / new_name;
            std::error_code rename_ec;
            if (fs::exists(dst, rename_ec) || fs::is_symlink(dst, rename_ec)) return;
            fs::rename(old_path, dst, rename_ec);
            if (!rename_ec) {
                reload_shortcuts();
                schedule_redraw();
            }
        });
}

void DesktopCanvas::action_copy_item(const DesktopShortcut& item, bool is_cut) {
    if (item.path.empty()) return;
    m_clipboard.paths.clear();
    m_clipboard.is_cut = is_cut;
    m_clipboard.paths.push_back(item.path);

    std::string uri_list = "file://" + url_encode_path(item.path.string()) + "\r\n";
    copy_text_to_clipboard(uri_list, "text/uri-list");
}

void DesktopCanvas::action_paste_into(const fs::path& target_dir) {
    if (m_clipboard.paths.empty() || target_dir.empty()) return;

    std::error_code ec;
    for (const auto& src : m_clipboard.paths) {
        if (!fs::exists(src, ec) && !fs::is_symlink(src, ec)) continue;
        if (fs::is_directory(src, ec) && is_subpath_of(target_dir, src)) continue;

        fs::path dst = make_unique_path(target_dir, src.filename().string());
        if (m_clipboard.is_cut) {
            fs::rename(src, dst, ec);
            if (ec) {
                ec.clear();
                fs::copy(src, dst, fs::copy_options::recursive | fs::copy_options::copy_symlinks, ec);
                if (!ec) fs::remove_all(src, ec);
            }
        } else {
            fs::copy(src, dst, fs::copy_options::recursive | fs::copy_options::copy_symlinks, ec);
        }
    }

    if (m_clipboard.is_cut) {
        m_clipboard.paths.clear();
        m_clipboard.is_cut = false;
    }

    reload_shortcuts();
    schedule_redraw();
}

void DesktopCanvas::action_trash_item(const DesktopShortcut& item) {
    if (item.path.empty()) return;
    fs::path trash_root = get_trash_dir();
    if (trash_root.empty()) return;

    fs::path files_dir = trash_root / "files";
    fs::path info_dir = trash_root / "info";
    std::error_code ec;
    fs::create_directories(files_dir, ec);
    fs::create_directories(info_dir, ec);
    if (ec) return;

    std::string ts = current_iso_timestamp();
    fs::path dst = make_unique_path(files_dir, item.path.filename().string());
    fs::path info_file = info_dir / (dst.filename().string() + ".trashinfo");

    {
        std::ofstream ofs(info_file);
        if (ofs.is_open()) {
            ofs << "[Trash Info]\n"
                << "Path=" << url_encode_path(item.path.string()) << "\n"
                << "DeletionDate=" << ts << "\n";
        }
    }

    fs::rename(item.path, dst, ec);
    if (ec) {
        ec.clear();
        fs::copy(item.path, dst, fs::copy_options::recursive | fs::copy_options::copy_symlinks, ec);
        if (!ec) {
            fs::remove_all(item.path, ec);
        }
        if (ec) {
            fs::remove(info_file, ec);
        }
    }

    reload_shortcuts();
    schedule_redraw();
}

void DesktopCanvas::action_delete_item(const DesktopShortcut& item) {
    if (item.path.empty()) return;
    std::error_code ec;
    fs::remove_all(item.path, ec);
    reload_shortcuts();
    schedule_redraw();
}

void DesktopCanvas::show_name_prompt_popup(const std::string& title, const std::string& subtitle,
                                           const std::string& icon_name, const std::string& initial_value,
                                           const std::string& confirm_label, std::function<void(const std::string&)> on_confirm) {
    auto config = miqu::Config::get();
    if (!m_window || !config) return;

    if (m_dialog_popup && m_dialog_popup->is_showing()) {
        m_dialog_popup->dismiss();
        m_dialog_popup = nullptr;
    }

    constexpr int kPopupWidth = 400;
    int card_rad = get_card_radius(config);
    int btn_rad = get_dialog_btn_radius(config);
    int input_rad = std::min(card_rad, 10);

    auto container = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(20, 18)
        ->spacing(14)
        ->build();
    container->set_layout_params(miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto header_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(12)
        ->gravity(miqu::Gravity::CenterVertical)
        ->build();

    auto icon_badge = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(8, 8)
        ->gravity(miqu::Gravity::Center)
        ->backgroundColor(config->colors.primary.with_alpha(0.14f))
        ->cornerRadius(std::min(card_rad, 10))
        ->build();

    auto icon_view = miqu::ImageViewBuilder::create()
        ->imageResource(icon_name)
        ->targetSize(20)
        ->fitMode(miqu::FitMode::Contain)
        ->autoTint(true)
        ->tintColor(config->colors.primary)
        ->build();
    icon_badge->add_view(icon_view);
    header_row->add_view(icon_badge, miqu::LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

    auto title_col = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->spacing(2)
        ->build();

    auto title_view = miqu::TextViewBuilder::create()
        ->text(title)
        ->bold(true)
        ->textSize(static_cast<int>(config->metrics.font_size * 1.12f))
        ->textColor(config->colors.on_surface)
        ->build();
    title_col->add_view(title_view);

    auto subtitle_view = miqu::TextViewBuilder::create()
        ->text(subtitle)
        ->textSize(std::max(10, static_cast<int>(config->metrics.font_size * 0.85f)))
        ->textColor(config->colors.on_surface_variant)
        ->build();
    title_col->add_view(subtitle_view);

    header_row->add_view(title_col, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));
    container->add_view(header_row, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto submit = [this, on_confirm = std::move(on_confirm)](const std::string& raw_name) {
        if (!m_engine) return;
        m_engine->post([this, cb = on_confirm, raw_name]() {
            if (m_dialog_popup) {
                m_dialog_popup->dismiss();
                m_dialog_popup = nullptr;
            }
            std::string trimmed = raw_name;
            size_t first = trimmed.find_first_not_of(" \t\r\n");
            size_t last = trimmed.find_last_not_of(" \t\r\n");
            if (first != std::string::npos) {
                trimmed = trimmed.substr(first, last - first + 1);
            } else {
                trimmed.clear();
            }
            if (cb) cb(trimmed);
        });
    };

    auto input_box = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(2, 2)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.45f))
        ->stroke(1, config->colors.outline.with_alpha(0.4f))
        ->cornerRadius(input_rad)
        ->build();

    auto input = miqu::EditTextBuilder::create()
        ->text(initial_value)
        ->editable(true)
        ->multiline(false)
        ->fontSize(config->metrics.font_size)
        ->padding(10, 8)
        ->backgroundColor(miqu::Color(0.f, 0.f, 0.f, 0.f))
        ->textColor(config->colors.on_surface)
        ->focused(true)
        ->onSubmit(submit)
        ->build();
    input_box->add_view(input, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));
    container->add_view(input_box, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto btn_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(8)
        ->gravity(miqu::Gravity::End | miqu::Gravity::CenterVertical)
        ->build();

    auto cancel_btn = miqu::ButtonBuilder::create()
        ->text("Cancel")
        ->flat(true)
        ->padding(14, 7)
        ->cornerRadius(btn_rad)
        ->onClick([this]() {
            if (m_dialog_popup) {
                m_dialog_popup->dismiss();
                m_dialog_popup = nullptr;
            }
        })
        ->build();

    auto ok_btn = miqu::ButtonBuilder::create()
        ->text(confirm_label)
        ->padding(16, 7)
        ->cornerRadius(btn_rad)
        ->onClick([input, submit]() {
            submit(input->get_text());
        })
        ->build();
    ok_btn->set_background_color(config->colors.primary);
    ok_btn->set_text_color(config->colors.on_primary);

    btn_row->add_view(cancel_btn, miqu::LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    btn_row->add_view(ok_btn, miqu::LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    container->add_view(btn_row, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_dialog_popup = miqu::PopupWindowBuilder::create()
        ->content(container)
        ->width(kPopupWidth)
        ->elevation(8)
        ->cornerRadius(card_rad)
        ->dismissOnOutsideClick(true)
        ->dismissOnEscape(true)
        ->onDismiss([this]() {
            m_dialog_popup = nullptr;
        })
        ->build();

    int px = std::max(16, (m_window->get_width() - kPopupWidth) / 2);
    int py = std::max(16, (m_window->get_height() - 190) / 2);
    m_dialog_popup->show_at_location(m_window.get(), px, py);
}

void DesktopCanvas::show_confirm_dialog(const std::string& title, const std::string& message,
                                        const std::string& confirm_label, bool destructive, std::function<void()> on_confirm) {
    auto config = miqu::Config::get();
    if (!m_window || !config) return;

    if (m_dialog_popup && m_dialog_popup->is_showing()) {
        m_dialog_popup->dismiss();
        m_dialog_popup = nullptr;
    }

    int card_rad = get_card_radius(config);
    int btn_rad = get_dialog_btn_radius(config);

    auto container = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(18, 16)
        ->spacing(12)
        ->build();
    container->set_layout_params(miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto title_view = miqu::TextViewBuilder::create()
        ->text(title)
        ->bold(true)
        ->textSize(static_cast<int>(config->metrics.font_size * 1.05f))
        ->textColor(destructive ? config->colors.primary : config->colors.on_surface)
        ->build();
    container->add_view(title_view);

    auto msg_view = miqu::TextViewBuilder::create()
        ->text(message)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    container->add_view(msg_view, miqu::LayoutParams(310, WRAP_CONTENT));

    auto btn_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(8)
        ->gravity(miqu::Gravity::End | miqu::Gravity::CenterVertical)
        ->build();

    auto cancel_btn = miqu::ButtonBuilder::create()
        ->text("Cancel")
        ->flat(true)
        ->padding(12, 6)
        ->cornerRadius(btn_rad)
        ->onClick([this]() {
            if (m_dialog_popup) {
                m_dialog_popup->dismiss();
                m_dialog_popup = nullptr;
            }
        })
        ->build();

    auto ok_btn = miqu::ButtonBuilder::create()
        ->text(confirm_label)
        ->padding(14, 6)
        ->cornerRadius(btn_rad)
        ->onClick([this, on_confirm = std::move(on_confirm)]() {
            auto cb = on_confirm;
            if (m_dialog_popup) {
                m_dialog_popup->dismiss();
                m_dialog_popup = nullptr;
            }
            if (cb) cb();
        })
        ->build();
    ok_btn->set_background_color(config->colors.primary);
    ok_btn->set_text_color(config->colors.on_primary);

    btn_row->add_view(cancel_btn, miqu::LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    btn_row->add_view(ok_btn, miqu::LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    container->add_view(btn_row, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_dialog_popup = miqu::PopupWindowBuilder::create()
        ->content(container)
        ->width(350)
        ->elevation(6)
        ->cornerRadius(card_rad)
        ->dismissOnOutsideClick(true)
        ->dismissOnEscape(true)
        ->onDismiss([this]() {
            m_dialog_popup = nullptr;
        })
        ->build();

    int px = std::max(16, (m_window->get_width() - 350) / 2);
    int py = std::max(16, (m_window->get_height() - 150) / 2);
    m_dialog_popup->show_at_location(m_window.get(), px, py);
}

void DesktopCanvas::show_properties_popup(const fs::path& path, const std::string& display_name,
                                          const std::string& icon_name, DesktopEntryType entry_type, int lx, int ly) {
    auto config = miqu::Config::get();
    if (!config || !m_window || path.empty()) return;

    if (m_info_popup && m_info_popup->is_showing()) {
        m_info_popup->dismiss();
        m_info_popup = nullptr;
    }

    int card_rad = get_card_radius(config);

    auto popup_col = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(16, 16)
        ->spacing(12)
        ->build();
    popup_col->set_layout_params(miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto header = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(12)
        ->gravity(miqu::Gravity::CenterVertical)
        ->build();

    auto icon = miqu::ImageViewBuilder::create()
        ->imageResource(icon_name.empty() ? "text-x-generic" : icon_name)
        ->targetSize(40)
        ->autoTint(true)
        ->build();
    header->add_view(icon, miqu::LayoutParams(40, 40));

    auto title_col = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->spacing(2)
        ->build();

    auto title_view = miqu::TextViewBuilder::create()
        ->text(display_name)
        ->bold(true)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->ellipsize(true)
        ->build();
    title_col->add_view(title_view);

    auto cat_view = miqu::TextViewBuilder::create()
        ->text(describe_kind(path, entry_type))
        ->caption(true)
        ->textColor(config->colors.primary)
        ->build();
    title_col->add_view(cat_view);

    header->add_view(title_col, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
    popup_col->add_view(header);

    auto div = miqu::DividerViewBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.2f))
        ->build();
    popup_col->add_view(div, miqu::LayoutParams(MATCH_PARENT, 1));

    auto add_row = [&](const std::string& label, const std::string& val) {
        if (val.empty()) return;
        auto row = miqu::LinearLayoutBuilder::create()
            ->orientation(miqu::Orientation::Horizontal)
            ->spacing(10)
            ->gravity(miqu::Gravity::CenterVertical)
            ->build();

        auto lbl = miqu::TextViewBuilder::create()
            ->text(label)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant)
            ->build();
        row->add_view(lbl, miqu::LayoutParams(72, WRAP_CONTENT));

        auto v = miqu::TextViewBuilder::create()
            ->text(val)
            ->caption(true)
            ->textColor(config->colors.on_surface)
            ->ellipsize(true)
            ->build();
        row->add_view(v, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));

        popup_col->add_view(row);
    };

    std::error_code ec;
    if (entry_type == DesktopEntryType::Directory) {
        size_t count = 0;
        for (const auto& _ : fs::directory_iterator(path, fs::directory_options::skip_permission_denied, ec)) {
            (void)_;
            ++count;
        }
        add_row("Items", std::to_string(count));
    } else {
        uintmax_t sz = fs::file_size(path, ec);
        if (!ec) {
            add_row("Size", format_size(sz) + " (" + std::to_string(sz) + " B)");
        }
    }

    add_row("Location", path.string());
    add_row("Modified", format_mtime(path));

    auto st = fs::symlink_status(path, ec);
    if (!ec) {
        add_row("Perms", format_perms(st.permissions()));
        if (fs::is_symlink(st)) {
            fs::path target = fs::read_symlink(path, ec);
            if (!ec) {
                add_row("Target", target.string());
            }
        }
    }

    m_info_popup = miqu::PopupWindowBuilder::create()
        ->content(popup_col)
        ->width(320)
        ->elevation(6)
        ->cornerRadius(card_rad)
        ->dismissOnOutsideClick(true)
        ->dismissOnEscape(true)
        ->onDismiss([this]() {
            m_info_popup = nullptr;
        })
        ->build();

    if (lx >= 0 && ly >= 0) {
        m_info_popup->show_at_location(m_window.get(), lx, ly);
    } else {
        m_info_popup->show_at_location(m_window.get(), 240, 140);
    }
}

} // namespace miqudesk
