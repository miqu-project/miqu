#include "miquai/miquai.hpp"
#include "miquai/json_mini.hpp"

#include <curl/curl.h>

#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <fstream>
#include <memory>

namespace fs = std::filesystem;

namespace miquai {

namespace {

struct CurlHandleDeleter {
    void operator()(CURL* c) const { if (c) curl_easy_cleanup(c); }
};
struct CurlSlistDeleter {
    void operator()(struct curl_slist* s) const { if (s) curl_slist_free_all(s); }
};
using CurlPtr = std::unique_ptr<CURL, CurlHandleDeleter>;
using SlistPtr = std::unique_ptr<struct curl_slist, CurlSlistDeleter>;

constexpr size_t kMaxHttpBytes = 4U * 1024U * 1024U;

std::string trim(const std::string& s) {
    size_t start = 0;
    while (start < s.size() && std::isspace(static_cast<unsigned char>(s[start]))) ++start;
    size_t end = s.size();
    while (end > start && std::isspace(static_cast<unsigned char>(s[end - 1]))) --end;
    return s.substr(start, end - start);
}

bool is_allowed_http_url(const std::string& url) {
    return url.rfind("http://", 0) == 0 || url.rfind("https://", 0) == 0;
}

struct StreamState {
    const std::atomic<bool>* cancel = nullptr;
    const std::function<void(const std::string&)>* on_delta = nullptr;
    std::string line_buf;
    std::string raw_body;
    bool saw_sse_data = false;
    bool aborted = false;
};

int xfer_progress_cb(void* clientp, curl_off_t, curl_off_t, curl_off_t, curl_off_t) {
    auto* st = static_cast<StreamState*>(clientp);
    return (st && st->cancel && st->cancel->load()) ? 1 : 0;
}

void process_sse_line(StreamState& st, const std::string& line) {
    if (line.rfind("data:", 0) != 0) return;
    st.saw_sse_data = true;
    std::string payload = line.substr(5);
    while (!payload.empty() && payload.front() == ' ') payload.erase(0, 1);
    while (!payload.empty() && (payload.back() == '\r' || payload.back() == '\n')) payload.pop_back();
    if (payload.empty() || payload == "[DONE]") return;

    json::Value root;
    if (!json::parse(payload, root) || !root.is_object()) return;

    const auto& choices = root.get("choices");
    if (choices.is_array() && !choices.as_array().empty()) {
        const auto& ch0 = choices.as_array()[0];
        std::string delta = ch0.get("delta").get("content").as_string();
        if (delta.empty()) {
            delta = ch0.get("message").get("content").as_string();
        }
        if (!delta.empty() && st.on_delta && *st.on_delta) {
            (*st.on_delta)(delta);
        }
        return;
    }

    // Native Ollama /api/chat fallback
    std::string ollama_chunk = root.get("message").get("content").as_string();
    if (!ollama_chunk.empty() && st.on_delta && *st.on_delta) {
        (*st.on_delta)(ollama_chunk);
    }
}

size_t write_stream_cb(char* ptr, size_t size, size_t nmemb, void* userdata) {
    auto* st = static_cast<StreamState*>(userdata);
    if (!st || (st->cancel && st->cancel->load())) {
        if (st) st->aborted = true;
        return 0;
    }
    size_t total = size * nmemb;
    if (st->raw_body.size() < kMaxHttpBytes) {
        size_t take = std::min(total, kMaxHttpBytes - st->raw_body.size());
        st->raw_body.append(ptr, take);
    }
    st->line_buf.append(ptr, total);
    size_t nl = std::string::npos;
    while ((nl = st->line_buf.find('\n')) != std::string::npos) {
        std::string line = st->line_buf.substr(0, nl);
        st->line_buf.erase(0, nl + 1);
        process_sse_line(*st, line);
    }
    return total;
}

} // namespace

bool AiConfig::is_configured() const {
    return is_allowed_http_url(endpoint) && !model.empty();
}

std::string AiConfig::effective_api_key() const {
    if (const char* env = std::getenv("MIQU_AI_API_KEY"); env && *env) {
        return std::string(env);
    }
    if (const char* env = std::getenv("MIQUTHALAMUS_API_KEY"); env && *env) {
        return std::string(env);
    }
    return api_key;
}

void global_init() {
    curl_global_init(CURL_GLOBAL_DEFAULT);
}

void global_cleanup() {
    curl_global_cleanup();
}

fs::path shared_config_path() {
    if (const char* xdg = std::getenv("XDG_CONFIG_HOME"); xdg && *xdg) {
        return fs::path(xdg) / "miqusettings" / "ai.conf";
    }
    if (const char* home = std::getenv("HOME"); home && *home) {
        return fs::path(home) / ".config" / "miqusettings" / "ai.conf";
    }
    return fs::path("/etc/miqusettings/ai.conf");
}

bool load_config(AiConfig& out) {
    out = AiConfig{};
    fs::path path = shared_config_path();
    std::error_code ec;
    if (path.empty() || !fs::exists(path, ec)) return false;

    std::ifstream ifs(path);
    if (!ifs.is_open()) return false;

    std::string section;
    std::string line;
    bool got_any = false;
    while (std::getline(ifs, line)) {
        std::string t = trim(line);
        if (t.empty() || t[0] == '#' || t[0] == ';') continue;
        if (t.front() == '[' && t.back() == ']') {
            section = t.substr(1, t.size() - 2);
            for (char& c : section) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
            continue;
        }
        auto eq = t.find('=');
        if (eq == std::string::npos) continue;
        std::string k = trim(t.substr(0, eq));
        std::string v = trim(t.substr(eq + 1));
        for (char& c : k) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));

        if (section == "ai" || section.empty()) {
            try {
                if (k == "endpoint" && !v.empty()) { out.endpoint = v; got_any = true; }
                else if (k == "model" && !v.empty()) { out.model = v; got_any = true; }
                else if (k == "api_key") { out.api_key = v; got_any = true; }
                else if (k == "system_prompt") { out.system_prompt = v; got_any = true; }
                else if (k == "max_history" && !v.empty()) {
                    out.max_history = std::clamp(std::stoi(v), 2, 100);
                    got_any = true;
                }
            } catch (const std::exception& e) {
                std::fprintf(stderr, "[miquai] Ignoring invalid config value for '%s': %s\n", k.c_str(), e.what());
            }
        }
    }
    return got_any && out.is_configured();
}

StreamResult stream_chat(
    const AiConfig& cfg,
    const std::vector<ChatMessage>& history,
    const std::atomic<bool>& cancel_flag,
    const std::function<void(const std::string& delta)>& on_delta) {
    StreamResult res;
    if (!is_allowed_http_url(cfg.endpoint)) {
        res.error = "No AI endpoint configured. Open MiquSettings → AI & Runtimes → AI Provider.";
        return res;
    }

    CurlPtr curl(curl_easy_init());
    if (!curl) {
        res.error = "Failed to initialize libcurl";
        return res;
    }

    json::Array msgs;
    if (!cfg.system_prompt.empty()) {
        json::Object sys;
        sys["role"] = "system";
        sys["content"] = cfg.system_prompt;
        msgs.emplace_back(std::move(sys));
    }
    size_t start_idx = 0;
    size_t max_h = static_cast<size_t>(std::max(2, cfg.max_history));
    if (history.size() > max_h) start_idx = history.size() - max_h;
    for (size_t i = start_idx; i < history.size(); ++i) {
        if (history[i].role == "system") continue;
        json::Object m;
        m["role"] = history[i].role;
        m["content"] = history[i].content;
        msgs.emplace_back(std::move(m));
    }

    json::Object payload;
    if (!cfg.model.empty()) {
        payload["model"] = cfg.model;
    }
    payload["messages"] = std::move(msgs);
    payload["stream"] = true;
    std::string body = json::Value(std::move(payload)).dump();

    struct curl_slist* raw_headers = nullptr;
    raw_headers = curl_slist_append(raw_headers, "Content-Type: application/json");
    raw_headers = curl_slist_append(raw_headers, "Accept: text/event-stream, application/json");
    std::string key = cfg.effective_api_key();
    if (!key.empty()) {
        std::string auth = "Authorization: Bearer " + key;
        raw_headers = curl_slist_append(raw_headers, auth.c_str());
    }
    SlistPtr headers(raw_headers);

    StreamState st;
    st.cancel = &cancel_flag;
    st.on_delta = &on_delta;

    curl_easy_setopt(curl.get(), CURLOPT_URL, cfg.endpoint.c_str());
    curl_easy_setopt(curl.get(), CURLOPT_POST, 1L);
    curl_easy_setopt(curl.get(), CURLOPT_POSTFIELDS, body.c_str());
    curl_easy_setopt(curl.get(), CURLOPT_POSTFIELDSIZE, static_cast<long>(body.size()));
    curl_easy_setopt(curl.get(), CURLOPT_HTTPHEADER, headers.get());
    curl_easy_setopt(curl.get(), CURLOPT_CONNECTTIMEOUT, 5L);
    curl_easy_setopt(curl.get(), CURLOPT_TIMEOUT, 120L);
    curl_easy_setopt(curl.get(), CURLOPT_USERAGENT, "miquai/1.0");
    curl_easy_setopt(curl.get(), CURLOPT_WRITEFUNCTION, write_stream_cb);
    curl_easy_setopt(curl.get(), CURLOPT_WRITEDATA, &st);
    curl_easy_setopt(curl.get(), CURLOPT_NOPROGRESS, 0L);
    curl_easy_setopt(curl.get(), CURLOPT_XFERINFOFUNCTION, xfer_progress_cb);
    curl_easy_setopt(curl.get(), CURLOPT_XFERINFODATA, &st);

    CURLcode rc = curl_easy_perform(curl.get());
    if (!st.line_buf.empty()) {
        process_sse_line(st, st.line_buf);
        st.line_buf.clear();
    }
    curl_easy_getinfo(curl.get(), CURLINFO_RESPONSE_CODE, &res.http_code);
    res.body = st.raw_body;

    if (cancel_flag.load() || st.aborted) {
        res.error = "Cancelled";
        return res;
    }
    if (rc != CURLE_OK) {
        res.error = std::string("Connection error: ") + curl_easy_strerror(rc);
        return res;
    }
    if (res.http_code < 200 || res.http_code >= 300) {
        json::Value err_json;
        if (json::parse(res.body, err_json) && err_json.is_object()) {
            std::string msg = err_json.get("error").get("message").as_string();
            if (msg.empty()) msg = err_json.get("error").as_string();
            if (!msg.empty()) {
                res.error = "HTTP " + std::to_string(res.http_code) + ": " + msg;
                return res;
            }
        }
        res.error = "HTTP " + std::to_string(res.http_code);
        return res;
    }

    if (!st.saw_sse_data && !st.raw_body.empty()) {
        json::Value root;
        if (json::parse(st.raw_body, root) && root.is_object()) {
            const auto& choices = root.get("choices");
            if (choices.is_array() && !choices.as_array().empty()) {
                std::string text = choices.as_array()[0].get("message").get("content").as_string();
                if (!text.empty() && on_delta) on_delta(text);
            } else {
                std::string ollama_text = root.get("message").get("content").as_string();
                if (!ollama_text.empty() && on_delta) on_delta(ollama_text);
            }
        }
    }

    res.ok = true;
    return res;
}

StreamResult stream_prompt(
    const std::string& prompt,
    const std::atomic<bool>& cancel_flag,
    const std::function<void(const std::string& delta)>& on_delta,
    AiConfig* out_cfg) {
    AiConfig cfg;
    if (!load_config(cfg)) {
        StreamResult res;
        res.error = "No AI provider configured. Open MiquSettings → AI & Runtimes → AI Provider.";
        return res;
    }
    if (out_cfg) *out_cfg = cfg;
    return stream_chat(cfg, {{"user", prompt}}, cancel_flag, on_delta);
}

} // namespace miquai
