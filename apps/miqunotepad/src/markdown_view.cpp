#include "markdown_view.hpp"
#include <algorithm>
#include <cctype>
#include <cstdio>
#include <sstream>
#include <vector>

namespace miqu {

namespace {

constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

std::string color_to_hex(const Color& c) {
    auto clamp_byte = [](float v) -> int {
        int iv = static_cast<int>(v * 255.0f + 0.5f);
        return std::clamp(iv, 0, 255);
    };
    char buf[16];
    std::snprintf(buf, sizeof(buf), "#%02x%02x%02x",
                  clamp_byte(c.r), clamp_byte(c.g), clamp_byte(c.b));
    return std::string(buf);
}

std::string trim_right(const std::string& s) {
    size_t end = s.find_last_not_of(" \t\r\n");
    return (end == std::string::npos) ? "" : s.substr(0, end + 1);
}

std::string trim_both(const std::string& s) {
    size_t start = s.find_first_not_of(" \t\r\n");
    if (start == std::string::npos) return "";
    size_t end = s.find_last_not_of(" \t\r\n");
    return s.substr(start, end - start + 1);
}

bool is_horizontal_rule(const std::string& trimmed) {
    if (trimmed.size() < 3) return false;
    char ch = 0;
    int count = 0;
    for (char c : trimmed) {
        if (c == ' ' || c == '\t') continue;
        if (c != '-' && c != '*' && c != '_') return false;
        if (ch == 0) ch = c;
        else if (c != ch) return false;
        count++;
    }
    return count >= 3;
}

int parse_atx_heading(const std::string& trimmed, std::string& out_text) {
    int level = 0;
    while (level < 6 && static_cast<size_t>(level) < trimmed.size() && trimmed[level] == '#') {
        level++;
    }
    if (level == 0 || static_cast<size_t>(level) >= trimmed.size()) return 0;
    if (trimmed[level] != ' ' && trimmed[level] != '\t') return 0;

    std::string rest = trim_both(trimmed.substr(level));
    // Strip optional trailing closing #'s
    while (!rest.empty() && rest.back() == '#') {
        size_t before = rest.size() - 1;
        if (before == 0 || rest[before - 1] == ' ' || rest[before - 1] == '\t') {
            rest.pop_back();
            rest = trim_right(rest);
        } else {
            break;
        }
    }
    out_text = std::move(rest);
    return level;
}

bool parse_fence_start(const std::string& trimmed, char& out_char, int& out_len, std::string& out_lang) {
    if (trimmed.size() < 3) return false;
    char fc = trimmed[0];
    if (fc != '`' && fc != '~') return false;
    size_t i = 0;
    while (i < trimmed.size() && trimmed[i] == fc) i++;
    if (i < 3) return false;
    std::string lang = trim_both(trimmed.substr(i));
    if (fc == '`' && lang.find('`') != std::string::npos) return false;
    out_char = fc;
    out_len = static_cast<int>(i);
    out_lang = std::move(lang);
    return true;
}

bool is_fence_end(const std::string& trimmed, char fence_char, int min_len) {
    size_t i = 0;
    while (i < trimmed.size() && trimmed[i] == fence_char) i++;
    if (static_cast<int>(i) < min_len) return false;
    return trim_both(trimmed.substr(i)).empty();
}

struct ListLineInfo {
    int indent_level = 0;
    std::string marker;
    std::string text;
};

bool parse_list_item(const std::string& line, ListLineInfo& out) {
    size_t spaces = 0;
    while (spaces < line.size() && (line[spaces] == ' ' || line[spaces] == '\t')) {
        spaces++;
    }
    if (spaces >= line.size()) return false;

    int indent = static_cast<int>(spaces / 2);
    size_t pos = spaces;

    // Unordered list: -, *, +
    if ((line[pos] == '-' || line[pos] == '*' || line[pos] == '+') &&
        pos + 1 < line.size() && (line[pos + 1] == ' ' || line[pos + 1] == '\t')) {
        std::string rest = trim_both(line.substr(pos + 2));
        std::string marker = "•";
        if (rest.rfind("[ ] ", 0) == 0 || rest == "[ ]") {
            marker = "☐";
            rest = rest.size() > 4 ? rest.substr(4) : "";
        } else if (rest.rfind("[x] ", 0) == 0 || rest.rfind("[X] ", 0) == 0 ||
                   rest == "[x]" || rest == "[X]") {
            marker = "☑";
            rest = rest.size() > 4 ? rest.substr(4) : "";
        }
        out.indent_level = indent;
        out.marker = marker;
        out.text = std::move(rest);
        return true;
    }

    // Ordered list: 1. or 1)
    size_t num_start = pos;
    while (pos < line.size() && std::isdigit(static_cast<unsigned char>(line[pos]))) {
        pos++;
    }
    if (pos > num_start && pos + 1 < line.size() &&
        (line[pos] == '.' || line[pos] == ')') &&
        (line[pos + 1] == ' ' || line[pos + 1] == '\t')) {
        out.indent_level = indent;
        out.marker = line.substr(num_start, pos - num_start) + ".";
        out.text = trim_both(line.substr(pos + 2));
        return true;
    }

    return false;
}

bool is_block_boundary(const std::string& line) {
    std::string trimmed = trim_both(line);
    if (trimmed.empty()) return true;
    if (is_horizontal_rule(trimmed)) return true;
    std::string dummy;
    if (parse_atx_heading(trimmed, dummy) > 0) return true;
    char fc;
    int fl;
    if (parse_fence_start(trimmed, fc, fl, dummy)) return true;
    if (trimmed[0] == '>') return true;
    ListLineInfo li;
    if (parse_list_item(line, li)) return true;
    return false;
}

// Convert inline Markdown syntax to safe Pango markup.
std::string inline_to_pango(const std::string& text, const std::string& link_hex, const std::string& code_hex) {
    std::string out;
    out.reserve(text.size() + 32);
    const size_t n = text.size();
    size_t i = 0;

    auto append_escaped_char = [&](char c) {
        switch (c) {
            case '&': out += "&amp;"; break;
            case '<': out += "&lt;"; break;
            case '>': out += "&gt;"; break;
            case '"': out += "&quot;"; break;
            case '\'': out += "&apos;"; break;
            default: out += c; break;
        }
    };

    while (i < n) {
        // Backslash escape
        if (text[i] == '\\' && i + 1 < n) {
            append_escaped_char(text[i + 1]);
            i += 2;
            continue;
        }

        // Inline code: `...`
        if (text[i] == '`') {
            size_t tick_end = i;
            while (tick_end < n && text[tick_end] == '`') tick_end++;
            size_t tick_len = tick_end - i;
            std::string delim(tick_len, '`');
            size_t close = text.find(delim, tick_end);
            if (close != std::string::npos) {
                std::string code = text.substr(tick_end, close - tick_end);
                out += "<tt><span foreground=\"" + code_hex + "\">" + TextView::escape_markup(code) + "</span></tt>";
                i = close + tick_len;
                continue;
            }
        }

        // Link: [label](url) or Image: ![alt](url)
        if ((text[i] == '[' || (text[i] == '!' && i + 1 < n && text[i + 1] == '['))) {
            bool is_image = (text[i] == '!');
            size_t lb = is_image ? i + 1 : i;
            size_t rb = text.find(']', lb + 1);
            if (rb != std::string::npos && rb + 1 < n && text[rb + 1] == '(') {
                size_t rp = text.find(')', rb + 2);
                if (rp != std::string::npos) {
                    std::string label = text.substr(lb + 1, rb - (lb + 1));
                    if (is_image && label.empty()) label = "image";
                    out += "<span foreground=\"" + link_hex + "\" underline=\"single\">" +
                           inline_to_pango(label, link_hex, code_hex) + "</span>";
                    i = rp + 1;
                    continue;
                }
            }
        }

        // Bold + Italic: ***...*** or ___...___
        if ((i + 2 < n) &&
            ((text[i] == '*' && text[i + 1] == '*' && text[i + 2] == '*') ||
             (text[i] == '_' && text[i + 1] == '_' && text[i + 2] == '_'))) {
            std::string delim = text.substr(i, 3);
            size_t close = text.find(delim, i + 3);
            if (close != std::string::npos && close > i + 3) {
                out += "<b><i>" + inline_to_pango(text.substr(i + 3, close - (i + 3)), link_hex, code_hex) + "</i></b>";
                i = close + 3;
                continue;
            }
        }

        // Bold: **...** or __...__
        if ((i + 1 < n) &&
            ((text[i] == '*' && text[i + 1] == '*') ||
             (text[i] == '_' && text[i + 1] == '_'))) {
            std::string delim = text.substr(i, 2);
            size_t close = text.find(delim, i + 2);
            if (close != std::string::npos && close > i + 2) {
                out += "<b>" + inline_to_pango(text.substr(i + 2, close - (i + 2)), link_hex, code_hex) + "</b>";
                i = close + 2;
                continue;
            }
        }

        // Strikethrough: ~~...~~
        if (i + 1 < n && text[i] == '~' && text[i + 1] == '~') {
            size_t close = text.find("~~", i + 2);
            if (close != std::string::npos && close > i + 2) {
                out += "<s>" + inline_to_pango(text.substr(i + 2, close - (i + 2)), link_hex, code_hex) + "</s>";
                i = close + 2;
                continue;
            }
        }

        // Italic: *...* or _..._ (avoid splitting snake_case_identifiers on '_')
        if (text[i] == '*' || text[i] == '_') {
            char marker = text[i];
            bool valid_open = true;
            if (marker == '_' && i > 0 && std::isalnum(static_cast<unsigned char>(text[i - 1]))) {
                valid_open = false;
            }
            if (valid_open && i + 1 < n && text[i + 1] != ' ') {
                size_t close = i + 1;
                while (close < n) {
                    if (text[close] == '\\' && close + 1 < n) {
                        close += 2;
                        continue;
                    }
                    if (text[close] == marker) {
                        bool valid_close = (close > i + 1 && text[close - 1] != ' ');
                        if (marker == '_' && close + 1 < n &&
                            std::isalnum(static_cast<unsigned char>(text[close + 1]))) {
                            valid_close = false;
                        }
                        if (valid_close) break;
                    }
                    close++;
                }
                if (close < n && text[close] == marker) {
                    out += "<i>" + inline_to_pango(text.substr(i + 1, close - (i + 1)), link_hex, code_hex) + "</i>";
                    i = close + 1;
                    continue;
                }
            }
        }

        append_escaped_char(text[i]);
        i++;
    }

    return out;
}

} // namespace

MarkdownView::MarkdownView() {
    set_orientation(Orientation::Vertical);
    set_padding(28, 20, 28, 28);
    set_divider_spacing(10);
    set_background_color(Color::transparent());
}

void MarkdownView::set_markdown(const std::string& markdown) {
    m_markdown = markdown;
    rebuild_views();
}

void MarkdownView::refresh_theme() {
    rebuild_views();
}

void MarkdownView::rebuild_views() {
    clear_views();

    auto config = Config::get();
    Color text_col = config ? config->colors.on_background : Color(1.0f, 1.0f, 1.0f, 1.0f);
    Color muted_col = config ? config->colors.on_surface_variant : Color(0.65f, 0.65f, 0.70f, 1.0f);
    Color primary_col = config ? config->colors.primary : Color(0.45f, 0.72f, 1.0f, 1.0f);
    Color code_bg = config ? config->colors.surface_variant.with_alpha(0.45f) : Color(0.16f, 0.16f, 0.20f, 1.0f);
    Color quote_bg = config ? config->colors.surface_variant.with_alpha(0.25f) : Color(0.14f, 0.14f, 0.18f, 1.0f);
    Color outline_col = config ? config->colors.outline.with_alpha(0.30f) : Color(0.5f, 0.5f, 0.5f, 0.30f);
    int base_font = config ? std::max(11, config->metrics.font_size + 1) : 13;

    std::string link_hex = color_to_hex(primary_col);
    std::string code_hex = color_to_hex(primary_col.with_alpha(1.0f));

    if (m_markdown.empty()) {
        auto empty_lbl = TextViewBuilder::create("Nothing to preview yet.")
            ->textColor(muted_col)
            ->textSize(base_font)
            ->build();
        empty_lbl->set_italic(true);
        add_view(empty_lbl, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        if (m_window) m_window->schedule_redraw();
        return;
    }

    // Split into lines (preserving empty lines)
    std::vector<std::string> lines;
    {
        std::istringstream iss(m_markdown);
        std::string line;
        while (std::getline(iss, line)) {
            if (!line.empty() && line.back() == '\r') {
                line.pop_back();
            }
            lines.push_back(std::move(line));
        }
    }

    size_t idx = 0;
    while (idx < lines.size()) {
        const std::string& raw_line = lines[idx];
        std::string trimmed = trim_both(raw_line);

        if (trimmed.empty()) {
            idx++;
            continue;
        }

        // 1. Fenced code block
        char fence_char = 0;
        int fence_len = 0;
        std::string fence_lang;
        if (parse_fence_start(trimmed, fence_char, fence_len, fence_lang)) {
            idx++;
            std::string code_body;
            while (idx < lines.size()) {
                std::string t = trim_both(lines[idx]);
                if (is_fence_end(t, fence_char, fence_len)) {
                    idx++;
                    break;
                }
                if (!code_body.empty()) code_body += '\n';
                code_body += lines[idx];
                idx++;
            }

            auto card = CardViewBuilder::create()
                ->backgroundColor(code_bg)
                ->cornerRadius(10)
                ->elevation(0)
                ->build();
            card->set_stroke(1, outline_col);
            card->set_padding(14, 10, 14, 12);

            auto code_col = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(6)
                ->backgroundColor(Color::transparent())
                ->build();

            if (!fence_lang.empty()) {
                auto lang_lbl = TextViewBuilder::create(fence_lang)
                    ->caption(true)
                    ->bold(true)
                    ->textColor(muted_col)
                    ->build();
                code_col->add_view(lang_lbl, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            }

            auto code_tv = TextViewBuilder::create(code_body.empty() ? " " : code_body)
                ->fontFamily("Monospace")
                ->textSize(std::max(10, base_font - 2))
                ->textColor(text_col)
                ->multiline(true)
                ->wrap(true)
                ->wrapMode(WrapMode::WordChar)
                ->lineSpacing(1.25f)
                ->build();
            code_col->add_view(code_tv, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            card->add_view(code_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            add_view(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            continue;
        }

        // 2. Horizontal rule
        if (is_horizontal_rule(trimmed)) {
            auto div = DividerViewBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->thickness(1)
                ->color(outline_col)
                ->build();
            div->set_margin(0, 6, 0, 6);
            add_view(div, LayoutParams(MATCH_PARENT, 1));
            idx++;
            continue;
        }

        // 3. ATX Heading
        std::string heading_text;
        int h_level = parse_atx_heading(trimmed, heading_text);
        if (h_level > 0) {
            int h_size = base_font;
            switch (h_level) {
                case 1: h_size = base_font + 10; break;
                case 2: h_size = base_font + 6; break;
                case 3: h_size = base_font + 3; break;
                case 4: h_size = base_font + 1; break;
                default: h_size = base_font; break;
            }
            auto h_tv = TextViewBuilder::create()
                ->markup(inline_to_pango(heading_text, link_hex, code_hex))
                ->bold(true)
                ->textSize(h_size)
                ->textColor(h_level >= 5 ? muted_col : text_col)
                ->multiline(true)
                ->wrap(true)
                ->wrapMode(WrapMode::WordChar)
                ->lineSpacing(1.2f)
                ->build();
            if (h_level <= 2) {
                h_tv->set_margin(0, 6, 0, 0);
            }
            add_view(h_tv, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

            if (h_level == 1) {
                auto h1_div = DividerViewBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->thickness(1)
                    ->color(outline_col)
                    ->build();
                h1_div->set_margin(0, 0, 0, 4);
                add_view(h1_div, LayoutParams(MATCH_PARENT, 1));
            }
            idx++;
            continue;
        }

        // 4. Blockquote
        if (trimmed[0] == '>') {
            std::string quote_text;
            while (idx < lines.size()) {
                std::string qt = trim_both(lines[idx]);
                if (qt.empty() || qt[0] != '>') break;
                std::string piece = qt.substr(1);
                if (!piece.empty() && piece[0] == ' ') piece = piece.substr(1);
                if (!quote_text.empty()) quote_text += '\n';
                quote_text += piece;
                idx++;
            }

            auto quote_box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->backgroundColor(quote_bg)
                ->cornerRadius(6)
                ->padding(10, 8, 12, 8)
                ->spacing(10)
                ->build();

            auto bar = DividerViewBuilder::create()
                ->orientation(Orientation::Vertical)
                ->thickness(3)
                ->color(primary_col.with_alpha(0.8f))
                ->build();
            quote_box->add_view(bar, LayoutParams(3, MATCH_PARENT));

            auto q_tv = TextViewBuilder::create()
                ->markup(inline_to_pango(quote_text, link_hex, code_hex))
                ->textSize(base_font)
                ->textColor(muted_col)
                ->multiline(true)
                ->wrap(true)
                ->wrapMode(WrapMode::WordChar)
                ->lineSpacing(1.35f)
                ->build();
            quote_box->add_view(q_tv, LayoutParams(0, WRAP_CONTENT, 1.0f));
            add_view(quote_box, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            continue;
        }

        // 5. List items
        ListLineInfo li;
        if (parse_list_item(raw_line, li)) {
            auto list_col = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(4)
                ->backgroundColor(Color::transparent())
                ->build();

            while (idx < lines.size() && parse_list_item(lines[idx], li)) {
                auto row = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->spacing(8)
                    ->padding(li.indent_level * 18 + 6, 1, 0, 1)
                    ->backgroundColor(Color::transparent())
                    ->build();

                auto bullet_tv = TextViewBuilder::create(li.marker)
                    ->bold(true)
                    ->textSize(base_font)
                    ->textColor(primary_col)
                    ->build();
                row->add_view(bullet_tv, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

                auto item_tv = TextViewBuilder::create()
                    ->markup(inline_to_pango(li.text, link_hex, code_hex))
                    ->textSize(base_font)
                    ->textColor(text_col)
                    ->multiline(true)
                    ->wrap(true)
                    ->wrapMode(WrapMode::WordChar)
                    ->lineSpacing(1.3f)
                    ->build();
                row->add_view(item_tv, LayoutParams(0, WRAP_CONTENT, 1.0f));

                list_col->add_view(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                idx++;
            }

            add_view(list_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            continue;
        }

        // 6. Paragraph
        std::string para;
        while (idx < lines.size()) {
            if (idx > 0 && !para.empty() && is_block_boundary(lines[idx])) {
                break;
            }
            std::string cur = trim_both(lines[idx]);
            if (cur.empty()) break;
            if (!para.empty()) para += ' ';
            para += cur;
            idx++;
        }

        auto p_tv = TextViewBuilder::create()
            ->markup(inline_to_pango(para, link_hex, code_hex))
            ->textSize(base_font)
            ->textColor(text_col)
            ->multiline(true)
            ->wrap(true)
            ->wrapMode(WrapMode::WordChar)
            ->lineSpacing(1.38f)
            ->build();
        add_view(p_tv, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
    }

    if (m_window) m_window->schedule_redraw();
}

} // namespace miqu
