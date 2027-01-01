#include "miller_view.hpp"
#include "preview_common.hpp"
#include <miquproc/process_utils.hpp>

#include <cstdlib>
#include <filesystem>
#include <iomanip>
#include <mutex>
#include <sstream>
#include <thread>
#include <unistd.h>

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
                    miquproc::ProcessResult res = miquproc::exec_capture({fetcher, flag});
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

namespace {

std::string find_executable_in_path(const std::string& name) {
    const char* path_env = std::getenv("PATH");
    if (!path_env || !*path_env) return "";
    std::istringstream iss(path_env);
    std::string dir;
    std::error_code ec;
    while (std::getline(iss, dir, ':')) {
        if (dir.empty()) continue;
        fs::path cand = fs::path(dir) / name;
        if (fs::is_regular_file(cand, ec) && ::access(cand.c_str(), X_OK) == 0) {
            return cand.string();
        }
    }
    return "";
}

std::string find_onnxruntime_so() {
    const char* candidates[] = {
        "/usr/lib/libonnxruntime.so",
        "/usr/lib64/libonnxruntime.so",
        "/usr/local/lib/libonnxruntime.so",
        "/usr/local/lib64/libonnxruntime.so",
        "shared/crossplatform/miquonnx/third_party/linux-x64/lib/libonnxruntime.so",
        "shared/crossplatform/miquvoice/third_party/sherpa-onnx/linux-x64/lib/libonnxruntime.so",
    };
    std::error_code ec;
    for (const char* p : candidates) {
        if (fs::is_regular_file(p, ec)) {
            return std::string(p);
        }
    }
    return "";
}

} // namespace

void MillerView::render_onnx_runtime_preview(
    const std::shared_ptr<SettingItem>& item,
    const std::shared_ptr<Config>& config) {
    if (!item || !config) return;

    const std::string ort_path = find_onnxruntime_so();
    const bool ort_ok = !ort_path.empty();
    uintmax_t ort_bytes = 0;
    if (ort_ok) {
        std::error_code ec;
        ort_bytes = fs::file_size(ort_path, ec);
    }

    const fs::path user_models = default_models_root();
    const fs::path sys_models = "/usr/share/miqu/models";
    std::error_code ec;
    bool user_models_exists = fs::is_directory(user_models, ec);
    bool sys_models_exists = fs::is_directory(sys_models, ec);

    auto hero = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(6)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    hero->add_view(TextViewBuilder::create()
        ->text("ONNX Runtime")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());

    hero->add_view(TextViewBuilder::create()
        ->text("Shared local inference runtime (miqu/shared/crossplatform/miquonnx) used by miquvoice and future desktop apps such as recitation.")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build());

    hero->add_view(TextViewBuilder::create()
        ->text(ort_ok
            ? ("Status: Available · " + format_bytes(ort_bytes))
            : "Status: Not found — run ./install.sh or shared/crossplatform/miquvoice/fetch_sherpa.sh linux-x64")
        ->caption(true)
        ->textColor(ort_ok ? config->colors.primary : Color(0.90f, 0.30f, 0.30f, 1.0f))
        ->build());

    if (ort_ok) {
        hero->add_view(TextViewBuilder::create()
            ->text("Library: " + ort_path)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.75f))
            ->build());
    }

    add_preview_card(hero);

    auto paths_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(6)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    paths_card->add_view(TextViewBuilder::create()
        ->text("Shared Model Search Paths")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());

    paths_card->add_view(TextViewBuilder::create()
        ->text("User: " + user_models.string() + (user_models_exists ? " (exists)" : " (not created yet)"))
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build());

    paths_card->add_view(TextViewBuilder::create()
        ->text("System fallback: " + sys_models.string() + (sys_models_exists ? " (exists)" : " (not present)"))
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.75f))
        ->build());

    paths_card->add_view(TextViewBuilder::create()
        ->text("Note: Unlike Tesseract, ONNX Runtime is pinned alongside sherpa-onnx to avoid ABI mismatches across apps.")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build());

    add_preview_card(paths_card);

    // Installed direct-ONNX app model card: Recitation MiniLM
    const fs::path rec_user_dir = user_models / "recitation";
    const fs::path rec_sys_dir = sys_models / "recitation";
    auto is_rec_model_present = [](const fs::path& d) {
        std::error_code lec;
        return fs::is_regular_file(d / "model_int8.onnx", lec) &&
               fs::is_regular_file(d / "vocab.txt", lec);
    };
    fs::path rec_dir = is_rec_model_present(rec_user_dir)
        ? rec_user_dir
        : (is_rec_model_present(rec_sys_dir) ? rec_sys_dir : fs::path{});
    bool rec_ok = !rec_dir.empty();
    uintmax_t rec_bytes = rec_ok ? dir_size_bytes(rec_dir) : 0;

    auto rec_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(6)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto rec_top = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(10)
        ->build();
    auto rec_left = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(3)
        ->build();
    rec_left->add_view(TextViewBuilder::create()
        ->text("Recitation MiniLM (int8)")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());
    rec_left->add_view(TextViewBuilder::create()
        ->text("Offline semantic search embeddings for Miqu Recitation (model_int8.onnx + vocab.txt)")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build());
    LayoutParams rec_lp;
    rec_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    rec_lp.height = static_cast<int>(LayoutDimension::WrapContent);
    rec_lp.weight = 1.0f;
    rec_lp.gravity = Gravity::CenterVertical;
    rec_top->add_view(rec_left, rec_lp);
    rec_top->add_view(TextViewBuilder::create()
        ->text(rec_ok ? ("Installed · " + format_bytes(rec_bytes)) : "Not installed · ~22 MB")
        ->caption(true)
        ->textColor(rec_ok ? config->colors.primary : config->colors.on_surface_variant.with_alpha(0.7f))
        ->build());
    rec_card->add_view(rec_top);

    rec_card->add_view(TextViewBuilder::create()
        ->text(rec_ok
            ? rec_dir.string()
            : ("Expected at " + rec_user_dir.string() + " (or " + rec_sys_dir.string() + ")"))
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.65f))
        ->build());

    add_preview_card(rec_card);
}

void MillerView::render_ocr_check_preview(
    const std::shared_ptr<SettingItem>& item,
    const std::shared_ptr<Config>& config) {
    if (!item || !config) return;

    const std::string tess_path = find_executable_in_path("tesseract");
    const bool tess_ok = !tess_path.empty();
    std::string version_line;
    std::string langs_summary;

    if (tess_ok) {
        miquproc::ProcessResult ver = miquproc::exec_capture({tess_path, "--version"});
        std::string raw_ver = ver.stdout_str.empty() ? ver.stderr_str : ver.stdout_str;
        std::istringstream viss(raw_ver);
        std::getline(viss, version_line);
        while (!version_line.empty() && (version_line.back() == '\r' || version_line.back() == ' ')) {
            version_line.pop_back();
        }

        miquproc::ProcessResult langs = miquproc::exec_capture({tess_path, "--list-langs"});
        if (langs.ok()) {
            std::istringstream liss(langs.stdout_str);
            std::string line;
            std::string joined;
            while (std::getline(liss, line)) {
                line = StringUtils::trim(line);
                if (line.empty()) continue;
                if (line.find("List of available languages") != std::string::npos) continue;
                if (!joined.empty()) joined += ", ";
                joined += line;
            }
            langs_summary = joined.empty() ? "None found" : joined;
        }
    }

    const std::string miqushot_path = find_executable_in_path("miqushot");
    const std::string grim_path = find_executable_in_path("grim");
    const std::string slurp_path = find_executable_in_path("slurp");
    const bool capture_ok = !miqushot_path.empty() || (!grim_path.empty() && !slurp_path.empty());

    auto hero = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(6)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    hero->add_view(TextViewBuilder::create()
        ->text("OCR (Tesseract)")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());

    hero->add_view(TextViewBuilder::create()
        ->text("Desktop apps use the system Tesseract package directly — no Miqu OCR daemon or duplicate tessdata required.")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build());

    hero->add_view(TextViewBuilder::create()
        ->text(tess_ok
            ? ("Installed: " + (version_line.empty() ? tess_path : version_line))
            : "Not installed — install 'tesseract' and language data using your package manager.")
        ->caption(true)
        ->textColor(tess_ok ? config->colors.primary : Color(0.90f, 0.30f, 0.30f, 1.0f))
        ->build());

    if (tess_ok) {
        hero->add_view(TextViewBuilder::create()
            ->text("Binary: " + tess_path)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.75f))
            ->build());
        if (!langs_summary.empty()) {
            hero->add_view(TextViewBuilder::create()
                ->text("Languages: " + langs_summary)
                ->caption(true)
                ->textColor(config->colors.on_surface_variant)
                ->build());
        }
    } else {
        hero->add_view(TextViewBuilder::create()
            ->text("Example: sudo pacman -S tesseract tesseract-data-eng  |  sudo apt install tesseract-ocr")
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.8f))
            ->build());
    }

    auto refresh_btn = ButtonBuilder::create()
        ->text("Re-check")
        ->style(ButtonStyle::Outlined)
        ->padding(14, 5)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this]() {
            rebuild_preview_column();
            notify_state_changed();
            request_redraw();
        })
        ->build();
    hero->add_view(refresh_btn);

    add_preview_card(hero);

    auto cap_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(6)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    cap_card->add_view(TextViewBuilder::create()
        ->text("Screen Region Capture")
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build());

    std::string cap_status;
    if (!miqushot_path.empty()) {
        cap_status = "Ready via miqushot (" + miqushot_path + ")";
    } else if (!grim_path.empty() && !slurp_path.empty()) {
        cap_status = "Ready via grim + slurp";
    } else {
        cap_status = "Missing — install 'miqushot' or 'grim' + 'slurp' for screen region OCR.";
    }
    cap_card->add_view(TextViewBuilder::create()
        ->text(cap_status)
        ->caption(true)
        ->textColor(capture_ok ? config->colors.primary : config->colors.on_surface_variant)
        ->build());

    add_preview_card(cap_card);
}

} // namespace miqu
