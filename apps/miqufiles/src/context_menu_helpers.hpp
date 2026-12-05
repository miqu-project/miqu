#pragma once

#include "explorer_view.hpp"
#include "preview_common.hpp"
#include <algorithm>
#include <cctype>
#include <chrono>
#include <cstdlib>
#include <ctime>
#include <fstream>
#include <iomanip>
#include <sstream>
#include <sys/wait.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miqu {

static constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
static constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

namespace detail {

inline int get_dialog_btn_radius(const std::shared_ptr<Config>& config) {
    return (config && config->metrics.corner_radius > 0)
        ? std::max(4, config->metrics.corner_radius / 2)
        : 6;
}

inline std::string url_encode_path(const std::string& path) {
    std::ostringstream oss;
    oss << std::uppercase << std::hex;
    for (unsigned char c : path) {
        if (std::isalnum(c) || c == '/' || c == '-' || c == '_' || c == '.' || c == '~') {
            oss << c;
        } else {
            oss << '%' << std::setw(2) << std::setfill('0') << static_cast<int>(c);
        }
    }
    return oss.str();
}

inline std::string current_iso_timestamp() {
    auto now = std::chrono::system_clock::now();
    std::time_t tt = std::chrono::system_clock::to_time_t(now);
    std::tm tm_buf{};
    localtime_r(&tt, &tm_buf);
    char buf[32];
    std::strftime(buf, sizeof(buf), "%Y-%m-%dT%H:%M:%S", &tm_buf);
    return std::string(buf);
}

inline fs::path get_trash_dir() {
    if (const char* xdg = std::getenv("XDG_DATA_HOME")) {
        if (*xdg) return fs::path(xdg) / "Trash";
    }
    if (const char* home = std::getenv("HOME")) {
        if (*home) return fs::path(home) / ".local" / "share" / "Trash";
    }
    return {};
}

inline fs::path get_desktop_dir() {
    if (const char* xdg = std::getenv("XDG_DESKTOP_DIR")) {
        if (*xdg) return fs::path(xdg);
    }
    if (const char* home = std::getenv("HOME")) {
        if (*home) return fs::path(home) / "Desktop";
    }
    return {};
}

inline fs::path make_unique_path(const fs::path& dir, const std::string& base_name, const std::string& suffix_tag = "") {
    fs::path candidate = dir / base_name;
    std::error_code ec;
    if (!fs::exists(candidate, ec) && !fs::is_symlink(candidate, ec)) {
        return candidate;
    }

    fs::path p(base_name);
    std::string stem = p.stem().string();
    std::string ext = p.extension().string();
    for (int idx = 1; idx < 10000; ++idx) {
        std::string tag = suffix_tag.empty()
            ? (" (" + std::to_string(idx) + ")")
            : (idx == 1 ? (" (" + suffix_tag + ")") : (" (" + suffix_tag + " " + std::to_string(idx) + ")"));
        candidate = dir / (stem + tag + ext);
        if (!fs::exists(candidate, ec) && !fs::is_symlink(candidate, ec)) {
            return candidate;
        }
    }
    return candidate;
}

inline bool is_subpath_of(const fs::path& child, const fs::path& parent) {
    std::error_code ec;
    fs::path c = fs::weakly_canonical(child, ec);
    fs::path p = fs::weakly_canonical(parent, ec);
    if (ec) return false;
    auto c_it = c.begin();
    auto p_it = p.begin();
    for (; p_it != p.end(); ++p_it, ++c_it) {
        if (c_it == c.end() || *c_it != *p_it) return false;
    }
    return true;
}

inline std::string to_lower_ext(const fs::path& p) {
    std::string ext = p.extension().string();
    std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return std::tolower(c); });
    return ext;
}

inline bool spawn_in_dir(const fs::path& dir, const std::vector<std::string>& argv) {
    if (argv.empty()) return false;
    pid_t pid = fork();
    if (pid < 0) return false;
    if (pid == 0) {
        setsid();
        pid_t grandchild = fork();
        if (grandchild < 0) _exit(127);
        if (grandchild > 0) _exit(0);
        if (!dir.empty()) {
            (void)chdir(dir.c_str());
        }
        std::vector<char*> c_args;
        c_args.reserve(argv.size() + 1);
        for (const auto& s : argv) {
            c_args.push_back(const_cast<char*>(s.c_str()));
        }
        c_args.push_back(nullptr);
        execvp(c_args[0], c_args.data());
        _exit(127);
    }
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    return true;
}

} // namespace detail
using namespace detail;

} // namespace miqu
