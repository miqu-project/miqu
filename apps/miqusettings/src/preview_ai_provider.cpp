#include "miller_view.hpp"
#include <cstdio>
#include "preview_common.hpp"

#include <miquai/miquai.hpp>
#include <miquproc/process_utils.hpp>

#include <algorithm>
#include <filesystem>
#include <mutex>
#include <sstream>

namespace fs = std::filesystem;

namespace miqu {

namespace {

struct SharedAiState {
    bool loaded = false;
    std::string endpoint = "http://127.0.0.1:11434/v1/chat/completions";
    std::string model = "llama3.2";
    std::string api_key;
    std::string system_prompt = "You are Thalamus, a concise, accurate, privacy-first desktop assistant in the Miqu Desktop Ecosystem.";
    int max_history = 20;
    std::string status_msg;
    bool status_err = false;
    std::mutex mutex;
};

SharedAiState& get_ai_state() {
    static SharedAiState s;
    return s;
}

fs::path shared_ai_conf_path() {
    return miquai::shared_config_path();
}

void load_shared_ai(SharedAiState& st) {
    miquai::AiConfig cfg;
    if (miquai::load_config(cfg)) {
        if (!cfg.endpoint.empty()) st.endpoint = cfg.endpoint;
        if (!cfg.model.empty()) st.model = cfg.model;
        st.api_key = cfg.api_key;
        if (!cfg.system_prompt.empty()) st.system_prompt = cfg.system_prompt;
        st.max_history = std::clamp(cfg.max_history, 2, 100);
    }
    st.loaded = true;
}

bool save_shared_ai(const SharedAiState& st, std::string* out_err) {
    std::ostringstream oss;
    oss << "# Shared Miqu desktop AI provider configuration\n"
        << "# Managed by miqusettings; read by apps such as miquthalamus.\n\n"
        << "[ai]\n"
        << "endpoint = " << st.endpoint << "\n"
        << "model = " << st.model << "\n"
        << "api_key = " << st.api_key << "\n"
        << "system_prompt = " << st.system_prompt << "\n"
        << "max_history = " << st.max_history << "\n";
    // miquproc::atomic_write_file uses mkstemp (0600 permissions) + fsync + rename.
    return miquproc::atomic_write_file(shared_ai_conf_path().string(), oss.str(), out_err);
}

} // namespace

void MillerView::render_ai_provider_preview(
    const std::shared_ptr<SettingItem>& item,
    const std::shared_ptr<Config>& config) {
    if (!item || !config) return;

    std::string endpoint;
    std::string model;
    std::string api_key;
    std::string system_prompt;
    int max_history = 20;
    std::string status_msg;
    bool status_err = false;
    {
        auto& st = get_ai_state();
        std::lock_guard<std::mutex> lock(st.mutex);
        if (!st.loaded) {
            load_shared_ai(st);
        }
        endpoint = st.endpoint;
        model = st.model;
        api_key = st.api_key;
        system_prompt = st.system_prompt;
        max_history = st.max_history;
        status_msg = st.status_msg;
        status_err = st.status_err;
    }

    const fs::path conf_path = shared_ai_conf_path();

    // 1. Overview card
    auto hero = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(6)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    hero->add_view(TextViewBuilder::create()
        ->text("AI Provider")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());

    hero->add_view(TextViewBuilder::create()
        ->text("Shared OpenAI-compatible endpoint & credentials used by desktop apps such as MiquThalamus and future AI actions.")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build());

    hero->add_view(TextViewBuilder::create()
        ->text("Config: " + conf_path.string() + " (mode 0600)")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.75f))
        ->build());

    hero->add_view(TextViewBuilder::create()
        ->text("Active: " + model + " · " + endpoint)
        ->caption(true)
        ->textColor(config->colors.primary)
        ->build());

    add_preview_card(hero);

    // 2. Presets + Form card
    auto form = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(10)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    form->add_view(TextViewBuilder::create()
        ->text("Endpoint & Credentials")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());

    auto endpoint_edit = EditTextBuilder::create()
        ->hint("http://127.0.0.1:11434/v1/chat/completions")
        ->text(endpoint)
        ->build();
    auto model_edit = EditTextBuilder::create()
        ->hint("llama3.2")
        ->text(model)
        ->build();
    auto key_edit = EditTextBuilder::create()
        ->hint("Optional for local (or env MIQUTHALAMUS_API_KEY)")
        ->text(api_key)
        ->build();
    auto sys_edit = EditTextBuilder::create()
        ->hint("System prompt")
        ->text(system_prompt)
        ->build();
    auto hist_edit = EditTextBuilder::create()
        ->hint("20 (2–100)")
        ->text(std::to_string(max_history))
        ->build();

    // Quick preset row
    auto presets_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(6)
        ->build();
    struct Preset { const char* name; const char* url; const char* mdl; };
    const Preset presets[] = {
        {"Local Ollama", "http://127.0.0.1:11434/v1/chat/completions", "llama3.2"},
        {"OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini"},
        {"Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "gemini-2.5-flash"},
        {"Mistral", "https://api.mistral.ai/v1/chat/completions", "mistral-small-latest"},
    };
    for (const auto& pr : presets) {
        std::string u = pr.url;
        std::string m = pr.mdl;
        auto b = ButtonBuilder::create()
            ->text(pr.name)
            ->style(ButtonStyle::Outlined)
            ->padding(10, 4)
            ->cornerRadius(get_btn_radius(config))
            ->onClick([endpoint_edit, model_edit, u, m]() {
                endpoint_edit->set_text(u);
                model_edit->set_text(m);
            })
            ->build();
        presets_row->add_view(b);
    }
    form->add_view(presets_row);

    form->add_view(TextViewBuilder::create()->text("Endpoint URL")->caption(true)->textColor(config->colors.on_surface_variant)->build());
    form->add_view(endpoint_edit);
    form->add_view(TextViewBuilder::create()->text("Model")->caption(true)->textColor(config->colors.on_surface_variant)->build());
    form->add_view(model_edit);
    form->add_view(TextViewBuilder::create()->text("API Key")->caption(true)->textColor(config->colors.on_surface_variant)->build());
    form->add_view(key_edit);
    form->add_view(TextViewBuilder::create()->text("System Prompt")->caption(true)->textColor(config->colors.on_surface_variant)->build());
    form->add_view(sys_edit);
    form->add_view(TextViewBuilder::create()->text("Max History (2–100)")->caption(true)->textColor(config->colors.on_surface_variant)->build());
    form->add_view(hist_edit);

    if (!status_msg.empty()) {
        form->add_view(TextViewBuilder::create()
            ->text(status_msg)
            ->caption(true)
            ->textColor(status_err ? Color(0.90f, 0.30f, 0.30f, 1.0f) : config->colors.primary)
            ->build());
    }

    auto save_btn = ButtonBuilder::create()
        ->text("Save AI Settings")
        ->primary(true)
        ->style(ButtonStyle::Primary)
        ->padding(14, 5)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, endpoint_edit, model_edit, key_edit, sys_edit, hist_edit]() {
            auto& st = get_ai_state();
            {
                std::lock_guard<std::mutex> lock(st.mutex);
                std::string ep = StringUtils::trim(endpoint_edit->get_text());
                std::string mdl = StringUtils::trim(model_edit->get_text());
                if (!ep.empty()) st.endpoint = ep;
                if (!mdl.empty()) st.model = mdl;
                st.api_key = StringUtils::trim(key_edit->get_text());
                st.system_prompt = StringUtils::trim(sys_edit->get_text());
                std::string mh = StringUtils::trim(hist_edit->get_text());
                if (!mh.empty()) {
                    try {
                        st.max_history = std::clamp(std::stoi(mh), 2, 100);
                    } catch (const std::exception& e) { std::fprintf(stderr, "[preview_ai_provider] Ignored error: %s\n", e.what()); }
                }
                std::string err;
                if (save_shared_ai(st, &err)) {
                    st.status_msg = "Saved shared AI settings to " + shared_ai_conf_path().string();
                    st.status_err = false;
                } else {
                    st.status_msg = "Failed to save: " + err;
                    st.status_err = true;
                }
            }
            rebuild_preview_column();
            notify_state_changed();
            request_redraw();
        })
        ->build();
    form->add_view(save_btn);
    add_preview_card(form);
}

} // namespace miqu
