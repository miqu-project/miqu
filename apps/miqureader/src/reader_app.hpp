#pragma once

#include "pdf_canvas_view.hpp"
#include <miqupdf/miqupdf.hpp>
#include <miquvoice/miquvoice.hpp>
#include <miqutoolkit/miqutoolkit.hpp>

#include <atomic>
#include <condition_variable>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace miqu {

class ReaderApp {
public:
    ReaderApp(std::shared_ptr<AppEngine> engine, std::string initial_pdf_path);
    ~ReaderApp();

    bool init();
    void sync_theme();

private:
    void build_ui();
    void setup_worker();
    void shutdown_worker();
    void enqueue_work(std::function<void()> task);

    void open_pdf(const std::string& path, const std::string& password = "");
    void populate_toc(const std::vector<pdf::PdfBookmark>& bookmarks);
    void append_bookmark_row(const pdf::PdfBookmark& bm, int depth);

    void toggle_toc();
    void open_search_bar();
    void close_search_bar();
    void schedule_search(const std::string& query);
    void run_search(const std::string& query, bool advance_if_same);
    void navigate_match(int delta);
    void clear_search();
    void update_search_label();

    void toggle_page_mode();
    void toggle_night_mode();
    void toggle_speak_aloud();
    void stop_speaking();
    void update_page_label(int page_index, int total);
    void update_status(const std::string& text);

    void show_password_prompt(const std::string& path, bool retry);
    void show_file_info_popup();
    void show_jump_to_page_popup();
    void show_open_file_popup();
    void handle_link(const pdf::PdfLink& link);
    bool handle_shortcut(const KeyPressEvent& event);

    std::shared_ptr<AppEngine> m_engine;
    std::shared_ptr<Window> m_window;
    std::string m_current_path;
    std::string m_pending_password_path;
    std::string m_file_size_str;

    std::shared_ptr<pdf::PdfDocument> m_doc;
    pdf::PdfMetadata m_metadata;
    std::vector<pdf::PdfBookmark> m_bookmarks;

    // UI elements
    std::shared_ptr<LinearLayout> m_root;
    std::shared_ptr<AppHeaderBar> m_header;
    std::shared_ptr<LinearLayout> m_search_bar;
    std::shared_ptr<EditText> m_search_input;
    std::shared_ptr<TextView> m_search_count;
    std::shared_ptr<ImageButton> m_search_prev_btn;
    std::shared_ptr<ImageButton> m_search_next_btn;
    std::shared_ptr<ImageButton> m_search_close_btn;

    std::shared_ptr<LinearLayout> m_body_row;
    std::shared_ptr<LinearLayout> m_toc_panel;
    std::shared_ptr<LinearLayout> m_toc_list;
    std::shared_ptr<ScrollView> m_toc_scroll;
    std::shared_ptr<DividerView> m_toc_divider;
    std::shared_ptr<PdfCanvasView> m_canvas;

    std::shared_ptr<TextView> m_empty_state;
    std::shared_ptr<LinearLayout> m_status_bar;
    std::shared_ptr<TextView> m_status_label;
    std::shared_ptr<TextView> m_page_label;
    std::shared_ptr<TextView> m_zoom_label;

    std::shared_ptr<ImageButton> m_toc_btn;
    std::shared_ptr<ImageButton> m_search_btn;
    std::shared_ptr<ImageButton> m_mode_btn;
    std::shared_ptr<ImageButton> m_night_btn;
    std::shared_ptr<ImageButton> m_speak_btn;
    std::shared_ptr<ImageButton> m_info_btn;
    std::shared_ptr<ImageButton> m_open_btn;
    std::shared_ptr<PopupWindow> m_active_popup;

    // Speak Aloud (miquvoice / Kokoro)
    voice::VoiceEngine m_voice_engine;
    std::atomic<bool> m_is_speaking{false};
    std::thread m_tts_thread;

    // State
    bool m_toc_open = false;
    bool m_search_open = false;
    std::string m_last_query;
    std::vector<pdf::PdfSearchMatch> m_search_matches;
    int m_active_match = -1;
    std::atomic<uint64_t> m_search_gen{0};
    uint64_t m_search_timer_id = 0;

    // Dedicated worker thread (0% idle CPU via condition_variable)
    std::mutex m_work_mutex;
    std::condition_variable m_work_cv;
    std::deque<std::function<void()>> m_work_queue;
    bool m_stop_worker = false;
    std::thread m_worker_thread;
    std::shared_ptr<std::atomic<bool>> m_alive = std::make_shared<std::atomic<bool>>(true);
};

} // namespace miqu
