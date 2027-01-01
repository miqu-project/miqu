#include "context_menu_helpers.hpp"

namespace fs = std::filesystem;

namespace miqu {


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
    if (text.empty()) return;
    if (auto* engine = AppEngine::instance()) {
        engine->set_clipboard(text, mime_type);
    }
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

    if (m_devices_list) {
        m_devices_list->set_on_item_context_click_listener([this](size_t idx, std::shared_ptr<View>, int lx, int ly) {
            if (idx >= m_devices.size()) return;
            const PlaceEntry place = m_devices[idx];
            if (!place.is_volume || (place.object_path.empty() && place.device_path.empty())) return;

            auto builder = ActionMenuBuilder::create()
                ->minWidth(200)
                ->itemHeight(34);
            if (!place.is_mounted) {
                builder->item("Mount", "drive-removable-media", [this, place]() {
                    mount_place(place, true);
                });
            } else {
                builder->item("Open", "folder-open", [this, place]() {
                    if (!place.path.empty()) navigate_to_dir(place.path, true);
                });
                builder->item("Unmount", "media-eject", [this, place]() {
                    unmount_place(place, false);
                });
                if (place.is_removable && !place.drive_object_path.empty()) {
                    builder->item("Safely Remove", "media-eject", [this, place]() {
                        unmount_place(place, true);
                    });
                }
            }
            m_context_menu = builder->build();
            if (m_context_menu) {
                m_context_menu->show_at_location(m_window.get(), lx, ly);
            }
        });
    }
}

void ExplorerView::reload_current_directory(const std::string& select_path) {
    refresh_places();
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

std::shared_ptr<PopupMenu> ExplorerView::build_extract_menu(const fs::path& archive_path) {
    auto sb = ActionMenuBuilder::create()
        ->minWidth(190)
        ->itemHeight(34)
        ->item("Extract Here", "package-x-generic", [this, archive_path]() {
            action_extract_here(archive_path);
        })
        ->item("Extract To...", "folder-open", [this, archive_path]() {
            action_extract_to(archive_path);
        });
    return sb->build();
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
            });

        if (!m_picker.enabled) {
            builder->item("Copy Paths", "edit-copy", [selected]() {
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
        }

        auto menu = builder->build();
        menu->add_separator();
        menu->add_item("Move to Trash (" + count_str + ")", "user-trash", [this, selected]() {
            action_trash_items(selected);
        });
        if (!m_picker.enabled) {
            menu->add_destructive_item("Delete Permanently (" + count_str + ")", "edit-delete", [this, selected]() {
                confirm_delete_items(selected);
            });
        }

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
    } else if (m_picker.enabled) {
        builder->item("Select", "document-open", [this, item]() {
            if (m_picker.on_activate && !item->path.empty()) {
                m_picker.on_activate({item->path});
            }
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

    if (!m_picker.enabled && item->is_symlink && !item->symlink_target.empty()) {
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

    if (!m_picker.enabled && !item->is_dir && to_lower_ext(item->path) == ".py") {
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

    if (!m_picker.enabled && !item->is_dir && item->category == FileCategory::Image) {
        builder->item("Set as Wallpaper", "preferences-desktop-wallpaper", [this, item]() {
            action_set_as_wallpaper(item);
        });
    }

    if (!m_picker.enabled && !item->is_dir && item->category == FileCategory::Archive && !item->path.empty()) {
        builder->submenu("Extract", "package-x-generic", [this, path = item->path]() -> std::shared_ptr<PopupMenu> {
            return build_extract_menu(path);
        });
    }

    builder->separator()
        ->item("Cut", "edit-cut", [this, single_vec]() {
            action_copy_items(single_vec, true);
        })
        ->item("Copy", "edit-copy", [this, single_vec]() {
            action_copy_items(single_vec, false);
        });

    if (!m_picker.enabled) {
        builder->item("Copy as Path", "edit-copy", [item]() {
            copy_text_to_clipboard(item->path.string());
        });
    }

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

    if (!m_picker.enabled) {
        builder->separator()
            ->item("Open Terminal Here", "utilities-terminal", [item]() {
                fs::path target_dir = item->is_dir ? item->path : item->path.parent_path();
                open_terminal_in(target_dir);
            })
            ->submenu("Send To", "document-send", [this, single_vec]() -> std::shared_ptr<PopupMenu> {
                return build_send_to_menu(single_vec);
            });
    }

    auto menu = builder->build();

    menu->add_separator();
    menu->add_item("Move to Trash", "user-trash", [this, single_vec]() {
        action_trash_items(single_vec);
    });
    if (!m_picker.enabled) {
        menu->add_destructive_item("Delete Permanently", "edit-delete", [this, single_vec]() {
            confirm_delete_items(single_vec);
        });
        menu->add_separator();
        menu->add_item("Properties", "dialog-information", [this, item, lx, ly]() {
            show_file_info_popup(item, lx, ly);
        });
    }

    m_context_menu = menu;
    m_context_menu->show_at_location(m_window.get(), lx, ly);
}

std::shared_ptr<PopupMenu> ExplorerView::build_sort_menu() {
    SortField cur = get_sort_field();
    bool asc = is_sort_ascending();
    bool folders_first = is_folders_first();

    return ActionMenuBuilder::create()
        ->minWidth(200)
        ->maxVisibleItems(10)
        ->itemHeight(34)
        ->checkable("Name", cur == SortField::Name, [this](bool checked) {
            if (checked) set_sort(SortField::Name, is_sort_ascending());
        }, 1)
        ->checkable("Kind", cur == SortField::Type, [this](bool checked) {
            if (checked) set_sort(SortField::Type, is_sort_ascending());
        }, 1)
        ->checkable("Size", cur == SortField::Size, [this](bool checked) {
            if (checked) set_sort(SortField::Size, is_sort_ascending());
        }, 1)
        ->checkable("Modified", cur == SortField::Modified, [this](bool checked) {
            if (checked) set_sort(SortField::Modified, is_sort_ascending());
        }, 1)
        ->separator()
        ->checkable("Ascending", asc, [this](bool checked) {
            if (checked) set_sort_direction(true);
        }, 2)
        ->checkable("Descending", !asc, [this](bool checked) {
            if (checked) set_sort_direction(false);
        }, 2)
        ->separator()
        ->checkable("Folders First", folders_first, [this](bool checked) {
            set_folders_first(checked);
        })
        ->build();
}

std::shared_ptr<PopupMenu> ExplorerView::build_view_menu() {
    ExplorerViewMode mode = get_view_mode();
    return ActionMenuBuilder::create()
        ->minWidth(210)
        ->maxVisibleItems(10)
        ->itemHeight(34)
        ->section("Layout")
        ->radio("Details", 1, mode == ExplorerViewMode::Details, [this](bool) {
            set_view_mode(ExplorerViewMode::Details);
        })
        ->radio("Grid", 1, mode == ExplorerViewMode::Grid, [this](bool) {
            set_view_mode(ExplorerViewMode::Grid);
        })
        ->radio("List", 1, mode == ExplorerViewMode::List, [this](bool) {
            set_view_mode(ExplorerViewMode::List);
        })
        ->separator()
        ->checkable("Show Hidden Files", get_show_hidden(), [this](bool checked) {
            set_show_hidden(checked);
        })
        ->checkable("Preview Pane", is_preview_visible(), [this](bool checked) {
            set_preview_visible(checked);
        })
        ->build();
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

        if (!m_picker.enabled) {
            builder->separator()
                ->item("Copy Folder Path", "edit-copy", "Ctrl+Shift+C", [dir]() {
                    copy_text_to_clipboard(dir.string());
                })
                ->item("Open Terminal Here", "utilities-terminal", [dir]() {
                    open_terminal_in(dir);
                });
        }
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

    if (has_dir && !m_picker.enabled) {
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
            fs::path target = make_unique_path(dir, def_name);
            std::error_code ec;
            if (fs::exists(target, ec) || fs::is_symlink(target, ec)) return;
            std::ofstream ofs(target);
            if (ofs.is_open()) {
                if (!content.empty()) ofs << content;
                ofs.close();
                if (dir == m_current_dir) {
                    m_pending_rename_path = target.string();
                    reload_current_directory(target.string());
                }
            }
        });
    }
}


} // namespace miqu
