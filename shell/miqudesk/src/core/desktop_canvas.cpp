#include "desktop_canvas.hpp"
#include <cstdio>
#include "desk_config.hpp"
#include "desktop_scanner.hpp"
#include "widgets/app_shortcut_widget.hpp"
#include "widgets/clock_widget.hpp"
#include "widgets/system_widget.hpp"
#include "widgets/media_widget.hpp"
#include <sys/poll.h>
#include <sys/eventfd.h>
#include <sys/inotify.h>
#include <unistd.h>
#include <fstream>
#include <sstream>
#include <filesystem>
#include <thread>
#include <iostream>
#include <algorithm>

namespace miqudesk {

namespace fs = std::filesystem;

CanvasRootView::CanvasRootView(DesktopCanvas* canvas) : m_canvas(canvas) {
}

void CanvasRootView::draw(cairo_t* cr, const miqu::Rect& bounds) {
    if (!cr || !m_canvas) return;

    m_canvas->update_canvas_bounds(bounds.width, bounds.height);

    for (const auto& container : m_canvas->get_widgets()) {
        if (container) {
            container->draw(cr);
        }
    }

    m_marquee.draw(cr, 0.0);
}

bool CanvasRootView::on_mouse_button(int lx, int ly, miqu::MouseButton button, bool pressed, const miqu::Rect& bounds) {
    if (!m_canvas) return false;
    auto win = m_canvas->get_window();
    bool is_shift = win && win->has_shift();
    bool is_ctrl = win && win->has_ctrl();

    if (pressed) {
        if (button == miqu::MouseButton::Right) {
            const auto& widgets = m_canvas->get_widgets();
            for (auto it = widgets.rbegin(); it != widgets.rend(); ++it) {
                if (*it && (*it)->contains(lx, ly)) {
                    auto widget = *it;
                    if (!widget->is_selected()) {
                        for (const auto& w : widgets) {
                            if (w) w->set_selected(w == widget);
                        }
                    }
                    if (auto* shortcut_w = dynamic_cast<AppShortcutWidget*>(widget->get_widget().get())) {
                        m_canvas->show_item_context_menu(shortcut_w->get_shortcut(), lx, ly);
                        return true;
                    }
                    if (widget->handle_mouse_button(lx, ly, button, true)) {
                        m_canvas->schedule_redraw();
                        return true;
                    }
                    break;
                }
            }
            for (const auto& w : widgets) {
                if (w) w->set_selected(false);
            }
            m_canvas->schedule_redraw();
            m_canvas->show_empty_context_menu(lx, ly);
            return true;
        }

        // Traverse widgets in reverse order (topmost first)
        const auto& widgets = m_canvas->get_widgets();
        for (auto it = widgets.rbegin(); it != widgets.rend(); ++it) {
            if (*it && (*it)->contains(lx, ly)) {
                auto widget = *it;
                if (is_ctrl) {
                    widget->set_selected(!widget->is_selected());
                } else if (!widget->is_selected()) {
                    for (const auto& w : widgets) {
                        if (w) w->set_selected(w == widget);
                    }
                }
                m_canvas->bring_to_front(widget);
                m_captured_widget = widget;
                if (widget->handle_mouse_button(lx, ly, button, true)) {
                    m_canvas->schedule_redraw();
                    return true;
                }
                break;
            }
        }

        if (button == miqu::MouseButton::Left) {
            std::unordered_set<int> existing;
            for (size_t i = 0; i < widgets.size(); ++i) {
                if (widgets[i] && widgets[i]->is_selected()) {
                    existing.insert(static_cast<int>(i));
                }
            }
            m_marquee.begin(lx, ly, 0.0, is_shift, is_ctrl, &existing);
            if (!is_shift && !is_ctrl) {
                for (const auto& w : widgets) {
                    if (w) w->set_selected(false);
                }
            }
            m_canvas->schedule_redraw();
            return true;
        }
    } else {
        if (button == miqu::MouseButton::Left && m_marquee.candidate) {
            m_marquee.end();
            m_canvas->schedule_redraw();
            return true;
        }
        // Pointer release
        if (m_captured_widget) {
            auto widget = m_captured_widget;
            m_captured_widget = nullptr;
            if (widget->handle_mouse_button(lx, ly, button, false)) {
                m_canvas->save_config();
                m_canvas->schedule_redraw();
                return true;
            }
        }
    }
    return false;
}

bool CanvasRootView::on_mouse_move(int lx, int ly, const miqu::Rect& bounds) {
    if (!m_canvas) return false;

    if (m_marquee.candidate) {
        if (m_marquee.update(lx, ly, 0.0, bounds)) {
            double rx1, ry1, rx2, ry2;
            m_marquee.normalized_content_rect(rx1, ry1, rx2, ry2);

            const auto& widgets = m_canvas->get_widgets();
            std::unordered_set<int> hits;
            for (size_t i = 0; i < widgets.size(); ++i) {
                const auto& w = widgets[i];
                if (!w) continue;
                double wx1 = w->get_x();
                double wy1 = w->get_y();
                double wx2 = wx1 + w->get_width();
                double wy2 = wy1 + w->get_height();
                if (miqu::MarqueeState::rects_intersect(rx1, ry1, rx2, ry2, wx1, wy1, wx2, wy2)) {
                    hits.insert(static_cast<int>(i));
                }
            }

            auto new_sel = m_marquee.combine_marks(hits);
            for (size_t i = 0; i < widgets.size(); ++i) {
                if (widgets[i]) {
                    widgets[i]->set_selected(new_sel.count(static_cast<int>(i)) > 0);
                }
            }
        }
        m_canvas->schedule_redraw();
        return true;
    }

    if (m_captured_widget) {
        int prev_x = m_captured_widget->get_x();
        int prev_y = m_captured_widget->get_y();
        if (m_captured_widget->handle_mouse_move(lx, ly)) {
            if (m_captured_widget->is_dragging() && m_captured_widget->is_selected()) {
                int dx = m_captured_widget->get_x() - prev_x;
                int dy = m_captured_widget->get_y() - prev_y;
                if (dx != 0 || dy != 0) {
                    for (const auto& w : m_canvas->get_widgets()) {
                        if (w && w != m_captured_widget && w->is_selected()) {
                            w->set_position(std::max(0, w->get_x() + dx),
                                            std::max(0, w->get_y() + dy));
                        }
                    }
                }
            }
            m_canvas->schedule_redraw();
            return true;
        }
    } else {
        bool handled = false;
        for (const auto& w : m_canvas->get_widgets()) {
            if (w && w->handle_mouse_move(lx, ly)) {
                handled = true;
            }
        }
        if (handled) {
            m_canvas->schedule_redraw();
            return true;
        }
    }
    return false;
}

DesktopCanvas::DesktopCanvas(miqu::AppEngine* engine) : m_engine(engine) {}

DesktopCanvas::~DesktopCanvas() {
    {
        std::lock_guard<std::mutex> lock(m_timer_mutex);
        m_running = false;
    }
    m_timer_cv.notify_all();

    if (m_reload_event_fd >= 0) {
        uint64_t val = 1;
        write(m_reload_event_fd, &val, sizeof(val));
    }
    if (m_watcher_thread.joinable()) {
        m_watcher_thread.join();
    }
    if (m_timer_thread.joinable()) {
        m_timer_thread.join();
    }
    if (m_inotify_fd >= 0) {
        ::close(m_inotify_fd);
        m_inotify_fd = -1;
    }
    if (m_reload_event_fd >= 0) {
        ::close(m_reload_event_fd);
        m_reload_event_fd = -1;
    }
}

bool DesktopCanvas::init() {
    if (!m_engine) return false;

    m_edit_mode = DeskConfig::get().edit_mode;
    m_root_view = std::make_shared<CanvasRootView>(this);

    // Create desktop layer covering LayerBottom, respecting exclusive zones (e.g. miqubar)
    m_window = miqu::WindowBuilder::create()
        ->role(miqu::WindowRole::LayerBottom)
        ->title("miqudesk")
        ->appId("miqudesk")
        ->exclusiveZone(0)
        ->keyboardInteractive(false)
        ->closeOnClickOutside(false)
        ->closeOnEscape(false)
        ->contentView(m_root_view)
        ->onClose([this]() {
            {
                std::lock_guard<std::mutex> lock(m_timer_mutex);
                m_running = false;
            }
            m_timer_cv.notify_all();
        })
        ->build();

    if (!m_window) {
        std::cerr << "[miqudesk] Failed to create desktop canvas window." << std::endl;
        return false;
    }

    m_engine->add_theme_change_listener([this]() {
        request_reload();
    });

    setup_timer();
    setup_watcher();
    return true;
}

void DesktopCanvas::add_widget(std::shared_ptr<Widget> widget, int x, int y, int width, int height) {
    m_widgets.push_back(std::make_shared<WidgetContainer>(std::move(widget), x, y, width, height));
}

void DesktopCanvas::bring_to_front(const std::shared_ptr<WidgetContainer>& widget) {
    auto it = std::find(m_widgets.begin(), m_widgets.end(), widget);
    if (it != m_widgets.end() && it != m_widgets.end() - 1) {
        auto w = *it;
        m_widgets.erase(it);
        m_widgets.push_back(w);
    }
}

void DesktopCanvas::tick() {
    for (const auto& w : m_widgets) {
        if (w) {
            w->tick();
        }
    }
    schedule_redraw();
}

void DesktopCanvas::schedule_redraw() {
    if (m_window) {
        m_window->schedule_redraw();
    }
}

void DesktopCanvas::setup_timer() {
    // Spawn timer thread to trigger tick every second on the main loop
    m_timer_thread = std::thread([this]() {
        std::unique_lock<std::mutex> lock(m_timer_mutex);
        while (m_running) {
            if (m_timer_cv.wait_for(lock, std::chrono::seconds(1), [this]() { return !m_running; })) {
                break;
            }
            if (m_engine) {
                m_engine->post([this]() {
                    if (m_running) {
                        tick();
                    }
                });
            }
        }
    });
}

void DesktopCanvas::setup_watcher() {
    m_inotify_fd = inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
    m_reload_event_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);

    auto add_watch_dir = [this](const std::string& dir) {
        if (m_inotify_fd >= 0 && fs::exists(dir)) {
            inotify_add_watch(m_inotify_fd, dir.c_str(),
                IN_CLOSE_WRITE | IN_MOVED_TO | IN_MOVED_FROM | IN_CREATE | IN_DELETE);
            std::cout << "[miqudesk] Hot reload watching directory: " << dir << std::endl;
        }
    };

    for (const auto& d : DeskConfig::get().get_watched_dirs()) {
        add_watch_dir(d);
    }

    m_watcher_thread = std::thread([this]() {
        struct pollfd pfd[2];
        pfd[0].fd = m_inotify_fd;
        pfd[0].events = POLLIN;
        pfd[1].fd = m_reload_event_fd;
        pfd[1].events = POLLIN;

        while (m_running) {
            int nfds = (m_reload_event_fd >= 0) ? 2 : 1;
            int ret = poll(pfd, nfds, -1);
            if (!m_running) break;
            if (ret <= 0) continue;

            bool trigger_reload = false;

            if ((pfd[1].revents & POLLIN) && m_reload_event_fd >= 0) {
                uint64_t val = 0;
                while (read(m_reload_event_fd, &val, sizeof(val)) > 0) {}
                trigger_reload = true;
            }

            if (pfd[0].revents & POLLIN) {
                alignas(struct inotify_event) char buffer[4096];
                while (true) {
                    ssize_t len = read(m_inotify_fd, buffer, sizeof(buffer));
                    if (len <= 0) break;
                    ssize_t offset = 0;
                    while (offset < len) {
                        const auto* ev = reinterpret_cast<const struct inotify_event*>(buffer + offset);
                        offset += static_cast<ssize_t>(sizeof(struct inotify_event) + ev->len);

                        // IN_IGNORED is strictly a kernel teardown acknowledgment, never a content change.
                        if (ev->mask & IN_IGNORED) continue;
                        // Ignore directory-self events (len == 0).
                        if (ev->len == 0) continue;
                        if (ev->mask & (IN_CLOSE_WRITE | IN_MOVED_TO | IN_MOVED_FROM | IN_CREATE | IN_DELETE)) {
                            trigger_reload = true;
                        }
                    }
                }
            }

            if (trigger_reload && m_running && m_engine) {
                bool expected = false;
                if (m_reload_pending.compare_exchange_strong(expected, true)) {
                    // Debounce (150ms) via event-loop timer instead of sleeping on the watcher thread.
                    m_engine->post_delayed(150, [this]() {
                        m_reload_pending.store(false);
                        if (m_running) {
                            reload_config();
                        }
                    });
                }
            }
        }
    });
}

void DesktopCanvas::update_canvas_bounds(int width, int height) {
    if (width <= 0 || height <= 0) return;
    if (width == m_last_canvas_width && height == m_last_canvas_height) return;

    m_last_canvas_width = width;
    m_last_canvas_height = height;
    m_has_initial_layout = true;

    arrange_shortcuts();
    load_config();
    resolve_unpositioned_shortcuts();

    for (const auto& wc : m_widgets) {
        if (!wc) continue;
        if (wc->get_widget() && wc->get_widget()->get_id() == "clock" &&
            m_saved_widget_ids.find("clock") == m_saved_widget_ids.end()) {
            const auto& cfg = DeskConfig::get();
            int target_x = (cfg.clock_x < 0) ? (width - wc->get_width()) / 2 : wc->get_x();
            int target_y = (cfg.clock_y < 0) ? (height - wc->get_height()) / 2 : wc->get_y();
            wc->set_position(target_x, target_y);
        }
        int max_x = std::max(0, width - wc->get_width());
        int max_y = std::max(0, height - wc->get_height());
        int clamped_x = std::clamp(wc->get_x(), 0, max_x);
        int clamped_y = std::clamp(wc->get_y(), 0, max_y);
        if (clamped_x != wc->get_x() || clamped_y != wc->get_y()) {
            wc->set_position(clamped_x, clamped_y);
        }
    }
}

namespace {

struct GridRect {
    int x;
    int y;
    int w;
    int h;
};

bool rects_intersect(const GridRect& a, const GridRect& b) {
    return a.x < (b.x + b.w) && (a.x + a.w) > b.x &&
           a.y < (b.y + b.h) && (a.y + a.h) > b.y;
}

struct DesktopGridMetrics {
    int start_x;
    int start_y;
    int col_spacing;
    int row_spacing;
    int item_w;
    int item_h;
    int rows_per_col;
    int max_cols;
};

DesktopGridMetrics compute_grid_metrics(const std::shared_ptr<miqu::Window>& window,
                                        int last_w, int last_h) {
    const auto& cfg = DeskConfig::get();
    int canvas_w = (window && window->get_width() > 0) ? window->get_width() : last_w;
    int canvas_h = (window && window->get_height() > 0) ? window->get_height() : last_h;

    DesktopGridMetrics g{};
    g.start_x = cfg.shortcuts_start_x;
    g.start_y = cfg.shortcuts_start_y;
    g.col_spacing = std::max(1, cfg.col_spacing);
    g.row_spacing = std::max(1, cfg.row_spacing);
    g.item_w = cfg.shortcut_width;
    g.item_h = cfg.shortcut_height;

    g.rows_per_col = std::max(1, cfg.items_per_col);
    if (canvas_h > g.start_y + g.item_h) {
        int bottom_margin = std::min(g.start_y, 24);
        int available_h = canvas_h - g.start_y - bottom_margin;
        g.rows_per_col = std::max(1, (available_h - g.item_h) / g.row_spacing + 1);
    }

    g.max_cols = 32;
    if (canvas_w > g.start_x + g.item_w) {
        int right_margin = std::min(g.start_x, 24);
        int available_w = canvas_w - g.start_x - right_margin;
        g.max_cols = std::max(1, (available_w - g.item_w) / g.col_spacing + 1);
    }
    return g;
}

std::vector<GridRect> collect_occupied_rects(const std::vector<std::shared_ptr<WidgetContainer>>& widgets,
                                             const WidgetContainer* exclude_wc,
                                             bool include_shortcuts) {
    constexpr int kWidgetPadding = 8;
    std::vector<GridRect> occupied;
    for (const auto& wc : widgets) {
        if (!wc || !wc->get_widget() || wc.get() == exclude_wc) continue;
        bool is_shortcut = (wc->get_widget()->get_id().rfind("shortcut_", 0) == 0);
        if (is_shortcut) {
            if (include_shortcuts) {
                occupied.push_back({wc->get_x(), wc->get_y(), wc->get_width(), wc->get_height()});
            }
        } else {
            occupied.push_back({
                wc->get_x() - kWidgetPadding,
                wc->get_y() - kWidgetPadding,
                wc->get_width() + kWidgetPadding * 2,
                wc->get_height() + kWidgetPadding * 2
            });
        }
    }
    return occupied;
}

bool is_slot_free(int x, int y, const DesktopGridMetrics& g, const std::vector<GridRect>& occupied) {
    GridRect candidate{x, y, g.item_w, g.item_h};
    for (const auto& r : occupied) {
        if (rects_intersect(candidate, r)) return false;
    }
    return true;
}

std::pair<int, int> find_free_grid_pos(const DesktopGridMetrics& g,
                                       const std::vector<GridRect>& occupied,
                                       int lx, int ly) {
    if (lx >= 0 && ly >= 0) {
        int target_col = std::clamp((lx - g.start_x) / g.col_spacing, 0, g.max_cols - 1);
        int target_row = std::clamp((ly - g.start_y) / g.row_spacing, 0, g.rows_per_col - 1);

        int best_x = g.start_x + target_col * g.col_spacing;
        int best_y = g.start_y + target_row * g.row_spacing;
        if (is_slot_free(best_x, best_y, g, occupied)) {
            return {best_x, best_y};
        }

        long long best_dist = -1;
        for (int col = 0; col < g.max_cols; ++col) {
            for (int row = 0; row < g.rows_per_col; ++row) {
                int cx = g.start_x + col * g.col_spacing;
                int cy = g.start_y + row * g.row_spacing;
                if (!is_slot_free(cx, cy, g, occupied)) continue;
                long long dx = static_cast<long long>(cx + g.item_w / 2 - lx);
                long long dy = static_cast<long long>(cy + g.item_h / 2 - ly);
                long long dist = dx * dx + dy * dy;
                if (best_dist < 0 || dist < best_dist) {
                    best_dist = dist;
                    best_x = cx;
                    best_y = cy;
                }
            }
        }
        if (best_dist >= 0) {
            return {best_x, best_y};
        }
    }

    for (int col = 0; col < g.max_cols * 2; ++col) {
        for (int row = 0; row < g.rows_per_col; ++row) {
            int cx = g.start_x + col * g.col_spacing;
            int cy = g.start_y + row * g.row_spacing;
            if (is_slot_free(cx, cy, g, occupied)) {
                return {cx, cy};
            }
        }
    }
    return {g.start_x, g.start_y};
}

} // namespace

void DesktopCanvas::arrange_shortcuts() {
    DesktopGridMetrics g = compute_grid_metrics(m_window, m_last_canvas_width, m_last_canvas_height);
    std::vector<GridRect> reserved = collect_occupied_rects(m_widgets, nullptr, false);

    std::vector<std::shared_ptr<WidgetContainer>> shortcuts;
    for (const auto& wc : m_widgets) {
        if (!wc || !wc->get_widget()) continue;
        if (wc->get_widget()->get_id().rfind("shortcut_", 0) == 0) {
            shortcuts.push_back(wc);
        }
    }

    if (shortcuts.empty()) return;

    int col = 0;
    int row = 0;
    for (const auto& wc : shortcuts) {
        int placed_x = g.start_x + col * g.col_spacing;
        int placed_y = g.start_y + row * g.row_spacing;

        for (int attempts = 0; attempts < 2000; ++attempts) {
            int cx = g.start_x + col * g.col_spacing;
            int cy = g.start_y + row * g.row_spacing;

            ++row;
            if (row >= g.rows_per_col) {
                row = 0;
                ++col;
            }

            if (is_slot_free(cx, cy, g, reserved)) {
                placed_x = cx;
                placed_y = cy;
                break;
            }
        }

        wc->set_position(placed_x, placed_y);
        wc->set_size(g.item_w, g.item_h);
    }
}

void DesktopCanvas::resolve_unpositioned_shortcuts() {
    DesktopGridMetrics g = compute_grid_metrics(m_window, m_last_canvas_width, m_last_canvas_height);
    for (const auto& wc : m_widgets) {
        if (!wc || !wc->get_widget()) continue;
        const std::string id = wc->get_widget()->get_id();
        if (id.rfind("shortcut_", 0) != 0) continue;
        if (m_saved_widget_ids.count(id) > 0) continue;

        auto occupied = collect_occupied_rects(m_widgets, wc.get(), true);
        if (!is_slot_free(wc->get_x(), wc->get_y(), g, occupied)) {
            auto [nx, ny] = find_free_grid_pos(g, occupied, -1, -1);
            wc->set_position(nx, ny);
            wc->set_size(g.item_w, g.item_h);
        }
    }
}

void DesktopCanvas::place_shortcut_near(const fs::path& item_path, int lx, int ly) {
    if (item_path.empty()) return;
    std::shared_ptr<WidgetContainer> target_wc;
    for (const auto& wc : m_widgets) {
        if (!wc || !wc->get_widget()) continue;
        if (auto* sw = dynamic_cast<AppShortcutWidget*>(wc->get_widget().get())) {
            if (sw->get_shortcut().path == item_path) {
                target_wc = wc;
                break;
            }
        }
    }
    if (!target_wc) return;

    DesktopGridMetrics g = compute_grid_metrics(m_window, m_last_canvas_width, m_last_canvas_height);
    auto occupied = collect_occupied_rects(m_widgets, target_wc.get(), true);
    auto [nx, ny] = find_free_grid_pos(g, occupied, lx, ly);
    target_wc->set_position(nx, ny);
    target_wc->set_size(g.item_w, g.item_h);
    save_config();
    schedule_redraw();
}

void DesktopCanvas::reload_shortcuts(bool apply_saved_positions) {
    const auto& cfg = DeskConfig::get();

    // 1. Remove existing shortcut widgets from m_widgets
    m_widgets.erase(
        std::remove_if(m_widgets.begin(), m_widgets.end(), [](const std::shared_ptr<WidgetContainer>& wc) {
            if (!wc || !wc->get_widget()) return false;
            return wc->get_widget()->get_id().rfind("shortcut_", 0) == 0;
        }),
        m_widgets.end()
    );

    // 2. Scan current desktop shortcuts
    auto shortcuts = DesktopScanner::get_shortcuts(m_sort_field, m_sort_ascending, m_folders_first);
    for (const auto& sc : shortcuts) {
        auto shortcut_w = std::make_shared<AppShortcutWidget>(sc);
        add_widget(shortcut_w, cfg.shortcuts_start_x, cfg.shortcuts_start_y, cfg.shortcut_width, cfg.shortcut_height);
    }

    // 3. Auto-arrange vertically in columns, skipping widget-reserved areas
    arrange_shortcuts();

    // 4. Re-apply any saved custom coordinates from desktop.conf unless sorting/auto-arranging
    if (apply_saved_positions) {
        load_config();
        resolve_unpositioned_shortcuts();
    }
}

void DesktopCanvas::sync_builtin_widgets() {
    const auto& cfg = DeskConfig::get();

    // 1. Clock Widget
    auto clock_it = std::find_if(m_widgets.begin(), m_widgets.end(), [](const std::shared_ptr<WidgetContainer>& wc) {
        return wc && wc->get_widget() && wc->get_widget()->get_id() == "clock";
    });

    if (cfg.clock_enabled) {
        if (clock_it == m_widgets.end()) {
            auto clock_w = std::make_shared<ClockWidget>();
            auto win = get_window();
            int cw = (win && win->get_width() > 0) ? win->get_width() : m_last_canvas_width;
            int ch = (win && win->get_height() > 0) ? win->get_height() : m_last_canvas_height;
            int cx = (cfg.clock_x < 0) ? ((cw > 0 ? cw : 1920) - cfg.clock_width) / 2 : cfg.clock_x;
            int cy = (cfg.clock_y < 0) ? ((ch > 0 ? ch : 1080) - cfg.clock_height) / 2 : cfg.clock_y;
            add_widget(clock_w, cx, cy, cfg.clock_width, cfg.clock_height);
        }
    } else {
        if (clock_it != m_widgets.end()) {
            m_widgets.erase(clock_it);
        }
    }

    // 2. System Widget
    auto sys_it = std::find_if(m_widgets.begin(), m_widgets.end(), [](const std::shared_ptr<WidgetContainer>& wc) {
        return wc && wc->get_widget() && wc->get_widget()->get_id() == "system";
    });

    if (cfg.system_enabled) {
        if (sys_it == m_widgets.end()) {
            auto sys_w = std::make_shared<SystemWidget>();
            add_widget(sys_w, cfg.system_x, cfg.system_y, cfg.system_width, cfg.system_height);
        }
    } else {
        if (sys_it != m_widgets.end()) {
            m_widgets.erase(sys_it);
        }
    }

    // 3. Media Widget
    auto media_it = std::find_if(m_widgets.begin(), m_widgets.end(), [](const std::shared_ptr<WidgetContainer>& wc) {
        return wc && wc->get_widget() && wc->get_widget()->get_id() == "media";
    });

    if (cfg.media_enabled) {
        if (media_it == m_widgets.end()) {
            auto media_w = std::make_shared<MediaWidget>();
            auto win = get_window();
            int cw = (win && win->get_width() > 0) ? win->get_width() : m_last_canvas_width;
            int ch = (win && win->get_height() > 0) ? win->get_height() : m_last_canvas_height;
            int mx = (cfg.media_x < 0) ? ((cw > 0 ? cw : 1920) - cfg.media_width) / 2 : cfg.media_x;
            int my = (cfg.media_y < 0) ? ((ch > 0 ? ch : 1080) - cfg.media_height) / 2 + 180 : cfg.media_y;
            add_widget(media_w, mx, my, cfg.media_width, cfg.media_height);
        }
    } else {
        if (media_it != m_widgets.end()) {
            m_widgets.erase(media_it);
        }
    }
}

void DesktopCanvas::reload_config() {
    std::cout << "[miqudesk] Hot reload triggered. Reloading configuration, theme, and desktop shortcuts..." << std::endl;
    DeskConfig::get().load();
    sync_builtin_widgets();
    for (const auto& w : m_widgets) {
        if (w) {
            w->on_config_reload();
        }
    }
    reload_shortcuts();
    load_config();
    schedule_redraw();
}

void DesktopCanvas::request_reload() {
    if (m_reload_event_fd >= 0) {
        uint64_t val = 1;
        write(m_reload_event_fd, &val, sizeof(val));
    }
}

static std::string get_config_path() {
    std::string user_cfg_dir = miqu::FsUtils::get_user_config_dir("miqudesk");
    if (!user_cfg_dir.empty()) {
        return user_cfg_dir + "/desktop.conf";
    }
    return "";
}

void DesktopCanvas::load_config() {
    m_saved_widget_ids.clear();
    std::string path = get_config_path();
    if (path.empty() || !fs::exists(path)) return;

    std::ifstream file(path);
    if (!file.is_open()) return;

    std::string line;
    std::string current_section;

    while (std::getline(file, line)) {
        if (line.empty() || line[0] == '#' || line[0] == ';') continue;

        if (line.front() == '[' && line.back() == ']') {
            current_section = line.substr(1, line.size() - 2);
            continue;
        }

        auto eq = line.find('=');
        if (eq == std::string::npos) continue;

        std::string key = line.substr(0, eq);
        std::string val = line.substr(eq + 1);

        // Trim
        key.erase(0, key.find_first_not_of(" \t"));
        key.erase(key.find_last_not_of(" \t") + 1);
        val.erase(0, val.find_first_not_of(" \t"));
        val.erase(val.find_last_not_of(" \t") + 1);

        for (auto& wc : m_widgets) {
            if (wc && wc->get_widget() && wc->get_widget()->get_id() == current_section) {
                try {
                    if (key == "x") { wc->set_position(std::stoi(val), wc->get_y()); m_saved_widget_ids.insert(current_section); }
                    else if (key == "y") { wc->set_position(wc->get_x(), std::stoi(val)); m_saved_widget_ids.insert(current_section); }
                    else if (key == "width") wc->set_size(std::stoi(val), wc->get_height());
                    else if (key == "height") wc->set_size(wc->get_width(), std::stoi(val));
                } catch (const std::exception& e) { std::fprintf(stderr, "[desktop_canvas] Ignored error: %s\n", e.what()); }
            }
        }
    }
}

void DesktopCanvas::save_config() {
    std::string path = get_config_path();
    if (path.empty()) return;

    try {
        fs::path p(path);
        if (!fs::exists(p.parent_path())) {
            fs::create_directories(p.parent_path());
        }

        std::ofstream file(path);
        if (!file.is_open()) return;

        file << "# miqudesk saved layout state\n\n";
        for (const auto& wc : m_widgets) {
            if (wc && wc->get_widget()) {
                file << "[" << wc->get_widget()->get_id() << "]\n";
                file << "x = " << wc->get_x() << "\n";
                file << "y = " << wc->get_y() << "\n";
                file << "width = " << wc->get_width() << "\n";
                file << "height = " << wc->get_height() << "\n\n";
            }
        }
    } catch (const std::exception& e) { std::fprintf(stderr, "[desktop_canvas] Ignored error: %s\n", e.what()); }
}

} // namespace miqudesk
