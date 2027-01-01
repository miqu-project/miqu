#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace miqu::voice {

struct TtsConfig {
    std::string model_dir;   // Expected: model.onnx, voices.bin, tokens.txt, lexicon-en-us.txt (or lexicon.txt)
    int32_t speaker_id = 0;
    float speed = 1.0f;
    int32_t num_threads = 2;
};

struct SttConfig {
    std::string model_dir;   // Moonshine Base (encoder_model.ort, decoder_model_merged.ort, tokens.txt) or Zipformer
    int32_t sample_rate = 16000;
    int32_t num_threads = 2;
    bool enable_endpoint = true;
};

/// Callback receiving mono float32 PCM samples in [-1, 1]. Return false to cancel generation.
using PcmCallback = std::function<bool(const float* samples, int32_t count, int32_t sample_rate)>;

/**
 * Thread-safe RAII C++20 wrapper over sherpa-onnx v2.0.4 (Apache-2.0, zero espeak-ng/GPL).
 * Designed for shared Linux desktop apps (miqureader) and optional CLI/daemon use.
 */
class VoiceEngine {
public:
    VoiceEngine();
    ~VoiceEngine();

    VoiceEngine(const VoiceEngine&) = delete;
    VoiceEngine& operator=(const VoiceEngine&) = delete;

    // --- TTS (KittenTTS micro + permissive lexicon) ---
    bool load_tts(const TtsConfig& config, std::string* out_error = nullptr);
    void unload_tts();
    bool is_tts_loaded() const;
    int32_t tts_sample_rate() const;

    /// Synthesizes text incrementally via callback. Thread-safe with stop_tts().
    bool synthesize(const std::string& text,
                    float speed,
                    int32_t speaker_id,
                    const PcmCallback& on_chunk,
                    std::string* out_error = nullptr);
    void stop_tts();

    // --- STT (Moonshine Base offline, or Zipformer streaming fallback) ---
    bool load_stt(const SttConfig& config, std::string* out_error = nullptr);
    void unload_stt();
    bool is_stt_loaded() const;

    void start_stt_stream();
    /// Pushes mono float32 PCM at configured sample_rate. Returns (partial_or_final_text, is_endpoint).
    std::pair<std::string, bool> push_stt_audio(const float* samples, int32_t count);
    std::string finish_stt_stream();

    /// Helper: returns default user model directory (~/.local/share/miqu/models).
    static std::string default_models_root();

private:
    struct Impl;
    std::unique_ptr<Impl> m_impl;
};

} // namespace miqu::voice
