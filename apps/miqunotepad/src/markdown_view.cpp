#include "markdown_view.hpp"
#include <md4c.h>

#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <string>
#include <unordered_map>
#include <vector>

namespace fs = std::filesystem;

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

std::string trim_both(const std::string& s) {
    size_t start = s.find_first_not_of(" \t\r\n");
    if (start == std::string::npos) return "";
    size_t end = s.find_last_not_of(" \t\r\n");
    return s.substr(start, end - start + 1);
}

std::string to_lower_ascii(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return s;
}

void append_utf8(std::string& out, uint32_t cp) {
    if (cp == 0 || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) {
        out += "\xEF\xBF\xBD";
        return;
    }
    if (cp <= 0x7F) {
        out.push_back(static_cast<char>(cp));
    } else if (cp <= 0x7FF) {
        out.push_back(static_cast<char>(0xC0 | ((cp >> 6) & 0x1F)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else if (cp <= 0xFFFF) {
        out.push_back(static_cast<char>(0xE0 | ((cp >> 12) & 0x0F)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else {
        out.push_back(static_cast<char>(0xF0 | ((cp >> 18) & 0x07)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
}

std::string decode_html_entity(const std::string& entity) {
    if (entity.size() >= 4 && entity.front() == '&' && entity.back() == ';') {
        if (entity[1] == '#') {
            uint32_t cp = 0;
            bool ok = false;
            if (entity.size() >= 5 && (entity[2] == 'x' || entity[2] == 'X')) {
                char* endp = nullptr;
                unsigned long val = std::strtoul(entity.c_str() + 3, &endp, 16);
                ok = (endp && *endp == ';');
                cp = static_cast<uint32_t>(val);
            } else {
                char* endp = nullptr;
                unsigned long val = std::strtoul(entity.c_str() + 2, &endp, 10);
                ok = (endp && *endp == ';');
                cp = static_cast<uint32_t>(val);
            }
            if (ok) {
                std::string res;
                append_utf8(res, cp);
                return res;
            }
        }

        static const std::unordered_map<std::string, std::string> named = {
            {"&amp;", "&"},
            {"&lt;", "<"},
            {"&gt;", ">"},
            {"&quot;", "\""},
            {"&apos;", "'"},
            {"&nbsp;", "\xC2\xA0"},
            {"&ndash;", "\xE2\x80\x93"},
            {"&mdash;", "\xE2\x80\x94"},
            {"&hellip;", "\xE2\x80\xA6"},
            {"&copy;", "\xC2\xA9"},
            {"&reg;", "\xC2\xAE"},
            {"&trade;", "\xE2\x84\xA2"},
            {"&bull;", "\xE2\x80\xA2"},
            {"&lsquo;", "\xE2\x80\x98"},
            {"&rsquo;", "\xE2\x80\x99"},
            {"&ldquo;", "\xE2\x80\x9C"},
            {"&rdquo;", "\xE2\x80\x9D"},
            {"&larr;", "\xE2\x86\x90"},
            {"&uarr;", "\xE2\x86\x91"},
            {"&rarr;", "\xE2\x86\x92"},
            {"&darr;", "\xE2\x86\x93"},
            {"&times;", "\xC3\x97"},
            {"&divide;", "\xC3\xB7"},
            {"&plusmn;", "\xC2\xB1"},
            {"&check;", "\xE2\x9C\x93"},
            {"&cross;", "\xE2\x9C\x97"},
            {"&deg;", "\xC2\xB0"},
            {"&sect;", "\xC2\xA7"},
            {"&para;", "\xC2\xB6"},
            {"&middot;", "\xC2\xB7"},
            {"&laquo;", "\xC2\xAB"},
            {"&raquo;", "\xC2\xBB"},
            {"&prime;", "\xE2\x80\xB2"},
            {"&Prime;", "\xE2\x80\xB3"},
            {"&le;", "\xE2\x89\xA4"},
            {"&ge;", "\xE2\x89\xA5"},
            {"&ne;", "\xE2\x89\xA0"},
            {"&asymp;", "\xE2\x89\x88"},
            {"&approx;", "\xE2\x89\x88"},
            {"&infin;", "\xE2\x88\x9E"},
            {"&sum;", "\xE2\x88\x91"},
            {"&prod;", "\xE2\x88\x8F"},
            {"&radic;", "\xE2\x88\x9A"},
            {"&alpha;", "\xCE\xB1"},
            {"&beta;", "\xCE\xB2"},
            {"&gamma;", "\xCE\xB3"},
            {"&delta;", "\xCE\xB4"},
            {"&pi;", "\xCF\x80"},
            {"&sigma;", "\xCF\x83"},
            {"&omega;", "\xCF\x89"},
            {"&Delta;", "\xCE\x94"},
            {"&Omega;", "\xCE\xA9"},
            {"&euro;", "\xE2\x82\xAC"},
            {"&pound;", "\xC2\xA3"},
            {"&yen;", "\xC2\xA5"},
            {"&cent;", "\xC2\xA2"},
        };
        auto it = named.find(entity);
        if (it != named.end()) {
            return it->second;
        }
    }
    return entity;
}

std::string extract_md_attribute(const MD_ATTRIBUTE& attr) {
    if (!attr.text || attr.size == 0) return "";
    if (!attr.substr_types || !attr.substr_offsets) {
        return std::string(attr.text, attr.size);
    }
    std::string out;
    for (unsigned i = 0; attr.substr_offsets[i] < attr.size; ++i) {
        MD_OFFSET start = attr.substr_offsets[i];
        MD_OFFSET end = attr.substr_offsets[i + 1];
        std::string chunk(attr.text + start, end - start);
        if (attr.substr_types[i] == MD_TEXT_ENTITY) {
            out += decode_html_entity(chunk);
        } else if (attr.substr_types[i] == MD_TEXT_NULLCHAR) {
            out += "\xEF\xBF\xBD";
        } else {
            out += chunk;
        }
    }
    return out;
}

std::string make_heading_slug(const std::string& plain) {
    std::string slug;
    bool prev_dash = false;
    for (unsigned char uc : plain) {
        if (std::isalnum(uc)) {
            slug.push_back(static_cast<char>(std::tolower(uc)));
            prev_dash = false;
        } else if (uc == ' ' || uc == '-' || uc == '_') {
            if (!slug.empty() && !prev_dash) {
                slug.push_back('-');
                prev_dash = true;
            }
        }
    }
    while (!slug.empty() && slug.back() == '-') {
        slug.pop_back();
    }
    return slug;
}

struct ThemePalette {
    Color text_col;
    Color muted_col;
    Color primary_col;
    Color primary_container_col;
    Color on_primary_container_col;
    Color code_bg;
    Color quote_bg;
    Color table_head_bg;
    Color table_alt_bg;
    Color outline_col;
    int base_font = 0;
    int h1_font = 0;
    int h2_font = 0;
    int h3_font = 0;
    int caption_font = 0;
    int border_width = 1;
    std::string link_hex;
    std::string code_hex;
    std::string highlight_bg_hex;
    std::string highlight_fg_hex;
};

struct LinkRef {
    std::string label;
    std::string href;
};

struct InlineTarget {
    std::string markup;
    std::string plain;
    std::string first_href;
    std::vector<LinkRef> links;
    bool capturing_link = false;
    std::string current_link_href;
    std::string current_link_label;
    std::vector<std::string> image_srcs;
    int span_depth = 0;
    int img_depth = 0;
};

struct ListState {
    bool is_ordered = false;
    unsigned next_index = 1;
    char delimiter = '.';
    char bullet = '-';
    bool is_tight = false;
    std::shared_ptr<LinearLayout> list_col;
};

struct TableCell {
    std::string markup;
    MD_ALIGN align = MD_ALIGN_DEFAULT;
    std::string first_href;
};

struct TableRow {
    bool is_header = false;
    std::vector<TableCell> cells;
};

struct TableState {
    unsigned col_count = 0;
    bool in_head = false;
    std::vector<TableRow> rows;
    TableRow current_row;
    MD_ALIGN current_align = MD_ALIGN_DEFAULT;
};

struct RenderContext {
    MarkdownView* owner = nullptr;
    ThemePalette theme;
    std::string base_dir;
    std::function<void(const std::string&)> on_link_click;
    std::function<void(const std::string&)> on_status;
    std::unordered_map<std::string, std::shared_ptr<View>>* anchors = nullptr;

    std::vector<std::shared_ptr<LinearLayout>> containers;
    std::vector<ListState> lists;

    bool in_heading = false;
    unsigned heading_level = 1;

    bool in_paragraph = false;
    bool in_code_block = false;
    std::string code_lang;
    std::string code_buffer;

    bool in_html_block = false;
    std::string html_buffer;

    bool in_table = false;
    bool in_table_cell = false;
    TableState table;

    bool in_footnote_def = false;
    std::string footnote_label;
    bool footnote_section_started = false;

    InlineTarget inline_buf;

    std::shared_ptr<LinearLayout> current_container() const {
        return containers.empty() ? nullptr : containers.back();
    }

    void reset_inline() {
        inline_buf = InlineTarget{};
    }

    void flush_inline_to_container(const Color& color) {
        auto c = current_container();
        if (c) {
            std::string trimmed = trim_both(inline_buf.markup);
            if (!trimmed.empty()) {
                auto tv = make_rich_text(
                    inline_buf.markup,
                    color,
                    theme.base_font,
                    1.38f,
                    inline_buf.first_href);
                c->add_view(tv, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            }
            if (inline_buf.links.size() > 1 && on_link_click) {
                auto links_row = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->spacing(6)
                    ->backgroundColor(Color::transparent())
                    ->build();
                size_t shown = std::min<size_t>(inline_buf.links.size(), 5);
                for (size_t i = 0; i < shown; ++i) {
                    const auto& lk = inline_buf.links[i];
                    std::string chip_lbl = trim_both(lk.label);
                    if (chip_lbl.empty()) chip_lbl = lk.href;
                    if (chip_lbl.size() > 26) chip_lbl = chip_lbl.substr(0, 23) + "...";
                    std::string href = lk.href;
                    auto cb = on_link_click;
                    auto chip = ButtonBuilder::create()
                        ->text(chip_lbl + " \xE2\x86\x97")
                        ->textSize(std::max(10, theme.base_font - 3))
                        ->cornerRadius(6)
                        ->padding(8, 2, 8, 2)
                        ->backgroundColor(theme.primary_col.with_alpha(0.14f))
                        ->textColor(theme.primary_col)
                        ->tooltip(href)
                        ->onClick([cb, href]() { cb(href); })
                        ->build();
                    links_row->add_view(chip, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
                }
                c->add_view(links_row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            }
            attach_images(c, inline_buf.image_srcs);
        }
        reset_inline();
    }

    std::shared_ptr<TextView> make_rich_text(const std::string& markup,
                                             const Color& color,
                                             int font_size,
                                             float line_spacing = 1.38f,
                                             const std::string& href = "") {
        auto tv = TextViewBuilder::create()
            ->markup(markup)
            ->textSize(font_size)
            ->textColor(color)
            ->multiline(true)
            ->wrap(true)
            ->wrapMode(WrapMode::WordChar)
            ->lineSpacing(line_spacing)
            ->build();

        if (!href.empty()) {
            tv->set_tooltip(href);
            auto cb = on_link_click;
            if (cb) {
                tv->set_on_click_listener([cb, href]() {
                    cb(href);
                });
            }
        }
        return tv;
    }

    void attach_images(const std::shared_ptr<LinearLayout>& parent,
                       const std::vector<std::string>& srcs) {
        if (!parent || srcs.empty()) return;
        for (const auto& src : srcs) {
            if (src.empty()) continue;
            fs::path p(src);
            if (p.is_relative() && !base_dir.empty()) {
                p = fs::path(base_dir) / p;
            }
            std::error_code ec;
            if (fs::exists(p, ec) && fs::is_regular_file(p, ec)) {
                auto img = ImageViewBuilder::create(p.string())
                    ->fitMode(FitMode::Contain)
                    ->cornerRadius(6)
                    ->build();
                parent->add_view(img, LayoutParams(MATCH_PARENT, 300));
            }
        }
    }

    int on_enter_block(MD_BLOCKTYPE type, void* detail) {
        if (!in_heading && !in_table_cell && !in_code_block && !in_html_block) {
            switch (type) {
                case MD_BLOCK_QUOTE:
                case MD_BLOCK_ADMONITION:
                case MD_BLOCK_UL:
                case MD_BLOCK_OL:
                case MD_BLOCK_HR:
                case MD_BLOCK_H:
                case MD_BLOCK_P:
                case MD_BLOCK_CODE:
                case MD_BLOCK_HTML:
                case MD_BLOCK_TABLE:
                case MD_BLOCK_FOOTNOTE_DEF:
                    flush_inline_to_container(theme.text_col);
                    break;
                default:
                    break;
            }
        }

        switch (type) {
            case MD_BLOCK_DOC:
                break;

            case MD_BLOCK_QUOTE: {
                auto quote_box = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->backgroundColor(theme.quote_bg)
                    ->cornerRadius(6)
                    ->padding(10, 8, 12, 8)
                    ->spacing(10)
                    ->build();

                auto bar = DividerViewBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->thickness(3)
                    ->color(theme.primary_col.with_alpha(0.8f))
                    ->build();
                quote_box->add_view(bar, LayoutParams(3, MATCH_PARENT));

                auto quote_inner = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->spacing(6)
                    ->backgroundColor(Color::transparent())
                    ->build();
                quote_box->add_view(quote_inner, LayoutParams(0, WRAP_CONTENT, 1.0f));

                if (auto c = current_container()) {
                    c->add_view(quote_box, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                }
                containers.push_back(quote_inner);
                break;
            }

            case MD_BLOCK_ADMONITION: {
                auto* ad = static_cast<MD_BLOCK_ADMONITION_DETAIL*>(detail);
                std::string kind = ad ? to_lower_ascii(extract_md_attribute(ad->type)) : "note";
                Color accent = theme.primary_col;
                Color box_bg = theme.quote_bg;
                std::string label = "NOTE";
                if (kind == "tip") {
                    label = "TIP";
                    box_bg = theme.primary_container_col.with_alpha(0.35f);
                } else if (kind == "important") {
                    label = "IMPORTANT";
                    box_bg = theme.primary_container_col.with_alpha(0.50f);
                } else if (kind == "warning") {
                    label = "WARNING";
                    accent = theme.on_primary_container_col;
                    box_bg = theme.primary_container_col.with_alpha(0.45f);
                } else if (kind == "caution") {
                    label = "CAUTION";
                    accent = theme.on_primary_container_col;
                    box_bg = theme.primary_container_col.with_alpha(0.60f);
                }

                auto box = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->backgroundColor(box_bg)
                    ->cornerRadius(6)
                    ->padding(10, 8, 12, 8)
                    ->spacing(10)
                    ->build();

                auto bar = DividerViewBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->thickness(3)
                    ->color(accent)
                    ->build();
                box->add_view(bar, LayoutParams(3, MATCH_PARENT));

                auto inner = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->spacing(6)
                    ->backgroundColor(Color::transparent())
                    ->build();

                auto title_lbl = TextViewBuilder::create(label)
                    ->bold(true)
                    ->textSize(std::max(10, theme.base_font - 1))
                    ->textColor(accent)
                    ->build();
                inner->add_view(title_lbl, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

                box->add_view(inner, LayoutParams(0, WRAP_CONTENT, 1.0f));
                if (auto c = current_container()) {
                    c->add_view(box, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                }
                containers.push_back(inner);
                break;
            }

            case MD_BLOCK_UL: {
                auto* ul = static_cast<MD_BLOCK_UL_DETAIL*>(detail);
                ListState ls;
                ls.is_ordered = false;
                ls.is_tight = ul ? (ul->is_tight != 0) : false;
                ls.bullet = ul ? ul->mark : '-';
                ls.list_col = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->spacing(ls.is_tight ? 3 : 6)
                    ->backgroundColor(Color::transparent())
                    ->build();
                if (auto c = current_container()) {
                    c->add_view(ls.list_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                }
                lists.push_back(std::move(ls));
                break;
            }

            case MD_BLOCK_OL: {
                auto* ol = static_cast<MD_BLOCK_OL_DETAIL*>(detail);
                ListState ls;
                ls.is_ordered = true;
                ls.next_index = ol ? ol->start : 1;
                ls.delimiter = ol ? ol->mark_delimiter : '.';
                ls.is_tight = ol ? (ol->is_tight != 0) : false;
                ls.list_col = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->spacing(ls.is_tight ? 3 : 6)
                    ->backgroundColor(Color::transparent())
                    ->build();
                if (auto c = current_container()) {
                    c->add_view(ls.list_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                }
                lists.push_back(std::move(ls));
                break;
            }

            case MD_BLOCK_LI: {
                auto* li = static_cast<MD_BLOCK_LI_DETAIL*>(detail);
                std::string marker = "\xE2\x80\xA2";
                Color marker_col = theme.primary_col;

                if (li && li->is_task) {
                    bool checked = (li->task_mark == 'x' || li->task_mark == 'X');
                    marker = checked ? "\xE2\x98\x91" : "\xE2\x98\x90";
                    marker_col = checked ? theme.primary_col : theme.muted_col;
                } else if (!lists.empty()) {
                    auto& top = lists.back();
                    if (top.is_ordered) {
                        marker = std::to_string(top.next_index++) + std::string(1, top.delimiter);
                    } else {
                        size_t depth = lists.size();
                        if (depth == 1) marker = "\xE2\x80\xA2";
                        else if (depth == 2) marker = "\xE2\x97\xA6";
                        else marker = "\xE2\x96\xAA";
                    }
                }

                auto row = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->spacing(8)
                    ->padding(lists.size() > 1 ? 12 : 4, 1, 0, 1)
                    ->backgroundColor(Color::transparent())
                    ->build();

                auto bullet_tv = TextViewBuilder::create(marker)
                    ->bold(true)
                    ->textSize(theme.base_font)
                    ->textColor(marker_col)
                    ->build();
                row->add_view(bullet_tv, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

                auto li_inner = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->spacing(4)
                    ->backgroundColor(Color::transparent())
                    ->build();
                row->add_view(li_inner, LayoutParams(0, WRAP_CONTENT, 1.0f));

                if (!lists.empty() && lists.back().list_col) {
                    lists.back().list_col->add_view(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                } else if (auto c = current_container()) {
                    c->add_view(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                }
                containers.push_back(li_inner);
                break;
            }

            case MD_BLOCK_HR: {
                auto div = DividerViewBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->thickness(1)
                    ->color(theme.outline_col)
                    ->build();
                div->set_margin(0, 6, 0, 6);
                if (auto c = current_container()) {
                    c->add_view(div, LayoutParams(MATCH_PARENT, 1));
                }
                break;
            }

            case MD_BLOCK_H: {
                auto* hd = static_cast<MD_BLOCK_H_DETAIL*>(detail);
                in_heading = true;
                heading_level = hd ? hd->level : 1;
                reset_inline();
                break;
            }

            case MD_BLOCK_P: {
                in_paragraph = true;
                reset_inline();
                break;
            }

            case MD_BLOCK_CODE: {
                auto* cd = static_cast<MD_BLOCK_CODE_DETAIL*>(detail);
                in_code_block = true;
                code_lang = cd ? trim_both(extract_md_attribute(cd->lang)) : "";
                code_buffer.clear();
                break;
            }

            case MD_BLOCK_HTML: {
                in_html_block = true;
                html_buffer.clear();
                break;
            }

            case MD_BLOCK_TABLE: {
                auto* td = static_cast<MD_BLOCK_TABLE_DETAIL*>(detail);
                in_table = true;
                table = TableState{};
                table.col_count = td ? td->col_count : 0;
                break;
            }

            case MD_BLOCK_THEAD:
                table.in_head = true;
                break;

            case MD_BLOCK_TBODY:
                table.in_head = false;
                break;

            case MD_BLOCK_TR:
                table.current_row = TableRow{};
                table.current_row.is_header = table.in_head;
                break;

            case MD_BLOCK_TH:
            case MD_BLOCK_TD: {
                auto* td = static_cast<MD_BLOCK_TD_DETAIL*>(detail);
                in_table_cell = true;
                table.current_align = td ? td->align : MD_ALIGN_DEFAULT;
                reset_inline();
                break;
            }

            case MD_BLOCK_FOOTNOTE_DEF_SECTION: {
                if (!footnote_section_started) {
                    footnote_section_started = true;
                    auto div = DividerViewBuilder::create()
                        ->orientation(Orientation::Horizontal)
                        ->thickness(1)
                        ->color(theme.outline_col)
                        ->build();
                    div->set_margin(0, 8, 0, 4);
                    if (auto c = current_container()) {
                        c->add_view(div, LayoutParams(MATCH_PARENT, 1));
                    }
                    auto lbl = TextViewBuilder::create("Footnotes")
                        ->caption(true)
                        ->bold(true)
                        ->textColor(theme.muted_col)
                        ->build();
                    if (auto c = current_container()) {
                        c->add_view(lbl, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                    }
                }
                break;
            }

            case MD_BLOCK_FOOTNOTE_DEF: {
                auto* fd = static_cast<MD_BLOCK_FOOTNOTE_DEF_DETAIL*>(detail);
                in_footnote_def = true;
                footnote_label = fd ? extract_md_attribute(fd->label) : "";
                if (footnote_label.empty() && fd) {
                    footnote_label = std::to_string(fd->id);
                }

                auto row = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->spacing(8)
                    ->backgroundColor(Color::transparent())
                    ->build();
                auto ref_lbl = TextViewBuilder::create("[" + footnote_label + "]")
                    ->bold(true)
                    ->textSize(std::max(10, theme.base_font - 1))
                    ->textColor(theme.primary_col)
                    ->build();
                row->add_view(ref_lbl, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

                auto fn_inner = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->spacing(4)
                    ->backgroundColor(Color::transparent())
                    ->build();
                row->add_view(fn_inner, LayoutParams(0, WRAP_CONTENT, 1.0f));

                if (auto c = current_container()) {
                    c->add_view(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                }
                containers.push_back(fn_inner);
                break;
            }

            case MD_BLOCK_BLANK:
                break;
        }
        return 0;
    }

    int on_leave_block(MD_BLOCKTYPE type, void* /*detail*/) {
        switch (type) {
            case MD_BLOCK_DOC:
                break;

            case MD_BLOCK_QUOTE:
            case MD_BLOCK_ADMONITION:
                if (containers.size() > 1) containers.pop_back();
                break;

            case MD_BLOCK_UL:
            case MD_BLOCK_OL:
                if (!lists.empty()) lists.pop_back();
                break;

            case MD_BLOCK_LI:
                flush_inline_to_container(theme.text_col);
                if (containers.size() > 1) containers.pop_back();
                break;

            case MD_BLOCK_H: {
                in_heading = false;
                int h_size = theme.base_font;
                switch (heading_level) {
                    case 1: h_size = theme.h1_font; break;
                    case 2: h_size = theme.h2_font; break;
                    case 3: h_size = theme.h3_font; break;
                    case 4: h_size = theme.base_font + 1; break;
                    default: h_size = theme.base_font; break;
                }

                auto h_tv = TextViewBuilder::create()
                    ->markup(inline_buf.markup.empty() ? " " : inline_buf.markup)
                    ->bold(true)
                    ->textSize(h_size)
                    ->textColor(heading_level >= 5 ? theme.muted_col : theme.text_col)
                    ->multiline(true)
                    ->wrap(true)
                    ->wrapMode(WrapMode::WordChar)
                    ->lineSpacing(1.2f)
                    ->build();

                if (!inline_buf.first_href.empty()) {
                    std::string href = inline_buf.first_href;
                    h_tv->set_tooltip(href);
                    if (on_link_click) {
                        auto cb = on_link_click;
                        h_tv->set_on_click_listener([cb, href]() { cb(href); });
                    }
                }

                if (heading_level <= 2) {
                    h_tv->set_margin(0, 6, 0, 0);
                }

                if (anchors) {
                    std::string slug = make_heading_slug(inline_buf.plain);
                    if (!slug.empty() && anchors->find(slug) == anchors->end()) {
                        (*anchors)[slug] = h_tv;
                    }
                }

                if (auto c = current_container()) {
                    c->add_view(h_tv, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                    if (heading_level <= 2) {
                        auto h_div = DividerViewBuilder::create()
                            ->orientation(Orientation::Horizontal)
                            ->thickness(1)
                            ->color(theme.outline_col)
                            ->build();
                        h_div->set_margin(0, 0, 0, 4);
                        c->add_view(h_div, LayoutParams(MATCH_PARENT, 1));
                    }
                }
                reset_inline();
                break;
            }

            case MD_BLOCK_P: {
                in_paragraph = false;
                flush_inline_to_container(theme.text_col);
                break;
            }

            case MD_BLOCK_CODE: {
                in_code_block = false;
                std::string body = code_buffer;
                while (!body.empty() && body.back() == '\n') {
                    body.pop_back();
                }

                auto card = CardViewBuilder::create()
                    ->backgroundColor(theme.code_bg)
                    ->cornerRadius(10)
                    ->elevation(0)
                    ->build();
                card->set_stroke(1, theme.outline_col);
                card->set_padding(14, 10, 14, 12);

                auto code_col = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->spacing(6)
                    ->backgroundColor(Color::transparent())
                    ->build();

                auto header_row = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->spacing(8)
                    ->backgroundColor(Color::transparent())
                    ->build();

                auto lang_lbl = TextViewBuilder::create(code_lang.empty() ? "code" : code_lang)
                    ->caption(true)
                    ->bold(true)
                    ->textColor(theme.muted_col)
                    ->build();
                header_row->add_view(lang_lbl, LayoutParams(0, WRAP_CONTENT, 1.0f));

                auto status_cb = on_status;
                auto copy_btn = ButtonBuilder::create()
                    ->text("Copy")
                    ->textSize(std::max(10, theme.base_font - 3))
                    ->cornerRadius(6)
                    ->padding(8, 2, 8, 2)
                    ->backgroundColor(theme.outline_col.with_alpha(0.25f))
                    ->textColor(theme.text_col)
                    ->onClick([body, status_cb]() {
                        bool ok = false;
                        if (auto* engine = AppEngine::instance()) {
                            ok = engine->set_clipboard(body);
                        }
                        if (status_cb) {
                            status_cb(ok ? "Copied code block" : "Failed to copy to clipboard");
                        }
                    })
                    ->build();
                header_row->add_view(copy_btn, LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
                code_col->add_view(header_row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

                auto code_tv = TextViewBuilder::create(body.empty() ? " " : body)
                    ->fontFamily("Monospace")
                    ->textSize(std::max(10, theme.base_font - 2))
                    ->textColor(theme.text_col)
                    ->multiline(true)
                    ->wrap(true)
                    ->wrapMode(WrapMode::WordChar)
                    ->lineSpacing(1.25f)
                    ->build();
                code_col->add_view(code_tv, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

                card->add_view(code_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                if (auto c = current_container()) {
                    c->add_view(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                }
                code_buffer.clear();
                code_lang.clear();
                break;
            }

            case MD_BLOCK_HTML: {
                in_html_block = false;
                std::string trimmed = trim_both(html_buffer);
                if (!trimmed.empty()) {
                    auto html_tv = TextViewBuilder::create(trimmed)
                        ->fontFamily("Monospace")
                        ->textSize(std::max(10, theme.base_font - 2))
                        ->textColor(theme.muted_col)
                        ->multiline(true)
                        ->wrap(true)
                        ->wrapMode(WrapMode::WordChar)
                        ->build();
                    if (auto c = current_container()) {
                        c->add_view(html_tv, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                    }
                }
                html_buffer.clear();
                break;
            }

            case MD_BLOCK_TH:
            case MD_BLOCK_TD: {
                in_table_cell = false;
                table.current_row.cells.push_back(TableCell{
                    inline_buf.markup,
                    table.current_align,
                    inline_buf.first_href
                });
                reset_inline();
                break;
            }

            case MD_BLOCK_TR:
                table.rows.push_back(std::move(table.current_row));
                break;

            case MD_BLOCK_TABLE: {
                in_table = false;
                auto card = CardViewBuilder::create()
                    ->backgroundColor(Color::transparent())
                    ->cornerRadius(8)
                    ->elevation(0)
                    ->build();
                card->set_stroke(1, theme.outline_col);
                card->set_padding(0, 0, 0, 0);

                auto tbl_col = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->spacing(0)
                    ->backgroundColor(Color::transparent())
                    ->build();

                for (size_t r = 0; r < table.rows.size(); ++r) {
                    const auto& row_data = table.rows[r];
                    Color row_bg = Color::transparent();
                    if (row_data.is_header) {
                        row_bg = theme.table_head_bg;
                    } else if (r % 2 == 1) {
                        row_bg = theme.table_alt_bg;
                    }

                    auto row_view = LinearLayoutBuilder::create()
                        ->orientation(Orientation::Horizontal)
                        ->spacing(0)
                        ->backgroundColor(row_bg)
                        ->build();

                    size_t cols = std::max<size_t>(table.col_count, row_data.cells.size());
                    for (size_t col_i = 0; col_i < cols; ++col_i) {
                        TableCell cell;
                        if (col_i < row_data.cells.size()) {
                            cell = row_data.cells[col_i];
                        }

                        auto cell_box = LinearLayoutBuilder::create()
                            ->orientation(Orientation::Vertical)
                            ->padding(10, 7, 10, 7)
                            ->backgroundColor(Color::transparent())
                            ->build();

                        std::string mk = cell.markup.empty() ? " " : cell.markup;
                        if (row_data.is_header) {
                            mk = "<b>" + mk + "</b>";
                        }

                        auto cell_tv = make_rich_text(
                            mk,
                            theme.text_col,
                            std::max(10, theme.base_font - 1),
                            1.3f,
                            cell.first_href);
                        switch (cell.align) {
                            case MD_ALIGN_CENTER:
                                cell_tv->set_text_alignment(TextAlignment::Center);
                                break;
                            case MD_ALIGN_RIGHT:
                                cell_tv->set_text_alignment(TextAlignment::Right);
                                break;
                            default:
                                cell_tv->set_text_alignment(TextAlignment::Left);
                                break;
                        }
                        cell_box->add_view(cell_tv, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                        row_view->add_view(cell_box, LayoutParams(0, WRAP_CONTENT, 1.0f));
                    }

                    tbl_col->add_view(row_view, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

                    if (r + 1 < table.rows.size()) {
                        auto row_div = DividerViewBuilder::create()
                            ->orientation(Orientation::Horizontal)
                            ->thickness(1)
                            ->color(theme.outline_col)
                            ->build();
                        tbl_col->add_view(row_div, LayoutParams(MATCH_PARENT, 1));
                    }
                }

                card->add_view(tbl_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                if (auto c = current_container()) {
                    c->add_view(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
                }
                table = TableState{};
                break;
            }

            case MD_BLOCK_FOOTNOTE_DEF:
                in_footnote_def = false;
                if (containers.size() > 1) containers.pop_back();
                break;

            default:
                break;
        }
        return 0;
    }

    int on_enter_span(MD_SPANTYPE type, void* detail) {
        inline_buf.span_depth++;
        switch (type) {
            case MD_SPAN_EM:
                inline_buf.markup += "<i>";
                break;
            case MD_SPAN_STRONG:
                inline_buf.markup += "<b>";
                break;
            case MD_SPAN_DEL:
                inline_buf.markup += "<s>";
                break;
            case MD_SPAN_U:
                inline_buf.markup += "<u>";
                break;
            case MD_SPAN_CODE:
                inline_buf.markup += "<tt><span foreground=\"" + theme.code_hex + "\">";
                break;
            case MD_SPAN_SUPERSCRIPT:
                inline_buf.markup += "<sup>";
                break;
            case MD_SPAN_SUBSCRIPT:
                inline_buf.markup += "<sub>";
                break;
            case MD_SPAN_MARK:
                inline_buf.markup += "<span background=\"" + theme.highlight_bg_hex +
                                     "\" foreground=\"" + theme.highlight_fg_hex + "\">";
                break;
            case MD_SPAN_A: {
                auto* ad = static_cast<MD_SPAN_A_DETAIL*>(detail);
                std::string href = ad ? extract_md_attribute(ad->href) : "";
                if (!href.empty()) {
                    if (inline_buf.first_href.empty()) {
                        inline_buf.first_href = href;
                    }
                    inline_buf.capturing_link = true;
                    inline_buf.current_link_href = href;
                    inline_buf.current_link_label.clear();
                }
                inline_buf.markup += "<span foreground=\"" + theme.link_hex + "\" underline=\"single\">";
                break;
            }
            case MD_SPAN_IMG: {
                auto* id = static_cast<MD_SPAN_IMG_DETAIL*>(detail);
                std::string src = id ? extract_md_attribute(id->src) : "";
                if (!src.empty()) {
                    inline_buf.image_srcs.push_back(src);
                }
                inline_buf.img_depth++;
                inline_buf.markup += "<span foreground=\"" + theme.link_hex + "\">[";
                break;
            }
            case MD_SPAN_FOOTNOTE_REF: {
                auto* fd = static_cast<MD_SPAN_FOOTNOTE_REF_DETAIL*>(detail);
                std::string lbl = fd ? extract_md_attribute(fd->label) : "";
                if (lbl.empty() && fd) lbl = std::to_string(fd->id);
                inline_buf.markup += "<sup><span foreground=\"" + theme.link_hex + "\">[" +
                                     TextView::escape_markup(lbl) + "]</span></sup>";
                break;
            }
            default:
                break;
        }
        return 0;
    }

    int on_leave_span(MD_SPANTYPE type, void* /*detail*/) {
        if (inline_buf.span_depth > 0) inline_buf.span_depth--;
        switch (type) {
            case MD_SPAN_EM:
                inline_buf.markup += "</i>";
                break;
            case MD_SPAN_STRONG:
                inline_buf.markup += "</b>";
                break;
            case MD_SPAN_DEL:
                inline_buf.markup += "</s>";
                break;
            case MD_SPAN_U:
                inline_buf.markup += "</u>";
                break;
            case MD_SPAN_CODE:
                inline_buf.markup += "</span></tt>";
                break;
            case MD_SPAN_SUPERSCRIPT:
                inline_buf.markup += "</sup>";
                break;
            case MD_SPAN_SUBSCRIPT:
                inline_buf.markup += "</sub>";
                break;
            case MD_SPAN_MARK:
                inline_buf.markup += "</span>";
                break;
            case MD_SPAN_A:
                inline_buf.markup += "</span>";
                if (inline_buf.capturing_link) {
                    inline_buf.links.push_back(LinkRef{
                        inline_buf.current_link_label,
                        inline_buf.current_link_href
                    });
                    inline_buf.capturing_link = false;
                    inline_buf.current_link_href.clear();
                    inline_buf.current_link_label.clear();
                }
                break;
            case MD_SPAN_IMG:
                if (inline_buf.img_depth > 0) inline_buf.img_depth--;
                inline_buf.markup += "]</span>";
                break;
            default:
                break;
        }
        return 0;
    }

    int on_text(MD_TEXTTYPE type, const MD_CHAR* text, MD_SIZE size) {
        std::string chunk(text ? text : "", size);

        if (in_code_block) {
            if (type == MD_TEXT_NULLCHAR) code_buffer += "\xEF\xBF\xBD";
            else code_buffer += chunk;
            return 0;
        }

        if (in_html_block) {
            if (type == MD_TEXT_NULLCHAR) html_buffer += "\xEF\xBF\xBD";
            else html_buffer += chunk;
            return 0;
        }

        switch (type) {
            case MD_TEXT_NORMAL:
            case MD_TEXT_CODE:
            case MD_TEXT_LATEXMATH:
                inline_buf.markup += TextView::escape_markup(chunk);
                inline_buf.plain += chunk;
                if (inline_buf.capturing_link) inline_buf.current_link_label += chunk;
                break;
            case MD_TEXT_NULLCHAR:
                inline_buf.markup += "\xEF\xBF\xBD";
                inline_buf.plain += "\xEF\xBF\xBD";
                break;
            case MD_TEXT_BR:
                inline_buf.markup += "\n";
                inline_buf.plain += "\n";
                break;
            case MD_TEXT_SOFTBR:
                inline_buf.markup += " ";
                inline_buf.plain += " ";
                if (inline_buf.capturing_link) inline_buf.current_link_label += " ";
                break;
            case MD_TEXT_ENTITY: {
                std::string decoded = decode_html_entity(chunk);
                inline_buf.markup += TextView::escape_markup(decoded);
                inline_buf.plain += decoded;
                if (inline_buf.capturing_link) inline_buf.current_link_label += decoded;
                break;
            }
            case MD_TEXT_HTML: {
                std::string tag = to_lower_ascii(trim_both(chunk));
                if (tag == "<br>" || tag == "<br/>" || tag == "<br />") {
                    inline_buf.markup += "\n";
                    inline_buf.plain += "\n";
                } else if (tag == "<kbd>") {
                    inline_buf.markup += "<tt>";
                } else if (tag == "</kbd>") {
                    inline_buf.markup += "</tt>";
                }
                break;
            }
        }
        return 0;
    }
};

} // namespace

MarkdownView::MarkdownView() {
    set_orientation(Orientation::Vertical);
    set_padding(32, 22, 32, 32);
    set_divider_spacing(12);
    set_background_color(Color::transparent());
}

void MarkdownView::set_markdown(const std::string& markdown) {
    m_markdown = markdown;
    rebuild_views();
}

void MarkdownView::refresh_theme() {
    rebuild_views();
}

std::shared_ptr<View> MarkdownView::find_anchor_view(const std::string& slug) const {
    std::string key = to_lower_ascii(slug);
    if (!key.empty() && key.front() == '#') {
        key.erase(key.begin());
    }
    auto it = m_anchors.find(key);
    return (it != m_anchors.end()) ? it->second : nullptr;
}

void MarkdownView::rebuild_views() {
    clear_views();
    m_anchors.clear();

    auto config = Config::get();
    ThemePalette theme;
    theme.text_col = config->colors.on_background;
    theme.muted_col = config->colors.on_surface_variant;
    theme.primary_col = config->colors.primary;
    theme.primary_container_col = config->colors.primary_container;
    theme.on_primary_container_col = config->colors.on_primary_container;
    theme.code_bg = config->colors.surface_variant.with_alpha(0.45f);
    theme.quote_bg = config->colors.surface_variant.with_alpha(0.25f);
    theme.table_head_bg = config->colors.surface_variant.with_alpha(0.55f);
    theme.table_alt_bg = config->colors.surface_variant.with_alpha(0.18f);
    theme.outline_col = config->colors.outline.with_alpha(0.30f);
    theme.base_font = std::max(config->metrics.caption_size + 1, config->metrics.font_size + 1);
    theme.h1_font = config->metrics.h1_size;
    theme.h2_font = config->metrics.h2_size;
    theme.h3_font = config->metrics.h3_size;
    theme.caption_font = config->metrics.caption_size;
    theme.border_width = config->metrics.border_width;
    theme.link_hex = color_to_hex(theme.primary_col);
    theme.code_hex = color_to_hex(theme.primary_col.with_alpha(1.0f));
    theme.highlight_bg_hex = color_to_hex(theme.primary_container_col);
    theme.highlight_fg_hex = color_to_hex(theme.on_primary_container_col);

    if (m_markdown.empty()) {
        auto empty_lbl = TextViewBuilder::create("Nothing to preview yet.")
            ->textColor(theme.muted_col)
            ->textSize(theme.base_font)
            ->build();
        empty_lbl->set_italic(true);
        add_view(empty_lbl, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        if (m_window) m_window->schedule_redraw();
        return;
    }

    auto root_col = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(10)
        ->backgroundColor(Color::transparent())
        ->build();
    add_view(root_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    RenderContext ctx;
    ctx.owner = this;
    ctx.theme = theme;
    ctx.base_dir = m_base_dir;
    ctx.on_link_click = m_on_link_click;
    ctx.on_status = m_on_status;
    ctx.anchors = &m_anchors;
    ctx.containers.push_back(root_col);

    MD_PARSER parser{};
    parser.abi_version = 0;
    parser.flags = MD_DIALECT_GITHUB | MD_FLAG_HIGHLIGHT | MD_FLAG_SUPERSCRIPTS | MD_FLAG_SUBSCRIPTS;
    parser.enter_block = [](MD_BLOCKTYPE type, void* detail, void* userdata) -> int {
        return static_cast<RenderContext*>(userdata)->on_enter_block(type, detail);
    };
    parser.leave_block = [](MD_BLOCKTYPE type, void* detail, void* userdata) -> int {
        return static_cast<RenderContext*>(userdata)->on_leave_block(type, detail);
    };
    parser.enter_span = [](MD_SPANTYPE type, void* detail, void* userdata) -> int {
        return static_cast<RenderContext*>(userdata)->on_enter_span(type, detail);
    };
    parser.leave_span = [](MD_SPANTYPE type, void* detail, void* userdata) -> int {
        return static_cast<RenderContext*>(userdata)->on_leave_span(type, detail);
    };
    parser.text = [](MD_TEXTTYPE type, const MD_CHAR* text, MD_SIZE size, void* userdata) -> int {
        return static_cast<RenderContext*>(userdata)->on_text(type, text, size);
    };

    md_parse(m_markdown.data(), static_cast<MD_SIZE>(m_markdown.size()), &parser, &ctx);

    if (m_window) m_window->schedule_redraw();
}

} // namespace miqu
