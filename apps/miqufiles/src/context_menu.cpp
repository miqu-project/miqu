#include "explorer_view.hpp"
#include "preview_common.hpp"
#include <algorithm>
#include <cctype>
#include <chrono>
#include <cstdlib>
#include <ctime>
#include <fstream>
#include <iomanip>
#include <sstream>
#include <sys/wait.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miqu {

static constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
static constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

namespace {

int get_dialog_btn_radius(const std::shared_ptr<Config>& config) {
    return (config && config->metrics.corner_radius > 0)
        ? std::max(4, config->metrics.corner_radius / 2)
        : 6;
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

fs::path get_desktop_dir() {
    if (const char* xdg = std::getenv("XDG_DESKTOP_DIR")) {
        if (*xdg) return fs::path(xdg);
    }
    if (const char* home = std::getenv("HOME")) {
        if (*home) return fs::path(home) / "Desktop";
    }
    return {};
}

fs::path make_unique_path(const fs::path& dir, const std::string& base_name, const std::string& suffix_tag = "") {
    fs::path candidate = dir / base_name;
    std::error_code ec;
    if (!fs::exists(candidate, ec) && !fs::is_symlink(candidate, ec)) {
        return candidate;
    }

    fs::path p(base_name);
    std::string stem = p.stem().string();
    std::string ext = p.extension().string();
    for (int idx = 1; idx < 10000; ++idx) {
        std::string tag = suffix_tag.empty()
            ? (" (" + std::to_string(idx) + ")")
            : (idx == 1 ? (" (" + suffix_tag + ")") : (" (" + suffix_tag + " " + std::to_string(idx) + ")"));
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

std::string to_lower_ext(const fs::path& p) {
    std::string ext = p.extension().string();
    std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return std::tolower(c); });
    return ext;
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

} // namespace

std::string ExplorerView::resolve_terminal_emulator() {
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

bool ExplorerView::open_terminal_in(const fs::path& dir) {
    std::string term = resolve_terminal_emulator();
    fs::path target = dir;
    std::error_code ec;
    if (!fs::exists(target, ec) || !fs::is_directory(target, ec)) {
        target = fs::current_path(ec);
    }
    return spawn_in_dir(target, {term});
}

bool ExplorerView::run_in_terminal(const fs::path& working_dir, const std::string& shell_command) {
    std::string term = resolve_terminal_emulator();
    std::string wrapped = shell_command + "; echo \"\"; printf 'Press Enter to close...'; read _";
    return spawn_in_dir(working_dir, {term, "-e", "sh", "-c", wrapped});
}

void ExplorerView::copy_text_to_clipboard(const std::string& text, const std::string& mime_type) {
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

void ExplorerView::setup_context_menus() {
    auto on_item_ctx = [this](size_t idx, std::shared_ptr<View>, int lx, int ly) {
        if (idx >= m_displayed_items.size()) return;
        size_t mark_count = m_selection_model ? m_selection_model->marks().size() : 0;
        if (mark_count <= 1 && static_cast<int>(idx) != get_cursor_index()) {
            set_cursor_index(static_cast<int>(idx));
            update_status_bar();
            rebuild_preview_pane();
        }
        show_item_context_menu(m_displayed_items[idx], lx, ly);
    };

    auto on_empty_ctx = [this](int lx, int ly) {
        show_empty_context_menu(m_current_dir, lx, ly);
    };

    if (m_grid_view) {
        m_grid_view->set_on_item_context_click_listener(on_item_ctx);
        m_grid_view->set_on_empty_context_click_listener(on_empty_ctx);
    }

    if (m_list_view) {
        m_list_view->set_on_item_context_click_listener(on_item_ctx);
        m_list_view->set_on_empty_context_click_listener(on_empty_ctx);
    }

    if (m_content_pillar) {
        m_content_pillar->set_context_menu_builder([this](int lx, int ly) -> std::shared_ptr<PopupMenu> {
            show_empty_context_menu(m_current_dir, lx, ly);
            return nullptr;
        });
    }
}

void ExplorerView::reload_current_directory(const std::string& select_path) {
    if (m_current_dir.empty()) return;
    std::string target_path = select_path;
    if (target_path.empty()) {
        auto cur = get_preview_target_item();
        if (cur) target_path = cur->path.string();
    }

    if (m_selection_model) {
        m_selection_model->clear_marks();
    }
    start_directory_load(m_current_dir, target_path);
}

std::shared_ptr<PopupMenu> ExplorerView::build_send_to_menu(const std::vector<std::shared_ptr<FileItem>>& target_items) {
    auto confirm_desktop_transfer = [this, target_items](
            const std::string& verb,
            bool is_move,
            std::function<void()> on_proceed) {
        if (target_items.empty()) return;
        std::string title;
        std::string msg;
        if (target_items.size() == 1) {
            const auto& it = target_items.front();
            std::string name = it ? it->title : "item";
            bool is_dir = it && it->is_dir;
            title = verb + " \"" + name + "\" to Desktop?";
            if (is_move) {
                msg = is_dir
                    ? "This moves the actual folder and its contents from its current location onto Desktop."
                    : "This moves the file from its current location onto Desktop.";
            } else {
                msg = is_dir
                    ? "This duplicates the entire folder on Desktop (consider \"Desktop (Create Shortcut)\" instead)."
                    : "This creates a duplicate copy of the file on Desktop (the original stays here).";
            }
        } else {
            std::string count_str = std::to_string(target_items.size()) + " items";
            title = verb + " " + count_str + " to Desktop?";
            msg = is_move
                ? ("This moves " + count_str + " from their current location onto Desktop.")
                : ("This duplicates " + count_str + " onto Desktop (consider \"Desktop (Create Shortcut)\" instead).");
        }
        show_confirm_dialog(title, msg, verb + " to Desktop", false, std::move(on_proceed));
    };

    auto sb = ActionMenuBuilder::create()
        ->minWidth(220)
        ->itemHeight(34)
        ->item("Desktop (Create Shortcut)", "emblem-symbolic-link", [this, target_items]() {
            action_add_to_desktop(target_items);
        })
        ->item("Desktop (Copy)", "user-desktop", [this, target_items, confirm_desktop_transfer]() {
            confirm_desktop_transfer("Copy", false, [this, target_items]() {
                action_copy_to_desktop(target_items);
            });
        })
        ->item("Desktop (Move)", "edit-cut", [this, target_items, confirm_desktop_transfer]() {
            confirm_desktop_transfer("Move", true, [this, target_items]() {
                action_move_to_desktop(target_items);
            });
        });
    return sb->build();
}

void ExplorerView::show_item_context_menu(const std::shared_ptr<FileItem>& item, int lx, int ly) {
    if (!item || !m_window) return;

    auto builder = ActionMenuBuilder::create()
        ->minWidth(220)
        ->maxVisibleItems(18)
        ->itemHeight(34);

    size_t mark_count = m_selection_model ? m_selection_model->marks().size() : 0;
    if (mark_count > 1) {
        auto selected = get_selected_or_cursor_items();
        size_t count = selected.size();
        std::string count_str = std::to_string(count) + " items";

        builder->section(count_str + " selected")
            ->item("Copy (" + count_str + ")", "edit-copy", [this, selected]() {
                action_copy_items(selected, false);
            })
            ->item("Cut (" + count_str + ")", "edit-cut", [this, selected]() {
                action_copy_items(selected, true);
            })
            ->item("Copy Paths", "edit-copy", [selected]() {
                std::string joined;
                for (size_t i = 0; i < selected.size(); ++i) {
                    if (i > 0) joined += '\n';
                    joined += selected[i]->path.string();
                }
                copy_text_to_clipboard(joined);
            })
            ->separator()
            ->submenu("Send To", "document-send", [this, selected]() -> std::shared_ptr<PopupMenu> {
                return build_send_to_menu(selected);
            });

        auto menu = builder->build();
        menu->add_separator();
        menu->add_item("Move to Trash (" + count_str + ")", "user-trash", [this, selected]() {
            action_trash_items(selected);
        });
        menu->add_destructive_item("Delete Permanently (" + count_str + ")", "edit-delete", [this, selected]() {
            confirm_delete_items(selected);
        });

        m_context_menu = menu;
        m_context_menu->show_at_location(m_window.get(), lx, ly);
        return;
    }

    // Single item (file or folder)
    std::vector<std::shared_ptr<FileItem>> single_vec = {item};

    if (item->is_dir) {
        builder->item("Open", "folder-open", [this, item]() {
            navigate_to_dir(item->path, true);
        });
    } else {
        builder->item("Open", "document-open", [this, item, lx, ly]() {
            if (item->path.empty()) return;
            if (FileOpener::is_executable_file(item->path) || !FileOpener::launch_default(item->path)) {
                if (!m_window) return;
                m_open_with_menu = FileOpener::build_open_with_menu(item->path);
                m_open_with_menu->show_at_location(m_window.get(), lx, ly);
            }
        });
        builder->submenu("Open With", "system-run", [path = item->path]() -> std::shared_ptr<PopupMenu> {
            if (path.empty()) return nullptr;
            return FileOpener::build_open_with_menu(path);
        });
    }

    if (item->is_symlink && !item->symlink_target.empty()) {
        builder->item("Open Target Location", "folder-open", [this, item]() {
            fs::path target(item->symlink_target);
            fs::path resolved = target.is_absolute() ? target : (item->path.parent_path() / target);
            fs::path parent = resolved.parent_path();
            std::error_code ec;
            if (!parent.empty() && fs::exists(parent, ec) && fs::is_directory(parent, ec)) {
                navigate_to_dir(parent, true);
            }
        });
    }

    if (!item->is_dir && to_lower_ext(item->path) == ".py") {
        builder->item("Run in Python", "media-playback-start", [item]() {
            if (item->path.empty()) return;
            std::string quoted = "'";
            for (char c : item->path.string()) {
                if (c == '\'') quoted += "'\\''";
                else quoted += c;
            }
            quoted += "'";
            run_in_terminal(item->path.parent_path(), "python3 " + quoted);
        });
    }

    if (!item->is_dir && item->category == FileCategory::Image) {
        builder->item("Set as Wallpaper", "preferences-desktop-wallpaper", [this, item]() {
            action_set_as_wallpaper(item);
        });
    }

    builder->separator()
        ->item("Cut", "edit-cut", [this, single_vec]() {
            action_copy_items(single_vec, true);
        })
        ->item("Copy", "edit-copy", [this, single_vec]() {
            action_copy_items(single_vec, false);
        })
        ->item("Copy as Path", "edit-copy", [item]() {
            copy_text_to_clipboard(item->path.string());
        });

    if (!m_clipboard.paths.empty() && !m_current_dir.empty()) {
        std::string paste_label = "Paste (" + std::to_string(m_clipboard.paths.size()) + ") Here";
        builder->item(paste_label, "edit-paste", [this]() {
            action_paste_into(m_current_dir);
        });
    }

    if (item->is_dir && !m_clipboard.paths.empty()) {
        builder->item("Paste Into Folder", "edit-paste", [this, item]() {
            action_paste_into(item->path);
        });
    }

    builder->item("Rename...", "edit-rename", [this, item]() {
        rename_item(item);
    });

    builder->separator()
        ->item("Open Terminal Here", "utilities-terminal", [item]() {
            fs::path target_dir = item->is_dir ? item->path : item->path.parent_path();
            open_terminal_in(target_dir);
        })
        ->submenu("Send To", "document-send", [this, single_vec]() -> std::shared_ptr<PopupMenu> {
            return build_send_to_menu(single_vec);
        });

    auto menu = builder->build();

    menu->add_separator();
    menu->add_item("Move to Trash", "user-trash", [this, single_vec]() {
        action_trash_items(single_vec);
    });
    menu->add_destructive_item("Delete Permanently", "edit-delete", [this, single_vec]() {
        confirm_delete_items(single_vec);
    });
    menu->add_separator();
    menu->add_item("Properties", "dialog-information", [this, item, lx, ly]() {
        show_file_info_popup(item, lx, ly);
    });

    m_context_menu = menu;
    m_context_menu->show_at_location(m_window.get(), lx, ly);
}

std::shared_ptr<PopupMenu> ExplorerView::build_sort_menu() {
    SortField cur = get_sort_field();
    bool asc = is_sort_ascending();

    auto builder = ActionMenuBuilder::create()
        ->minWidth(210)
        ->maxVisibleItems(10)
        ->itemHeight(34);

    auto add_sort_field = [&](const std::string& label, SortField field,
                              const std::string& opt1, bool opt1_asc,
                              const std::string& opt2, bool opt2_asc) {
        std::string item_label = label;
        if (cur == field) {
            item_label += " (" + (asc == opt1_asc ? opt1 : opt2) + ")";
        }
        builder->submenu(item_label, "", [this, cur, asc, field, opt1, opt1_asc, opt2, opt2_asc]() -> std::shared_ptr<PopupMenu> {
            return ActionMenuBuilder::create()
                ->minWidth(170)
                ->itemHeight(34)
                ->radio(opt1, 1, cur == field && asc == opt1_asc, [this, field, opt1_asc](bool) {
                    set_sort(field, opt1_asc);
                })
                ->radio(opt2, 1, cur == field && asc == opt2_asc, [this, field, opt2_asc](bool) {
                    set_sort(field, opt2_asc);
                })
                ->build();
        });
    };

    add_sort_field("Name", SortField::Name, "A → Z", true, "Z → A", false);
    add_sort_field("Kind", SortField::Type, "A → Z", true, "Z → A", false);
    add_sort_field("Size", SortField::Size, "Large → Small", false, "Small → Large", true);
    add_sort_field("Modified", SortField::Modified, "Latest → Oldest", false, "Oldest → Latest", true);
    return builder->build();
}

void ExplorerView::show_empty_context_menu(const fs::path& dir, int lx, int ly) {
    if (!m_window) return;

    std::error_code ec;
    bool has_dir = !dir.empty() && fs::exists(dir, ec) && fs::is_directory(dir, ec);

    auto builder = ActionMenuBuilder::create()
        ->minWidth(210)
        ->maxVisibleItems(14)
        ->itemHeight(34);

    if (has_dir) {
        builder->item("New Folder...", "folder-new", [this, dir]() {
            create_new_folder_in(dir);
        })
        ->submenu("New File", "document-new", [this, dir]() -> std::shared_ptr<PopupMenu> {
            auto nb = ActionMenuBuilder::create()
                ->minWidth(210)
                ->maxVisibleItems(10)
                ->itemHeight(34);
            populate_new_file_items(nb, dir);
            return nb->build();
        });

        if (!m_clipboard.paths.empty()) {
            std::string paste_label = "Paste (" + std::to_string(m_clipboard.paths.size()) + ")";
            builder->item(paste_label, "edit-paste", [this, dir]() {
                action_paste_into(dir);
            });
        }

        builder->separator()
            ->item("Copy Folder Path", "edit-copy", "Ctrl+Shift+C", [dir]() {
                copy_text_to_clipboard(dir.string());
            })
            ->item("Open Terminal Here", "utilities-terminal", [dir]() {
                open_terminal_in(dir);
            });
    }

    builder->separator()
        ->submenu("Sort by", "view-sort-ascending", [this]() -> std::shared_ptr<PopupMenu> {
            return build_sort_menu();
        })
        ->submenu("View", "view-list-icons", [this]() -> std::shared_ptr<PopupMenu> {
            ExplorerViewMode mode = get_view_mode();
            return ActionMenuBuilder::create()
                ->minWidth(210)
                ->maxVisibleItems(10)
                ->itemHeight(34)
                ->section("Layout")
                ->radio("Details", 1, mode == ExplorerViewMode::Details, [this](bool) { set_view_mode(ExplorerViewMode::Details); })
                ->radio("Grid", 1, mode == ExplorerViewMode::Grid, [this](bool) { set_view_mode(ExplorerViewMode::Grid); })
                ->radio("List", 1, mode == ExplorerViewMode::List, [this](bool) { set_view_mode(ExplorerViewMode::List); })
                ->separator()
                ->checkable("Show Hidden Files", m_show_hidden, [this](bool checked) { set_show_hidden(checked); })
                ->checkable("Preview Pane", is_preview_visible(), [this](bool checked) { set_preview_visible(checked); })
                ->build();
        })
        ->separator()
        ->item("Refresh", "view-refresh", "F5", [this]() {
            reload_current_directory();
        })
        ->item("Select All", "edit-select-all", "Ctrl+A", [this]() {
            trigger_select_all();
        });

    if (has_dir) {
        builder->separator()
            ->item("Properties", "dialog-information", [this, dir, lx, ly]() {
                auto dir_item = FilesModel::create_file_item(dir);
                if (dir_item) {
                    show_file_info_popup(dir_item, lx, ly);
                }
            });
    }

    m_context_menu = builder->build();
    m_context_menu->show_at_location(m_window.get(), lx, ly);
}

void ExplorerView::populate_new_file_items(const std::shared_ptr<PopupMenuBuilder>& builder, const fs::path& dir) {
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
        builder->item(label, icon, [this, dir, def_name, content]() {
            show_text_input_dialog("New File", def_name, "Create", [this, dir, content](const std::string& name) {
                if (name.empty() || name.find('/') != std::string::npos) return;
                fs::path target = dir / name;
                std::error_code ec;
                if (fs::exists(target, ec)) return;
                std::ofstream ofs(target);
                if (ofs.is_open()) {
                    if (!content.empty()) ofs << content;
                    ofs.close();
                    reload_current_directory(target.string());
                }
            });
        });
    }
}

void ExplorerView::create_new_folder_in(const fs::path& dir) {
    if (dir.empty()) return;
    show_text_input_dialog("New Folder", "New Folder", "Create", [this, dir](const std::string& name) {
        if (name.empty() || name.find('/') != std::string::npos) return;
        fs::path target = dir / name;
        std::error_code ec;
        if (fs::create_directory(target, ec)) {
            reload_current_directory(target.string());
        }
    });
}

void ExplorerView::rename_item(const std::shared_ptr<FileItem>& item) {
    if (!item || item->path.empty()) return;
    start_inline_rename(item);
}

void ExplorerView::show_text_input_dialog(const std::string& title, const std::string& initial_value,
                                        const std::string& confirm_label, std::function<void(const std::string&)> on_confirm) {
    auto config = Config::get();
    if (!m_window || !config) return;

    if (m_dialog_popup && m_dialog_popup->is_showing()) {
        m_dialog_popup->dismiss();
        m_dialog_popup = nullptr;
    }

    int card_rad = get_card_radius(config);
    int btn_rad = get_dialog_btn_radius(config);

    auto container = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(18, 16)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.35f))
        ->cornerRadius(card_rad)
        ->build();

    auto title_view = TextViewBuilder::create()
        ->text(title)
        ->bold(true)
        ->textSize(static_cast<int>(config->metrics.font_size * 1.05f))
        ->textColor(config->colors.on_surface)
        ->build();
    container->add_view(title_view);

    auto input = EditTextBuilder::create()
        ->text(initial_value)
        ->multiline(false)
        ->padding(10, 8)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.45f))
        ->textColor(config->colors.on_surface)
        ->build();
    container->add_view(input, LayoutParams(300, WRAP_CONTENT));

    auto btn_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->gravity(Gravity::End | Gravity::CenterVertical)
        ->build();

    auto cancel_btn = ButtonBuilder::create()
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

    auto ok_btn = ButtonBuilder::create()
        ->text(confirm_label)
        ->padding(14, 6)
        ->cornerRadius(btn_rad)
        ->onClick([this, input, on_confirm = std::move(on_confirm)]() {
            std::string val = input->get_text();
            auto cb = on_confirm;
            if (m_dialog_popup) {
                m_dialog_popup->dismiss();
                m_dialog_popup = nullptr;
            }
            if (cb) cb(val);
        })
        ->build();
    ok_btn->set_background_color(config->colors.primary);
    ok_btn->set_text_color(config->colors.on_primary);

    btn_row->add_view(cancel_btn, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    btn_row->add_view(ok_btn, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    container->add_view(btn_row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_dialog_popup = PopupWindowBuilder::create()
        ->content(container)
        ->width(340)
        ->elevation(6)
        ->cornerRadius(card_rad)
        ->dismissOnOutsideClick(true)
        ->dismissOnEscape(true)
        ->onDismiss([this]() {
            m_dialog_popup = nullptr;
        })
        ->build();

    int px = std::max(16, (m_window->get_width() - 340) / 2);
    int py = std::max(16, (m_window->get_height() - 150) / 2);
    m_dialog_popup->show_at_location(m_window.get(), px, py);
    input->set_focused(true);
}

void ExplorerView::show_confirm_dialog(const std::string& title, const std::string& message,
                                     const std::string& confirm_label, bool destructive, std::function<void()> on_confirm) {
    auto config = Config::get();
    if (!m_window || !config) return;

    if (m_dialog_popup && m_dialog_popup->is_showing()) {
        m_dialog_popup->dismiss();
        m_dialog_popup = nullptr;
    }

    int card_rad = get_card_radius(config);
    int btn_rad = get_dialog_btn_radius(config);

    auto container = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(18, 16)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.35f))
        ->cornerRadius(card_rad)
        ->build();

    auto title_view = TextViewBuilder::create()
        ->text(title)
        ->bold(true)
        ->textSize(static_cast<int>(config->metrics.font_size * 1.05f))
        ->textColor(destructive ? config->colors.primary : config->colors.on_surface)
        ->build();
    container->add_view(title_view);

    auto msg_view = TextViewBuilder::create()
        ->text(message)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    container->add_view(msg_view, LayoutParams(310, WRAP_CONTENT));

    auto btn_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->gravity(Gravity::End | Gravity::CenterVertical)
        ->build();

    auto cancel_btn = ButtonBuilder::create()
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

    auto ok_btn = ButtonBuilder::create()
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

    btn_row->add_view(cancel_btn, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    btn_row->add_view(ok_btn, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    container->add_view(btn_row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_dialog_popup = PopupWindowBuilder::create()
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

void ExplorerView::action_copy_items(const std::vector<std::shared_ptr<FileItem>>& items, bool is_cut) {
    m_clipboard.paths.clear();
    m_clipboard.is_cut = is_cut;

    std::string uri_list;
    for (const auto& item : items) {
        if (!item || item->path.empty()) continue;
        m_clipboard.paths.push_back(item->path);
        uri_list += "file://" + url_encode_path(item->path.string()) + "\r\n";
    }

    if (!uri_list.empty()) {
        copy_text_to_clipboard(uri_list, "text/uri-list");
    }
    notify_selection_changed();
}

void ExplorerView::action_paste_into(const fs::path& target_dir) {
    if (m_clipboard.paths.empty() || target_dir.empty()) return;

    std::error_code ec;
    if (!fs::exists(target_dir, ec) || !fs::is_directory(target_dir, ec)) return;

    std::string last_pasted;
    for (const auto& src : m_clipboard.paths) {
        if (!fs::exists(src, ec) && !fs::is_symlink(src, ec)) continue;
        if (fs::is_directory(src, ec) && is_subpath_of(target_dir, src)) continue;

        fs::path dst = make_unique_path(target_dir, src.filename().string(), m_clipboard.is_cut ? "" : "copy");
        if (m_clipboard.is_cut) {
            fs::rename(src, dst, ec);
            if (ec) {
                ec.clear();
                fs::copy(src, dst, fs::copy_options::recursive | fs::copy_options::copy_symlinks, ec);
                if (!ec) {
                    fs::remove_all(src, ec);
                }
            }
        } else {
            fs::copy(src, dst, fs::copy_options::recursive | fs::copy_options::copy_symlinks, ec);
        }

        if (!ec) {
            last_pasted = dst.string();
        }
    }

    if (m_clipboard.is_cut) {
        m_clipboard.paths.clear();
        m_clipboard.is_cut = false;
        notify_selection_changed();
    }

    reload_current_directory(last_pasted);
}

void ExplorerView::action_trash_items(const std::vector<std::shared_ptr<FileItem>>& items) {
    fs::path trash_root = get_trash_dir();
    if (trash_root.empty()) return;

    fs::path files_dir = trash_root / "files";
    fs::path info_dir = trash_root / "info";
    std::error_code ec;
    fs::create_directories(files_dir, ec);
    fs::create_directories(info_dir, ec);
    if (ec) return;

    std::string ts = current_iso_timestamp();
    for (const auto& item : items) {
        if (!item || item->path.empty()) continue;
        fs::path dst = make_unique_path(files_dir, item->path.filename().string());
        fs::path info_file = info_dir / (dst.filename().string() + ".trashinfo");

        {
            std::ofstream ofs(info_file);
            if (ofs.is_open()) {
                ofs << "[Trash Info]\n"
                    << "Path=" << url_encode_path(item->path.string()) << "\n"
                    << "DeletionDate=" << ts << "\n";
            }
        }

        fs::rename(item->path, dst, ec);
        if (ec) {
            ec.clear();
            fs::copy(item->path, dst, fs::copy_options::recursive | fs::copy_options::copy_symlinks, ec);
            if (!ec) {
                fs::remove_all(item->path, ec);
            }
            if (ec) {
                fs::remove(info_file, ec);
            }
        }
    }

    reload_current_directory();
}

void ExplorerView::action_delete_items(const std::vector<std::shared_ptr<FileItem>>& items) {
    std::error_code ec;
    for (const auto& item : items) {
        if (!item || item->path.empty()) continue;
        fs::remove_all(item->path, ec);
    }
    reload_current_directory();
}

static void notify_desktop_action(const std::string& title, const std::string& icon,
                                size_t count, const std::string& single_name,
                                const std::string& single_verb, const std::string& multi_verb) {
    if (count == 0) return;
    std::string body = (count == 1)
        ? (single_verb + " \"" + single_name + "\"")
        : (std::to_string(count) + " " + multi_verb);
    FileOpener::spawn_detached({"notify-send", "-a", "Files", "-i", icon, title, body});
}

void ExplorerView::action_add_to_desktop(const std::vector<std::shared_ptr<FileItem>>& items) {
    if (items.empty()) return;
    fs::path desktop = get_desktop_dir();
    if (desktop.empty()) return;

    std::error_code ec;
    fs::create_directories(desktop, ec);
    if (ec) return;

    fs::path desktop_canon = fs::weakly_canonical(desktop, ec);
    size_t created_count = 0;
    std::string last_name;
    for (const auto& item : items) {
        if (!item || item->path.empty()) continue;
        std::error_code item_ec;
        fs::path item_canon = fs::weakly_canonical(item->path, item_ec);
        fs::path parent_canon = fs::weakly_canonical(item->path.parent_path(), item_ec);
        if (!desktop_canon.empty() && (item_canon == desktop_canon || parent_canon == desktop_canon)) {
            continue;
        }
        fs::path link_path = make_unique_path(desktop, item->path.filename().string(), "shortcut");
        fs::create_symlink(item->path, link_path, item_ec);
        if (!item_ec) {
            ++created_count;
            last_name = item->path.filename().string();
        }
    }

    if (created_count > 0) {
        notify_desktop_action("Shortcut Created on Desktop", "emblem-symbolic-link",
                              created_count, last_name, "Created shortcut for", "shortcuts created on Desktop");
        if (!m_current_dir.empty() && fs::weakly_canonical(m_current_dir, ec) == desktop_canon) {
            reload_current_directory();
        }
    }
}

void ExplorerView::action_copy_to_desktop(const std::vector<std::shared_ptr<FileItem>>& items) {
    if (items.empty()) return;
    fs::path desktop = get_desktop_dir();
    if (desktop.empty()) return;

    std::error_code ec;
    fs::create_directories(desktop, ec);
    if (ec) return;

    fs::path desktop_canon = fs::weakly_canonical(desktop, ec);
    size_t copied_count = 0;
    std::string last_name;
    for (const auto& item : items) {
        if (!item || item->path.empty()) continue;
        std::error_code item_ec;
        if (!fs::exists(item->path, item_ec) && !fs::is_symlink(item->path, item_ec)) continue;
        if (item->is_dir && is_subpath_of(desktop, item->path)) continue;

        fs::path dst = make_unique_path(desktop, item->path.filename().string(), "copy");
        fs::copy(item->path, dst, fs::copy_options::recursive | fs::copy_options::copy_symlinks, item_ec);
        if (!item_ec) {
            ++copied_count;
            last_name = item->path.filename().string();
        }
    }

    if (copied_count > 0) {
        notify_desktop_action("Copied to Desktop", "user-desktop",
                              copied_count, last_name, "Copied", "items copied to Desktop");
        if (!m_current_dir.empty() && fs::weakly_canonical(m_current_dir, ec) == desktop_canon) {
            reload_current_directory();
        }
    }
}

void ExplorerView::action_move_to_desktop(const std::vector<std::shared_ptr<FileItem>>& items) {
    if (items.empty()) return;
    fs::path desktop = get_desktop_dir();
    if (desktop.empty()) return;

    std::error_code ec;
    fs::create_directories(desktop, ec);
    if (ec) return;

    fs::path desktop_canon = fs::weakly_canonical(desktop, ec);
    size_t moved_count = 0;
    std::string last_name;
    for (const auto& item : items) {
        if (!item || item->path.empty()) continue;
        std::error_code item_ec;
        if (!fs::exists(item->path, item_ec) && !fs::is_symlink(item->path, item_ec)) continue;
        fs::path item_canon = fs::weakly_canonical(item->path, item_ec);
        fs::path parent_canon = fs::weakly_canonical(item->path.parent_path(), item_ec);
        if (!desktop_canon.empty() && (item_canon == desktop_canon || parent_canon == desktop_canon)) {
            continue;
        }
        if (item->is_dir && is_subpath_of(desktop, item->path)) continue;

        fs::path dst = make_unique_path(desktop, item->path.filename().string());
        fs::rename(item->path, dst, item_ec);
        if (item_ec) {
            item_ec.clear();
            fs::copy(item->path, dst, fs::copy_options::recursive | fs::copy_options::copy_symlinks, item_ec);
            if (!item_ec) {
                fs::remove_all(item->path, item_ec);
            }
        }
        if (!item_ec) {
            ++moved_count;
            last_name = item->path.filename().string();
        }
    }

    if (moved_count > 0) {
        notify_desktop_action("Moved to Desktop", "edit-cut",
                              moved_count, last_name, "Moved", "items moved to Desktop");
        reload_current_directory();
    }
}

void ExplorerView::action_set_as_wallpaper(const std::shared_ptr<FileItem>& item) {
    if (!item || item->path.empty()) return;
    FileOpener::spawn_detached({"miqubg", "img", item->path.string()});
}

bool ExplorerView::has_selection() const {
    return !get_selected_or_cursor_items().empty();
}

size_t ExplorerView::get_selection_count() const {
    return get_selected_or_cursor_items().size();
}

bool ExplorerView::can_create_in_current_dir() const {
    if (m_current_dir.empty()) return false;
    std::error_code ec;
    return fs::exists(m_current_dir, ec) && fs::is_directory(m_current_dir, ec);
}

void ExplorerView::create_new_folder() {
    if (can_create_in_current_dir()) {
        create_new_folder_in(m_current_dir);
    }
}

void ExplorerView::show_new_menu_dropdown(const std::shared_ptr<View>& anchor) {
    if (!anchor || !can_create_in_current_dir()) return;

    auto builder = ActionMenuBuilder::create()
        ->minWidth(210)
        ->maxVisibleItems(12)
        ->itemHeight(34)
        ->item("New Folder...", "folder-new", "Ctrl+Shift+N", [this]() {
            create_new_folder();
        })
        ->separator()
        ->section("New File");
    populate_new_file_items(builder, m_current_dir);

    m_context_menu = builder->build();
    m_context_menu->show_as_dropdown(anchor, PopupGravity::BottomStart, 0, 4);
}

void ExplorerView::trigger_cut() {
    auto items = get_selected_or_cursor_items();
    if (!items.empty()) action_copy_items(items, true);
}

void ExplorerView::trigger_copy() {
    auto items = get_selected_or_cursor_items();
    if (!items.empty()) action_copy_items(items, false);
}

void ExplorerView::trigger_paste() {
    if (can_paste()) action_paste_into(m_current_dir);
}

void ExplorerView::trigger_rename() {
    auto items = get_selected_or_cursor_items();
    if (items.size() == 1) rename_item(items.front());
}

void ExplorerView::trigger_trash() {
    auto items = get_selected_or_cursor_items();
    if (!items.empty()) action_trash_items(items);
}

void ExplorerView::trigger_select_all() {
    if (!m_selection_model || m_displayed_items.empty()) return;
    m_selection_model->select_all(m_displayed_items.size());
    update_status_bar();
    schedule_preview_rebuild();
    request_redraw();
}

void ExplorerView::show_properties_for_current() {
    auto items = get_selected_or_cursor_items();
    if (items.size() == 1) {
        show_file_info_popup(items.front());
    } else if (!m_current_dir.empty()) {
        auto dir_item = FilesModel::create_file_item(m_current_dir);
        if (dir_item) show_file_info_popup(dir_item);
    }
}

bool ExplorerView::can_open_selection() const {
    return get_selected_or_cursor_items().size() == 1;
}

bool ExplorerView::can_open_with_selection() const {
    auto items = get_selected_or_cursor_items();
    return items.size() == 1 && !items.front()->is_dir;
}

bool ExplorerView::can_run_python_selection() const {
    auto items = get_selected_or_cursor_items();
    return items.size() == 1 && !items.front()->is_dir && to_lower_ext(items.front()->path) == ".py";
}

bool ExplorerView::can_set_wallpaper_selection() const {
    auto items = get_selected_or_cursor_items();
    return items.size() == 1 && !items.front()->is_dir && items.front()->category == FileCategory::Image;
}

bool ExplorerView::can_send_to_selection() const {
    return !get_selected_or_cursor_items().empty();
}

void ExplorerView::trigger_open(const std::shared_ptr<View>& anchor) {
    auto items = get_selected_or_cursor_items();
    if (items.size() != 1) return;
    const auto& item = items.front();
    if (item->is_dir) {
        navigate_to_dir(item->path, true);
        return;
    }
    if (item->path.empty()) return;
    if (FileOpener::is_executable_file(item->path) || !FileOpener::launch_default(item->path)) {
        trigger_open_with(anchor);
    }
}

void ExplorerView::trigger_open_with(const std::shared_ptr<View>& anchor) {
    auto items = get_selected_or_cursor_items();
    if (items.size() != 1 || items.front()->is_dir || items.front()->path.empty()) return;
    m_open_with_menu = FileOpener::build_open_with_menu(items.front()->path);
    if (!m_open_with_menu) return;
    if (anchor) {
        m_open_with_menu->show_as_dropdown(anchor, PopupGravity::BottomStart, 0, 4);
    } else if (m_window) {
        m_open_with_menu->show_at_location(m_window.get(), 40, 80);
    }
}

void ExplorerView::trigger_run_python() {
    auto items = get_selected_or_cursor_items();
    if (items.size() != 1 || items.front()->is_dir || items.front()->path.empty()) return;
    const auto& path = items.front()->path;
    if (to_lower_ext(path) != ".py") return;
    std::string quoted = "'";
    for (char c : path.string()) {
        if (c == '\'') quoted += "'\\''";
        else quoted += c;
    }
    quoted += "'";
    run_in_terminal(path.parent_path(), "python3 " + quoted);
}

void ExplorerView::trigger_set_wallpaper() {
    auto items = get_selected_or_cursor_items();
    if (items.size() == 1 && !items.front()->is_dir && items.front()->category == FileCategory::Image) {
        action_set_as_wallpaper(items.front());
    }
}

void ExplorerView::trigger_send_to(const std::shared_ptr<View>& anchor) {
    auto items = get_selected_or_cursor_items();
    if (items.empty()) return;
    m_send_to_menu = build_send_to_menu(items);
    if (!m_send_to_menu) return;
    if (anchor) {
        m_send_to_menu->show_as_dropdown(anchor, PopupGravity::BottomStart, 0, 4);
    } else if (m_window) {
        m_send_to_menu->show_at_location(m_window.get(), 40, 80);
    }
}

void ExplorerView::trigger_copy_path() {
    auto items = get_selected_or_cursor_items();
    if (!items.empty()) {
        std::string joined;
        for (size_t i = 0; i < items.size(); ++i) {
            if (i > 0) joined += '\n';
            joined += items[i]->path.string();
        }
        copy_text_to_clipboard(joined);
    } else if (!m_current_dir.empty()) {
        copy_text_to_clipboard(m_current_dir.string());
    }
}

void ExplorerView::trigger_open_terminal() {
    auto items = get_selected_or_cursor_items();
    if (items.size() == 1) {
        fs::path target = items.front()->is_dir ? items.front()->path : items.front()->path.parent_path();
        if (!target.empty()) open_terminal_in(target);
    } else if (!m_current_dir.empty()) {
        open_terminal_in(m_current_dir);
    }
}

void ExplorerView::confirm_delete_items(const std::vector<std::shared_ptr<FileItem>>& items) {
    if (items.empty()) return;

    bool all_symlinks = true;
    for (const auto& it : items) {
        if (!it || !it->is_symlink) {
            all_symlinks = false;
            break;
        }
    }

    std::string title;
    std::string msg;
    std::string btn;
    if (items.size() == 1) {
        const auto& it = items.front();
        if (all_symlinks) {
            title = "Remove Shortcut?";
            msg = "Remove shortcut \"" + it->title + "\"? The original target will not be deleted.";
            btn = "Remove";
        } else {
            title = "Delete Permanently?";
            msg = "Permanently delete \"" + it->title + "\"? This cannot be undone.";
            btn = "Delete";
        }
    } else if (all_symlinks) {
        title = "Remove Shortcuts?";
        msg = "Remove " + std::to_string(items.size()) + " selected shortcuts? Their original targets will not be deleted.";
        btn = "Remove";
    } else {
        title = "Delete Permanently?";
        msg = "Permanently delete " + std::to_string(items.size()) + " selected items? This cannot be undone.";
        btn = "Delete";
    }

    show_confirm_dialog(title, msg, btn, true, [this, items]() {
        action_delete_items(items);
    });
}

void ExplorerView::trigger_delete_permanently() {
    confirm_delete_items(get_selected_or_cursor_items());
}

} // namespace miqu
