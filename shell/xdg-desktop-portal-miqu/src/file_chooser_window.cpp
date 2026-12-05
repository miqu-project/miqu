#include "file_chooser_window.hpp"
#include "preview_common.hpp"

#include <xkbcommon/xkbcommon-keysyms.h>

#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <fnmatch.h>
#include <iomanip>
#include <sstream>
#include <system_error>

namespace fs = std::filesystem;

namespace miqu_portal {

constexpr int MATCH_PARENT = static_cast<int>(miqu::LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(miqu::LayoutDimension::WrapContent);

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
    Refresh,
    SelectAll,
    Sort,
    ViewMode,
    ChevronDown
};

static const char* command_icon_name(CommandIconKind kind) {
    switch (kind) {
        case CommandIconKind::NavBack:     return "go-previous";
        case CommandIconKind::NavForward:  return "go-next";
        case CommandIconKind::NavUp:       return "go-up";
        case CommandIconKind::NewCircle:   return "list-add";
        case CommandIconKind::Cut:         return "edit-cut";
        case CommandIconKind::Copy:        return "edit-copy";
        case CommandIconKind::Paste:       return "edit-paste";
        case CommandIconKind::Rename:      return "edit-rename";
        case CommandIconKind::Trash:       return "user-trash";
        case CommandIconKind::Refresh:     return "view-refresh";
        case CommandIconKind::SelectAll:   return "edit-select-all";
        case CommandIconKind::Sort:        return "view-sort-ascending";
        case CommandIconKind::ViewMode:    return "view-list-icons";
        case CommandIconKind::ChevronDown: return "pan-down-symbolic";
    }
    return "";
}

class CommandIconView : public miqu::View {
public:
    explicit CommandIconView(CommandIconKind kind, bool accent = false)
        : m_kind(kind), m_accent(accent), m_icon_name(command_icon_name(kind)) {
        int sz = icon_size();
        m_image.set_image_resource(m_icon_name);
        m_image.set_target_size(sz);
        m_image.set_fit_mode(miqu::FitMode::Contain);
        m_image.set_auto_tint(true);
    }

    void set_enabled(bool enabled) {
        if (m_enabled == enabled) return;
        m_enabled = enabled;
        m_image.set_alpha(m_enabled ? 1.0f : 0.32f);
        request_redraw();
    }

    void draw(cairo_t* cr, const miqu::Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = miqu::Config::get();
        if (!config) return;

        miqu::Color tint = config->colors.on_surface.with_alpha(0.88f);
        if (!m_enabled) {
            tint = config->colors.on_surface_variant.with_alpha(0.32f);
        } else if (m_accent) {
            tint = config->colors.primary;
        }
        m_image.set_tint_color(tint);
        m_image.set_alpha(m_enabled ? 1.0f : 0.32f);

        int sz = icon_size();
        int ix = bounds.x + (bounds.width - sz) / 2;
        int iy = bounds.y + (bounds.height - sz) / 2;
        m_image.draw(cr, miqu::Rect(ix, iy, sz, sz));
    }

    miqu::Size measure_size() const override {
        int sz = icon_size();
        return miqu::Size(sz, sz);
    }
    miqu::Size measure_size(int) const override { return measure_size(); }

private:
    int icon_size() const {
        return m_kind == CommandIconKind::ChevronDown ? 12 : 20;
    }

    CommandIconKind m_kind;
    bool m_accent = false;
    bool m_enabled = true;
    std::string m_icon_name;
    miqu::ImageView m_image;
};

class PreviewToggleIconView : public miqu::View {
public:
    explicit PreviewToggleIconView(std::function<bool()> is_active)
        : m_is_active(std::move(is_active)), m_image("view-preview") {
        m_image.set_target_size(20);
        m_image.set_fit_mode(miqu::FitMode::Contain);
        m_image.set_auto_tint(true);
    }

    void draw(cairo_t* cr, const miqu::Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = miqu::Config::get();
        if (!config) return;
        bool active = m_is_active ? m_is_active() : true;
        miqu::Color tint = active ? config->colors.primary
                                  : config->colors.on_surface_variant.with_alpha(0.65f);
        m_image.set_tint_color(tint);
        m_image.set_alpha(active ? 1.0f : 0.48f);
        int sz = 20;
        int ix = bounds.x + (bounds.width - sz) / 2;
        int iy = bounds.y + (bounds.height - sz) / 2;
        m_image.draw(cr, miqu::Rect(ix, iy, sz, sz));
    }

    miqu::Size measure_size() const override { return miqu::Size(28, 28); }
    miqu::Size measure_size(int) const override { return miqu::Size(28, 28); }

private:
    std::function<bool()> m_is_active;
    miqu::ImageView m_image;
};

namespace {

std::string to_lower(std::string s) {
    for (char& c : s) {
        c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    return s;
}

fs::path get_home_dir() {
    const char* home = std::getenv("HOME");
    if (home && *home) return fs::path(home);
    return fs::path("/");
}

bool match_mime_pattern(const std::string& mime_pattern, const std::string& filename_lower) {
    auto dot = filename_lower.rfind('.');
    if (dot == std::string::npos) return false;
    std::string ext = filename_lower.substr(dot + 1);

    if (mime_pattern == "image/*" || mime_pattern.rfind("image/", 0) == 0) {
        if (mime_pattern == "image/*") {
            return ext == "png" || ext == "jpg" || ext == "jpeg" || ext == "webp" ||
                   ext == "gif" || ext == "bmp" || ext == "svg" || ext == "ico";
        }
        std::string sub = mime_pattern.substr(6);
        if (sub == "jpeg") return ext == "jpg" || ext == "jpeg";
        return ext == sub;
    }
    if (mime_pattern == "audio/*" || mime_pattern.rfind("audio/", 0) == 0) {
        if (mime_pattern == "audio/*") {
            return ext == "mp3" || ext == "wav" || ext == "flac" || ext == "ogg" || ext == "m4a" || ext == "opus";
        }
        return ext == mime_pattern.substr(6);
    }
    if (mime_pattern == "video/*" || mime_pattern.rfind("video/", 0) == 0) {
        if (mime_pattern == "video/*") {
            return ext == "mp4" || ext == "mkv" || ext == "webm" || ext == "avi" || ext == "mov";
        }
        return ext == mime_pattern.substr(6);
    }
    if (mime_pattern == "text/plain") {
        return ext == "txt" || ext == "md" || ext == "log" || ext == "conf" || ext == "cfg" || ext == "ini";
    }
    if (mime_pattern == "application/pdf") return ext == "pdf";
    if (mime_pattern == "application/json") return ext == "json";
    return false;
}

} // namespace

FileChooserWindow::FileChooserWindow(const FileChooserRequest& req, ResultCallback on_result)
    : m_req(req), m_on_result(std::move(on_result)), m_active_filter_idx(req.current_filter_index) {
    fs::path initial = get_home_dir();
    if (!m_req.current_file.empty()) {
        fs::path cf(m_req.current_file);
        if (cf.has_parent_path() && fs::exists(cf.parent_path())) {
            initial = cf.parent_path();
        }
        if (m_req.current_name.empty() && cf.has_filename()) {
            m_req.current_name = cf.filename().string();
        }
    } else if (!m_req.current_folder.empty() && fs::exists(m_req.current_folder)) {
        initial = fs::path(m_req.current_folder);
    }

    std::error_code ec;
    if (!fs::is_directory(initial, ec)) {
        initial = get_home_dir();
    }
    m_initial_dir = fs::weakly_canonical(initial, ec);
    if (ec) m_initial_dir = initial;

    build_ui();
}

FileChooserWindow::~FileChooserWindow() {
    if (m_window) {
        m_window->set_on_close(nullptr);
    }
}

void FileChooserWindow::build_ui() {
    auto config = miqu::Config::get();
    const int btn_rad = miqu::get_btn_radius(config);
    constexpr int kToolbarItemH = 28;
    constexpr int kCmdBtnH = 32;
    constexpr int kCmdIconBtnW = 36;

    m_window = std::make_shared<miqu::Window>();
    m_window->set_role(miqu::WindowRole::Toplevel);
    m_window->set_app_id("xdg-desktop-portal-miqu");

    std::string title = m_req.title;
    if (title.empty()) {
        if (m_req.mode == ChooserMode::SaveFile) title = "Save File";
        else if (m_req.mode == ChooserMode::SaveFiles) title = "Save Files";
        else if (m_req.directory) title = "Select Folder";
        else title = m_req.multiple ? "Open Files" : "Open File";
    }
    m_window->set_title(title);
    m_window->set_preferred_size(1020, 680);
    m_window->set_close_on_escape(false);
    m_window->set_keyboard_interactive(true);
    m_window->set_on_close([this]() {
        if (!m_finished) {
            finish_with_result(FileChooserResult{1, {}, -1});
        }
    });

    auto root = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->backgroundColor(config->colors.surface)
        ->build();
    root->set_layout_params(miqu::LayoutParams(MATCH_PARENT, MATCH_PARENT));

    // 1. Top Bar (miqufiles style: Logo + Title + Spacer + Close/Cancel)
    m_top_bar = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(8)
        ->gravity(miqu::Gravity::CenterVertical)
        ->backgroundColor(miqu::Color::transparent())
        ->build();
    root->add_view(m_top_bar, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto app_icon = miqu::ImageViewBuilder::create()
        ->source("system-file-manager")
        ->targetSize(20)
        ->fitMode(miqu::FitMode::Contain)
        ->autoTint(true)
        ->build();

    m_app_logo_box = miqu::CardViewBuilder::create()
        ->style(miqu::CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip(title)
        ->addView(app_icon)
        ->build();
    app_icon->set_layout_params(miqu::LayoutParams(20, 20, miqu::Gravity::Center));
    m_app_logo_box->set_focusable(false);
    m_top_bar->add_view(m_app_logo_box, miqu::LayoutParams(kToolbarItemH, kToolbarItemH, miqu::Gravity::CenterVertical));

    m_title_label = miqu::TextViewBuilder::create()
        ->text(title)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    m_top_bar->add_view(m_title_label, miqu::LayoutParams(0, WRAP_CONTENT, 1.0f));

    m_close_btn = miqu::ImageButtonBuilder::create()
        ->icon("system-shutdown")
        ->iconSize(18)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->tooltip("Cancel")
        ->onClick([this]() { on_cancel_clicked(); })
        ->build();
    m_close_btn->set_focusable(false);
    m_top_bar->add_view(m_close_btn, miqu::LayoutParams(kToolbarItemH, kToolbarItemH, miqu::Gravity::CenterVertical));

    auto top_divider = miqu::DividerViewBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    root->add_view(top_divider, miqu::LayoutParams(MATCH_PARENT, 1));

    auto make_icon_btn = [&](const std::shared_ptr<miqu::LinearLayout>& parent,
                             std::shared_ptr<miqu::HoverCardView>& card_out,
                             std::shared_ptr<CommandIconView>& icon_out,
                             CommandIconKind kind, const std::string& tooltip, const std::string& shortcut,
                             std::function<void()> on_click) {
        icon_out = std::make_shared<CommandIconView>(kind);
        card_out = miqu::HoverCardViewBuilder::create()
            ->cornerRadius(btn_rad)
            ->elevation(0)
            ->defaultBackground(miqu::Color::transparent())
            ->tooltip(tooltip)
            ->tooltipShortcut(shortcut)
            ->addView(icon_out)
            ->build();
        icon_out->set_layout_params(miqu::LayoutParams(MATCH_PARENT, MATCH_PARENT, miqu::Gravity::Center));
        card_out->set_focusable(false);
        card_out->set_on_click_listener([card_out, cb = std::move(on_click)]() {
            if (card_out && card_out->is_enabled() && cb) cb();
        });
        card_out->set_layout_params(miqu::LayoutParams(kToolbarItemH, kToolbarItemH, miqu::Gravity::CenterVertical));
        parent->add_view(card_out);
    };

    // 2. Navigation / Address Ribbon (miqufiles style: Back/Forward/Up + Address EditText + SearchView)
    m_nav_ribbon = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->padding(12, 5, 12, 5)
        ->spacing(4)
        ->gravity(miqu::Gravity::CenterVertical)
        ->backgroundColor(miqu::Color::transparent())
        ->build();
    root->add_view(m_nav_ribbon, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    make_icon_btn(m_nav_ribbon, m_back_btn, m_back_icon, CommandIconKind::NavBack, "Back", "Alt+Left", [this]() {
        if (m_explorer && m_explorer->check_and_update_click_debounce()) {
            m_explorer->navigate_back();
        }
    });
    make_icon_btn(m_nav_ribbon, m_fwd_btn, m_fwd_icon, CommandIconKind::NavForward, "Forward", "Alt+Right", [this]() {
        if (m_explorer && m_explorer->check_and_update_click_debounce()) {
            m_explorer->navigate_forward();
        }
    });
    make_icon_btn(m_nav_ribbon, m_up_btn, m_up_icon, CommandIconKind::NavUp, "Up", "Backspace", [this]() {
        if (m_explorer && m_explorer->check_and_update_click_debounce()) {
            m_explorer->navigate_up();
        }
    });

    m_path_edit = miqu::EditTextBuilder::create()
        ->text(m_initial_dir.string())
        ->hint("Enter path...")
        ->editable(false)
        ->padding(12, 0)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->onSubmit([this](const std::string& path_str) {
            if (!m_explorer) return;
            std::string trimmed = path_str;
            size_t first = trimmed.find_first_not_of(" \t\r\n");
            size_t last = trimmed.find_last_not_of(" \t\r\n");
            trimmed = (first != std::string::npos) ? trimmed.substr(first, last - first + 1) : "";
            if (!trimmed.empty() && trimmed[0] == '~') {
                const char* home = std::getenv("HOME");
                if (home) trimmed = std::string(home) + trimmed.substr(1);
            }
            fs::path p(trimmed);
            std::error_code ec;
            if (!trimmed.empty() && fs::exists(p, ec) && fs::is_directory(p, ec)) {
                m_explorer->navigate_to_dir(p, true);
            } else {
                m_path_edit->set_text(m_explorer->get_current_dir().string());
            }
            m_path_edit->set_editable(false);
            m_path_edit->set_focusable(false);
            if (m_window) m_window->clear_focus();
        })
        ->onFocusChanged([this](bool focused) {
            if (!focused && m_path_edit) {
                m_path_edit->set_editable(false);
                m_path_edit->set_focusable(false);
                if (m_explorer) {
                    m_path_edit->set_text(m_explorer->get_current_dir().string());
                }
            }
        })
        ->build();
    m_path_edit->set_focusable(false);
    m_path_edit->set_on_click_listener([this]() {
        if (m_path_edit) {
            m_path_edit->set_focusable(true);
            m_path_edit->set_editable(true);
            m_path_edit->set_focused(true);
            m_path_edit->select_all();
            if (m_window) m_window->set_focused_view(m_path_edit.get());
        }
    });
    m_path_edit->set_margin(6, 0, 6, 0);
    m_nav_ribbon->add_view(m_path_edit, miqu::LayoutParams(0, kToolbarItemH, 1.0f));

    m_search_view = miqu::SearchViewBuilder::create()
        ->hint("Search")
        ->focused(false)
        ->focusBorder(false)
        ->padding(10, 2)
        ->elevation(0)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->stroke(0, miqu::Color::transparent())
        ->onQueryTextListener(
            [this](const std::string& query) {
                if (m_explorer) m_explorer->set_search_query(query);
            },
            [this](const std::string&) {
                if (m_search_view) m_search_view->set_focused(false);
                if (m_window) m_window->clear_focus();
                if (m_explorer) m_explorer->navigate_enter();
            }
        )
        ->build();
    m_search_view->set_focused(false);
    m_search_view->set_layout_params(miqu::LayoutParams(240, kToolbarItemH, miqu::Gravity::CenterVertical));
    m_nav_ribbon->add_view(m_search_view);

    auto nav_divider = miqu::DividerViewBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    root->add_view(nav_divider, miqu::LayoutParams(MATCH_PARENT, 1));

    // 3. Command / View Ribbon (miqufiles style, tailored for File Chooser portal)
    m_action_ribbon = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(6)
        ->gravity(miqu::Gravity::CenterVertical)
        ->backgroundColor(miqu::Color::transparent())
        ->build();
    root->add_view(m_action_ribbon, miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto make_cmd_sep = [&]() {
        auto sep = miqu::DividerViewBuilder::create()
            ->orientation(miqu::Orientation::Vertical)
            ->thickness(1)
            ->color(config->colors.outline.with_alpha(0.25f))
            ->build();
        sep->set_margin(4, 0, 4, 0);
        m_action_ribbon->add_view(sep, miqu::LayoutParams(1, 18, miqu::Gravity::CenterVertical));
    };

    auto make_cmd_icon_btn = [&](std::shared_ptr<miqu::HoverCardView>& card_out,
                                 std::shared_ptr<CommandIconView>& icon_out,
                                 CommandIconKind kind, const std::string& tooltip, const std::string& shortcut,
                                 std::function<void()> on_click) {
        make_icon_btn(m_action_ribbon, card_out, icon_out, kind, tooltip, shortcut, std::move(on_click));
        card_out->set_layout_params(miqu::LayoutParams(kCmdIconBtnW, kCmdBtnH, miqu::Gravity::CenterVertical));
    };

    auto make_cmd_label_btn = [&](std::shared_ptr<miqu::HoverCardView>& card_out,
                                  std::shared_ptr<CommandIconView>& icon_out,
                                  std::shared_ptr<miqu::TextView>& lbl_out,
                                  std::shared_ptr<CommandIconView>* chev_out,
                                  CommandIconKind kind, const std::string& text, const std::string& tooltip,
                                  const std::string& shortcut, bool accent_icon, std::function<void()> on_click) {
        icon_out = std::make_shared<CommandIconView>(kind, accent_icon);
        lbl_out = miqu::TextViewBuilder::create()
            ->text(text)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface_variant)
            ->build();

        auto content = miqu::LinearLayoutBuilder::create()
            ->orientation(miqu::Orientation::Horizontal)
            ->padding(10, 0)
            ->spacing(6)
            ->gravity(miqu::Gravity::CenterVertical)
            ->addView(icon_out, miqu::LayoutParams(20, 20, miqu::Gravity::CenterVertical))
            ->addView(lbl_out, miqu::LayoutParams(WRAP_CONTENT, WRAP_CONTENT, miqu::Gravity::CenterVertical))
            ->build();

        if (chev_out) {
            *chev_out = std::make_shared<CommandIconView>(CommandIconKind::ChevronDown);
            content->add_view(*chev_out, miqu::LayoutParams(12, 12, miqu::Gravity::CenterVertical));
        }
        content->set_layout_params(miqu::LayoutParams(WRAP_CONTENT, MATCH_PARENT, miqu::Gravity::Center));

        card_out = miqu::HoverCardViewBuilder::create()
            ->cornerRadius(btn_rad)
            ->elevation(0)
            ->defaultBackground(miqu::Color::transparent())
            ->tooltip(tooltip)
            ->tooltipShortcut(shortcut)
            ->addView(content)
            ->build();
        card_out->set_focusable(false);
        card_out->set_on_click_listener([card_out, cb = std::move(on_click)]() {
            if (card_out && card_out->is_enabled() && cb) cb();
        });
        card_out->set_layout_params(miqu::LayoutParams(WRAP_CONTENT, kCmdBtnH, miqu::Gravity::CenterVertical));
        m_action_ribbon->add_view(card_out);
    };

    // 3a. Create
    make_cmd_label_btn(m_new_btn, m_new_icon, m_new_lbl, &m_new_chev, CommandIconKind::NewCircle,
                       "New", "Create New Folder or File", "Ctrl+Shift+N", true, [this]() {
        if (m_explorer && m_new_btn) m_explorer->show_new_menu_dropdown(m_new_btn);
    });

    make_cmd_sep();

    // 3b. File operations (Cut, Copy, Paste, Rename, Trash)
    make_cmd_icon_btn(m_cut_btn, m_cut_icon, CommandIconKind::Cut, "Cut", "Ctrl+X", [this]() {
        if (m_explorer) m_explorer->trigger_cut();
    });
    make_cmd_icon_btn(m_copy_btn, m_copy_icon, CommandIconKind::Copy, "Copy", "Ctrl+C", [this]() {
        if (m_explorer) m_explorer->trigger_copy();
    });
    make_cmd_icon_btn(m_paste_btn, m_paste_icon, CommandIconKind::Paste, "Paste", "Ctrl+V", [this]() {
        if (m_explorer) m_explorer->trigger_paste();
    });
    make_cmd_icon_btn(m_rename_btn, m_rename_icon, CommandIconKind::Rename, "Rename", "F2", [this]() {
        if (m_explorer) m_explorer->trigger_rename();
    });
    make_cmd_icon_btn(m_trash_btn, m_trash_icon, CommandIconKind::Trash, "Move to Trash", "Delete", [this]() {
        if (m_explorer) m_explorer->trigger_trash();
    });

    make_cmd_sep();

    // 3c. Folder & Selection utilities
    make_cmd_icon_btn(m_refresh_btn, m_refresh_icon, CommandIconKind::Refresh, "Refresh", "F5", [this]() {
        if (m_explorer) m_explorer->reload_current_directory();
    });
    make_cmd_icon_btn(m_select_all_btn, m_select_all_icon, CommandIconKind::SelectAll, "Select All", "Ctrl+A", [this]() {
        if (m_explorer) m_explorer->trigger_select_all();
    });

    auto action_spacer = miqu::LinearLayoutBuilder::create()->build();
    m_action_ribbon->add_view(action_spacer, miqu::LayoutParams(0, kCmdBtnH, 1.0f));

    // 3d. Right-side View controls (Sort, View, Preview)
    make_cmd_label_btn(m_sort_btn, m_sort_icon, m_sort_lbl, &m_sort_chev, CommandIconKind::Sort,
                       "Sort", "Sort Items", "", false, [this]() {
        show_sort_menu();
    });
    make_cmd_label_btn(m_view_mode_btn, m_view_mode_icon, m_view_mode_lbl, &m_view_mode_chev,
                       CommandIconKind::ViewMode, "View", "Change View Layout", "Ctrl+1 / 2 / 3", false, [this]() {
        show_view_menu();
    });

    m_preview_icon = std::make_shared<PreviewToggleIconView>([this]() {
        return m_explorer && m_explorer->is_preview_visible();
    });
    m_preview_label = miqu::TextViewBuilder::create()
        ->text("Preview")
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface_variant)
        ->build();

    auto preview_content = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->padding(10, 0)
        ->spacing(6)
        ->gravity(miqu::Gravity::CenterVertical)
        ->addView(m_preview_icon, miqu::LayoutParams(20, 20, miqu::Gravity::CenterVertical))
        ->addView(m_preview_label, miqu::LayoutParams(WRAP_CONTENT, WRAP_CONTENT, miqu::Gravity::CenterVertical))
        ->build();
    preview_content->set_layout_params(miqu::LayoutParams(WRAP_CONTENT, MATCH_PARENT, miqu::Gravity::Center));

    m_preview_btn = miqu::HoverCardViewBuilder::create()
        ->cornerRadius(btn_rad)
        ->elevation(0)
        ->defaultBackground(miqu::Color::transparent())
        ->tooltip("Toggle Preview Pane")
        ->tooltipShortcut("Alt+P")
        ->addView(preview_content)
        ->build();
    m_preview_btn->set_focusable(false);
    m_preview_btn->set_on_click_listener([this]() {
        if (m_explorer) m_explorer->toggle_preview();
        sync_header_and_ribbon();
    });
    m_preview_btn->set_layout_params(miqu::LayoutParams(WRAP_CONTENT, kCmdBtnH, miqu::Gravity::CenterVertical));
    m_action_ribbon->add_view(m_preview_btn);

    auto action_divider = miqu::DividerViewBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    root->add_view(action_divider, miqu::LayoutParams(MATCH_PARENT, 1));

    // 4. Shared miqufiles ExplorerView (Places sidebar + Content + Preview pane)
    m_explorer = std::make_shared<miqu::ExplorerView>(m_initial_dir.string(), false);
    m_explorer->set_explorer_window(m_window);
    m_explorer->set_view_mode(miqu::ExplorerViewMode::List);
    m_explorer->set_preview_visible(true);
    m_explorer->set_layout_params(miqu::LayoutParams(MATCH_PARENT, 0, 1.0f));

    miqu::PickerConfig pcfg;
    pcfg.enabled = true;
    pcfg.allow_multiple = (m_req.multiple && m_req.mode == ChooserMode::OpenFile);
    pcfg.directory_only = m_req.directory;
    pcfg.filter = [this](const fs::path& p, bool is_dir) {
        if (is_dir) return true;
        return matches_active_filter(p.filename().string());
    };
    pcfg.on_activate = [this](const std::vector<fs::path>& paths) {
        if (paths.empty()) return;
        if (m_req.mode == ChooserMode::SaveFile && m_filename_edit) {
            m_filename_edit->set_text(paths.front().filename().string());
        }
        on_accept_clicked();
    };
    m_explorer->set_picker_mode(std::move(pcfg));

    m_explorer->set_on_state_changed([this]() {
        m_confirm_overwrite = false;
        sync_header_and_ribbon();
        update_status_and_buttons();
    });
    m_explorer->set_on_selection_changed([this]() {
        m_confirm_overwrite = false;
        if (m_req.mode == ChooserMode::SaveFile && m_filename_edit && m_explorer) {
            auto items = m_explorer->get_selected_items();
            if (items.size() == 1 && !items.front()->is_dir) {
                m_filename_edit->set_text(items.front()->title);
            }
        }
        sync_header_and_ribbon();
        update_status_and_buttons();
    });

    root->add_view(m_explorer);

    auto footer_divider = miqu::DividerViewBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    root->add_view(footer_divider, miqu::LayoutParams(MATCH_PARENT, 1));

    // 5. SaveFile filename row (when applicable)
    if (m_req.mode == ChooserMode::SaveFile) {
        auto save_row = miqu::LinearLayoutBuilder::create()
            ->orientation(miqu::Orientation::Horizontal)
            ->padding(12, 8, 12, 0)
            ->spacing(8)
            ->gravity(miqu::Gravity::CenterVertical)
            ->build();
        save_row->set_layout_params(miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        auto name_lbl = std::make_shared<miqu::TextView>("Name:");
        name_lbl->set_layout_params(miqu::LayoutParams(54, 32));
        save_row->add_view(name_lbl);

        m_filename_edit = std::make_shared<miqu::EditText>();
        m_filename_edit->set_text(m_req.current_name.empty() ? "Untitled" : m_req.current_name);
        m_filename_edit->set_hint("File name...");
        m_filename_edit->set_layout_params(miqu::LayoutParams(0, 32, 1.0f));
        m_filename_edit->set_on_text_changed_listener([this](std::shared_ptr<miqu::EditText>, const std::string&) {
            m_confirm_overwrite = false;
            update_status_and_buttons();
        });
        m_filename_edit->set_on_submit_listener([this](const std::string&) {
            on_accept_clicked();
        });
        save_row->add_view(m_filename_edit);

        root->add_view(save_row);
    }

    // 6. Footer bar: Status + Filter selector + Cancel / Accept
    auto footer = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->padding(12, 8, 12, 10)
        ->spacing(8)
        ->gravity(miqu::Gravity::CenterVertical)
        ->build();
    footer->set_layout_params(miqu::LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_status_label = std::make_shared<miqu::TextView>("");
    m_status_label->set_layout_params(miqu::LayoutParams(0, 34, 1.0f));
    footer->add_view(m_status_label);

    if (!m_req.filters.empty()) {
        std::string flabel = "Filter: ";
        if (m_active_filter_idx >= 0 && static_cast<size_t>(m_active_filter_idx) < m_req.filters.size()) {
            flabel += m_req.filters[static_cast<size_t>(m_active_filter_idx)].name;
        } else {
            flabel += "All Files";
        }
        m_filter_btn = std::make_shared<miqu::Button>(flabel);
        m_filter_btn->set_outlined(true);
        m_filter_btn->set_focusable(false);
        m_filter_btn->set_layout_params(miqu::LayoutParams(WRAP_CONTENT, 34));
        m_filter_btn->set_on_click_listener([this]() {
            if (m_req.filters.empty()) return;
            if (m_active_filter_idx < 0) {
                m_active_filter_idx = 0;
            } else if (static_cast<size_t>(m_active_filter_idx + 1) < m_req.filters.size()) {
                m_active_filter_idx++;
            } else {
                m_active_filter_idx = -1;
            }
            std::string label = "Filter: ";
            label += (m_active_filter_idx >= 0)
                         ? m_req.filters[static_cast<size_t>(m_active_filter_idx)].name
                         : "All Files";
            m_filter_btn->set_text(label);
            if (m_explorer) m_explorer->refresh_filter();
        });
        footer->add_view(m_filter_btn);
    }

    auto cancel_btn = std::make_shared<miqu::Button>("Cancel");
    cancel_btn->set_outlined(true);
    cancel_btn->set_focusable(false);
    cancel_btn->set_layout_params(miqu::LayoutParams(96, 34));
    cancel_btn->set_on_click_listener([this]() { on_cancel_clicked(); });
    footer->add_view(cancel_btn);

    std::string accept_txt = m_req.accept_label;
    if (accept_txt.empty()) {
        if (m_req.mode == ChooserMode::SaveFile || m_req.mode == ChooserMode::SaveFiles) {
            accept_txt = "Save";
        } else if (m_req.directory) {
            accept_txt = "Select";
        } else {
            accept_txt = "Open";
        }
    }
    m_accept_btn = std::make_shared<miqu::Button>(accept_txt);
    m_accept_btn->set_primary(true);
    m_accept_btn->set_focusable(false);
    m_accept_btn->set_layout_params(miqu::LayoutParams(108, 34));
    m_accept_btn->set_on_click_listener([this]() { on_accept_clicked(); });
    footer->add_view(m_accept_btn);

    root->add_view(footer);

    // Keyboard routing matching miqufiles (focus ring strictly bound to ExplorerView pillars)
    m_window->set_on_shortcut([this](const miqu::KeyPressEvent& ev) -> bool {
        if (!ev.pressed || !m_explorer) return false;

        if (ev.has_ctrl() && (ev.keysym == XKB_KEY_f || ev.keysym == XKB_KEY_F)) {
            if (m_search_view) {
                if (m_search_view->is_focused()) {
                    m_search_view->set_focused(false);
                    m_window->clear_focus();
                } else {
                    m_search_view->set_focused(true);
                    m_window->set_focused_view(m_search_view.get());
                }
                return true;
            }
        }
        if (ev.has_ctrl() && (ev.keysym == XKB_KEY_l || ev.keysym == XKB_KEY_L)) {
            if (m_path_edit) {
                m_path_edit->set_focusable(true);
                m_path_edit->set_editable(true);
                m_path_edit->set_focused(true);
                m_path_edit->select_all();
                m_window->set_focused_view(m_path_edit.get());
                return true;
            }
        }
        if (ev.has_ctrl() && (ev.keysym == XKB_KEY_h || ev.keysym == XKB_KEY_H)) {
            m_explorer->set_show_hidden(!m_explorer->get_show_hidden());
            sync_header_and_ribbon();
            return true;
        }
        if (ev.has_alt() && (ev.keysym == XKB_KEY_p || ev.keysym == XKB_KEY_P)) {
            m_explorer->toggle_preview();
            sync_header_and_ribbon();
            return true;
        }

        if (m_search_view && m_search_view->is_focused()) {
            if (ev.keysym == XKB_KEY_Escape) {
                m_search_view->set_query("");
                m_search_view->set_focused(false);
                m_window->clear_focus();
                m_explorer->set_search_query("");
                return true;
            }
            return false;
        }

        auto* focused = m_window->get_focused_view();
        if (focused && ((m_path_edit && focused == m_path_edit.get()) ||
                        (m_filename_edit && focused == m_filename_edit.get()))) {
            if (ev.keysym == XKB_KEY_Escape) {
                m_window->clear_focus();
                return true;
            }
            return false;
        }

        if (m_explorer->is_inline_renaming()) {
            return false;
        }

        if (m_explorer->handle_key(ev)) {
            sync_header_and_ribbon();
            update_status_and_buttons();
            return true;
        }
        return false;
    });

    m_window->set_content_view(root);
    sync_header_and_ribbon();
    update_status_and_buttons();
}

void FileChooserWindow::show() {
    if (m_window && m_window->init()) {
        m_window->show();
    } else {
        finish_with_result(FileChooserResult{2, {}, -1});
    }
}

void FileChooserWindow::close_from_portal() {
    m_finished = true;
    if (m_window) {
        m_window->close();
    }
}

void FileChooserWindow::sync_header_and_ribbon() {
    auto config = miqu::Config::get();
    if (!config || !m_explorer) return;

    if (m_path_edit && !m_path_edit->is_editable()) {
        m_path_edit->set_text(m_explorer->get_current_dir().string());
    }

    auto set_btn = [](const std::shared_ptr<miqu::HoverCardView>& btn,
                      const std::shared_ptr<CommandIconView>& icon, bool enabled) {
        if (btn) btn->set_enabled(enabled);
        if (icon) icon->set_enabled(enabled);
    };

    set_btn(m_back_btn, m_back_icon, m_explorer->can_navigate_back());
    set_btn(m_fwd_btn, m_fwd_icon, m_explorer->can_navigate_forward());
    set_btn(m_up_btn, m_up_icon, m_explorer->can_navigate_up());

    bool can_create = m_explorer->can_create_in_current_dir();
    bool has_sel = m_explorer->has_selection();
    bool can_rename = (m_explorer->get_selection_count() == 1);
    bool can_paste = m_explorer->can_paste();

    set_btn(m_new_btn, m_new_icon, can_create);
    if (m_new_chev) m_new_chev->set_enabled(can_create);
    if (m_new_lbl) {
        m_new_lbl->set_text_color(can_create ? config->colors.on_surface
                                             : config->colors.on_surface_variant.with_alpha(0.32f));
    }

    set_btn(m_cut_btn, m_cut_icon, has_sel);
    set_btn(m_copy_btn, m_copy_icon, has_sel);
    set_btn(m_paste_btn, m_paste_icon, can_paste);
    set_btn(m_rename_btn, m_rename_icon, can_rename);
    set_btn(m_trash_btn, m_trash_icon, has_sel);

    if (m_sort_btn) {
        const char* sort_name = "Name";
        switch (m_explorer->get_sort_field()) {
            case miqu::SortField::Name: sort_name = "Name"; break;
            case miqu::SortField::Modified: sort_name = "Modified"; break;
            case miqu::SortField::Type: sort_name = "Kind"; break;
            case miqu::SortField::Size: sort_name = "Size"; break;
        }
        std::string tip = std::string("Sort by ") + sort_name +
                          (m_explorer->is_sort_ascending() ? " (Ascending)" : " (Descending)");
        m_sort_btn->set_tooltip(tip);
    }
    if (m_sort_lbl) m_sort_lbl->set_text_color(config->colors.on_surface_variant);

    if (m_view_mode_btn) {
        const char* mode_name = "Grid";
        if (m_explorer->get_view_mode() == miqu::ExplorerViewMode::List) mode_name = "List";
        else if (m_explorer->get_view_mode() == miqu::ExplorerViewMode::Details) mode_name = "Details";
        m_view_mode_btn->set_tooltip(std::string("View: ") + mode_name);
    }
    if (m_view_mode_lbl) m_view_mode_lbl->set_text_color(config->colors.on_surface_variant);

    if (m_preview_btn) {
        bool pv = m_explorer->is_preview_visible();
        if (m_preview_label) {
            m_preview_label->set_text_color(pv ? config->colors.primary
                                               : config->colors.on_surface_variant);
        }
        if (m_preview_icon) m_preview_icon->request_redraw();
    }

    if (m_action_ribbon) m_action_ribbon->request_redraw();
}

void FileChooserWindow::show_view_menu() {
    if (!m_explorer || !m_view_mode_btn) return;
    auto mode = m_explorer->get_view_mode();

    auto builder = miqu::ActionMenuBuilder::create()
        ->minWidth(210)
        ->maxVisibleItems(10)
        ->itemHeight(34)
        ->section("Layout")
        ->radio("Details", 1, mode == miqu::ExplorerViewMode::Details, [this](bool) {
            if (m_explorer) m_explorer->set_view_mode(miqu::ExplorerViewMode::Details);
            sync_header_and_ribbon();
        })
        ->radio("Grid", 1, mode == miqu::ExplorerViewMode::Grid, [this](bool) {
            if (m_explorer) m_explorer->set_view_mode(miqu::ExplorerViewMode::Grid);
            sync_header_and_ribbon();
        })
        ->radio("List", 1, mode == miqu::ExplorerViewMode::List, [this](bool) {
            if (m_explorer) m_explorer->set_view_mode(miqu::ExplorerViewMode::List);
            sync_header_and_ribbon();
        })
        ->separator()
        ->checkable("Show Hidden Files", m_explorer->get_show_hidden(), [this](bool checked) {
            if (m_explorer) m_explorer->set_show_hidden(checked);
            sync_header_and_ribbon();
        })
        ->checkable("Preview Pane", m_explorer->is_preview_visible(), [this](bool checked) {
            if (m_explorer) m_explorer->set_preview_visible(checked);
            sync_header_and_ribbon();
        });

    m_popup_menu = builder->build();
    if (m_popup_menu) {
        m_popup_menu->show_as_dropdown(m_view_mode_btn, miqu::PopupGravity::BottomStart, 0, 4);
    }
}

void FileChooserWindow::show_sort_menu() {
    if (!m_explorer || !m_sort_btn) return;
    m_popup_menu = m_explorer->build_sort_menu();
    if (m_popup_menu) {
        m_popup_menu->show_as_dropdown(m_sort_btn, miqu::PopupGravity::BottomStart, 0, 4);
    }
}

void FileChooserWindow::update_status_and_buttons() {
    if (!m_status_label || !m_explorer) return;

    if (m_confirm_overwrite) {
        m_status_label->set_text("File exists — click Save again to overwrite");
        return;
    }

    const fs::path cur_dir = m_explorer->get_current_dir();

    if (m_req.mode == ChooserMode::SaveFile) {
        std::string fname = m_filename_edit ? m_filename_edit->get_text() : "";
        if (fname.empty()) {
            m_status_label->set_text("Enter a file name");
        } else {
            m_status_label->set_text("Save to: " + (cur_dir / fname).filename().string());
        }
        return;
    }

    if (m_req.mode == ChooserMode::SaveFiles) {
        m_status_label->set_text("Destination: " + cur_dir.string());
        return;
    }

    auto items = m_explorer->get_selected_items();
    if (m_req.directory) {
        size_t dir_count = 0;
        for (const auto& it : items) {
            if (it->is_dir) dir_count++;
        }
        m_status_label->set_text(
            dir_count > 0
                ? (std::to_string(dir_count) + " folder selected")
                : ("Current: " + cur_dir.filename().string()));
    } else if (items.empty()) {
        m_status_label->set_text("Select a file");
    } else {
        m_status_label->set_text(std::to_string(items.size()) + " selected");
    }
}

void FileChooserWindow::on_accept_clicked() {
    if (m_finished || !m_explorer) return;

    const fs::path cur_dir = m_explorer->get_current_dir();
    FileChooserResult res;
    res.response = 0;
    res.selected_filter_index = m_active_filter_idx;

    if (m_req.mode == ChooserMode::SaveFile) {
        std::string fname = m_filename_edit ? m_filename_edit->get_text() : "";
        if (fname.empty()) return;

        fs::path target = fs::path(fname).is_absolute() ? fs::path(fname) : (cur_dir / fname);
        std::error_code ec;
        if (fs::exists(target, ec) && !fs::is_directory(target, ec) && !m_confirm_overwrite) {
            m_confirm_overwrite = true;
            update_status_and_buttons();
            return;
        }
        if (fs::is_directory(target, ec)) {
            m_explorer->navigate_to_dir(target, true);
            return;
        }
        res.uris.push_back(path_to_file_uri(target));
        finish_with_result(std::move(res));
        return;
    }

    auto selected = m_explorer->get_selected_items();

    if (m_req.mode == ChooserMode::SaveFiles) {
        fs::path target_dir = cur_dir;
        if (selected.size() == 1 && selected.front()->is_dir) {
            target_dir = selected.front()->path;
        }
        for (const auto& f : m_req.files) {
            fs::path fname = fs::path(f).filename();
            res.uris.push_back(path_to_file_uri(target_dir / fname));
        }
        if (res.uris.empty()) {
            res.uris.push_back(path_to_file_uri(target_dir));
        }
        finish_with_result(std::move(res));
        return;
    }

    if (m_req.directory) {
        if (selected.empty()) {
            res.uris.push_back(path_to_file_uri(cur_dir));
        } else {
            for (const auto& it : selected) {
                if (it->is_dir) {
                    res.uris.push_back(path_to_file_uri(it->path));
                }
            }
        }
        if (!res.uris.empty()) {
            finish_with_result(std::move(res));
        }
        return;
    }

    // OpenFile: if a single directory is selected, enter it instead
    if (selected.size() == 1 && selected.front()->is_dir) {
        m_explorer->navigate_to_dir(selected.front()->path, true);
        return;
    }

    for (const auto& it : selected) {
        if (!it->is_dir) {
            res.uris.push_back(path_to_file_uri(it->path));
        }
    }

    if (!res.uris.empty()) {
        finish_with_result(std::move(res));
    } else if (m_status_label) {
        m_status_label->set_text("Select a file first");
    }
}

void FileChooserWindow::on_cancel_clicked() {
    if (!m_finished) {
        finish_with_result(FileChooserResult{1, {}, -1});
    }
}

void FileChooserWindow::finish_with_result(FileChooserResult result) {
    if (m_finished) return;
    m_finished = true;

    auto cb = std::move(m_on_result);
    if (m_window) {
        m_window->set_on_close(nullptr);
        m_window->close();
    }
    if (cb) {
        cb(std::move(result));
    }
}

bool FileChooserWindow::matches_active_filter(const std::string& filename) const {
    if (m_active_filter_idx < 0 || static_cast<size_t>(m_active_filter_idx) >= m_req.filters.size()) {
        return true;
    }
    const auto& filter = m_req.filters[static_cast<size_t>(m_active_filter_idx)];
    if (filter.rules.empty()) return true;

    std::string lower = to_lower(filename);
    for (const auto& rule : filter.rules) {
        if (rule.pattern == "*" || rule.pattern == "*/*") return true;
        if (rule.type == 0) {
            if (fnmatch(rule.pattern.c_str(), filename.c_str(), FNM_CASEFOLD) == 0) {
                return true;
            }
        } else if (rule.type == 1) {
            if (match_mime_pattern(to_lower(rule.pattern), lower)) {
                return true;
            }
        }
    }
    return false;
}

std::string FileChooserWindow::path_to_file_uri(const fs::path& p) {
    std::string s = p.string();
    std::ostringstream oss;
    oss << "file://";
    for (unsigned char c : s) {
        if (std::isalnum(c) || c == '/' || c == '-' || c == '_' || c == '.' || c == '~') {
            oss << static_cast<char>(c);
        } else {
            oss << '%' << std::uppercase << std::hex << std::setw(2) << std::setfill('0')
                << static_cast<unsigned int>(c) << std::nouppercase << std::dec;
        }
    }
    return oss.str();
}

} // namespace miqu_portal
