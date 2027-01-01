#include "notepad_app.hpp"
#include <cstdio>
#include <miqutoolkit/system/portal_file_chooser.hpp>
#include <xkbcommon/xkbcommon-keysyms.h>
#include <fstream>
#include <sstream>
#include <iostream>
#include <filesystem>
#include <algorithm>
#include <thread>
#include <unistd.h>

namespace miqu {

namespace fs = std::filesystem;

namespace {

constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);
constexpr int kToolbarItemH = 28;

int get_btn_radius(const std::shared_ptr<Config>& config) {
    return config ? std::max(0, config->metrics.corner_radius - 6) : 6;
}

} // namespace

NotepadApp::NotepadApp(std::shared_ptr<AppEngine> engine, const std::string& initial_file)
    : m_engine(std::move(engine)), m_initial_file_path(initial_file) {}

bool NotepadApp::init() {
    if (!m_engine) return false;

    // 1. Resolve canonical configuration path
    std::string user_conf = FsUtils::get_user_config_file("miqunotepad");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqunotepad");

    // Load custom application options
    load_config_options(target_conf);

    // 2. Setup user interface
    setup_ui();

    // 3. Build window
    m_window = WindowBuilder::create()
        ->title("Notepad")
        ->appId("miqunotepad")
        ->role(WindowRole::Toplevel)
        ->preferredSize(m_app_config.window_width, m_app_config.window_height)
        ->keyboardInteractive(true)
        ->contentView(m_root_layout)
        ->onClose([this]() {
            request_quit();
        })
        ->onShortcut([this](const KeyPressEvent& ev) -> bool {
            return handle_key_press(ev);
        })
        ->build();

    if (!m_window) {
        std::cerr << "[miqunotepad] Failed to create window.\n";
        return false;
    }

    m_engine->register_window(m_window);

    // Initial file load or blank document
    if (!m_initial_file_path.empty()) {
        std::string expanded = FsUtils::expand_user_path(m_initial_file_path);
        if (fs::exists(expanded)) {
            open_file(expanded);
        } else {
            m_current_file_path = expanded;
            m_editor->clear();
            m_is_modified = false;
            update_title_and_stats();
            update_status("New file: " + expanded);
        }
    } else {
        new_document();
    }

    sync_theme();
    m_editor->set_focused(true);

    return true;
}

void NotepadApp::load_config_options(const std::string& conf_path) {
    if (conf_path.empty() || !fs::exists(conf_path)) return;
    std::ifstream file(conf_path);
    if (!file.is_open()) return;

    std::string line;
    while (std::getline(file, line)) {
        size_t hash_pos = line.find('#');
        if (hash_pos != std::string::npos) line = line.substr(0, hash_pos);
        size_t semi_pos = line.find(';');
        if (semi_pos != std::string::npos) line = line.substr(0, semi_pos);

        auto trim = [](std::string s) -> std::string {
            while (!s.empty() && (s.front() == ' ' || s.front() == '\t' || s.front() == '\r')) s.erase(s.begin());
            while (!s.empty() && (s.back() == ' ' || s.back() == '\t' || s.back() == '\r')) s.pop_back();
            return s;
        };
        line = trim(line);
        if (line.empty() || line.front() == '[') continue;

        size_t eq = line.find('=');
        if (eq == std::string::npos) continue;

        std::string key = trim(line.substr(0, eq));
        std::string val = trim(line.substr(eq + 1));

        if (key == "window_width") {
            try { m_app_config.window_width = std::stoi(val); } catch (const std::exception& e) { std::fprintf(stderr, "[notepad_app] Ignored error: %s\n", e.what()); }
        } else if (key == "window_height") {
            try { m_app_config.window_height = std::stoi(val); } catch (const std::exception& e) { std::fprintf(stderr, "[notepad_app] Ignored error: %s\n", e.what()); }
        } else if (key == "font_family") {
            if (!val.empty()) m_app_config.font_family = val;
        } else if (key == "font_size") {
            try { m_app_config.font_size = std::stoi(val); } catch (const std::exception& e) { std::fprintf(stderr, "[notepad_app] Ignored error: %s\n", e.what()); }
        } else if (key == "show_status_bar") {
            m_app_config.show_status_bar = (val == "true" || val == "1" || val == "yes");
        } else if (key == "word_wrap") {
            m_app_config.word_wrap = (val == "true" || val == "1" || val == "yes");
        } else if (key == "show_line_numbers") {
            m_app_config.show_line_numbers = (val == "true" || val == "1" || val == "yes");
        }
    }
}

void NotepadApp::setup_ui() {
    auto config = Config::get();
    const int btn_rad = get_btn_radius(config);

    m_root_layout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(0)
        ->backgroundColor(Color::transparent())
        ->build();

    // 1. Top Bar (shared AppHeaderBar)
    m_header_bar = std::make_shared<AppHeaderBar>("accessories-text-editor", "Untitled", "Quit Notepad");
    m_header_bar->set_subtitle("[Untitled document]");
    m_header_bar->set_on_close([this]() {
        request_quit();
    });
    m_root_layout->add_view(m_header_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_top_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_top_divider, LayoutParams(MATCH_PARENT, 1));

    // 2. Action Ribbon (File | Undo/Redo | Cut/Copy/Paste/SelectAll | Word Wrap / Line Numbers)
    m_action_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 5, 12, 5)
        ->spacing(4)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_action_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto make_action_btn = [&](const std::string& icon_name, const std::string& tooltip,
                               const std::string& shortcut, std::function<void()> on_click) {
        auto btn = ImageButtonBuilder::create()
            ->icon(icon_name)
            ->iconSize(18)
            ->circle(false)
            ->cornerRadius(btn_rad)
            ->backgroundColor(Color::transparent())
            ->hoverColor(config->colors.surface_variant.with_alpha(0.50f))
            ->tooltip(tooltip)
            ->tooltipShortcut(shortcut)
            ->onClick(std::move(on_click))
            ->build();
        btn->set_focusable(false);
        m_action_bar->add_view(btn, LayoutParams(32, kToolbarItemH, Gravity::CenterVertical));
        return btn;
    };

    auto make_sep = [&](std::shared_ptr<DividerView>& sep_out) {
        sep_out = DividerViewBuilder::create()
            ->orientation(Orientation::Vertical)
            ->thickness(1)
            ->color(config->colors.outline.with_alpha(0.25f))
            ->build();
        sep_out->set_margin(4, 0, 4, 0);
        m_action_bar->add_view(sep_out, LayoutParams(1, 18, Gravity::CenterVertical));
    };

    m_new_btn = make_action_btn("document-new", "New File", "Ctrl+N", [this]() {
        confirm_discard_then([this]() { new_document(); });
    });
    m_open_btn = make_action_btn("document-open", "Open File", "Ctrl+O", [this]() {
        confirm_discard_then([this]() { open_with_portal(); });
    });
    m_save_btn = make_action_btn("document-save", "Save File", "Ctrl+S", [this]() {
        save_file();
    });
    m_save_as_btn = make_action_btn("document-save-as", "Save As", "Ctrl+Shift+S", [this]() {
        save_with_portal();
    });
    m_open_with_btn = make_action_btn("system-run", "Open With Other App", "", [this]() {
        if (m_current_file_path.empty()) {
            update_status("Save file first to open in another app");
            return;
        }
        m_open_with_menu = FileOpener::build_open_with_menu(m_current_file_path, "miqunotepad.desktop");
        m_open_with_menu->show_as_dropdown(m_open_with_btn, PopupGravity::BottomStart, 0, 4);
    });

    make_sep(m_action_sep);

    m_undo_btn = make_action_btn("edit-undo", "Undo", "Ctrl+Z", [this]() {
        if (m_editor && m_editor->undo()) {
            update_status("Undone");
        }
    });
    m_redo_btn = make_action_btn("edit-redo", "Redo", "Ctrl+Y", [this]() {
        if (m_editor && m_editor->redo()) {
            update_status("Redone");
        }
    });

    make_sep(m_edit_sep);

    m_cut_btn = make_action_btn("edit-cut", "Cut", "Ctrl+X", [this]() {
        if (m_editor && m_editor->cut()) {
            update_status("Cut selection");
        }
    });
    m_copy_btn = make_action_btn("edit-copy", "Copy", "Ctrl+C", [this]() {
        if (m_editor && m_editor->copy()) {
            update_status("Copied selection");
        }
    });
    m_paste_btn = make_action_btn("edit-paste", "Paste", "Ctrl+V", [this]() {
        if (m_editor && m_editor->paste()) {
            update_status("Pasted");
        }
    });
    m_select_all_btn = make_action_btn("edit-select-all", "Select All", "Ctrl+A", [this]() {
        if (m_editor) {
            m_editor->set_focused(true);
            m_editor->select_all();
        }
    });

    make_sep(m_view_sep);

    m_wrap_btn = make_action_btn("format-justify-left", "Word Wrap", "Alt+Z", [this]() {
        toggle_word_wrap();
    });
    m_line_num_btn = make_action_btn("format-list-ordered", "Line Numbers", "Alt+L", [this]() {
        toggle_line_numbers();
    });
    m_read_mode_btn = make_action_btn("document-preview", "Reading Mode", "Ctrl+Shift+M", [this]() {
        toggle_reading_mode();
    });

    m_action_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_action_divider, LayoutParams(MATCH_PARENT, 1));

    // 3. Prompt Bar (Inline file path input for Open / Save As)
    m_prompt_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(8)
        ->gravity(Gravity::CenterVertical)
        ->build();
    m_prompt_bar->set_visibility(Visibility::Gone);

    m_prompt_label = TextViewBuilder::create("File:")
        ->bold(true)
        ->build();
    m_prompt_label->set_layout_params(LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));

    m_prompt_input = EditTextBuilder::create()
        ->hint("Enter file path...")
        ->editable(true)
        ->drawBackground(true)
        ->onSubmit([this](const std::string&) {
            handle_prompt_submit();
        })
        ->build();
    LayoutParams input_params(0, WRAP_CONTENT, 1.0f);
    input_params.gravity = Gravity::CenterVertical;
    m_prompt_input->set_layout_params(input_params);

    m_prompt_confirm_btn = ButtonBuilder::create()
        ->text("Open")
        ->primary(true)
        ->cornerRadius(btn_rad)
        ->build();
    m_prompt_confirm_btn->set_layout_params(LayoutParams(WRAP_CONTENT, kToolbarItemH, Gravity::CenterVertical));
    m_prompt_confirm_btn->set_on_click_listener([this]() {
        handle_prompt_submit();
    });

    m_prompt_cancel_btn = ButtonBuilder::create()
        ->text("Cancel")
        ->outlined(true)
        ->cornerRadius(btn_rad)
        ->build();
    m_prompt_cancel_btn->set_layout_params(LayoutParams(WRAP_CONTENT, kToolbarItemH, Gravity::CenterVertical));
    m_prompt_cancel_btn->set_on_click_listener([this]() {
        hide_prompt();
    });

    m_prompt_bar->add_view(m_prompt_label);
    m_prompt_bar->add_view(m_prompt_input);
    m_prompt_bar->add_view(m_prompt_confirm_btn);
    m_prompt_bar->add_view(m_prompt_cancel_btn);

    m_root_layout->add_view(m_prompt_bar);

    // 4. Scrollable Editor Area
    m_editor = EditTextBuilder::create()
        ->multiline(true)
        ->editable(true)
        ->wordWrap(m_app_config.word_wrap)
        ->showLineNumbers(m_app_config.show_line_numbers)
        ->fontFamily(m_app_config.font_family)
        ->fontSize(m_app_config.font_size)
        ->drawBackground(false)
        ->drawFocusRing(false)
        ->onContextMenu([this](int lx, int ly) {
            show_editor_context_menu(lx, ly);
        })
        ->build();
    m_editor->set_padding(18, 14, 18, 14);
    m_editor->set_on_text_changed_listener([this](auto, const std::string&) {
        m_is_modified = true;
        update_title_and_stats();
    });

    m_reader_view = std::make_shared<MarkdownView>();
    m_reader_view->set_on_status_listener([this](const std::string& msg) {
        update_status(msg);
    });
    m_reader_view->set_on_link_click_listener([this](const std::string& href) {
        if (href.empty()) return;
        if (href.front() == '#') {
            if (auto target = m_reader_view->find_anchor_view(href)) {
                // Clear focus from the clicked link so ScrollView's pending auto-scroll
                // to the newly focused view does not snap the viewport back on the next draw.
                if (m_window) m_window->clear_focus();
                if (m_scroll_view) {
                    Rect content_rect = m_scroll_view->get_content_rect(m_scroll_view->get_bounds());
                    Rect target_bounds = target->get_bounds();
                    if (content_rect.height > 0 && target_bounds.height > 0) {
                        constexpr int kAnchorTopPad = 16;
                        double delta = static_cast<double>(target_bounds.y - (content_rect.y + kAnchorTopPad));
                        m_scroll_view->set_scroll_y(m_scroll_view->get_scroll_y() + delta);
                    } else {
                        m_scroll_view->scroll_to_view(target.get());
                    }
                }
                if (m_window) m_window->schedule_redraw();
            } else {
                update_status("Section not found: " + href);
            }
            return;
        }
        bool has_scheme = (href.find("://") != std::string::npos) || (href.rfind("mailto:", 0) == 0);
        if (!has_scheme && !m_current_file_path.empty()) {
            fs::path candidate = fs::path(m_current_file_path).parent_path() / href;
            std::error_code ec;
            if (fs::exists(candidate, ec) && is_markdown_file(candidate.string())) {
                std::string target = candidate.lexically_normal().string();
                confirm_discard_then([this, target]() {
                    open_file(target);
                });
                return;
            }
        }
        std::string scheme;
        auto colon = href.find(':');
        if (colon != std::string::npos) {
            scheme = href.substr(0, colon);
            for (char& ch : scheme) ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
        }
        if (scheme == "http" || scheme == "https" || scheme == "mailto") {
            FileOpener::launch_xdg_open(href);
            update_status("Opened link: " + href);
        } else {
            update_status("Blocked unsupported link scheme: " + href);
        }
    });

    m_scroll_view = ScrollViewBuilder::create()
        ->contentView(m_editor)
        ->scrollbar(true)
        ->build();
    m_scroll_view->set_layout_params(LayoutParams(MATCH_PARENT, 0, 1.0f));

    m_root_layout->add_view(m_scroll_view);

    // 5. Bottom Status Bar
    m_status_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_status_divider, LayoutParams(MATCH_PARENT, 1));

    m_status_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 4, 12, 4)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();
    m_status_bar->set_layout_params(LayoutParams(MATCH_PARENT, 26));

    if (!m_app_config.show_status_bar) {
        m_status_divider->set_visibility(Visibility::Gone);
        m_status_bar->set_visibility(Visibility::Gone);
    }

    m_status_msg = TextViewBuilder::create("Ready")
        ->caption(true)
        ->muted(true)
        ->build();
    LayoutParams status_params(0, WRAP_CONTENT, 1.0f);
    status_params.gravity = Gravity::CenterVertical;
    m_status_msg->set_layout_params(status_params);

    m_stats_label = TextViewBuilder::create("1 lines | 0 chars | UTF-8")
        ->caption(true)
        ->muted(true)
        ->build();
    m_stats_label->set_layout_params(LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));

    m_status_bar->add_view(m_status_msg);
    m_status_bar->add_view(m_stats_label);

    m_root_layout->add_view(m_status_bar);
}

void NotepadApp::sync_theme() {
    auto config = Config::get();
    if (!config) return;

    const int btn_rad = get_btn_radius(config);
    const Color div_col = config->colors.outline.with_alpha(0.25f);

    if (m_root_layout) m_root_layout->set_background_color(Color::transparent());
    if (m_header_bar) m_header_bar->sync_theme();
    if (m_action_bar) m_action_bar->set_background_color(Color::transparent());

    for (const auto& btn : {m_new_btn, m_open_btn, m_save_btn, m_save_as_btn, m_open_with_btn,
                            m_undo_btn, m_redo_btn, m_cut_btn, m_copy_btn, m_paste_btn, m_select_all_btn}) {
        if (btn) {
            btn->set_background_color(Color::transparent());
            btn->set_hover_color(config->colors.surface_variant.with_alpha(0.50f));
            btn->set_corner_radius(btn_rad);
            btn->request_redraw();
        }
    }
    update_toggle_buttons();

    if (m_top_divider) m_top_divider->set_color(div_col);
    if (m_action_sep) m_action_sep->set_color(div_col);
    if (m_edit_sep) m_edit_sep->set_color(div_col);
    if (m_view_sep) m_view_sep->set_color(div_col);
    if (m_action_divider) m_action_divider->set_color(div_col);
    if (m_status_divider) m_status_divider->set_color(div_col);

    if (m_prompt_bar) {
        m_prompt_bar->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
    }
    if (m_prompt_label) {
        m_prompt_label->set_text_color(config->colors.on_surface);
    }
    if (m_prompt_confirm_btn) m_prompt_confirm_btn->request_redraw();
    if (m_prompt_cancel_btn) m_prompt_cancel_btn->request_redraw();

    if (m_status_bar) {
        m_status_bar->set_background_color(Color::transparent());
    }
    if (m_status_msg) {
        m_status_msg->set_text_color(config->colors.on_surface_variant);
    }
    if (m_stats_label) {
        m_stats_label->set_text_color(config->colors.on_surface_variant);
    }
    if (m_editor) {
        m_editor->set_text_color(config->colors.on_background);
    }
    if (m_reader_view) {
        m_reader_view->refresh_theme();
    }

    if (m_window) {
        m_window->schedule_redraw();
    }
}

void NotepadApp::request_quit() {
    confirm_discard_then([this]() {
        if (m_engine) m_engine->quit();
    });
}

void NotepadApp::confirm_discard_then(std::function<void()> next_action) {
    if (!m_is_modified || !m_window) {
        if (next_action) next_action();
        return;
    }

    auto cfg = Config::get();
    if (!cfg) {
        if (next_action) next_action();
        return;
    }

    if (m_confirm_popup) {
        m_confirm_popup->dismiss();
        m_confirm_popup.reset();
    }

    std::string fname = m_current_file_path.empty()
        ? "Untitled"
        : fs::path(m_current_file_path).filename().string();

    auto card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(18, 16, 18, 16)
        ->spacing(12)
        ->build();
    card->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                         static_cast<int>(LayoutDimension::WrapContent)));

    auto title = TextViewBuilder::create("Unsaved Changes")
        ->bold(true)
        ->textSize(cfg->metrics.font_size + 1)
        ->textColor(cfg->colors.on_surface)
        ->build();
    card->add_view(title, LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                       static_cast<int>(LayoutDimension::WrapContent)));

    auto msg = TextViewBuilder::create("Save changes to \"" + fname + "\" before continuing?")
        ->textSize(cfg->metrics.font_size - 1)
        ->textColor(cfg->colors.on_surface_variant)
        ->build();
    card->add_view(msg, LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                     static_cast<int>(LayoutDimension::WrapContent)));

    auto btn_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->gravity(Gravity::Right)
        ->backgroundColor(Color::transparent())
        ->build();

    auto cancel_btn = ButtonBuilder::create()
        ->text("Cancel")
        ->style(ButtonStyle::Outlined)
        ->onClick([this]() {
            if (m_confirm_popup) m_confirm_popup->dismiss();
        })
        ->build();
    btn_row->add_view(cancel_btn, LayoutParams(84, 30));

    auto discard_btn = ButtonBuilder::create()
        ->text("Discard")
        ->style(ButtonStyle::Outlined)
        ->onClick([this, next_action]() {
            if (m_confirm_popup) m_confirm_popup->dismiss();
            m_is_modified = false;
            if (next_action) next_action();
        })
        ->build();
    btn_row->add_view(discard_btn, LayoutParams(84, 30));

    auto save_btn = ButtonBuilder::create()
        ->text("Save")
        ->style(ButtonStyle::Primary)
        ->onClick([this, next_action]() {
            if (m_confirm_popup) m_confirm_popup->dismiss();
            if (!m_current_file_path.empty()) {
                if (save_file(m_current_file_path) && next_action) {
                    next_action();
                }
            } else {
                m_pending_after_save = next_action;
                save_with_portal();
            }
        })
        ->build();
    btn_row->add_view(save_btn, LayoutParams(84, 30));

    card->add_view(btn_row, LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                         static_cast<int>(LayoutDimension::WrapContent)));

    m_confirm_popup = PopupWindowBuilder::create()
        ->content(card)
        ->width(360)
        ->dismissOnOutsideClick(true)
        ->dismissOnEscape(true)
        ->build();
    m_confirm_popup->show_at_location(m_window.get(), m_window->get_width() / 2, m_window->get_height() / 2, Gravity::Center);
}

void NotepadApp::new_document() {
    m_current_file_path.clear();
    m_editor->clear();
    m_is_modified = false;
    m_edit_scroll_y = 0.0;
    m_reader_scroll_y = 0.0;
    set_reading_mode(false);
    hide_prompt();
    update_title_and_stats();
    update_status("New document");
    m_editor->set_focused(true);
    if (m_window) m_window->schedule_redraw();
}

void NotepadApp::show_open_prompt() {
    m_prompt_mode = PromptMode::Open;
    m_prompt_label->set_text("Open File:");
    m_prompt_confirm_btn->set_text("Open");
    m_prompt_input->set_text("");
    m_prompt_input->set_hint("e.g. ~/notes.txt or /path/to/file");
    m_prompt_bar->set_visibility(Visibility::Visible);
    m_prompt_input->set_focused(true);
    if (m_window) m_window->schedule_redraw();
}

void NotepadApp::show_save_prompt() {
    m_prompt_mode = PromptMode::SaveAs;
    m_prompt_label->set_text("Save As:");
    m_prompt_confirm_btn->set_text("Save");
    m_prompt_input->set_text(!m_current_file_path.empty() ? m_current_file_path : "~/Untitled.txt");
    m_prompt_input->set_hint("e.g. ~/document.txt");
    m_prompt_bar->set_visibility(Visibility::Visible);
    m_prompt_input->set_focused(true);
    if (m_window) m_window->schedule_redraw();
}

void NotepadApp::open_with_portal() {
    if (m_portal_picker_active) return;
    m_portal_picker_active = true;
    update_status("Opening file picker...");

    std::string current_dir;
    if (!m_current_file_path.empty()) {
        std::error_code ec;
        fs::path p = fs::path(FsUtils::expand_user_path(m_current_file_path)).parent_path();
        if (fs::exists(p, ec)) current_dir = p.string();
    }

    auto alive = m_alive;
    auto engine = m_engine;
    std::thread([this, alive, engine, current_dir]() {
        PortalPickResult res = PortalFileChooser::pick_open_file("Open File", current_dir);
        if (!engine || !alive || !*alive) return;
        engine->post([this, alive, res]() {
            if (!alive || !*alive) return;
            m_portal_picker_active = false;
            if (!res.available) {
                show_open_prompt();
                return;
            }
            if (res.accepted && !res.path.empty()) {
                open_file(res.path);
            } else {
                update_status("Ready");
            }
        });
    }).detach();
}

void NotepadApp::save_with_portal() {
    if (m_portal_picker_active) return;
    m_portal_picker_active = true;
    update_status("Opening save dialog...");

    std::string current_name = "Untitled.txt";
    std::string current_dir;
    if (!m_current_file_path.empty()) {
        fs::path p(FsUtils::expand_user_path(m_current_file_path));
        if (p.has_filename()) current_name = p.filename().string();
        std::error_code ec;
        if (p.has_parent_path() && fs::exists(p.parent_path(), ec)) {
            current_dir = p.parent_path().string();
        }
    }

    auto alive = m_alive;
    auto engine = m_engine;
    std::thread([this, alive, engine, current_name, current_dir]() {
        PortalPickResult res = PortalFileChooser::pick_save_file("Save File", current_name, current_dir);
        if (!engine || !alive || !*alive) return;
        engine->post([this, alive, res]() {
            if (!alive || !*alive) return;
            m_portal_picker_active = false;
            if (!res.available) {
                show_save_prompt();
                return;
            }
            if (res.accepted && !res.path.empty()) {
                if (save_file(res.path) && m_pending_after_save) {
                    auto cb = std::move(m_pending_after_save);
                    m_pending_after_save = nullptr;
                    cb();
                } else {
                    m_pending_after_save = nullptr;
                }
            } else {
                m_pending_after_save = nullptr;
                update_status("Ready");
            }
        });
    }).detach();
}

void NotepadApp::hide_prompt() {
    m_prompt_mode = PromptMode::None;
    m_prompt_bar->set_visibility(Visibility::Gone);
    m_editor->set_focused(true);
    if (m_window) m_window->schedule_redraw();
}

void NotepadApp::handle_prompt_submit() {
    std::string path = m_prompt_input->get_text();
    if (path.empty()) {
        update_status("Please provide a file path");
        return;
    }

    if (m_prompt_mode == PromptMode::Open) {
        if (open_file(path)) {
            hide_prompt();
        }
    } else if (m_prompt_mode == PromptMode::SaveAs) {
        if (save_file(path)) {
            hide_prompt();
        }
    }
}

bool NotepadApp::open_file(const std::string& path) {
    std::string expanded = FsUtils::expand_user_path(path);
    std::error_code ec;
    auto st = fs::status(expanded, ec);
    if (ec || !fs::is_regular_file(st)) {
        update_status("Cannot open non-regular or missing file: " + path);
        return false;
    }
    std::ifstream file(expanded, std::ios::in | std::ios::binary);
    if (!file.is_open()) {
        update_status("Error opening file: " + path);
        return false;
    }

    std::string content((std::istreambuf_iterator<char>(file)),
                         std::istreambuf_iterator<char>());
    file.close();

    m_current_file_path = expanded;
    m_editor->set_text(std::move(content));
    m_is_modified = false;
    m_edit_scroll_y = 0.0;
    m_reader_scroll_y = 0.0;
    set_reading_mode(is_markdown_file(expanded));
    update_title_and_stats();
    std::string fname = fs::path(expanded).filename().string();
    update_status("Opened " + fname + (m_reading_mode ? " (Reading Mode)" : ""));
    if (m_window) m_window->schedule_redraw();
    return true;
}

bool NotepadApp::save_file(const std::string& path) {
    std::string target = path.empty() ? m_current_file_path : path;
    if (target.empty()) {
        save_with_portal();
        return false;
    }

    std::string expanded = FsUtils::expand_user_path(target);
    std::string tmp_path = expanded + ".tmp." + std::to_string(::getpid());
    std::error_code ec;
    {
        std::ofstream file(tmp_path, std::ios::out | std::ios::binary | std::ios::trunc);
        if (!file.is_open()) {
            update_status("Error saving file: " + target);
            return false;
        }
        const std::string& content = m_editor->get_text();
        file.write(content.data(), static_cast<std::streamsize>(content.size()));
        file.flush();
        if (!file.good()) {
            file.close();
            fs::remove(tmp_path, ec);
            update_status("Error writing file: " + target);
            return false;
        }
    }
    fs::rename(tmp_path, expanded, ec);
    if (ec) {
        fs::remove(tmp_path, ec);
        update_status("Error committing saved file: " + target);
        return false;
    }

    m_current_file_path = expanded;
    m_is_modified = false;
    update_title_and_stats();
    std::string fname = fs::path(expanded).filename().string();
    update_status("Saved " + fname);
    if (m_window) m_window->schedule_redraw();
    return true;
}

void NotepadApp::update_title_and_stats() {
    std::string fname = m_current_file_path.empty() ? "Untitled" : fs::path(m_current_file_path).filename().string();
    std::string mod_prefix = m_is_modified ? "*" : "";

    std::string win_title = mod_prefix + fname + " - Notepad";
    if (m_window) {
        m_window->set_title(win_title);
    }

    if (m_header_bar) {
        m_header_bar->set_title(fname + (m_is_modified ? " *" : ""));
        m_header_bar->set_subtitle(!m_current_file_path.empty() ? m_current_file_path : "[Untitled document]");
    }

    if (m_stats_label && m_editor) {
        const std::string& text = m_editor->get_text();
        int lines = 1;
        for (char c : text) {
            if (c == '\n') lines++;
        }
        int chars = static_cast<int>(text.size());
        std::string mode_str = m_reading_mode ? "Read" : (m_app_config.word_wrap ? "Wrap" : "No Wrap");
        m_stats_label->set_text(std::to_string(lines) + " lines | " + std::to_string(chars) + " chars | " + mode_str + " | UTF-8");
    }

    if (m_window) {
        m_window->schedule_redraw();
    }
}

void NotepadApp::update_toggle_buttons() {
    auto config = Config::get();
    if (!config) return;
    const int btn_rad = get_btn_radius(config);
    auto style_toggle = [&](const std::shared_ptr<ImageButton>& btn, bool active) {
        if (!btn) return;
        btn->set_background_color(active ? config->colors.primary.with_alpha(0.22f) : Color::transparent());
        btn->set_hover_color(active ? config->colors.primary.with_alpha(0.34f) : config->colors.surface_variant.with_alpha(0.50f));
        btn->set_corner_radius(btn_rad);
        btn->request_redraw();
    };
    style_toggle(m_wrap_btn, m_app_config.word_wrap);
    style_toggle(m_line_num_btn, m_app_config.show_line_numbers);
    style_toggle(m_read_mode_btn, m_reading_mode);
}

bool NotepadApp::is_markdown_file(const std::string& path) const {
    if (path.empty()) return false;
    std::string ext = fs::path(path).extension().string();
    std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return ext == ".md" || ext == ".markdown";
}

void NotepadApp::toggle_reading_mode() {
    set_reading_mode(!m_reading_mode);
}

void NotepadApp::set_reading_mode(bool enabled) {
    if (m_scroll_view) {
        if (m_reading_mode) {
            m_reader_scroll_y = m_scroll_view->get_scroll_y();
        } else {
            m_edit_scroll_y = m_scroll_view->get_scroll_y();
        }
    }

    m_reading_mode = enabled;

    const Visibility edit_vis = enabled ? Visibility::Gone : Visibility::Visible;
    for (const auto& view : std::initializer_list<std::shared_ptr<View>>{
             m_undo_btn, m_redo_btn, m_edit_sep,
             m_cut_btn, m_copy_btn, m_paste_btn, m_select_all_btn,
             m_view_sep, m_wrap_btn, m_line_num_btn}) {
        if (view) {
            view->set_visibility(edit_vis);
        }
    }

    if (m_scroll_view) {
        if (enabled && m_reader_view) {
            m_reader_view->set_base_dir(
                m_current_file_path.empty() ? "" : fs::path(m_current_file_path).parent_path().string());
            if (m_editor) {
                m_reader_view->set_markdown(m_editor->get_text());
                m_editor->set_focused(false);
            }
            m_scroll_view->set_content_view(m_reader_view);
            m_scroll_view->set_scroll_y(m_reader_scroll_y);
        } else if (m_editor) {
            m_scroll_view->set_content_view(m_editor);
            m_scroll_view->set_scroll_y(m_edit_scroll_y);
            m_editor->set_focused(true);
        }
    }

    update_toggle_buttons();
    update_title_and_stats();
    update_status(enabled ? "Reading mode" : "Edit mode");
    if (m_window) m_window->schedule_redraw();
}

void NotepadApp::toggle_word_wrap() {
    m_app_config.word_wrap = !m_app_config.word_wrap;
    if (m_editor) {
        m_editor->set_word_wrap(m_app_config.word_wrap);
    }
    update_toggle_buttons();
    update_title_and_stats();
    update_status(m_app_config.word_wrap ? "Word wrap enabled" : "Word wrap disabled");
}

void NotepadApp::toggle_line_numbers() {
    m_app_config.show_line_numbers = !m_app_config.show_line_numbers;
    if (m_editor) {
        m_editor->set_show_line_numbers(m_app_config.show_line_numbers);
    }
    update_toggle_buttons();
    update_status(m_app_config.show_line_numbers ? "Line numbers enabled" : "Line numbers disabled");
    if (m_window) m_window->schedule_redraw();
}

void NotepadApp::show_editor_context_menu(int lx, int ly) {
    if (!m_window || !m_editor) return;

    auto builder = PopupMenuBuilder::create()
        ->minWidth(200)
        ->itemHeight(32);

    builder->item("Undo", "edit-undo", "Ctrl+Z", [this]() {
        if (m_editor && m_editor->undo()) update_status("Undone");
    });
    builder->item("Redo", "edit-redo", "Ctrl+Y", [this]() {
        if (m_editor && m_editor->redo()) update_status("Redone");
    });
    builder->separator();
    builder->item("Cut", "edit-cut", "Ctrl+X", [this]() {
        if (m_editor && m_editor->cut()) update_status("Cut selection");
    });
    builder->item("Copy", "edit-copy", "Ctrl+C", [this]() {
        if (m_editor && m_editor->copy()) update_status("Copied selection");
    });
    builder->item("Paste", "edit-paste", "Ctrl+V", [this]() {
        if (m_editor && m_editor->paste()) update_status("Pasted");
    });
    builder->item("Delete", "edit-delete", "Del", [this]() {
        if (m_editor) {
            KeyPressEvent del_ev;
            del_ev.keysym = XKB_KEY_Delete;
            del_ev.pressed = true;
            m_editor->on_key(del_ev);
        }
    });
    builder->separator();
    builder->item("Select All", "edit-select-all", "Ctrl+A", [this]() {
        if (m_editor) {
            m_editor->set_focused(true);
            m_editor->select_all();
        }
    });
    builder->separator();
    builder->checkable("Word Wrap", m_app_config.word_wrap, [this](bool) {
        toggle_word_wrap();
    });
    builder->checkable("Line Numbers", m_app_config.show_line_numbers, [this](bool) {
        toggle_line_numbers();
    });

    m_context_menu = builder->build();
    m_context_menu->show_at_location(m_window.get(), lx, ly);
}

void NotepadApp::update_status(const std::string& msg) {
    if (m_status_msg) {
        m_status_msg->set_text(msg);
        if (m_window) m_window->schedule_redraw();
    }
}

bool NotepadApp::handle_key_press(const KeyPressEvent& ev) {
    if (!ev.pressed) return false;

    // 1. When prompt bar is active
    if (m_prompt_mode != PromptMode::None) {
        if (ev.keysym == XKB_KEY_Escape) {
            hide_prompt();
            return true;
        }
        if (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter) {
            handle_prompt_submit();
            return true;
        }
        return false;
    }

    // 2. Window Shortcuts
    if (ev.has_ctrl()) {
        if (ev.keysym == XKB_KEY_n || ev.keysym == XKB_KEY_N) {
            confirm_discard_then([this]() { new_document(); });
            return true;
        }
        if (!ev.has_shift() && (ev.keysym == XKB_KEY_o || ev.keysym == XKB_KEY_O)) {
            confirm_discard_then([this]() { open_with_portal(); });
            return true;
        }
        if (!ev.has_shift() && (ev.keysym == XKB_KEY_s || ev.keysym == XKB_KEY_S)) {
            save_file();
            return true;
        }
        if (ev.has_shift() && (ev.keysym == XKB_KEY_s || ev.keysym == XKB_KEY_S)) {
            save_with_portal();
            return true;
        }
        if (ev.has_shift() && (ev.keysym == XKB_KEY_m || ev.keysym == XKB_KEY_M)) {
            toggle_reading_mode();
            return true;
        }
        if (ev.keysym == XKB_KEY_q || ev.keysym == XKB_KEY_Q) {
            request_quit();
            return true;
        }
    }

    if (ev.has_alt() && !ev.has_ctrl()) {
        if (ev.keysym == XKB_KEY_z || ev.keysym == XKB_KEY_Z) {
            toggle_word_wrap();
            return true;
        }
        if (ev.keysym == XKB_KEY_l || ev.keysym == XKB_KEY_L) {
            toggle_line_numbers();
            return true;
        }
    }

    if (m_reading_mode && m_scroll_view && m_scroll_view->on_key(ev)) {
        return true;
    }

    return false;
}

} // namespace miqu
