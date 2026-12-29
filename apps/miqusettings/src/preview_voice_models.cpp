#include "miller_view.hpp"
#include "preview_common.hpp"
#include "process_utils.hpp"

#include <cstdlib>
#include <filesystem>
#include <iomanip>
#include <mutex>
#include <sstream>
#include <thread>

namespace fs = std::filesystem;

namespace miqu {

namespace {

struct VoiceModelsUiState {
    std::mutex mutex;
    bool downloading_tts = false;
    bool downloading_stt = false;
    std::string tts_message;
    bool tts_is_error = false;
    std::string stt_message;
    bool stt_is_error = false;
};

VoiceModelsUiState& get_voice_ui_state() {
    static VoiceModelsUiState s;
    return s;
}

std::string default_models_root() {
    const char* xdg = std::getenv("XDG_DATA_HOME");
    if (xdg && *xdg) {
        return std::string(xdg) + "/miqu/models";
    }
    const char* home = std::getenv("HOME");
    if (home && *home) {
        return std::string(home) + "/.local/share/miqu/models";
    }
    return "/usr/share/miqu/models";
}

bool is_tts_installed(const fs::path& dir) {
    return fs::is_regular_file(dir / "model.onnx") &&
           fs::is_regular_file(dir / "voices.bin") &&
           fs::is_regular_file(dir / "tokens.txt") &&
           (fs::is_regular_file(dir / "lexicon-en-us.txt") ||
            fs::is_regular_file(dir / "lexicon.txt"));
}

bool is_stt_installed(const fs::path& dir) {
    return fs::is_regular_file(dir / "encoder_model.ort") &&
           fs::is_regular_file(dir / "decoder_model_merged.ort") &&
           fs::is_regular_file(dir / "tokens.txt");
}

uintmax_t dir_size_bytes(const fs::path& dir) {
    if (!fs::is_directory(dir)) return 0;
    uintmax_t total = 0;
    std::error_code ec;
    for (const auto& entry : fs::recursive_directory_iterator(dir, ec)) {
        if (entry.is_regular_file(ec)) {
            total += entry.file_size(ec);
        }
    }
    return total;
}

std::string format_bytes(uintmax_t bytes) {
    std::ostringstream oss;
    oss << std::fixed << std::setprecision(1);
    if (bytes >= 1024ULL * 1024ULL) {
        oss << (static_cast<double>(bytes) / (1024.0 * 1024.0)) << " MB";
    } else if (bytes >= 1024ULL) {
        oss << (static_cast<double>(bytes) / 1024.0) << " KB";
    } else {
        oss << bytes << " B";
    }
    return oss.str();
}

std::string first_nonempty_line(const std::string& text) {
    std::istringstream iss(text);
    std::string line;
    std::string last;
    while (std::getline(iss, line)) {
        while (!line.empty() && (line.back() == '\r' || line.back() == ' ')) line.pop_back();
        if (!line.empty()) last = line;
    }
    return last;
}

std::string find_fetcher_command() {
    // Prefer installed system helper, falling back to repository-relative path for dev builds.
    if (fs::exists("/usr/bin/miquvoice-fetch-models")) {
        return "/usr/bin/miquvoice-fetch-models";
    }
    return "miquvoice-fetch-models";
}

} // namespace

void MillerView::render_voice_models_preview(
    const std::shared_ptr<SettingItem>& item,
    const std::shared_ptr<Config>& config) {
    if (!item || !config) return;

    const fs::path models_root = default_models_root();
    const fs::path kitten_dir = models_root / "kitten";
    const fs::path moonshine_dir = models_root / "moonshine";

    bool tts_ok = is_tts_installed(kitten_dir);
    bool stt_ok = is_stt_installed(moonshine_dir);
    uintmax_t tts_bytes = tts_ok ? dir_size_bytes(kitten_dir) : 0;
    uintmax_t stt_bytes = stt_ok ? dir_size_bytes(moonshine_dir) : 0;

    bool dl_tts = false;
    bool dl_stt = false;
    std::string tts_msg;
    bool tts_err = false;
    std::string stt_msg;
    bool stt_err = false;
    {
        auto& st = get_voice_ui_state();
        std::lock_guard<std::mutex> lock(st.mutex);
        dl_tts = st.downloading_tts;
        dl_stt = st.downloading_stt;
        tts_msg = st.tts_message;
        tts_err = st.tts_is_error;
        stt_msg = st.stt_message;
        stt_err = st.stt_is_error;
    }

    // 1. Header / Overview Card
    auto hero_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(6)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    hero_card->add_view(TextViewBuilder::create()
        ->text("Voice & AI Models")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());

    hero_card->add_view(TextViewBuilder::create()
        ->text("Local permissive speech models (sherpa-onnx, zero GPL espeak-ng) shared by desktop apps such as Miqu Reader.")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build());

    hero_card->add_view(TextViewBuilder::create()
        ->text("Storage: " + models_root.string())
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.75f))
        ->build());

    add_preview_card(hero_card);

    auto make_model_card = [&](
        bool is_tts,
        const std::string& title,
        const std::string& subtitle,
        const fs::path& dir,
        bool installed,
        uintmax_t bytes,
        bool downloading,
        const std::string& status_msg,
        bool status_err,
        const std::string& flag,
        const std::string& approx_size) {
        auto card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->padding(16, 14)
            ->spacing(8)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        auto top_row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->spacing(10)
            ->build();

        auto left = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(3)
            ->build();

        left->add_view(TextViewBuilder::create()
            ->text(title)
            ->bold(true)
            ->textColor(config->colors.on_surface)
            ->build());

        left->add_view(TextViewBuilder::create()
            ->text(subtitle)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant)
            ->build());

        LayoutParams left_lp;
        left_lp.width = static_cast<int>(LayoutDimension::MatchParent);
        left_lp.height = static_cast<int>(LayoutDimension::WrapContent);
        left_lp.weight = 1.0f;
        left_lp.gravity = Gravity::CenterVertical;
        top_row->add_view(left, left_lp);

        std::string badge = downloading
            ? "Downloading…"
            : (installed ? ("Installed · " + format_bytes(bytes)) : ("Not installed · " + approx_size));
        Color badge_col = downloading
            ? config->colors.primary
            : (installed ? config->colors.primary : config->colors.on_surface_variant.with_alpha(0.7f));
        top_row->add_view(TextViewBuilder::create()
            ->text(badge)
            ->caption(true)
            ->textColor(badge_col)
            ->build());

        card->add_view(top_row);

        card->add_view(TextViewBuilder::create()
            ->text(dir.string())
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.65f))
            ->build());

        if (!status_msg.empty()) {
            card->add_view(TextViewBuilder::create()
                ->text(status_msg)
                ->caption(true)
                ->textColor(status_err ? Color(0.90f, 0.30f, 0.30f, 1.0f) : config->colors.primary)
                ->build());
        }

        auto btn_row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->spacing(8)
            ->build();

        std::weak_ptr<bool> weak_alive = m_alive;
        auto dl_btn = ButtonBuilder::create()
            ->text(downloading ? "Downloading…" : (installed ? "Re-download" : "Download"))
            ->primary(!installed && !downloading)
            ->style((installed || downloading) ? ButtonStyle::Outlined : ButtonStyle::Primary)
            ->padding(14, 5)
            ->cornerRadius(get_btn_radius(config))
            ->onClick([this, weak_alive, is_tts, flag, title]() {
                {
                    auto& st = get_voice_ui_state();
                    std::lock_guard<std::mutex> lock(st.mutex);
                    bool& busy = is_tts ? st.downloading_tts : st.downloading_stt;
                    if (busy) return;
                    busy = true;
                    if (is_tts) {
                        st.tts_message = "Downloading & verifying " + title + "...";
                        st.tts_is_error = false;
                    } else {
                        st.stt_message = "Downloading & verifying " + title + "...";
                        st.stt_is_error = false;
                    }
                }
                rebuild_preview_column();
                notify_state_changed();

                std::thread([this, weak_alive, is_tts, flag, title]() {
                    std::string fetcher = find_fetcher_command();
                    ProcessResult res = exec_capture({fetcher, flag});
                    bool ok = res.ok();
                    std::string detail;
                    if (ok) {
                        detail = title + " installed and verified.";
                    } else if (res.exit_code == -1) {
                        detail = "Helper 'miquvoice-fetch-models' not found. Run sudo ./install.sh first.";
                    } else {
                        std::string err_line = first_nonempty_line(res.stderr_str.empty() ? res.stdout_str : res.stderr_str);
                        detail = err_line.empty() ? ("Download failed (exit " + std::to_string(res.exit_code) + ").") : err_line;
                    }

                    if (auto* eng = AppEngine::instance()) {
                        eng->post([this, weak_alive, is_tts, ok, detail]() {
                            {
                                auto& st = get_voice_ui_state();
                                std::lock_guard<std::mutex> lock(st.mutex);
                                if (is_tts) {
                                    st.downloading_tts = false;
                                    st.tts_message = detail;
                                    st.tts_is_error = !ok;
                                } else {
                                    st.downloading_stt = false;
                                    st.stt_message = detail;
                                    st.stt_is_error = !ok;
                                }
                            }
                            if (auto a = weak_alive.lock(); !a || !*a) return;
                            rebuild_preview_column();
                            notify_state_changed();
                            request_redraw();
                        });
                    } else {
                        auto& st = get_voice_ui_state();
                        std::lock_guard<std::mutex> lock(st.mutex);
                        if (is_tts) {
                            st.downloading_tts = false;
                            st.tts_message = detail;
                            st.tts_is_error = !ok;
                        } else {
                            st.downloading_stt = false;
                            st.stt_message = detail;
                            st.stt_is_error = !ok;
                        }
                    }
                }).detach();
            })
            ->build();
        btn_row->add_view(dl_btn);

        if (installed && !downloading) {
            auto rm_btn = ButtonBuilder::create()
                ->text("Remove")
                ->style(ButtonStyle::Outlined)
                ->padding(14, 5)
                ->cornerRadius(get_btn_radius(config))
                ->onClick([this, is_tts, dir, title]() {
                    std::error_code ec;
                    fs::remove_all(dir, ec);
                    {
                        auto& st = get_voice_ui_state();
                        std::lock_guard<std::mutex> lock(st.mutex);
                        if (is_tts) {
                            st.tts_is_error = static_cast<bool>(ec);
                            st.tts_message = ec ? ("Failed to remove: " + ec.message()) : (title + " removed.");
                        } else {
                            st.stt_is_error = static_cast<bool>(ec);
                            st.stt_message = ec ? ("Failed to remove: " + ec.message()) : (title + " removed.");
                        }
                    }
                    rebuild_preview_column();
                    notify_state_changed();
                    request_redraw();
                })
                ->build();
            btn_row->add_view(rm_btn);
        }

        card->add_view(btn_row);
        add_preview_card(card);
    };

    make_model_card(
        true,
        "KittenTTS micro v0.8",
        "Text-to-Speech (Apache-2.0, English lexicon, no espeak-ng)",
        kitten_dir,
        tts_ok,
        tts_bytes,
        dl_tts,
        tts_msg,
        tts_err,
        "--tts-only",
        "~49 MB"
    );

    make_model_card(
        false,
        "Moonshine Base (English)",
        "Offline Speech-to-Text (MIT, quantized)",
        moonshine_dir,
        stt_ok,
        stt_bytes,
        dl_stt,
        stt_msg,
        stt_err,
        "--stt-only",
        "~135 MB"
    );
}

} // namespace miqu
