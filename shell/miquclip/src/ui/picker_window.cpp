#include "ui/picker_window.hpp"
#include "wayland/data_control.hpp"

#include <miqutoolkit/view/button.hpp>
#include <miqutoolkit/view/list_item_view.hpp>
#include <xkbcommon/xkbcommon-keysyms.h>

#include <algorithm>
#include <cctype>
#include <csignal>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <unistd.h>

namespace miquclip {

namespace {

std::string to_lower(std::string s) {
    for (char& c : s) {
        c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    return s;
}

std::string format_age(int64_t ts) {
    int64_t now = static_cast<int64_t>(std::time(nullptr));
    int64_t diff = std::max<int64_t>(0, now - ts);
    if (diff < 60) return "just now";
    if (diff < 3600) return std::to_string(diff / 60) + "m ago";
    if (diff < 86400) return std::to_string(diff / 3600) + "h ago";
    return std::to_string(diff / 86400) + "d ago";
}

std::string format_size(size_t bytes) {
    if (bytes < 1024) return std::to_string(bytes) + " B";
    if (bytes < 1024 * 1024) return std::to_string(bytes / 1024) + " KB";
    return std::to_string(bytes / (1024 * 1024)) + " MB";
}

} // namespace

PickerWindow::PickerWindow(miqu::AppEngine* engine, ClipConfig cfg)
    : m_engine(engine), m_cfg(cfg), m_store(cfg) {}

bool PickerWindow::init() {
    if (!m_engine) return false;

    auto tk_cfg = miqu::Config::get();

    m_search = miqu::SearchViewBuilder::create()
        ->title("Clipboard")
        ->hint("Search clipboard history... (Enter: copy, Ctrl+P: pin, Del: delete)")
        ->focusable(true)
        ->focused(true)
        ->padding(16, 8)
        ->onQueryTextListener(
            [this](const std::string& q) {
                refresh_list(q);
            },
            [this](const std::string&) {
                activate_selected();
            }
        )
        ->build();

    auto pin_btn = miqu::ButtonBuilder::create()
        ->text("Pin")
        ->style(miqu::ButtonStyle::Outlined)
        ->onClick([this]() { toggle_pin_selected(); })
        ->build();

    auto del_btn = miqu::ButtonBuilder::create()
        ->text("Delete")
        ->style(miqu::ButtonStyle::Outlined)
        ->onClick([this]() { delete_selected(); })
        ->build();

    auto clear_btn = miqu::ButtonBuilder::create()
        ->text("Clear")
        ->style(miqu::ButtonStyle::Outlined)
        ->onClick([this]() { clear_unpinned(); })
        ->build();

    m_status_label = miqu::TextViewBuilder::create()
        ->text("")
        ->textSize(tk_cfg->metrics.font_size)
        ->textColor(tk_cfg->colors.on_surface_variant)
        ->build();

    auto toolbar = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(8)
        ->addView(m_status_label, miqu::LayoutParams(1.0f))
        ->addView(pin_btn, miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::WrapContent), 32))
        ->addView(del_btn, miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::WrapContent), 32))
        ->addView(clear_btn, miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::WrapContent), 32))
        ->build();

    m_list = miqu::ListViewBuilder::create()
        ->itemHeight(58)
        ->spacing(4)
        ->itemCornerRadius(tk_cfg->metrics.corner_radius)
        ->scrollbar(true)
        ->onItemClick([this](size_t index, std::shared_ptr<miqu::View>) {
            m_list->set_selected_index(static_cast<int>(index));
            activate_selected();
        })
        ->build();

    auto content = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->spacing(10)
        ->addView(m_search, miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::MatchParent),
                                              static_cast<int>(miqu::LayoutDimension::WrapContent)))
        ->addView(toolbar, miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::MatchParent), 32))
        ->addView(m_list, miqu::LayoutParams(1.0f))
        ->build();

    m_root = miqu::CardViewBuilder::create()
        ->backgroundColor(tk_cfg->colors.background)
        ->stroke(tk_cfg->metrics.border_width, tk_cfg->colors.outline)
        ->cornerRadius(tk_cfg->metrics.corner_radius)
        ->elevation(0)
        ->padding(14)
        ->addView(content, miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::MatchParent),
                                              static_cast<int>(miqu::LayoutDimension::MatchParent)))
        ->build();

    refresh_list("");

    m_window = miqu::WindowBuilder::create()
        ->role(miqu::WindowRole::LayerOverlay)
        ->appId("miquclip")
        ->keyboardInteractive(true)
        ->preferredSize(m_cfg.picker_width, m_cfg.picker_height)
        ->contentSize(m_cfg.picker_width, m_cfg.picker_height)
        ->anchors(0)
        ->transparent(true)
        ->closeOnClickOutside(true)
        ->closeOnEscape(true)
        ->contentView(m_root)
        ->onClose([this]() {
            m_engine->quit();
        })
        ->onShortcut([this](const miqu::KeyPressEvent& ev) -> bool {
            if (!ev.pressed) return false;

            if (ev.keysym == XKB_KEY_Down || ev.keysym == XKB_KEY_KP_Down ||
                ev.keysym == XKB_KEY_Up || ev.keysym == XKB_KEY_KP_Up ||
                ev.keysym == XKB_KEY_Page_Down || ev.keysym == XKB_KEY_Page_Up) {
                return m_list && m_list->on_key(ev);
            }

            if (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter) {
                activate_selected();
                return true;
            }

            if (ev.keysym == XKB_KEY_Delete) {
                delete_selected();
                return true;
            }

            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_p || ev.keysym == XKB_KEY_P)) {
                toggle_pin_selected();
                return true;
            }

            return false;
        })
        ->build();

    return m_window != nullptr;
}

void PickerWindow::refresh_list(const std::string& query) {
    m_store.reload();
    m_filtered.clear();
    std::string q = to_lower(query);

    for (const auto& entry : m_store.entries()) {
        if (!q.empty()) {
            if (to_lower(entry.preview).find(q) == std::string::npos &&
                to_lower(entry.mime).find(q) == std::string::npos) {
                continue;
            }
        }
        m_filtered.push_back(entry);
    }

    std::vector<std::shared_ptr<miqu::View>> items;
    items.reserve(m_filtered.size());

    for (const auto& entry : m_filtered) {
        std::string subtitle = entry.mime + " • " + format_size(entry.byte_size) + " • " + format_age(entry.timestamp);
        auto builder = miqu::ListItemViewBuilder::create()
            ->title(entry.preview)
            ->subtitle(subtitle);

        if (entry.pinned) {
            builder->trailingText("PINNED")->highlightTrailing(true);
        }

        if (entry.is_image()) {
            builder->isImage(true)
                ->iconSource(entry.blob_path)
                ->iconSize(44)
                ->iconCornerRadius(6);
        }

        items.push_back(builder->build());
    }

    m_list->set_items(std::move(items));
    if (!m_filtered.empty()) {
        m_list->set_selected_index(0);
    }

    if (m_status_label) {
        m_status_label->set_text(std::to_string(m_filtered.size()) + " item(s)");
    }
}

const ClipEntry* PickerWindow::current_entry() const {
    if (!m_list) return nullptr;
    int idx = m_list->get_selected_index();
    if (idx < 0 || static_cast<size_t>(idx) >= m_filtered.size()) return nullptr;
    return &m_filtered[static_cast<size_t>(idx)];
}

void PickerWindow::activate_selected() {
    const ClipEntry* e = current_entry();
    if (!e) return;

    std::string reply;
    if (!ClipStore::send_daemon_command("SELECT " + std::to_string(e->id), &reply)) {
        // Fallback if daemon is not running: serve directly in a forked helper
        std::string mime;
        std::vector<uint8_t> data;
        if (m_store.load_payload(e->id, mime, data)) {
            serve_wayland_selection_forked(false, mime, data);
        }
    }
    m_engine->quit();
}

void PickerWindow::toggle_pin_selected() {
    const ClipEntry* e = current_entry();
    if (!e) return;

    std::string reply;
    if (!ClipStore::send_daemon_command("PIN " + std::to_string(e->id), &reply)) {
        m_store.toggle_pin(e->id);
    }
    refresh_list(m_search ? m_search->get_query() : "");
}

void PickerWindow::delete_selected() {
    const ClipEntry* e = current_entry();
    if (!e) return;

    std::string reply;
    if (!ClipStore::send_daemon_command("DELETE " + std::to_string(e->id), &reply)) {
        m_store.remove_entry(e->id);
    }
    refresh_list(m_search ? m_search->get_query() : "");
}

void PickerWindow::clear_unpinned() {
    std::string reply;
    if (!ClipStore::send_daemon_command("CLEAR", &reply)) {
        m_store.clear_unpinned();
    }
    refresh_list(m_search ? m_search->get_query() : "");
}

void PickerWindow::sync_theme() {
    auto tk_cfg = miqu::Config::get();
    if (m_root) {
        m_root->set_background_color(tk_cfg->colors.background);
        m_root->set_stroke(tk_cfg->metrics.border_width, tk_cfg->colors.outline);
        m_root->set_corner_radius(tk_cfg->metrics.corner_radius);
    }
    if (m_status_label) {
        m_status_label->set_text_size(tk_cfg->metrics.font_size);
        m_status_label->set_text_color(tk_cfg->colors.on_surface_variant);
    }
    if (m_list) {
        m_list->set_item_corner_radius(tk_cfg->metrics.corner_radius);
    }
    refresh_list(m_search ? m_search->get_query() : "");
    if (m_window) m_window->schedule_redraw();
}

int run_picker(const ClipConfig& cfg) {
    // Toggle closed if picker is already open
    std::string pid_path = ClipStore::picker_pid_path();
    {
        std::ifstream in(pid_path);
        pid_t old_pid = 0;
        if (in >> old_pid && old_pid > 1 && old_pid != getpid()) {
            if (kill(old_pid, SIGTERM) == 0) {
                unlink(pid_path.c_str());
                return 0;
            }
        }
    }

    {
        std::ofstream out(pid_path, std::ios::trunc);
        out << getpid();
    }

    std::string user_conf = miqu::FsUtils::get_user_config_file("miquclip");
    std::string target_conf = std::filesystem::exists(user_conf)
        ? user_conf
        : miqu::FsUtils::get_system_config_file("miquclip");
    if (!target_conf.empty()) {
        miqu::Config::get()->load_from_file(target_conf);
    }

    auto engine = miqu::AppEngine::create();
    if (!engine) {
        unlink(pid_path.c_str());
        return 1;
    }

    engine->setup_config_watcher();

    auto picker = std::make_shared<PickerWindow>(engine.get(), cfg);
    if (!picker->init()) {
        unlink(pid_path.c_str());
        return 1;
    }

    engine->add_theme_change_listener([picker]() {
        picker->sync_theme();
    });

    int rc = engine->enter_loop();
    unlink(pid_path.c_str());
    return rc;
}

} // namespace miquclip
