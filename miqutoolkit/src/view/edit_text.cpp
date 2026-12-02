#include "miqutoolkit/view/edit_text.hpp"
#include "miqutoolkit/view/card_view.hpp"
#include "miqutoolkit/view/scroll_view.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/core/window.hpp"
#include <pango/pangocairo.h>
#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <sys/wait.h>
#include <fcntl.h>
#include <unistd.h>
namespace miqu {

namespace {

std::string& internal_clipboard() {
    static std::string s_clip;
    return s_clip;
}

bool write_pipe_exec(const char* prog, const char* const argv[], const std::string& data) {
    int pipefd[2];
    if (pipe(pipefd) != 0) return false;
    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        return false;
    }
    if (pid == 0) {
        close(pipefd[1]);
        dup2(pipefd[0], STDIN_FILENO);
        close(pipefd[0]);
        int devnull = open("/dev/null", O_RDWR);
        if (devnull >= 0) {
            dup2(devnull, STDOUT_FILENO);
            dup2(devnull, STDERR_FILENO);
            close(devnull);
        }
        execvp(prog, const_cast<char* const*>(argv));
        _exit(127);
    }
    close(pipefd[0]);
    size_t written = 0;
    while (written < data.size()) {
        ssize_t n = write(pipefd[1], data.data() + written, data.size() - written);
        if (n <= 0) break;
        written += static_cast<size_t>(n);
    }
    close(pipefd[1]);
    int status = 0;
    waitpid(pid, &status, 0);
    return WIFEXITED(status) && WEXITSTATUS(status) == 0;
}

bool read_pipe_exec(const char* prog, const char* const argv[], std::string& out) {
    int pipefd[2];
    if (pipe(pipefd) != 0) return false;
    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        return false;
    }
    if (pid == 0) {
        close(pipefd[0]);
        dup2(pipefd[1], STDOUT_FILENO);
        close(pipefd[1]);
        int devnull = open("/dev/null", O_RDWR);
        if (devnull >= 0) {
            dup2(devnull, STDERR_FILENO);
            close(devnull);
        }
        execvp(prog, const_cast<char* const*>(argv));
        _exit(127);
    }
    close(pipefd[1]);
    out.clear();
    char buf[4096];
    ssize_t n;
    while ((n = read(pipefd[0], buf, sizeof(buf))) > 0) {
        out.append(buf, static_cast<size_t>(n));
    }
    close(pipefd[0]);
    int status = 0;
    waitpid(pid, &status, 0);
    return WIFEXITED(status) && WEXITSTATUS(status) == 0;
}

} // namespace

void EditText::invalidate_tiles() const {
    for (auto& tile : m_tiles) {
        if (tile.surface) {
            cairo_surface_destroy(tile.surface);
        }
    }
    m_tiles.clear();
}

EditText::~EditText() {
    invalidate_tiles();
    if (m_cached_layout) {
        g_object_unref(m_cached_layout);
        m_cached_layout = nullptr;
    }
}

void EditText::set_window(Window* win) {
    View::set_window(win);
    if (win && m_focused && is_focusable()) {
        win->set_focused_view(this);
    }
}

void EditText::set_editable(bool editable) {
    if (m_editable != editable) {
        m_editable = editable;
        if (!m_editable && has_focus()) {
            clear_focus();
        }
        request_redraw();
    }
}

void EditText::set_focused(bool focus) {
    if (focus && !m_editable) return;
    if (m_focused != focus) {
        m_focused = focus;
        if (focus) {
            m_needs_scroll_to_cursor = true;
            if (is_focusable()) {
                request_focus();
            }
        } else {
            if (has_focus()) {
                clear_focus();
            }
        }
        request_redraw();
    }
}

void EditText::on_focus_changed(bool focused) {
    if (m_focused != focused) {
        m_focused = focused;
        if (focused) {
            m_needs_scroll_to_cursor = true;
        }
        if (m_on_focus_changed) {
            m_on_focus_changed(focused);
        }
        request_redraw();
    }
}

void EditText::set_text(std::string text) {
    m_text = std::move(text);
    m_cursor_pos = static_cast<int>(m_text.size());
    m_selection_anchor = m_cursor_pos;
    m_mouse_selecting = false;
    m_undo_stack.clear();
    m_redo_stack.clear();
    m_needs_scroll_to_cursor = true;
    m_layout_dirty = true;
}

void EditText::clear() {
    m_text.clear();
    m_cursor_pos = 0;
    m_selection_anchor = 0;
    m_mouse_selecting = false;
    m_layout_dirty = true;
}

int EditText::prev_utf8_pos(int pos) const {
    if (pos <= 0) return 0;
    int p = std::min(pos, static_cast<int>(m_text.size())) - 1;
    while (p > 0 && (static_cast<unsigned char>(m_text[p]) & 0xC0) == 0x80) {
        --p;
    }
    return p;
}

int EditText::next_utf8_pos(int pos) const {
    int n = static_cast<int>(m_text.size());
    if (pos >= n) return n;
    int p = std::max(0, pos) + 1;
    while (p < n && (static_cast<unsigned char>(m_text[p]) & 0xC0) == 0x80) {
        ++p;
    }
    return p;
}

void EditText::notify_text_changed() {
    if (m_on_text_changed) {
        m_on_text_changed(std::static_pointer_cast<EditText>(shared_from_this()), m_text);
    }
}

void EditText::push_undo() {
    constexpr size_t kMaxUndo = 200;
    if (!m_undo_stack.empty()) {
        const auto& top = m_undo_stack.back();
        if (top.text == m_text && top.cursor_pos == m_cursor_pos && top.selection_anchor == m_selection_anchor) {
            return;
        }
    }
    m_undo_stack.push_back({m_text, m_cursor_pos, m_selection_anchor});
    if (m_undo_stack.size() > kMaxUndo) {
        m_undo_stack.erase(m_undo_stack.begin());
    }
    m_redo_stack.clear();
}

void EditText::clear_undo_history() {
    m_undo_stack.clear();
    m_redo_stack.clear();
}

bool EditText::undo() {
    if (m_undo_stack.empty()) return false;
    m_redo_stack.push_back({m_text, m_cursor_pos, m_selection_anchor});
    auto entry = std::move(m_undo_stack.back());
    m_undo_stack.pop_back();
    m_text = std::move(entry.text);
    m_cursor_pos = std::clamp(entry.cursor_pos, 0, static_cast<int>(m_text.size()));
    m_selection_anchor = std::clamp(entry.selection_anchor, 0, static_cast<int>(m_text.size()));
    m_layout_dirty = true;
    m_needs_scroll_to_cursor = true;
    notify_text_changed();
    if (m_window) m_window->schedule_redraw();
    return true;
}

bool EditText::redo() {
    if (m_redo_stack.empty()) return false;
    m_undo_stack.push_back({m_text, m_cursor_pos, m_selection_anchor});
    auto entry = std::move(m_redo_stack.back());
    m_redo_stack.pop_back();
    m_text = std::move(entry.text);
    m_cursor_pos = std::clamp(entry.cursor_pos, 0, static_cast<int>(m_text.size()));
    m_selection_anchor = std::clamp(entry.selection_anchor, 0, static_cast<int>(m_text.size()));
    m_layout_dirty = true;
    m_needs_scroll_to_cursor = true;
    notify_text_changed();
    if (m_window) m_window->schedule_redraw();
    return true;
}

std::string EditText::get_selected_text() const {
    if (!has_selection()) return "";
    int start = selection_start();
    int end = selection_end();
    return m_text.substr(start, end - start);
}

void EditText::set_selection(int anchor, int cursor) {
    int n = static_cast<int>(m_text.size());
    m_selection_anchor = std::clamp(anchor, 0, n);
    m_cursor_pos = std::clamp(cursor, 0, n);
    if (m_window) m_window->schedule_redraw();
}

void EditText::select_all() {
    m_selection_anchor = 0;
    m_cursor_pos = static_cast<int>(m_text.size());
    if (m_window) m_window->schedule_redraw();
}

void EditText::clear_selection() {
    if (m_selection_anchor != m_cursor_pos) {
        m_selection_anchor = m_cursor_pos;
        if (m_window) m_window->schedule_redraw();
    }
}

void EditText::delete_selection() {
    if (!has_selection()) return;
    int start = selection_start();
    int end = selection_end();
    m_text.erase(start, end - start);
    m_cursor_pos = start;
    m_selection_anchor = start;
    m_layout_dirty = true;
}

bool EditText::copy() const {
    if (!has_selection() || m_password_mode) return false;
    std::string sel = get_selected_text();
    internal_clipboard() = sel;
    const char* wl_argv[] = {"wl-copy", "--", nullptr};
    if (!write_pipe_exec("wl-copy", wl_argv, sel)) {
        const char* xclip_argv[] = {"xclip", "-selection", "clipboard", nullptr};
        write_pipe_exec("xclip", xclip_argv, sel);
    }
    return true;
}

bool EditText::cut() {
    if (!m_editable || !has_selection() || m_password_mode) return false;
    copy();
    push_undo();
    delete_selection();
    m_needs_scroll_to_cursor = true;
    notify_text_changed();
    if (m_window) m_window->schedule_redraw();
    return true;
}

bool EditText::paste() {
    if (!m_editable) return false;
    std::string clip;
    const char* wl_argv[] = {"wl-paste", "--no-newline", nullptr};
    if (!read_pipe_exec("wl-paste", wl_argv, clip) || clip.empty()) {
        std::string xclip;
        const char* xclip_argv[] = {"xclip", "-o", "-selection", "clipboard", nullptr};
        if (read_pipe_exec("xclip", xclip_argv, xclip) && !xclip.empty()) {
            clip = std::move(xclip);
        } else {
            clip = internal_clipboard();
        }
    }
    if (clip.empty()) return false;
    if (!m_multiline) {
        // Strip newlines for single-line inputs
        clip.erase(std::remove(clip.begin(), clip.end(), '\n'), clip.end());
        clip.erase(std::remove(clip.begin(), clip.end(), '\r'), clip.end());
    }
    push_undo();
    if (has_selection()) {
        delete_selection();
    }
    m_text.insert(m_cursor_pos, clip);
    m_cursor_pos += static_cast<int>(clip.size());
    m_selection_anchor = m_cursor_pos;
    m_layout_dirty = true;
    m_needs_scroll_to_cursor = true;
    notify_text_changed();
    if (m_window) m_window->schedule_redraw();
    return true;
}

void EditText::set_word_wrap(bool wrap) {
    if (m_word_wrap != wrap) {
        m_word_wrap = wrap;
        m_layout_dirty = true;
        m_tiles_dirty = true;
        if (m_window) m_window->schedule_redraw();
    }
}

void EditText::set_show_line_numbers(bool show) {
    if (m_show_line_numbers != show) {
        m_show_line_numbers = show;
        m_layout_dirty = true;
        m_tiles_dirty = true;
        if (m_window) m_window->schedule_redraw();
    }
}

int EditText::compute_gutter_width(int& out_char_w) const {
    if (!m_multiline || !m_show_line_numbers) {
        out_char_w = 0;
        return 0;
    }
    int lines = 1;
    for (char c : m_text) {
        if (c == '\n') ++lines;
    }
    int digits = 2;
    int tmp = lines;
    while (tmp >= 100) {
        tmp /= 10;
        ++digits;
    }
    auto config = Config::get();
    int font_size = m_font_size > 0 ? m_font_size : (config->metrics.font_size > 0 ? config->metrics.font_size : 11);
    out_char_w = std::max(7, static_cast<int>(std::ceil(font_size * 0.68)));
    return digits * out_char_w + 20;
}

PangoLayout* EditText::ensure_layout(cairo_t* cr, int avail_text_w, int& out_text_w, int& out_text_h) const {
    auto config = Config::get();
    bool is_hint = m_text.empty();

    std::string font_family = !m_font_family.empty() ? m_font_family :
        (m_multiline ? "Monospace" : (!config->metrics.font_family.empty() ? config->metrics.font_family : "Sans"));
    int font_size = m_font_size > 0 ? m_font_size : (config->metrics.font_size > 0 ? config->metrics.font_size : 11);
    std::string font_desc_str = font_family + " " + std::to_string(font_size);

    if (!m_cached_layout) {
        if (cr) {
            m_cached_layout = pango_cairo_create_layout(cr);
        } else {
            cairo_surface_t* temp_surf = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, 1, 1);
            cairo_t* temp_cr = cairo_create(temp_surf);
            m_cached_layout = pango_cairo_create_layout(temp_cr);
            cairo_destroy(temp_cr);
            cairo_surface_destroy(temp_surf);
        }
        m_layout_dirty = true;
    } else if (cr) {
        pango_cairo_update_layout(cr, m_cached_layout);
    }

    if (m_layout_dirty ||
        m_cached_avail_w != avail_text_w ||
        m_cached_font_desc != font_desc_str ||
        m_cached_is_hint != is_hint ||
        m_cached_multiline != m_multiline ||
        m_cached_password != m_password_mode ||
        m_cached_word_wrap != m_word_wrap) {

        std::string display_text;
        if (is_hint) {
            display_text = m_hint;
        } else if (m_password_mode) {
            display_text.reserve(m_text.size() * 3);
            for (size_t i = 0; i < m_text.size(); ++i) {
                display_text += "\xe2\x80\xa2"; // UTF-8 for bullet • (U+2022)
            }
        } else {
            display_text = m_text;
        }

        pango_layout_set_text(m_cached_layout, display_text.c_str(), -1);

        PangoFontDescription* desc = pango_font_description_from_string(font_desc_str.c_str());
        pango_layout_set_font_description(m_cached_layout, desc);
        pango_font_description_free(desc);

        if (avail_text_w > 0 && (!m_multiline || m_word_wrap)) {
            pango_layout_set_width(m_cached_layout, avail_text_w * PANGO_SCALE);
        } else {
            pango_layout_set_width(m_cached_layout, -1);
        }

        if (!m_multiline) {
            pango_layout_set_ellipsize(m_cached_layout, PANGO_ELLIPSIZE_END);
            pango_layout_set_wrap(m_cached_layout, PANGO_WRAP_WORD_CHAR);
        } else {
            pango_layout_set_ellipsize(m_cached_layout, PANGO_ELLIPSIZE_NONE);
            pango_layout_set_wrap(m_cached_layout, PANGO_WRAP_WORD_CHAR);
        }

        pango_layout_get_pixel_size(m_cached_layout, &m_cached_text_w, &m_cached_text_h);

        m_cached_avail_w = avail_text_w;
        m_cached_font_desc = std::move(font_desc_str);
        m_cached_is_hint = is_hint;
        m_cached_multiline = m_multiline;
        m_cached_password = m_password_mode;
        m_cached_word_wrap = m_word_wrap;
        m_layout_dirty = false;
        m_tiles_dirty = true;
    }

    out_text_w = m_cached_text_w;
    out_text_h = m_cached_text_h;
    return m_cached_layout;
}

Size EditText::measure_size() const {
    return measure_size(-1);
}

Size EditText::measure_size(int avail_width) const {
    if (m_multiline) {
        int pad_left = m_padding.left > 0 ? m_padding.left : (m_draw_background ? 14 : 0);
        int pad_right = m_padding.right > 0 ? m_padding.right : (m_draw_background ? 14 : 0);
        int pad_top = m_padding.top > 0 ? m_padding.top : (m_draw_background && m_multiline ? 12 : 0);
        int pad_bottom = m_padding.bottom > 0 ? m_padding.bottom : (m_draw_background && m_multiline ? 12 : 0);
        int char_w = 0;
        int gutter_w = compute_gutter_width(char_w);

        int target_w = -1;
        if (m_word_wrap) {
            if (m_layout_params.width >= 0) {
                target_w = std::max(0, m_layout_params.width - pad_left - pad_right - gutter_w);
            } else if (avail_width >= 0) {
                target_w = std::max(0, avail_width - pad_left - pad_right - gutter_w);
            }
        }

        if (m_text.empty() && m_hint.empty()) {
            return Size(std::max(100, avail_width), std::max(240, 22 + pad_top + pad_bottom));
        }

        int text_w = 0, text_h = 0;
        ensure_layout(nullptr, target_w, text_w, text_h);

        int total_w = text_w + pad_left + pad_right + gutter_w;
        int total_h = text_h + pad_top + pad_bottom;
        return Size(total_w, std::max(240, total_h));
    }
    int pad_v = (m_padding.top + m_padding.bottom > 0) ? (m_padding.top + m_padding.bottom) : 16;
    return Size(m_bounds.width, 22 + pad_v);
}

void EditText::draw(cairo_t* cr, const Rect& bounds) {
    m_bounds = bounds;
    if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;

    auto config = Config::get();

    int draw_x = bounds.x;
    int draw_y = bounds.y;
    int draw_w = bounds.width;
    int draw_h = bounds.height;

    if (draw_w <= 0 || draw_h <= 0) return;

    cairo_save(cr);
    cairo_rectangle(cr, draw_x, draw_y, draw_w, draw_h);
    cairo_clip(cr);

    double radius = static_cast<double>(std::max(0, config->metrics.corner_radius));

    if (m_draw_background) {
        // Background input pill / card
        CardView::draw_rounded_rect(cr, draw_x, draw_y, draw_w, draw_h, radius);
        Color bg_col = m_has_custom_bg_color ? m_bg_color : (m_editable ? config->colors.surface_variant : config->colors.surface_variant.with_alpha(0.35f));
        cairo_set_source_rgba(cr, bg_col.r,
                                  bg_col.g,
                                  bg_col.b,
                                  bg_col.a);
        cairo_fill(cr);

        // Border / outline
        if (!m_editable) {
            CardView::draw_rounded_rect(cr, draw_x + 0.5, draw_y + 0.5, draw_w - 1.0, draw_h - 1.0, radius);
            cairo_set_source_rgba(cr, config->colors.outline.r,
                                      config->colors.outline.g,
                                      config->colors.outline.b,
                                      0.2f);
            cairo_set_line_width(cr, 1.0);
            cairo_stroke(cr);
        } else if (m_focused && should_draw_focus_ring()) {
            CardView::draw_rounded_rect(cr, draw_x + 0.5, draw_y + 0.5, draw_w - 1.0, draw_h - 1.0, radius);
            cairo_set_source_rgba(cr, config->colors.primary.r,
                                      config->colors.primary.g,
                                      config->colors.primary.b,
                                      0.65f);
            cairo_set_line_width(cr, 1.25);
            cairo_stroke(cr);
            if (m_window) m_window->notify_focus_ring_drawn();
        }
    }

    // Text content or placeholder
    bool is_hint = m_text.empty();
    int pango_cursor_index = m_password_mode ? (m_cursor_pos * 3) : m_cursor_pos;

    int pad_left = m_padding.left > 0 ? m_padding.left : (m_draw_background ? 14 : 0);
    int pad_right = m_padding.right > 0 ? m_padding.right : (m_draw_background ? 14 : 0);
    int pad_top = m_padding.top > 0 ? m_padding.top : (m_draw_background && m_multiline ? 12 : 0);
    int pad_bottom = m_padding.bottom > 0 ? m_padding.bottom : (m_draw_background && m_multiline ? 12 : 0);

    int char_w = 0;
    int gutter_w = compute_gutter_width(char_w);
    int avail_text_w = std::max(0, draw_w - pad_left - pad_right - gutter_w);
    int avail_text_h = std::max(0, draw_h - pad_top - pad_bottom);

    int text_w = 0, text_h = 0;
    PangoLayout* layout = ensure_layout(cr, avail_text_w, text_w, text_h);

    double text_draw_x = draw_x + pad_left + gutter_w;
    double text_draw_y = m_multiline ? (draw_y + pad_top) : (draw_y + pad_top + (avail_text_h - text_h) / 2.0);

    // Line-number gutter background & separator
    if (gutter_w > 0) {
        cairo_save(cr);
        Color g_bg = config->colors.surface_variant.with_alpha(0.22f);
        cairo_set_source_rgba(cr, g_bg.r, g_bg.g, g_bg.b, g_bg.a);
        cairo_rectangle(cr, draw_x, draw_y, gutter_w + std::max(0, pad_left - 6), draw_h);
        cairo_fill(cr);

        Color g_div = config->colors.outline.with_alpha(0.22f);
        cairo_set_source_rgba(cr, g_div.r, g_div.g, g_div.b, g_div.a);
        cairo_set_line_width(cr, 1.0);
        double div_x = draw_x + gutter_w + std::max(0, pad_left - 6) - 0.5;
        cairo_move_to(cr, div_x, draw_y);
        cairo_line_to(cr, div_x, draw_y + draw_h);
        cairo_stroke(cr);
        cairo_restore(cr);
    }

    // Selection highlight (drawn behind text)
    if (has_selection() && !is_hint) {
        int sel_s = m_password_mode ? (selection_start() * 3) : selection_start();
        int sel_e = m_password_mode ? (selection_end() * 3) : selection_end();
        Color sel_col = config->colors.primary.with_alpha(0.32f);
        cairo_save(cr);
        cairo_rectangle(cr, text_draw_x - 2, draw_y, std::max(0.0, draw_x + draw_w - text_draw_x + 2), draw_h);
        cairo_clip(cr);
        cairo_set_source_rgba(cr, sel_col.r, sel_col.g, sel_col.b, sel_col.a);

        double clip_x1 = 0.0, clip_y1 = 0.0, clip_x2 = 0.0, clip_y2 = 0.0;
        cairo_clip_extents(cr, &clip_x1, &clip_y1, &clip_x2, &clip_y2);

        PangoLayoutIter* siter = pango_layout_get_iter(layout);
        do {
            PangoRectangle logical_rect;
            pango_layout_iter_get_line_extents(siter, nullptr, &logical_rect);
            double line_top = text_draw_y + static_cast<double>(logical_rect.y) / PANGO_SCALE;
            double line_h = static_cast<double>(logical_rect.height) / PANGO_SCALE;
            if (line_top + line_h < clip_y1) continue;
            if (line_top > clip_y2) break;

            PangoLayoutLine* pline = pango_layout_iter_get_line_readonly(siter);
            int line_start = pline->start_index;
            int line_end = line_start + pline->length;
            if (sel_e <= line_start || sel_s > line_end) continue;

            int* ranges = nullptr;
            int n_ranges = 0;
            int rs = std::max(sel_s, line_start);
            int re = std::min(sel_e, line_end);
            if (rs < re) {
                pango_layout_line_get_x_ranges(pline, rs, re, &ranges, &n_ranges);
                for (int i = 0; i < n_ranges; ++i) {
                    double rx1 = text_draw_x + static_cast<double>(ranges[2 * i]) / PANGO_SCALE;
                    double rx2 = text_draw_x + static_cast<double>(ranges[2 * i + 1]) / PANGO_SCALE;
                    cairo_rectangle(cr, rx1, line_top, std::max(2.0, rx2 - rx1), line_h);
                    cairo_fill(cr);
                }
                if (ranges) g_free(ranges);
            }
            // Show subtle highlight for newline when selection spans past line end
            if (sel_e > line_end) {
                double end_x = text_draw_x + static_cast<double>(logical_rect.x + logical_rect.width) / PANGO_SCALE;
                cairo_rectangle(cr, end_x, line_top, 6.0, line_h);
                cairo_fill(cr);
            }
        } while (pango_layout_iter_next_line(siter));
        pango_layout_iter_free(siter);
        cairo_restore(cr);
    }

    Color text_col;
    if (is_hint) {
        if (m_has_custom_hint_color) {
            text_col = m_hint_color;
        } else {
            text_col = config->colors.on_surface_variant;
            text_col.a = 0.6f;
        }
    } else {
        if (!m_editable) {
            text_col = config->colors.on_surface_variant;
            text_col.a = 0.7f;
        } else if (m_has_custom_text_color) {
            text_col = m_text_color;
        } else {
            text_col = config->colors.on_surface;
        }
    }

    if (m_multiline && !is_hint && m_word_wrap && avail_text_w > 0 && text_h > 0) {
        constexpr int kTileHeight = 512;
        constexpr size_t kMaxCachedTiles = 16;

        auto color_changed = [](const Color& a, const Color& b) {
            return std::abs(a.r - b.r) > 0.001f || std::abs(a.g - b.g) > 0.001f ||
                   std::abs(a.b - b.b) > 0.001f || std::abs(a.a - b.a) > 0.001f;
        };

        if (m_tiles_dirty || m_tile_avail_w != avail_text_w || color_changed(m_tile_color, text_col)) {
            invalidate_tiles();
            m_tile_avail_w = avail_text_w;
            m_tile_color = text_col;
            m_tiles_dirty = false;
        }

        double clip_x1 = 0.0, clip_y1 = 0.0, clip_x2 = 0.0, clip_y2 = 0.0;
        cairo_clip_extents(cr, &clip_x1, &clip_y1, &clip_x2, &clip_y2);

        int vis_top = std::max(0, static_cast<int>(std::floor(clip_y1 - text_draw_y)));
        int vis_bot = std::min(text_h, static_cast<int>(std::ceil(clip_y2 - text_draw_y)));

        if (vis_bot > vis_top) {
            int first_tile = vis_top / kTileHeight;
            int last_tile = (vis_bot - 1) / kTileHeight;

            // Helper: render tile index `t` into the cache (no painting).
            // Returns the cached tile, or nullptr if out of range.
            auto ensure_tile = [&](int t) -> TextTile* {
                if (t < 0 || t * kTileHeight >= text_h) return nullptr;
                for (auto& tile : m_tiles) {
                    if (tile.index == t) {
                        tile.last_used = ++m_tile_lru_counter;
                        return &tile;
                    }
                }
                int tile_y = t * kTileHeight;
                int tile_h = std::min(kTileHeight, text_h - tile_y);
                if (tile_h <= 0) return nullptr;

                cairo_surface_t* surf = cairo_image_surface_create(CAIRO_FORMAT_ARGB32, avail_text_w, tile_h);
                cairo_t* tcr = cairo_create(surf);
                cairo_set_source_rgba(tcr, text_col.r, text_col.g, text_col.b, text_col.a);

                PangoLayoutIter* iter = pango_layout_get_iter(layout);
                do {
                    PangoRectangle logical_rect;
                    pango_layout_iter_get_line_extents(iter, nullptr, &logical_rect);
                    double line_top = static_cast<double>(logical_rect.y) / PANGO_SCALE;
                    double line_bottom = line_top + static_cast<double>(logical_rect.height) / PANGO_SCALE;

                    if (line_bottom < tile_y) continue;
                    if (line_top >= tile_y + tile_h) break;

                    int baseline = pango_layout_iter_get_baseline(iter);
                    double line_x = static_cast<double>(logical_rect.x) / PANGO_SCALE;
                    double line_baseline_y = static_cast<double>(baseline) / PANGO_SCALE - tile_y;
                    cairo_move_to(tcr, line_x, line_baseline_y);
                    pango_cairo_show_layout_line(tcr, pango_layout_iter_get_line_readonly(iter));
                } while (pango_layout_iter_next_line(iter));
                pango_layout_iter_free(iter);
                cairo_destroy(tcr);

                if (m_tiles.size() >= kMaxCachedTiles) {
                    auto oldest = std::min_element(m_tiles.begin(), m_tiles.end(),
                        [](const TextTile& a, const TextTile& b) { return a.last_used < b.last_used; });
                    if (oldest != m_tiles.end()) {
                        if (oldest->surface) cairo_surface_destroy(oldest->surface);
                        m_tiles.erase(oldest);
                    }
                }

                m_tiles.push_back({t, tile_h, surf, ++m_tile_lru_counter});
                return &m_tiles.back();
            };

            // Draw visible tiles.
            for (int t = first_tile; t <= last_tile; ++t) {
                TextTile* found = ensure_tile(t);
                if (found && found->surface) {
                    double dest_y = text_draw_y + static_cast<double>(t * kTileHeight);
                    cairo_save(cr);
                    cairo_set_source_surface(cr, found->surface, text_draw_x, dest_y);
                    cairo_paint(cr);
                    cairo_restore(cr);
                }
            }

            // Look-ahead: pre-warm the tiles just above and below the visible
            // range so the next scroll frame is always a cache-hit blit.
            ensure_tile(first_tile - 1);
            ensure_tile(last_tile + 1);
        }
    } else if (m_multiline) {
        cairo_set_source_rgba(cr, text_col.r, text_col.g, text_col.b, text_col.a);
        double clip_x1 = 0.0, clip_y1 = 0.0, clip_x2 = 0.0, clip_y2 = 0.0;
        cairo_clip_extents(cr, &clip_x1, &clip_y1, &clip_x2, &clip_y2);

        PangoLayoutIter* iter = pango_layout_get_iter(layout);
        do {
            PangoRectangle logical_rect;
            pango_layout_iter_get_line_extents(iter, nullptr, &logical_rect);
            double line_top = text_draw_y + static_cast<double>(logical_rect.y) / PANGO_SCALE;
            double line_bottom = line_top + static_cast<double>(logical_rect.height) / PANGO_SCALE;

            if (line_bottom < clip_y1) continue;
            if (line_top > clip_y2) break;

            int baseline = pango_layout_iter_get_baseline(iter);
            double line_x = text_draw_x + static_cast<double>(logical_rect.x) / PANGO_SCALE;
            double line_baseline_y = text_draw_y + static_cast<double>(baseline) / PANGO_SCALE;
            cairo_move_to(cr, line_x, line_baseline_y);
            pango_cairo_show_layout_line(cr, pango_layout_iter_get_line_readonly(iter));
        } while (pango_layout_iter_next_line(iter));
        pango_layout_iter_free(iter);
    } else {
        cairo_set_source_rgba(cr, text_col.r, text_col.g, text_col.b, text_col.a);
        cairo_move_to(cr, text_draw_x, text_draw_y);
        pango_cairo_show_layout(cr, layout);
    }

    // Draw Line Numbers in Gutter
    if (gutter_w > 0) {
        cairo_save(cr);
        double clip_x1 = 0.0, clip_y1 = 0.0, clip_x2 = 0.0, clip_y2 = 0.0;
        cairo_clip_extents(cr, &clip_x1, &clip_y1, &clip_x2, &clip_y2);

        // Determine cursor's 1-based logical line
        int cursor_line = 1;
        for (int i = 0; i < m_cursor_pos && i < static_cast<int>(m_text.size()); ++i) {
            if (m_text[i] == '\n') ++cursor_line;
        }

        std::string font_family = !m_font_family.empty() ? m_font_family : "Monospace";
        int font_size = m_font_size > 0 ? m_font_size : (config->metrics.font_size > 0 ? config->metrics.font_size : 11);
        std::string num_font_str = font_family + " " + std::to_string(std::max(8, font_size - 1));
        PangoLayout* num_layout = pango_cairo_create_layout(cr);
        PangoFontDescription* ndesc = pango_font_description_from_string(num_font_str.c_str());
        pango_layout_set_font_description(num_layout, ndesc);
        pango_font_description_free(ndesc);

        double gutter_right_x = draw_x + gutter_w + std::max(0, pad_left - 6) - 8.0;
        int logical_line = 0;

        if (is_hint) {
            pango_layout_set_text(num_layout, "1", -1);
            int nw = 0, nh = 0;
            pango_layout_get_pixel_size(num_layout, &nw, &nh);
            Color nc = config->colors.primary;
            cairo_set_source_rgba(cr, nc.r, nc.g, nc.b, 0.9f);
            cairo_move_to(cr, gutter_right_x - nw, text_draw_y + std::max(0.0, (text_h - nh) * 0.5));
            pango_cairo_show_layout(cr, num_layout);
        } else {
            PangoLayoutIter* iter = pango_layout_get_iter(layout);
            do {
                PangoLayoutLine* pline = pango_layout_iter_get_line_readonly(iter);
                bool is_new_logical = (pline->start_index == 0 || m_text[pline->start_index - 1] == '\n');
                if (is_new_logical) {
                    ++logical_line;
                } else {
                    continue;
                }

                PangoRectangle logical_rect;
                pango_layout_iter_get_line_extents(iter, nullptr, &logical_rect);
                double line_top = text_draw_y + static_cast<double>(logical_rect.y) / PANGO_SCALE;
                double line_bottom = line_top + static_cast<double>(logical_rect.height) / PANGO_SCALE;
                if (line_bottom < clip_y1) continue;
                if (line_top > clip_y2) break;

                std::string num_str = std::to_string(logical_line);
                pango_layout_set_text(num_layout, num_str.c_str(), -1);
                int nw = 0, nh = 0;
                pango_layout_get_pixel_size(num_layout, &nw, &nh);

                if (logical_line == cursor_line && m_focused) {
                    Color nc = config->colors.primary;
                    cairo_set_source_rgba(cr, nc.r, nc.g, nc.b, 0.95f);
                } else {
                    Color nc = config->colors.on_surface_variant;
                    cairo_set_source_rgba(cr, nc.r, nc.g, nc.b, 0.55f);
                }
                double ny = line_top + std::max(0.0, (static_cast<double>(logical_rect.height) / PANGO_SCALE - nh) * 0.5);
                cairo_move_to(cr, gutter_right_x - nw, ny);
                pango_cairo_show_layout(cr, num_layout);
            } while (pango_layout_iter_next_line(iter));
            pango_layout_iter_free(iter);
        }
        g_object_unref(num_layout);
        cairo_restore(cr);
    }

    // Draw Cursor
    if (m_editable && m_focused && !is_hint) {
        PangoRectangle strong_pos;
        pango_layout_get_cursor_pos(layout, pango_cursor_index, &strong_pos, nullptr);

        double cur_x = text_draw_x + static_cast<double>(strong_pos.x) / PANGO_SCALE;
        double cur_y = text_draw_y + static_cast<double>(strong_pos.y) / PANGO_SCALE;
        double cur_h = static_cast<double>(strong_pos.height) / PANGO_SCALE;

        cairo_set_source_rgba(cr, config->colors.primary.r,
                                  config->colors.primary.g,
                                  config->colors.primary.b,
                                  1.0f);
        cairo_set_line_width(cr, 2.0);
        cairo_move_to(cr, cur_x, cur_y);
        cairo_line_to(cr, cur_x, cur_y + cur_h);
        cairo_stroke(cr);

        if (m_multiline && m_needs_scroll_to_cursor) {
            m_needs_scroll_to_cursor = false;
            ViewGroup* p = get_parent();
            while (p) {
                if (auto* sv = dynamic_cast<ScrollView*>(p)) {
                    Rect cursor_rect(static_cast<int>(cur_x), static_cast<int>(cur_y), 4, static_cast<int>(cur_h));
                    sv->scroll_to_rect(cursor_rect);
                    break;
                }
                p = p->get_parent();
            }
        }
    } else if (m_editable && m_focused && is_hint) {
        cairo_set_source_rgba(cr, config->colors.primary.r,
                                  config->colors.primary.g,
                                  config->colors.primary.b,
                                  1.0f);
        cairo_set_line_width(cr, 2.0);
        cairo_move_to(cr, text_draw_x, text_draw_y);
        cairo_line_to(cr, text_draw_x, text_draw_y + text_h);
        cairo_stroke(cr);

        if (m_multiline && m_needs_scroll_to_cursor) {
            m_needs_scroll_to_cursor = false;
            ViewGroup* p = get_parent();
            while (p) {
                if (auto* sv = dynamic_cast<ScrollView*>(p)) {
                    Rect cursor_rect(static_cast<int>(text_draw_x), static_cast<int>(text_draw_y), 4, text_h);
                    sv->scroll_to_rect(cursor_rect);
                    break;
                }
                p = p->get_parent();
            }
        }
    }

    cairo_restore(cr);

    if (has_focus() && should_draw_focus_ring() && !m_draw_background) {
        draw_focus_ring(cr, bounds);
    }
}

bool EditText::on_key(const KeyPressEvent& event) {
    if (!m_editable || !m_focused || !event.pressed) return false;

    bool handled = false;
    bool shift = event.has_shift();
    bool ctrl = event.has_ctrl();

    auto finish_move = [&](bool keep_selection) {
        if (!keep_selection) {
            m_selection_anchor = m_cursor_pos;
        }
        handled = true;
    };

    if (ctrl && !event.has_alt()) {
        if (event.keysym == XKB_KEY_a || event.keysym == XKB_KEY_A) {
            select_all();
            m_needs_scroll_to_cursor = true;
            if (m_window) m_window->schedule_redraw();
            return true;
        }
        if (event.keysym == XKB_KEY_c || event.keysym == XKB_KEY_C) {
            copy();
            return true;
        }
        if (event.keysym == XKB_KEY_x || event.keysym == XKB_KEY_X) {
            cut();
            return true;
        }
        if (event.keysym == XKB_KEY_v || event.keysym == XKB_KEY_V) {
            paste();
            return true;
        }
        if (!shift && (event.keysym == XKB_KEY_z || event.keysym == XKB_KEY_Z)) {
            undo();
            return true;
        }
        if ((shift && (event.keysym == XKB_KEY_z || event.keysym == XKB_KEY_Z)) ||
            (event.keysym == XKB_KEY_y || event.keysym == XKB_KEY_Y)) {
            redo();
            return true;
        }
    }

    if (event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
        if (m_multiline) {
            push_undo();
            if (has_selection()) delete_selection();
            m_text.insert(m_cursor_pos, "\n");
            m_cursor_pos++;
            m_selection_anchor = m_cursor_pos;
            m_layout_dirty = true;
            notify_text_changed();
            handled = true;
        } else if (m_on_submit) {
            m_on_submit(m_text);
            handled = true;
        }
    } else if (event.keysym == XKB_KEY_Tab && m_multiline && !ctrl) {
        push_undo();
        if (has_selection()) delete_selection();
        m_text.insert(m_cursor_pos, "    ");
        m_cursor_pos += 4;
        m_selection_anchor = m_cursor_pos;
        m_layout_dirty = true;
        notify_text_changed();
        handled = true;
    } else if (event.keysym == XKB_KEY_Escape) {
        if (has_selection()) {
            clear_selection();
            return true;
        }
        if (!m_multiline) {
            clear_focus();
            return true;
        }
        return false;
    } else if (event.keysym == XKB_KEY_BackSpace) {
        if (has_selection()) {
            push_undo();
            delete_selection();
            notify_text_changed();
            handled = true;
        } else if (!m_text.empty() && m_cursor_pos > 0) {
            push_undo();
            int prev = prev_utf8_pos(m_cursor_pos);
            m_text.erase(prev, m_cursor_pos - prev);
            m_cursor_pos = prev;
            m_selection_anchor = m_cursor_pos;
            m_layout_dirty = true;
            notify_text_changed();
            handled = true;
        } else {
            handled = true;
        }
    } else if (event.keysym == XKB_KEY_Delete) {
        if (has_selection()) {
            push_undo();
            delete_selection();
            notify_text_changed();
            handled = true;
        } else if (m_cursor_pos < static_cast<int>(m_text.size())) {
            push_undo();
            int next = next_utf8_pos(m_cursor_pos);
            m_text.erase(m_cursor_pos, next - m_cursor_pos);
            m_selection_anchor = m_cursor_pos;
            m_layout_dirty = true;
            notify_text_changed();
            handled = true;
        }
    } else if (event.keysym == XKB_KEY_Left) {
        if (!shift && has_selection()) {
            m_cursor_pos = selection_start();
        } else if (m_cursor_pos > 0) {
            m_cursor_pos = prev_utf8_pos(m_cursor_pos);
        }
        finish_move(shift);
    } else if (event.keysym == XKB_KEY_Right) {
        if (!shift && has_selection()) {
            m_cursor_pos = selection_end();
        } else if (m_cursor_pos < static_cast<int>(m_text.size())) {
            m_cursor_pos = next_utf8_pos(m_cursor_pos);
        }
        finish_move(shift);
    } else if (event.keysym == XKB_KEY_Up) {
        if (m_multiline) {
            if (m_cursor_pos > 0) {
                size_t current_line_start = m_text.rfind('\n', m_cursor_pos - 1);
                if (current_line_start == std::string::npos) {
                    m_cursor_pos = 0;
                } else {
                    size_t col = m_cursor_pos - (current_line_start + 1);
                    size_t prev_line_start = (current_line_start > 0) ? m_text.rfind('\n', current_line_start - 1) : std::string::npos;
                    size_t prev_start = (prev_line_start == std::string::npos) ? 0 : (prev_line_start + 1);
                    size_t prev_line_len = current_line_start - prev_start;
                    m_cursor_pos = static_cast<int>(prev_start + std::min(col, prev_line_len));
                }
            } else {
                m_cursor_pos = 0;
            }
            finish_move(shift);
        }
    } else if (event.keysym == XKB_KEY_Down) {
        if (m_multiline) {
            size_t current_line_start = (m_cursor_pos > 0) ? m_text.rfind('\n', m_cursor_pos - 1) : std::string::npos;
            size_t col = (current_line_start == std::string::npos) ? static_cast<size_t>(m_cursor_pos) : (m_cursor_pos - (current_line_start + 1));
            size_t next_line_start = m_text.find('\n', m_cursor_pos);
            if (next_line_start == std::string::npos) {
                m_cursor_pos = static_cast<int>(m_text.size());
            } else {
                next_line_start++;
                size_t next_line_end = m_text.find('\n', next_line_start);
                if (next_line_end == std::string::npos) next_line_end = m_text.size();
                size_t next_line_len = next_line_end - next_line_start;
                m_cursor_pos = static_cast<int>(next_line_start + std::min(col, next_line_len));
            }
            finish_move(shift);
        }
    } else if (event.keysym == XKB_KEY_Home) {
        if (!m_multiline || ctrl) {
            m_cursor_pos = 0;
        } else {
            size_t line_start = (m_cursor_pos > 0) ? m_text.rfind('\n', m_cursor_pos - 1) : std::string::npos;
            m_cursor_pos = (line_start == std::string::npos) ? 0 : static_cast<int>(line_start + 1);
        }
        finish_move(shift);
    } else if (event.keysym == XKB_KEY_End) {
        if (!m_multiline || ctrl) {
            m_cursor_pos = static_cast<int>(m_text.size());
        } else {
            size_t line_end = m_text.find('\n', m_cursor_pos);
            m_cursor_pos = (line_end == std::string::npos) ? static_cast<int>(m_text.size()) : static_cast<int>(line_end);
        }
        finish_move(shift);
    } else if (event.keysym == XKB_KEY_Page_Up && m_multiline) {
        for (int step = 0; step < 15 && m_cursor_pos > 0; ++step) {
            size_t cur_start = m_text.rfind('\n', m_cursor_pos - 1);
            if (cur_start == std::string::npos) { m_cursor_pos = 0; break; }
            size_t prev_start = (cur_start > 0) ? m_text.rfind('\n', cur_start - 1) : std::string::npos;
            m_cursor_pos = (prev_start == std::string::npos) ? 0 : static_cast<int>(prev_start + 1);
        }
        finish_move(shift);
    } else if (event.keysym == XKB_KEY_Page_Down && m_multiline) {
        for (int step = 0; step < 15 && m_cursor_pos < static_cast<int>(m_text.size()); ++step) {
            size_t next_start = m_text.find('\n', m_cursor_pos);
            if (next_start == std::string::npos) { m_cursor_pos = static_cast<int>(m_text.size()); break; }
            m_cursor_pos = static_cast<int>(next_start + 1);
        }
        finish_move(shift);
    } else if (ctrl && (event.keysym == XKB_KEY_u || event.keysym == XKB_KEY_U)) {
        if (!m_text.empty()) {
            push_undo();
            clear();
            notify_text_changed();
        }
        handled = true;
    } else if (ctrl && (event.keysym == XKB_KEY_w || event.keysym == XKB_KEY_W)) {
        if (has_selection()) {
            push_undo();
            delete_selection();
            notify_text_changed();
        } else if (m_cursor_pos > 0) {
            push_undo();
            while (!m_text.empty() && m_cursor_pos > 0 && m_text[m_cursor_pos - 1] == ' ') {
                m_text.erase(m_cursor_pos - 1, 1);
                m_cursor_pos--;
            }
            while (!m_text.empty() && m_cursor_pos > 0 && m_text[m_cursor_pos - 1] != ' ') {
                m_text.erase(m_cursor_pos - 1, 1);
                m_cursor_pos--;
            }
            m_selection_anchor = m_cursor_pos;
            m_layout_dirty = true;
            notify_text_changed();
        }
        handled = true;
    } else if (!event.utf8_text.empty() && static_cast<unsigned char>(event.utf8_text[0]) >= 32 &&
               event.utf8_text[0] != 127 && !ctrl && !event.has_alt()) {
        push_undo();
        if (has_selection()) delete_selection();
        m_text.insert(m_cursor_pos, event.utf8_text);
        m_cursor_pos += static_cast<int>(event.utf8_text.size());
        m_selection_anchor = m_cursor_pos;
        m_layout_dirty = true;
        notify_text_changed();
        handled = true;
    }

    if (handled) {
        m_needs_scroll_to_cursor = true;
        if (m_window) m_window->schedule_redraw();
        return true;
    }

    return false;
}

int EditText::hit_test_cursor(int lx, int ly, const Rect& bounds) const {
    if (m_text.empty()) return 0;
    int pad_left = m_padding.left > 0 ? m_padding.left : (m_draw_background ? 14 : 0);
    int pad_right = m_padding.right > 0 ? m_padding.right : (m_draw_background ? 14 : 0);
    int pad_top = m_padding.top > 0 ? m_padding.top : (m_draw_background && m_multiline ? 12 : 0);
    int char_w = 0;
    int gutter_w = compute_gutter_width(char_w);

    int rel_x = lx - (bounds.x + pad_left + gutter_w);
    int rel_y = ly - (bounds.y + pad_top);
    int avail_text_w = std::max(0, bounds.width - pad_left - pad_right - gutter_w);

    if (rel_x <= 0 && rel_y <= 0) return 0;

    int text_w = 0, text_h = 0;
    PangoLayout* layout = ensure_layout(nullptr, avail_text_w, text_w, text_h);
    int trailing = 0;
    int target_y = m_multiline ? std::max(0, rel_y) * PANGO_SCALE : 0;
    int byte_idx = 0;
    pango_layout_xy_to_index(layout, std::max(0, rel_x) * PANGO_SCALE, target_y, &byte_idx, &trailing);
    int pos = m_password_mode ? ((byte_idx / 3) + trailing) : (byte_idx + trailing);
    return std::clamp(pos, 0, static_cast<int>(m_text.size()));
}

bool EditText::on_mouse_move(int lx, int ly, const Rect& bounds) {
    if (!m_editable || !m_mouse_selecting) return false;
    int pos = hit_test_cursor(lx, ly, bounds);
    if (pos != m_cursor_pos) {
        m_cursor_pos = pos;
        m_needs_scroll_to_cursor = true;
        if (m_window) m_window->schedule_redraw();
    }
    return true;
}

bool EditText::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!m_editable) {
        if (button == MouseButton::Left && pressed && bounds.contains(lx, ly) && m_on_click) {
            m_on_click();
        }
        return false;
    }
    if (button == MouseButton::Left) {
        if (pressed) {
            if (bounds.contains(lx, ly)) {
                if (is_focusable()) {
                    request_focus();
                }
                int pos = hit_test_cursor(lx, ly, bounds);
                m_cursor_pos = pos;
                m_selection_anchor = pos;
                m_mouse_selecting = true;
                m_needs_scroll_to_cursor = true;
                if (m_window) m_window->schedule_redraw();
                return true;
            }
        } else if (m_mouse_selecting) {
            m_mouse_selecting = false;
            return true;
        }
    } else if (button == MouseButton::Right && pressed && bounds.contains(lx, ly)) {
        if (is_focusable()) {
            request_focus();
        }
        if (!has_selection()) {
            int pos = hit_test_cursor(lx, ly, bounds);
            m_cursor_pos = pos;
            m_selection_anchor = pos;
        }
        if (m_on_context_menu) {
            m_on_context_menu(lx, ly);
        }
        if (m_window) m_window->schedule_redraw();
        return true;
    }
    return false;
}

} // namespace miqu
