#pragma once

#include "thalamus_config.hpp"
#include <functional>
#include <string>

namespace miquthalamus {

enum class RouteKind {
    HandledLocal,
    ClearChat,
    VoiceChanged,
    RunAi
};

struct RouteOutcome {
    RouteKind kind = RouteKind::RunAi;
    std::string source;
    std::string reply;
    std::string ai_prompt;
    bool voice_state = false;
};

class CommandRouter {
public:
    // Deterministic routing mirroring Android Thalamus InputCommandRouter.
    // May block on HTTP lookup (define/synonyms/translate) or local OCR/script; call from worker thread!
    static RouteOutcome route(const std::string& raw_query, ThalamusConfig& cfg);
    static RouteOutcome run_ocr_capture(const ThalamusConfig& cfg);
    static std::string compute_sun_time(double lat, double lon, bool want_sunrise, bool want_sunset);
};

} // namespace miquthalamus
