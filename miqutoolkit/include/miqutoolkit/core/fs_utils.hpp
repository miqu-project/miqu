#pragma once

#include <string>
#include <vector>
#include <algorithm>
#include <filesystem>
#include <cctype>
#include <cstdlib>

namespace miqu {
namespace fs = std::filesystem;

class FsUtils {
public:
    static std::string expand_user_path(const std::string& path) {
        if (!path.empty() && path[0] == '~' && (path.size() == 1 || path[1] == '/')) {
            const char* home = std::getenv("HOME");
            if (home) {
                return std::string(home) + path.substr(1);
            }
        }
        return path;
    }

    static bool has_image_extension(const std::string& path) {
        std::string lower = path;
        std::transform(lower.begin(), lower.end(), lower.begin(),
                       [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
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

    static bool is_image_file(const std::string& path) {
        std::string expanded = expand_user_path(path);
        if (!has_image_extension(expanded)) return false;
        std::error_code ec;
        return fs::is_regular_file(expanded, ec);
    }

    static std::string get_user_config_dir(const std::string& app_name = "") {
        const char* xdg_config = std::getenv("XDG_CONFIG_HOME");
        std::string base;
        if (xdg_config && *xdg_config) {
            base = xdg_config;
        } else {
            const char* home = std::getenv("HOME");
            if (home && *home) {
                base = std::string(home) + "/.config";
            }
        }
        if (base.empty()) return "";
        if (!app_name.empty()) {
            return base + "/" + app_name;
        }
        return base;
    }

    static std::string get_user_config_file(const std::string& app_name, const std::string& filename = "") {
        std::string dir = get_user_config_dir(app_name);
        if (dir.empty()) return "";
        std::string fname = !filename.empty() ? filename : (app_name + ".conf");
        return dir + "/" + fname;
    }

    static std::string get_system_config_file(const std::string& app_name, const std::string& filename = "") {
        std::string fname = !filename.empty() ? filename : (app_name + ".conf");
        for (const char* prefix : {"/usr/share", "/usr/local/share", "/etc"}) {
            std::string cand = std::string(prefix) + "/" + app_name + "/" + fname;
            std::error_code ec;
            if (fs::exists(cand, ec)) {
                return cand;
            }
        }
        return "/usr/share/" + app_name + "/" + fname;
    }

    static std::string init_user_config(
        const std::string& app_name,
        const std::string& main_file = "",
        const std::vector<std::string>& additional_files = {}
    );
};

} // namespace miqu
