#include "command_router.hpp"
#include "ai_client.hpp"
#include <miqulocation/miqulocation.hpp>
#include <miquai/json_mini.hpp>
#include <miqutoolkit/core/string_utils.hpp>
#include <miqutoolkit/system/app_manager.hpp>
#include <algorithm>
#include <cctype>
#include <cerrno>
#include <cmath>
#include <cstdlib>
#include <ctime>
#include <fcntl.h>
#include <filesystem>
#include <iomanip>
#include <poll.h>
#include <sstream>
#include <stdexcept>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>
#include <unordered_map>
#include <vector>

namespace fs = std::filesystem;
namespace json = miquai::json;

namespace miquthalamus {

namespace {

std::string to_lower_ascii(std::string s) {
    for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return s;
}

std::string strip_trailing_punct(std::string s) {
    while (!s.empty()) {
        unsigned char c = static_cast<unsigned char>(s.back());
        if (c == '.' || c == '?' || c == '!' || std::isspace(c)) s.pop_back();
        else break;
    }
    return miqu::StringUtils::trim(s);
}

bool has_exec(const char* name) {
    if (!name || !*name) return false;
    const char* path_env = std::getenv("PATH");
    if (!path_env) return false;
    std::stringstream ss(path_env);
    std::string dir;
    while (std::getline(ss, dir, ':')) {
        if (dir.empty()) continue;
        std::string full = dir + "/" + name;
        if (::access(full.c_str(), X_OK) == 0) return true;
    }
    return false;
}

struct CmdOutput {
    int exit_code = -1;
    std::string out;
    std::string err;
};

CmdOutput exec_capture_argv(const std::vector<std::string>& args) {
    CmdOutput res;
    if (args.empty()) return res;
    int out_p[2] = {-1, -1}, err_p[2] = {-1, -1};
    if (::pipe2(out_p, O_CLOEXEC) != 0) return res;
    if (::pipe2(err_p, O_CLOEXEC) != 0) {
        ::close(out_p[0]); ::close(out_p[1]);
        return res;
    }
    pid_t pid = ::fork();
    if (pid < 0) {
        ::close(out_p[0]); ::close(out_p[1]);
        ::close(err_p[0]); ::close(err_p[1]);
        return res;
    }
    if (pid == 0) {
        ::dup2(out_p[1], STDOUT_FILENO);
        ::dup2(err_p[1], STDERR_FILENO);
        int devnull = ::open("/dev/null", O_RDONLY);
        if (devnull >= 0) { ::dup2(devnull, STDIN_FILENO); ::close(devnull); }
        ::close(out_p[0]); ::close(out_p[1]);
        ::close(err_p[0]); ::close(err_p[1]);
        std::vector<char*> argv;
        argv.reserve(args.size() + 1);
        for (const auto& a : args) argv.push_back(const_cast<char*>(a.c_str()));
        argv.push_back(nullptr);
        ::execvp(argv[0], argv.data());
        ::_exit(127);
    }
    ::close(out_p[1]);
    ::close(err_p[1]);
    ::fcntl(out_p[0], F_SETFL, O_NONBLOCK);
    ::fcntl(err_p[0], F_SETFL, O_NONBLOCK);
    bool open_out = true, open_err = true;
    char buf[4096];
    constexpr size_t kMaxOut = 1024U * 1024U;
    while (open_out || open_err) {
        struct pollfd fds[2];
        nfds_t n = 0;
        if (open_out) fds[n++] = {out_p[0], POLLIN, 0};
        if (open_err) fds[n++] = {err_p[0], POLLIN, 0};
        int pr = ::poll(fds, n, -1);
        if (pr < 0) { if (errno == EINTR) continue; break; }
        if (open_out) {
            ssize_t r = ::read(out_p[0], buf, sizeof(buf));
            if (r > 0 && res.out.size() < kMaxOut) res.out.append(buf, static_cast<size_t>(r));
            else if (r == 0 || (errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)) open_out = false;
        }
        if (open_err) {
            ssize_t r = ::read(err_p[0], buf, sizeof(buf));
            if (r > 0 && res.err.size() < kMaxOut) res.err.append(buf, static_cast<size_t>(r));
            else if (r == 0 || (errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)) open_err = false;
        }
    }
    ::close(out_p[0]);
    ::close(err_p[0]);
    int st = 0;
    while (::waitpid(pid, &st, 0) < 0 && errno == EINTR) {}
    if (WIFEXITED(st)) res.exit_code = WEXITSTATUS(st);
    return res;
}

void exec_detached_argv(const std::vector<std::string>& args) {
    if (args.empty()) return;
    pid_t pid = ::fork();
    if (pid == 0) {
        ::setsid();
        pid_t g = ::fork();
        if (g == 0) {
            int dn = ::open("/dev/null", O_RDWR);
            if (dn >= 0) {
                ::dup2(dn, STDIN_FILENO); ::dup2(dn, STDOUT_FILENO); ::dup2(dn, STDERR_FILENO);
                if (dn > STDERR_FILENO) ::close(dn);
            }
            std::vector<char*> argv;
            argv.reserve(args.size() + 1);
            for (const auto& a : args) argv.push_back(const_cast<char*>(a.c_str()));
            argv.push_back(nullptr);
            ::execvp(argv[0], argv.data());
            ::_exit(127);
        }
        ::_exit(0);
    }
    if (pid > 0) {
        int st = 0;
        while (::waitpid(pid, &st, 0) < 0 && errno == EINTR) {}
    }
}

bool launch_desktop_app_exact(const std::string& label) {
    auto* mgr = miqu::AppManager::get();
    if (!mgr) return false;
    std::string target = to_lower_ascii(miqu::StringUtils::trim(label));
    if (target.empty()) return false;
    for (const auto& app : mgr->get_installed_apps()) {
        if (to_lower_ascii(app.name) == target || to_lower_ascii(app.id) == target) {
            miqu::AppManager::launch(app);
            return true;
        }
    }
    return false;
}

// Compact safe arithmetic evaluator for inline math and "calc <expr>".
class MathEval {
public:
    explicit MathEval(const std::string& s) : m_s(s) {}
    bool eval(double& out) {
        try {
            out = parse_expr();
            skip_ws();
            return m_pos == m_s.size() && std::isfinite(out);
        } catch (...) {
            return false;
        }
    }
private:
    const std::string& m_s;
    size_t m_pos = 0;
    void skip_ws() { while (m_pos < m_s.size() && std::isspace(static_cast<unsigned char>(m_s[m_pos]))) ++m_pos; }
    bool match(char c) { skip_ws(); if (m_pos < m_s.size() && m_s[m_pos] == c) { ++m_pos; return true; } return false; }
    double parse_expr() {
        double v = parse_term();
        while (true) {
            if (match('+')) v += parse_term();
            else if (match('-')) v -= parse_term();
            else break;
        }
        return v;
    }
    double parse_term() {
        double v = parse_unary();
        while (true) {
            if (match('*')) v *= parse_unary();
            else if (match('/')) { double d = parse_unary(); if (d == 0.0) throw std::runtime_error("div0"); v /= d; }
            else if (match('%')) { double d = parse_unary(); if (d == 0.0) throw std::runtime_error("mod0"); v = std::fmod(v, d); }
            else break;
        }
        return v;
    }
    double parse_unary() {
        if (match('+')) return parse_unary();
        if (match('-')) return -parse_unary();
        return parse_power();
    }
    double parse_power() {
        double b = parse_primary();
        if (match('^')) return std::pow(b, parse_unary());
        return b;
    }
    double parse_primary() {
        skip_ws();
        if (match('(')) {
            double v = parse_expr();
            if (!match(')')) throw std::runtime_error("paren");
            return v;
        }
        size_t start = m_pos;
        while (m_pos < m_s.size() && (std::isdigit(static_cast<unsigned char>(m_s[m_pos])) || m_s[m_pos] == '.')) ++m_pos;
        if (m_pos == start) throw std::runtime_error("num");
        return std::stod(m_s.substr(start, m_pos - start));
    }
};

bool looks_like_pure_math(const std::string& s) {
    bool has_digit = false, has_op = false;
    for (unsigned char c : s) {
        if (std::isdigit(c)) has_digit = true;
        else if (c == '+' || c == '-' || c == '*' || c == '/' || c == '%' || c == '^') has_op = true;
        else if (c != '.' && c != '(' && c != ')' && !std::isspace(c)) return false;
    }
    return has_digit && has_op;
}

std::string lookup_dictionary(const std::string& word, bool synonyms_only) {
    std::string url = "https://api.dictionaryapi.dev/api/v2/entries/en/" + AiClient::url_encode(word);
    auto res = AiClient::http_get(url, 8);
    if (!res.ok) return "Dictionary lookup failed for \"" + word + "\": " + res.error;

    json::Value root;
    if (!json::parse(res.body, root) || !root.is_array() || root.as_array().empty()) {
        return "No dictionary entry found for \"" + word + "\".";
    }
    const auto& entry = root.as_array()[0];
    std::ostringstream oss;
    if (synonyms_only) {
        std::vector<std::string> syns;
        for (const auto& m : entry.get("meanings").as_array()) {
            for (const auto& s : m.get("synonyms").as_array()) {
                if (syns.size() < 20) syns.push_back(s.as_string());
            }
        }
        if (syns.empty()) return "No synonyms found for \"" + word + "\".";
        oss << "Synonyms for " << word << ": ";
        for (size_t i = 0; i < syns.size(); ++i) {
            if (i > 0) oss << ", ";
            oss << syns[i];
        }
        return oss.str();
    }

    oss << word;
    std::string phonetic = entry.get("phonetic").as_string();
    if (!phonetic.empty()) oss << " " << phonetic;
    oss << "\n";
    int shown = 0;
    for (const auto& m : entry.get("meanings").as_array()) {
        std::string pos = m.get("partOfSpeech").as_string();
        for (const auto& d : m.get("definitions").as_array()) {
            if (shown >= 4) break;
            oss << "\n[" << pos << "] " << d.get("definition").as_string();
            std::string ex = d.get("example").as_string();
            if (!ex.empty()) oss << "\n  \"" << ex << "\"";
            ++shown;
        }
    }
    return oss.str();
}

const std::unordered_map<std::string, std::string>& lang_codes() {
    static const std::unordered_map<std::string, std::string> kMap = {
        {"arabic", "ar"}, {"assamese", "as"}, {"bengali", "bn"}, {"chinese", "zh"},
        {"english", "en"}, {"french", "fr"}, {"german", "de"}, {"hindi", "hi"},
        {"indonesian", "id"}, {"italian", "it"}, {"japanese", "ja"}, {"korean", "ko"},
        {"malay", "ms"}, {"persian", "fa"}, {"portuguese", "pt"}, {"russian", "ru"},
        {"spanish", "es"}, {"turkish", "tr"}, {"urdu", "ur"}
    };
    return kMap;
}

std::string translate_text(const std::string& arg, const std::string& default_target) {
    std::string text = arg;
    std::string target = default_target.empty() ? "en" : default_target;
    std::string lower = to_lower_ascii(arg);
    auto to_pos = lower.rfind(" to ");
    if (to_pos != std::string::npos && to_pos > 0) {
        std::string lang = to_lower_ascii(strip_trailing_punct(arg.substr(to_pos + 4)));
        auto it = lang_codes().find(lang);
        if (it != lang_codes().end()) {
            target = it->second;
            text = miqu::StringUtils::trim(arg.substr(0, to_pos));
        }
    }
    if (text.empty()) return "Usage: translate <text> [to <language>]";
    std::string url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=" +
                      AiClient::url_encode(target) + "&dt=t&q=" + AiClient::url_encode(text);
    auto res = AiClient::http_get(url, 8);
    if (!res.ok) return "Translation failed: " + res.error;
    json::Value root;
    if (!json::parse(res.body, root) || !root.is_array() || root.as_array().empty()) {
        return "Could not parse translation response.";
    }
    std::string out;
    for (const auto& seg : root.as_array()[0].as_array()) {
        if (seg.is_array() && !seg.as_array().empty()) {
            out += seg.as_array()[0].as_string();
        }
    }
    return out.empty() ? "Empty translation returned." : out;
}

std::string run_user_script(const std::string& cmd_line) {
    std::istringstream iss(cmd_line);
    std::string name;
    iss >> name;
    if (name.empty() || name == "." || name == ".." ||
        name.find('/') != std::string::npos || name.find('\\') != std::string::npos ||
        name.find("..") != std::string::npos) {
        return "Invalid script name. Place executable scripts in ~/.config/miquthalamus/scripts/.";
    }
    const char* home = std::getenv("HOME");
    if (!home) return "HOME environment variable is not set.";
    fs::path script = fs::path(home) / ".config" / "miquthalamus" / "scripts" / name;
    std::error_code ec;
    if (!fs::is_regular_file(script, ec) || ::access(script.c_str(), X_OK) != 0) {
        return "Script not found or not executable: " + script.string();
    }
    std::vector<std::string> argv = {script.string()};
    std::string arg;
    while (iss >> arg) argv.push_back(std::move(arg));
    auto res = exec_capture_argv(argv);
    if (!res.out.empty()) return miqu::StringUtils::trim(res.out);
    if (!res.err.empty()) return "Script error: " + miqu::StringUtils::trim(res.err);
    return (res.exit_code == 0) ? "Script completed." : ("Script exited with code " + std::to_string(res.exit_code));
}

} // namespace

std::string CommandRouter::compute_sun_time(double lat, double lon, bool want_sunrise, bool want_sunset) {
    return miqulocation::compute_sun_time(lat, lon, want_sunrise, want_sunset);
}

RouteOutcome CommandRouter::run_ocr_capture(const ThalamusConfig& cfg) {
    RouteOutcome res;
    res.kind = RouteKind::HandledLocal;
    if (!has_exec("tesseract")) {
        res.reply = "OCR is not available because 'tesseract' is not installed.\n"
                    "Install it with your package manager (e.g. 'sudo pacman -S tesseract tesseract-data-eng' "
                    "or 'sudo apt install tesseract-ocr'). You can check status in MiquSettings → AI & Runtimes → OCR.";
        return res;
    }
    const char* rt = std::getenv("XDG_RUNTIME_DIR");
    std::string dir = (rt && *rt) ? std::string(rt) : "/tmp";
    std::string tmpl = dir + "/miquthalamus-ocr-XXXXXX.png";
    std::vector<char> buf(tmpl.begin(), tmpl.end());
    buf.push_back('\0');
    int fd = ::mkstemps(buf.data(), 4);
    if (fd < 0) {
        res.reply = "Failed to allocate temporary image file for OCR.";
        return res;
    }
    ::close(fd);
    std::string img_path(buf.data());

    bool captured = false;
    if (has_exec("miqushot")) {
        captured = exec_capture_argv({"miqushot", "region", img_path}).exit_code == 0;
    } else if (has_exec("grim") && has_exec("slurp")) {
        auto geo = exec_capture_argv({"slurp"});
        if (geo.exit_code == 0 && !geo.out.empty()) {
            captured = exec_capture_argv({"grim", "-g", miqu::StringUtils::trim(geo.out), img_path}).exit_code == 0;
        }
    } else {
        std::error_code ec;
        fs::remove(img_path, ec);
        res.reply = "Install 'miqushot' (or 'grim' + 'slurp') and 'tesseract' to enable screen OCR.";
        return res;
    }

    std::error_code ec;
    if (!captured || !fs::is_regular_file(img_path, ec) || fs::file_size(img_path, ec) == 0) {
        fs::remove(img_path, ec);
        res.reply = "OCR capture cancelled or produced no image.";
        return res;
    }

    std::string lang = cfg.ocr_lang.empty() ? "eng" : cfg.ocr_lang;
    auto ocr = exec_capture_argv({"tesseract", img_path, "stdout", "-l", lang, "--oem", "1"});
    fs::remove(img_path, ec);

    std::string text = miqu::StringUtils::trim(ocr.out);
    if (text.empty()) {
        std::string err = miqu::StringUtils::trim(ocr.err);
        if (ocr.exit_code == 0) {
            res.reply = "No text detected in selection.";
        } else if (err.find("Error opening data file") != std::string::npos ||
                   err.find("Failed loading language") != std::string::npos) {
            res.reply = "OCR language '" + lang + "' is not installed for Tesseract.\n"
                        "Install the matching tessdata package (or change OCR Language in Settings).\n"
                        "You can verify installed languages in MiquSettings → AI & Runtimes → OCR.";
        } else {
            res.reply = "OCR failed: " + err;
        }
    } else {
        res.reply = "OCR Result:\n" + text;
    }
    return res;
}

RouteOutcome CommandRouter::route(const std::string& raw_query, ThalamusConfig& cfg) {
    RouteOutcome out;
    std::string query = miqu::StringUtils::trim(raw_query);
    if (query.empty()) {
        out.kind = RouteKind::HandledLocal;
        return out;
    }

    std::string lower = to_lower_ascii(query);
    std::string exact = strip_trailing_punct(lower);

    if (exact == "clear chat" || exact == "clear") {
        out.kind = RouteKind::ClearChat;
        out.source = "Command";
        out.reply = "Conversation cleared.";
        return out;
    }
    if (exact == "sunrise" || exact == "sunset") {
        out.kind = RouteKind::HandledLocal;
        out.source = "Sun Times";
        if (!cfg.has_location) {
            out.reply = "Location not set. Configure it in MiquSettings → Location (shared ~/.config/miqusettings/location.conf), "
                        "or enter latitude and longitude in Settings (Ctrl+,).";
        } else {
            out.reply = compute_sun_time(cfg.latitude, cfg.longitude, exact == "sunrise", exact == "sunset");
        }
        return out;
    }
    if (exact == "voice on" || exact == "voice off") {
        bool on = (exact == "voice on");
        cfg.voice_mode = on;
        cfg.save();
        out.kind = RouteKind::VoiceChanged;
        out.source = "Voice";
        out.voice_state = on;
        out.reply = on ? "Voice mode enabled." : "Voice mode disabled.";
        return out;
    }
    if (exact == "ocr") {
        out = run_ocr_capture(cfg);
        out.source = "OCR";
        return out;
    }

    // Match command verb followed by whitespace or ':' (e.g. "define word", "define: word", "define\tword").
    auto match_cmd = [&](const std::string& verb, std::string& rest, bool& bare_match) -> bool {
        if (exact == verb) {
            rest.clear();
            bare_match = true;
            return true;
        }
        if (lower.rfind(verb, 0) != 0 || query.size() <= verb.size()) return false;
        unsigned char sep = static_cast<unsigned char>(lower[verb.size()]);
        if (sep != ':' && !std::isspace(sep)) return false;
        rest = miqu::StringUtils::trim(query.substr(verb.size() + 1));
        bare_match = rest.empty();
        return true;
    };

    std::string arg;
    bool bare = false;
    if (match_cmd("search", arg, bare)) {
        out.kind = RouteKind::HandledLocal;
        out.source = "Web Search";
        if (bare) {
            out.reply = "Usage: search <query>";
        } else {
            std::string url = cfg.search_url + AiClient::url_encode(arg);
            exec_detached_argv({"xdg-open", url});
            out.reply = "Opened web search for \"" + arg + "\".";
        }
        return out;
    }
    if (match_cmd("define", arg, bare)) {
        out.kind = RouteKind::HandledLocal;
        out.source = "Dictionary";
        std::string word = strip_trailing_punct(arg);
        if (bare || word.empty()) {
            out.reply = "Usage: define <word>";
        } else {
            out.reply = lookup_dictionary(word, false);
        }
        return out;
    }
    if (match_cmd("synonyms", arg, bare) || match_cmd("synonym", arg, bare)) {
        out.kind = RouteKind::HandledLocal;
        out.source = "Synonyms";
        std::string word = strip_trailing_punct(arg);
        if (bare || word.empty()) {
            out.reply = "Usage: synonyms <word>";
        } else {
            out.reply = lookup_dictionary(word, true);
        }
        return out;
    }
    if (match_cmd("translate", arg, bare)) {
        out.kind = RouteKind::HandledLocal;
        out.source = "Translate";
        if (bare) {
            out.reply = "Usage: translate <text> [to <language>]";
        } else {
            out.reply = translate_text(arg, cfg.translate_target);
        }
        return out;
    }
    if (match_cmd("open", arg, bare)) {
        out.kind = RouteKind::HandledLocal;
        out.source = "App Launcher";
        if (bare) {
            out.reply = "Usage: open <app>";
        } else if (launch_desktop_app_exact(arg)) {
            out.reply = "Launched " + arg + ".";
        } else {
            out.reply = "Application not found: " + arg;
        }
        return out;
    }
    if (match_cmd("play", arg, bare)) {
        out.kind = RouteKind::HandledLocal;
        out.source = "Media";
        if (bare) {
            out.reply = "Usage: play <query>";
        } else if (has_exec("mpc")) {
            exec_capture_argv({"mpc", "searchadd", "any", arg});
            exec_capture_argv({"mpc", "play"});
            out.reply = "Sent \"" + arg + "\" to MPD.";
        } else if (has_exec("playerctl")) {
            exec_capture_argv({"playerctl", "play"});
            out.reply = "Resumed active MPRIS media player.";
        } else {
            std::string yt = "https://www.youtube.com/results?search_query=" + AiClient::url_encode(arg);
            exec_detached_argv({"xdg-open", yt});
            out.reply = "No MPD/playerctl found — opened media search for \"" + arg + "\".";
        }
        return out;
    }
    if (match_cmd("calc", arg, bare) || looks_like_pure_math(query)) {
        out.kind = RouteKind::HandledLocal;
        out.source = "Calculator";
        if (bare) {
            out.reply = "Usage: calc <expression>";
        } else {
            std::string expr = arg.empty() ? query : arg;
            MathEval ev(expr);
            double val = 0.0;
            if (ev.eval(val)) {
                std::ostringstream oss;
                oss << expr << " = " << std::setprecision(12) << val;
                out.reply = oss.str();
            } else {
                out.reply = "Could not evaluate: " + expr;
            }
        }
        return out;
    }
    if (match_cmd("cmd", arg, bare)) {
        out.kind = RouteKind::HandledLocal;
        out.source = "Script";
        out.reply = bare ? "Usage: cmd <script> [args]" : run_user_script(arg);
        return out;
    }

    // Exact installed app name launch matches Android InputCommandRouter behavior.
    if (launch_desktop_app_exact(query)) {
        out.kind = RouteKind::HandledLocal;
        out.source = "App Launcher";
        out.reply = "Launched " + query + ".";
        return out;
    }

    out.kind = RouteKind::RunAi;
    out.source = cfg.model;
    out.ai_prompt = query;
    return out;
}

} // namespace miquthalamus
