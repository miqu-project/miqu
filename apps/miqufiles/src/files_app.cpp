#include "files_app.hpp"
#include "preview_common.hpp"
#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>
#include <cstdint>
#include <filesystem>
#include <fstream>
#include <iostream>

namespace fs = std::filesystem;

namespace miqu {

constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

static bool read_config_show_hidden() {
    std::string user_conf = FsUtils::get_user_config_file("miqufiles");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqufiles");
    if (!fs::exists(target_conf)) return false;

    std::ifstream file(target_conf);
    if (!file.is_open()) return false;

    std::string line;
    while (std::getline(file, line)) {
        size_t hash_pos = line.find('#');
        if (hash_pos != std::string::npos) line = line.substr(0, hash_pos);
        size_t semi_pos = line.find(';');
        if (semi_pos != std::string::npos) line = line.substr(0, semi_pos);

        size_t eq_pos = line.find('=');
        if (eq_pos == std::string::npos) continue;

        std::string key = line.substr(0, eq_pos);
        std::string val = line.substr(eq_pos + 1);

        auto trim = [](std::string s) {
            size_t p1 = s.find_first_not_of(" \t\r\n\"'");
            if (p1 == std::string::npos) return std::string();
            size_t p2 = s.find_last_not_of(" \t\r\n\"'");
            return s.substr(p1, p2 - p1 + 1);
        };

        key = trim(key);
        val = trim(val);
        if (key == "show_hidden") {
            std::transform(val.begin(), val.end(), val.begin(), [](unsigned char c) { return std::tolower(c); });
            return (val == "true" || val == "1" || val == "yes");
        }
    }
    return false;
}

FilesApp::FilesApp(std::shared_ptr<AppEngine> engine, const std::string& start_path)
    : m_engine(std::move(engine)), m_start_path(start_path) {}

bool FilesApp::init() {
    if (!m_engine) return false;

    setup_ui();

    m_window = WindowBuilder::create()
        ->title("Files")
        ->appId("miqufiles")
        ->role(WindowRole::Toplevel)
        ->preferredSize(1120, 680)
        ->closeOnEscape(false)
        ->keyboardInteractive(true)
        ->contentView(m_root_layout)
        ->onClose([this]() {
            if (m_engine) m_engine->quit();
        })
        ->onShortcut([this](const KeyPressEvent& ev) -> bool {
            if (!ev.pressed) return false;
            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_f || ev.keysym == XKB_KEY_F)) {
                if (m_search_view) {
                    if (m_search_view->is_focused()) {
                        m_search_view->set_focused(false);
                        if (m_window) m_window->clear_focus();
                    } else {
                        m_search_view->set_focused(true);
                        if (m_window) m_window->set_focused_view(m_search_view.get());
                    }
                }
                return true;
            }
            if (m_search_view && m_search_view->is_focused()) {
                if (ev.keysym == XKB_KEY_Escape) {
                    m_search_view->set_query("");
                    m_search_view->set_focused(false);
                    if (m_window) m_window->clear_focus();
                    if (m_explorer_view) m_explorer_view->set_search_query("");
                    return true;
                }
                return false;
            }
            if (m_explorer_view && m_explorer_view->is_inline_renaming()) {
                return false;
            }
            handle_key_press(ev);
            return true;
        })
        ->onKey([this](const KeyPressEvent& ev) -> bool {
            if (!ev.pressed) return false;
            if (m_search_view && m_search_view->is_focused() && m_search_view->on_key(ev)) {
                return true;
            }
            if (m_explorer_view && m_explorer_view->is_inline_renaming()) {
                return false;
            }
            handle_key_press(ev);
            return true;
        })
        ->build();

    if (!m_window) return false;
    m_explorer_view->set_explorer_window(m_window);
    update_header();
    return true;
}




class PreviewToggleIconView : public View {
public:
    explicit PreviewToggleIconView(std::function<bool()> is_active)
        : m_is_active(std::move(is_active)), m_image("view-preview") {
        m_image.set_target_size(20);
        m_image.set_fit_mode(FitMode::Contain);
    }

    void invalidate_cache() {
        m_checked_mono = false;
        m_image.invalidate_surface_cache();
        request_redraw();
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;
        bool active = m_is_active ? m_is_active() : true;
        Color tint = active ? config->colors.primary
                            : config->colors.on_surface_variant.with_alpha(0.65f);
        int sz = 20;
        int ix = bounds.x + (bounds.width - sz) / 2;
        int iy = bounds.y + (bounds.height - sz) / 2;
        draw_themed_icon(cr, m_image, Rect(ix, iy, sz, sz), "view-preview",
                         m_checked_mono, m_is_mono, tint, active ? 1.0f : 0.48f);
    }

    Size measure_size() const override { return Size(28, 28); }
    Size measure_size(int) const override { return Size(28, 28); }

private:
    std::function<bool()> m_is_active;
    ImageView m_image;
    bool m_checked_mono = false;
    bool m_is_mono = false;
};

class PowerIconView : public View {
public:
    PowerIconView() : m_image("system-shutdown") {
        m_image.set_target_size(18);
        m_image.set_fit_mode(FitMode::Contain);
    }

    void invalidate_cache() {
        m_checked_mono = false;
        m_image.invalidate_surface_cache();
        request_redraw();
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;
        int sz = 18;
        int ix = bounds.x + (bounds.width - sz) / 2;
        int iy = bounds.y + (bounds.height - sz) / 2;
        draw_themed_icon(cr, m_image, Rect(ix, iy, sz, sz), "system-shutdown",
                         m_checked_mono, m_is_mono, config->colors.on_surface.with_alpha(0.90f), 1.0f);
    }

    Size measure_size() const override { return Size(28, 28); }
    Size measure_size(int) const override { return Size(28, 28); }

private:
    ImageView m_image;
    bool m_checked_mono = false;
    bool m_is_mono = false;
};

enum class CommandIconKind {
    NavBack,
    NavForward,
    NavUp,
    NewCircle,
    Cut,
    Copy,
    Paste,
    Rename,
    Trash,
    Sort,
    ViewMode,
    Refresh,
    SelectAll,
    Terminal,
    CopyPath,
    Properties,
    Open,
    OpenWith,
    RunPython,
    SetWallpaper,
    AddToDesktop,
    DeletePermanently,
    More,
    ChevronDown
};

static const char* command_icon_name(CommandIconKind kind) {
    switch (kind) {
        case CommandIconKind::NavBack:           return "go-previous";
        case CommandIconKind::NavForward:        return "go-next";
        case CommandIconKind::NavUp:             return "go-up";
        case CommandIconKind::NewCircle:         return "list-add";
        case CommandIconKind::Cut:               return "edit-cut";
        case CommandIconKind::Copy:              return "edit-copy";
        case CommandIconKind::Paste:             return "edit-paste";
        case CommandIconKind::Rename:            return "edit-rename";
        case CommandIconKind::Trash:             return "user-trash";
        case CommandIconKind::Sort:              return "view-sort-ascending";
        case CommandIconKind::ViewMode:          return "view-list-icons";
        case CommandIconKind::Refresh:           return "view-refresh";
        case CommandIconKind::SelectAll:         return "edit-select-all";
        case CommandIconKind::Terminal:          return "utilities-terminal";
        case CommandIconKind::CopyPath:          return "edit-copy";
        case CommandIconKind::Properties:        return "dialog-information";
        case CommandIconKind::Open:              return "document-open";
        case CommandIconKind::OpenWith:          return "system-run";
        case CommandIconKind::RunPython:         return "media-playback-start";
        case CommandIconKind::SetWallpaper:      return "preferences-desktop-wallpaper";
        case CommandIconKind::AddToDesktop:      return "emblem-symbolic-link";
        case CommandIconKind::DeletePermanently: return "edit-delete";
        case CommandIconKind::More:              return "view-more-symbolic";
        case CommandIconKind::ChevronDown:       return "pan-down-symbolic";
    }
    return "";
}

class CommandIconView : public View {
public:
    explicit CommandIconView(CommandIconKind kind, bool accent = false)
        : m_kind(kind), m_accent(accent), m_icon_name(command_icon_name(kind)) {
        int sz = icon_size();
        m_image.set_image_resource(m_icon_name);
        m_image.set_target_size(sz);
        m_image.set_fit_mode(FitMode::Contain);
        m_is_symbolic = (m_icon_name.find("symbolic") != std::string::npos);
    }

    void set_enabled(bool enabled) {
        if (m_enabled == enabled) return;
        m_enabled = enabled;
        m_image.set_alpha(m_enabled ? 1.0f : 0.32f);
        request_redraw();
    }

    void set_active(bool active) {
        if (m_active == active) return;
        m_active = active;
        request_redraw();
    }

    void invalidate_cache() {
        m_checked_mono = false;
        m_image.invalidate_surface_cache();
        request_redraw();
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;

        Color tint = config->colors.on_surface.with_alpha(0.88f);
        if (!m_enabled) {
            tint = config->colors.on_surface_variant.with_alpha(0.32f);
        } else if (m_active || m_accent) {
            tint = config->colors.primary;
        }

        int sz = icon_size();
        int ix = bounds.x + (bounds.width - sz) / 2;
        int iy = bounds.y + (bounds.height - sz) / 2;
        draw_themed_icon(cr, m_image, Rect(ix, iy, sz, sz), m_icon_name,
                         m_checked_mono, m_is_mono, tint, m_enabled ? 1.0f : 0.32f);
    }

    Size measure_size() const override {
        int sz = icon_size();
        return Size(sz, sz);
    }
    Size measure_size(int) const override { return measure_size(); }

private:
    int icon_size() const {
        return m_kind == CommandIconKind::ChevronDown ? 12 : 20;
    }

    CommandIconKind m_kind;
    bool m_accent = false;
    bool m_enabled = true;
    bool m_active = false;
    std::string m_icon_name;
    bool m_is_symbolic = false;
    bool m_checked_mono = false;
    bool m_is_mono = false;
    ImageView m_image;
};

class ActionRibbonLayout : public LinearLayout {
public:
    struct OverflowItem {
        std::shared_ptr<View> view;
        bool is_separator = false;
        std::function<bool()> is_applicable;
    };

    ActionRibbonLayout() : LinearLayout(Orientation::Horizontal) {}

    void set_overflow_items(std::vector<OverflowItem> items) {
        m_items = std::move(items);
    }

    void set_more_button(std::shared_ptr<View> btn) {
        m_more_btn = std::move(btn);
    }

    void set_right_buttons(std::vector<std::shared_ptr<View>> btns) {
        m_right_buttons = std::move(btns);
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        update_overflow_visibility(bounds);
        LinearLayout::draw(cr, bounds);
    }

private:
    static int measure_child_span(const std::shared_ptr<View>& v) {
        if (!v) return 0;
        const auto& params = v->get_layout_params();
        const auto& margin = v->get_margin();
        int w = (params.width >= 0) ? params.width : v->measure_size().width;
        return w + margin.left + margin.right;
    }

    void update_overflow_visibility(const Rect& bounds) {
        if (m_items.empty()) return;

        Rect content_rect = get_content_rect(bounds);
        int avail_w = content_rect.width;
        if (avail_w <= 0) return;

        int spacing = get_divider_spacing();
        int budget = avail_w;

        for (const auto& rbtn : m_right_buttons) {
            if (rbtn && rbtn->get_visibility() != Visibility::Gone) {
                budget -= measure_child_span(rbtn) + spacing;
            }
        }

        std::vector<bool> applicable(m_items.size(), false);
        bool saw_item_since_sep = false;
        for (size_t i = 0; i < m_items.size(); ++i) {
            const auto& item = m_items[i];
            if (!item.view) continue;
            if (item.is_separator) {
                if (saw_item_since_sep && (!item.is_applicable || item.is_applicable())) {
                    applicable[i] = true;
                    saw_item_since_sep = false;
                } else {
                    item.view->set_visibility(Visibility::Gone);
                }
            } else {
                bool ok = !item.is_applicable || item.is_applicable();
                applicable[i] = ok;
                if (ok) {
                    saw_item_since_sep = true;
                } else {
                    item.view->set_visibility(Visibility::Gone);
                }
            }
        }
        // Hide trailing separator if no applicable items follow it
        for (int i = static_cast<int>(m_items.size()) - 1; i >= 0; --i) {
            if (!applicable[i]) continue;
            if (m_items[i].is_separator) {
                applicable[i] = false;
                m_items[i].view->set_visibility(Visibility::Gone);
            }
            break;
        }

        int total_all = 0;
        for (size_t i = 0; i < m_items.size(); ++i) {
            if (applicable[i]) {
                total_all += measure_child_span(m_items[i].view) + spacing;
            }
        }

        if (total_all <= budget) {
            for (size_t i = 0; i < m_items.size(); ++i) {
                if (applicable[i]) m_items[i].view->set_visibility(Visibility::Visible);
            }
            if (m_more_btn) m_more_btn->set_visibility(Visibility::Gone);
            return;
        }

        int more_cost = m_more_btn ? (measure_child_span(m_more_btn) + spacing) : 0;
        int fit_budget = std::max(0, budget - more_cost);

        int used = 0;
        bool overflowed = false;
        int last_visible_idx = -1;

        for (int i = 0; i < static_cast<int>(m_items.size()); ++i) {
            if (!applicable[i]) continue;
            auto& item = m_items[i];
            if (overflowed) {
                item.view->set_visibility(Visibility::Gone);
                continue;
            }
            int cost = measure_child_span(item.view) + spacing;
            if (used + cost <= fit_budget) {
                used += cost;
                item.view->set_visibility(Visibility::Visible);
                last_visible_idx = i;
            } else {
                overflowed = true;
                item.view->set_visibility(Visibility::Gone);
            }
        }

        // Avoid leaving a dangling separator right before the overflow button
        if (last_visible_idx >= 0 && m_items[last_visible_idx].is_separator) {
            m_items[last_visible_idx].view->set_visibility(Visibility::Gone);
        }

        if (m_more_btn) {
            m_more_btn->set_visibility(Visibility::Visible);
        }
    }

    std::vector<OverflowItem> m_items;
    std::shared_ptr<View> m_more_btn;
    std::vector<std::shared_ptr<View>> m_right_buttons;
};

void FilesApp::setup_ui() {
    auto config = Config::get();
    if (!config) return;

    m_root_layout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(0)
        ->backgroundColor(Color::transparent())
        ->build();

    constexpr int kToolbarItemH = 28;

    // 1. Top Bar (Horizontal header: Logo + Spacer + Power)
    m_top_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(8)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_top_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    // Corner File App Logo Box (Adapts to system icon theme)
    m_app_icon = ImageViewBuilder::create()
        ->source("system-file-manager")
        ->targetSize(20)
        ->fitMode(FitMode::Contain)
        ->build();

    m_app_logo_box = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(get_btn_radius(config))
        ->tooltip("Files")
        ->addView(m_app_icon)
        ->build();
    m_app_icon->set_layout_params(LayoutParams(20, 20, Gravity::Center));
    m_app_logo_box->set_focusable(false);
    m_top_bar->add_view(m_app_logo_box, LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));

    // Flexible Spacer between logo and close button
    auto top_spacer = LinearLayoutBuilder::create()->build();
    m_top_bar->add_view(top_spacer, LayoutParams(0, kToolbarItemH, 1.0f));

    // Power / Close Button (in top bar)
    m_close_icon = std::make_shared<PowerIconView>();
    m_close_btn = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(get_btn_radius(config))
        ->tooltip("Quit Files")
        ->tooltipShortcut("Ctrl+Q")
        ->addView(m_close_icon)
        ->build();
    m_close_icon->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity::Center));
    m_close_btn->set_focusable(false);
    m_close_btn->set_on_click_listener([this]() {
        if (auto* eng = AppEngine::instance()) {
            eng->quit(0);
        } else if (m_window) {
            m_window->request_close();
        }
    });
    m_close_btn->set_layout_params(LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));
    m_top_bar->add_view(m_close_btn);

    m_top_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_top_divider, LayoutParams(MATCH_PARENT, 1));

    const int btn_rad = get_btn_radius(config);

    auto make_icon_btn = [&](const std::shared_ptr<LinearLayout>& parent,
                             std::shared_ptr<HoverCardView>& card_out, std::shared_ptr<CommandIconView>& icon_out,
                             CommandIconKind kind, const std::string& tooltip, const std::string& shortcut,
                             std::function<void()> on_click) {
        icon_out = std::make_shared<CommandIconView>(kind);
        card_out = HoverCardViewBuilder::create()
            ->cornerRadius(btn_rad)
            ->elevation(0)
            ->defaultBackground(Color::transparent())
            ->tooltip(tooltip)
            ->tooltipShortcut(shortcut)
            ->addView(icon_out)
            ->build();
        icon_out->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity::Center));
        card_out->set_focusable(false);
        card_out->set_on_click_listener([card_out, cb = std::move(on_click)]() {
            if (card_out && card_out->is_enabled() && cb) cb();
        });
        card_out->set_layout_params(LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));
        parent->add_view(card_out);
    };

    // 2. Navigation / Address Ribbon (Bar 2: Back/Forward/Up + Expanding Breadcrumbs + Search)
    m_nav_ribbon = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 5, 12, 5)
        ->spacing(4)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_nav_ribbon, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    make_icon_btn(m_nav_ribbon, m_back_btn, m_back_icon, CommandIconKind::NavBack, "Back", "Alt+Left", [this]() {
        if (m_explorer_view && m_explorer_view->check_and_update_click_debounce()) {
            m_explorer_view->navigate_back();
        }
    });
    make_icon_btn(m_nav_ribbon, m_forward_btn, m_forward_icon, CommandIconKind::NavForward, "Forward", "Alt+Right", [this]() {
        if (m_explorer_view && m_explorer_view->check_and_update_click_debounce()) {
            m_explorer_view->navigate_forward();
        }
    });
    make_icon_btn(m_nav_ribbon, m_up_btn, m_up_icon, CommandIconKind::NavUp, "Up", "Backspace", [this]() {
        if (m_explorer_view && m_explorer_view->check_and_update_click_debounce()) {
            m_explorer_view->navigate_up();
        }
    });

    // Full-width Address bar (read-only EditText until clicked; unfocusing reverts to non-editable)
    m_addr_edit = EditTextBuilder::create()
        ->editable(false)
        ->padding(12, 0)
        ->onSubmit([this](const std::string& raw) {
            if (!m_explorer_view || !m_addr_edit) return;
            std::string path_str = raw;
            size_t first = path_str.find_first_not_of(" \t\r\n");
            size_t last = path_str.find_last_not_of(" \t\r\n");
            if (first != std::string::npos) {
                path_str = path_str.substr(first, last - first + 1);
            } else {
                path_str.clear();
            }
            if (!path_str.empty() && path_str[0] == '~') {
                const char* home = std::getenv("HOME");
                if (home) path_str = std::string(home) + path_str.substr(1);
            }
            std::error_code ec;
            fs::path target(path_str);
            if (!path_str.empty() && fs::exists(target, ec) && fs::is_directory(target, ec)) {
                if (m_search_view && m_explorer_view->is_searching()) {
                    m_search_view->set_query("");
                    m_explorer_view->set_search_query("");
                }
                m_explorer_view->navigate_to_dir(target, true);
            }
            m_addr_edit->set_editable(false);
            m_addr_edit->set_text(m_explorer_view->get_current_dir().string());
        })
        ->onFocusChanged([this](bool focused) {
            if (!focused && m_addr_edit) {
                m_addr_edit->set_editable(false);
                if (m_explorer_view) {
                    m_addr_edit->set_text(m_explorer_view->get_current_dir().string());
                }
            }
        })
        ->build();
    m_addr_edit->set_on_click_listener([this]() {
        if (m_addr_edit) {
            m_addr_edit->set_editable(true);
            m_addr_edit->set_focused(true);
        }
    });
    m_addr_edit->set_margin(4, 0, 4, 0);
    m_nav_ribbon->add_view(m_addr_edit, LayoutParams(0, kToolbarItemH, 1.0f));

    // Search (right side of navigation ribbon)
    m_search_view = SearchViewBuilder::create()
        ->hint("Search")
        ->focused(false)
        ->focusBorder(false)
        ->padding(10, 2)
        ->elevation(0)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->stroke(0, Color::transparent())
        ->onQueryTextListener(
            [this](const std::string& query) {
                if (m_explorer_view) m_explorer_view->set_search_query(query);
            },
            [this](const std::string&) {
                if (m_search_view) m_search_view->set_focused(false);
                if (m_window) m_window->clear_focus();
                if (m_explorer_view) m_explorer_view->navigate_enter();
            }
        )
        ->build();
    m_search_view->set_focused(false);
    m_search_view->set_layout_params(LayoutParams(240, kToolbarItemH, Gravity::CenterVertical));
    m_nav_ribbon->add_view(m_search_view);

    m_nav_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_nav_divider, LayoutParams(MATCH_PARENT, 1));

    // 3. Command / View Ribbon (Bar 3: New | Cut Copy Paste Rename Trash | Sort View | Refresh SelectAll Terminal CopyPath Properties ... Preview)
    constexpr int kCmdBtnH = 32;
    constexpr int kCmdIconBtnW = 36;

    m_action_ribbon = std::make_shared<ActionRibbonLayout>();
    m_action_ribbon->set_padding(12, 6, 12, 6);
    m_action_ribbon->set_divider_spacing(6);
    m_action_ribbon->set_gravity(Gravity::CenterVertical);
    m_action_ribbon->set_background_color(Color::transparent());
    m_root_layout->add_view(m_action_ribbon, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto make_cmd_sep = [&](std::shared_ptr<DividerView>& sep_out) {
        sep_out = DividerViewBuilder::create()
            ->orientation(Orientation::Vertical)
            ->thickness(1)
            ->color(config->colors.outline.with_alpha(0.25f))
            ->build();
        sep_out->set_margin(4, 0, 4, 0);
        m_action_ribbon->add_view(sep_out, LayoutParams(1, 18, Gravity::CenterVertical));
    };

    auto make_cmd_icon_btn = [&](std::shared_ptr<HoverCardView>& card_out, std::shared_ptr<CommandIconView>& icon_out,
                                 CommandIconKind kind, const std::string& tooltip, const std::string& shortcut,
                                 std::function<void()> on_click) {
        make_icon_btn(m_action_ribbon, card_out, icon_out, kind, tooltip, shortcut, std::move(on_click));
        card_out->set_layout_params(LayoutParams(kCmdIconBtnW, kCmdBtnH, Gravity::CenterVertical));
    };

    auto make_cmd_label_btn = [&](std::shared_ptr<HoverCardView>& card_out, std::shared_ptr<CommandIconView>& icon_out,
                                  std::shared_ptr<TextView>& lbl_out, std::shared_ptr<CommandIconView>* chev_out,
                                  CommandIconKind kind, const std::string& text, const std::string& tooltip,
                                  const std::string& shortcut, bool accent_icon, std::function<void()> on_click) {
        icon_out = std::make_shared<CommandIconView>(kind, accent_icon);
        lbl_out = TextViewBuilder::create()
            ->text(text)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface_variant)
            ->build();

        auto content = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->padding(10, 0)
            ->spacing(6)
            ->gravity(Gravity::CenterVertical)
            ->addView(icon_out, LayoutParams(20, 20, Gravity::CenterVertical))
            ->addView(lbl_out, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical))
            ->build();

        if (chev_out) {
            *chev_out = std::make_shared<CommandIconView>(CommandIconKind::ChevronDown);
            content->add_view(*chev_out, LayoutParams(12, 12, Gravity::CenterVertical));
        }
        content->set_layout_params(LayoutParams(WRAP_CONTENT, MATCH_PARENT, Gravity::Center));

        card_out = HoverCardViewBuilder::create()
            ->cornerRadius(btn_rad)
            ->elevation(0)
            ->defaultBackground(Color::transparent())
            ->tooltip(tooltip)
            ->tooltipShortcut(shortcut)
            ->addView(content)
            ->build();
        card_out->set_focusable(false);
        card_out->set_on_click_listener([card_out, cb = std::move(on_click)]() {
            if (card_out && card_out->is_enabled() && cb) cb();
        });
        card_out->set_layout_params(LayoutParams(WRAP_CONTENT, kCmdBtnH, Gravity::CenterVertical));
        m_action_ribbon->add_view(card_out);
    };

    // 1. Create
    make_cmd_label_btn(m_new_btn, m_new_icon, m_new_lbl, &m_new_chev, CommandIconKind::NewCircle,
                       "New", "Create New Folder or File", "Ctrl+Shift+N", true, [this]() {
        if (m_explorer_view && m_new_btn) m_explorer_view->show_new_menu_dropdown(m_new_btn);
    });

    make_cmd_sep(m_cmd_sep1);

    // 2. Edit & Delete: Cut, Copy, Paste, Rename, Move to Trash, Delete Permanently
    make_cmd_icon_btn(m_cut_btn, m_cut_icon, CommandIconKind::Cut, "Cut", "Ctrl+X", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_cut();
    });
    make_cmd_icon_btn(m_copy_btn, m_copy_icon, CommandIconKind::Copy, "Copy", "Ctrl+C", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_copy();
    });
    make_cmd_icon_btn(m_paste_btn, m_paste_icon, CommandIconKind::Paste, "Paste", "Ctrl+V", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_paste();
    });
    make_cmd_icon_btn(m_rename_btn, m_rename_icon, CommandIconKind::Rename, "Rename", "F2", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_rename();
    });
    make_cmd_icon_btn(m_trash_btn, m_trash_icon, CommandIconKind::Trash, "Move to Trash", "Delete", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_trash();
    });
    make_cmd_icon_btn(m_delete_perm_btn, m_delete_perm_icon, CommandIconKind::DeletePermanently, "Delete Permanently", "Shift+Delete", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_delete_permanently();
    });

    make_cmd_sep(m_cmd_sep2);

    // 3. Open & Type-Specific (contextual to selection)
    make_cmd_icon_btn(m_open_btn, m_open_icon, CommandIconKind::Open, "Open", "Enter", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_open(m_open_btn);
    });
    make_cmd_icon_btn(m_open_with_btn, m_open_with_icon, CommandIconKind::OpenWith, "Open With...", "", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_open_with(m_open_with_btn);
    });
    make_cmd_icon_btn(m_run_python_btn, m_run_python_icon, CommandIconKind::RunPython, "Run in Python", "", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_run_python();
    });
    make_cmd_icon_btn(m_wallpaper_btn, m_wallpaper_icon, CommandIconKind::SetWallpaper, "Set as Wallpaper", "", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_set_wallpaper();
    });
    make_cmd_icon_btn(m_desktop_shortcut_btn, m_desktop_shortcut_icon, CommandIconKind::AddToDesktop, "Add to Desktop (Shortcut)", "", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_add_to_desktop();
    });

    make_cmd_sep(m_item_sep);

    // 4. Folder & Selection Utilities
    make_cmd_icon_btn(m_refresh_btn, m_refresh_icon, CommandIconKind::Refresh, "Refresh", "F5", [this]() {
        if (m_explorer_view) m_explorer_view->reload_current_directory();
    });
    make_cmd_icon_btn(m_select_all_btn, m_select_all_icon, CommandIconKind::SelectAll, "Select All", "Ctrl+A", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_select_all();
    });
    make_cmd_icon_btn(m_copy_path_btn, m_copy_path_icon, CommandIconKind::CopyPath, "Copy Folder Path", "Ctrl+Shift+C", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_copy_path();
    });
    make_cmd_icon_btn(m_terminal_btn, m_terminal_icon, CommandIconKind::Terminal, "Open Terminal Here", "", [this]() {
        if (m_explorer_view) m_explorer_view->trigger_open_terminal();
    });
    make_cmd_icon_btn(m_properties_btn, m_properties_icon, CommandIconKind::Properties, "Properties", "", [this]() {
        if (m_explorer_view) m_explorer_view->show_properties_for_current();
    });

    // Overflow button (visible only when there is not enough space for all command bar buttons)
    make_cmd_icon_btn(m_more_btn, m_more_icon, CommandIconKind::More, "More Actions", "", [this]() {
        show_more_menu();
    });
    m_more_btn->set_visibility(Visibility::Gone);

    // Flexible Spacer between left commands and right view controls
    auto action_spacer = LinearLayoutBuilder::create()->build();
    m_action_ribbon->add_view(action_spacer, LayoutParams(0, kCmdBtnH, 1.0f));

    // 5. View Controls (right side: Sort, View, Preview)
    make_cmd_label_btn(m_sort_btn, m_sort_icon, m_sort_lbl, &m_sort_chev, CommandIconKind::Sort,
                       "Sort", "Sort Items", "", false, [this]() {
        show_sort_menu();
    });
    make_cmd_label_btn(m_view_mode_btn, m_view_mode_icon, m_view_mode_lbl, &m_view_mode_chev,
                       CommandIconKind::ViewMode, "View", "Change View Layout", "Ctrl+1 / 2 / 3", false, [this]() {
        show_view_menu();
    });

    // Preview Pane Toggle Button (far right of command/view ribbon)
    m_preview_icon = std::make_shared<PreviewToggleIconView>([this]() {
        return m_explorer_view && m_explorer_view->is_preview_visible();
    });
    m_preview_label = TextViewBuilder::create()
        ->text("Preview")
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface_variant)
        ->build();

    auto preview_content = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(10, 0)
        ->spacing(6)
        ->gravity(Gravity::CenterVertical)
        ->addView(m_preview_icon, LayoutParams(20, 20, Gravity::CenterVertical))
        ->addView(m_preview_label, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical))
        ->build();
    preview_content->set_layout_params(LayoutParams(WRAP_CONTENT, MATCH_PARENT, Gravity::Center));

    m_preview_btn = HoverCardViewBuilder::create()
        ->cornerRadius(btn_rad)
        ->elevation(0)
        ->defaultBackground(Color::transparent())
        ->tooltip("Toggle Preview Pane")
        ->tooltipShortcut("Alt+P")
        ->addView(preview_content)
        ->build();
    m_preview_btn->set_focusable(false);
    m_preview_btn->set_on_click_listener([this]() { toggle_preview_pane(); });
    m_preview_btn->set_layout_params(LayoutParams(WRAP_CONTENT, kCmdBtnH, Gravity::CenterVertical));
    m_action_ribbon->add_view(m_preview_btn);

    m_action_ribbon->set_overflow_items({
        {m_new_btn, false, {}},
        {m_cmd_sep1, true, {}},
        {m_cut_btn, false, {}},
        {m_copy_btn, false, {}},
        {m_paste_btn, false, {}},
        {m_rename_btn, false, {}},
        {m_trash_btn, false, {}},
        {m_delete_perm_btn, false, [this]() { return m_explorer_view && m_explorer_view->has_selection(); }},
        {m_cmd_sep2, true, {}},
        {m_open_btn, false, [this]() { return m_explorer_view && m_explorer_view->can_open_selection(); }},
        {m_open_with_btn, false, [this]() { return m_explorer_view && m_explorer_view->can_open_with_selection(); }},
        {m_run_python_btn, false, [this]() { return m_explorer_view && m_explorer_view->can_run_python_selection(); }},
        {m_wallpaper_btn, false, [this]() { return m_explorer_view && m_explorer_view->can_set_wallpaper_selection(); }},
        {m_desktop_shortcut_btn, false, [this]() { return m_explorer_view && m_explorer_view->can_add_to_desktop_selection(); }},
        {m_item_sep, true, {}},
        {m_refresh_btn, false, {}},
        {m_select_all_btn, false, {}},
        {m_copy_path_btn, false, {}},
        {m_terminal_btn, false, {}},
        {m_properties_btn, false, {}},
    });
    m_action_ribbon->set_more_button(m_more_btn);
    m_action_ribbon->set_right_buttons({m_sort_btn, m_view_mode_btn, m_preview_btn});

    m_action_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_action_divider, LayoutParams(MATCH_PARENT, 1));

    // 4. Explorer View
    bool initial_hidden = read_config_show_hidden();
    m_explorer_view = std::make_shared<ExplorerView>(m_start_path, initial_hidden);
    m_explorer_view->set_on_state_changed([this]() { update_header(); });
    m_explorer_view->set_on_selection_changed([this]() { update_command_bar_ui(); });
    m_root_layout->add_view(m_explorer_view, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
}

void FilesApp::update_header() {
    auto config = Config::get();
    if (!config || !m_explorer_view) return;

    if (m_window) {
        m_window->set_title(m_explorer_view->get_current_dir_title().empty() ? "Files"
                                                                             : m_explorer_view->get_current_dir_title() + " — Files");
    }

    if (m_addr_edit && !m_addr_edit->is_editable()) {
        m_addr_edit->set_text(m_explorer_view->get_current_dir().string());
    }

    update_nav_buttons_ui();
    update_command_bar_ui();
    update_view_mode_buttons_ui();
    update_preview_btn_ui();
}

void FilesApp::update_nav_buttons_ui() {
    if (!m_explorer_view) return;

    auto set_nav = [](const std::shared_ptr<HoverCardView>& btn,
                      const std::shared_ptr<CommandIconView>& icon, bool enabled) {
        if (btn) btn->set_enabled(enabled);
        if (icon) icon->set_enabled(enabled);
    };

    set_nav(m_back_btn, m_back_icon, m_explorer_view->can_navigate_back());
    set_nav(m_forward_btn, m_forward_icon, m_explorer_view->can_navigate_forward());
    set_nav(m_up_btn, m_up_icon, m_explorer_view->can_navigate_up());
}

void FilesApp::update_command_bar_ui() {
    auto config = Config::get();
    if (!config || !m_explorer_view) return;

    bool can_create = m_explorer_view->can_create_in_current_dir();
    bool has_sel = m_explorer_view->has_selection();
    bool can_rename = (m_explorer_view->get_selection_count() == 1);
    bool can_paste = m_explorer_view->can_paste();

    auto set_cmd_btn = [](const std::shared_ptr<HoverCardView>& btn,
                          const std::shared_ptr<CommandIconView>& icon, bool enabled) {
        if (btn) btn->set_enabled(enabled);
        if (icon) icon->set_enabled(enabled);
    };

    set_cmd_btn(m_new_btn, m_new_icon, can_create);
    if (m_new_chev) m_new_chev->set_enabled(can_create);
    if (m_new_lbl) {
        m_new_lbl->set_text_color(can_create ? config->colors.on_surface
                                             : config->colors.on_surface_variant.with_alpha(0.32f));
    }

    set_cmd_btn(m_cut_btn, m_cut_icon, has_sel);
    set_cmd_btn(m_copy_btn, m_copy_icon, has_sel);
    set_cmd_btn(m_paste_btn, m_paste_icon, can_paste);
    set_cmd_btn(m_rename_btn, m_rename_icon, can_rename);
    set_cmd_btn(m_trash_btn, m_trash_icon, has_sel);

    if (m_sort_btn) {
        const char* sort_name = "Name";
        switch (m_explorer_view->get_sort_field()) {
            case SortField::Name: sort_name = "Name"; break;
            case SortField::Modified: sort_name = "Modified"; break;
            case SortField::Type: sort_name = "Kind"; break;
            case SortField::Size: sort_name = "Size"; break;
        }
        std::string tip = std::string("Sort by ") + sort_name +
                          (m_explorer_view->is_sort_ascending() ? " (Ascending)" : " (Descending)");
        m_sort_btn->set_tooltip(tip);
    }
    if (m_sort_lbl) m_sort_lbl->set_text_color(config->colors.on_surface_variant);

    if (m_copy_path_btn) {
        size_t sel_count = m_explorer_view->get_selection_count();
        if (sel_count > 1) m_copy_path_btn->set_tooltip("Copy Paths");
        else if (sel_count == 1) m_copy_path_btn->set_tooltip("Copy as Path");
        else m_copy_path_btn->set_tooltip("Copy Folder Path");
    }

    if (m_action_ribbon) {
        m_action_ribbon->request_redraw();
    }
}

void FilesApp::update_view_mode_buttons_ui() {
    auto config = Config::get();
    if (!config || !m_explorer_view || !m_view_mode_btn || !m_view_mode_lbl) return;

    ExplorerViewMode mode = m_explorer_view->get_view_mode();
    const char* mode_name = "Grid";
    if (mode == ExplorerViewMode::List) mode_name = "List";
    else if (mode == ExplorerViewMode::Details) mode_name = "Details";

    m_view_mode_lbl->set_text("View");
    m_view_mode_btn->set_tooltip(std::string("View (") + mode_name + ")");
    m_view_mode_btn->set_default_background(Color::transparent());
    m_view_mode_lbl->set_text_color(config->colors.on_surface_variant);
}

void FilesApp::update_preview_btn_ui() {
    auto config = Config::get();
    if (!config || !m_explorer_view || !m_preview_btn) return;
    bool active = m_explorer_view->is_preview_visible();

    m_preview_btn->set_default_background(active ? config->colors.primary_container.with_alpha(0.45f)
                                                 : Color::transparent());
    if (m_preview_label) {
        m_preview_label->set_text_color(active ? config->colors.primary : config->colors.on_surface_variant);
    }
    m_preview_btn->request_redraw();
}

void FilesApp::toggle_show_hidden() {
    if (!m_explorer_view) return;
    m_explorer_view->set_show_hidden(!m_explorer_view->get_show_hidden());
}

void FilesApp::toggle_preview_pane() {
    if (!m_explorer_view) return;
    m_explorer_view->toggle_preview();
    update_preview_btn_ui();
}

void FilesApp::show_sort_menu(const std::shared_ptr<View>& anchor) {
    auto target_anchor = anchor ? anchor : std::static_pointer_cast<View>(m_sort_btn);
    if (!m_explorer_view || !target_anchor) return;
    SortField cur = m_explorer_view->get_sort_field();
    bool asc = m_explorer_view->is_sort_ascending();

    auto builder = ActionMenuBuilder::create()
        ->minWidth(190)
        ->maxVisibleItems(10)
        ->itemHeight(34)
        ->section("Sort by")
        ->radio("Name", 1, cur == SortField::Name, [this](bool) {
            if (m_explorer_view) m_explorer_view->set_sort(SortField::Name);
        })
        ->radio("Kind", 1, cur == SortField::Type, [this](bool) {
            if (m_explorer_view) m_explorer_view->set_sort(SortField::Type);
        })
        ->radio("Size", 1, cur == SortField::Size, [this](bool) {
            if (m_explorer_view) m_explorer_view->set_sort(SortField::Size);
        })
        ->radio("Modified", 1, cur == SortField::Modified, [this](bool) {
            if (m_explorer_view) m_explorer_view->set_sort(SortField::Modified);
        })
        ->separator()
        ->radio("Ascending", 2, asc, [this](bool) {
            if (m_explorer_view) m_explorer_view->set_sort_direction(true);
        })
        ->radio("Descending", 2, !asc, [this](bool) {
            if (m_explorer_view) m_explorer_view->set_sort_direction(false);
        });

    m_ribbon_menu = builder->build();
    m_ribbon_menu->show_as_dropdown(target_anchor, PopupGravity::BottomStart, 0, 4);
}

void FilesApp::show_view_menu(const std::shared_ptr<View>& anchor) {
    auto target_anchor = anchor ? anchor : std::static_pointer_cast<View>(m_view_mode_btn);
    if (!m_explorer_view || !target_anchor) return;
    ExplorerViewMode mode = m_explorer_view->get_view_mode();

    auto builder = ActionMenuBuilder::create()
        ->minWidth(210)
        ->maxVisibleItems(10)
        ->itemHeight(34)
        ->section("Layout")
        ->radio("Details", 1, mode == ExplorerViewMode::Details, [this](bool) {
            if (m_explorer_view) m_explorer_view->set_view_mode(ExplorerViewMode::Details);
        })
        ->radio("Grid", 1, mode == ExplorerViewMode::Grid, [this](bool) {
            if (m_explorer_view) m_explorer_view->set_view_mode(ExplorerViewMode::Grid);
        })
        ->radio("List", 1, mode == ExplorerViewMode::List, [this](bool) {
            if (m_explorer_view) m_explorer_view->set_view_mode(ExplorerViewMode::List);
        })
        ->separator()
        ->checkable("Show Hidden Files", m_explorer_view->get_show_hidden(), [this](bool checked) {
            if (m_explorer_view) m_explorer_view->set_show_hidden(checked);
        })
        ->checkable("Preview Pane", m_explorer_view->is_preview_visible(), [this](bool checked) {
            if (m_explorer_view) m_explorer_view->set_preview_visible(checked);
        });

    m_ribbon_menu = builder->build();
    m_ribbon_menu->show_as_dropdown(target_anchor, PopupGravity::BottomStart, 0, 4);
}

void FilesApp::show_more_menu() {
    if (!m_explorer_view || !m_more_btn) return;
    fs::path cur = m_explorer_view->get_current_dir();

    auto is_overflowed = [](const std::shared_ptr<HoverCardView>& btn) {
        return btn && btn->get_visibility() == Visibility::Gone;
    };

    auto menu = ActionMenuBuilder::create()
        ->minWidth(210)
        ->maxVisibleItems(12)
        ->itemHeight(34)
        ->build();

    bool need_sep = false;
    auto add_sep_if_needed = [&]() {
        if (need_sep) {
            menu->add_separator();
            need_sep = false;
        }
    };
    auto add_action = [&](const std::string& title, const std::string& icon, const std::string& shortcut,
                          bool enabled, std::function<void()> cb) {
        MenuItem item(title, icon, shortcut, std::move(cb));
        item.set_enabled(enabled);
        menu->add_item(std::move(item));
        need_sep = true;
    };

    if (is_overflowed(m_new_btn)) {
        add_action("New...", "folder-new", "Ctrl+Shift+N", m_explorer_view->can_create_in_current_dir(), [this]() {
            if (m_explorer_view && m_more_btn) m_explorer_view->show_new_menu_dropdown(m_more_btn);
        });
    }

    bool ov_del_perm = is_overflowed(m_delete_perm_btn) && m_explorer_view->has_selection();

    if (is_overflowed(m_cut_btn) || is_overflowed(m_copy_btn) || is_overflowed(m_paste_btn) ||
        is_overflowed(m_rename_btn) || is_overflowed(m_trash_btn) || ov_del_perm) {
        add_sep_if_needed();
        bool has_sel = m_explorer_view->has_selection();
        bool can_rename = (m_explorer_view->get_selection_count() == 1);
        bool can_paste = m_explorer_view->can_paste();

        if (is_overflowed(m_cut_btn)) {
            add_action("Cut", "edit-cut", "Ctrl+X", has_sel, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_cut();
            });
        }
        if (is_overflowed(m_copy_btn)) {
            add_action("Copy", "edit-copy", "Ctrl+C", has_sel, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_copy();
            });
        }
        if (is_overflowed(m_paste_btn)) {
            add_action("Paste", "edit-paste", "Ctrl+V", can_paste, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_paste();
            });
        }
        if (is_overflowed(m_rename_btn)) {
            add_action("Rename", "edit-rename", "F2", can_rename, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_rename();
            });
        }
        if (is_overflowed(m_trash_btn)) {
            add_action("Move to Trash", "user-trash", "Delete", has_sel, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_trash();
            });
        }
        if (ov_del_perm) {
            add_action("Delete Permanently", "edit-delete", "Shift+Delete", true, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_delete_permanently();
            });
        }
    }

    bool ov_open = is_overflowed(m_open_btn) && m_explorer_view->can_open_selection();
    bool ov_open_with = is_overflowed(m_open_with_btn) && m_explorer_view->can_open_with_selection();
    bool ov_python = is_overflowed(m_run_python_btn) && m_explorer_view->can_run_python_selection();
    bool ov_wallpaper = is_overflowed(m_wallpaper_btn) && m_explorer_view->can_set_wallpaper_selection();
    bool ov_desktop = is_overflowed(m_desktop_shortcut_btn) && m_explorer_view->can_add_to_desktop_selection();

    if (ov_open || ov_open_with || ov_python || ov_wallpaper || ov_desktop) {
        add_sep_if_needed();
        if (ov_open) {
            add_action("Open", "document-open", "Enter", true, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_open(m_more_btn);
            });
        }
        if (ov_open_with) {
            add_action("Open With...", "system-run", "", true, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_open_with(m_more_btn);
            });
        }
        if (ov_python) {
            add_action("Run in Python", "media-playback-start", "", true, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_run_python();
            });
        }
        if (ov_wallpaper) {
            add_action("Set as Wallpaper", "preferences-desktop-wallpaper", "", true, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_set_wallpaper();
            });
        }
        if (ov_desktop) {
            add_action("Add to Desktop (Shortcut)", "emblem-symbolic-link", "", true, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_add_to_desktop();
            });
        }
    }

    if (is_overflowed(m_refresh_btn) || is_overflowed(m_select_all_btn) ||
        is_overflowed(m_copy_path_btn) || is_overflowed(m_terminal_btn) || is_overflowed(m_properties_btn)) {
        add_sep_if_needed();
        if (is_overflowed(m_refresh_btn)) {
            add_action("Refresh", "view-refresh", "F5", true, [this]() {
                if (m_explorer_view) m_explorer_view->reload_current_directory();
            });
        }
        if (is_overflowed(m_select_all_btn)) {
            add_action("Select All", "edit-select-all", "Ctrl+A", true, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_select_all();
            });
        }
        if (is_overflowed(m_copy_path_btn)) {
            size_t sel_count = m_explorer_view->get_selection_count();
            std::string label = (sel_count > 1) ? "Copy Paths" : (sel_count == 1 ? "Copy as Path" : "Copy Folder Path");
            add_action(label, "edit-copy", "Ctrl+Shift+C", !cur.empty() || sel_count > 0, [this]() {
                if (m_explorer_view) m_explorer_view->trigger_copy_path();
            });
        }
        if (is_overflowed(m_terminal_btn)) {
            add_action("Open Terminal Here", "utilities-terminal", "", !cur.empty() || m_explorer_view->has_selection(), [this]() {
                if (m_explorer_view) m_explorer_view->trigger_open_terminal();
            });
        }
        if (is_overflowed(m_properties_btn)) {
            add_action("Properties", "dialog-information", "", true, [this]() {
                if (m_explorer_view) m_explorer_view->show_properties_for_current();
            });
        }
    }

    if (menu->get_item_count() == 0) return;

    m_ribbon_menu = menu;
    m_ribbon_menu->show_as_dropdown(m_more_btn, PopupGravity::BottomStart, 0, 4);
}

void FilesApp::sync_theme() {
    auto config = Config::get();
    if (!config) return;

    if (m_top_bar) m_top_bar->set_background_color(Color::transparent());
    if (m_nav_ribbon) m_nav_ribbon->set_background_color(Color::transparent());
    if (m_action_ribbon) m_action_ribbon->set_background_color(Color::transparent());

    Color div_col = config->colors.outline.with_alpha(0.25f);
    if (m_top_divider) m_top_divider->set_color(div_col);
    if (m_nav_divider) m_nav_divider->set_color(div_col);
    if (m_action_divider) m_action_divider->set_color(div_col);
    if (m_cmd_sep1) m_cmd_sep1->set_color(div_col);
    if (m_cmd_sep2) m_cmd_sep2->set_color(div_col);
    if (m_item_sep) m_item_sep->set_color(div_col);

    if (m_app_icon) {
        m_app_icon->invalidate_surface_cache();
        m_app_icon->request_redraw();
    }
    for (const auto& icon : {m_back_icon, m_forward_icon, m_up_icon,
                             m_new_icon, m_new_chev, m_cut_icon, m_copy_icon, m_paste_icon,
                             m_rename_icon, m_trash_icon, m_sort_icon, m_sort_chev,
                             m_view_mode_icon, m_view_mode_chev, m_refresh_icon,
                             m_select_all_icon, m_terminal_icon, m_copy_path_icon,
                             m_properties_icon, m_open_icon, m_open_with_icon,
                             m_run_python_icon, m_wallpaper_icon, m_desktop_shortcut_icon,
                             m_delete_perm_icon, m_more_icon}) {
        if (icon) icon->invalidate_cache();
    }
    if (m_preview_icon) m_preview_icon->invalidate_cache();
    if (m_close_icon) m_close_icon->invalidate_cache();

    int rad = get_btn_radius(config);
    if (m_app_logo_box) {
        m_app_logo_box->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_app_logo_box->set_corner_radius(rad);
    }
    if (m_addr_edit) {
        m_addr_edit->request_redraw();
    }
    if (m_search_view) {
        m_search_view->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_search_view->set_stroke(0, Color::transparent());
    }

    for (const auto& btn : {m_back_btn, m_forward_btn, m_up_btn,
                            m_new_btn, m_cut_btn, m_copy_btn, m_paste_btn, m_rename_btn, m_trash_btn,
                            m_sort_btn, m_view_mode_btn,
                            m_refresh_btn, m_select_all_btn, m_terminal_btn, m_copy_path_btn, m_properties_btn,
                            m_open_btn, m_open_with_btn, m_run_python_btn, m_wallpaper_btn,
                            m_desktop_shortcut_btn, m_delete_perm_btn,
                            m_more_btn, m_preview_btn}) {
        if (btn) btn->set_corner_radius(rad);
    }
    if (m_close_btn) {
        m_close_btn->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_close_btn->set_corner_radius(rad);
    }
    if (m_explorer_view) m_explorer_view->sync_theme();
    update_header();
}

void FilesApp::handle_key_press(const KeyPressEvent& event) {
    if (!event.pressed || !m_explorer_view) return;

    if (m_explorer_view->handle_key(event)) {
        update_header();
        return;
    }

    if (event.has_ctrl() && event.has_shift() && (event.keysym == XKB_KEY_c || event.keysym == XKB_KEY_C)) {
        if (m_explorer_view) {
            ExplorerView::copy_text_to_clipboard(m_explorer_view->get_current_dir().string());
        }
        return;
    }

    if (event.has_ctrl() && (event.keysym == XKB_KEY_h || event.keysym == XKB_KEY_H)) {
        toggle_show_hidden();
        return;
    }

    if ((event.has_alt() || event.has_ctrl()) && (event.keysym == XKB_KEY_p || event.keysym == XKB_KEY_P)) {
        toggle_preview_pane();
        return;
    }

    if (event.has_ctrl() && (event.keysym == XKB_KEY_q || event.keysym == XKB_KEY_Q)) {
        if (auto* eng = AppEngine::instance()) {
            eng->quit(0);
        } else if (m_window) {
            m_window->request_close();
        }
        return;
    }
}

} // namespace miqu
