#include "context_menu_helpers.hpp"
#include "miqutoolkit/core/thread_pool.hpp"
#include "miqutoolkit/view/progress_bar.hpp"
#include <atomic>
#include <mutex>
#include <sys/wait.h>
#include <thread>
#include <unistd.h>
#include <vector>

namespace fs = std::filesystem;

namespace miqu {

struct FileOpProgressState {
    std::atomic<bool> cancelled{false};
    std::atomic<bool> finished{false};
    std::atomic<bool> ui_update_pending{false};
    std::atomic<bool> show_requested{false};

    std::mutex mtx;
    std::string title;
    std::string current_name = "Preparing...";
    size_t items_done = 0;
    size_t items_total = 0;
    uint64_t bytes_done = 0;
    uint64_t bytes_total = 0;
    bool show_bytes = false;
    bool indeterminate = true;

    std::shared_ptr<TextView> title_view;
    std::shared_ptr<TextView> item_view;
    std::shared_ptr<TextView> pct_view;
    std::shared_ptr<TextView> detail_view;
    std::shared_ptr<ProgressBar> progress_bar;
    std::shared_ptr<Button> cancel_btn;
};

namespace {

static std::string truncate_middle_label(const std::string& s, size_t max_len = 42) {
    if (s.size() <= max_len) return s;
    size_t head = (max_len - 3) / 2;
    size_t tail = max_len - 3 - head;
    return s.substr(0, head) + "..." + s.substr(s.size() - tail);
}

static void scan_path_stats(const fs::path& src, size_t& out_items, uint64_t& out_bytes,
                            const std::atomic<bool>& cancelled) {
    if (cancelled.load()) return;
    std::error_code ec;
    auto st = fs::symlink_status(src, ec);
    if (ec) return;
    if (fs::is_symlink(st) || fs::is_regular_file(st)) {
        out_items += 1;
        if (fs::is_regular_file(st)) {
            uintmax_t sz = fs::file_size(src, ec);
            if (!ec) out_bytes += static_cast<uint64_t>(sz);
        }
        return;
    }
    if (fs::is_directory(st)) {
        size_t before = out_items;
        for (fs::recursive_directory_iterator it(src, fs::directory_options::skip_permission_denied, ec), end;
             it != end && !ec; it.increment(ec)) {
            if (cancelled.load()) return;
            std::error_code eec;
            auto est = it->symlink_status(eec);
            if (eec) continue;
            if (fs::is_symlink(est) || fs::is_regular_file(est)) {
                out_items += 1;
                if (fs::is_regular_file(est)) {
                    uintmax_t sz = it->file_size(eec);
                    if (!eec) out_bytes += static_cast<uint64_t>(sz);
                }
            }
        }
        if (out_items == before) out_items += 1;
    }
}

static void count_delete_entries(const fs::path& target, size_t& out_items, const std::atomic<bool>& cancelled) {
    if (cancelled.load()) return;
    std::error_code ec;
    auto st = fs::symlink_status(target, ec);
    if (ec) return;
    out_items += 1;
    if (fs::is_directory(st) && !fs::is_symlink(st)) {
        for (fs::recursive_directory_iterator it(target, fs::directory_options::skip_permission_denied, ec), end;
             it != end && !ec; it.increment(ec)) {
            if (cancelled.load()) return;
            out_items += 1;
        }
    }
}

static bool copy_file_chunked(const fs::path& src, const fs::path& dst,
                              const std::shared_ptr<FileOpProgressState>& state,
                              const std::function<void()>& on_progress,
                              std::error_code& ec) {
    std::ifstream ifs(src, std::ios::binary);
    if (!ifs.is_open()) {
        ec = std::make_error_code(std::errc::io_error);
        return false;
    }
    std::ofstream ofs(dst, std::ios::binary | std::ios::trunc);
    if (!ofs.is_open()) {
        ec = std::make_error_code(std::errc::io_error);
        return false;
    }

    constexpr size_t kChunkSize = 256 * 1024;
    std::vector<char> buf(kChunkSize);
    while (ifs) {
        if (state->cancelled.load()) {
            ofs.close();
            std::error_code rm_ec;
            fs::remove(dst, rm_ec);
            ec = std::make_error_code(std::errc::operation_canceled);
            return false;
        }
        ifs.read(buf.data(), static_cast<std::streamsize>(buf.size()));
        std::streamsize n = ifs.gcount();
        if (n > 0) {
            ofs.write(buf.data(), n);
            if (!ofs) {
                ofs.close();
                std::error_code rm_ec;
                fs::remove(dst, rm_ec);
                ec = std::make_error_code(std::errc::io_error);
                return false;
            }
            {
                std::lock_guard<std::mutex> lk(state->mtx);
                state->bytes_done += static_cast<uint64_t>(n);
            }
            on_progress();
        }
    }

    ofs.flush();
    if (!ofs) {
        ofs.close();
        std::error_code rm_ec;
        fs::remove(dst, rm_ec);
        ec = std::make_error_code(std::errc::io_error);
        return false;
    }
    ofs.close();

    std::error_code perm_ec;
    auto st = fs::status(src, perm_ec);
    if (!perm_ec) {
        fs::permissions(dst, st.permissions(), perm_ec);
    }
    return true;
}

static bool copy_entry_with_progress(const fs::path& src, const fs::path& dst,
                                     const std::shared_ptr<FileOpProgressState>& state,
                                     const std::function<void()>& on_progress,
                                     std::error_code& ec) {
    if (state->cancelled.load()) {
        ec = std::make_error_code(std::errc::operation_canceled);
        return false;
    }

    auto st = fs::symlink_status(src, ec);
    if (ec) return false;

    if (fs::is_symlink(st)) {
        {
            std::lock_guard<std::mutex> lk(state->mtx);
            state->current_name = src.filename().string();
        }
        fs::copy_symlink(src, dst, ec);
        if (!ec) {
            std::lock_guard<std::mutex> lk(state->mtx);
            state->items_done += 1;
        }
        on_progress();
        return !ec;
    }

    if (fs::is_directory(st)) {
        fs::create_directories(dst, ec);
        if (ec) return false;

        bool has_children = false;
        for (fs::directory_iterator it(src, ec), end; it != end && !ec; it.increment(ec)) {
            has_children = true;
            if (state->cancelled.load()) {
                ec = std::make_error_code(std::errc::operation_canceled);
                return false;
            }
            std::error_code child_ec;
            copy_entry_with_progress(it->path(), dst / it->path().filename(), state, on_progress, child_ec);
            if (child_ec) {
                ec = child_ec;
                return false;
            }
        }
        if (!has_children) {
            std::lock_guard<std::mutex> lk(state->mtx);
            state->items_done += 1;
            on_progress();
        }
        return !ec;
    }

    {
        std::lock_guard<std::mutex> lk(state->mtx);
        state->current_name = src.filename().string();
    }
    on_progress();
    bool ok = copy_file_chunked(src, dst, state, on_progress, ec);
    if (ok) {
        std::lock_guard<std::mutex> lk(state->mtx);
        state->items_done += 1;
    }
    on_progress();
    return ok;
}

static bool remove_entry_with_progress(const fs::path& target,
                                       const std::shared_ptr<FileOpProgressState>& state,
                                       const std::function<void()>& on_progress,
                                       std::error_code& ec) {
    if (state->cancelled.load()) {
        ec = std::make_error_code(std::errc::operation_canceled);
        return false;
    }
    auto st = fs::symlink_status(target, ec);
    if (ec) return false;

    if (fs::is_directory(st) && !fs::is_symlink(st)) {
        for (fs::directory_iterator it(target, ec), end; it != end && !ec; it.increment(ec)) {
            if (state->cancelled.load()) {
                ec = std::make_error_code(std::errc::operation_canceled);
                return false;
            }
            std::error_code child_ec;
            remove_entry_with_progress(it->path(), state, on_progress, child_ec);
            if (child_ec) {
                ec = child_ec;
                return false;
            }
        }
    }

    {
        std::lock_guard<std::mutex> lk(state->mtx);
        state->current_name = target.filename().string();
    }
    fs::remove(target, ec);
    {
        std::lock_guard<std::mutex> lk(state->mtx);
        state->items_done += 1;
    }
    on_progress();
    return !ec;
}

} // namespace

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
        ->build();
    container->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                              static_cast<int>(LayoutDimension::WrapContent)));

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

    auto confirm_action = [this, input, on_confirm = std::move(on_confirm)]() {
        std::string val = input->get_text();
        auto cb = on_confirm;
        if (m_dialog_popup) {
            m_dialog_popup->dismiss();
            m_dialog_popup = nullptr;
        }
        if (cb) cb(val);
    };
    input->set_on_submit_listener([confirm_action](const std::string&) {
        confirm_action();
    });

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
        ->onClick(confirm_action)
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
        ->build();
    container->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                              static_cast<int>(LayoutDimension::WrapContent)));

    auto title_view = TextViewBuilder::create()
        ->text(title)
        ->bold(true)
        ->textSize(static_cast<int>(config->metrics.font_size * 1.05f))
        ->textColor(destructive ? config->colors.error : config->colors.on_surface)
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
    ok_btn->set_background_color(destructive ? config->colors.error : config->colors.primary);
    ok_btn->set_text_color(destructive ? config->colors.on_error : config->colors.on_primary);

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
    ok_btn->request_focus();
}

void ExplorerView::show_progress_popup(const std::shared_ptr<FileOpProgressState>& state) {
    auto config = Config::get();
    if (!m_window || !config || !state || state->finished.load()) return;

    if (m_progress_popup && m_progress_popup->is_showing()) {
        m_progress_popup->dismiss();
        m_progress_popup = nullptr;
    }

    int card_rad = get_card_radius(config);
    int btn_rad = get_dialog_btn_radius(config);

    auto container = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(18, 16)
        ->spacing(10)
        ->build();
    container->set_layout_params(LayoutParams(static_cast<int>(LayoutDimension::MatchParent),
                                              static_cast<int>(LayoutDimension::WrapContent)));

    auto header_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->gravity(Gravity::CenterVertical)
        ->build();

    std::string initial_title;
    bool initial_indeterminate = true;
    {
        std::lock_guard<std::mutex> lk(state->mtx);
        initial_title = state->title;
        initial_indeterminate = state->indeterminate;
    }

    state->title_view = TextViewBuilder::create()
        ->text(initial_title)
        ->bold(true)
        ->textSize(static_cast<int>(config->metrics.font_size * 1.05f))
        ->textColor(config->colors.on_surface)
        ->build();

    state->pct_view = TextViewBuilder::create()
        ->text("")
        ->textSize(static_cast<int>(config->metrics.font_size * 0.92f))
        ->textColor(config->colors.on_surface_variant)
        ->gravity(Gravity::End | Gravity::CenterVertical)
        ->build();

    {
        LayoutParams lp(0, WRAP_CONTENT);
        lp.weight = 1.0f;
        header_row->add_view(state->title_view, lp);
    }
    header_row->add_view(state->pct_view, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    container->add_view(header_row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    state->item_view = TextViewBuilder::create()
        ->text("Preparing...")
        ->textSize(static_cast<int>(config->metrics.font_size * 0.94f))
        ->textColor(config->colors.on_surface)
        ->build();
    container->add_view(state->item_view, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    state->progress_bar = ProgressBarBuilder::create()
        ->trackHeight(6)
        ->indeterminate(initial_indeterminate)
        ->progress(0.0f)
        ->build();
    container->add_view(state->progress_bar, LayoutParams(MATCH_PARENT, 8));

    auto footer_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->gravity(Gravity::CenterVertical)
        ->build();

    state->detail_view = TextViewBuilder::create()
        ->text("")
        ->textSize(static_cast<int>(config->metrics.font_size * 0.86f))
        ->textColor(config->colors.on_surface_variant)
        ->build();

    state->cancel_btn = ButtonBuilder::create()
        ->text("Cancel")
        ->flat(true)
        ->padding(12, 6)
        ->cornerRadius(btn_rad)
        ->onClick([state]() {
            state->cancelled.store(true);
            if (state->cancel_btn) {
                state->cancel_btn->set_enabled(false);
                state->cancel_btn->set_text("Cancelling...");
            }
            if (state->item_view) {
                state->item_view->set_text("Cancelling...");
            }
        })
        ->build();

    {
        LayoutParams lp(0, WRAP_CONTENT);
        lp.weight = 1.0f;
        footer_row->add_view(state->detail_view, lp);
    }
    footer_row->add_view(state->cancel_btn, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
    container->add_view(footer_row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_progress_popup = PopupWindowBuilder::create()
        ->content(container)
        ->width(380)
        ->elevation(6)
        ->cornerRadius(card_rad)
        ->dismissOnOutsideClick(false)
        ->dismissOnEscape(false)
        ->onDismiss([this, state]() {
            if (m_active_file_op == state) {
                m_progress_popup = nullptr;
            }
        })
        ->build();

    int px = std::max(16, (m_window->get_width() - 380) / 2);
    int py = std::max(16, (m_window->get_height() - 170) / 2);
    m_progress_popup->show_at_location(m_window.get(), px, py);
    update_progress_popup(state);
}

void ExplorerView::update_progress_popup(const std::shared_ptr<FileOpProgressState>& state) {
    if (!state || state != m_active_file_op || !m_progress_popup || !m_progress_popup->is_showing()) {
        return;
    }

    std::string title;
    std::string current_name;
    size_t items_done = 0;
    size_t items_total = 0;
    uint64_t bytes_done = 0;
    uint64_t bytes_total = 0;
    bool show_bytes = false;
    bool indeterminate = true;
    {
        std::lock_guard<std::mutex> lk(state->mtx);
        title = state->title;
        current_name = state->current_name;
        items_done = state->items_done;
        items_total = state->items_total;
        bytes_done = state->bytes_done;
        bytes_total = state->bytes_total;
        show_bytes = state->show_bytes;
        indeterminate = state->indeterminate;
    }

    if (state->title_view) state->title_view->set_text(title);
    if (state->item_view) {
        state->item_view->set_text(state->cancelled.load() ? "Cancelling..." : truncate_middle_label(current_name));
    }

    float frac = 0.0f;
    if (!indeterminate) {
        if (show_bytes && bytes_total > 0) {
            frac = static_cast<float>(static_cast<double>(bytes_done) / static_cast<double>(bytes_total));
        } else if (items_total > 0) {
            frac = static_cast<float>(static_cast<double>(items_done) / static_cast<double>(items_total));
        }
        frac = std::clamp(frac, 0.0f, 1.0f);
    }

    if (state->progress_bar) {
        if (state->progress_bar->is_indeterminate() != indeterminate) {
            state->progress_bar->set_indeterminate(indeterminate);
        }
        if (!indeterminate) {
            state->progress_bar->set_progress(frac);
        }
    }

    if (state->pct_view) {
        if (indeterminate) {
            state->pct_view->set_text("");
        } else {
            int pct = static_cast<int>(frac * 100.0f + 0.5f);
            state->pct_view->set_text(std::to_string(std::clamp(pct, 0, 100)) + "%");
        }
    }

    if (state->detail_view) {
        std::string detail;
        if (items_total > 0) {
            size_t shown_done = std::min(items_done, items_total);
            detail = std::to_string(shown_done) + " of " + std::to_string(items_total)
                + (items_total == 1 ? " item" : " items");
        }
        if (show_bytes && bytes_total > 0) {
            if (!detail.empty()) detail += "  •  ";
            detail += FilesModel::format_file_size(std::min(bytes_done, bytes_total))
                + " / " + FilesModel::format_file_size(bytes_total);
        }
        state->detail_view->set_text(detail);
    }
}

void ExplorerView::dismiss_progress_popup(const std::shared_ptr<FileOpProgressState>& state) {
    if (state != m_active_file_op) return;
    if (m_progress_popup && m_progress_popup->is_showing()) {
        m_progress_popup->dismiss();
    }
    m_progress_popup = nullptr;
    m_active_file_op = nullptr;
}

void ExplorerView::start_file_operation(const std::string& title,
                                        std::function<void(const std::shared_ptr<FileOpProgressState>&)> worker,
                                        std::function<void(bool cancelled)> on_complete) {
    auto state = std::make_shared<FileOpProgressState>();
    state->title = title;
    m_active_file_op = state;

    auto weak_self = std::weak_ptr<ExplorerView>(std::static_pointer_cast<ExplorerView>(shared_from_this()));
    auto alive = m_alive;

    if (auto* eng = AppEngine::instance()) {
        eng->post_delayed(90, [weak_self, alive, state]() {
            if (!*alive || state->finished.load()) return;
            auto self = weak_self.lock();
            if (!self || self->m_active_file_op != state) return;
            if (!state->show_requested.exchange(true)) {
                self->show_progress_popup(state);
            }
        });
    }

    std::thread([weak_self, alive, state, worker = std::move(worker), on_complete = std::move(on_complete)]() {
        worker(state);
        state->finished.store(true);
        bool was_cancelled = state->cancelled.load();
        if (auto* eng = AppEngine::instance()) {
            eng->post([weak_self, alive, state, was_cancelled, on_complete = std::move(on_complete)]() {
                if (!*alive) return;
                auto self = weak_self.lock();
                if (!self) return;
                self->dismiss_progress_popup(state);
                if (on_complete) on_complete(was_cancelled);
            });
        }
    }).detach();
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

    auto paths = m_clipboard.paths;
    bool is_cut = m_clipboard.is_cut;
    auto weak_self = std::weak_ptr<ExplorerView>(std::static_pointer_cast<ExplorerView>(shared_from_this()));
    auto alive = m_alive;
    auto last_pasted = std::make_shared<std::string>();

    start_file_operation(
        is_cut ? "Moving..." : "Copying...",
        [weak_self, alive, target_dir, paths = std::move(paths), is_cut, last_pasted](
            const std::shared_ptr<FileOpProgressState>& state) {
            auto notify = [weak_self, alive, state]() {
                if (state->finished.load() || state->ui_update_pending.exchange(true)) return;
                if (auto* eng = AppEngine::instance()) {
                    eng->post([weak_self, alive, state]() {
                        state->ui_update_pending.store(false);
                        if (!*alive || state->finished.load()) return;
                        if (auto self = weak_self.lock()) {
                            self->update_progress_popup(state);
                        }
                    });
                }
            };

            std::vector<fs::path> valid_srcs;
            valid_srcs.reserve(paths.size());
            for (const auto& src : paths) {
                std::error_code ec;
                if (!fs::exists(src, ec) && !fs::is_symlink(src, ec)) continue;
                if (fs::is_directory(src, ec) && is_subpath_of(target_dir, src)) continue;
                valid_srcs.push_back(src);
            }
            if (valid_srcs.empty()) return;

            size_t total_items = 0;
            uint64_t total_bytes = 0;
            if (!is_cut) {
                for (const auto& src : valid_srcs) {
                    scan_path_stats(src, total_items, total_bytes, state->cancelled);
                    if (state->cancelled.load()) return;
                }
            } else {
                total_items = valid_srcs.size();
            }

            {
                std::lock_guard<std::mutex> lk(state->mtx);
                state->items_total = total_items;
                state->bytes_total = total_bytes;
                state->show_bytes = !is_cut && total_bytes > 0;
                state->indeterminate = (total_items == 0);
            }

            if ((!is_cut && total_bytes >= 512 * 1024) || total_items > 2) {
                if (!state->show_requested.exchange(true)) {
                    if (auto* eng = AppEngine::instance()) {
                        eng->post([weak_self, alive, state]() {
                            if (!*alive || state->finished.load()) return;
                            if (auto self = weak_self.lock()) {
                                self->show_progress_popup(state);
                            }
                        });
                    }
                }
            }
            notify();

            for (const auto& src : valid_srcs) {
                if (state->cancelled.load()) break;
                std::error_code ec;
                fs::path dst = make_unique_path(target_dir, src.filename().string(), is_cut ? "" : "copy");
                if (is_cut) {
                    {
                        std::lock_guard<std::mutex> lk(state->mtx);
                        state->current_name = src.filename().string();
                    }
                    notify();
                    fs::rename(src, dst, ec);
                    if (!ec) {
                        {
                            std::lock_guard<std::mutex> lk(state->mtx);
                            state->items_done += 1;
                        }
                        *last_pasted = dst.string();
                        notify();
                        continue;
                    }
                    // Cross-device move fallback: scan this item and copy+remove with byte progress.
                    size_t fallback_items = 0;
                    uint64_t fallback_bytes = 0;
                    scan_path_stats(src, fallback_items, fallback_bytes, state->cancelled);
                    if (state->cancelled.load()) break;
                    {
                        std::lock_guard<std::mutex> lk(state->mtx);
                        state->items_total += (fallback_items > 0 ? fallback_items - 1 : 0);
                        state->bytes_total += fallback_bytes;
                        state->show_bytes = state->bytes_total > 0;
                        state->indeterminate = false;
                    }
                    if (fallback_bytes >= 512 * 1024 && !state->show_requested.exchange(true)) {
                        if (auto* eng = AppEngine::instance()) {
                            eng->post([weak_self, alive, state]() {
                                if (!*alive || state->finished.load()) return;
                                if (auto self = weak_self.lock()) {
                                    self->show_progress_popup(state);
                                }
                            });
                        }
                    }
                    ec.clear();
                    if (copy_entry_with_progress(src, dst, state, notify, ec) && !state->cancelled.load()) {
                        fs::remove_all(src, ec);
                        if (!ec) {
                            *last_pasted = dst.string();
                        }
                    }
                } else {
                    if (copy_entry_with_progress(src, dst, state, notify, ec)) {
                        *last_pasted = dst.string();
                    }
                }
            }
        },
        [this, is_cut, target_dir, last_pasted](bool cancelled) {
            if (is_cut && !cancelled) {
                m_clipboard.paths.clear();
                m_clipboard.is_cut = false;
                notify_selection_changed();
            }
            if (m_current_dir == target_dir) {
                reload_current_directory(*last_pasted);
            }
        });
}

void ExplorerView::action_trash_items(const std::vector<std::shared_ptr<FileItem>>& items) {
    fs::path trash_root = get_trash_dir();
    if (trash_root.empty() || items.empty()) return;

    fs::path files_dir = trash_root / "files";
    fs::path info_dir = trash_root / "info";
    std::error_code ec;
    fs::create_directories(files_dir, ec);
    fs::create_directories(info_dir, ec);
    if (ec) return;

    std::vector<fs::path> paths;
    paths.reserve(items.size());
    for (const auto& item : items) {
        if (item && !item->path.empty()) paths.push_back(item->path);
    }
    if (paths.empty()) return;

    fs::path op_dir = m_current_dir;
    std::string ts = current_iso_timestamp();
    auto weak_self = std::weak_ptr<ExplorerView>(std::static_pointer_cast<ExplorerView>(shared_from_this()));
    auto alive = m_alive;

    start_file_operation(
        "Moving to Trash...",
        [weak_self, alive, files_dir, info_dir, ts, paths = std::move(paths)](
            const std::shared_ptr<FileOpProgressState>& state) {
            auto notify = [weak_self, alive, state]() {
                if (state->finished.load() || state->ui_update_pending.exchange(true)) return;
                if (auto* eng = AppEngine::instance()) {
                    eng->post([weak_self, alive, state]() {
                        state->ui_update_pending.store(false);
                        if (!*alive || state->finished.load()) return;
                        if (auto self = weak_self.lock()) {
                            self->update_progress_popup(state);
                        }
                    });
                }
            };

            {
                std::lock_guard<std::mutex> lk(state->mtx);
                state->items_total = paths.size();
                state->indeterminate = false;
            }
            notify();

            for (const auto& src : paths) {
                if (state->cancelled.load()) break;
                {
                    std::lock_guard<std::mutex> lk(state->mtx);
                    state->current_name = src.filename().string();
                }
                notify();

                fs::path dst = make_unique_path(files_dir, src.filename().string());
                fs::path info_file = info_dir / (dst.filename().string() + ".trashinfo");
                {
                    std::ofstream ofs(info_file);
                    if (ofs.is_open()) {
                        ofs << "[Trash Info]\n"
                            << "Path=" << url_encode_path(src.string()) << "\n"
                            << "DeletionDate=" << ts << "\n";
                    }
                }

                std::error_code ec;
                fs::rename(src, dst, ec);
                if (ec) {
                    ec.clear();
                    size_t fallback_items = 0;
                    uint64_t fallback_bytes = 0;
                    scan_path_stats(src, fallback_items, fallback_bytes, state->cancelled);
                    if (!state->cancelled.load()) {
                        {
                            std::lock_guard<std::mutex> lk(state->mtx);
                            state->items_total += (fallback_items > 0 ? fallback_items - 1 : 0);
                            state->bytes_total += fallback_bytes;
                            state->show_bytes = state->bytes_total > 0;
                        }
                        if (copy_entry_with_progress(src, dst, state, notify, ec) && !state->cancelled.load()) {
                            fs::remove_all(src, ec);
                        }
                    }
                    if (ec || state->cancelled.load()) {
                        std::error_code rm_ec;
                        fs::remove(info_file, rm_ec);
                    }
                } else {
                    std::lock_guard<std::mutex> lk(state->mtx);
                    state->items_done += 1;
                }
                notify();
            }
        },
        [this, op_dir](bool) {
            if (m_current_dir == op_dir) {
                reload_current_directory();
            }
        });
}

void ExplorerView::action_delete_items(const std::vector<std::shared_ptr<FileItem>>& items) {
    if (items.empty()) return;
    std::vector<fs::path> paths;
    paths.reserve(items.size());
    for (const auto& item : items) {
        if (item && !item->path.empty()) paths.push_back(item->path);
    }
    if (paths.empty()) return;

    fs::path op_dir = m_current_dir;
    auto weak_self = std::weak_ptr<ExplorerView>(std::static_pointer_cast<ExplorerView>(shared_from_this()));
    auto alive = m_alive;

    start_file_operation(
        "Deleting...",
        [weak_self, alive, paths = std::move(paths)](const std::shared_ptr<FileOpProgressState>& state) {
            auto notify = [weak_self, alive, state]() {
                if (state->finished.load() || state->ui_update_pending.exchange(true)) return;
                if (auto* eng = AppEngine::instance()) {
                    eng->post([weak_self, alive, state]() {
                        state->ui_update_pending.store(false);
                        if (!*alive || state->finished.load()) return;
                        if (auto self = weak_self.lock()) {
                            self->update_progress_popup(state);
                        }
                    });
                }
            };

            size_t total_items = 0;
            for (const auto& p : paths) {
                count_delete_entries(p, total_items, state->cancelled);
                if (state->cancelled.load()) return;
            }
            {
                std::lock_guard<std::mutex> lk(state->mtx);
                state->items_total = total_items;
                state->indeterminate = (total_items == 0);
            }
            if (total_items > 10 && !state->show_requested.exchange(true)) {
                if (auto* eng = AppEngine::instance()) {
                    eng->post([weak_self, alive, state]() {
                        if (!*alive || state->finished.load()) return;
                        if (auto self = weak_self.lock()) {
                            self->show_progress_popup(state);
                        }
                    });
                }
            }
            notify();

            for (const auto& p : paths) {
                if (state->cancelled.load()) break;
                std::error_code ec;
                remove_entry_with_progress(p, state, notify, ec);
            }
        },
        [this, op_dir](bool) {
            if (m_current_dir == op_dir) {
                reload_current_directory();
            }
        });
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

    std::vector<fs::path> paths;
    paths.reserve(items.size());
    for (const auto& item : items) {
        if (item && !item->path.empty()) paths.push_back(item->path);
    }
    if (paths.empty()) return;

    fs::path desktop_canon = fs::weakly_canonical(desktop, ec);
    auto weak_self = std::weak_ptr<ExplorerView>(std::static_pointer_cast<ExplorerView>(shared_from_this()));
    auto alive = m_alive;
    auto copied_count = std::make_shared<size_t>(0);
    auto last_name = std::make_shared<std::string>();

    start_file_operation(
        "Copying to Desktop...",
        [weak_self, alive, desktop, paths = std::move(paths), copied_count, last_name](
            const std::shared_ptr<FileOpProgressState>& state) {
            auto notify = [weak_self, alive, state]() {
                if (state->finished.load() || state->ui_update_pending.exchange(true)) return;
                if (auto* eng = AppEngine::instance()) {
                    eng->post([weak_self, alive, state]() {
                        state->ui_update_pending.store(false);
                        if (!*alive || state->finished.load()) return;
                        if (auto self = weak_self.lock()) {
                            self->update_progress_popup(state);
                        }
                    });
                }
            };

            std::vector<fs::path> valid_srcs;
            for (const auto& p : paths) {
                std::error_code item_ec;
                if (!fs::exists(p, item_ec) && !fs::is_symlink(p, item_ec)) continue;
                if (fs::is_directory(p, item_ec) && is_subpath_of(desktop, p)) continue;
                valid_srcs.push_back(p);
            }
            if (valid_srcs.empty()) return;

            size_t total_items = 0;
            uint64_t total_bytes = 0;
            for (const auto& src : valid_srcs) {
                scan_path_stats(src, total_items, total_bytes, state->cancelled);
                if (state->cancelled.load()) return;
            }
            {
                std::lock_guard<std::mutex> lk(state->mtx);
                state->items_total = total_items;
                state->bytes_total = total_bytes;
                state->show_bytes = total_bytes > 0;
                state->indeterminate = (total_items == 0);
            }
            if ((total_bytes >= 512 * 1024 || total_items > 2) && !state->show_requested.exchange(true)) {
                if (auto* eng = AppEngine::instance()) {
                    eng->post([weak_self, alive, state]() {
                        if (!*alive || state->finished.load()) return;
                        if (auto self = weak_self.lock()) {
                            self->show_progress_popup(state);
                        }
                    });
                }
            }
            notify();

            for (const auto& src : valid_srcs) {
                if (state->cancelled.load()) break;
                std::error_code item_ec;
                fs::path dst = make_unique_path(desktop, src.filename().string(), "copy");
                if (copy_entry_with_progress(src, dst, state, notify, item_ec)) {
                    *copied_count += 1;
                    *last_name = src.filename().string();
                }
            }
        },
        [this, desktop_canon, copied_count, last_name](bool) {
            if (*copied_count > 0) {
                notify_desktop_action("Copied to Desktop", "user-desktop",
                                      *copied_count, *last_name, "Copied", "items copied to Desktop");
                std::error_code ec;
                if (!m_current_dir.empty() && fs::weakly_canonical(m_current_dir, ec) == desktop_canon) {
                    reload_current_directory();
                }
            }
        });
}

void ExplorerView::action_move_to_desktop(const std::vector<std::shared_ptr<FileItem>>& items) {
    if (items.empty()) return;
    fs::path desktop = get_desktop_dir();
    if (desktop.empty()) return;

    std::error_code ec;
    fs::create_directories(desktop, ec);
    if (ec) return;

    std::vector<fs::path> paths;
    paths.reserve(items.size());
    for (const auto& item : items) {
        if (item && !item->path.empty()) paths.push_back(item->path);
    }
    if (paths.empty()) return;

    fs::path desktop_canon = fs::weakly_canonical(desktop, ec);
    auto weak_self = std::weak_ptr<ExplorerView>(std::static_pointer_cast<ExplorerView>(shared_from_this()));
    auto alive = m_alive;
    auto moved_count = std::make_shared<size_t>(0);
    auto last_name = std::make_shared<std::string>();

    start_file_operation(
        "Moving to Desktop...",
        [weak_self, alive, desktop, desktop_canon, paths = std::move(paths), moved_count, last_name](
            const std::shared_ptr<FileOpProgressState>& state) {
            auto notify = [weak_self, alive, state]() {
                if (state->finished.load() || state->ui_update_pending.exchange(true)) return;
                if (auto* eng = AppEngine::instance()) {
                    eng->post([weak_self, alive, state]() {
                        state->ui_update_pending.store(false);
                        if (!*alive || state->finished.load()) return;
                        if (auto self = weak_self.lock()) {
                            self->update_progress_popup(state);
                        }
                    });
                }
            };

            std::vector<fs::path> valid_srcs;
            for (const auto& p : paths) {
                std::error_code item_ec;
                if (!fs::exists(p, item_ec) && !fs::is_symlink(p, item_ec)) continue;
                fs::path item_canon = fs::weakly_canonical(p, item_ec);
                fs::path parent_canon = fs::weakly_canonical(p.parent_path(), item_ec);
                if (!desktop_canon.empty() && (item_canon == desktop_canon || parent_canon == desktop_canon)) {
                    continue;
                }
                if (fs::is_directory(p, item_ec) && is_subpath_of(desktop, p)) continue;
                valid_srcs.push_back(p);
            }
            if (valid_srcs.empty()) return;

            {
                std::lock_guard<std::mutex> lk(state->mtx);
                state->items_total = valid_srcs.size();
                state->indeterminate = false;
            }
            notify();

            for (const auto& src : valid_srcs) {
                if (state->cancelled.load()) break;
                {
                    std::lock_guard<std::mutex> lk(state->mtx);
                    state->current_name = src.filename().string();
                }
                notify();

                std::error_code item_ec;
                fs::path dst = make_unique_path(desktop, src.filename().string());
                fs::rename(src, dst, item_ec);
                if (!item_ec) {
                    {
                        std::lock_guard<std::mutex> lk(state->mtx);
                        state->items_done += 1;
                    }
                    *moved_count += 1;
                    *last_name = src.filename().string();
                    notify();
                    continue;
                }

                size_t fallback_items = 0;
                uint64_t fallback_bytes = 0;
                scan_path_stats(src, fallback_items, fallback_bytes, state->cancelled);
                if (state->cancelled.load()) break;
                {
                    std::lock_guard<std::mutex> lk(state->mtx);
                    state->items_total += (fallback_items > 0 ? fallback_items - 1 : 0);
                    state->bytes_total += fallback_bytes;
                    state->show_bytes = state->bytes_total > 0;
                }
                if (fallback_bytes >= 512 * 1024 && !state->show_requested.exchange(true)) {
                    if (auto* eng = AppEngine::instance()) {
                        eng->post([weak_self, alive, state]() {
                            if (!*alive || state->finished.load()) return;
                            if (auto self = weak_self.lock()) {
                                self->show_progress_popup(state);
                            }
                        });
                    }
                }
                item_ec.clear();
                if (copy_entry_with_progress(src, dst, state, notify, item_ec) && !state->cancelled.load()) {
                    fs::remove_all(src, item_ec);
                    if (!item_ec) {
                        *moved_count += 1;
                        *last_name = src.filename().string();
                    }
                }
            }
        },
        [this, moved_count, last_name](bool) {
            if (*moved_count > 0) {
                notify_desktop_action("Moved to Desktop", "edit-cut",
                                      *moved_count, *last_name, "Moved", "items moved to Desktop");
                reload_current_directory();
            }
        });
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

bool ExplorerView::can_extract_selection() const {
    auto items = get_selected_or_cursor_items();
    return items.size() == 1 && !items.front()->is_dir && items.front()->category == FileCategory::Archive;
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

void ExplorerView::action_extract_here(const fs::path& archive_path) {
    if (archive_path.empty()) return;
    auto alive = m_alive;
    fs::path parent_dir = archive_path.parent_path();
    fs::path expected_dest = parent_dir / archive_path.stem();
    if (expected_dest.extension() == ".tar") {
        expected_dest = parent_dir / expected_dest.stem();
    }

    ThreadPool::get().enqueue([this, alive, archive_path, parent_dir, expected_dest]() {
        pid_t pid = fork();
        if (pid == 0) {
            std::string arg_str = archive_path.string();
            const char* argv[] = {"miquarchive", "--extract-here", arg_str.c_str(), nullptr};
            execvp("miquarchive", const_cast<char* const*>(argv));
            _exit(127);
        }
        bool ok = false;
        if (pid > 0) {
            int status = 0;
            if (waitpid(pid, &status, 0) > 0 && WIFEXITED(status) && WEXITSTATUS(status) == 0) {
                ok = true;
            }
        }
        if (auto* eng = AppEngine::instance()) {
            eng->post([this, alive, ok, parent_dir, expected_dest]() {
                if (!alive->load()) return;
                if (ok && m_current_dir == parent_dir) {
                    reload_current_directory(expected_dest.string());
                }
            });
        }
    });
}

void ExplorerView::action_extract_to(const fs::path& archive_path) {
    if (archive_path.empty()) return;
    FileOpener::spawn_detached({"miquarchive", "--extract-to", archive_path.string()});
}

void ExplorerView::trigger_extract(const std::shared_ptr<View>& anchor) {
    auto items = get_selected_or_cursor_items();
    if (items.size() != 1 || items.front()->is_dir ||
        items.front()->category != FileCategory::Archive || items.front()->path.empty()) {
        return;
    }
    m_extract_menu = build_extract_menu(items.front()->path);
    if (!m_extract_menu) return;
    if (anchor) {
        m_extract_menu->show_as_dropdown(anchor, PopupGravity::BottomStart, 0, 4);
    } else if (m_window) {
        m_extract_menu->show_at_location(m_window.get(), 40, 80);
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
