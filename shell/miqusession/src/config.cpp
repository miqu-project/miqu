#include "config.hpp"

#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <unistd.h>

namespace miqu::session {

namespace {

std::string trim(const std::string& s) {
    size_t start = 0;
    while (start < s.size() && std::isspace(static_cast<unsigned char>(s[start]))) {
        ++start;
    }
    size_t end = s.size();
    while (end > start && std::isspace(static_cast<unsigned char>(s[end - 1]))) {
        --end;
    }
    return s.substr(start, end - start);
}

std::string strip_comment(const std::string& line) {
    bool in_quotes = false;
    char quote_char = '\0';
    for (size_t i = 0; i < line.size(); ++i) {
        char c = line[i];
        if (in_quotes) {
            if (c == quote_char && (i == 0 || line[i - 1] != '\\')) {
                in_quotes = false;
            }
        } else {
            if (c == '"' || c == '\'') {
                in_quotes = true;
                quote_char = c;
            } else if (c == '#') {
                return line.substr(0, i);
            }
        }
    }
    return line;
}

std::string unquote(const std::string& s) {
    if (s.size() >= 2 && ((s.front() == '"' && s.back() == '"') ||
                          (s.front() == '\'' && s.back() == '\''))) {
        return s.substr(1, s.size() - 2);
    }
    return s;
}

int parse_int(const std::string& val, int fallback, int min_val = 0) {
    try {
        int parsed = std::stoi(val);
        return std::max(parsed, min_val);
    } catch (...) {
        return fallback;
    }
}

RestartPolicy parse_restart_policy(const std::string& val) {
    std::string lower = val;
    std::transform(lower.begin(), lower.end(), lower.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    if (lower == "never" || lower == "no" || lower == "false" || lower == "oneshot") {
        return RestartPolicy::Never;
    }
    if (lower == "on-failure" || lower == "on_failure") {
        return RestartPolicy::OnFailure;
    }
    return RestartPolicy::Always;
}

} // namespace

const char* restart_policy_name(RestartPolicy policy) {
    switch (policy) {
        case RestartPolicy::Always: return "always";
        case RestartPolicy::OnFailure: return "on-failure";
        case RestartPolicy::Never: return "never";
    }
    return "always";
}

SessionConfig default_session_config() {
    SessionConfig cfg;
    cfg.services = {
        {"miqupolkit", "miqupolkit", RestartPolicy::Always, 0},
        {"miqudesk", "miqudesk", RestartPolicy::Always, 0},
        {"miquidle", "miquidle", RestartPolicy::Always, 0},
        {"miqubg", "miqubg", RestartPolicy::Always, 0},
        {"miqubar", "miqubar", RestartPolicy::Always, 0},
        {"miqunotify", "miqunotify", RestartPolicy::Always, 0},
        {"miquclip", "miquclip --daemon", RestartPolicy::Always, 0},
        {"portal-wlr", "systemctl --user restart xdg-desktop-portal-wlr", RestartPolicy::Never, 0},
    };
    return cfg;
}

std::string find_config_path(const std::string& explicit_path) {
    if (!explicit_path.empty()) {
        return explicit_path;
    }

    std::vector<std::string> candidates;
    if (const char* xdg_cfg = std::getenv("XDG_CONFIG_HOME"); xdg_cfg && xdg_cfg[0] != '\0') {
        candidates.push_back(std::string(xdg_cfg) + "/miqusession/miqusession.conf");
    } else if (const char* home = std::getenv("HOME"); home && home[0] != '\0') {
        candidates.push_back(std::string(home) + "/.config/miqusession/miqusession.conf");
    }

    candidates.push_back("/etc/xdg/miqusession/miqusession.conf");
#ifdef MIQUSESSION_SYS_CONF
    candidates.push_back(MIQUSESSION_SYS_CONF);
#endif
    candidates.push_back("/usr/share/miqusession/miqusession.conf");

    for (const auto& path : candidates) {
        if (access(path.c_str(), R_OK) == 0) {
            return path;
        }
    }
    return "";
}

SessionConfig load_session_config(const std::string& explicit_path) {
    std::string path = find_config_path(explicit_path);
    if (path.empty()) {
        std::cerr << "[miqusession] No config file found, using built-in defaults\n";
        return default_session_config();
    }

    std::ifstream in(path);
    if (!in.is_open()) {
        std::cerr << "[miqusession] Failed to open config '" << path << "', using built-in defaults\n";
        return default_session_config();
    }

    SessionConfig cfg;
    bool in_service = false;
    ServiceConfig current;

    std::string raw_line;
    while (std::getline(in, raw_line)) {
        std::string line = trim(strip_comment(raw_line));
        if (line.empty()) continue;

        if (!in_service) {
            if (line == "service {" || line == "service{") {
                in_service = true;
                current = ServiceConfig{};
                continue;
            }
            if (line == "}") continue;

            size_t eq = line.find('=');
            if (eq == std::string::npos) continue;
            std::string key = trim(line.substr(0, eq));
            std::string val = unquote(trim(line.substr(eq + 1)));

            if (key == "max_restarts") cfg.max_restarts = parse_int(val, cfg.max_restarts, 0);
            else if (key == "restart_window_sec") cfg.restart_window_sec = parse_int(val, cfg.restart_window_sec, 1);
            else if (key == "restart_delay_ms") cfg.restart_delay_ms = parse_int(val, cfg.restart_delay_ms, 100);
            else if (key == "stop_timeout_ms") cfg.stop_timeout_ms = parse_int(val, cfg.stop_timeout_ms, 100);
        } else {
            if (line == "}") {
                in_service = false;
                if (!current.exec.empty()) {
                    if (current.name.empty()) {
                        size_t sp = current.exec.find(' ');
                        current.name = (sp == std::string::npos) ? current.exec : current.exec.substr(0, sp);
                    }
                    cfg.services.push_back(std::move(current));
                }
                continue;
            }

            size_t eq = line.find('=');
            if (eq == std::string::npos) continue;
            std::string key = trim(line.substr(0, eq));
            std::string val = unquote(trim(line.substr(eq + 1)));

            if (key == "name") current.name = val;
            else if (key == "exec") current.exec = val;
            else if (key == "restart") current.restart = parse_restart_policy(val);
            else if (key == "delay_ms") current.delay_ms = parse_int(val, 0, 0);
        }
    }

    if (cfg.services.empty()) {
        std::cerr << "[miqusession] No services configured in '" << path << "', using built-in defaults\n";
        cfg.services = default_session_config().services;
    }

    return cfg;
}

} // namespace miqu::session
