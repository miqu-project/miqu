#include "reader_app.hpp"
#include <cstdio>

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <filesystem>
#include <iomanip>
#include <pulse/error.h>
#include <pulse/simple.h>
#include <sstream>
#include <unistd.h>
#include <xkbcommon/xkbcommon-keysyms.h>

namespace fs = std::filesystem;

namespace miqu {

namespace {

constexpr int kMatch = static_cast<int>(LayoutDimension::MatchParent);
constexpr int kWrap = static_cast<int>(LayoutDimension::WrapContent);

std::string format_file_size(uintmax_t bytes) {
    const char* units[] = {"B", "KB", "MB", "GB"};
    double val = static_cast<double>(bytes);
    int u = 0;
    while (val >= 1024.0 && u < 3) {
        val /= 1024.0;
        ++u;
    }
    std::ostringstream oss;
    if (u == 0) {
        oss << bytes << " " << units[u];
    } else {
        oss << std::fixed << std::setprecision(1) << val << " " << units[u];
    }
    return oss.str();
}

void spawn_xdg_open(const std::string& uri) {
    if (uri.empty()) return;
    std::string scheme;
    auto colon = uri.find(':');
    if (colon != std::string::npos) {
        scheme = uri.substr(0, colon);
        for (char& ch : scheme) ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    }
    if (scheme != "http" && scheme != "https" && scheme != "mailto") {
        return;
    }
    pid_t pid = ::fork();
    if (pid == 0) {
        ::setsid();
        ::execlp("xdg-open", "xdg-open", uri.c_str(), static_cast<char*>(nullptr));
        ::_exit(127);
    }
}

std::string expand_home_path(const std::string& raw) {
    if (raw.size() >= 2 && raw[0] == '~' && raw[1] == '/') {
        const char* home = std::getenv("HOME");
        if (home) return std::string(home) + raw.substr(1);
    }
    return raw;
}

} // namespace

ReaderApp::ReaderApp(std::shared_ptr<AppEngine> engine, std::string initial_pdf_path)
    : m_engine(std::move(engine)), m_current_path(std::move(initial_pdf_path)) {}

ReaderApp::~ReaderApp() {
    if (m_alive) m_alive->store(false);
    stop_speaking();
    if (m_search_timer_id != 0 && m_engine) {
        m_engine->cancel_delayed(m_search_timer_id);
        m_search_timer_id = 0;
    }
    m_search_gen.fetch_add(1);
    shutdown_worker();
}

void ReaderApp::setup_worker() {
    m_worker_thread = std::thread([this]() {
        while (true) {
            std::function<void()> task;
            {
                std::unique_lock<std::mutex> lock(m_work_mutex);
                m_work_cv.wait(lock, [this]() { return m_stop_worker || !m_work_queue.empty(); });
                if (m_stop_worker && m_work_queue.empty()) {
                    return;
                }
                task = std::move(m_work_queue.front());
                m_work_queue.pop_front();
            }
            if (task) task();
        }
    });
}

void ReaderApp::shutdown_worker() {
    {
        std::lock_guard<std::mutex> lock(m_work_mutex);
        m_stop_worker = true;
        m_work_queue.clear();
    }
    m_work_cv.notify_all();
    if (m_worker_thread.joinable()) {
        m_worker_thread.join();
    }
}

void ReaderApp::enqueue_work(std::function<void()> task) {
    {
        std::lock_guard<std::mutex> lock(m_work_mutex);
        if (m_stop_worker) return;
        m_work_queue.push_back(std::move(task));
    }
    m_work_cv.notify_one();
}

bool ReaderApp::init() {
    setup_worker();

    m_window = std::make_shared<Window>();
    m_window->set_role(WindowRole::Toplevel);
    m_window->set_title("Miqu Reader");
    m_window->set_app_id("miqureader");
    m_window->set_preferred_size(1100, 760);
    m_window->set_close_on_escape(false);
    m_window->set_on_close([this]() {
        if (m_engine) m_engine->quit(0);
    });
    m_window->set_on_shortcut([this](const KeyPressEvent& ev) {
        return handle_shortcut(ev);
    });

    build_ui();
    sync_theme();

    m_window->set_content_view(m_root);
    if (!m_window->init()) {
        return false;
    }
    m_engine->register_window(m_window);
    m_window->show();

    if (!m_current_path.empty()) {
        open_pdf(m_current_path);
    } else {
        update_status("Open a PDF (Ctrl+O) or launch with: miqureader <file.pdf>");
    }

    return true;
}

void ReaderApp::build_ui() {
    m_root = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_root->set_layout_params(LayoutParams(kMatch, kMatch));

    // Header bar
    m_header = std::make_shared<AppHeaderBar>("application-pdf", "Miqu Reader", "Quit");
    m_header->set_on_close([this]() {
        if (m_engine) m_engine->quit(0);
    });

    auto make_icon_btn = [](const std::string& icon, const std::string& tip) {
        auto btn = std::make_shared<ImageButton>(icon);
        btn->set_icon_size(18);
        btn->set_tooltip(tip);
        btn->set_layout_params(LayoutParams(34, 34));
        btn->set_margin(2, 0, 2, 0);
        return btn;
    };

    m_toc_btn = make_icon_btn("view-list-symbolic", "Table of Contents (Ctrl+B)");
    m_toc_btn->set_on_click_listener([this]() { toggle_toc(); });

    m_search_btn = make_icon_btn("edit-find-symbolic", "Search (Ctrl+F)");
    m_search_btn->set_on_click_listener([this]() {
        if (m_search_open) close_search_bar();
        else open_search_bar();
    });

    m_mode_btn = make_icon_btn("view-paged-symbolic", "Toggle Single / Continuous Page (Ctrl+M)");
    m_mode_btn->set_on_click_listener([this]() { toggle_page_mode(); });

    m_night_btn = make_icon_btn("weather-clear-night-symbolic", "Toggle Night Mode (Ctrl+D)");
    m_night_btn->set_on_click_listener([this]() { toggle_night_mode(); });

    m_speak_btn = make_icon_btn("audio-volume-high-symbolic", "Speak Aloud (Ctrl+R)");
    m_speak_btn->set_on_click_listener([this]() { toggle_speak_aloud(); });

    m_info_btn = make_icon_btn("dialog-information-symbolic", "File Info (Ctrl+I)");
    m_info_btn->set_on_click_listener([this]() { show_file_info_popup(); });

    m_open_btn = make_icon_btn("document-open-symbolic", "Open PDF (Ctrl+O)");
    m_open_btn->set_on_click_listener([this]() { show_open_file_popup(); });

    LayoutParams btn_lp(34, 34);
    m_header->add_right_view(m_toc_btn, btn_lp);
    m_header->add_right_view(m_search_btn, btn_lp);
    m_header->add_right_view(m_mode_btn, btn_lp);
    m_header->add_right_view(m_night_btn, btn_lp);
    m_header->add_right_view(m_speak_btn, btn_lp);
    m_header->add_right_view(m_info_btn, btn_lp);
    m_header->add_right_view(m_open_btn, btn_lp);

    m_root->add_view(m_header, LayoutParams(kMatch, kWrap));

    // Toggleable search bar (matches mobile/reader UX)
    m_search_bar = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_search_bar->set_padding(12, 6, 12, 6);
    m_search_bar->set_visibility(Visibility::Gone);

    m_search_input = std::make_shared<EditText>();
    m_search_input->set_hint("Find in document...");
    m_search_input->set_margin(0, 0, 8, 0);
    m_search_input->set_on_text_changed_listener([this](std::shared_ptr<EditText>, const std::string& text) {
        schedule_search(text);
    });
    m_search_input->set_on_submit_listener([this](const std::string& text) {
        if (m_search_timer_id != 0 && m_engine) {
            m_engine->cancel_delayed(m_search_timer_id);
            m_search_timer_id = 0;
        }
        run_search(text, true);
    });

    m_search_bar->add_view(m_search_input, LayoutParams(0, 34, 1.0f));

    m_search_count = std::make_shared<TextView>("0 / 0");
    m_search_count->set_vertical_alignment(TextVerticalAlignment::Center);
    m_search_count->set_margin(4, 0, 8, 0);
    m_search_bar->add_view(m_search_count, LayoutParams(kWrap, 34));

    m_search_prev_btn = make_icon_btn("go-up-symbolic", "Previous match (Shift+F3)");
    m_search_prev_btn->set_on_click_listener([this]() { navigate_match(-1); });
    m_search_next_btn = make_icon_btn("go-down-symbolic", "Next match (F3)");
    m_search_next_btn->set_on_click_listener([this]() { navigate_match(1); });
    m_search_close_btn = make_icon_btn("window-close-symbolic", "Close search (Esc)");
    m_search_close_btn->set_on_click_listener([this]() { close_search_bar(); });

    m_search_bar->add_view(m_search_prev_btn, btn_lp);
    m_search_bar->add_view(m_search_next_btn, btn_lp);
    m_search_bar->add_view(m_search_close_btn, btn_lp);

    m_root->add_view(m_search_bar, LayoutParams(kMatch, kWrap));

    // Body: optional TOC sidebar + PDF canvas
    m_body_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_body_row->set_layout_params(LayoutParams(kMatch, 0, 1.0f));

    m_toc_panel = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_toc_panel->set_visibility(Visibility::Gone);
    m_toc_panel->set_padding(10, 10, 10, 10);

    auto toc_title = std::make_shared<TextView>("Contents");
    toc_title->set_bold(true);
    toc_title->set_margin(4, 0, 0, 8);
    m_toc_panel->add_view(toc_title, LayoutParams(kMatch, kWrap));

    m_toc_list = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_toc_scroll = std::make_shared<ScrollView>(m_toc_list);
    m_toc_panel->add_view(m_toc_scroll, LayoutParams(kMatch, 0, 1.0f));

    m_toc_divider = std::make_shared<DividerView>(Orientation::Vertical);
    m_toc_divider->set_visibility(Visibility::Gone);

    m_body_row->add_view(m_toc_panel, LayoutParams(260, kMatch));
    m_body_row->add_view(m_toc_divider, LayoutParams(1, kMatch));

    // Canvas container with empty state
    auto canvas_holder = std::make_shared<FrameLayout>();
    m_canvas = std::make_shared<PdfCanvasView>();
    m_canvas->set_render_dispatcher([this](std::function<void()> fn) {
        enqueue_work(std::move(fn));
    });
    m_canvas->set_on_page_changed([this](int page, int total) {
        update_page_label(page, total);
    });
    m_canvas->set_on_zoom_changed([this](double zoom) {
        if (m_zoom_label) {
            m_zoom_label->set_text(std::to_string(static_cast<int>(std::round(zoom * 100.0))) + "%");
        }
    });
    m_canvas->set_on_link_clicked([this](const pdf::PdfLink& link) {
        handle_link(link);
    });
    m_canvas->set_on_selection_changed([this](const std::string& text) {
        if (text.empty()) {
            update_status("");
        } else {
            update_status("Selected " + std::to_string(text.size()) + " chars (Ctrl+C to copy)");
        }
    });

    m_empty_state = std::make_shared<TextView>("No document open — press Ctrl+O or pass a PDF path.");
    m_empty_state->set_text_alignment(TextAlignment::Center);
    m_empty_state->set_vertical_alignment(TextVerticalAlignment::Center);

    canvas_holder->add_view(m_canvas, LayoutParams(kMatch, kMatch));
    canvas_holder->add_view(m_empty_state, LayoutParams(kMatch, kMatch));

    m_body_row->add_view(canvas_holder, LayoutParams(0, kMatch, 1.0f));
    m_root->add_view(m_body_row, LayoutParams(kMatch, 0, 1.0f));

    // Status bar
    m_status_bar = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_status_bar->set_padding(12, 4, 12, 4);

    m_status_label = std::make_shared<TextView>("");
    m_status_label->set_vertical_alignment(TextVerticalAlignment::Center);
    m_status_bar->add_view(m_status_label, LayoutParams(0, 22, 1.0f));

    m_page_label = std::make_shared<TextView>("— / —");
    m_page_label->set_vertical_alignment(TextVerticalAlignment::Center);
    m_page_label->set_tooltip("Click or press Ctrl+G to jump to page");
    m_page_label->set_margin(12, 0, 12, 0);
    m_page_label->set_on_click_listener([this]() { show_jump_to_page_popup(); });
    m_status_bar->add_view(m_page_label, LayoutParams(kWrap, 22));

    m_zoom_label = std::make_shared<TextView>("100%");
    m_zoom_label->set_vertical_alignment(TextVerticalAlignment::Center);
    m_zoom_label->set_tooltip("Click or press 0 to fit width");
    m_zoom_label->set_on_click_listener([this]() {
        if (m_canvas) m_canvas->fit_width();
    });
    m_status_bar->add_view(m_zoom_label, LayoutParams(kWrap, 22));

    m_root->add_view(m_status_bar, LayoutParams(kMatch, kWrap));
}

void ReaderApp::sync_theme() {
    auto cfg = Config::get();
    const auto& c = cfg->colors;
    const auto& m = cfg->metrics;

    if (m_root) m_root->set_background_color(c.background);
    if (m_header) m_header->sync_theme();
    if (m_search_bar) m_search_bar->set_background_color(c.surface);
    if (m_search_input) {
        m_search_input->set_text_color(c.on_surface);
        m_search_input->set_hint_color(c.on_surface_variant);
        m_search_input->set_background_color(c.surface_variant);
        m_search_input->set_font_family(m.font_family);
        m_search_input->set_font_size(m.font_size);
    }
    if (m_search_count) {
        m_search_count->set_text_color(c.on_surface_variant);
        m_search_count->set_font_family(m.font_family);
        m_search_count->set_text_size(m.caption_size);
    }
    if (m_toc_panel) m_toc_panel->set_background_color(c.surface);
    if (m_toc_divider) m_toc_divider->set_color(c.outline_variant);
    if (m_status_bar) m_status_bar->set_background_color(c.surface);
    if (m_status_label) {
        m_status_label->set_text_color(c.on_surface_variant);
        m_status_label->set_font_family(m.font_family);
        m_status_label->set_text_size(m.caption_size);
    }
    if (m_page_label) {
        m_page_label->set_text_color(c.on_surface);
        m_page_label->set_font_family(m.font_family);
        m_page_label->set_text_size(m.caption_size);
    }
    if (m_zoom_label) {
        m_zoom_label->set_text_color(c.on_surface_variant);
        m_zoom_label->set_font_family(m.font_family);
        m_zoom_label->set_text_size(m.caption_size);
    }
    if (m_empty_state) {
        m_empty_state->set_text_color(c.on_surface_variant);
        m_empty_state->set_font_family(m.font_family);
        m_empty_state->set_text_size(m.h3_size);
    }
    if (m_canvas) {
        m_canvas->set_colors(c.background, c.outline_variant, c.primary, c.on_surface_variant);
    }
    if (m_window) {
        m_window->set_background_color(c.background);
        m_window->schedule_redraw();
    }
}

void ReaderApp::open_pdf(const std::string& raw_path, const std::string& password) {
    std::string path = expand_home_path(raw_path);
    m_search_gen.fetch_add(1);
    clear_search();
    update_status("Loading " + fs::path(path).filename().string() + "...");

    enqueue_work([this, path, password]() {
        auto [raw_doc, err] = pdf::PdfDocument::open_path(path, password);
        if (!raw_doc) {
            m_engine->post([this, path, password, err]() {
                if (err == pdf::PdfError::InvalidPassword) {
                    update_status("Password required");
                    show_password_prompt(path, !password.empty());
                } else {
                    update_status(std::string("Failed to open PDF: ") + pdf::pdf_error_string(err));
                }
            });
            return;
        }

        auto doc = std::shared_ptr<pdf::PdfDocument>(std::move(raw_doc));
        auto sizes = doc->all_page_sizes();
        auto meta = doc->metadata();
        auto bms = doc->bookmarks();
        std::string size_str;
        std::error_code ec;
        auto bytes = fs::file_size(path, ec);
        if (!ec) size_str = format_file_size(bytes);

        m_engine->post([this, path, doc, sizes = std::move(sizes), meta = std::move(meta), bms = std::move(bms), size_str]() {
            m_current_path = path;
            m_doc = doc;
            m_metadata = meta;
            m_bookmarks = bms;
            m_file_size_str = size_str;

            std::string filename = fs::path(path).filename().string();
            m_header->set_title(filename);
            m_header->set_subtitle(meta.author.empty() ? "" : ("Author: " + meta.author));
            m_window->set_title(filename + " — Miqu Reader");

            m_empty_state->set_visibility(Visibility::Gone);
            m_canvas->set_document(doc, sizes);
            m_canvas->request_focus();
            populate_toc(m_bookmarks);
            update_page_label(0, meta.page_count);
            update_status("");
        });
    });
}

void ReaderApp::populate_toc(const std::vector<pdf::PdfBookmark>& bookmarks) {
    m_toc_list->clear_views();
    if (bookmarks.empty()) {
        auto empty = std::make_shared<TextView>("No table of contents");
        empty->set_padding(6, 8);
        empty->set_text_color(Config::get()->colors.on_surface_variant);
        empty->set_text_size(Config::get()->metrics.caption_size);
        m_toc_list->add_view(empty, LayoutParams(kMatch, kWrap));
        return;
    }
    for (const auto& bm : bookmarks) {
        append_bookmark_row(bm, 0);
    }
}

void ReaderApp::append_bookmark_row(const pdf::PdfBookmark& bm, int depth) {
    auto btn = std::make_shared<Button>(bm.title.empty() ? "Untitled" : bm.title);
    btn->set_style(ButtonStyle::Flat);
    btn->set_text_size(Config::get()->metrics.caption_size);
    btn->set_padding(8 + std::min(depth, 5) * 14, 5, 8, 5);
    int page = bm.page_index;
    btn->set_on_click_listener([this, page]() {
        if (page >= 0 && m_canvas) {
            m_canvas->go_to_page(page, true);
            m_canvas->request_focus();
        }
    });
    m_toc_list->add_view(btn, LayoutParams(kMatch, kWrap));

    for (const auto& child : bm.children) {
        append_bookmark_row(child, depth + 1);
    }
}

void ReaderApp::toggle_toc() {
    m_toc_open = !m_toc_open;
    Visibility vis = m_toc_open ? Visibility::Visible : Visibility::Gone;
    m_toc_panel->set_visibility(vis);
    m_toc_divider->set_visibility(vis);
    if (m_window) m_window->schedule_redraw();
}

void ReaderApp::open_search_bar() {
    m_search_open = true;
    m_search_bar->set_visibility(Visibility::Visible);
    m_search_input->request_focus();
    m_search_input->set_focused(true);
    if (m_window) m_window->schedule_redraw();
}

void ReaderApp::close_search_bar() {
    m_search_open = false;
    m_search_bar->set_visibility(Visibility::Gone);
    if (m_search_timer_id != 0 && m_engine) {
        m_engine->cancel_delayed(m_search_timer_id);
        m_search_timer_id = 0;
    }
    clear_search();
    if (m_canvas) m_canvas->request_focus();
    if (m_window) m_window->schedule_redraw();
}

void ReaderApp::schedule_search(const std::string& raw_query) {
    if (m_search_timer_id != 0 && m_engine) {
        m_engine->cancel_delayed(m_search_timer_id);
        m_search_timer_id = 0;
    }

    if (raw_query.empty()) {
        clear_search();
        return;
    }
    if (raw_query.size() < 2) {
        return;
    }

    m_search_timer_id = m_engine->post_delayed(250, [this, raw_query]() {
        m_search_timer_id = 0;
        run_search(raw_query, false);
    });
}

void ReaderApp::run_search(const std::string& query, bool advance_if_same) {
    if (!m_doc || query.empty()) {
        clear_search();
        return;
    }

    if (advance_if_same && query == m_last_query && !m_search_matches.empty()) {
        navigate_match(1);
        return;
    }

    m_last_query = query;
    const uint64_t gen = m_search_gen.fetch_add(1) + 1;
    auto doc = m_doc;
    const int total_pages = m_metadata.page_count;
    update_status("Searching...");

    auto alive = m_alive;
    auto engine = m_engine;
    enqueue_work([this, alive, engine, doc, query, gen, total_pages]() {
        std::vector<pdf::PdfSearchMatch> all;
        for (int p = 0; p < total_pages; ++p) {
            if (!alive || !alive->load() || m_search_gen.load() != gen) return;
            auto page_matches = doc->search_page(p, query);
            all.insert(all.end(), page_matches.begin(), page_matches.end());
        }
        if (!alive || !alive->load() || m_search_gen.load() != gen || !engine) return;

        engine->post([this, alive, gen, all = std::move(all)]() mutable {
            if (!alive || !alive->load() || m_search_gen.load() != gen) return;
            m_search_matches = std::move(all);
            m_active_match = m_search_matches.empty() ? -1 : 0;
            m_canvas->set_search_matches(m_search_matches, m_active_match);
            if (m_active_match >= 0) {
                m_canvas->scroll_to_match(m_search_matches[m_active_match]);
            }
            update_search_label();
            update_status("");
        });
    });
}

void ReaderApp::navigate_match(int delta) {
    if (m_search_matches.empty()) return;
    int n = static_cast<int>(m_search_matches.size());
    m_active_match = ((m_active_match + delta) % n + n) % n;
    m_canvas->set_active_match_index(m_active_match);
    m_canvas->scroll_to_match(m_search_matches[m_active_match]);
    update_search_label();
}

void ReaderApp::clear_search() {
    m_search_gen.fetch_add(1);
    m_last_query.clear();
    m_search_matches.clear();
    m_active_match = -1;
    if (m_canvas) m_canvas->clear_search_matches();
    update_search_label();
}

void ReaderApp::update_search_label() {
    if (!m_search_count) return;
    if (m_search_matches.empty()) {
        m_search_count->set_text("0 / 0");
    } else {
        m_search_count->set_text(
            std::to_string(m_active_match + 1) + " / " + std::to_string(m_search_matches.size()));
    }
}

void ReaderApp::toggle_page_mode() {
    bool next = !m_canvas->is_single_page_mode();
    m_canvas->set_single_page_mode(next);
    update_status(next ? "Single-page mode" : "Continuous scroll mode");
}

void ReaderApp::toggle_night_mode() {
    bool next = !m_canvas->is_night_mode();
    m_canvas->set_night_mode(next);
    update_status(next ? "Night mode enabled" : "Light mode enabled");
}

void ReaderApp::stop_speaking() {
    m_voice_engine.stop_tts();
    if (m_tts_thread.joinable()) {
        m_tts_thread.join();
    }
    m_is_speaking.store(false);
    if (m_speak_btn) {
        m_speak_btn->set_icon("audio-volume-high-symbolic");
    }
}

void ReaderApp::toggle_speak_aloud() {
    if (m_is_speaking.load()) {
        stop_speaking();
        update_status("Stopped speaking");
        return;
    }
    if (!m_doc) {
        update_status("Open a PDF first");
        return;
    }
    stop_speaking();

    int page = m_canvas->get_current_page();
    std::string text = m_doc->extract_page_text(page);
    if (text.empty()) {
        update_status("No text found on this page");
        return;
    }

    std::error_code dir_ec;
    std::string model_dir = voice::VoiceEngine::default_models_root() + "/kitten";
    if (!fs::is_directory(model_dir, dir_ec)) {
        model_dir = "/usr/share/miqu/models/kitten";
    }
    if (!fs::is_directory(model_dir, dir_ec)) {
        update_status("Voice model missing — download in Miqu Settings → Sound → Voice & AI Models");
        return;
    }

    bool expected = false;
    if (!m_is_speaking.compare_exchange_strong(expected, true)) {
        return;
    }
    if (m_speak_btn) {
        m_speak_btn->set_icon("media-playback-stop-symbolic");
    }
    update_status("Speaking page " + std::to_string(page + 1) + "...");

    auto alive = m_alive;
    auto engine = m_engine;
    m_tts_thread = std::thread([this, alive, engine, text = std::move(text), model_dir]() {
        std::string err;
        if (!m_voice_engine.is_tts_loaded()) {
            voice::TtsConfig cfg;
            cfg.model_dir = model_dir;
            if (!m_voice_engine.load_tts(cfg, &err)) {
                if (engine && alive && alive->load()) {
                    engine->post([this, alive, err]() {
                        if (!alive || !alive->load()) return;
                        m_is_speaking.store(false);
                        if (m_speak_btn) m_speak_btn->set_icon("audio-volume-high-symbolic");
                        update_status("Voice error: " + err);
                    });
                }
                return;
            }
        }

        pa_sample_spec spec{};
        spec.format = PA_SAMPLE_FLOAT32LE;
        spec.rate = static_cast<uint32_t>(m_voice_engine.tts_sample_rate());
        spec.channels = 1;
        int pa_err = 0;
        struct PaSimpleDeleter {
            void operator()(pa_simple* p) const { if (p) pa_simple_free(p); }
        };
        std::unique_ptr<pa_simple, PaSimpleDeleter> pa(
            pa_simple_new(nullptr, "miqureader", PA_STREAM_PLAYBACK,
                          nullptr, "Speak Aloud", &spec, nullptr, nullptr, &pa_err));
        if (!pa) {
            std::string pa_msg = pa_strerror(pa_err);
            if (engine && alive && alive->load()) {
                engine->post([this, alive, pa_msg]() {
                    if (!alive || !alive->load()) return;
                    m_is_speaking.store(false);
                    if (m_speak_btn) m_speak_btn->set_icon("audio-volume-high-symbolic");
                    update_status("Audio error: " + pa_msg);
                });
            }
            return;
        }

        m_voice_engine.synthesize(text, 1.0f, 0, [&](const float* samples, int32_t n, int32_t /*sr*/) {
            if (!m_is_speaking.load() || !alive || !alive->load()) return false;
            int werr = 0;
            return pa_simple_write(pa.get(), samples, static_cast<size_t>(n) * sizeof(float), &werr) >= 0;
        }, &err);

        if (m_is_speaking.load() && alive && alive->load()) {
            int derr = 0;
            pa_simple_drain(pa.get(), &derr);
        }
        pa.reset();

        if (engine && alive && alive->load()) {
            engine->post([this, alive]() {
                if (!alive || !alive->load()) return;
                m_is_speaking.store(false);
                if (m_speak_btn) m_speak_btn->set_icon("audio-volume-high-symbolic");
                update_status("");
            });
        }
    });
}

void ReaderApp::update_page_label(int page_index, int total) {
    if (!m_page_label) return;
    if (total <= 0) {
        m_page_label->set_text("— / —");
    } else {
        m_page_label->set_text(std::to_string(page_index + 1) + " / " + std::to_string(total));
    }
}

void ReaderApp::update_status(const std::string& text) {
    if (m_status_label) {
        m_status_label->set_text(text);
    }
}

void ReaderApp::handle_link(const pdf::PdfLink& link) {
    if (link.dest_page >= 0 && m_canvas) {
        m_canvas->go_to_page(link.dest_page, true);
        return;
    }
    if (!link.uri.empty()) {
        spawn_xdg_open(link.uri);
    }
}

void ReaderApp::show_password_prompt(const std::string& path, bool retry) {
    auto content = std::make_shared<LinearLayout>(Orientation::Vertical);
    content->set_padding(16, 14, 16, 14);

    auto title = std::make_shared<TextView>(retry ? "Incorrect Password" : "Password Required");
    title->set_bold(true);
    title->set_text_color(Config::get()->colors.on_surface);
    title->set_margin(0, 0, 0, 8);
    content->add_view(title, LayoutParams(kMatch, kWrap));

    auto input = std::make_shared<EditText>();
    input->set_password_mode(true);
    input->set_hint("Enter PDF password...");
    input->set_text_color(Config::get()->colors.on_surface);
    input->set_background_color(Config::get()->colors.surface_variant);
    input->set_margin(0, 0, 0, 10);

    auto submit = [this, path, input]() {
        std::string pw = input->get_text();
        if (m_active_popup) m_active_popup->dismiss();
        open_pdf(path, pw);
    };
    input->set_on_submit_listener([submit](const std::string&) { submit(); });
    content->add_view(input, LayoutParams(kMatch, 36));

    auto btn = std::make_shared<Button>("Unlock");
    btn->set_style(ButtonStyle::Primary);
    btn->set_on_click_listener(submit);
    content->add_view(btn, LayoutParams(kMatch, 36));

    m_active_popup = std::make_shared<PopupWindow>(content, 320, kWrap);
    m_active_popup->set_background_color(Config::get()->colors.surface);
    m_active_popup->set_border(1.0, Config::get()->colors.outline_variant);
    m_active_popup->set_corner_radius(Config::get()->metrics.corner_radius);
    m_active_popup->show_at_location(m_window.get(), 0, 0, Gravity::Center);
    input->request_focus();
    input->set_focused(true);
}

void ReaderApp::show_file_info_popup() {
    if (!m_doc) return;
    auto content = std::make_shared<LinearLayout>(Orientation::Vertical);
    content->set_padding(16, 14, 16, 14);

    auto add_row = [&](const std::string& label, const std::string& value) {
        if (value.empty()) return;
        auto row = std::make_shared<TextView>(label + ": " + value);
        row->set_text_color(Config::get()->colors.on_surface);
        row->set_text_size(Config::get()->metrics.caption_size);
        row->set_margin(0, 2, 0, 2);
        content->add_view(row, LayoutParams(kMatch, kWrap));
    };

    auto heading = std::make_shared<TextView>("Document Info");
    heading->set_bold(true);
    heading->set_text_color(Config::get()->colors.on_surface);
    heading->set_margin(0, 0, 0, 8);
    content->add_view(heading, LayoutParams(kMatch, kWrap));

    add_row("File", fs::path(m_current_path).filename().string());
    add_row("Size", m_file_size_str);
    add_row("Pages", std::to_string(m_metadata.page_count));
    add_row("Title", m_metadata.title);
    add_row("Author", m_metadata.author);
    add_row("Subject", m_metadata.subject);
    add_row("Keywords", m_metadata.keywords);
    add_row("Creator", m_metadata.creator);
    add_row("Created", m_metadata.creation_date);
    add_row("Modified", m_metadata.mod_date);

    m_active_popup = std::make_shared<PopupWindow>(content, 380, kWrap);
    m_active_popup->set_background_color(Config::get()->colors.surface);
    m_active_popup->set_border(1.0, Config::get()->colors.outline_variant);
    m_active_popup->set_corner_radius(Config::get()->metrics.corner_radius);
    m_active_popup->show_as_dropdown(m_info_btn, PopupGravity::BottomEnd, 0, 6);
}

void ReaderApp::show_jump_to_page_popup() {
    if (!m_doc || m_metadata.page_count <= 0) return;
    auto content = std::make_shared<LinearLayout>(Orientation::Vertical);
    content->set_padding(14, 12, 14, 12);

    auto label = std::make_shared<TextView>(
        "Jump to page (1 – " + std::to_string(m_metadata.page_count) + ")");
    label->set_text_color(Config::get()->colors.on_surface);
    label->set_margin(0, 0, 0, 8);
    content->add_view(label, LayoutParams(kMatch, kWrap));

    auto input = std::make_shared<EditText>();
    input->set_hint(std::to_string(m_canvas->get_current_page() + 1));
    input->set_text_color(Config::get()->colors.on_surface);
    input->set_background_color(Config::get()->colors.surface_variant);
    input->set_margin(0, 0, 0, 8);

    auto go = [this, input]() {
        try {
            int p = std::stoi(input->get_text());
            if (p >= 1 && p <= m_metadata.page_count) {
                m_canvas->go_to_page(p - 1, true);
            }
        } catch (const std::exception& e) { std::fprintf(stderr, "[reader_app] Ignored error: %s\n", e.what()); }
        if (m_active_popup) m_active_popup->dismiss();
        m_canvas->request_focus();
    };
    input->set_on_submit_listener([go](const std::string&) { go(); });
    content->add_view(input, LayoutParams(kMatch, 34));

    auto btn = std::make_shared<Button>("Go");
    btn->set_style(ButtonStyle::Primary);
    btn->set_on_click_listener(go);
    content->add_view(btn, LayoutParams(kMatch, 34));

    m_active_popup = std::make_shared<PopupWindow>(content, 240, kWrap);
    m_active_popup->set_background_color(Config::get()->colors.surface);
    m_active_popup->set_border(1.0, Config::get()->colors.outline_variant);
    m_active_popup->set_corner_radius(Config::get()->metrics.corner_radius);
    m_active_popup->show_at_location(m_window.get(), 0, 0, Gravity::Center);
    input->request_focus();
    input->set_focused(true);
}

void ReaderApp::show_open_file_popup() {
    auto content = std::make_shared<LinearLayout>(Orientation::Vertical);
    content->set_padding(14, 12, 14, 12);

    auto label = std::make_shared<TextView>("Open PDF path");
    label->set_bold(true);
    label->set_text_color(Config::get()->colors.on_surface);
    label->set_margin(0, 0, 0, 8);
    content->add_view(label, LayoutParams(kMatch, kWrap));

    auto input = std::make_shared<EditText>();
    input->set_hint("~/Documents/file.pdf");
    input->set_text(m_current_path);
    input->set_text_color(Config::get()->colors.on_surface);
    input->set_background_color(Config::get()->colors.surface_variant);
    input->set_margin(0, 0, 0, 8);

    auto open_cb = [this, input]() {
        std::string p = input->get_text();
        if (m_active_popup) m_active_popup->dismiss();
        if (!p.empty()) open_pdf(p);
    };
    input->set_on_submit_listener([open_cb](const std::string&) { open_cb(); });
    content->add_view(input, LayoutParams(kMatch, 34));

    auto btn = std::make_shared<Button>("Open");
    btn->set_style(ButtonStyle::Primary);
    btn->set_on_click_listener(open_cb);
    content->add_view(btn, LayoutParams(kMatch, 34));

    m_active_popup = std::make_shared<PopupWindow>(content, 440, kWrap);
    m_active_popup->set_background_color(Config::get()->colors.surface);
    m_active_popup->set_border(1.0, Config::get()->colors.outline_variant);
    m_active_popup->set_corner_radius(Config::get()->metrics.corner_radius);
    m_active_popup->show_at_location(m_window.get(), 0, 0, Gravity::Center);
    input->request_focus();
    input->set_focused(true);
}

bool ReaderApp::handle_shortcut(const KeyPressEvent& event) {
    if (!event.pressed) return false;
    const bool ctrl = event.has_ctrl();
    const bool shift = event.has_shift();

    if (event.keysym == XKB_KEY_Escape) {
        if (m_active_popup && m_active_popup->is_showing()) {
            m_active_popup->dismiss();
            return true;
        }
        if (m_search_open) {
            close_search_bar();
            return true;
        }
        if (m_toc_open) {
            toggle_toc();
            return true;
        }
        if (m_canvas && !m_canvas->get_selected_text().empty()) {
            m_canvas->clear_selection();
            return true;
        }
        return false;
    }

    if (ctrl) {
        switch (event.keysym) {
            case XKB_KEY_f:
            case XKB_KEY_F:
                open_search_bar();
                return true;
            case XKB_KEY_b:
            case XKB_KEY_B:
                toggle_toc();
                return true;
            case XKB_KEY_g:
            case XKB_KEY_G:
                show_jump_to_page_popup();
                return true;
            case XKB_KEY_o:
            case XKB_KEY_O:
                show_open_file_popup();
                return true;
            case XKB_KEY_i:
            case XKB_KEY_I:
                show_file_info_popup();
                return true;
            case XKB_KEY_m:
            case XKB_KEY_M:
                toggle_page_mode();
                return true;
            case XKB_KEY_d:
            case XKB_KEY_D:
                toggle_night_mode();
                return true;
            case XKB_KEY_r:
            case XKB_KEY_R:
                toggle_speak_aloud();
                return true;
            case XKB_KEY_c:
            case XKB_KEY_C:
                if (m_canvas && !m_canvas->get_selected_text().empty() &&
                    (!m_search_input || !m_search_input->captures_text_input())) {
                    m_engine->set_clipboard(m_canvas->get_selected_text());
                    update_status("Copied selection to clipboard");
                    return true;
                }
                break;
            case XKB_KEY_plus:
            case XKB_KEY_equal:
            case XKB_KEY_KP_Add:
                if (m_canvas) m_canvas->zoom_in();
                return true;
            case XKB_KEY_minus:
            case XKB_KEY_KP_Subtract:
                if (m_canvas) m_canvas->zoom_out();
                return true;
            case XKB_KEY_0:
            case XKB_KEY_KP_0:
                if (m_canvas) m_canvas->fit_width();
                return true;
            case XKB_KEY_q:
            case XKB_KEY_Q:
                if (m_engine) m_engine->quit(0);
                return true;
            default:
                break;
        }
    }

    if (event.keysym == XKB_KEY_F3) {
        navigate_match(shift ? -1 : 1);
        return true;
    }

    return false;
}

} // namespace miqu
