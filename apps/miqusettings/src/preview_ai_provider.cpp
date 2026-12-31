#include "miller_view.hpp"
#include "preview_common.hpp"

#include <miqutoolkit/core/string_utils.hpp>

#include <algorithm>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <sys/stat.h>
#include <unistd.h>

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
    const char* xdg = std::getenv("XDG_CONFIG_HOME");
    if (xdg && *xdg) {
        return fs::path(xdg) / "miqusettings" / "ai.conf";
    }
    const char* home = std::getenv("HOME");
    if (home && *home) {
        return fs::path(home) / ".config" / "miqusettings" / "ai.conf";
    }
    return fs::path("/etc/miqusettings/ai.conf");
}

void load_shared_ai(SharedAiState& st) {
    fs::path conf = shared_ai_conf_path();
    std::error_code ec;
    if (!fs::exists(conf, ec)) {
        st.loaded = true;
        return;
    }

    std::ifstream ifs(conf);
    if (!ifs.is_open()) {
        st.loaded = true;
        return;
    }

    std::string section;
    std::string line;
    while (std::getline(ifs, line)) {
        std::string trimmed = StringUtils::trim(line);
        if (trimmed.empty() || trimmed[0] == '#' || trimmed[0] == ';') continue;
        if (trimmed.front() == '[' && trimmed.back() == ']') {
            section = trimmed.substr(1, trimmed.size() - 2);
            std::transform(section.begin(), section.end(), section.begin(),
                [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
            continue;
        }
        auto eq = trimmed.find('=');
        if (eq == std::string::npos) continue;
        std::string k = StringUtils::trim(trimmed.substr(0, eq));
        std::string v = StringUtils::trim(trimmed.substr(eq + 1));
        std::transform(k.begin(), k.end(), k.begin(),
            [](unsigned char c) { return static_cast<char>(std::tolower(c)); });

        if (section == "ai" || section.empty()) {
            try {
                if (k == "endpoint" && !v.empty()) st.endpoint = v;
                else if (k == "model" && !v.empty()) st.model = v;
                else if (k == "api_key") st.api_key = v;
                else if (k == "system_prompt") st.system_prompt = v;
                else if (k == "max_history" && !v.empty()) {
                    st.max_history = std::clamp(std::stoi(v), 2, 100);
                }
            } catch (...) {}
        }
    }
    st.loaded = true;
}

bool save_shared_ai(const SharedAiState& st, std::string* out_err) {
    fs::path conf = shared_ai_conf_path();
    std::error_code ec;
    if (conf.has_parent_path()) {
        fs::create_directories(conf.parent_path(), ec);
        if (ec) {
            if (out_err) *out_err = ec.message();
            return false;
        }
    }

    std::string tmp_path = conf.string() + ".tmp." + std::to_string(::getpid());
    mode_t prev = ::umask(0077);
    std::ofstream ofs(tmp_path, std::ios::binary | std::ios::trunc);
    ::umask(prev);
    if (!ofs.is_open()) {
        if (out_err) *out_err = "Unable to open config file for writing.";
        return false;
    }

    ofs << "# Shared Miqu desktop AI provider configuration\n"
        << "# Managed by miqusettings; read by apps such as miquthalamus.\n\n"
        << "[ai]\n"
        << "endpoint = " << st.endpoint << "\n"
        << "model = " << st.model << "\n"
        << "api_key = " << st.api_key << "\n"
        << "system_prompt = " << st.system_prompt << "\n"
        << "max_history = " << st.max_history << "\n";
    ofs.flush();
    if (!ofs.good()) {
        ofs.close();
        fs::remove(tmp_path, ec);
        if (out_err) *out_err = "Failed flushing config file.";
        return false;
    }
    ofs.close();
    ::chmod(tmp_path.c_str(), 0600);
    fs::rename(tmp_path, conf, ec);
    if (ec) {
        fs::remove(tmp_path, ec);
        if (out_err) *out_err = ec.message();
        return false;
    }
    return true;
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
                    } catch (...) {}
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
