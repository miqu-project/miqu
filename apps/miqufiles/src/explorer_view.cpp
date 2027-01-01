#include "explorer_view.hpp"
#include "preview_common.hpp"
#include <miqutoolkit/core/thread_pool.hpp>
#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>
#include <cctype>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <sys/wait.h>
#include <unordered_map>

namespace fs = std::filesystem;

namespace miqu {

constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

static std::string to_lower_copy(const std::string& s) {
    std::string out = s;
    std::transform(out.begin(), out.end(), out.begin(), [](unsigned char c) { return std::tolower(c); });
    return out;
}

ExplorerView::ExplorerView(const std::string& start_path, bool show_hidden)
    : m_show_hidden(show_hidden) {
    set_orientation(Orientation::Horizontal);
    set_background_color(Color::transparent());

    m_selection_model = std::make_shared<SelectionModel>(SelectionMode::Multiple);

    fs::path initial;
    if (!start_path.empty()) {
        std::error_code ec;
        fs::path cand(start_path);
        if (fs::exists(cand, ec) && fs::is_directory(cand, ec)) {
            initial = fs::weakly_canonical(cand, ec);
            if (ec) initial = cand;
        }
    }
    if (initial.empty()) {
        const char* home = std::getenv("HOME");
        initial = home ? fs::path(home) : fs::path("/");
    }

    setup_places();
    setup_ui();
    setup_context_menus();
    navigate_to_dir(initial, false);

    auto alive = m_alive;
    m_udisks2.start_monitor([this, alive]() {
        if (!alive || !alive->load()) return;
        if (auto* eng = AppEngine::instance()) {
            eng->post([this, alive]() {
                if (!alive || !alive->load()) return;
                refresh_places();
            });
        }
    });
}

void ExplorerView::setup_bookmarks() {
    m_bookmarks.clear();
    const char* home_env = std::getenv("HOME");
    fs::path home = home_env ? fs::path(home_env) : fs::path("/");

    auto add_if_exists = [&](const std::string& title, const std::string& icon, const fs::path& p, bool require_exists = true) {
        std::error_code ec;
        if (!require_exists || (fs::exists(p, ec) && fs::is_directory(p, ec))) {
            PlaceEntry pe;
            pe.title = title;
            pe.icon = icon;
            pe.path = p;
            m_bookmarks.push_back(std::move(pe));
        }
    };

    add_if_exists("Home", "user-home", home);
    add_if_exists("Desktop", "user-desktop", home / "Desktop");
    add_if_exists("Documents", "folder-documents", home / "Documents");
    add_if_exists("Downloads", "folder-download", home / "Downloads");
    add_if_exists("Pictures", "folder-pictures", home / "Pictures");
    add_if_exists("Music", "folder-music", home / "Music");
    add_if_exists("Videos", "folder-videos", home / "Videos");
    add_if_exists("Trash", "user-trash", home / ".local/share/Trash/files");
    add_if_exists("File System", "drive-harddisk", fs::path("/"));
}

void ExplorerView::setup_devices() {
    m_devices.clear();
    std::unordered_set<std::string> seen_mounts;

    for (const auto& vol : Udisks2Client::list_volumes()) {
        PlaceEntry entry;
        entry.title = vol.title;
        entry.icon = vol.icon;
        entry.path = vol.mount_point;
        entry.object_path = vol.object_path;
        entry.drive_object_path = vol.drive_object_path;
        entry.device_path = vol.device_path;
        entry.is_volume = true;
        entry.is_mounted = vol.is_mounted;
        entry.is_removable = vol.is_removable;
        entry.is_optical = vol.is_optical;
        entry.can_power_off = vol.can_power_off;
        if (vol.is_mounted && !vol.mount_point.empty()) {
            seen_mounts.insert(vol.mount_point.string());
        }
        m_devices.push_back(std::move(entry));
    }

    // Fallback: mounted media volumes not managed by UDisks2 (e.g. FUSE/network)
    const char* user_env = std::getenv("USER");
    std::vector<fs::path> media_roots;
    if (user_env) {
        media_roots.push_back(fs::path("/run/media") / user_env);
    }
    media_roots.push_back(fs::path("/media"));
    for (const auto& root : media_roots) {
        std::error_code ec;
        if (fs::exists(root, ec) && fs::is_directory(root, ec)) {
            for (const auto& entry : fs::directory_iterator(root, fs::directory_options::skip_permission_denied, ec)) {
                if (entry.is_directory(ec) && seen_mounts.find(entry.path().string()) == seen_mounts.end()) {
                    PlaceEntry pe;
                    pe.title = entry.path().filename().string();
                    pe.icon = "drive-removable-media";
                    pe.path = entry.path();
                    pe.is_volume = true;
                    pe.is_mounted = true;
                    m_devices.push_back(std::move(pe));
                }
            }
        }
    }
}

void ExplorerView::setup_places() {
    setup_bookmarks();
    setup_devices();
}

void ExplorerView::setup_ui() {
    auto config = Config::get();
    int inner_rad = get_inner_radius(config);

    // 1. Left Places Sidebar (Bookmarks)
    m_sidebar_pillar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(0, 0, 0, 10)
        ->spacing(4)
        ->cornerRadius(inner_rad)
        ->backgroundColor(Color::transparent())
        ->build();

    m_sidebar_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(12, 5, 12, 5)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();

    m_sidebar_header_title = TextViewBuilder::create()
        ->text("Bookmarks")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->verticalAlignment(TextVerticalAlignment::Center)
        ->build();
    m_sidebar_header_title->set_bold(true);

    m_sidebar_header->add_view(m_sidebar_header_title, LayoutParams(0, 28, 1.0f));
    m_sidebar_pillar->add_view(m_sidebar_header, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_sidebar_header_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.20f))
        ->build();
    m_sidebar_header_divider->set_margin(10, 0, 10, 0);
    m_sidebar_pillar->add_view(m_sidebar_header_divider, LayoutParams(MATCH_PARENT, 1));

    m_bookmarks_list = ListViewBuilder::create()
        ->itemHeight(34)
        ->spacing(2)
        ->itemCornerRadius(inner_rad)
        ->scrollbar(false)
        ->selectionMode(SelectionMode::Single)
        ->keyboardNavigation(true)
        ->onItemClick([this](size_t idx, std::shared_ptr<View>) {
            set_active_pillar(ActivePillar::Left);
            if (m_devices_list) m_devices_list->set_selected_index(-1);
            if (idx < m_bookmarks.size() && !m_bookmarks[idx].path.empty()) {
                navigate_to_dir(m_bookmarks[idx].path, true);
            }
        })
        ->build();
    m_bookmarks_list->set_focusable(false);
    m_bookmarks_list->set_margin(10, 0, 10, 4);

    for (const auto& place : m_bookmarks) {
        m_bookmarks_list->add_item(create_sidebar_row(place, config));
    }

    int bookmarks_h = m_bookmarks.empty() ? 0 : static_cast<int>(m_bookmarks.size()) * 36 - 2;
    m_sidebar_pillar->add_view(m_bookmarks_list, LayoutParams(MATCH_PARENT, bookmarks_h));

    // Devices section (below Bookmarks)
    m_devices_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(12, 5, 12, 5)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();

    m_devices_header_title = TextViewBuilder::create()
        ->text("Devices")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->verticalAlignment(TextVerticalAlignment::Center)
        ->build();
    m_devices_header_title->set_bold(true);
    m_devices_header->add_view(m_devices_header_title, LayoutParams(0, 28, 1.0f));

    auto refresh_drives_btn = ImageButtonBuilder::create()
        ->icon("view-refresh")
        ->iconSize(14)
        ->circle(false)
        ->cornerRadius(6)
        ->backgroundColor(Color::transparent())
        ->hoverColor(config->colors.surface_variant.with_alpha(0.55f))
        ->tooltip("Refresh Drives")
        ->onClick([this]() { refresh_places(); })
        ->build();
    refresh_drives_btn->set_focusable(false);
    m_devices_header->add_view(refresh_drives_btn, LayoutParams(24, 24, Gravity::CenterVertical));
    m_sidebar_pillar->add_view(m_devices_header, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_devices_header_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.20f))
        ->build();
    m_devices_header_divider->set_margin(10, 0, 10, 0);
    m_sidebar_pillar->add_view(m_devices_header_divider, LayoutParams(MATCH_PARENT, 1));

    m_devices_empty_label = TextViewBuilder::create()
        ->text("No devices")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.65f))
        ->padding(18, 8, 12, 8)
        ->build();
    m_sidebar_pillar->add_view(m_devices_empty_label, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_devices_list = ListViewBuilder::create()
        ->itemHeight(34)
        ->spacing(2)
        ->itemCornerRadius(inner_rad)
        ->scrollbar(false)
        ->selectionMode(SelectionMode::Single)
        ->keyboardNavigation(true)
        ->onItemClick([this](size_t idx, std::shared_ptr<View>) {
            set_active_pillar(ActivePillar::Left);
            if (m_bookmarks_list) m_bookmarks_list->set_selected_index(-1);
            if (idx < m_devices.size()) {
                const auto& place = m_devices[idx];
                if (place.is_volume && !place.is_mounted) {
                    mount_place(place, true);
                } else if (!place.path.empty()) {
                    navigate_to_dir(place.path, true);
                }
            }
        })
        ->build();
    m_devices_list->set_focusable(false);
    m_devices_list->set_margin(10, 0, 10, 0);

    rebuild_devices_ui(config);
    m_sidebar_pillar->add_view(m_devices_list, LayoutParams(MATCH_PARENT, 0, 1.0f));
    add_view(m_sidebar_pillar, LayoutParams(190, MATCH_PARENT));

    m_sidebar_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Vertical)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    add_view(m_sidebar_divider, LayoutParams(1, MATCH_PARENT));

    // 2. Center Content Area (Sort Header + Grid/List + Status Bar)
    m_content_pillar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(0, 0, 0, 10)
        ->spacing(4)
        ->cornerRadius(inner_rad)
        ->backgroundColor(Color::transparent())
        ->build();

    // Details column header (visible only in Details view)
    m_details_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(12, 5, 12, 5)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->cornerRadius(inner_rad)
        ->build();

    auto make_hdr_col = [&](std::shared_ptr<TextView>& lbl_out, const std::string& title, SortField field,
                            TextAlignment align, int width, float weight) {
        lbl_out = TextViewBuilder::create()
            ->text(title)
            ->caption(true)
            ->bold(true)
            ->textAlignment(align)
            ->verticalAlignment(TextVerticalAlignment::Center)
            ->textColor(config->colors.on_surface_variant)
            ->build();

        auto btn = CardViewBuilder::create()
            ->style(CardStyle::Filled)
            ->backgroundColor(Color::transparent())
            ->elevation(0)
            ->cornerRadius(4)
            ->addView(lbl_out)
            ->build();
        btn->set_focusable(false);
        btn->set_on_click_listener([this, field]() { set_sort(field); });

        LayoutParams lp(width, 28, Gravity::CenterVertical);
        lp.weight = weight;
        m_details_header->add_view(btn, lp);
    };

    make_hdr_col(m_hdr_name_lbl, "Name", SortField::Name, TextAlignment::Left, MATCH_PARENT, 1.0f);
    make_hdr_col(m_hdr_type_lbl, "Kind", SortField::Type, TextAlignment::Left, 110, 0.0f);
    make_hdr_col(m_hdr_size_lbl, "Size", SortField::Size, TextAlignment::Right, 85, 0.0f);
    make_hdr_col(m_hdr_mod_lbl, "Modified", SortField::Modified, TextAlignment::Right, 140, 0.0f);
    const Visibility details_hdr_vis =
        (m_view_mode == ExplorerViewMode::Details) ? Visibility::Visible : Visibility::Gone;
    m_details_header->set_visibility(details_hdr_vis);
    m_content_pillar->add_view(m_details_header, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
    update_details_header();

    m_content_header_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.20f))
        ->build();
    m_content_header_divider->set_margin(10, 0, 10, 0);
    m_content_header_divider->set_visibility(details_hdr_vis);
    m_content_pillar->add_view(m_content_header_divider, LayoutParams(MATCH_PARENT, 1));

    auto on_selection_cb = [this](const std::unordered_set<int>&) {
        update_status_bar();
        schedule_preview_rebuild();
    };
    auto on_cursor_cb = [this](int) {
        update_status_bar();
        schedule_preview_rebuild();
    };
    auto on_item_click_cb = [this](size_t idx, std::shared_ptr<View>) {
        if (m_editing_item && (idx >= m_displayed_items.size() || m_displayed_items[idx] != m_editing_item)) {
            cancel_inline_rename();
        }
        set_active_pillar(ActivePillar::Middle);
        update_status_bar();
        schedule_preview_rebuild();
    };
    auto on_item_dbl_cb = [this](size_t idx, std::shared_ptr<View>) {
        cancel_inline_rename();
        set_active_pillar(ActivePillar::Middle);
        if (idx < m_displayed_items.size()) {
            open_item(m_displayed_items[idx]);
        }
    };

    // Grid View (Primary Explorer Canvas)
    m_grid_view = GridViewBuilder::create()
        ->autoFit(130)
        ->cellHeight(116)
        ->spacing(10, 10)
        ->bottomPadding(96)
        ->clearSelectionOnEmptyClick(true)
        ->selectionModel(m_selection_model)
        ->selectionBorder(true)
        ->onSelectionChanged(on_selection_cb)
        ->onCursorChanged(on_cursor_cb)
        ->onItemClick(on_item_click_cb)
        ->onItemDoubleClick(on_item_dbl_cb)
        ->build();
    m_grid_view->set_visibility(m_view_mode == ExplorerViewMode::Grid ? Visibility::Visible : Visibility::Gone);
    m_grid_view->set_focusable(false);
    m_grid_view->set_padding(12, 10, 12, 0);

    // List / Details View
    m_list_view = ListViewBuilder::create()
        ->itemHeight(m_view_mode == ExplorerViewMode::Details ? 44 : 38)
        ->spacing(3)
        ->itemCornerRadius(inner_rad)
        ->scrollbar(true)
        ->bottomPadding(96)
        ->clearSelectionOnEmptyClick(true)
        ->selectionModel(m_selection_model)
        ->onSelectionChanged(on_selection_cb)
        ->onCursorChanged(on_cursor_cb)
        ->onItemClick(on_item_click_cb)
        ->onItemDoubleClick(on_item_dbl_cb)
        ->build();
    m_list_view->set_visibility(m_view_mode == ExplorerViewMode::Grid ? Visibility::Gone : Visibility::Visible);
    m_list_view->set_focusable(false);
    m_list_view->set_margin(10, 0, 10, 0);
    m_list_view->set_wrap_content_items(m_view_mode == ExplorerViewMode::List);
    m_list_view->set_item_content_width_provider([this](int idx, int max_row_w) -> int {
        if (idx < 0 || static_cast<size_t>(idx) >= m_displayed_items.size()) return max_row_w;
        const auto& item = m_displayed_items[static_cast<size_t>(idx)];
        if (item && item->is_editing) return max_row_w;
        if (!m_list_view) return max_row_w;
        const auto& rows = m_list_view->get_items();
        if (static_cast<size_t>(idx) >= rows.size() || !rows[static_cast<size_t>(idx)]) return max_row_w;
        auto row_layout = std::dynamic_pointer_cast<LinearLayout>(rows[static_cast<size_t>(idx)]);
        if (!row_layout) return max_row_w;
        const size_t child_count = row_layout->get_child_count();
        auto name_child = (child_count >= 2) ? row_layout->get_child_at(1) : nullptr;
        if (!name_child) return max_row_w;

        if (m_view_mode == ExplorerViewMode::List) {
            int w = 10 + 20 + 10 + name_child->measure_size(-1).width;
            if (child_count >= 3) {
                if (auto sub_child = row_layout->get_child_at(2)) {
                    w += 10 + sub_child->measure_size(-1).width;
                }
            }
            return std::min(max_row_w, w + 10);
        }

        // Details mode: only [icon + filename] counts as item drag content;
        // trailing whitespace and Kind/Size/Modified columns allow marquee drag.
        int name_col_max = std::max(0, max_row_w - 411);
        int name_w = std::min(name_col_max, name_child->measure_size(-1).width);
        return std::min(max_row_w, 12 + 22 + 10 + name_w + 8);
    });

    m_content_pillar->add_view(m_grid_view, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
    m_content_pillar->add_view(m_list_view, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    // Bottom Status Bar
    m_status_label = TextViewBuilder::create()
        ->text("0 items")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    auto status_hint = TextViewBuilder::create()
        ->text("Arrow keys to navigate \u2022 Enter to open")
        ->caption(true)
        ->textAlignment(TextAlignment::Right)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.65f))
        ->build();
    m_status_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(6, 2)
        ->gravity(Gravity::CenterVertical)
        ->build();
    m_status_bar->set_margin(10, 0, 10, 0);
    m_status_bar->add_view(m_status_label, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
    m_status_bar->add_view(status_hint, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    m_content_pillar->add_view(m_status_bar, LayoutParams(MATCH_PARENT, 22));

    add_view(m_content_pillar, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    // 3. Right Bare-Metal Preview Pane
    m_preview_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Vertical)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    add_view(m_preview_divider, LayoutParams(1, MATCH_PARENT));

    m_preview_pillar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(0, 0, 0, 10)
        ->spacing(4)
        ->cornerRadius(inner_rad)
        ->backgroundColor(Color::transparent())
        ->build();

    m_preview_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(12, 5, 12, 5)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();

    m_preview_header_title = TextViewBuilder::create()
        ->text("Preview")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->verticalAlignment(TextVerticalAlignment::Center)
        ->build();
    m_preview_header_title->set_bold(true);

    m_preview_header->add_view(m_preview_header_title, LayoutParams(0, 28, 1.0f));
    m_preview_pillar->add_view(m_preview_header, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_preview_header_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.20f))
        ->build();
    m_preview_header_divider->set_margin(10, 0, 10, 0);
    m_preview_pillar->add_view(m_preview_header_divider, LayoutParams(MATCH_PARENT, 1));

    m_preview_content = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(10)
        ->padding(10, 4, 10, 10)
        ->backgroundColor(Color::transparent())
        ->build();

    m_preview_scroll = ScrollViewBuilder::create()
        ->contentView(m_preview_content)
        ->scrollbar(true)
        ->build();
    m_preview_scroll->set_focusable(false);

    m_preview_pillar->add_view(m_preview_scroll, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
    add_view(m_preview_pillar, LayoutParams(280, MATCH_PARENT));

    set_active_pillar(ActivePillar::Middle);
}

std::shared_ptr<View> ExplorerView::create_sidebar_row(const PlaceEntry& place, const std::shared_ptr<Config>& config) {
    auto row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(8, 0)
        ->spacing(8)
        ->gravity(Gravity::CenterVertical)
        ->build();

    float alpha = (place.is_volume && !place.is_mounted) ? 0.55f : 1.0f;
    auto icon = make_themed_icon(place.icon, 18, alpha);
    row->add_view(icon, LayoutParams(18, 18, Gravity::CenterVertical));

    auto label = TextViewBuilder::create()
        ->text(place.title)
        ->textSize(config->metrics.font_size)
        ->textColor((place.is_volume && !place.is_mounted)
                        ? config->colors.on_surface.with_alpha(0.62f)
                        : config->colors.on_surface)
        ->ellipsize(true)
        ->maxLines(1)
        ->build();
    row->add_view(label, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));

    if (place.is_volume && place.is_mounted && !place.device_path.empty()) {
        PlaceEntry place_copy = place;
        auto eject_btn = ImageButtonBuilder::create()
            ->icon("media-eject")
            ->iconSize(13)
            ->circle(false)
            ->cornerRadius(6)
            ->backgroundColor(Color::transparent())
            ->hoverColor(config->colors.surface_variant.with_alpha(0.65f))
            ->tooltip(place.is_removable ? "Eject Drive" : "Unmount")
            ->onClick([this, place_copy]() {
                unmount_place(place_copy, place_copy.is_removable);
            })
            ->build();
        eject_btn->set_focusable(false);
        row->add_view(eject_btn, LayoutParams(22, 22, Gravity::CenterVertical));
    }

    return row;
}

std::shared_ptr<EditText> ExplorerView::create_inline_rename_edit(
        const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config, bool centered) {
    auto weak_self = std::weak_ptr<View>(shared_from_this());
    auto weak_item = std::weak_ptr<FileItem>(item);

    auto edit = EditTextBuilder::create()
        ->text(item->title)
        ->editable(true)
        ->multiline(false)
        ->fontSize(config ? config->metrics.font_size : 11)
        ->textColor(config ? config->colors.on_surface : Color(0.92f, 0.92f, 0.95f))
        ->backgroundColor(config ? config->colors.surface_variant.with_alpha(0.85f) : Color(0.2f, 0.2f, 0.24f))
        ->padding(6, 2)
        ->focused(true)
        ->onSubmit([this, weak_self, weak_item](const std::string& val) {
            if (auto* eng = AppEngine::instance()) {
                eng->post([this, weak_self, weak_item, val]() {
                    if (weak_self.expired()) return;
                    auto it = weak_item.lock();
                    if (!it || it != m_editing_item) return;
                    commit_inline_rename(it, val);
                });
            }
        })
        ->onFocusChanged([this, weak_self, weak_item](bool focused) {
            if (focused) return;
            if (auto* eng = AppEngine::instance()) {
                eng->post([this, weak_self, weak_item]() {
                    if (weak_self.expired()) return;
                    auto it = weak_item.lock();
                    if (!it || it != m_editing_item) return;
                    cancel_inline_rename();
                });
            }
        })
        ->build();

    (void)centered;
    if (m_window) {
        edit->set_window(m_window.get());
    }
    m_inline_edit = edit;
    return edit;
}

void ExplorerView::refresh_item_view(const std::shared_ptr<FileItem>& item) {
    if (!item) return;
    if (m_view_mode == ExplorerViewMode::Grid) {
        auto config = Config::get();
        for (size_t i = 0; i < m_displayed_items.size() && i < m_grid_tiles.size(); ++i) {
            if (m_displayed_items[i] == item) {
                m_grid_tiles[i] = create_grid_tile(i, item, config);
                if (m_grid_view) m_grid_view->request_redraw();
                break;
            }
        }
    } else {
        rebuild_active_items();
    }
}

void ExplorerView::start_inline_rename(const std::shared_ptr<FileItem>& item) {
    if (!item || item->path.empty()) return;
    if (m_editing_item == item && item->is_editing) {
        if (m_inline_edit && m_window) {
            m_inline_edit->set_window(m_window.get());
            m_inline_edit->set_focused(true);
        }
        return;
    }
    cancel_inline_rename();
    m_editing_item = item;
    item->is_editing = true;
    refresh_item_view(item);
}

void ExplorerView::cancel_inline_rename() {
    auto item = std::move(m_editing_item);
    auto edit = std::move(m_inline_edit);
    if (edit) {
        edit->clear_focus();
    }
    if (item) {
        item->is_editing = false;
        refresh_item_view(item);
    }
}

void ExplorerView::commit_inline_rename(const std::shared_ptr<FileItem>& item, const std::string& raw_name) {
    if (!item || item != m_editing_item) return;

    std::string new_name = raw_name;
    size_t first = new_name.find_first_not_of(" \t\r\n");
    size_t last = new_name.find_last_not_of(" \t\r\n");
    if (first != std::string::npos) {
        new_name = new_name.substr(first, last - first + 1);
    } else {
        new_name.clear();
    }

    auto edit = std::move(m_inline_edit);
    m_editing_item.reset();
    item->is_editing = false;
    if (edit) {
        edit->clear_focus();
    }

    if (new_name.empty() || new_name == item->title || new_name == "." || new_name == ".." ||
        new_name.find('/') != std::string::npos) {
        refresh_item_view(item);
        return;
    }

    fs::path dst = item->path.parent_path() / new_name;
    std::error_code ec;
    if (fs::exists(dst, ec)) {
        refresh_item_view(item);
        return;
    }

    fs::rename(item->path, dst, ec);
    if (!ec) {
        reload_current_directory(dst.string());
    } else {
        refresh_item_view(item);
    }
}

static std::shared_ptr<View> wrap_with_symlink_badge(
        const std::shared_ptr<View>& base_icon,
        const std::shared_ptr<FileItem>& item,
        int icon_size,
        const std::shared_ptr<Config>& /*config*/) {
    if (!item || !item->is_symlink) return base_icon;

    std::error_code ec;
    bool broken = !fs::exists(item->path, ec);
    int badge_size = std::max(10, icon_size / 3);

    auto badge_icon = ImageViewBuilder::create()
        ->imageResource(broken ? "emblem-unreadable" : "emblem-symbolic-link")
        ->targetSize(badge_size)
        ->build();

    auto lp = LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
    lp.gravity = Gravity::Bottom | Gravity::Right;

    return FrameLayoutBuilder::create()
        ->addView(base_icon)
        ->addView(badge_icon, lp)
        ->build();
}

std::shared_ptr<View> ExplorerView::create_grid_tile(size_t /*idx*/, const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config) {
    std::error_code ec;
    bool is_img = (!item->is_dir && item->category == FileCategory::Image && fs::exists(item->path, ec));
    if (is_img && !item->is_editing && !item->is_symlink) {
        return GridItemViewBuilder::create()
            ->title(item->title)
            ->iconSource(item->path.string())
            ->isImage(true)
            ->qualityMode(ImageQuality::ThumbnailFast)
            ->cornerRadius(get_inner_radius(config))
            ->padding(8, 8)
            ->build();
    }

    auto tile = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->gravity(Gravity::Center)
        ->padding(8, 8)
        ->spacing(8)
        ->build();

    if (is_img) {
        auto thumb = ImageViewBuilder::create()
            ->imageResource(item->path.string())
            ->fitMode(FitMode::Contain)
            ->qualityMode(ImageQuality::ThumbnailFast)
            ->cornerRadius(get_inner_radius(config))
            ->build();
        tile->add_view(wrap_with_symlink_badge(thumb, item, 48, config), LayoutParams(48, 48, Gravity::CenterHorizontal));
    } else {
        std::string icon_name = item->icon.empty() ? "text-x-generic" : item->icon;
        auto icon = wrap_with_symlink_badge(make_themed_icon(icon_name, 48), item, 48, config);
        tile->add_view(icon, LayoutParams(48, 48, Gravity::CenterHorizontal));
    }

    if (item->is_editing) {
        auto edit = create_inline_rename_edit(item, config, true);
        tile->add_view(edit, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity::CenterHorizontal));
    } else {
        auto title = TextViewBuilder::create()
            ->text(item->title)
            ->textSize(config ? config->metrics.font_size : 11)
            ->textColor(config ? config->colors.on_surface : Color(0.92f, 0.92f, 0.95f))
            ->center(true)
            ->ellipsize(true)
            ->maxLines(2)
            ->build();
        tile->add_view(title, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity::CenterHorizontal));
    }

    return tile;
}

std::shared_ptr<View> ExplorerView::create_list_row(const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config) {
    auto row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(10, 0)
        ->spacing(10)
        ->gravity(Gravity::CenterVertical)
        ->build();

    auto icon = wrap_with_symlink_badge(make_themed_icon(item->icon, 20), item, 20, config);
    row->add_view(icon, LayoutParams(20, 20, Gravity::CenterVertical));

    if (item->is_editing) {
        auto edit = create_inline_rename_edit(item, config, false);
        row->add_view(edit, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
    } else if (m_global_search_active && !item->match_parent_rel.empty()) {
        auto title_col = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->spacing(8)
            ->gravity(Gravity::CenterVertical)
            ->build();
        auto title = TextViewBuilder::create()
            ->text(item->title)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->ellipsize(true)
            ->maxLines(1)
            ->build();
        auto loc = TextViewBuilder::create()
            ->text(item->match_parent_rel)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.65f))
            ->ellipsize(true)
            ->maxLines(1)
            ->build();
        title_col->add_view(title, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));
        title_col->add_view(loc, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
        row->add_view(title_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
    } else {
        auto title = TextViewBuilder::create()
            ->text(item->title)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->ellipsize(true)
            ->maxLines(1)
            ->build();
        row->add_view(title, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
    }

    if (!item->subtitle.empty()) {
        auto sub = TextViewBuilder::create()
            ->text(item->subtitle)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.75f))
            ->build();
        row->add_view(sub, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));
    }

    return row;
}

std::shared_ptr<View> ExplorerView::create_details_row(const std::shared_ptr<FileItem>& item, const std::shared_ptr<Config>& config) {
    auto row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 0)
        ->spacing(10)
        ->gravity(Gravity::CenterVertical)
        ->build();

    auto icon = wrap_with_symlink_badge(make_themed_icon(item->icon, 22), item, 22, config);
    row->add_view(icon, LayoutParams(22, 22, Gravity::CenterVertical));

    if (item->is_editing) {
        auto edit = create_inline_rename_edit(item, config, false);
        row->add_view(edit, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
    } else if (m_global_search_active && !item->match_parent_rel.empty()) {
        auto name_col = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->spacing(8)
            ->gravity(Gravity::CenterVertical)
            ->build();
        auto name_lbl = TextViewBuilder::create()
            ->text(item->title)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->ellipsize(true)
            ->maxLines(1)
            ->build();
        auto loc_lbl = TextViewBuilder::create()
            ->text(item->match_parent_rel)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.65f))
            ->ellipsize(true)
            ->maxLines(1)
            ->build();
        name_col->add_view(name_lbl, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));
        name_col->add_view(loc_lbl, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
        row->add_view(name_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
    } else {
        auto name_lbl = TextViewBuilder::create()
            ->text(item->title)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->ellipsize(true)
            ->maxLines(1)
            ->build();
        row->add_view(name_lbl, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
    }

    std::string type_str = item->is_dir ? "Folder" : item->category_label;
    auto type_lbl = TextViewBuilder::create()
        ->text(type_str)
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->maxLines(1)
        ->build();
    row->add_view(type_lbl, LayoutParams(110, WRAP_CONTENT, Gravity::CenterVertical));

    std::string size_str = item->is_dir ? item->subtitle : item->size_formatted;
    auto size_lbl = TextViewBuilder::create()
        ->text(size_str)
        ->caption(true)
        ->textAlignment(TextAlignment::Right)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->maxLines(1)
        ->build();
    row->add_view(size_lbl, LayoutParams(85, WRAP_CONTENT, Gravity::CenterVertical));

    auto mod_lbl = TextViewBuilder::create()
        ->text(item->mtime_formatted)
        ->caption(true)
        ->textAlignment(TextAlignment::Right)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->maxLines(1)
        ->build();
    row->add_view(mod_lbl, LayoutParams(140, WRAP_CONTENT, Gravity::CenterVertical));

    return row;
}

void ExplorerView::start_directory_load(const fs::path& dir, const std::string& select_path) {
    cancel_inline_rename();
    uint64_t gen = ++m_dir_load_gen;
    bool show_hidden = m_show_hidden;
    auto alive = m_alive;

    m_all_items.clear();
    m_displayed_items.clear();
    m_grid_tiles.clear();
    if (m_selection_model) {
        m_selection_model->clear_marks();
        m_selection_model->set_cursor(-1);
    }
    if (m_grid_view) m_grid_view->scroll_to_top();
    if (m_list_view) m_list_view->scroll_to_top();
    rebuild_active_items();
    if (m_status_label) m_status_label->set_text("Loading...");
    rebuild_preview_pane();
    sync_sidebar_selection();
    notify_state_changed();

    auto* eng = AppEngine::instance();
    if (!eng) {
        m_all_items = FilesModel::scan_directory(dir, show_hidden);
        apply_sort_and_filter(select_path);
        sync_sidebar_selection();
        notify_state_changed();
        return;
    }

    ThreadPool::get().enqueue([this, alive, gen, dir, show_hidden, select_path]() {
        auto items = FilesModel::scan_directory(dir, show_hidden);
        if (auto* app = AppEngine::instance()) {
            app->post([this, alive, gen, items = std::move(items), select_path]() mutable {
                if (!alive || !alive->load() || gen != m_dir_load_gen) return;
                m_all_items = std::move(items);
                apply_sort_and_filter(select_path);
                sync_sidebar_selection();
                notify_state_changed();
            });
        }
    });
}

void ExplorerView::navigate_to_dir(const fs::path& dir, bool push_history, const std::string& select_path) {
    std::error_code ec;
    fs::path target = fs::weakly_canonical(dir, ec);
    if (ec || target.empty()) target = dir;
    if (!fs::exists(target, ec) || !fs::is_directory(target, ec)) return;

    if (push_history && !m_current_dir.empty() && m_current_dir != target) {
        m_back_stack.push_back(m_current_dir);
        m_forward_stack.clear();
    }

    m_current_dir = target;
    m_pending_rename_path.clear();
    if (!m_search_query.empty() || m_global_search_active) {
        m_search_query.clear();
        cancel_global_search();
    }
    start_directory_load(m_current_dir, select_path);
}

bool ExplorerView::navigate_back() {
    if (m_back_stack.empty()) return false;
    fs::path prev = m_back_stack.back();
    m_back_stack.pop_back();
    if (!m_current_dir.empty()) {
        m_forward_stack.push_back(m_current_dir);
    }
    navigate_to_dir(prev, false);
    return true;
}

bool ExplorerView::navigate_forward() {
    if (m_forward_stack.empty()) return false;
    fs::path next = m_forward_stack.back();
    m_forward_stack.pop_back();
    if (!m_current_dir.empty()) {
        m_back_stack.push_back(m_current_dir);
    }
    navigate_to_dir(next, false);
    return true;
}

bool ExplorerView::navigate_up() {
    if (!can_navigate_up()) return false;
    std::string child_path = m_current_dir.string();
    navigate_to_dir(m_current_dir.parent_path(), true, child_path);
    return true;
}

bool ExplorerView::navigate_enter() {
    int idx = get_cursor_index();
    if (idx < 0 || idx >= static_cast<int>(m_displayed_items.size())) {
        if (!m_displayed_items.empty()) idx = 0;
        else return false;
    }
    open_item(m_displayed_items[idx]);
    return true;
}

void ExplorerView::set_picker_mode(PickerConfig config) {
    m_picker = std::move(config);
    if (m_selection_model) {
        m_selection_model->set_mode(
            (m_picker.enabled && !m_picker.allow_multiple)
                ? SelectionMode::Single
                : SelectionMode::Multiple);
    }
    apply_sort_and_filter();
}

void ExplorerView::open_item(const std::shared_ptr<FileItem>& item) {
    if (!item || item->path.empty()) return;
    if (item->is_dir) {
        navigate_to_dir(item->path, true);
    } else if (m_picker.enabled) {
        if (m_picker.on_activate) {
            m_picker.on_activate({item->path});
        }
    } else if (FileOpener::is_executable_file(item->path) || !FileOpener::launch_default(item->path)) {
        if (!m_window) return;
        m_open_with_menu = FileOpener::build_open_with_menu(item->path);
        int px = std::max(80, m_window->get_width() / 2 - 120);
        int py = std::max(80, m_window->get_height() / 3);
        m_open_with_menu->show_at_location(m_window.get(), px, py);
    }
}

std::string ExplorerView::get_current_dir_title() const {
    if (m_current_dir.empty()) return "Files";
    std::string name = m_current_dir.filename().string();
    return name.empty() ? m_current_dir.string() : name;
}

void ExplorerView::set_view_mode(ExplorerViewMode mode) {
    if (m_view_mode == mode) return;
    cancel_inline_rename();
    m_view_mode = mode;

    // Hide outgoing views before rebuilding items, since set_visibility(Visible)
    // can trigger a synchronous redraw before rebuild_active_items() completes.
    if (mode != ExplorerViewMode::Details) {
        if (m_details_header) m_details_header->set_visibility(Visibility::Gone);
        if (m_content_header_divider) m_content_header_divider->set_visibility(Visibility::Gone);
    }
    if (mode != ExplorerViewMode::Grid && m_grid_view) {
        m_grid_view->set_visibility(m_view_mode == ExplorerViewMode::Grid ? Visibility::Visible : Visibility::Gone);
    }
    if (mode == ExplorerViewMode::Grid && m_list_view) {
        m_list_view->set_visibility(Visibility::Gone);
    }
    if (m_list_view) {
        m_list_view->set_item_height(mode == ExplorerViewMode::Details ? 44 : 38);
        m_list_view->set_wrap_content_items(mode == ExplorerViewMode::List);
    }

    update_details_header();
    rebuild_active_items();

    if (mode == ExplorerViewMode::Details) {
        if (m_details_header) m_details_header->set_visibility(Visibility::Visible);
        if (m_content_header_divider) m_content_header_divider->set_visibility(Visibility::Visible);
    }
    if (mode == ExplorerViewMode::Grid && m_grid_view) {
        m_grid_view->set_visibility(Visibility::Visible);
    } else if (mode != ExplorerViewMode::Grid && m_list_view) {
        m_list_view->set_visibility(m_view_mode == ExplorerViewMode::Grid ? Visibility::Gone : Visibility::Visible);
    }

    notify_state_changed();
    request_redraw();
}

void ExplorerView::set_preview_visible(bool visible) {
    if (m_preview_visible == visible) return;
    m_preview_visible = visible;
    if (!visible && m_active_pillar == ActivePillar::Right) {
        set_active_pillar(ActivePillar::Middle);
    }
    Visibility vis = visible ? Visibility::Visible : Visibility::Gone;
    if (m_preview_divider) m_preview_divider->set_visibility(vis);
    if (m_preview_pillar) m_preview_pillar->set_visibility(vis);
    if (visible) rebuild_preview_pane();
    notify_state_changed();
    request_redraw();
}

void ExplorerView::set_sidebar_visible(bool visible) {
    if (m_sidebar_visible == visible) return;
    m_sidebar_visible = visible;
    if (!visible && m_active_pillar == ActivePillar::Left) {
        set_active_pillar(ActivePillar::Middle);
    }
    Visibility vis = visible ? Visibility::Visible : Visibility::Gone;
    if (m_sidebar_pillar) m_sidebar_pillar->set_visibility(vis);
    if (m_sidebar_divider) m_sidebar_divider->set_visibility(vis);
    notify_state_changed();
    request_redraw();
}

void ExplorerView::set_sort(SortField field) {
    if (m_sort_field == field) {
        m_sort_ascending = !m_sort_ascending;
    } else {
        m_sort_field = field;
        m_sort_ascending = true;
    }
    update_details_header();
    apply_sort_and_filter();
    notify_state_changed();
}

void ExplorerView::set_sort(SortField field, bool ascending) {
    m_sort_field = field;
    m_sort_ascending = ascending;
    update_details_header();
    apply_sort_and_filter();
    notify_state_changed();
}

void ExplorerView::set_sort_direction(bool ascending) {
    if (m_sort_ascending == ascending) return;
    m_sort_ascending = ascending;
    update_details_header();
    apply_sort_and_filter();
    notify_state_changed();
}

void ExplorerView::set_folders_first(bool folders_first) {
    if (m_folders_first == folders_first) return;
    m_folders_first = folders_first;
    apply_sort_and_filter();
    notify_state_changed();
}

void ExplorerView::cancel_global_search() {
    if (m_global_search_debounce_timer != 0) {
        if (auto* eng = AppEngine::instance()) {
            eng->cancel_delayed(m_global_search_debounce_timer);
        }
        m_global_search_debounce_timer = 0;
    }
    if (m_global_search_gen) {
        m_global_search_gen->fetch_add(1);
    }
    m_global_search_active = false;
    m_global_search_in_progress = false;
    m_global_search_truncated = false;
    m_global_search_root.clear();
    m_focus_first_on_search_result = false;
    m_global_search_items.clear();
}

void ExplorerView::start_global_search(const std::string& query, bool immediate) {
    if (m_global_search_debounce_timer != 0) {
        if (auto* eng = AppEngine::instance()) {
            eng->cancel_delayed(m_global_search_debounce_timer);
        }
        m_global_search_debounce_timer = 0;
    }

    uint64_t gen = m_global_search_gen->fetch_add(1) + 1;
    if (FilesModel::tokenize_search_query(query).empty()) {
        m_global_search_active = false;
        m_global_search_in_progress = false;
        m_global_search_truncated = false;
        m_global_search_root.clear();
        m_global_search_items.clear();
        apply_sort_and_filter();
        return;
    }

    fs::path root_dir = m_current_dir;
    std::error_code ec;
    if (root_dir.empty() || !fs::exists(root_dir, ec) || !fs::is_directory(root_dir, ec)) {
        if (const char* home = std::getenv("HOME"); home && *home) {
            root_dir = fs::path(home);
        } else {
            root_dir = fs::path("/");
        }
    }

    m_global_search_active = true;
    m_global_search_in_progress = true;
    m_global_search_truncated = false;
    m_global_search_root = root_dir;
    m_global_search_items.clear();
    apply_sort_and_filter();

    bool show_hidden = m_show_hidden;
    PickerConfig picker_copy = m_picker;
    auto alive = m_alive;
    auto gen_ptr = m_global_search_gen;

    auto dispatch_search = [this, alive, gen_ptr, gen, root_dir, query, show_hidden, picker_copy]() {
        ThreadPool::get().enqueue([this, alive, gen_ptr, gen, root_dir, query, show_hidden, picker_copy]() {
            auto should_cancel = [alive, gen_ptr, gen]() -> bool {
                return !alive || !alive->load() || !gen_ptr || gen_ptr->load() != gen;
            };
            FilesModel::SearchOptions opts;
            opts.show_hidden = show_hidden;
            opts.max_results = 500;
            opts.max_depth = 12;
            opts.batch_size = 32;
            opts.should_cancel = should_cancel;
            if (picker_copy.enabled) {
                opts.filter = [picker_copy](const fs::path& p, bool is_dir) -> bool {
                    if (picker_copy.directory_only && !is_dir) return false;
                    if (picker_copy.filter && !picker_copy.filter(p, is_dir)) return false;
                    return true;
                };
            }
            opts.on_batch = [this, alive, gen_ptr, gen](std::vector<std::shared_ptr<FileItem>>&& batch,
                                                         bool done,
                                                         bool truncated) {
                if (!alive || !alive->load() || !gen_ptr || gen_ptr->load() != gen) return;
                if (auto* app = AppEngine::instance()) {
                    app->post([this, alive, gen_ptr, gen,
                               batch = std::move(batch), done, truncated]() mutable {
                        if (!alive || !alive->load() || !gen_ptr || gen_ptr->load() != gen) return;
                        if (!batch.empty()) {
                            m_global_search_items.insert(
                                m_global_search_items.end(),
                                std::make_move_iterator(batch.begin()),
                                std::make_move_iterator(batch.end()));
                        }
                        m_global_search_in_progress = !done;
                        m_global_search_truncated = truncated;
                        apply_sort_and_filter();
                        if (m_focus_first_on_search_result && !m_displayed_items.empty()) {
                            m_focus_first_on_search_result = false;
                            if (m_selection_model && get_cursor_index() < 0) {
                                m_selection_model->handle_nav(0, false, false);
                                update_status_bar();
                                rebuild_preview_pane();
                                request_redraw();
                            }
                        } else if (done) {
                            m_focus_first_on_search_result = false;
                        }
                    });
                }
            };
            FilesModel::search_recursive(root_dir, query, opts);
        });
    };

    auto* eng = AppEngine::instance();
    if (!eng || immediate) {
        dispatch_search();
        return;
    }

    std::weak_ptr<View> weak_self = weak_from_this();
    m_global_search_debounce_timer = eng->post_delayed(160, [this, weak_self, gen, dispatch_search]() {
        if (weak_self.expired()) return;
        m_global_search_debounce_timer = 0;
        if (m_global_search_gen && m_global_search_gen->load() == gen) {
            dispatch_search();
        }
    });
}

void ExplorerView::set_search_scope(SearchScope scope) {
    if (m_search_scope == scope) return;
    m_search_scope = scope;
    if (m_search_scope == SearchScope::CurrentFolder) {
        cancel_global_search();
        apply_sort_and_filter();
    } else {
        start_global_search(m_search_query);
    }
}

void ExplorerView::set_search_query(const std::string& query) {
    m_search_query = query;
    if (m_search_scope == SearchScope::Everywhere) {
        start_global_search(m_search_query, false);
    } else {
        cancel_global_search();
        apply_sort_and_filter();
    }
}

void ExplorerView::submit_search(const std::string& query) {
    m_search_query = query;
    if (m_search_scope == SearchScope::Everywhere) {
        m_focus_first_on_search_result = !m_search_query.empty();
        start_global_search(m_search_query, true);
    } else {
        cancel_global_search();
        apply_sort_and_filter();
    }
}

void ExplorerView::focus_results() {
    set_active_pillar(ActivePillar::Middle, false);
    if (!m_displayed_items.empty() && m_selection_model && get_cursor_index() < 0) {
        m_selection_model->handle_nav(0, false, false);
        update_status_bar();
        rebuild_preview_pane();
    }
    request_redraw();
}

void ExplorerView::set_show_hidden(bool show) {
    if (m_show_hidden == show) return;
    m_show_hidden = show;
    reload_current_directory();
}

void ExplorerView::apply_sort_and_filter(const std::string& select_path) {
    cancel_inline_rename();
    std::string prev_path = select_path;
    if (prev_path.empty()) {
        int cur = get_cursor_index();
        if (cur >= 0 && cur < static_cast<int>(m_displayed_items.size())) {
            prev_path = m_displayed_items[cur]->path.string();
        }
    }

    m_displayed_items.clear();
    const std::string q = to_lower_copy(m_search_query);
    const auto tokens = FilesModel::tokenize_search_query(m_search_query);
    const bool has_search_tokens = !tokens.empty();
    const auto& source_items = (m_search_scope == SearchScope::Everywhere && m_global_search_active)
                                   ? m_global_search_items
                                   : m_all_items;
    for (const auto& item : source_items) {
        if (has_search_tokens && !m_global_search_active) {
            if (!FilesModel::matches_search_tokens(to_lower_copy(item->title), tokens)) continue;
        }
        if (m_picker.enabled) {
            if (m_picker.directory_only && !item->is_dir) continue;
            if (m_picker.filter && !m_picker.filter(item->path, item->is_dir)) continue;
        }
        m_displayed_items.push_back(item);
    }

    std::sort(m_displayed_items.begin(), m_displayed_items.end(),
        [this, has_search_tokens, &q, &tokens](const std::shared_ptr<FileItem>& a, const std::shared_ptr<FileItem>& b) {
            if (has_search_tokens) {
                int sa = FilesModel::search_relevance_score(to_lower_copy(a->title), q, tokens);
                int sb = FilesModel::search_relevance_score(to_lower_copy(b->title), q, tokens);
                if (sa != sb) return sa < sb;
            }
            if (m_folders_first && a->is_dir != b->is_dir) return a->is_dir > b->is_dir;
            int cmp = 0;
            switch (m_sort_field) {
                case SortField::Name:
                    cmp = to_lower_copy(a->title).compare(to_lower_copy(b->title));
                    break;
                case SortField::Modified:
                    if (a->mtime_epoch != b->mtime_epoch) {
                        cmp = (a->mtime_epoch < b->mtime_epoch) ? -1 : 1;
                    } else {
                        cmp = a->mtime_formatted.compare(b->mtime_formatted);
                    }
                    break;
                case SortField::Type:
                    cmp = a->category_label.compare(b->category_label);
                    if (cmp == 0) cmp = to_lower_copy(a->title).compare(to_lower_copy(b->title));
                    break;
                case SortField::Size:
                    if (a->size_bytes < b->size_bytes) cmp = -1;
                    else if (a->size_bytes > b->size_bytes) cmp = 1;
                    else cmp = to_lower_copy(a->title).compare(to_lower_copy(b->title));
                    break;
            }
            return m_sort_ascending ? (cmp < 0) : (cmp > 0);
        });

    rebuild_active_items();

    std::string pending_rename = std::move(m_pending_rename_path);
    m_pending_rename_path.clear();
    std::shared_ptr<FileItem> item_to_rename;

    if (!prev_path.empty()) {
        for (size_t i = 0; i < m_displayed_items.size(); ++i) {
            if (m_displayed_items[i]->path.string() == prev_path) {
                set_cursor_index(static_cast<int>(i));
                if (!pending_rename.empty() && m_displayed_items[i]->path.string() == pending_rename) {
                    item_to_rename = m_displayed_items[i];
                }
                break;
            }
        }
    } else if (m_selection_model) {
        m_selection_model->clear_marks();
        m_selection_model->set_cursor(-1);
    }

    update_status_bar();
    rebuild_preview_pane();
    if (item_to_rename) {
        start_inline_rename(item_to_rename);
    }
}

void ExplorerView::rebuild_active_items() {
    auto config = Config::get();
    m_grid_tiles.clear();
    if (m_view_mode == ExplorerViewMode::Grid) {
        m_grid_tiles.resize(m_displayed_items.size());
        if (m_grid_view) {
            m_grid_view->set_item_provider(m_displayed_items.size(), [this, config](size_t idx) -> std::shared_ptr<View> {
                if (idx >= m_displayed_items.size() || idx >= m_grid_tiles.size()) return nullptr;
                if (!m_grid_tiles[idx]) {
                    m_grid_tiles[idx] = create_grid_tile(idx, m_displayed_items[idx], config);
                }
                return m_grid_tiles[idx];
            });
        }
    } else {
        if (m_list_view) {
            std::vector<std::shared_ptr<View>> rows;
            if (m_displayed_items.empty() && (!m_search_query.empty() || m_global_search_active)) {
                std::string msg = m_global_search_in_progress
                    ? ("Searching \"" + m_search_query + "\"...")
                    : ("No matches for \"" + m_search_query + "\"");
                auto empty_row = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->padding(16, 24)
                    ->gravity(Gravity::Center)
                    ->build();
                auto empty_lbl = TextViewBuilder::create()
                    ->text(msg)
                    ->textSize(config->metrics.font_size)
                    ->textColor(config->colors.on_surface_variant)
                    ->maxLines(2)
                    ->build();
                empty_row->add_view(empty_lbl, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::Center));
                rows.push_back(empty_row);
            } else {
                rows.reserve(m_displayed_items.size());
                for (const auto& item : m_displayed_items) {
                    rows.push_back(m_view_mode == ExplorerViewMode::Details
                        ? create_details_row(item, config)
                        : create_list_row(item, config));
                }
            }
            m_list_view->set_items(std::move(rows));
        }
    }
    request_redraw();
}

void ExplorerView::update_details_header() {
    auto config = Config::get();
    if (!config) return;
    std::string arrow = m_sort_ascending ? " ▲" : " ▼";

    auto set_hdr = [&](const std::shared_ptr<TextView>& lbl, const std::string& base, SortField f) {
        if (!lbl) return;
        bool active = (m_sort_field == f);
        lbl->set_text(active ? (base + arrow) : base);
        lbl->set_text_color(active ? config->colors.primary : config->colors.on_surface_variant);
    };

    set_hdr(m_hdr_name_lbl, "Name", SortField::Name);
    set_hdr(m_hdr_mod_lbl, "Modified", SortField::Modified);
    set_hdr(m_hdr_type_lbl, "Kind", SortField::Type);
    set_hdr(m_hdr_size_lbl, "Size", SortField::Size);
}

void ExplorerView::update_status_bar() {
    if (!m_status_label) return;
    size_t total = m_displayed_items.size();
    std::string text;
    if (m_global_search_active) {
        std::string root_name = m_global_search_root.filename().string();
        if (root_name.empty()) root_name = m_global_search_root.string();
        if (root_name.empty()) root_name = "subfolders";
        if (m_global_search_in_progress) {
            text = "Searching " + root_name + "... (" + std::to_string(total)
                 + (total == 1 ? " match)" : " matches)");
        } else if (total == 0) {
            text = "No matches for \"" + m_search_query + "\"";
        } else if (m_global_search_truncated) {
            text = std::to_string(total) + "+ results in " + root_name + " (narrow query)";
        } else {
            text = std::to_string(total) + (total == 1 ? " result" : " results") + " in " + root_name;
        }
    } else if (!m_search_query.empty()) {
        std::string dir_name = get_current_dir_title();
        if (dir_name.empty()) dir_name = "folder";
        if (total == 0) {
            text = "No matches in " + dir_name;
        } else {
            text = std::to_string(total) + (total == 1 ? " match" : " matches") + " in " + dir_name;
        }
    } else {
        text = std::to_string(total) + (total == 1 ? " item" : " items");
    }

    auto selected = get_selected_or_cursor_items();
    size_t mark_count = m_selection_model ? m_selection_model->marks().size() : 0;
    if (mark_count > 1 || (!selected.empty() && mark_count == 1)) {
        uintmax_t sel_bytes = 0;
        bool has_files = false;
        for (const auto& it : selected) {
            if (!it->is_dir) {
                sel_bytes += it->size_bytes;
                has_files = true;
            }
        }
        text += "  •  " + std::to_string(selected.size()) + " selected";
        if (has_files) {
            text += " (" + FilesModel::format_file_size(sel_bytes) + ")";
        }
    }

    m_status_label->set_text(text);
    notify_selection_changed();
}

void ExplorerView::sync_sidebar_selection() {
    std::error_code ec;
    int bm_match = -1;
    int dev_match = -1;
    for (size_t i = 0; i < m_bookmarks.size(); ++i) {
        if (m_bookmarks[i].path.empty()) continue;
        if (m_bookmarks[i].path == m_current_dir || fs::equivalent(m_bookmarks[i].path, m_current_dir, ec)) {
            bm_match = static_cast<int>(i);
            break;
        }
    }
    if (bm_match < 0) {
        for (size_t i = 0; i < m_devices.size(); ++i) {
            if (m_devices[i].path.empty()) continue;
            if (m_devices[i].path == m_current_dir || fs::equivalent(m_devices[i].path, m_current_dir, ec)) {
                dev_match = static_cast<int>(i);
                break;
            }
        }
    }
    if (m_bookmarks_list) m_bookmarks_list->set_selected_index(bm_match);
    if (m_devices_list) m_devices_list->set_selected_index(dev_match);
}

int ExplorerView::get_cursor_index() const {
    return m_selection_model ? m_selection_model->cursor() : -1;
}

void ExplorerView::set_cursor_index(int index) {
    if (!m_selection_model) return;
    if (index >= 0 && index < static_cast<int>(m_displayed_items.size())) {
        m_selection_model->set_cursor(index);
    } else {
        m_selection_model->set_cursor(-1);
    }
    if (m_view_mode == ExplorerViewMode::Grid && m_grid_view) {
        m_grid_view->request_redraw();
    } else if (m_list_view) {
        m_list_view->request_redraw();
    }
}

std::vector<std::shared_ptr<FileItem>> ExplorerView::get_selected_or_cursor_items() const {
    std::vector<std::shared_ptr<FileItem>> result;
    if (!m_selection_model) return result;

    const auto& marks = m_selection_model->marks();
    if (!marks.empty()) {
        std::vector<int> indices(marks.begin(), marks.end());
        std::sort(indices.begin(), indices.end());
        for (int idx : indices) {
            if (idx >= 0 && idx < static_cast<int>(m_displayed_items.size())) {
                result.push_back(m_displayed_items[idx]);
            }
        }
        return result;
    }

    int cur = m_selection_model->cursor();
    if (cur >= 0 && cur < static_cast<int>(m_displayed_items.size())) {
        result.push_back(m_displayed_items[cur]);
    }
    return result;
}

std::shared_ptr<FileItem> ExplorerView::get_preview_target_item() const {
    int cur = get_cursor_index();
    if (cur >= 0 && cur < static_cast<int>(m_displayed_items.size())) {
        return m_displayed_items[cur];
    }
    return nullptr;
}

void ExplorerView::schedule_preview_rebuild() {
    if (!m_preview_visible) return;
    auto* eng = AppEngine::instance();
    if (!eng) {
        rebuild_preview_pane();
        return;
    }
    if (m_preview_debounce_timer != 0) {
        eng->cancel_delayed(m_preview_debounce_timer);
        m_preview_debounce_timer = 0;
    }
    std::weak_ptr<View> weak_self = weak_from_this();
    m_preview_debounce_timer = eng->post_delayed(75, [this, weak_self]() {
        if (weak_self.expired()) return;
        m_preview_debounce_timer = 0;
        rebuild_preview_pane();
    });
}

void ExplorerView::rebuild_preview_pane() {
    if (!m_preview_visible || !m_preview_content) return;
    if (m_preview_debounce_timer != 0) {
        if (auto* eng = AppEngine::instance()) {
            eng->cancel_delayed(m_preview_debounce_timer);
        }
        m_preview_debounce_timer = 0;
    }
    m_preview_load_gen++;
    m_preview_content->clear_views();

    auto config = Config::get();
    if (!config) return;

    size_t marks = m_selection_model ? m_selection_model->marks().size() : 0;
    if (marks > 1) {
        render_multi_preview(get_selected_or_cursor_items(), config);
    } else {
        auto item = get_preview_target_item();
        if (!item) {
            render_empty_preview(config);
        } else if (!item->is_dir && item->category == FileCategory::Image) {
            render_image_preview(item, config);
        } else if (!item->is_dir && FilesModel::is_text_previewable(item)) {
            render_text_preview(item, config);
        } else {
            render_metadata_preview(item, config);
        }
    }

    if (m_preview_pillar) m_preview_pillar->request_redraw();
    request_redraw();
}

void ExplorerView::set_active_pillar(ActivePillar pillar, bool auto_select) {
    if (!m_sidebar_visible && pillar == ActivePillar::Left) {
        pillar = ActivePillar::Middle;
    }
    if (!m_preview_visible && pillar == ActivePillar::Right) {
        pillar = ActivePillar::Middle;
    }
    if (m_active_pillar == pillar) return;
    m_active_pillar = pillar;

    auto config = Config::get();
    if (config) {
        Color active_col = config->colors.primary.with_alpha(0.55f);
        if (m_sidebar_pillar) {
            bool active = (m_active_pillar == ActivePillar::Left);
            m_sidebar_pillar->set_stroke(active ? 1 : 0, active ? active_col : Color::transparent());
        }
        if (m_content_pillar) {
            bool active = (m_active_pillar == ActivePillar::Middle);
            m_content_pillar->set_stroke(active ? 1 : 0, active ? active_col : Color::transparent());
        }
        if (m_preview_pillar) {
            bool active = (m_active_pillar == ActivePillar::Right);
            m_preview_pillar->set_stroke(active ? 1 : 0, active ? active_col : Color::transparent());
        }
    }
    if (auto_select) {
        if (m_active_pillar == ActivePillar::Left) {
            int bm_sel = m_bookmarks_list ? m_bookmarks_list->get_selected_index() : -1;
            int dev_sel = m_devices_list ? m_devices_list->get_selected_index() : -1;
            if (bm_sel < 0 && dev_sel < 0) {
                if (m_bookmarks_list && !m_bookmarks.empty()) {
                    m_bookmarks_list->set_selected_index(0);
                } else if (m_devices_list && !m_devices.empty()) {
                    m_devices_list->set_selected_index(0);
                }
            }
        }
    }
    request_redraw();
    notify_state_changed();
}

void ExplorerView::cycle_active_pillar(bool reverse) {
    ActivePillar next = m_active_pillar;
    if (!reverse) {
        if (m_active_pillar == ActivePillar::Left) {
            next = ActivePillar::Middle;
        } else if (m_active_pillar == ActivePillar::Middle) {
            next = m_preview_visible ? ActivePillar::Right : (m_sidebar_visible ? ActivePillar::Left : ActivePillar::Middle);
        } else {
            next = m_sidebar_visible ? ActivePillar::Left : ActivePillar::Middle;
        }
    } else {
        if (m_active_pillar == ActivePillar::Left) {
            next = m_preview_visible ? ActivePillar::Right : ActivePillar::Middle;
        } else if (m_active_pillar == ActivePillar::Middle) {
            next = m_sidebar_visible ? ActivePillar::Left : (m_preview_visible ? ActivePillar::Right : ActivePillar::Middle);
        } else {
            next = ActivePillar::Middle;
        }
    }
    set_active_pillar(next);
}

bool ExplorerView::handle_key(const KeyPressEvent& event) {
    if (!event.pressed) return false;
    if (is_inline_renaming()) return false;
    if (m_window && m_window->get_focused_view() && m_window->get_focused_view()->captures_text_input()) {
        return false;
    }

    // Tab / Shift+Tab switches active pillar (Places Sidebar <-> Content <-> Preview)
    if (event.keysym == XKB_KEY_Tab || event.keysym == XKB_KEY_ISO_Left_Tab) {
        bool reverse = event.has_shift() || event.keysym == XKB_KEY_ISO_Left_Tab;
        cycle_active_pillar(reverse);
        return true;
    }

    // View mode & pane shortcuts
    if (event.has_alt() && (event.keysym == XKB_KEY_p || event.keysym == XKB_KEY_P)) {
        if (m_active_pillar == ActivePillar::Right) set_active_pillar(ActivePillar::Middle);
        toggle_preview();
        return true;
    }
    if (event.has_ctrl() && (event.keysym == XKB_KEY_b || event.keysym == XKB_KEY_B)) {
        if (m_active_pillar == ActivePillar::Left) set_active_pillar(ActivePillar::Middle);
        toggle_sidebar();
        return true;
    }
    if (event.has_ctrl() && event.keysym == XKB_KEY_1) {
        set_view_mode(ExplorerViewMode::Grid);
        return true;
    }
    if (event.has_ctrl() && event.keysym == XKB_KEY_2) {
        set_view_mode(ExplorerViewMode::List);
        return true;
    }
    if (event.has_ctrl() && event.keysym == XKB_KEY_3) {
        set_view_mode(ExplorerViewMode::Details);
        return true;
    }

    // History navigation
    if (event.has_alt() && event.keysym == XKB_KEY_Left) {
        return navigate_back();
    }
    if (event.has_alt() && event.keysym == XKB_KEY_Right) {
        return navigate_forward();
    }

    // Sidebar-focused keyboard navigation (Left Pillar: Bookmarks + Devices)
    if (m_active_pillar == ActivePillar::Left && m_sidebar_visible && (m_bookmarks_list || m_devices_list)) {
        if (event.keysym == XKB_KEY_Escape) {
            set_active_pillar(ActivePillar::Middle);
            return true;
        }

        int bm_sel = m_bookmarks_list ? m_bookmarks_list->get_selected_index() : -1;
        int dev_sel = m_devices_list ? m_devices_list->get_selected_index() : -1;
        bool in_devices = (dev_sel >= 0 && dev_sel < static_cast<int>(m_devices.size()));
        bool in_bookmarks = !in_devices && (bm_sel >= 0 && bm_sel < static_cast<int>(m_bookmarks.size()));

        if (event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
            if (event.is_repeat) return true;
            if (in_devices) {
                const auto& place = m_devices[dev_sel];
                if (place.is_volume && !place.is_mounted) {
                    mount_place(place, true);
                } else if (!place.path.empty() && place.path != m_current_dir) {
                    navigate_to_dir(place.path, true);
                }
            } else if (in_bookmarks) {
                const auto& place = m_bookmarks[bm_sel];
                if (!place.path.empty() && place.path != m_current_dir) {
                    navigate_to_dir(place.path, true);
                }
            }
            set_active_pillar(ActivePillar::Middle);
            return true;
        }

        if (event.keysym == XKB_KEY_Down && in_bookmarks &&
            bm_sel + 1 >= static_cast<int>(m_bookmarks.size()) &&
            !m_devices.empty() && m_devices_list) {
            m_bookmarks_list->set_selected_index(-1);
            m_devices_list->set_selected_index(0);
            if (!m_devices[0].path.empty() && m_devices[0].path != m_current_dir) {
                navigate_to_dir(m_devices[0].path, true);
            }
            return true;
        }

        if (event.keysym == XKB_KEY_Up && in_devices && dev_sel == 0 &&
            !m_bookmarks.empty() && m_bookmarks_list) {
            m_devices_list->set_selected_index(-1);
            int last_bm = static_cast<int>(m_bookmarks.size()) - 1;
            m_bookmarks_list->set_selected_index(last_bm);
            if (!m_bookmarks[last_bm].path.empty() && m_bookmarks[last_bm].path != m_current_dir) {
                navigate_to_dir(m_bookmarks[last_bm].path, true);
            }
            return true;
        }

        if (in_devices && m_devices_list) {
            int prev_sel = m_devices_list->get_selected_index();
            if (m_devices_list->on_key(event)) {
                int sel = m_devices_list->get_selected_index();
                if (sel != prev_sel && sel >= 0 && sel < static_cast<int>(m_devices.size())) {
                    if (!m_devices[sel].path.empty() && m_devices[sel].path != m_current_dir) {
                        navigate_to_dir(m_devices[sel].path, true);
                    }
                }
                return true;
            }
        } else if (m_bookmarks_list) {
            int prev_sel = m_bookmarks_list->get_selected_index();
            if (m_bookmarks_list->on_key(event)) {
                int sel = m_bookmarks_list->get_selected_index();
                if (sel != prev_sel && sel >= 0 && sel < static_cast<int>(m_bookmarks.size())) {
                    if (!m_bookmarks[sel].path.empty() && m_bookmarks[sel].path != m_current_dir) {
                        navigate_to_dir(m_bookmarks[sel].path, true);
                    }
                }
                return true;
            }
        }
        return false;
    }

    // Preview-focused keyboard navigation (Right Pillar)
    if (m_active_pillar == ActivePillar::Right && m_preview_visible) {
        if (event.keysym == XKB_KEY_Escape) {
            set_active_pillar(ActivePillar::Middle);
            return true;
        }
        if (!event.has_ctrl() && !event.has_alt() &&
            (event.keysym == XKB_KEY_Down || event.keysym == XKB_KEY_j || event.keysym == XKB_KEY_J)) {
            if (m_preview_scroll) {
                m_preview_scroll->on_scroll(1.5);
                request_redraw();
                return true;
            }
        }
        if (!event.has_ctrl() && !event.has_alt() &&
            (event.keysym == XKB_KEY_Up || event.keysym == XKB_KEY_k || event.keysym == XKB_KEY_K)) {
            if (m_preview_scroll) {
                m_preview_scroll->on_scroll(-1.5);
                request_redraw();
                return true;
            }
        }
        if (event.keysym == XKB_KEY_Page_Down) {
            if (m_preview_scroll) {
                m_preview_scroll->on_scroll(8.0);
                request_redraw();
                return true;
            }
        }
        if (event.keysym == XKB_KEY_Page_Up) {
            if (m_preview_scroll) {
                m_preview_scroll->on_scroll(-8.0);
                request_redraw();
                return true;
            }
        }
        if (event.keysym == XKB_KEY_Home) {
            if (m_preview_scroll) {
                m_preview_scroll->set_scroll_y(0);
                request_redraw();
                return true;
            }
        }
        if (event.keysym == XKB_KEY_End) {
            if (m_preview_scroll) {
                m_preview_scroll->set_scroll_y(m_preview_scroll->get_max_scroll());
                request_redraw();
                return true;
            }
        }
        return false;
    }

    // Keyboard Context Menu (Menu key or Shift+F10)
    if (event.keysym == XKB_KEY_Menu || (event.has_shift() && event.keysym == XKB_KEY_F10)) {
        int lx = m_sidebar_visible ? 260 : 80;
        int ly = 120;
        auto item = get_preview_target_item();
        if (item) {
            show_item_context_menu(item, lx, ly);
        } else {
            show_empty_context_menu(m_current_dir, lx, ly);
        }
        return true;
    }

    // File management shortcuts
    if (event.has_ctrl() && event.has_shift() && (event.keysym == XKB_KEY_N || event.keysym == XKB_KEY_n)) {
        if (can_create_in_current_dir()) {
            create_new_folder();
            return true;
        }
    }

    if (event.keysym == XKB_KEY_F2) {
        if (get_selection_count() == 1) {
            trigger_rename();
            return true;
        }
    }

    if (event.has_ctrl() && (event.keysym == XKB_KEY_c || event.keysym == XKB_KEY_C)) {
        auto items = get_selected_or_cursor_items();
        if (!items.empty()) {
            action_copy_items(items, false);
            return true;
        }
    }
    if (event.has_ctrl() && (event.keysym == XKB_KEY_x || event.keysym == XKB_KEY_X)) {
        auto items = get_selected_or_cursor_items();
        if (!items.empty()) {
            action_copy_items(items, true);
            return true;
        }
    }
    if (event.has_ctrl() && (event.keysym == XKB_KEY_v || event.keysym == XKB_KEY_V)) {
        if (!m_clipboard.empty() && !m_current_dir.empty()) {
            action_paste_into(m_current_dir);
            return true;
        }
    }

    if (event.keysym == XKB_KEY_Delete) {
        auto items = get_selected_or_cursor_items();
        if (!items.empty()) {
            if (event.has_shift()) action_delete_items(items);
            else action_trash_items(items);
            return true;
        }
    }

    if ((event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) && event.is_repeat) {
        return true;
    }

    // If nothing is selected yet in Middle pillar, first navigation keypress starts cleanly at index 0
    if (m_active_pillar == ActivePillar::Middle && get_cursor_index() < 0 && !m_displayed_items.empty() &&
        m_selection_model) {
        const bool no_ctrl_alt = !event.has_ctrl() && !event.has_alt();
        switch (event.keysym) {
            case XKB_KEY_j:
            case XKB_KEY_J:
            case XKB_KEY_k:
            case XKB_KEY_K:
            case XKB_KEY_h:
            case XKB_KEY_H:
            case XKB_KEY_l:
            case XKB_KEY_L:
                if (!no_ctrl_alt) break;
                [[fallthrough]];
            case XKB_KEY_Down:
            case XKB_KEY_Up:
            case XKB_KEY_Left:
            case XKB_KEY_Right:
            case XKB_KEY_Page_Down:
            case XKB_KEY_Page_Up:
            case XKB_KEY_Home:
                m_selection_model->handle_nav(0, event.has_shift(), event.has_ctrl());
                update_status_bar();
                rebuild_preview_pane();
                request_redraw();
                return true;
            default:
                break;
        }
    }

    // Active view keyboard navigation (Grid vs List/Details)
    if (m_view_mode == ExplorerViewMode::Grid && m_grid_view) {
        if (m_grid_view->on_key(event)) return true;
    } else if (m_list_view) {
        if (m_list_view->on_key(event)) return true;
    }

    if (event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
        return navigate_enter();
    }
    if (event.keysym == XKB_KEY_BackSpace) {
        return navigate_up();
    }

    return false;
}

void ExplorerView::sync_theme() {
    auto config = Config::get();
    if (!config) return;

    if (m_sidebar_divider) m_sidebar_divider->set_color(config->colors.outline.with_alpha(0.25f));
    if (m_preview_divider) m_preview_divider->set_color(config->colors.outline.with_alpha(0.25f));
    Color div_col = config->colors.outline.with_alpha(0.20f);
    if (m_sidebar_header_divider) m_sidebar_header_divider->set_color(div_col);
    if (m_devices_header_divider) m_devices_header_divider->set_color(div_col);
    if (m_content_header_divider) m_content_header_divider->set_color(div_col);
    if (m_preview_header_divider) m_preview_header_divider->set_color(div_col);
    if (m_sidebar_header_title) m_sidebar_header_title->set_text_color(config->colors.on_surface_variant);
    if (m_devices_header_title) m_devices_header_title->set_text_color(config->colors.on_surface_variant);
    if (m_devices_empty_label) m_devices_empty_label->set_text_color(config->colors.on_surface_variant.with_alpha(0.65f));
    if (m_preview_header_title) m_preview_header_title->set_text_color(config->colors.on_surface_variant);
    if (m_details_header) m_details_header->set_background_color(Color::transparent());
    if (m_status_label) m_status_label->set_text_color(config->colors.on_surface_variant);

    if (m_bookmarks_list) {
        m_bookmarks_list->clear_items();
        for (const auto& place : m_bookmarks) {
            m_bookmarks_list->add_item(create_sidebar_row(place, config));
        }
    }
    rebuild_devices_ui(config);
    sync_sidebar_selection();

    update_details_header();
    rebuild_active_items();
    rebuild_preview_pane();

    Color active_col = config->colors.primary.with_alpha(0.55f);
    if (m_sidebar_pillar) {
        bool active = (m_active_pillar == ActivePillar::Left);
        m_sidebar_pillar->set_stroke(active ? 1 : 0, active ? active_col : Color::transparent());
    }
    if (m_content_pillar) {
        bool active = (m_active_pillar == ActivePillar::Middle);
        m_content_pillar->set_stroke(active ? 1 : 0, active ? active_col : Color::transparent());
    }
    if (m_preview_pillar) {
        bool active = (m_active_pillar == ActivePillar::Right);
        m_preview_pillar->set_stroke(active ? 1 : 0, active ? active_col : Color::transparent());
    }
}

bool ExplorerView::check_and_update_click_debounce() {
    auto now = std::chrono::steady_clock::now();
    uint64_t ms = static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(now.time_since_epoch()).count());
    if (ms - m_last_click_ms < 220) return false;
    m_last_click_ms = ms;
    return true;
}

bool ExplorerView::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!is_visible() || !is_enabled()) return false;

    if (button == MouseButton::Left && pressed) {
        Point pt(lx, ly);
        if (m_preview_pillar && m_preview_visible && m_preview_pillar->get_bounds().contains(pt)) {
            if (m_window) m_window->clear_focus();
            set_active_pillar(ActivePillar::Right, false);
        } else if (m_content_pillar && m_content_pillar->get_bounds().contains(pt)) {
            if (m_window) m_window->clear_focus();
            set_active_pillar(ActivePillar::Middle, false);
        } else if (m_sidebar_pillar && m_sidebar_visible && m_sidebar_pillar->get_bounds().contains(pt)) {
            if (m_window) m_window->clear_focus();
            set_active_pillar(ActivePillar::Left, false);
        }
    }

    return LinearLayout::on_mouse_button(lx, ly, button, pressed, bounds);
}

void ExplorerView::notify_state_changed() {
    if (m_on_state_changed) m_on_state_changed();
}

void ExplorerView::notify_selection_changed() {
    if (m_on_selection_changed) m_on_selection_changed();
}

void ExplorerView::rebuild_devices_ui(const std::shared_ptr<Config>& config) {
    if (m_devices_empty_label) {
        m_devices_empty_label->set_visibility(
            m_devices.empty() ? Visibility::Visible : Visibility::Gone);
    }
    if (m_devices_list) {
        m_devices_list->clear_items();
        for (const auto& place : m_devices) {
            m_devices_list->add_item(create_sidebar_row(place, config));
        }
        m_devices_list->set_visibility(
            m_devices.empty() ? Visibility::Gone : Visibility::Visible);
        m_devices_list->request_redraw();
    }
}

void ExplorerView::refresh_places() {
    setup_devices();
    rebuild_devices_ui(Config::get());
    sync_sidebar_selection();
}

void ExplorerView::mount_place(const PlaceEntry& place, bool navigate_after) {
    if (place.object_path.empty()) return;
    std::string obj_path = place.object_path;
    std::string title = place.title;
    auto weak_self = std::weak_ptr<View>(shared_from_this());

    ThreadPool::get().enqueue([this, weak_self, obj_path, title, navigate_after]() {
        Udisks2Result res = Udisks2Client::mount(obj_path);

        if (auto* eng = AppEngine::instance()) {
            eng->post([this, weak_self, res, title, navigate_after]() {
                if (weak_self.expired()) return;
                if (!res.ok) {
                    show_confirm_dialog("Mount Failed",
                                        "Could not mount \"" + title + "\".\n" + res.error,
                                        "OK", false, nullptr);
                    refresh_places();
                    return;
                }
                refresh_places();
                if (navigate_after && !res.mount_point.empty()) {
                    navigate_to_dir(fs::path(res.mount_point), true);
                }
            });
        }
    });
}

void ExplorerView::unmount_place(const PlaceEntry& place, bool power_off) {
    if (place.object_path.empty()) return;
    std::string obj_path = place.object_path;
    std::string drive_obj_path = place.drive_object_path;
    bool is_optical = place.is_optical;
    std::string title = place.title;
    fs::path old_mount = place.path;
    auto weak_self = std::weak_ptr<View>(shared_from_this());

    ThreadPool::get().enqueue([this, weak_self, obj_path, drive_obj_path, is_optical, title, old_mount, power_off]() {
        Udisks2Result res = Udisks2Client::unmount(obj_path);
        if (res.ok && power_off && !drive_obj_path.empty()) {
            // Best-effort power-off/eject if no other partitions on the same drive remain mounted
            Udisks2Client::power_off_or_eject(drive_obj_path, is_optical);
        }

        if (auto* eng = AppEngine::instance()) {
            eng->post([this, weak_self, res, title, old_mount]() {
                if (weak_self.expired()) return;
                if (!res.ok) {
                    show_confirm_dialog("Unmount Failed",
                                        "Could not unmount \"" + title + "\".\n" + res.error,
                                        "OK", false, nullptr);
                    refresh_places();
                    return;
                }
                if (!old_mount.empty()) {
                    std::string cur_s = m_current_dir.string();
                    std::string mnt_s = old_mount.string();
                    if (cur_s == mnt_s || cur_s.rfind(mnt_s + "/", 0) == 0) {
                        const char* home = std::getenv("HOME");
                        navigate_to_dir(home ? fs::path(home) : fs::path("/"), true);
                    }
                }
                refresh_places();
            });
        }
    });
}

} // namespace miqu
