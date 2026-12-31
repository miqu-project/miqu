#pragma once

#include "thalamus_config.hpp"
#include <atomic>
#include <functional>
#include <string>
#include <vector>

namespace miquthalamus {

struct ChatMessage {
    std::string role;    // "user", "assistant", "system"
    std::string content;
};

struct HttpResult {
    bool ok = false;
    long http_code = 0;
    std::string body;
    std::string error;
};

class AiClient {
public:
    static void global_init();
    static void global_cleanup();
    static std::string url_encode(const std::string& raw);
    static HttpResult http_get(const std::string& url, long timeout_sec = 10);

    // Streams an OpenAI-compatible chat completion via SSE (data: {...}).
    // Falls back gracefully to parsing a non-streaming JSON body if server ignores stream=true.
    static HttpResult stream_chat(
        const ThalamusConfig& cfg,
        const std::vector<ChatMessage>& history,
        const std::atomic<bool>& cancel_flag,
        const std::function<void(const std::string& delta)>& on_delta);
};

} // namespace miquthalamus
