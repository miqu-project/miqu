#include "miquvoice/miquvoice.hpp"

#include <cmath>
#include <iostream>
#include <string>
#include <vector>

namespace {

std::vector<float> resample_linear(const std::vector<float>& in, int32_t in_rate, int32_t out_rate) {
    if (in.empty() || in_rate <= 0 || out_rate <= 0 || in_rate == out_rate) {
        return in;
    }
    const double ratio = static_cast<double>(in_rate) / static_cast<double>(out_rate);
    const size_t out_len = static_cast<size_t>(std::floor(in.size() / ratio));
    std::vector<float> out(out_len);
    for (size_t i = 0; i < out_len; ++i) {
        double src = i * ratio;
        size_t idx = static_cast<size_t>(src);
        double frac = src - static_cast<double>(idx);
        float s0 = in[idx];
        float s1 = (idx + 1 < in.size()) ? in[idx + 1] : s0;
        out[i] = static_cast<float>(s0 + (s1 - s0) * frac);
    }
    return out;
}

} // namespace

int main(int argc, char* argv[]) {
    std::cout << "miquvoice default models root: " << miqu::voice::VoiceEngine::default_models_root() << "\n";
    if (argc < 3) {
        std::cout << "Usage: miquvoice_smoke <kitten_model_dir> <text> [stt_model_dir]\n";
        return 0;
    }

    miqu::voice::VoiceEngine engine;
    miqu::voice::TtsConfig cfg;
    cfg.model_dir = argv[1];
    std::string err;
    if (!engine.load_tts(cfg, &err)) {
        std::cerr << "load_tts failed: " << err << "\n";
        return 1;
    }

    std::vector<float> pcm;
    int32_t rate = 0;
    bool ok = engine.synthesize(argv[2], 1.0f, 0, [&](const float* samples, int32_t n, int32_t sr) {
        pcm.insert(pcm.end(), samples, samples + n);
        rate = sr;
        return true;
    }, &err);
    std::cout << "Synthesized: ok=" << ok << " samples=" << pcm.size() << " rate=" << rate << "\n";
    if (!ok) return 2;

    if (argc >= 4) {
        miqu::voice::SttConfig stt_cfg;
        stt_cfg.model_dir = argv[3];
        stt_cfg.sample_rate = 16000;
        if (!engine.load_stt(stt_cfg, &err)) {
            std::cerr << "load_stt failed: " << err << "\n";
            return 3;
        }
        std::vector<float> pcm16k = resample_linear(pcm, rate, 16000);
        engine.start_stt_stream();
        engine.push_stt_audio(pcm16k.data(), static_cast<int32_t>(pcm16k.size()));
        std::string transcript = engine.finish_stt_stream();
        std::cout << "Transcribed: '" << transcript << "'\n";
    }
    return 0;
}
