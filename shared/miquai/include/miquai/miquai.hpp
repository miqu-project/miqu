#pragma once

#include <atomic>
#include <filesystem>
#include <functional>
#include <string>
#include <vector>

namespace miquai {

struct AiConfig {
    std::string endpoint;
    std::string model;
    std::string api_key;
    std::string system_prompt;
    int max_history = 20;

    bool is_configured() const;
    std::string effective_api_key() const;
};

struct ChatMessage {
    std::string role;    // "user", "assistant", "system"
    std::string content;
};

struct StreamResult {
    bool ok = false;
    long http_code = 0;
    std::string body;
    std::string error;
};

void global_init();
void global_cleanup();

std::filesystem::path shared_config_path();
bool load_config(AiConfig& out);

// Streams an OpenAI-compatible chat completion via SSE (data: {...}).
// Falls back gracefully to parsing a non-streaming JSON body if the server ignores stream=true.
StreamResult stream_chat(
    const AiConfig& cfg,
    const std::vector<ChatMessage>& history,
    const std::atomic<bool>& cancel_flag,
    const std::function<void(const std::string& delta)>& on_delta);

// Convenience single-turn helper that loads ~/.config/miqusettings/ai.conf and streams a prompt.
StreamResult stream_prompt(
    const std::string& prompt,
    const std::atomic<bool>& cancel_flag,
    const std::function<void(const std::string& delta)>& on_delta,
    AiConfig* out_cfg = nullptr);

} // namespace miquai
