#include "script_provider.hpp"
#include <iostream>
#include <sstream>
#include <algorithm>
#include <cctype>
#include <cerrno>
#include <fcntl.h>
#include <unistd.h>
#include <sys/wait.h>

namespace miqu {

static std::string to_lower_str(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return std::tolower(c); });
    return s;
}

static int fuzzy_score(const std::string& hay, const std::string& needle) {
    if (needle.empty()) return 1;
    if (hay.rfind(needle, 0) == 0) return 10000 - static_cast<int>(hay.size());
    size_t pos = hay.find(needle);
    if (pos != std::string::npos) return 5000 - static_cast<int>(pos);
    size_t ni = 0;
    int score = 0;
    int streak = 0;
    for (size_t i = 0; i < hay.size() && ni < needle.size(); ++i) {
        if (hay[i] == needle[ni]) {
            ++ni;
            ++streak;
            score += 10 + streak * 5;
        } else {
            streak = 0;
        }
    }
    return (ni == needle.size()) ? score : 0;
}

static std::string expand_path(const std::string& path) {
    if (!path.empty() && path[0] == '~') {
        const char* home = getenv("HOME");
        if (home) {
            return std::string(home) + path.substr(1);
        }
    }
    return path;
}

static bool has_image_extension(const std::string& path) {
    std::string lower = to_lower_str(path);
    const std::vector<std::string> exts = {
        ".png", ".jpg", ".jpeg", ".webp", ".svg", ".bmp", ".gif", ".ico", ".avif"
    };
    for (const auto& ext : exts) {
        if (lower.size() >= ext.size() && lower.compare(lower.size() - ext.size(), ext.size(), ext) == 0) {
            return true;
        }
    }
    return false;
}

ScriptProvider::ScriptProvider(std::string script_path)
    : m_script_path(std::move(script_path)) {
    refresh();
}

void ScriptProvider::refresh() {
    m_raw_items.clear();
    std::string full_path = expand_path(m_script_path);
    if (full_path.empty()) return;

    int pipefd[2];
    if (pipe2(pipefd, O_CLOEXEC) != 0) return;

    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        return;
    }
    if (pid == 0) {
        close(pipefd[0]);
        dup2(pipefd[1], STDOUT_FILENO);
        close(pipefd[1]);
        execl(full_path.c_str(), full_path.c_str(), nullptr);
        _exit(127);
    }
    close(pipefd[1]);

    FILE* pipe = fdopen(pipefd[0], "r");
    if (!pipe) {
        close(pipefd[0]);
        int st = 0;
        while (waitpid(pid, &st, 0) < 0 && errno == EINTR) {}
        return;
    }

    char* line_buf = nullptr;
    size_t line_len = 0;
    ssize_t read_bytes;

    while ((read_bytes = getline(&line_buf, &line_len, pipe)) != -1) {
        std::string line(line_buf, static_cast<size_t>(read_bytes));
        while (!line.empty() && (line.back() == '\n' || line.back() == '\r')) {
            line.pop_back();
        }
        if (!line.empty()) {
            m_raw_items.push_back(std::move(line));
        }
    }
    if (line_buf) {
        free(line_buf);
    }
    fclose(pipe);
    int st = 0;
    while (waitpid(pid, &st, 0) < 0 && errno == EINTR) {}
}

std::vector<LauncherItem> ScriptProvider::query(const std::string& filter_text) {
    std::string lower_filter = to_lower_str(filter_text);

    std::vector<std::pair<int, LauncherItem>> scored;
    for (size_t i = 0; i < m_raw_items.size(); ++i) {
        const auto& line = m_raw_items[i];
        LauncherItem item;
        item.id = std::to_string(i);
        item.icon_name = "application-x-executable";

        size_t null_pos = line.find('\0');
        if (null_pos != std::string::npos) {
            item.title = line.substr(0, null_pos);
            item.return_value = item.title;

            std::string meta_part = line.substr(null_pos + 1);
            std::vector<std::string> tokens;
            std::stringstream ss(meta_part);
            std::string tok;
            while (std::getline(ss, tok, '\x1f')) {
                tokens.push_back(tok);
            }

            for (size_t k = 0; k + 1 < tokens.size(); k += 2) {
                std::string key = to_lower_str(tokens[k]);
                std::string val = tokens[k + 1];

                if (key == "icon") {
                    std::string expanded = expand_path(val);
                    if (has_image_extension(expanded) || expanded.find('/') != std::string::npos) {
                        item.icon_path = expanded;
                        item.is_image = true;
                    } else {
                        item.icon_name = val;
                    }
                } else if (key == "info") {
                    item.return_value = val;
                } else if (key == "meta") {
                    item.meta_tags = val;
                } else if (key == "actions") {
                    item.custom_actions_spec = val;
                } else if (key == "nonselectable") {
                    val = to_lower_str(val);
                    item.non_selectable = (val == "true" || val == "1");
                }
            }
        } else {
            std::string expanded = expand_path(line);
            if (has_image_extension(expanded) && (expanded[0] == '/' || expanded.find('/') != std::string::npos)) {
                item.title = expanded.substr(expanded.find_last_of("/\\") + 1);
                item.icon_path = expanded;
                item.is_image = true;
                item.return_value = line;
            } else {
                item.title = line;
                item.return_value = line;
            }
        }

        int s = 1;
        if (!filter_text.empty()) {
            s = fuzzy_score(to_lower_str(item.title), lower_filter);
            if (!item.meta_tags.empty()) {
                s = std::max(s, fuzzy_score(to_lower_str(item.meta_tags), lower_filter) - 50);
            }
            if (s <= 0) continue;
        }

        scored.push_back({s, std::move(item)});
    }
    if (!filter_text.empty()) {
        std::stable_sort(scored.begin(), scored.end(), [](const auto& a, const auto& b) {
            return a.first > b.first;
        });
    }
    std::vector<LauncherItem> results;
    results.reserve(scored.size());
    for (auto& kv : scored) results.push_back(std::move(kv.second));
    return results;
}

void ScriptProvider::activate(const LauncherItem& item) {
    if (item.non_selectable) return;
    std::string full_path = expand_path(m_script_path);
    std::string choice = item.return_value.empty() ? item.title : item.return_value;

    pid_t pid = fork();
    if (pid == 0) {
        setsid();
        execl("/bin/sh", "sh", "-c", "exec \"$1\" \"$2\"", "miqulauncher-script",
              full_path.c_str(), choice.c_str(), nullptr);
        _exit(127);
    }
}

} // namespace miqu
