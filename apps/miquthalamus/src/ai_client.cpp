#include "ai_client.hpp"
#include <miquai/miquai.hpp>
#include <curl/curl.h>
#include <memory>

namespace miquthalamus {

namespace {

struct CurlHandleDeleter {
    void operator()(CURL* c) const { if (c) curl_easy_cleanup(c); }
};
using CurlPtr = std::unique_ptr<CURL, CurlHandleDeleter>;

constexpr size_t kMaxHttpBytes = 4U * 1024U * 1024U;

size_t write_body_cb(char* ptr, size_t size, size_t nmemb, void* userdata) {
    auto* buf = static_cast<std::string*>(userdata);
    size_t total = size * nmemb;
    if (buf->size() + total > kMaxHttpBytes) return 0;
    buf->append(ptr, total);
    return total;
}

bool is_allowed_http_url(const std::string& url) {
    return url.rfind("http://", 0) == 0 || url.rfind("https://", 0) == 0;
}

} // namespace

void AiClient::global_init() {
    curl_global_init(CURL_GLOBAL_DEFAULT);
}

void AiClient::global_cleanup() {
    curl_global_cleanup();
}

std::string AiClient::url_encode(const std::string& raw) {
    CurlPtr curl(curl_easy_init());
    if (!curl) return raw;
    char* esc = curl_easy_escape(curl.get(), raw.c_str(), static_cast<int>(raw.size()));
    if (!esc) return raw;
    std::string out(esc);
    curl_free(esc);
    return out;
}

HttpResult AiClient::http_get(const std::string& url, long timeout_sec) {
    HttpResult res;
    if (!is_allowed_http_url(url)) {
        res.error = "Unsupported URL scheme (only http:// and https:// allowed)";
        return res;
    }
    CurlPtr curl(curl_easy_init());
    if (!curl) {
        res.error = "Failed to initialize libcurl";
        return res;
    }
    curl_easy_setopt(curl.get(), CURLOPT_URL, url.c_str());
    curl_easy_setopt(curl.get(), CURLOPT_FOLLOWLOCATION, 1L);
    curl_easy_setopt(curl.get(), CURLOPT_MAXREDIRS, 4L);
    curl_easy_setopt(curl.get(), CURLOPT_TIMEOUT, timeout_sec);
    curl_easy_setopt(curl.get(), CURLOPT_CONNECTTIMEOUT, 5L);
    curl_easy_setopt(curl.get(), CURLOPT_USERAGENT, "miquthalamus/1.0");
    curl_easy_setopt(curl.get(), CURLOPT_WRITEFUNCTION, write_body_cb);
    curl_easy_setopt(curl.get(), CURLOPT_WRITEDATA, &res.body);

    CURLcode rc = curl_easy_perform(curl.get());
    curl_easy_getinfo(curl.get(), CURLINFO_RESPONSE_CODE, &res.http_code);
    if (rc != CURLE_OK) {
        res.error = curl_easy_strerror(rc);
        return res;
    }
    res.ok = (res.http_code >= 200 && res.http_code < 300);
    if (!res.ok) {
        res.error = "HTTP " + std::to_string(res.http_code);
    }
    return res;
}

HttpResult AiClient::stream_chat(
    const ThalamusConfig& cfg,
    const std::vector<ChatMessage>& history,
    const std::atomic<bool>& cancel_flag,
    const std::function<void(const std::string& delta)>& on_delta) {
    miquai::AiConfig shared_cfg;
    shared_cfg.endpoint = cfg.endpoint;
    shared_cfg.model = cfg.model;
    shared_cfg.api_key = cfg.api_key;
    shared_cfg.system_prompt = cfg.system_prompt;
    shared_cfg.max_history = cfg.max_history;

    std::vector<miquai::ChatMessage> msgs;
    msgs.reserve(history.size());
    for (const auto& m : history) {
        msgs.push_back({m.role, m.content});
    }
    auto r = miquai::stream_chat(shared_cfg, msgs, cancel_flag, on_delta);
    HttpResult res;
    res.ok = r.ok;
    res.http_code = r.http_code;
    res.body = std::move(r.body);
    res.error = std::move(r.error);
    return res;
}

} // namespace miquthalamus
