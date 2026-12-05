#include "context_menu_helpers.hpp"

namespace fs = std::filesystem;

namespace miqu {

void ExplorerView::create_new_folder_in(const fs::path& dir) {
    if (dir.empty()) return;
    fs::path target = make_unique_path(dir, "New Folder");
    std::error_code ec;
    if (fs::create_directory(target, ec)) {
        if (dir == m_current_dir) {
            m_pending_rename_path = target.string();
            reload_current_directory(target.string());
        }
    }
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
