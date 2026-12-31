#pragma once

#include <string>

namespace miquthalamus {

struct ThalamusConfig {
    int window_width = 620;
    int window_height = 700;

    std::string endpoint = "http://127.0.0.1:11434/v1/chat/completions";
    std::string model = "llama3.2";
    std::string api_key;
    std::string system_prompt = "You are Thalamus, a concise, accurate, privacy-first desktop assistant in the Miqu Desktop Ecosystem.";
    int max_history = 20;
    std::string ai_source = "default"; // "shared", "local", or "default"

    std::string search_url = "https://duckduckgo.com/?q=";
    std::string translate_target = "en";
    bool voice_mode = false;
    std::string ocr_lang = "eng";

    bool has_location = false;
    double latitude = 0.0;
    double longitude = 0.0;
    std::string timezone;
    std::string location_source = "none"; // "shared", "local", or "none"

    std::string effective_api_key() const;
    bool load();
    bool save(std::string* out_error = nullptr) const;
};

} // namespace miquthalamus
