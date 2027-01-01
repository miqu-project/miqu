#include "thalamus_app.hpp"
#include <cstdio>
#include "command_router.hpp"
#include <unistd.h>
#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>
#include <iomanip>
#include <sstream>

namespace miquthalamus {

namespace {

constexpr int kMatchParent = static_cast<int>(miqu::LayoutDimension::MatchParent);
constexpr int kWrapContent = static_cast<int>(miqu::LayoutDimension::WrapContent);

int btn_radius(const std::shared_ptr<miqu::Config>& cfg) {
    return cfg ? std::max(6, cfg->metrics.corner_radius - 6) : 8;
}

int card_radius(const std::shared_ptr<miqu::Config>& cfg) {
    return cfg ? std::max(8, cfg->metrics.corner_radius - 2) : 10;
}

const std::vector<std::string> kModelPresets = {
    "llama3.2",
    "qwen2.5:7b",
    "mistral",
    "gemma2:9b",
    "gpt-4o-mini",
    "claude-3-5-sonnet-latest",
};

const std::vector<std::string> kTranslatePresets = {
    "en", "es", "fr", "de", "hi", "bn", "ar", "ja", "zh"
};

const std::vector<std::string> kOcrPresets = {
    "eng", "hin", "ben", "fra", "deu", "spa", "jpn", "eng+hin", "eng+ben"
};

int find_preset_index(const std::vector<std::string>& presets, const std::string& val) {
    for (size_t i = 0; i < presets.size(); ++i) {
        if (presets[i] == val) return static_cast<int>(i);
    }
    return -1;
}

} // namespace

ThalamusApp::ThalamusApp(std::shared_ptr<miqu::AppEngine> engine,
                         std::string initial_query,
                         bool initial_ocr,
                         bool initial_settings)
    : m_engine(std::move(engine))
    , m_initial_query(std::move(initial_query))
    , m_initial_ocr(initial_ocr)
    , m_initial_settings(initial_settings) {}

ThalamusApp::~ThalamusApp() {
    if (m_alive) m_alive->store(false);
    m_ipc.stop();
    cancel_active_stream();
    if (m_worker.joinable()) m_worker.join();
}

bool ThalamusApp::init() {
    if (!m_engine) return false;
    m_cfg.load();
    setup_ui();

    m_window = miqu::WindowBuilder::create()
        ->title("Thalamus")
        ->appId("miquthalamus")
        ->role(miqu::WindowRole::Toplevel)
        ->preferredSize(m_cfg.window_width, m_cfg.window_height)
        ->keyboardInteractive(true)
        ->closeOnEscape(false)
        ->contentView(m_root)
        ->onClose([this]() {
            if (m_engine) m_engine->quit(0);
        })
        ->onShortcut([this](const miqu::KeyPressEvent& ev) -> bool {
            return handle_key_press(ev);
        })
        ->build();

    if (!m_window) return false;
    m_engine->register_window(m_window);
    sync_theme();

    auto alive = m_alive;
    auto engine = m_engine;
    m_ipc.start_server([this, alive, engine](const std::string& cmd) {
        if (!alive || !alive->load() || !engine) return;
        engine->post([this, alive, cmd]() {
            if (!alive || !alive->load()) return;
            handle_ipc_command(cmd);
        });
    });

    append_bubble("system",
        "Welcome to MiquThalamus. Type a prompt for your configured AI endpoint (" + m_cfg.model +
        "), or use deterministic commands: define <word>, synonyms <word>, translate <text> [to <lang>], "
        "search <query>, open <app>, play <query>, calc <expr>, ocr, sunrise, sunset, cmd <script>, clear chat.");

    if (m_initial_settings) {
        toggle_settings(true);
    }
    if (m_initial_ocr) {
        trigger_ocr();
    } else if (!m_initial_query.empty()) {
        submit_query(m_initial_query);
    }

    if (m_input) m_input->set_focused(true);
    return true;
}

void ThalamusApp::setup_ui() {
    auto cfg = miqu::Config::get();
    int rad = btn_radius(cfg);

    m_root = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(14, 12, 14, 12)
        ->spacing(8)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    m_header = std::make_shared<miqu::AppHeaderBar>("miquthalamus", "Thalamus", "Quit Thalamus");
    m_header->set_subtitle(m_cfg.model);
    m_header->set_padding(0, 0, 0, 0);
    m_header->set_on_back([this]() {
        if (m_nav_view && m_nav_view->can_go_back()) {
            m_nav_view->pop();
        }
    });
    m_header->set_on_close([this]() {
        if (m_engine) m_engine->quit(0);
    });

    auto make_hdr_btn = [rad](const std::string& text, std::function<void()> cb) {
        auto b = miqu::ButtonBuilder::create()
            ->text(text)
            ->style(miqu::ButtonStyle::Outlined)
            ->cornerRadius(rad)
            ->onClick(std::move(cb))
            ->build();
        b->set_focusable(false);
        b->set_text_size(11);
        return b;
    };

    m_ocr_btn = make_hdr_btn("OCR", [this]() { trigger_ocr(); });
    m_header->add_right_view(m_ocr_btn, miqu::LayoutParams(52, 28, miqu::Gravity::CenterVertical));

    m_clear_btn = make_hdr_btn("Clear", [this]() { clear_chat(); });
    m_header->add_right_view(m_clear_btn, miqu::LayoutParams(56, 28, miqu::Gravity::CenterVertical));

    m_settings_btn = make_hdr_btn("Settings", [this]() { open_settings(); });
    m_header->add_right_view(m_settings_btn, miqu::LayoutParams(72, 28, miqu::Gravity::CenterVertical));

    m_root->add_view(m_header, miqu::LayoutParams(kMatchParent, kWrapContent));

    m_top_divider = miqu::DividerViewBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->thickness(1)
        ->color(cfg->colors.outline.with_alpha(0.25f))
        ->build();
    m_root->add_view(m_top_divider, miqu::LayoutParams(kMatchParent, 1));

    build_chat_page();
    build_settings_page();

    m_nav_view = miqu::NavigationViewBuilder::create()
        ->root(m_chat_page, "Thalamus", m_cfg.model, "chat")
        ->autoBack(true)
        ->backOnEscape(false)
        ->onNavigation([this](const miqu::NavigationPage& page, bool can_go_back) {
            update_header_for_page(page.tag, can_go_back);
        })
        ->build();
    m_root->add_view(m_nav_view, miqu::LayoutParams(kMatchParent, 0, 1.0f));

    m_status_label = miqu::TextViewBuilder::create()
        ->text("Ready • " + m_cfg.endpoint)
        ->caption(true)
        ->textColor(cfg->colors.on_surface_variant)
        ->ellipsize(true)
        ->maxLines(1)
        ->build();
    m_root->add_view(m_status_label, miqu::LayoutParams(kMatchParent, kWrapContent));

    update_header_for_page("chat", false);
}

void ThalamusApp::update_header_for_page(const std::string& tag, bool can_go_back) {
    const bool in_settings = (tag == "settings");
    if (m_header) {
        m_header->set_back_visible(can_go_back);
        m_header->set_title(in_settings ? "Settings" : "Thalamus");
        m_header->set_subtitle(in_settings ? "AI, Tools & Location" : m_cfg.model);
    }
    auto vis = in_settings ? miqu::Visibility::Gone : miqu::Visibility::Visible;
    if (m_ocr_btn) m_ocr_btn->set_visibility(vis);
    if (m_clear_btn) m_clear_btn->set_visibility(vis);
    if (m_settings_btn) m_settings_btn->set_visibility(vis);
    if (!in_settings && m_input) m_input->set_focused(true);
    if (m_root) m_root->request_redraw();
}

void ThalamusApp::build_chat_page() {
    auto cfg = miqu::Config::get();
    int rad = btn_radius(cfg);

    m_chat_page = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->spacing(8)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    // Conversation scroll area
    m_messages_col = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->spacing(8)
        ->padding(2, 4, 6, 4)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    m_scroll = miqu::ScrollViewBuilder::create()
        ->contentView(m_messages_col)
        ->scrollbar(true)
        ->build();
    m_chat_page->add_view(m_scroll, miqu::LayoutParams(kMatchParent, 0, 1.0f));

    // Quick-command chips
    m_chip_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(6)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    struct Chip { const char* label; const char* insert_text; };
    const Chip chips[] = {
        {"OCR", "ocr"},
        {"Define", "define "},
        {"Translate", "translate "},
        {"Sunrise", "sunrise"},
        {"Calc", "calc "},
    };
    for (const auto& ch : chips) {
        std::string txt = ch.insert_text;
        auto b = miqu::ButtonBuilder::create()
            ->text(ch.label)
            ->style(miqu::ButtonStyle::Outlined)
            ->cornerRadius(rad)
            ->onClick([this, txt]() {
                if (m_input) {
                    m_input->set_text(txt);
                    m_input->set_focused(true);
                }
            })
            ->build();
        b->set_focusable(false);
        b->set_text_size(11);
        m_chip_row->add_view(b, miqu::LayoutParams(0, 26, 1.0f));
    }
    m_chat_page->add_view(m_chip_row, miqu::LayoutParams(kMatchParent, kWrapContent));

    m_bottom_divider = miqu::DividerViewBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->thickness(1)
        ->color(cfg->colors.outline.with_alpha(0.25f))
        ->build();
    m_chat_page->add_view(m_bottom_divider, miqu::LayoutParams(kMatchParent, 1));

    // Composer row
    auto composer = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(8)
        ->gravity(miqu::Gravity::CenterVertical)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    m_input = miqu::EditTextBuilder::create()
        ->hint("Ask anything or type a command (define, translate, ocr, calc)...")
        ->multiline(false)
        ->padding(10, 8)
        ->backgroundColor(cfg->colors.surface_variant.with_alpha(0.45f))
        ->textColor(cfg->colors.on_surface)
        ->build();
    m_input->set_on_submit_listener([this](const std::string& text) {
        if (!m_streaming.load()) {
            submit_query(text);
        }
    });
    composer->add_view(m_input, miqu::LayoutParams(0, kWrapContent, 1.0f));

    m_send_btn = miqu::ButtonBuilder::create()
        ->text("Send")
        ->style(miqu::ButtonStyle::Primary)
        ->cornerRadius(rad)
        ->onClick([this]() {
            if (m_streaming.load()) {
                cancel_active_stream();
            } else if (m_input) {
                submit_query(m_input->get_text());
            }
        })
        ->build();
    m_send_btn->set_focusable(false);
    composer->add_view(m_send_btn, miqu::LayoutParams(72, 36, miqu::Gravity::CenterVertical));

    m_chat_page->add_view(composer, miqu::LayoutParams(kMatchParent, kWrapContent));
}

void ThalamusApp::build_settings_page() {
    auto cfg = miqu::Config::get();
    int rad = btn_radius(cfg);

    m_settings_cards.clear();
    m_settings_inputs.clear();
    m_settings_spinners.clear();
    m_settings_field_labels.clear();
    m_settings_dividers.clear();

    auto page_col = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(2, 6, 8, 10)
        ->spacing(12)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    auto make_section = [&](const std::string& title) {
        auto div = miqu::DividerViewBuilder::create()
            ->label(title)
            ->thickness(1)
            ->inset(2)
            ->color(cfg->colors.outline.with_alpha(0.30f))
            ->build();
        m_settings_dividers.push_back(div);
        page_col->add_view(div, miqu::LayoutParams(kMatchParent, 22));

        auto inner = miqu::LinearLayoutBuilder::create()
            ->orientation(miqu::Orientation::Vertical)
            ->padding(14, 12, 14, 12)
            ->spacing(10)
            ->backgroundColor(miqu::Color::transparent())
            ->build();

        auto card = miqu::CardViewBuilder::create()
            ->style(miqu::CardStyle::Outlined)
            ->backgroundColor(cfg->colors.surface.with_alpha(0.85f))
            ->cornerRadius(card_radius(cfg))
            ->elevation(0)
            ->addView(inner)
            ->build();
        m_settings_cards.push_back(card);
        page_col->add_view(card, miqu::LayoutParams(kMatchParent, kWrapContent));
        return inner;
    };

    auto make_field_label = [&](const std::string& text) {
        auto lbl = miqu::TextViewBuilder::create()
            ->text(text)
            ->caption(true)
            ->textColor(cfg->colors.on_surface_variant)
            ->build();
        m_settings_field_labels.push_back(lbl);
        return lbl;
    };

    auto make_input = [&](const std::string& hint, bool password = false) {
        auto et = miqu::EditTextBuilder::create()
            ->hint(hint)
            ->multiline(false)
            ->padding(9, 6)
            ->backgroundColor(cfg->colors.surface_variant.with_alpha(0.45f))
            ->textColor(cfg->colors.on_surface)
            ->build();
        if (password) et->set_password_mode(true);
        m_settings_inputs.push_back(et);
        return et;
    };

    auto make_preset_spinner = [&](const std::vector<std::string>& items,
                                   const std::string& prompt,
                                   std::function<void(const std::string&)> on_pick) {
        auto sp = miqu::SpinnerBuilder::create()
            ->items(items)
            ->prompt(prompt)
            ->cornerRadius(rad)
            ->textSize(11)
            ->backgroundColor(cfg->colors.surface_variant.with_alpha(0.55f))
            ->textColor(cfg->colors.on_surface)
            ->onItemSelected([on_pick = std::move(on_pick)](int, const std::string& item) {
                if (on_pick && !item.empty()) on_pick(item);
            })
            ->build();
        m_settings_spinners.push_back(sp);
        return sp;
    };

    auto add_field_row = [&](const std::shared_ptr<miqu::LinearLayout>& parent,
                             const std::string& label,
                             const std::shared_ptr<miqu::View>& control,
                             const std::shared_ptr<miqu::View>& accessory = nullptr,
                             int accessory_w = 132) {
        auto row = miqu::LinearLayoutBuilder::create()
            ->orientation(miqu::Orientation::Horizontal)
            ->spacing(8)
            ->gravity(miqu::Gravity::CenterVertical)
            ->backgroundColor(miqu::Color::transparent())
            ->build();
        row->add_view(make_field_label(label), miqu::LayoutParams(108, kWrapContent));
        row->add_view(control, miqu::LayoutParams(0, kWrapContent, 1.0f));
        if (accessory) {
            row->add_view(accessory, miqu::LayoutParams(accessory_w, 30, miqu::Gravity::CenterVertical));
        }
        parent->add_view(row, miqu::LayoutParams(kMatchParent, kWrapContent));
    };

    // 1. AI & Model (managed in MiquSettings → AI & Runtimes → AI Provider)
    auto ai_sec = make_section("AI & Model");
    ai_sec->add_view(
        make_field_label("Managed in MiquSettings → AI & Runtimes → AI Provider (~/.config/miqusettings/ai.conf)."),
        miqu::LayoutParams(kMatchParent, kWrapContent));
    ai_sec->add_view(
        make_field_label("Active: " + m_cfg.model + " · " + m_cfg.endpoint + " (" + m_cfg.ai_source + ")"),
        miqu::LayoutParams(kMatchParent, kWrapContent));
    auto open_settings_btn = miqu::ButtonBuilder::create()
        ->text("Open MiquSettings")
        ->style(miqu::ButtonStyle::Outlined)
        ->cornerRadius(rad)
        ->onClick([]() {
            pid_t pid = ::fork();
            if (pid == 0) {
                ::execlp("miqusettings", "miqusettings", static_cast<char*>(nullptr));
                ::_exit(127);
            }
        })
        ->build();
    open_settings_btn->set_focusable(false);
    ai_sec->add_view(open_settings_btn, miqu::LayoutParams(160, 30));

    // 2. Tools & Languages
    auto tools_sec = make_section("Tools & Languages");
    m_translate_input = make_input("en");
    m_translate_preset_spinner = make_preset_spinner(kTranslatePresets, "Lang", [this](const std::string& picked) {
        if (m_translate_input) m_translate_input->set_text(picked);
    });
    add_field_row(tools_sec, "Translate To", m_translate_input, m_translate_preset_spinner, 96);

    m_ocr_lang_input = make_input("eng (or eng+hin)");
    m_ocr_preset_spinner = make_preset_spinner(kOcrPresets, "OCR Lang", [this](const std::string& picked) {
        if (m_ocr_lang_input) m_ocr_lang_input->set_text(picked);
    });
    add_field_row(tools_sec, "OCR Language", m_ocr_lang_input, m_ocr_preset_spinner, 112);

    m_search_url_input = make_input("https://duckduckgo.com/?q=");
    add_field_row(tools_sec, "Search URL", m_search_url_input);

    // 3. Voice & Location
    auto sys_sec = make_section("Voice & Location");
    auto voice_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(8)
        ->gravity(miqu::Gravity::CenterVertical)
        ->backgroundColor(miqu::Color::transparent())
        ->build();
    voice_row->add_view(make_field_label("Voice Mode"), miqu::LayoutParams(108, kWrapContent));
    auto voice_hint = make_field_label("Enable spoken replies when supported");
    voice_row->add_view(voice_hint, miqu::LayoutParams(0, kWrapContent, 1.0f));
    m_voice_switch = miqu::SwitchBuilder::create()
        ->checked(m_cfg.voice_mode)
        ->build();
    voice_row->add_view(m_voice_switch, miqu::LayoutParams(kWrapContent, kWrapContent, miqu::Gravity::CenterVertical));
    sys_sec->add_view(voice_row, miqu::LayoutParams(kMatchParent, kWrapContent));

    auto loc_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(8)
        ->gravity(miqu::Gravity::CenterVertical)
        ->backgroundColor(miqu::Color::transparent())
        ->build();
    loc_row->add_view(make_field_label("Lat / Lon"), miqu::LayoutParams(108, kWrapContent));
    m_lat_input = make_input("Latitude (e.g. 26.14)");
    m_lon_input = make_input("Longitude (e.g. 91.74)");
    loc_row->add_view(m_lat_input, miqu::LayoutParams(0, kWrapContent, 1.0f));
    loc_row->add_view(m_lon_input, miqu::LayoutParams(0, kWrapContent, 1.0f));
    sys_sec->add_view(loc_row, miqu::LayoutParams(kMatchParent, kWrapContent));

    // Action row
    auto action_row = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Horizontal)
        ->spacing(8)
        ->gravity(miqu::Gravity::End)
        ->padding(0, 4, 0, 2)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    m_cancel_settings_btn = miqu::ButtonBuilder::create()
        ->text("Cancel")
        ->style(miqu::ButtonStyle::Outlined)
        ->cornerRadius(rad)
        ->onClick([this]() { close_settings(); })
        ->build();
    m_cancel_settings_btn->set_focusable(false);
    action_row->add_view(m_cancel_settings_btn, miqu::LayoutParams(92, 32));

    m_save_settings_btn = miqu::ButtonBuilder::create()
        ->text("Save Settings")
        ->style(miqu::ButtonStyle::Primary)
        ->cornerRadius(rad)
        ->onClick([this]() { save_settings_from_fields(); })
        ->build();
    m_save_settings_btn->set_focusable(false);
    action_row->add_view(m_save_settings_btn, miqu::LayoutParams(124, 32));

    page_col->add_view(action_row, miqu::LayoutParams(kMatchParent, kWrapContent));

    m_settings_page = miqu::ScrollViewBuilder::create()
        ->contentView(page_col)
        ->scrollbar(true)
        ->build();
    populate_settings_fields();
}

void ThalamusApp::populate_settings_fields() {
    if (m_endpoint_input) m_endpoint_input->set_text(m_cfg.endpoint);
    if (m_model_input) m_model_input->set_text(m_cfg.model);
    if (m_model_preset_spinner) m_model_preset_spinner->set_selected_index(find_preset_index(kModelPresets, m_cfg.model));
    if (m_apikey_input) m_apikey_input->set_text(m_cfg.api_key);
    if (m_system_input) m_system_input->set_text(m_cfg.system_prompt);
    if (m_max_history_input) m_max_history_input->set_text(std::to_string(m_cfg.max_history));
    if (m_translate_input) m_translate_input->set_text(m_cfg.translate_target);
    if (m_translate_preset_spinner) m_translate_preset_spinner->set_selected_index(find_preset_index(kTranslatePresets, m_cfg.translate_target));
    if (m_ocr_lang_input) m_ocr_lang_input->set_text(m_cfg.ocr_lang);
    if (m_ocr_preset_spinner) m_ocr_preset_spinner->set_selected_index(find_preset_index(kOcrPresets, m_cfg.ocr_lang));
    if (m_search_url_input) m_search_url_input->set_text(m_cfg.search_url);
    if (m_voice_switch) m_voice_switch->set_checked(m_cfg.voice_mode);
    if (m_lat_input) {
        std::ostringstream oss;
        if (m_cfg.has_location) oss << m_cfg.latitude;
        m_lat_input->set_text(oss.str());
    }
    if (m_lon_input) {
        std::ostringstream oss;
        if (m_cfg.has_location) oss << m_cfg.longitude;
        m_lon_input->set_text(oss.str());
    }
}

void ThalamusApp::save_settings_from_fields() {
    if (m_endpoint_input && !m_endpoint_input->get_text().empty()) {
        m_cfg.endpoint = miqu::StringUtils::trim(m_endpoint_input->get_text());
    }
    if (m_model_input && !m_model_input->get_text().empty()) {
        m_cfg.model = miqu::StringUtils::trim(m_model_input->get_text());
    }
    if (m_apikey_input) {
        m_cfg.api_key = miqu::StringUtils::trim(m_apikey_input->get_text());
    }
    if (m_system_input) {
        m_cfg.system_prompt = miqu::StringUtils::trim(m_system_input->get_text());
    }
    if (m_max_history_input) {
        std::string mh = miqu::StringUtils::trim(m_max_history_input->get_text());
        if (!mh.empty()) {
            try {
                m_cfg.max_history = std::clamp(std::stoi(mh), 2, 100);
            } catch (const std::exception& e) { std::fprintf(stderr, "[thalamus_app] Ignored error: %s\n", e.what()); }
        }
    }
    if (m_translate_input) {
        std::string tt = miqu::StringUtils::trim(m_translate_input->get_text());
        if (!tt.empty()) m_cfg.translate_target = tt;
    }
    if (m_ocr_lang_input) {
        std::string ol = miqu::StringUtils::trim(m_ocr_lang_input->get_text());
        if (!ol.empty()) m_cfg.ocr_lang = ol;
    }
    if (m_search_url_input) {
        std::string su = miqu::StringUtils::trim(m_search_url_input->get_text());
        if (!su.empty()) m_cfg.search_url = su;
    }
    if (m_voice_switch) {
        m_cfg.voice_mode = m_voice_switch->is_checked();
    }
    std::string lat_s = m_lat_input ? miqu::StringUtils::trim(m_lat_input->get_text()) : "";
    std::string lon_s = m_lon_input ? miqu::StringUtils::trim(m_lon_input->get_text()) : "";
    if (!lat_s.empty() && !lon_s.empty()) {
        try {
            double lat = std::stod(lat_s);
            double lon = std::stod(lon_s);
            if (lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0) {
                m_cfg.latitude = lat;
                m_cfg.longitude = lon;
                m_cfg.has_location = true;
            }
        } catch (const std::exception& e) { std::fprintf(stderr, "[thalamus_app] Ignored error: %s\n", e.what()); }
    } else {
        m_cfg.has_location = false;
    }

    std::string err;
    if (m_cfg.save(&err)) {
        update_status("Settings saved (0600) • " + m_cfg.model);
        close_settings();
    } else {
        update_status("Failed to save settings: " + err);
    }
}

void ThalamusApp::append_bubble(const std::string& role, const std::string& text,
                                std::shared_ptr<miqu::TextView>* out_body,
                                std::shared_ptr<miqu::TextView>* out_role,
                                std::shared_ptr<miqu::CardView>* out_card) {
    auto cfg = miqu::Config::get();
    if (!cfg || !m_messages_col) return;

    const bool is_user = (role == "user");
    const bool is_system = (role == "system");
    const bool is_muted = (is_system || role == "local" || role == "pending");

    miqu::Color bg = is_user
        ? cfg->colors.primary_container
        : (is_muted ? cfg->colors.surface_variant.with_alpha(0.35f) : cfg->colors.surface);
    miqu::Color fg = is_user ? cfg->colors.on_primary_container : cfg->colors.on_surface;
    miqu::Color role_fg = is_user ? cfg->colors.primary : cfg->colors.on_surface_variant;

    auto inner = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->padding(12, 8, 12, 8)
        ->spacing(3)
        ->backgroundColor(miqu::Color::transparent())
        ->build();

    const int child_w_mode = is_user ? kWrapContent : kMatchParent;

    auto role_lbl = miqu::TextViewBuilder::create()
        ->text(is_user ? "You" : (is_muted ? "Thalamus" : m_cfg.model))
        ->caption(true)
        ->bold(true)
        ->textColor(role_fg)
        ->multiline(true)
        ->wrapMode(miqu::WrapMode::WordChar)
        ->ellipsize(false)
        ->maxLines(0)
        ->build();
    inner->add_view(role_lbl, miqu::LayoutParams(child_w_mode, kWrapContent));

    auto body_lbl = miqu::TextViewBuilder::create()
        ->text(text)
        ->textColor(fg)
        ->textSize(cfg->metrics.font_size)
        ->multiline(true)
        ->wrapMode(miqu::WrapMode::WordChar)
        ->ellipsize(false)
        ->maxLines(0)
        ->lineSpacing(1.2f)
        ->build();
    inner->add_view(body_lbl, miqu::LayoutParams(child_w_mode, kWrapContent));

    auto card = miqu::CardViewBuilder::create()
        ->style(is_muted ? miqu::CardStyle::Outlined : miqu::CardStyle::Filled)
        ->backgroundColor(bg)
        ->cornerRadius(card_radius(cfg))
        ->elevation(0)
        ->addView(inner)
        ->build();

    constexpr int kBubbleGutter = 64;
    miqu::LayoutParams card_params;
    if (is_system) {
        card_params = miqu::LayoutParams(kMatchParent, kWrapContent);
    } else if (is_user) {
        card->set_margin(kBubbleGutter, 0, 0, 0);
        card_params = miqu::LayoutParams(kWrapContent, kWrapContent, miqu::Gravity::End);
    } else {
        card->set_margin(0, 0, kBubbleGutter, 0);
        card_params = miqu::LayoutParams(kMatchParent, kWrapContent, miqu::Gravity::Start);
    }

    m_messages_col->add_view(card, card_params);
    m_bubbles.push_back({role, card, role_lbl, body_lbl});
    if (out_body) *out_body = body_lbl;
    if (out_role) *out_role = role_lbl;
    if (out_card) *out_card = card;

    if (m_scroll) {
        m_scroll->request_scroll_to_view(card.get());
    }
    if (m_window) m_window->schedule_redraw();
}

void ThalamusApp::update_status(const std::string& msg) {
    if (m_status_label) {
        m_status_label->set_text(msg);
    }
}

void ThalamusApp::set_streaming(bool streaming) {
    m_streaming.store(streaming);
    if (m_send_btn) {
        m_send_btn->set_text(streaming ? "Stop" : "Send");
    }
}

void ThalamusApp::cancel_active_stream() {
    m_cancel_flag.store(true);
}

void ThalamusApp::clear_chat() {
    cancel_active_stream();
    if (m_worker.joinable()) m_worker.join();
    m_history.clear();
    m_bubbles.clear();
    if (m_messages_col) m_messages_col->clear_views();
    append_bubble("system", "Conversation cleared.");
    update_status("Ready • " + m_cfg.endpoint);
    set_streaming(false);
}

bool ThalamusApp::is_settings_open() const {
    return m_nav_view && m_nav_view->get_current_tag() == "settings";
}

void ThalamusApp::open_settings() {
    if (!m_nav_view || !m_settings_page) return;
    populate_settings_fields();
    if (m_nav_view->get_current_tag() != "settings") {
        m_nav_view->push(m_settings_page, "Settings", "AI, Tools & Location", "settings");
    }
}

void ThalamusApp::close_settings() {
    if (m_nav_view && m_nav_view->can_go_back()) {
        m_nav_view->pop();
    }
}

void ThalamusApp::toggle_settings(bool force_show) {
    if (force_show || !is_settings_open()) {
        open_settings();
    } else {
        close_settings();
    }
}

void ThalamusApp::handle_ipc_command(const std::string& cmd) {
    if (cmd == "SHOW") {
        if (m_window) m_window->schedule_redraw();
        if (m_input) m_input->set_focused(true);
    } else if (cmd == "OCR") {
        trigger_ocr();
    } else if (cmd == "SETTINGS") {
        toggle_settings(true);
    } else if (cmd.rfind("QUERY:", 0) == 0) {
        submit_query(cmd.substr(6));
    }
}

void ThalamusApp::trigger_ocr() {
    submit_query("ocr");
}

void ThalamusApp::submit_query(const std::string& raw_query) {
    std::string query = miqu::StringUtils::trim(raw_query);
    if (query.empty() || m_streaming.load()) return;

    if (m_input) m_input->set_text("");
    if (m_worker.joinable()) m_worker.join();

    append_bubble("user", query);

    std::shared_ptr<miqu::TextView> reply_lbl;
    std::shared_ptr<miqu::TextView> role_lbl;
    std::shared_ptr<miqu::CardView> reply_card;
    append_bubble("pending", "…", &reply_lbl, &role_lbl, &reply_card);

    m_cancel_flag.store(false);
    set_streaming(true);
    update_status("Routing…");

    ThalamusConfig cfg_copy = m_cfg;
    std::vector<ChatMessage> hist_copy = m_history;
    hist_copy.push_back({"user", query});
    auto alive = m_alive;
    auto engine = m_engine;

    auto set_bubble_role = [this](const std::shared_ptr<miqu::CardView>& card,
                                  const std::shared_ptr<miqu::TextView>& rlbl,
                                  const std::string& new_role,
                                  const std::string& header_text) {
        for (auto& b : m_bubbles) {
            if (b.card == card) {
                b.role = new_role;
                break;
            }
        }
        if (rlbl) rlbl->set_text(header_text);
        if (auto cfg = miqu::Config::get(); cfg && card) {
            bool is_muted = (new_role == "system" || new_role == "local" || new_role == "pending");
            card->set_style(is_muted ? miqu::CardStyle::Outlined : miqu::CardStyle::Filled);
            card->set_background_color(is_muted ? cfg->colors.surface_variant.with_alpha(0.35f) : cfg->colors.surface);
        }
    };

    m_worker = std::thread([this, alive, engine, query, cfg_copy, hist_copy, reply_lbl, role_lbl, reply_card, set_bubble_role]() mutable {
        RouteOutcome route = CommandRouter::route(query, cfg_copy);
        if (!alive || !alive->load() || !engine) return;

        if (route.kind == RouteKind::ClearChat) {
            engine->post([this, alive]() {
                if (!alive || !alive->load()) return;
                clear_chat();
            });
            return;
        }
        if (route.kind == RouteKind::VoiceChanged) {
            bool vs = route.voice_state;
            std::string rep = route.reply;
            std::string src = route.source.empty() ? "Voice" : route.source;
            engine->post([this, alive, vs, rep, src, reply_lbl, role_lbl, reply_card, set_bubble_role]() {
                if (!alive || !alive->load()) return;
                m_cfg.voice_mode = vs;
                set_bubble_role(reply_card, role_lbl, "local", "Thalamus • " + src);
                if (reply_lbl) reply_lbl->set_text(rep);
                set_streaming(false);
                update_status(rep);
                if (m_window) m_window->schedule_redraw();
            });
            return;
        }
        if (route.kind == RouteKind::HandledLocal) {
            std::string rep = route.reply.empty() ? "Done." : route.reply;
            std::string src = route.source.empty() ? "Local" : route.source;
            engine->post([this, alive, rep, src, reply_lbl, role_lbl, reply_card, set_bubble_role]() {
                if (!alive || !alive->load()) return;
                set_bubble_role(reply_card, role_lbl, "local", "Thalamus • " + src);
                if (reply_lbl) reply_lbl->set_text(rep);
                set_streaming(false);
                update_status("Handled locally (" + src + ")");
                if (m_window) m_window->schedule_redraw();
            });
            return;
        }

        // Stream AI completion
        std::string model_label = cfg_copy.model;
        engine->post([this, alive, model_label, role_lbl, reply_card, set_bubble_role]() {
            if (!alive || !alive->load()) return;
            set_bubble_role(reply_card, role_lbl, "assistant", model_label);
            update_status("Streaming from " + model_label + "…");
        });

        auto acc = std::make_shared<std::string>();
        HttpResult res = AiClient::stream_chat(cfg_copy, hist_copy, m_cancel_flag,
            [this, alive, engine, reply_lbl, acc](const std::string& delta) {
                acc->append(delta);
                std::string snapshot = *acc;
                if (!alive || !alive->load()) return;
                engine->post([this, alive, reply_lbl, snapshot = std::move(snapshot)]() {
                    if (!alive || !alive->load()) return;
                    if (reply_lbl) reply_lbl->set_text(snapshot);
                    if (m_scroll && !m_bubbles.empty()) {
                        m_scroll->request_scroll_to_view(m_bubbles.back().card.get());
                    }
                    if (m_window) m_window->schedule_redraw();
                });
            });

        std::string final_text = *acc;
        engine->post([this, alive, query, res, final_text, reply_lbl]() {
            if (!alive || !alive->load()) return;
            set_streaming(false);
            if (!res.ok) {
                std::string msg = final_text.empty()
                    ? ("AI error: " + res.error + "\nTip: start Ollama or configure another endpoint in Settings (Ctrl+,).")
                    : (final_text + "\n[" + res.error + "]");
                if (reply_lbl) reply_lbl->set_text(msg);
                update_status(res.error);
            } else {
                std::string shown = final_text.empty() ? "(Empty response)" : final_text;
                if (reply_lbl) reply_lbl->set_text(shown);
                m_history.push_back({"user", query});
                m_history.push_back({"assistant", shown});
                update_status("Ready • " + m_cfg.model);
            }
            if (m_window) m_window->schedule_redraw();
        });
    });
}

bool ThalamusApp::handle_key_press(const miqu::KeyPressEvent& ev) {
    if (!ev.pressed) return false;
    if (ev.has_ctrl() && (ev.keysym == XKB_KEY_l || ev.keysym == XKB_KEY_L)) {
        clear_chat();
        return true;
    }
    if (ev.has_ctrl() && ev.keysym == XKB_KEY_comma) {
        toggle_settings(false);
        return true;
    }
    if (ev.has_ctrl() && (ev.keysym == XKB_KEY_q || ev.keysym == XKB_KEY_Q)) {
        if (m_engine) m_engine->quit(0);
        return true;
    }
    if (ev.keysym == XKB_KEY_Escape) {
        if (m_streaming.load()) {
            cancel_active_stream();
            return true;
        }
        if (m_nav_view && m_nav_view->can_go_back()) {
            m_nav_view->pop();
            return true;
        }
        if (m_engine) m_engine->quit(0);
        return true;
    }
    return false;
}

void ThalamusApp::sync_theme() {
    auto cfg = miqu::Config::get();
    if (!cfg) return;
    if (m_root) m_root->set_background_color(miqu::Color::transparent());
    if (m_header) m_header->sync_theme();
    miqu::Color div_col = cfg->colors.outline.with_alpha(0.25f);
    if (m_top_divider) m_top_divider->set_color(div_col);
    if (m_bottom_divider) m_bottom_divider->set_color(div_col);
    for (const auto& d : m_settings_dividers) {
        if (d) d->set_color(cfg->colors.outline.with_alpha(0.30f));
    }
    for (const auto& card : m_settings_cards) {
        if (card) card->set_background_color(cfg->colors.surface.with_alpha(0.85f));
    }
    for (const auto& lbl : m_settings_field_labels) {
        if (lbl) lbl->set_text_color(cfg->colors.on_surface_variant);
    }
    if (m_input) {
        m_input->set_background_color(cfg->colors.surface_variant.with_alpha(0.45f));
        m_input->set_text_color(cfg->colors.on_surface);
    }
    for (const auto& et : m_settings_inputs) {
        if (et) {
            et->set_background_color(cfg->colors.surface_variant.with_alpha(0.45f));
            et->set_text_color(cfg->colors.on_surface);
        }
    }
    for (const auto& sp : m_settings_spinners) {
        if (sp) {
            sp->set_background_color(cfg->colors.surface_variant.with_alpha(0.55f));
            sp->set_text_color(cfg->colors.on_surface);
        }
    }
    if (m_status_label) m_status_label->set_text_color(cfg->colors.on_surface_variant);
    for (auto& b : m_bubbles) {
        bool is_user = (b.role == "user");
        bool is_muted = (b.role == "system" || b.role == "local" || b.role == "pending");
        if (b.card) {
            b.card->set_background_color(is_user
                ? cfg->colors.primary_container
                : (is_muted ? cfg->colors.surface_variant.with_alpha(0.35f) : cfg->colors.surface));
        }
        if (b.role_label) b.role_label->set_text_color(is_user ? cfg->colors.primary : cfg->colors.on_surface_variant);
        if (b.body_label) b.body_label->set_text_color(is_user ? cfg->colors.on_primary_container : cfg->colors.on_surface);
    }
    if (m_root) m_root->request_redraw();
}

} // namespace miquthalamus
