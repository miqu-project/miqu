#include "ipc_windows.hpp"

#include <cctype>
#include <cstdlib>
#include <sstream>
#include <sys/wait.h>
#include <unistd.h>

namespace miqushot {

namespace {

std::string run_miquctl_json(const char* subcommand) {
    int pipefd[2];
    if (pipe(pipefd) != 0) return "";

    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        return "";
    }

    if (pid == 0) {
        close(pipefd[0]);
        dup2(pipefd[1], STDOUT_FILENO);
        close(pipefd[1]);
        const char* argv[] = {"miquctl", "-j", subcommand, nullptr};
        execvp("miquctl", const_cast<char* const*>(argv));
        _exit(127);
    }

    close(pipefd[1]);
    std::string output;
    char buf[4096];
    ssize_t n;
    while ((n = read(pipefd[0], buf, sizeof(buf))) > 0) {
        output.append(buf, static_cast<size_t>(n));
    }
    close(pipefd[0]);

    int status = 0;
    waitpid(pid, &status, 0);
    if (!WIFEXITED(status) || WEXITSTATUS(status) != 0) {
        return "";
    }
    return output;
}

bool extract_int(const std::string& obj, const std::string& key, int& out) {
    std::string needle = "\"" + key + "\":";
    size_t pos = obj.find(needle);
    if (pos == std::string::npos) return false;
    pos += needle.size();
    while (pos < obj.size() && std::isspace(static_cast<unsigned char>(obj[pos]))) pos++;
    try {
        out = std::stoi(obj.substr(pos));
        return true;
    } catch (...) {
        return false;
    }
}

bool extract_uint64(const std::string& obj, const std::string& key, uint64_t& out) {
    std::string needle = "\"" + key + "\":";
    size_t pos = obj.find(needle);
    if (pos == std::string::npos) return false;
    pos += needle.size();
    while (pos < obj.size() && std::isspace(static_cast<unsigned char>(obj[pos]))) pos++;
    try {
        out = std::stoull(obj.substr(pos));
        return true;
    } catch (...) {
        return false;
    }
}

bool extract_bool(const std::string& obj, const std::string& key, bool& out) {
    std::string needle = "\"" + key + "\":";
    size_t pos = obj.find(needle);
    if (pos == std::string::npos) return false;
    pos += needle.size();
    while (pos < obj.size() && std::isspace(static_cast<unsigned char>(obj[pos]))) pos++;
    if (obj.compare(pos, 4, "true") == 0) {
        out = true;
        return true;
    }
    if (obj.compare(pos, 5, "false") == 0) {
        out = false;
        return true;
    }
    return false;
}

std::string extract_string(const std::string& obj, const std::string& key) {
    std::string needle = "\"" + key + "\":\"";
    size_t pos = obj.find(needle);
    if (pos == std::string::npos) return "";
    pos += needle.size();
    std::string res;
    bool esc = false;
    for (size_t i = pos; i < obj.size(); ++i) {
        char c = obj[i];
        if (esc) {
            res.push_back(c);
            esc = false;
        } else if (c == '\\') {
            esc = true;
        } else if (c == '"') {
            break;
        } else {
            res.push_back(c);
        }
    }
    return res;
}

std::optional<WindowRect> parse_window_object(const std::string& obj) {
    WindowRect w;
    extract_uint64(obj, "id", w.id);
    w.title = extract_string(obj, "title");
    w.app_id = extract_string(obj, "app_id");
    extract_int(obj, "workspace_id", w.workspace_id);
    extract_bool(obj, "focused", w.focused);

    size_t gpos = obj.find("\"geometry\":");
    if (gpos == std::string::npos) return std::nullopt;
    std::string geom = obj.substr(gpos);
    if (!extract_int(geom, "x", w.x) ||
        !extract_int(geom, "y", w.y) ||
        !extract_int(geom, "width", w.width) ||
        !extract_int(geom, "height", w.height)) {
        return std::nullopt;
    }
    if (w.width <= 0 || w.height <= 0) return std::nullopt;
    return w;
}

} // namespace

int query_active_workspace_id() {
    std::string json = run_miquctl_json("activeworkspace");
    if (json.empty() || json == "null") return -1;
    int id = -1;
    if (extract_int(json, "id", id)) return id;
    return -1;
}

std::vector<WindowRect> query_windows(bool active_workspace_only) {
    std::vector<WindowRect> result;
    std::string json = run_miquctl_json("clients");
    if (json.empty() || json[0] != '[') return result;

    int active_ws = active_workspace_only ? query_active_workspace_id() : -1;

    // Split top-level objects in the JSON array by tracking brace depth outside strings.
    int depth = 0;
    bool in_str = false;
    bool esc = false;
    size_t obj_start = std::string::npos;

    for (size_t i = 0; i < json.size(); ++i) {
        char c = json[i];
        if (esc) {
            esc = false;
            continue;
        }
        if (c == '\\' && in_str) {
            esc = true;
            continue;
        }
        if (c == '"') {
            in_str = !in_str;
            continue;
        }
        if (in_str) continue;

        if (c == '{') {
            if (depth == 0) obj_start = i;
            depth++;
        } else if (c == '}') {
            depth--;
            if (depth == 0 && obj_start != std::string::npos) {
                auto parsed = parse_window_object(json.substr(obj_start, i - obj_start + 1));
                if (parsed) {
                    if (!active_workspace_only || active_ws < 0 || parsed->workspace_id == active_ws) {
                        result.push_back(std::move(*parsed));
                    }
                }
                obj_start = std::string::npos;
            }
        }
    }
    return result;
}

std::optional<WindowRect> query_active_window() {
    std::string json = run_miquctl_json("activewindow");
    if (json.empty() || json == "null") return std::nullopt;
    return parse_window_object(json);
}

} // namespace miqushot
