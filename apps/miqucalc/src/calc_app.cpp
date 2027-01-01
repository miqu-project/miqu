#include "calc_app.hpp"
#include "calc_engine.hpp"
#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iostream>

namespace fs = std::filesystem;

namespace miqu {

namespace {

constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

int get_btn_radius(const std::shared_ptr<Config>& config) {
    return config ? std::max(6, config->metrics.corner_radius - 6) : 10;
}

bool is_operator_char(char c) {
    return c == '+' || c == '-' || c == '*' || c == '/' || c == '%' || c == '^';
}

} // namespace

CalcApp::CalcApp(std::shared_ptr<AppEngine> engine)
    : m_engine(std::move(engine)) {}

bool CalcApp::init() {
    if (!m_engine) return false;

    std::string user_conf = FsUtils::get_user_config_file("miqucalc");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqucalc");
    load_config_options(target_conf);

    setup_ui();

    m_window = WindowBuilder::create()
        ->title("Calculator")
        ->appId("miqucalc")
        ->role(WindowRole::Toplevel)
        ->preferredSize(m_app_config.window_width, m_app_config.window_height)
        ->keyboardInteractive(true)
        ->contentView(m_root_layout)
        ->onClose([this]() {
            if (m_engine) m_engine->quit();
        })
        ->onShortcut([this](const KeyPressEvent& ev) -> bool {
            return handle_key_press(ev);
        })
        ->build();

    if (!m_window) {
        std::cerr << "[miqucalc] Failed to create window.\n";
        return false;
    }

    m_engine->register_window(m_window);
    sync_theme();
    return true;
}

void CalcApp::load_config_options(const std::string& conf_path) {
    if (conf_path.empty() || !fs::exists(conf_path)) return;
    std::ifstream file(conf_path);
    if (!file.is_open()) return;

    std::string line;
    while (std::getline(file, line)) {
        auto hash_pos = line.find('#');
        if (hash_pos != std::string::npos) line = line.substr(0, hash_pos);
        auto eq = line.find('=');
        if (eq == std::string::npos) continue;

        auto trim = [](std::string s) -> std::string {
            while (!s.empty() && std::isspace(static_cast<unsigned char>(s.front()))) s.erase(s.begin());
            while (!s.empty() && std::isspace(static_cast<unsigned char>(s.back()))) s.pop_back();
            return s;
        };

        std::string k = trim(line.substr(0, eq));
        std::string v = trim(line.substr(eq + 1));
        if (k == "window_width") {
            try { m_app_config.window_width = std::clamp(std::stoi(v), 300, 900); }
            catch (const std::exception& e) { std::cerr << "[miqucalc] Invalid window_width '" << v << "': " << e.what() << "\n"; }
        } else if (k == "window_height") {
            try { m_app_config.window_height = std::clamp(std::stoi(v), 420, 1000); }
            catch (const std::exception& e) { std::cerr << "[miqucalc] Invalid window_height '" << v << "': " << e.what() << "\n"; }
        } else if (k == "scientific_mode") {
            m_app_config.scientific_mode = (v == "true" || v == "1");
        }
    }
}

void CalcApp::setup_ui() {
    auto config = Config::get();

    m_root_layout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(14, 12, 14, 14)
        ->spacing(10)
        ->backgroundColor(Color::transparent())
        ->build();

    // Header Bar (shared AppHeaderBar)
    m_header_bar = std::make_shared<AppHeaderBar>("accessories-calculator", "Calculator", "Quit Calculator");
    m_header_bar->set_padding(0, 0, 0, 0);
    m_header_bar->set_on_close([this]() {
        if (m_engine) m_engine->quit(0);
    });

    m_sci_btn = ButtonBuilder::create()
        ->text(m_app_config.scientific_mode ? "Basic" : "Sci")
        ->style(ButtonStyle::Outlined)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this]() { toggle_scientific(); })
        ->build();
    m_sci_btn->set_focusable(false);
    m_sci_btn->set_text_size(11);
    m_header_bar->add_right_view(m_sci_btn, LayoutParams(56, 28, Gravity::CenterVertical));

    m_hist_btn = ButtonBuilder::create()
        ->text("Hist")
        ->style(ButtonStyle::Outlined)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this]() { toggle_history(); })
        ->build();
    m_hist_btn->set_focusable(false);
    m_hist_btn->set_text_size(11);
    m_header_bar->add_right_view(m_hist_btn, LayoutParams(52, 28, Gravity::CenterVertical));

    m_root_layout->add_view(m_header_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    // Display Card
    auto disp_inner = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(14, 12, 14, 12)
        ->spacing(4)
        ->backgroundColor(Color::transparent())
        ->build();

    m_expr_label = TextViewBuilder::create()
        ->text(" ")
        ->textSize(13)
        ->textAlignment(TextAlignment::Right)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->maxLines(1)
        ->build();
    disp_inner->add_view(m_expr_label, LayoutParams(MATCH_PARENT, 22));

    m_result_label = TextViewBuilder::create()
        ->text("0")
        ->textSize(28)
        ->bold(true)
        ->textAlignment(TextAlignment::Right)
        ->textColor(config->colors.on_surface)
        ->ellipsize(true)
        ->maxLines(1)
        ->build();
    disp_inner->add_view(m_result_label, LayoutParams(MATCH_PARENT, 42));

    m_display_card = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.45f))
        ->cornerRadius(get_btn_radius(config) + 2)
        ->elevation(0)
        ->addView(disp_inner)
        ->build();
    m_root_layout->add_view(m_display_card, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    // Optional History Card (collapsed by default)
    m_history_list = ListViewBuilder::create()
        ->itemHeight(32)
        ->spacing(2)
        ->scrollbar(true)
        ->onItemClick([this](size_t idx, std::shared_ptr<View>) {
            if (idx < m_history.size()) {
                m_expression = m_history[idx].result;
                m_just_evaluated = false;
                update_display(true);
            }
        })
        ->build();
    m_history_list->set_focusable(false);

    m_history_card = CardViewBuilder::create()
        ->style(CardStyle::Outlined)
        ->backgroundColor(config->colors.surface.with_alpha(0.60f))
        ->cornerRadius(get_btn_radius(config))
        ->elevation(0)
        ->addView(m_history_list)
        ->build();
    m_history_card->set_visibility(Visibility::Gone);
    m_root_layout->add_view(m_history_card, LayoutParams(MATCH_PARENT, 110));

    // Scientific & Keypad Panels
    m_sci_panel = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(6)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_sci_panel, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_keypad_panel = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_keypad_panel, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    rebuild_keypad();
}

void CalcApp::rebuild_keypad() {
    auto config = Config::get();
    int rad = get_btn_radius(config);

    auto make_btn = [this, rad](const std::string& label, ButtonStyle style, int font_size, std::function<void()> cb) {
        auto btn = ButtonBuilder::create()
            ->text(label)
            ->style(style)
            ->cornerRadius(rad)
            ->onClick(std::move(cb))
            ->build();
        btn->set_focusable(false);
        btn->set_text_size(font_size);
        btn->set_bold(style == ButtonStyle::Primary);
        return btn;
    };

    m_sci_panel->clear_views();
    if (m_app_config.scientific_mode) {
        m_sci_panel->set_visibility(Visibility::Visible);
        const std::vector<std::vector<std::pair<std::string, std::string>>> sci_rows = {
            {{"sin", "sin("}, {"cos", "cos("}, {"tan", "tan("}, {"\xE2\x88\x9A", "sqrt("}, {"x^y", "^"}},
            {{"ln", "ln("}, {"log", "log("}, {"\xCF\x80", "pi"}, {"(", "("}, {")", ")"}}
        };
        for (const auto& r : sci_rows) {
            auto row = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->spacing(6)
                ->backgroundColor(Color::transparent())
                ->build();
            for (const auto& item : r) {
                std::string tok = item.second;
                auto b = make_btn(item.first, ButtonStyle::Outlined, 12, [this, tok]() {
                    append_token(tok);
                });
                row->add_view(b, LayoutParams(0, 34, 1.0f));
            }
            m_sci_panel->add_view(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        }
    } else {
        m_sci_panel->set_visibility(Visibility::Gone);
    }

    m_keypad_panel->clear_views();

    struct KeySpec {
        std::string label;
        std::string token;
        ButtonStyle style;
        int kind; // 0=token, 1=clear, 2=backspace, 3=sign, 4=equals
    };

    const std::vector<std::vector<KeySpec>> rows = {
        {{"C", "", ButtonStyle::Outlined, 1}, {"\xE2\x8C\xAB", "", ButtonStyle::Outlined, 2}, {"%", "%", ButtonStyle::Outlined, 0}, {"\xC3\xB7", "/", ButtonStyle::Outlined, 0}},
        {{"7", "7", ButtonStyle::Standard, 0}, {"8", "8", ButtonStyle::Standard, 0}, {"9", "9", ButtonStyle::Standard, 0}, {"\xC3\x97", "*", ButtonStyle::Outlined, 0}},
        {{"4", "4", ButtonStyle::Standard, 0}, {"5", "5", ButtonStyle::Standard, 0}, {"6", "6", ButtonStyle::Standard, 0}, {"\xE2\x88\x92", "-", ButtonStyle::Outlined, 0}},
        {{"1", "1", ButtonStyle::Standard, 0}, {"2", "2", ButtonStyle::Standard, 0}, {"3", "3", ButtonStyle::Standard, 0}, {"+", "+", ButtonStyle::Outlined, 0}},
        {{"\xC2\xB1", "", ButtonStyle::Standard, 3}, {"0", "0", ButtonStyle::Standard, 0}, {".", ".", ButtonStyle::Standard, 0}, {"=", "", ButtonStyle::Primary, 4}}
    };

    for (const auto& r : rows) {
        auto row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->spacing(8)
            ->backgroundColor(Color::transparent())
            ->build();
        for (const auto& spec : r) {
            auto cb = [this, spec]() {
                switch (spec.kind) {
                    case 1: clear_all(); break;
                    case 2: backspace(); break;
                    case 3: toggle_sign(); break;
                    case 4: evaluate_expression(); break;
                    default: append_token(spec.token); break;
                }
            };
            auto b = make_btn(spec.label, spec.style, 16, cb);
            row->add_view(b, LayoutParams(0, MATCH_PARENT, 1.0f));
        }
        m_keypad_panel->add_view(row, LayoutParams(MATCH_PARENT, 0, 1.0f));
    }
}

void CalcApp::append_token(const std::string& tok) {
    if (tok.empty()) return;
    bool is_op = (tok.size() == 1 && is_operator_char(tok[0]));
    if (m_just_evaluated) {
        if (is_op && m_result_text != "Error" && m_result_text != "Infinity" && m_result_text != "-Infinity") {
            m_expression = m_result_text;
        } else {
            m_expression.clear();
        }
        m_just_evaluated = false;
    }

    if (is_op && m_expression.empty()) {
        if (tok == "-") {
            m_expression = "-";
        } else if (m_result_text != "Error" && m_result_text != "Infinity" && m_result_text != "-Infinity") {
            m_expression = m_result_text + tok;
        } else {
            return;
        }
    } else if (is_op && !m_expression.empty() && is_operator_char(m_expression.back())) {
        m_expression.back() = tok[0];
    } else {
        m_expression += tok;
    }

    update_display(true);
}

void CalcApp::backspace() {
    if (m_just_evaluated) {
        m_expression.clear();
        m_just_evaluated = false;
    } else if (!m_expression.empty()) {
        m_expression.pop_back();
    }
    update_display(true);
}

void CalcApp::clear_all() {
    m_expression.clear();
    m_result_text = "0";
    m_just_evaluated = false;
    update_display(false);
}

void CalcApp::toggle_sign() {
    if (m_expression.empty()) {
        if (m_result_text != "0" && m_result_text != "Error") {
            if (m_result_text.front() == '-') {
                m_result_text.erase(m_result_text.begin());
            } else {
                m_result_text = "-" + m_result_text;
            }
            m_expression = m_result_text;
            update_display(false);
        }
        return;
    }

    if (m_expression.size() >= 3 && m_expression.rfind("-(", 0) == 0 && m_expression.back() == ')') {
        int depth = 0;
        bool wraps_all = true;
        for (size_t i = 1; i + 1 < m_expression.size(); ++i) {
            if (m_expression[i] == '(') ++depth;
            else if (m_expression[i] == ')') --depth;
            if (depth == 0) { wraps_all = false; break; }
        }
        if (wraps_all) {
            m_expression = m_expression.substr(2, m_expression.size() - 3);
        } else {
            m_expression = "-(" + m_expression + ")";
        }
    } else if (m_expression.front() == '-' && m_expression.find_first_of("+-*/%^()", 1) == std::string::npos) {
        m_expression.erase(m_expression.begin());
    } else {
        m_expression = "-(" + m_expression + ")";
    }
    m_just_evaluated = false;
    update_display(true);
}

void CalcApp::evaluate_expression() {
    if (m_expression.empty()) return;
    CalcResult res = CalcEngine::evaluate(m_expression, m_last_ans);
    if (res.ok) {
        m_last_ans = res.value;
        m_history.insert(m_history.begin(), {m_expression, res.formatted});
        if (m_history.size() > 30) m_history.pop_back();

        if (m_history_list) {
            auto config = Config::get();
            m_history_list->clear_items();
            for (const auto& h : m_history) {
                auto tv = TextViewBuilder::create()
                    ->text(h.expression + " = " + h.result)
                    ->textSize(11)
                    ->textAlignment(TextAlignment::Right)
                    ->textColor(config->colors.on_surface_variant)
                    ->ellipsize(true)
                    ->maxLines(1)
                    ->padding(8, 4)
                    ->build();
                m_history_list->add_item(tv);
            }
        }

        m_result_text = res.formatted;
        m_just_evaluated = true;
        if (m_expr_label) m_expr_label->set_text(m_expression + " =");
        if (m_result_label) m_result_label->set_text(m_result_text);
    } else {
        m_result_text = "Error";
        if (m_result_label) m_result_label->set_text("Error");
    }
}

void CalcApp::update_display(bool live_preview) {
    if (m_expr_label) {
        m_expr_label->set_text(m_expression.empty() ? " " : m_expression);
    }
    if (live_preview && !m_expression.empty()) {
        CalcResult res = CalcEngine::evaluate(m_expression, m_last_ans);
        if (res.ok) {
            m_result_text = res.formatted;
        }
    } else if (m_expression.empty()) {
        m_result_text = "0";
    }
    if (m_result_label) {
        m_result_label->set_text(m_result_text);
    }
}

void CalcApp::toggle_scientific() {
    m_app_config.scientific_mode = !m_app_config.scientific_mode;
    if (m_sci_btn) {
        m_sci_btn->set_text(m_app_config.scientific_mode ? "Basic" : "Sci");
    }
    rebuild_keypad();
    if (m_root_layout) m_root_layout->request_redraw();
}

void CalcApp::toggle_history() {
    m_show_history = !m_show_history;
    if (m_history_card) {
        m_history_card->set_visibility(m_show_history ? Visibility::Visible : Visibility::Gone);
    }
    if (m_root_layout) m_root_layout->request_redraw();
}

void CalcApp::copy_result_to_clipboard() {
    if (m_result_text.empty()) return;
    if (auto* engine = AppEngine::instance()) {
        engine->set_clipboard(m_result_text);
    }
}

bool CalcApp::handle_key_press(const KeyPressEvent& ev) {
    if (ev.has_ctrl() && (ev.keysym == XKB_KEY_c || ev.keysym == XKB_KEY_C)) {
        copy_result_to_clipboard();
        return true;
    }
    if (ev.has_ctrl() && (ev.keysym == XKB_KEY_h || ev.keysym == XKB_KEY_H)) {
        toggle_history();
        return true;
    }

    switch (ev.keysym) {
        case XKB_KEY_Return:
        case XKB_KEY_KP_Enter:
        case XKB_KEY_equal:
            evaluate_expression();
            return true;
        case XKB_KEY_BackSpace:
            backspace();
            return true;
        case XKB_KEY_Escape:
        case XKB_KEY_Delete:
        case XKB_KEY_c:
        case XKB_KEY_C:
            clear_all();
            return true;
        case XKB_KEY_0: case XKB_KEY_KP_0: append_token("0"); return true;
        case XKB_KEY_1: case XKB_KEY_KP_1: append_token("1"); return true;
        case XKB_KEY_2: case XKB_KEY_KP_2: append_token("2"); return true;
        case XKB_KEY_3: case XKB_KEY_KP_3: append_token("3"); return true;
        case XKB_KEY_4: case XKB_KEY_KP_4: append_token("4"); return true;
        case XKB_KEY_5: case XKB_KEY_KP_5: append_token("5"); return true;
        case XKB_KEY_6: case XKB_KEY_KP_6: append_token("6"); return true;
        case XKB_KEY_7: case XKB_KEY_KP_7: append_token("7"); return true;
        case XKB_KEY_8: case XKB_KEY_KP_8: append_token("8"); return true;
        case XKB_KEY_9: case XKB_KEY_KP_9: append_token("9"); return true;
        case XKB_KEY_period: case XKB_KEY_KP_Decimal: append_token("."); return true;
        case XKB_KEY_plus: case XKB_KEY_KP_Add: append_token("+"); return true;
        case XKB_KEY_minus: case XKB_KEY_KP_Subtract: append_token("-"); return true;
        case XKB_KEY_asterisk: case XKB_KEY_KP_Multiply: append_token("*"); return true;
        case XKB_KEY_slash: case XKB_KEY_KP_Divide: append_token("/"); return true;
        case XKB_KEY_percent: append_token("%"); return true;
        case XKB_KEY_asciicircum: append_token("^"); return true;
        case XKB_KEY_parenleft: append_token("("); return true;
        case XKB_KEY_parenright: append_token(")"); return true;
        default:
            break;
    }
    return false;
}

void CalcApp::sync_theme() {
    auto config = Config::get();
    if (!config) return;
    if (m_root_layout) {
        m_root_layout->set_background_color(Color::transparent());
    }
    if (m_header_bar) m_header_bar->sync_theme();
    if (m_expr_label) m_expr_label->set_text_color(config->colors.on_surface_variant);
    if (m_result_label) m_result_label->set_text_color(config->colors.on_surface);
    if (m_display_card) {
        m_display_card->set_background_color(config->colors.surface_variant.with_alpha(0.45f));
    }
    if (m_history_card) {
        m_history_card->set_background_color(config->colors.surface.with_alpha(0.60f));
    }
    rebuild_keypad();
    if (m_root_layout) m_root_layout->request_redraw();
}

} // namespace miqu
