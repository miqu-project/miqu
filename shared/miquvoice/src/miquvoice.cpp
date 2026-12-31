#include "miquvoice/miquvoice.hpp"

#include <sherpa-onnx/c-api/c-api.h>

#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <mutex>
#include <string>
#include <vector>

namespace fs = std::filesystem;

namespace miqu::voice {

namespace {

constexpr size_t kMaxTtsChunkChars = 180;

std::string int_under_1000_to_words(int n) {
    static const char* kOnes[] = {
        "", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
        "seventeen", "eighteen", "nineteen"
    };
    static const char* kTens[] = {
        "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
    };
    std::string out;
    if (n >= 100) {
        out += kOnes[n / 100];
        out += " hundred";
        n %= 100;
        if (n > 0) out += ' ';
    }
    if (n >= 20) {
        out += kTens[n / 10];
        n %= 10;
        if (n > 0) {
            out += ' ';
            out += kOnes[n];
        }
    } else if (n > 0) {
        out += kOnes[n];
    }
    return out;
}

std::string digit_by_digit_to_words(const std::string& digits) {
    static const char* kDigits[] = {
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"
    };
    std::string out;
    for (size_t i = 0; i < digits.size(); ++i) {
        if (i > 0) out += ' ';
        out += kDigits[digits[i] - '0'];
    }
    return out;
}

std::string integer_digits_to_words(const std::string& digits) {
    if (digits.empty()) return {};
    if (digits.size() == 1) return digit_by_digit_to_words(digits);
    // Leading zeros (e.g. "02", "05") or 5+ digit numbers (phone numbers, IDs) -> digit by digit.
    if (digits[0] == '0' || digits.size() > 4) {
        return digit_by_digit_to_words(digits);
    }
    int n = std::stoi(digits);
    // Natural pronunciation for years 1900-2099.
    if (digits.size() == 4 && n >= 1900 && n <= 2099) {
        if (n == 2000) return "two thousand";
        if (n < 2000) {
            int rem = n % 100;
            if (rem == 0) return "nineteen hundred";
            if (rem < 10) return "nineteen oh " + int_under_1000_to_words(rem);
            return "nineteen " + int_under_1000_to_words(rem);
        }
        int rem = n % 100;
        if (rem < 10) return "two thousand " + int_under_1000_to_words(rem);
        return "twenty " + int_under_1000_to_words(rem);
    }
    if (n >= 1000) {
        int thousands = n / 1000;
        int rem = n % 1000;
        std::string out = int_under_1000_to_words(thousands) + " thousand";
        if (rem > 0) out += " " + int_under_1000_to_words(rem);
        return out;
    }
    return int_under_1000_to_words(n);
}

std::string normalize_text_for_tts(const std::string& input) {
    std::string out;
    out.reserve(input.size() + input.size() / 4);

    auto append_space_if_needed = [&]() {
        if (!out.empty() && out.back() != ' ' && out.back() != '\n') {
            out += ' ';
        }
    };

    const size_t len = input.size();
    size_t i = 0;
    while (i < len) {
        unsigned char c = static_cast<unsigned char>(input[i]);
        if (c == '\r') {
            if (i + 1 < len && input[i + 1] == '\n') ++i;
            out += '\n';
            ++i;
            continue;
        }
        if (c == '\n') {
            out += '\n';
            ++i;
            continue;
        }
        if ((c == '/' || c == '-') && i > 0 && i + 1 < len &&
            std::isdigit(static_cast<unsigned char>(input[i - 1])) &&
            std::isdigit(static_cast<unsigned char>(input[i + 1]))) {
            append_space_if_needed();
            ++i;
            continue;
        }
        if (std::isdigit(c)) {
            if (!out.empty() && std::isalpha(static_cast<unsigned char>(out.back()))) {
                out += ' ';
            }
            size_t start = i;
            while (i < len && std::isdigit(static_cast<unsigned char>(input[i]))) ++i;
            std::string int_part = input.substr(start, i - start);
            out += integer_digits_to_words(int_part);

            if (i + 1 < len && input[i] == '.' &&
                std::isdigit(static_cast<unsigned char>(input[i + 1]))) {
                ++i; // skip '.'
                size_t frac_start = i;
                while (i < len && std::isdigit(static_cast<unsigned char>(input[i]))) ++i;
                out += " point ";
                out += digit_by_digit_to_words(input.substr(frac_start, i - frac_start));
            }
            if (i < len && input[i] == '%') {
                out += " percent";
                ++i;
            }
            if (i < len && std::isalpha(static_cast<unsigned char>(input[i]))) {
                out += ' ';
            }
            continue;
        }
        if (c == ' ' || c == '\t' || c == '\f' || c == '\v') {
            if (!out.empty() && out.back() != ' ' && out.back() != '\n') {
                out += ' ';
            }
            ++i;
            continue;
        }
        out += static_cast<char>(c);
        ++i;
    }
    return out;
}

std::string trim_copy(const std::string& s) {
    size_t a = 0;
    while (a < s.size() && std::isspace(static_cast<unsigned char>(s[a]))) ++a;
    size_t b = s.size();
    while (b > a && std::isspace(static_cast<unsigned char>(s[b - 1]))) --b;
    return s.substr(a, b - a);
}

bool has_ascii_letter(const std::string& s) {
    for (unsigned char c : s) {
        if (std::isalpha(c)) return true;
    }
    return false;
}

void push_bounded_chunk(std::vector<std::string>& out, const std::string& raw, size_t max_chars) {
    std::string s = trim_copy(raw);
    if (s.empty() || !has_ascii_letter(s)) return;
    if (s.size() <= max_chars) {
        out.push_back(std::move(s));
        return;
    }
    size_t pos = 0;
    while (pos < s.size()) {
        while (pos < s.size() && std::isspace(static_cast<unsigned char>(s[pos]))) ++pos;
        if (pos >= s.size()) break;
        if (s.size() - pos <= max_chars) {
            std::string tail = trim_copy(s.substr(pos));
            if (has_ascii_letter(tail)) out.push_back(std::move(tail));
            break;
        }
        size_t limit = pos + max_chars;
        size_t split = std::string::npos;
        // Prefer clause punctuation (", " or ": ") in the second half of the window.
        for (size_t j = limit; j > pos + max_chars / 3; --j) {
            if ((s[j - 1] == ',' || s[j - 1] == ':') && j < s.size() && s[j] == ' ') {
                split = j;
                break;
            }
        }
        if (split == std::string::npos) {
            for (size_t j = limit; j > pos; --j) {
                if (std::isspace(static_cast<unsigned char>(s[j - 1]))) {
                    split = j - 1;
                    break;
                }
            }
        }
        if (split == std::string::npos || split <= pos) {
            split = limit;
        }
        std::string piece = trim_copy(s.substr(pos, split - pos));
        if (has_ascii_letter(piece)) out.push_back(std::move(piece));
        pos = split;
    }
}

std::vector<std::string> split_for_tts(const std::string& normalized, size_t max_chars) {
    std::vector<std::string> chunks;
    size_t line_start = 0;
    while (line_start <= normalized.size()) {
        size_t nl = normalized.find('\n', line_start);
        std::string line = (nl == std::string::npos)
                ? normalized.substr(line_start)
                : normalized.substr(line_start, nl - line_start);

        std::string cur;
        for (size_t i = 0; i < line.size(); ++i) {
            char ch = line[i];
            cur += ch;
            bool is_sent_end = (ch == '.' || ch == '!' || ch == '?' || ch == ';');
            bool next_is_boundary = (i + 1 >= line.size() ||
                                     std::isspace(static_cast<unsigned char>(line[i + 1])));
            if (is_sent_end && next_is_boundary) {
                push_bounded_chunk(chunks, cur, max_chars);
                cur.clear();
            }
        }
        if (!cur.empty()) {
            push_bounded_chunk(chunks, cur, max_chars);
        }

        if (nl == std::string::npos) break;
        line_start = nl + 1;
    }
    return chunks;
}

std::string find_file_in_dir(const fs::path& dir,
                             const std::vector<std::string>& exact_names,
                             const std::string& prefix = "",
                             const std::string& suffix = "") {
    std::error_code ec;
    if (!fs::is_directory(dir, ec)) return {};
    for (const auto& name : exact_names) {
        fs::path p = dir / name;
        ec.clear();
        if (fs::is_regular_file(p, ec)) return p.string();
    }
    if (!prefix.empty() && !suffix.empty()) {
        ec.clear();
        for (const auto& entry : fs::directory_iterator(dir, ec)) {
            std::error_code fec;
            if (!entry.is_regular_file(fec)) continue;
            std::string fn = entry.path().filename().string();
            if (fn.rfind(prefix, 0) == 0 &&
                fn.size() >= suffix.size() &&
                fn.compare(fn.size() - suffix.size(), suffix.size(), suffix) == 0) {
                return entry.path().string();
            }
        }
    }
    return {};
}

struct SynthCallbackCtx {
    const PcmCallback* cb = nullptr;
    const std::atomic<bool>* stop_flag = nullptr;
    int32_t sample_rate = 24000;
};

int32_t sherpa_progress_trampoline(const float* samples, int32_t n, float /*progress*/, void* arg) {
    auto* ctx = static_cast<SynthCallbackCtx*>(arg);
    if (!ctx || !ctx->stop_flag || ctx->stop_flag->load()) {
        return 0;
    }
    if (ctx->cb && *ctx->cb && samples && n > 0) {
        return (*ctx->cb)(samples, n, ctx->sample_rate) ? 1 : 0;
    }
    return 1;
}

} // namespace

struct VoiceEngine::Impl {
    mutable std::mutex mutex;
    const SherpaOnnxOfflineTts* tts = nullptr;
    int32_t tts_rate = 24000;
    std::atomic<bool> stop_tts_flag{false};

    const SherpaOnnxOfflineRecognizer* offline_recognizer = nullptr;
    std::vector<float> offline_audio;
    bool offline_stream_active = false;

    const SherpaOnnxOnlineRecognizer* recognizer = nullptr;
    const SherpaOnnxOnlineStream* stream = nullptr;
    int32_t stt_rate = 16000;
    static constexpr size_t kMaxOfflineSamples = 16000 * 20;

    void destroy_tts_locked() {
        if (tts) {
            SherpaOnnxDestroyOfflineTts(tts);
            tts = nullptr;
        }
    }

    void destroy_stream_locked() {
        if (stream) {
            SherpaOnnxDestroyOnlineStream(stream);
            stream = nullptr;
        }
    }

    void destroy_stt_locked() {
        destroy_stream_locked();
        offline_audio.clear();
        offline_stream_active = false;
        if (offline_recognizer) {
            SherpaOnnxDestroyOfflineRecognizer(offline_recognizer);
            offline_recognizer = nullptr;
        }
        if (recognizer) {
            SherpaOnnxDestroyOnlineRecognizer(recognizer);
            recognizer = nullptr;
        }
    }
};

VoiceEngine::VoiceEngine() : m_impl(std::make_unique<Impl>()) {}

VoiceEngine::~VoiceEngine() {
    stop_tts();
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->destroy_tts_locked();
    m_impl->destroy_stt_locked();
}

std::string VoiceEngine::default_models_root() {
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

bool VoiceEngine::load_tts(const TtsConfig& config, std::string* out_error) {
    fs::path dir(config.model_dir);
    std::string model = find_file_in_dir(dir, {"model.onnx", "model.int8.onnx"});
    std::string voices = find_file_in_dir(dir, {"voices.bin"});
    std::string tokens = find_file_in_dir(dir, {"tokens.txt"});
    std::string lexicon = find_file_in_dir(dir, {"lexicon-en-us.txt", "lexicon.txt"});

    if (model.empty() || voices.empty() || tokens.empty() || lexicon.empty()) {
        if (out_error) {
            *out_error = "Missing KittenTTS model files in " + config.model_dir +
                         " (need model.onnx, voices.bin, tokens.txt, lexicon-en-us.txt)";
        }
        return false;
    }

    SherpaOnnxOfflineTtsConfig cfg{};
    std::memset(&cfg, 0, sizeof(cfg));
    cfg.model.kitten.model = model.c_str();
    cfg.model.kitten.voices = voices.c_str();
    cfg.model.kitten.tokens = tokens.c_str();
    cfg.model.kitten.lexicon = lexicon.c_str();
    cfg.model.kitten.length_scale = 1.0f;
    cfg.model.num_threads = std::max(1, config.num_threads);
    cfg.model.provider = "cpu";
    cfg.max_num_sentences = 1;
    cfg.silence_scale = 0.2f;

    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->destroy_tts_locked();
    m_impl->tts = SherpaOnnxCreateOfflineTts(&cfg);
    if (!m_impl->tts) {
        if (out_error) *out_error = "Failed to initialize sherpa-onnx KittenTTS";
        return false;
    }
    m_impl->tts_rate = SherpaOnnxOfflineTtsSampleRate(m_impl->tts);
    return true;
}

void VoiceEngine::unload_tts() {
    stop_tts();
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->destroy_tts_locked();
}

bool VoiceEngine::is_tts_loaded() const {
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    return m_impl->tts != nullptr;
}

int32_t VoiceEngine::tts_sample_rate() const {
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    return m_impl->tts_rate;
}

bool VoiceEngine::synthesize(const std::string& text,
                             float speed,
                             int32_t speaker_id,
                             const PcmCallback& on_chunk,
                             std::string* out_error) {
    if (text.empty()) return false;

    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->stop_tts_flag.store(false);
    if (!m_impl->tts) {
        if (out_error) *out_error = "TTS model is not loaded";
        return false;
    }

    SherpaOnnxGenerationConfig gen_cfg{};
    std::memset(&gen_cfg, 0, sizeof(gen_cfg));
    gen_cfg.speed = speed > 0.1f ? speed : 1.0f;
    gen_cfg.sid = speaker_id;
    gen_cfg.silence_scale = 0.2f;

    SynthCallbackCtx ctx;
    ctx.cb = &on_chunk;
    ctx.stop_flag = &m_impl->stop_tts_flag;
    ctx.sample_rate = m_impl->tts_rate;

    // Normalize digits/dates into English words and split into <=180-char chunks so
    // KittenTTS never hits its BERT max sequence length (/bert/Expand crash) or skips numbers.
    const std::string normalized = normalize_text_for_tts(text);
    const std::vector<std::string> chunks = split_for_tts(normalized, kMaxTtsChunkChars);
    for (const std::string& chunk : chunks) {
        if (m_impl->stop_tts_flag.load()) {
            break;
        }
        const SherpaOnnxGeneratedAudio* audio = SherpaOnnxOfflineTtsGenerateWithConfig(
            m_impl->tts, chunk.c_str(), &gen_cfg, &sherpa_progress_trampoline, &ctx);
        if (audio) {
            SherpaOnnxDestroyOfflineTtsGeneratedAudio(audio);
        }
    }
    return !m_impl->stop_tts_flag.load();
}

void VoiceEngine::stop_tts() {
    m_impl->stop_tts_flag.store(true);
}

bool VoiceEngine::load_stt(const SttConfig& config, std::string* out_error) {
    fs::path dir(config.model_dir);
    std::string tokens = find_file_in_dir(dir, {"tokens.txt"});

    // Prefer Moonshine Base (MIT offline recognizer), matching Android MiquVoiceService.
    std::string ms_encoder = find_file_in_dir(dir, {"encoder_model.ort", "encoder_model.onnx"});
    std::string ms_merged_decoder = find_file_in_dir(dir, {"decoder_model_merged.ort", "decoder_model_merged.onnx"});
    if (!ms_encoder.empty() && !ms_merged_decoder.empty() && !tokens.empty()) {
        SherpaOnnxOfflineRecognizerConfig cfg{};
        std::memset(&cfg, 0, sizeof(cfg));
        cfg.feat_config.sample_rate = config.sample_rate;
        cfg.feat_config.feature_dim = 80;
        cfg.model_config.moonshine.encoder = ms_encoder.c_str();
        cfg.model_config.moonshine.merged_decoder = ms_merged_decoder.c_str();
        cfg.model_config.tokens = tokens.c_str();
        cfg.model_config.num_threads = std::max(1, config.num_threads);
        cfg.model_config.provider = "cpu";
        cfg.decoding_method = "greedy_search";

        std::lock_guard<std::mutex> lock(m_impl->mutex);
        m_impl->destroy_stt_locked();
        m_impl->offline_recognizer = SherpaOnnxCreateOfflineRecognizer(&cfg);
        if (!m_impl->offline_recognizer) {
            if (out_error) *out_error = "Failed to initialize sherpa-onnx Moonshine recognizer";
            return false;
        }
        m_impl->stt_rate = config.sample_rate;
        return true;
    }

    // Fallback: streaming Zipformer transducer.
    std::string encoder = find_file_in_dir(dir, {"encoder.onnx"}, "encoder", ".onnx");
    std::string decoder = find_file_in_dir(dir, {"decoder.onnx"}, "decoder", ".onnx");
    std::string joiner = find_file_in_dir(dir, {"joiner.onnx"}, "joiner", ".onnx");

    if (encoder.empty() || decoder.empty() || joiner.empty() || tokens.empty()) {
        if (out_error) {
            *out_error = "Missing STT model files in " + config.model_dir +
                         " (need Moonshine encoder_model.ort + decoder_model_merged.ort + tokens.txt, "
                         "or Zipformer encoder*.onnx + decoder*.onnx + joiner*.onnx + tokens.txt)";
        }
        return false;
    }

    SherpaOnnxOnlineRecognizerConfig cfg{};
    std::memset(&cfg, 0, sizeof(cfg));
    cfg.feat_config.sample_rate = config.sample_rate;
    cfg.feat_config.feature_dim = 80;
    cfg.model_config.transducer.encoder = encoder.c_str();
    cfg.model_config.transducer.decoder = decoder.c_str();
    cfg.model_config.transducer.joiner = joiner.c_str();
    cfg.model_config.tokens = tokens.c_str();
    cfg.model_config.num_threads = std::max(1, config.num_threads);
    cfg.model_config.provider = "cpu";
    cfg.decoding_method = "greedy_search";
    cfg.enable_endpoint = config.enable_endpoint ? 1 : 0;
    cfg.rule1_min_trailing_silence = 2.4f;
    cfg.rule2_min_trailing_silence = 1.2f;
    cfg.rule3_min_utterance_length = 20.0f;

    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->destroy_stt_locked();
    m_impl->recognizer = SherpaOnnxCreateOnlineRecognizer(&cfg);
    if (!m_impl->recognizer) {
        if (out_error) *out_error = "Failed to initialize sherpa-onnx streaming recognizer";
        return false;
    }
    m_impl->stt_rate = config.sample_rate;
    return true;
}

void VoiceEngine::unload_stt() {
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->destroy_stt_locked();
}

bool VoiceEngine::is_stt_loaded() const {
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    return m_impl->offline_recognizer != nullptr || m_impl->recognizer != nullptr;
}

void VoiceEngine::start_stt_stream() {
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    m_impl->destroy_stream_locked();
    m_impl->offline_audio.clear();
    m_impl->offline_stream_active = false;
    if (m_impl->offline_recognizer) {
        m_impl->offline_stream_active = true;
    } else if (m_impl->recognizer) {
        m_impl->stream = SherpaOnnxCreateOnlineStream(m_impl->recognizer);
    }
}

std::pair<std::string, bool> VoiceEngine::push_stt_audio(const float* samples, int32_t count) {
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    if (!samples || count <= 0) {
        return {{}, false};
    }

    if (m_impl->offline_recognizer && m_impl->offline_stream_active) {
        const size_t max_samples = std::max<size_t>(
            Impl::kMaxOfflineSamples, static_cast<size_t>(std::max(1, m_impl->stt_rate)) * 20);
        size_t avail = m_impl->offline_audio.size() < max_samples
                ? max_samples - m_impl->offline_audio.size()
                : 0;
        size_t take = std::min(avail, static_cast<size_t>(count));
        if (take > 0) {
            m_impl->offline_audio.insert(m_impl->offline_audio.end(), samples, samples + take);
        }
        return {{}, m_impl->offline_audio.size() >= max_samples};
    }

    if (!m_impl->recognizer || !m_impl->stream) {
        return {{}, false};
    }

    SherpaOnnxOnlineStreamAcceptWaveform(m_impl->stream, m_impl->stt_rate, samples, count);
    while (SherpaOnnxIsOnlineStreamReady(m_impl->recognizer, m_impl->stream)) {
        SherpaOnnxDecodeOnlineStream(m_impl->recognizer, m_impl->stream);
    }

    const SherpaOnnxOnlineRecognizerResult* r =
        SherpaOnnxGetOnlineStreamResult(m_impl->recognizer, m_impl->stream);
    std::string text = (r && r->text) ? r->text : "";
    if (r) SherpaOnnxDestroyOnlineRecognizerResult(r);

    bool endpoint = SherpaOnnxOnlineStreamIsEndpoint(m_impl->recognizer, m_impl->stream) != 0;
    if (endpoint) {
        SherpaOnnxOnlineStreamReset(m_impl->recognizer, m_impl->stream);
    }
    return {text, endpoint};
}

std::string VoiceEngine::finish_stt_stream() {
    std::lock_guard<std::mutex> lock(m_impl->mutex);
    if (m_impl->offline_recognizer && m_impl->offline_stream_active) {
        std::string text;
        if (!m_impl->offline_audio.empty()) {
            const SherpaOnnxOfflineStream* st =
                SherpaOnnxCreateOfflineStream(m_impl->offline_recognizer);
            if (st) {
                SherpaOnnxAcceptWaveformOffline(
                    st, m_impl->stt_rate,
                    m_impl->offline_audio.data(),
                    static_cast<int32_t>(m_impl->offline_audio.size()));
                SherpaOnnxDecodeOfflineStream(m_impl->offline_recognizer, st);
                const SherpaOnnxOfflineRecognizerResult* r =
                    SherpaOnnxGetOfflineStreamResult(st);
                if (r && r->text) {
                    text = r->text;
                }
                if (r) SherpaOnnxDestroyOfflineRecognizerResult(r);
                SherpaOnnxDestroyOfflineStream(st);
            }
        }
        m_impl->offline_audio.clear();
        m_impl->offline_stream_active = false;
        return text;
    }

    if (!m_impl->recognizer || !m_impl->stream) return {};

    SherpaOnnxOnlineStreamInputFinished(m_impl->stream);
    while (SherpaOnnxIsOnlineStreamReady(m_impl->recognizer, m_impl->stream)) {
        SherpaOnnxDecodeOnlineStream(m_impl->recognizer, m_impl->stream);
    }
    const SherpaOnnxOnlineRecognizerResult* r =
        SherpaOnnxGetOnlineStreamResult(m_impl->recognizer, m_impl->stream);
    std::string text = (r && r->text) ? r->text : "";
    if (r) SherpaOnnxDestroyOnlineRecognizerResult(r);
    m_impl->destroy_stream_locked();
    return text;
}

} // namespace miqu::voice
