#include "miller_view.hpp"
#include "preview_common.hpp"
#include "monitor_backend.hpp"
#include <miquproc/process_utils.hpp>
#include <miqutoolkit/view/popup_window.hpp>
#include <miqutoolkit/view/edit_text.hpp>
#include <miqutoolkit/view/frame_layout.hpp>
#include <miqutoolkit/core/app_engine.hpp>
#include <algorithm>
#include <chrono>
#include <iomanip>
#include <sstream>
#include <fstream>
#include <unordered_map>
#include <unordered_set>
#include <set>
#include <filesystem>
#include <thread>
#include <cstring>
#include <unistd.h>
#include <dlfcn.h>

namespace fs = std::filesystem;

namespace miqu {
static std::string expand_wallpaper_path(const std::string& path) {
    if (path.empty() || path[0] != '~') return path;
    const char* home = std::getenv("HOME");
    if (!home) return path;
    if (path.size() == 1) return std::string(home);
    if (path[1] == '/') return std::string(home) + path.substr(1);
    return path;
}

static FitMode wallpaper_str_to_fit_mode(const std::string& mode_str) {
    std::string s = mode_str;
    std::transform(s.begin(), s.end(), s.begin(), ::tolower);
    if (s == "fit" || s == "contain") return FitMode::Contain;
    if (s == "stretch" || s == "fill") return FitMode::Fill;
    if (s == "center") return FitMode::Center;
    if (s == "tile") return FitMode::Tile;
    return FitMode::Cover;
}

static std::string trim_val(const std::string& str) {
    size_t first = str.find_first_not_of(" \t\r\n\"'");
    if (first == std::string::npos) return "";
    size_t last = str.find_last_not_of(" \t\r\n\"'");
    return str.substr(first, (last - first + 1));
}

static bool load_miqubg_wallpaper_config(std::string& image_path, std::string& fit_mode, std::string& bg_color, const std::string& target_monitor = "All Displays") {
    const char* home = std::getenv("HOME");
    fs::path target_conf;
    if (home) {
        fs::path user_conf = fs::path(home) / ".config" / "miqubg" / "miqubg.conf";
        if (fs::exists(user_conf)) {
            target_conf = user_conf;
        }
    }
    if (target_conf.empty()) {
        for (const char* p : {"/usr/share/miqubg/miqubg.conf", "/usr/local/share/miqubg/miqubg.conf", "assets/miqubg.conf", "shell/miqubg/assets/miqubg.conf"}) {
            if (fs::exists(p)) {
                target_conf = p;
                break;
            }
        }
    }
    if (target_conf.empty() || !fs::exists(target_conf)) return false;

    std::ifstream in(target_conf);
    if (!in.is_open()) return false;

    bool is_global_target = (target_monitor.empty() || target_monitor == "All Displays" || target_monitor == "*");
    std::string current_section = "general";

    std::string global_img, global_mode, global_color;
    bool found_global = false;

    std::string specific_img, specific_mode, specific_color;
    bool found_specific = false;

    std::string line;
    while (std::getline(in, line)) {
        std::string trimmed = trim_val(line);
        if (trimmed.empty() || trimmed[0] == '#' || trimmed[0] == ';') continue;

        if (trimmed.front() == '[' && trimmed.back() == ']') {
            std::string sec = trim_val(trimmed.substr(1, trimmed.size() - 2));
            std::string sec_lower = sec;
            std::transform(sec_lower.begin(), sec_lower.end(), sec_lower.begin(), ::tolower);
            if (sec_lower.rfind("output:", 0) == 0) {
                current_section = sec.substr(7);
            } else {
                current_section = sec_lower;
            }
            continue;
        }

        size_t eq = trimmed.find('=');
        if (eq == std::string::npos) continue;
        std::string key = trim_val(trimmed.substr(0, eq));
        std::string val = trim_val(trimmed.substr(eq + 1));
        std::string k_lower = key;
        std::transform(k_lower.begin(), k_lower.end(), k_lower.begin(), ::tolower);

        if (k_lower == "wallpaper") {
            std::istringstream ss(val);
            std::string tok;
            std::vector<std::string> tokens;
            while (std::getline(ss, tok, ',')) {
                tokens.push_back(trim_val(tok));
            }

            std::string entry_mon = "";
            std::string entry_img = "";
            std::string entry_mode = "Cover";
            std::string entry_col = "#000000";

            if (tokens.size() == 1) {
                entry_img = tokens[0];
                if (current_section != "general") entry_mon = current_section;
            } else if (tokens.size() >= 2) {
                if (tokens[0].rfind('/', 0) == 0 || tokens[0].rfind('~', 0) == 0) {
                    entry_img = tokens[0];
                    entry_mode = tokens[1];
                    if (tokens.size() >= 3) entry_col = tokens[2];
                    if (current_section != "general") entry_mon = current_section;
                } else {
                    entry_mon = tokens[0];
                    entry_img = tokens[1];
                    if (tokens.size() >= 3) entry_mode = tokens[2];
                    if (tokens.size() >= 4) entry_col = tokens[3];
                }
            }

            if (entry_mon.empty() || entry_mon == "*") {
                global_img = entry_img;
                global_mode = entry_mode;
                global_color = entry_col;
                found_global = true;
            } else if (!is_global_target && entry_mon == target_monitor) {
                specific_img = entry_img;
                specific_mode = entry_mode;
                specific_color = entry_col;
                found_specific = true;
            }
        }
    }

    if (!is_global_target && found_specific) {
        image_path = specific_img;
        fit_mode = specific_mode;
        bg_color = specific_color;
        return true;
    } else if (found_global) {
        image_path = global_img;
        fit_mode = global_mode;
        bg_color = global_color;
        return true;
    }

    return false;
}

static bool sync_miqubg_wallpaper_config(const std::string& image_path, const std::string& fit_mode, const std::string& bg_color = "#000000", const std::string& target_monitor = "All Displays") {
    const char* home = std::getenv("HOME");
    if (!home) return false;

    fs::path bg_dir = fs::path(home) / ".config" / "miqubg";
    std::error_code ec;
    if (!fs::exists(bg_dir, ec) || !fs::exists(bg_dir / "miqubg.conf", ec)) {
        // Fresh install: initialize complete standard configuration via miqubg
        miquproc::exec_capture({"miqubg", "--init-config"});
    }
    if (!fs::exists(bg_dir, ec)) {
        fs::create_directories(bg_dir, ec);
    }
    fs::path miqubg_conf = bg_dir / "miqubg.conf";
    if (!fs::exists(miqubg_conf, ec)) {
        for (const char* p : {"/usr/share/miqubg/miqubg.conf", "/usr/local/share/miqubg/miqubg.conf", "assets/miqubg.conf", "shell/miqubg/assets/miqubg.conf"}) {
            if (fs::exists(p, ec)) {
                fs::copy_file(p, miqubg_conf, fs::copy_options::overwrite_existing, ec);
                break;
            }
        }
    }

    std::string mode_str = "cover";
    std::string lower = fit_mode;
    std::transform(lower.begin(), lower.end(), lower.begin(), ::tolower);
    if (lower == "fit" || lower == "contain") mode_str = "contain";
    else if (lower == "stretch" || lower == "fill") mode_str = "fill";
    else if (lower == "center") mode_str = "center";
    else if (lower == "tile") mode_str = "tile";
    else mode_str = "cover";

    bool is_global = (target_monitor.empty() || target_monitor == "All Displays" || target_monitor == "*");

    std::vector<std::string> lines;
    bool replaced = false;
    std::string current_section = "general";

    if (fs::exists(miqubg_conf)) {
        std::ifstream in(miqubg_conf);
        if (in.is_open()) {
            std::string line;
            while (std::getline(in, line)) {
                std::string t = trim_val(line);
                if (t.front() == '[' && t.back() == ']') {
                    std::string sec = trim_val(t.substr(1, t.size() - 2));
                    std::string sec_lower = sec;
                    std::transform(sec_lower.begin(), sec_lower.end(), sec_lower.begin(), ::tolower);
                    if (sec_lower.rfind("output:", 0) == 0) {
                        current_section = sec.substr(7);
                    } else {
                        current_section = sec_lower;
                    }
                    lines.push_back(line);
                    continue;
                }

                std::string t_lower = t;
                std::transform(t_lower.begin(), t_lower.end(), t_lower.begin(), ::tolower);
                if (t_lower.rfind("wallpaper", 0) == 0) {
                    size_t eq = t.find('=');
                    if (eq != std::string::npos) {
                        std::string val = trim_val(t.substr(eq + 1));
                        std::istringstream ss(val);
                        std::string tok;
                        std::vector<std::string> tokens;
                        while (std::getline(ss, tok, ',')) {
                            tokens.push_back(trim_val(tok));
                        }

                        std::string entry_mon = "";
                        if (tokens.size() == 1) {
                            if (current_section != "general") entry_mon = current_section;
                        } else if (tokens.size() >= 2) {
                            if (tokens[0].rfind('/', 0) == 0 || tokens[0].rfind('~', 0) == 0) {
                                if (current_section != "general") entry_mon = current_section;
                            } else {
                                entry_mon = tokens[0];
                            }
                        }

                        if (is_global && (entry_mon.empty() || entry_mon == "*")) {
                            lines.push_back("wallpaper = , " + image_path + ", " + mode_str + ", " + bg_color);
                            replaced = true;
                            continue;
                        } else if (!is_global && entry_mon == target_monitor) {
                            lines.push_back("wallpaper = " + target_monitor + ", " + image_path + ", " + mode_str + ", " + bg_color);
                            replaced = true;
                            continue;
                        }
                    }
                }
                lines.push_back(line);
            }
        }
    }

    if (!replaced) {
        if (is_global) {
            lines.push_back("wallpaper = , " + image_path + ", " + mode_str + ", " + bg_color);
        } else {
            lines.push_back("wallpaper = " + target_monitor + ", " + image_path + ", " + mode_str + ", " + bg_color);
        }
    }

    std::ofstream out(miqubg_conf);
    if (!out.is_open()) return false;
    for (const auto& l : lines) {
        out << l << "\n";
    }
    out.flush();
    out.close();

    // If miqubg daemon is not currently running, launch it in the background
    if (!miquproc::exec_capture({"miqubg", "status"}).ok()) {
        miquproc::exec_detached({"miqubg"});
    }

    return true;
}

struct ColorPreset {
    std::string id;
    std::string name;
    Color primary;
    Color secondary;
    Color tertiary;
};

static bool is_dark_mode_enabled() {
    std::vector<std::string> search_paths;
    const char* home = std::getenv("HOME");
    if (home) {
        search_paths.push_back(std::string(home) + "/.config/miqusettings/darkmode");
    }
    search_paths.push_back("assets/darkmode");
    search_paths.push_back("../assets/darkmode");
    search_paths.push_back("miqu/apps/miqusettings/assets/darkmode");
    search_paths.push_back("/usr/share/miqusettings/darkmode");
    search_paths.push_back("/usr/local/share/miqusettings/darkmode");

    for (const auto& path : search_paths) {
        std::error_code ec;
        if (fs::exists(path, ec) && fs::is_regular_file(path, ec)) {
            std::ifstream f(path);
            std::string content;
            if (f >> content) {
                std::transform(content.begin(), content.end(), content.begin(), ::tolower);
                if (content == "on" || content == "true" || content == "1" || content == "dark") {
                    return true;
                } else if (content == "off" || content == "false" || content == "0" || content == "light") {
                    return false;
                }
            }
        }
    }

    return true;
}

static void set_dark_mode_enabled(bool enabled) {
    std::string val = enabled ? "on\n" : "off\n";

    const char* home = std::getenv("HOME");
    if (home) {
        std::string user_dir = std::string(home) + "/.config/miqusettings";
        std::error_code ec;
        fs::create_directories(user_dir, ec);
        std::ofstream f(user_dir + "/darkmode");
        if (f.is_open()) {
            f << val;
        }
    }
}

static int get_transparency() {
    const char* home = std::getenv("HOME");
    if (home) {
        std::ifstream f(std::string(home) + "/.config/miqusettings/transparency");
        std::string s;
        if (f >> s && !s.empty()) {
            std::string num_str;
            for (char c : s) if (std::isdigit(c)) num_str += c;
            if (!num_str.empty()) {
                return std::clamp(std::stoi(num_str), 0, 100);
            }
        }
    }
    return 100;
}

static void set_transparency(int percent) {
    int val = std::clamp(percent, 0, 100);
    const char* home = std::getenv("HOME");
    if (home) {
        std::string user_dir = std::string(home) + "/.config/miqusettings";
        std::error_code ec;
        fs::create_directories(user_dir, ec);
        std::ofstream f(user_dir + "/transparency");
        if (f.is_open()) {
            f << val << "%\n";
        }
    }
}

static std::string find_schemes_toml_path() {
    std::vector<std::string> search_paths;
    const char* home = std::getenv("HOME");
    if (home) {
        search_paths.push_back(std::string(home) + "/.config/miqusettings/schemes.toml");
    }
    search_paths.push_back("assets/schemes.toml");
    search_paths.push_back("../assets/schemes.toml");
    search_paths.push_back("miqu/apps/miqusettings/assets/schemes.toml");
    search_paths.push_back("/usr/share/miqusettings/schemes.toml");
    search_paths.push_back("/usr/local/share/miqusettings/schemes.toml");

    for (const auto& path : search_paths) {
        std::error_code ec;
        if (fs::exists(path, ec) && fs::is_regular_file(path, ec)) {
            return path;
        }
    }
    return "";
}

static std::vector<ColorPreset> load_preset_schemes_from_toml(const std::string& path, bool dark_mode) {
    std::ifstream file(path);
    if (!file.is_open()) return {};

    std::string target_mode = dark_mode ? "dark" : "light";

    struct SchemeData {
        std::string id;
        std::string display_name;
        std::string primary;
        std::string accent;
        std::string surface;
    };

    std::vector<SchemeData> schemes;
    std::unordered_map<std::string, size_t> id_to_index;

    std::string line;
    std::string current_section;

    auto trim = [](const std::string& s) -> std::string {
        size_t first = s.find_first_not_of(" \t\r\n");
        if (first == std::string::npos) return "";
        size_t last = s.find_last_not_of(" \t\r\n");
        return s.substr(first, (last - first + 1));
    };

    auto strip_quotes = [](const std::string& s) -> std::string {
        if (s.size() >= 2 && ((s.front() == '"' && s.back() == '"') || (s.front() == '\'' && s.back() == '\''))) {
            return s.substr(1, s.size() - 2);
        }
        return s;
    };

    while (std::getline(file, line)) {
        std::string trimmed = trim(line);
        if (trimmed.empty() || trimmed[0] == '#') continue;

        if (trimmed.front() == '[' && trimmed.back() == ']') {
            current_section = trim(trimmed.substr(1, trimmed.size() - 2));
            if (current_section.find('.') == std::string::npos) {
                std::string sid = current_section;
                if (id_to_index.find(sid) == id_to_index.end()) {
                    id_to_index[sid] = schemes.size();
                    SchemeData sd;
                    sd.id = sid;
                    sd.display_name = sid;
                    schemes.push_back(sd);
                }
            }
            continue;
        }

        size_t eq_pos = trimmed.find('=');
        if (eq_pos == std::string::npos) continue;

        std::string key = trim(trimmed.substr(0, eq_pos));
        std::string val = strip_quotes(trim(trimmed.substr(eq_pos + 1)));

        if (current_section.find('.') == std::string::npos) {
            std::string sid = current_section;
            if (id_to_index.find(sid) != id_to_index.end()) {
                if (key == "display_name") {
                    schemes[id_to_index[sid]].display_name = val;
                }
            }
        } else {
            std::stringstream ss(current_section);
            std::string sid, smode, sapp;
            if (std::getline(ss, sid, '.') && std::getline(ss, smode, '.') && std::getline(ss, sapp, '.')) {
                if (smode == target_mode) {
                    if (id_to_index.find(sid) == id_to_index.end()) {
                        id_to_index[sid] = schemes.size();
                        SchemeData sd;
                        sd.id = sid;
                        sd.display_name = sid;
                        schemes.push_back(sd);
                    }
                    size_t idx = id_to_index[sid];
                    if (sapp == "miqutoolkit") {
                        if (key == "primary" && schemes[idx].primary.empty()) schemes[idx].primary = val;
                        if (key == "surface" && schemes[idx].surface.empty()) schemes[idx].surface = val;
                        if (key == "surface_variant" && schemes[idx].accent.empty()) schemes[idx].accent = val;
                    } else if (sapp == "gtk") {
                        if (key == "accent_color" || key == "accent_bg_color") schemes[idx].accent = val;
                    } else if (sapp == "kitty") {
                        if ((key == "active_border_color" || key == "selection_background") && schemes[idx].accent.empty()) schemes[idx].accent = val;
                    }
                }
            }
        }
    }

    std::vector<ColorPreset> result;
    for (const auto& sd : schemes) {
        if (!sd.primary.empty()) {
            Color p = Color::from_hex(sd.primary);
            Color a = !sd.accent.empty() ? Color::from_hex(sd.accent) : p;
            Color s = !sd.surface.empty() ? Color::from_hex(sd.surface) : Config::get()->colors.surface;
            result.push_back({sd.id, sd.display_name, p, a, s});
        }
    }
    return result;
}

static std::vector<ColorPreset> load_active_preset_schemes() {
    bool dark = is_dark_mode_enabled();
    std::string toml_path = find_schemes_toml_path();
    if (!toml_path.empty()) {
        auto loaded = load_preset_schemes_from_toml(toml_path, dark);
        if (!loaded.empty()) {
            return loaded;
        }
    }
    return {
        {"sapphire",   "Sapphire",   Color::from_hex("#3584e4"), Color::from_hex("#78aeed"), Color::from_hex("#1c3d5a")},
        {"emerald",    "Emerald",    Color::from_hex("#2ec27e"), Color::from_hex("#8ff0a4"), Color::from_hex("#1b4332")},
        {"sunset",     "Sunset",     Color::from_hex("#e66100"), Color::from_hex("#f6a65e"), Color::from_hex("#5c2600")},
        {"lavender",   "Lavender",   Color::from_hex("#9141ac"), Color::from_hex("#dc8add"), Color::from_hex("#3d1a47")},
        {"arctic",     "Arctic",     Color::from_hex("#00a896"), Color::from_hex("#02c39a"), Color::from_hex("#05383b")},
        {"rose",       "Rose",       Color::from_hex("#e01b24"), Color::from_hex("#f88379"), Color::from_hex("#5c060a")},
        {"caramel",    "Caramel",    Color::from_hex("#c678dd"), Color::from_hex("#e5c07b"), Color::from_hex("#2c2530")},
        {"monochrome", "Monochrome", Color::from_hex("#7f8c8d"), Color::from_hex("#bdc3c7"), Color::from_hex("#2c3e50")}
    };
}

static int s_selected_scheme_idx = 0;

struct SchemeFullData {
    std::string id;
    std::string display_name;
    std::unordered_map<std::string, std::string> miqutoolkit;
    std::vector<std::pair<std::string, std::string>> gtk;
    std::unordered_map<std::string, std::string> kitty;
};

static std::string get_current_scheme_id() {
    const char* home = std::getenv("HOME");
    if (home) {
        std::ifstream f(std::string(home) + "/.config/miqusettings/current_scheme");
        std::string id;
        if (f >> id && !id.empty()) {
            return id;
        }
    }
    return "catppuccin";
}

static bool load_scheme_full_data(const std::string& toml_path, const std::string& target_id, bool dark_mode, SchemeFullData& out_data) {
    std::ifstream file(toml_path);
    if (!file.is_open()) return false;

    std::string target_mode = dark_mode ? "dark" : "light";
    out_data.id = target_id;
    out_data.display_name = target_id;

    std::string line;
    std::string current_section;

    auto trim = [](const std::string& s) -> std::string {
        size_t first = s.find_first_not_of(" \t\r\n");
        if (first == std::string::npos) return "";
        size_t last = s.find_last_not_of(" \t\r\n");
        return s.substr(first, (last - first + 1));
    };

    auto strip_quotes = [](const std::string& s) -> std::string {
        if (s.size() >= 2 && ((s.front() == '"' && s.back() == '"') || (s.front() == '\'' && s.back() == '\''))) {
            return s.substr(1, s.size() - 2);
        }
        return s;
    };

    while (std::getline(file, line)) {
        std::string trimmed = trim(line);
        if (trimmed.empty() || trimmed[0] == '#') continue;

        if (trimmed.front() == '[' && trimmed.back() == ']') {
            current_section = trim(trimmed.substr(1, trimmed.size() - 2));
            continue;
        }

        size_t eq_pos = trimmed.find('=');
        if (eq_pos == std::string::npos) continue;

        std::string key = trim(trimmed.substr(0, eq_pos));
        std::string val = strip_quotes(trim(trimmed.substr(eq_pos + 1)));

        if (current_section == target_id) {
            if (key == "display_name") out_data.display_name = val;
        } else {
            std::stringstream ss(current_section);
            std::string sid, smode, sapp;
            if (std::getline(ss, sid, '.') && std::getline(ss, smode, '.') && std::getline(ss, sapp, '.')) {
                if (sid == target_id && smode == target_mode) {
                    if (sapp == "miqutoolkit") {
                        out_data.miqutoolkit[key] = val;
                    } else if (sapp == "gtk") {
                        out_data.gtk.emplace_back(key, val);
                    } else if (sapp == "kitty") {
                        out_data.kitty[key] = val;
                    }
                }
            }
        }
    }

    return !out_data.miqutoolkit.empty();
}

static void update_electron_ide_theme(bool dark_mode, const SchemeFullData& data) {
    const char* home = std::getenv("HOME");
    if (!home) return;
    fs::path home_path(home);
    fs::path gemini_cfg = home_path / ".gemini/config/config.json";

    std::string bg_hex = dark_mode ? "#111318" : "#f6faff";
    std::string primary_hex = dark_mode ? "#a9c7ff" : "#003853";
    std::string fg_hex = dark_mode ? "#e2e2e9" : "#000000";

    auto it_bg = data.miqutoolkit.find("background");
    if (it_bg != data.miqutoolkit.end() && it_bg->second.size() >= 7 && it_bg->second[0] == '#') {
        bg_hex = it_bg->second.substr(0, 7);
    }
    auto it_pri = data.miqutoolkit.find("primary");
    if (it_pri != data.miqutoolkit.end() && it_pri->second.size() >= 7 && it_pri->second[0] == '#') {
        primary_hex = it_pri->second.substr(0, 7);
    }
    auto it_fg = data.miqutoolkit.find("on_background");
    if (it_fg == data.miqutoolkit.end()) it_fg = data.miqutoolkit.find("on_surface");
    if (it_fg != data.miqutoolkit.end() && it_fg->second.size() >= 7 && it_fg->second[0] == '#') {
        fg_hex = it_fg->second.substr(0, 7);
    }

    std::string target_mode_str = dark_mode ? "THEME_MODE_DARK" : "THEME_MODE_LIGHT";
    std::string seed_key = dark_mode ? "customThemeSeedsDark" : "customThemeSeedsLight";

    // 1. Update config.json on disk
    std::error_code ec;
    if (fs::exists(gemini_cfg, ec)) {
        std::ifstream in(gemini_cfg);
        if (in.is_open()) {
            std::stringstream buf;
            buf << in.rdbuf();
            std::string content = buf.str();
            in.close();

            // Patch themeMode
            size_t pos = content.find("\"themeMode\"");
            if (pos != std::string::npos) {
                size_t colon = content.find(':', pos);
                size_t q1 = content.find('"', colon);
                size_t q2 = content.find('"', q1 + 1);
                if (q1 != std::string::npos && q2 != std::string::npos) {
                    content.replace(q1 + 1, q2 - q1 - 1, target_mode_str);
                }
            }

            // Patch seed_key values
            size_t s_pos = content.find("\"" + seed_key + "\"");
            if (s_pos != std::string::npos) {
                auto patch_field = [&](const std::string& field, const std::string& val) {
                    size_t f_pos = content.find("\"" + field + "\"", s_pos);
                    if (f_pos != std::string::npos && f_pos < s_pos + 200) {
                        size_t col = content.find(':', f_pos);
                        size_t val_q1 = content.find('"', col);
                        size_t val_q2 = content.find('"', val_q1 + 1);
                        if (val_q1 != std::string::npos && val_q2 != std::string::npos) {
                            content.replace(val_q1 + 1, val_q2 - val_q1 - 1, val);
                        }
                    }
                };
                patch_field("background", bg_hex);
                patch_field("primary", primary_hex);
                patch_field("foregroundOverride", fg_hex);
            }

            std::ofstream out(gemini_cfg);
            if (out.is_open()) {
                out << content;
            }
        }
    }

    // 2. Live update running Antigravity instance via Connect-RPC
    std::string port, token;

    // Try finding port from language_server.log
    fs::path lang_log = home_path / ".config/Antigravity/logs/language_server.log";
    if (fs::exists(lang_log, ec)) {
        std::ifstream lf(lang_log);
        if (lf.is_open()) {
            std::string line;
            std::vector<std::string> llines;
            while (std::getline(lf, line)) {
                llines.push_back(line);
            }
            for (auto rit = llines.rbegin(); rit != llines.rend(); ++rit) {
                if (rit->find("Language server listening on random port at ") != std::string::npos &&
                    rit->find("for HTTPS") != std::string::npos) {
                    size_t at_pos = rit->find(" at ");
                    if (at_pos != std::string::npos) {
                        size_t sp = rit->find(' ', at_pos + 4);
                        if (sp != std::string::npos) {
                            port = rit->substr(at_pos + 4, sp - (at_pos + 4));
                            break;
                        }
                    }
                }
            }
        }
    }

    // Try finding live csrf token from /proc/*/cmdline
    for (const auto& entry : fs::directory_iterator("/proc", ec)) {
        if (!entry.is_directory(ec)) continue;
        std::string filename = entry.path().filename().string();
        if (filename.empty() || !std::isdigit(static_cast<unsigned char>(filename[0]))) continue;
        fs::path cmdline_path = entry.path() / "cmdline";
        std::ifstream cf(cmdline_path, std::ios::binary);
        if (!cf.is_open()) continue;
        std::string arg;
        bool found_csrf = false;
        while (std::getline(cf, arg, '\0')) {
            if (found_csrf) {
                token = arg;
                break;
            }
            if (arg == "--csrf_token") {
                found_csrf = true;
            }
        }
        if (!token.empty()) break;
    }

    // Fallback: search main.log if port or token still empty
    if (port.empty() || token.empty()) {
        fs::path main_log = home_path / ".config/Antigravity/logs/main.log";
        if (fs::exists(main_log, ec)) {
            std::ifstream mf(main_log);
            if (mf.is_open()) {
                std::string line;
                std::vector<std::string> mlines;
                while (std::getline(mf, line)) {
                    mlines.push_back(line);
                }
                for (auto rit = mlines.rbegin(); rit != mlines.rend(); ++rit) {
                    if (port.empty()) {
                        size_t p_found = rit->find("Port changed! Reloading all windows with URL: https://127.0.0.1:");
                        if (p_found != std::string::npos) {
                            size_t colon = rit->find("127.0.0.1:", p_found);
                            if (colon != std::string::npos) {
                                size_t start = colon + 10;
                                size_t slash = rit->find('/', start);
                                if (slash != std::string::npos) {
                                    port = rit->substr(start, slash - start);
                                }
                            }
                        }
                    }
                    if (token.empty()) {
                        size_t t_found = rit->find("--csrf_token");
                        if (t_found != std::string::npos) {
                            size_t start = t_found + 12;
                            while (start < rit->length() && (rit->at(start) == ' ' || rit->at(start) == '\t')) start++;
                            size_t end = start;
                            while (end < rit->length() && rit->at(end) != ' ' && rit->at(end) != '\t' && rit->at(end) != '\r' && rit->at(end) != '\n') end++;
                            token = rit->substr(start, end - start);
                        }
                    }
                    if (!port.empty() && !token.empty()) break;
                }
            }
        }
    }

    if (!port.empty() && !token.empty()) {
        std::string rpc_url = "https://127.0.0.1:" + port + "/exa.language_server_pb.LanguageServerService/JetboxWriteState";
        std::string payload = "{\"userConfig\":{\"userSettings\":{\"themeMode\":\"" + target_mode_str +
                              "\",\"" + seed_key + "\":{\"background\":\"" + bg_hex +
                              "\",\"primary\":\"" + primary_hex +
                              "\",\"foregroundOverride\":\"" + fg_hex + "\"}}}}";

        miquproc::exec_detached({
            "curl", "-k", "-s", "--connect-timeout", "1", "-m", "2",
            "-X", "POST", rpc_url,
            "-H", "Content-Type: application/json",
            "-H", "Connect-Protocol-Version: 1",
            "-H", "X-Codeium-Csrf-Token: " + token,
            "-d", payload
        });
    }
}

static bool apply_scheme_preset(const std::string& scheme_id, bool dark_mode, bool show_notification = true) {
    std::string toml_path = find_schemes_toml_path();
    if (toml_path.empty()) return false;

    SchemeFullData data;
    if (!load_scheme_full_data(toml_path, scheme_id, dark_mode, data)) {
        return false;
    }

    const char* home = std::getenv("HOME");
    if (!home) return false;

    std::string current_dir = std::string(home) + "/.config/miqusettings/current";
    std::error_code ec;
    fs::create_directories(current_dir, ec);

    // Save persistent current_scheme
    {
        std::ofstream f(std::string(home) + "/.config/miqusettings/current_scheme");
        if (f.is_open()) {
            f << scheme_id << "\n";
        }
    }

    std::string mode_str = dark_mode ? "dark" : "light";

    int trans_pct = get_transparency();
    double opacity_dec = trans_pct / 100.0;
    std::ostringstream oss_dec;
    oss_dec.precision(2);
    oss_dec << std::fixed << opacity_dec;
    std::string op_dec_str = (trans_pct >= 100) ? "1.0" : (trans_pct <= 0 ? "0.0" : oss_dec.str());

    int alpha_int = (trans_pct * 255 + 50) / 100;
    char hex_buf[4];
    std::snprintf(hex_buf, sizeof(hex_buf), "%02X", alpha_int);
    std::string alpha_hex(hex_buf);

    // 1. miqutoolkit.conf
    {
        std::ofstream f(current_dir + "/miqutoolkit.conf");
        if (f.is_open()) {
            f << "# Generated by miqusettings — Scheme: " << data.display_name << " (" << mode_str << ")\n";
            f << "[colors]\n";
            const std::vector<std::string> keys = {
                "background", "on_background", "surface", "on_surface",
                "surface_variant", "on_surface_variant", "primary", "on_primary",
                "primary_container", "on_primary_container", "outline", "outline_variant", "backdrop"
            };
            for (const auto& k : keys) {
                auto it = data.miqutoolkit.find(k);
                if (it != data.miqutoolkit.end()) {
                    std::string val = it->second;
                    if (trans_pct < 100 && val.size() >= 7 && val[0] == '#') {
                        if (k == "background" || k == "backdrop") {
                            val = val.substr(0, 7) + alpha_hex;
                        }
                    }
                    f << k << " = " << val << "\n";
                }
            }
        }
    }

    // 2. gtk.css
    {
        std::ofstream f(current_dir + "/gtk.css");
        if (f.is_open()) {
            f << "/* Generated by miqusettings — Scheme: " << data.display_name << " (" << mode_str << ") */\n";
            static const std::unordered_set<std::string> alpha_keys = {
                "window_bg_color", "theme_bg_color",
                "view_bg_color", "theme_base_color",
                "headerbar_bg_color", "headerbar_backdrop_color",
                "sidebar_bg_color", "sidebar_backdrop_color",
                "popover_bg_color", "theme_tooltip_bg_color",
                "card_bg_color", "dialog_bg_color"
            };
            for (const auto& [k, v] : data.gtk) {
                std::string out_val = v;
                if (trans_pct < 100 && v.size() >= 7 && v[0] == '#' && alpha_keys.count(k)) {
                    out_val = "alpha(" + v.substr(0, 7) + ", " + op_dec_str + ")";
                }
                f << "@define-color " << k << " " << out_val << ";\n";
            }
        }
    }

    // 3. kitty.conf
    {
        std::ofstream f(current_dir + "/kitty.conf");
        if (f.is_open()) {
            f << "# Generated by miqusettings — Scheme: " << data.display_name << " (" << mode_str << ")\n";
            f << "background_opacity " << op_dec_str << "\n";
            const std::vector<std::string> keys = {
                "background", "foreground", "cursor", "cursor_text_color",
                "selection_foreground", "selection_background",
                "active_border_color", "inactive_border_color",
                "active_tab_foreground", "active_tab_background",
                "inactive_tab_foreground", "inactive_tab_background",
                "tab_bar_background"
            };
            for (const auto& k : keys) {
                auto it = data.kitty.find(k);
                if (it != data.kitty.end()) {
                    f << k << " " << it->second << "\n";
                }
            }
            for (int i = 0; i < 16; ++i) {
                std::string ck = "color" + std::to_string(i);
                auto it = data.kitty.find(ck);
                if (it != data.kitty.end()) {
                    f << ck << " " << it->second << "\n";
                }
            }
        }
    }

    std::string scheme = dark_mode ? "prefer-dark" : "prefer-light";
    std::string opp_scheme = dark_mode ? "prefer-light" : "prefer-dark";
    std::string gtk_theme = dark_mode ? "Adwaita-dark" : "Adwaita";
    std::string opp_gtk_theme = dark_mode ? "Adwaita" : "Adwaita-dark";

    // Touch user gtk.css files so file monitors detect the updated stylesheet
    miquproc::exec_capture({"touch", std::string(home) + "/.config/gtk-3.0/gtk.css",
                  std::string(home) + "/.config/gtk-4.0/gtk.css"});

    // Pulse the theme settings to force GTK 3 & 4 D-Bus reload signals across all windows
    std::thread([opp_scheme, opp_gtk_theme, scheme, gtk_theme]() {
        miquproc::exec_capture({"gsettings", "set", "org.gnome.desktop.interface", "color-scheme", opp_scheme});
        miquproc::exec_capture({"gsettings", "set", "org.gnome.desktop.interface", "gtk-theme", opp_gtk_theme});
        std::this_thread::sleep_for(std::chrono::milliseconds(50));
        miquproc::exec_capture({"gsettings", "set", "org.gnome.desktop.interface", "color-scheme", scheme});
        miquproc::exec_capture({"gsettings", "set", "org.gnome.desktop.interface", "gtk-theme", gtk_theme});
    }).detach();

    // Restart xdg-desktop-portal-gtk daemon so file chooser dialogs immediately reflect the active theme
    std::thread([]() {
        if (!miquproc::exec_capture({"systemctl", "--user", "restart", "xdg-desktop-portal-gtk"}).ok()) {
            miquproc::exec_detached({"pkill", "-x", "xdg-desktop-portal-gtk"});
        }
    }).detach();

    // Live-reload running kitty terminals with updated colors and transparency
    miquproc::exec_detached({"killall", "-SIGUSR1", "kitty"});

    // Send desktop notification via notify-send
    if (show_notification) {
        miquproc::exec_detached({"notify-send", "-t", "2000", "-i", "preferences-desktop-theme",
                       "Theme Applied", "Active Scheme: " + data.display_name + " (" + mode_str + ")"});
    }

    // Update Electron / IDE theme
    update_electron_ide_theme(dark_mode, data);

    return true;
}

void ensure_active_theme_initialized() {
    const char* home = std::getenv("HOME");
    if (!home) return;
    std::string current_gtk = std::string(home) + "/.config/miqusettings/current/gtk.css";
    std::error_code ec;
    if (!fs::exists(current_gtk, ec)) {
        std::string cur_scheme = get_current_scheme_id();
        bool dark = is_dark_mode_enabled();
        apply_scheme_preset(cur_scheme, dark);
    }
}

MiquToolkitSourceSetupResult ensure_miqutoolkit_source_enabled() {
    MiquToolkitSourceSetupResult result;
    const char* home = std::getenv("HOME");
    if (!home || !*home) return result;

    fs::path tk_dir = fs::path(home) / ".config" / "miqutoolkit";
    fs::path tk_conf = tk_dir / "miqutoolkit.conf";
    std::error_code ec;

    if (!fs::is_regular_file(tk_conf, ec)) {
        miquproc::exec_capture({"miqutoolkit-cli", "--init-config"});
        if (!fs::is_regular_file(tk_conf, ec)) {
            fs::create_directories(tk_dir, ec);
            for (const char* p : {
                "/usr/share/miqutoolkit/miqutoolkit.conf",
                "/usr/local/share/miqutoolkit/miqutoolkit.conf",
                "/etc/miqutoolkit/miqutoolkit.conf",
                "/etc/xdg/miqutoolkit/miqutoolkit.conf",
                "assets/miqutoolkit.conf",
                "../assets/miqutoolkit.conf"
            }) {
                if (fs::exists(p, ec)) {
                    fs::copy_file(p, tk_conf, fs::copy_options::overwrite_existing, ec);
                    break;
                }
            }
        }
        if (fs::is_regular_file(tk_conf, ec)) {
            result.config_created = true;
        }
    }

    if (!fs::is_regular_file(tk_conf, ec)) {
        return result;
    }

    auto trim_ws = [](std::string s) {
        size_t first = s.find_first_not_of(" \t\r\n");
        if (first == std::string::npos) return std::string();
        size_t last = s.find_last_not_of(" \t\r\n");
        return s.substr(first, last - first + 1);
    };

    const std::string target_source = "source = ~/.config/miqusettings/current/miqutoolkit.conf";
    const std::string target_needle = "miqusettings/current/miqutoolkit.conf";

    std::ifstream in(tk_conf);
    if (!in.is_open()) return result;

    std::vector<std::string> lines;
    std::string line;
    bool already_active = false;
    bool modified = false;

    while (std::getline(in, line)) {
        std::string t = trim_ws(line);
        if (!t.empty() && t[0] == '#') {
            std::string uncommented = trim_ws(t.substr(1));
            if (uncommented.rfind("source", 0) == 0 &&
                uncommented.find('=') != std::string::npos &&
                uncommented.find(target_needle) != std::string::npos) {
                if (!already_active && !modified) {
                    lines.push_back(target_source);
                    modified = true;
                    result.source_uncommented = true;
                    continue;
                }
            }
        } else if (!t.empty()) {
            size_t c_pos = t.find('#');
            std::string no_comment = trim_ws((c_pos != std::string::npos) ? t.substr(0, c_pos) : t);
            if (no_comment.rfind("source", 0) == 0 &&
                no_comment.find('=') != std::string::npos &&
                no_comment.find(target_needle) != std::string::npos) {
                already_active = true;
            }
        }
        lines.push_back(line);
    }
    in.close();

    if (!already_active && !modified) {
        lines.push_back("");
        lines.push_back(target_source);
        modified = true;
        result.source_uncommented = true;
    }

    if (modified) {
        std::ofstream out(tk_conf);
        if (out.is_open()) {
            for (const auto& l : lines) {
                out << l << "\n";
            }
            out.flush();
        }
    }

    return result;
}

void MillerView::show_first_time_theming_note_popup() {
    if (m_active_popup) {
        m_active_popup->dismiss();
        m_active_popup = nullptr;
    }
    auto config = Config::get();

    auto card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(20, 18)
        ->spacing(10)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.35f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto title = TextViewBuilder::create()
        ->text("Important First-Time Note")
        ->bold(true)
        ->textSize(static_cast<int>(config->metrics.font_size * 1.15f))
        ->textColor(config->colors.on_surface)
        ->build();
    card->add_view(title);

    auto para1 = TextViewBuilder::create()
        ->text("App and shell components of miqu-project use miqutoolkit theming, which includes a built-in hardcoded default theme.")
        ->caption(true)
        ->multiline(true)
        ->ellipsize(false)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    card->add_view(para1);

    auto para2 = TextViewBuilder::create()
        ->text("Because miqutoolkit user configuration was missing or had its theme source disabled, miqusettings initialized ~/.config/miqutoolkit/miqutoolkit.conf (via miqutoolkit-cli --init-config) and uncommented 'source = ~/.config/miqusettings/current/miqutoolkit.conf' (removing '#') so miqusettings color variables override the defaults with live reload.")
        ->caption(true)
        ->multiline(true)
        ->ellipsize(false)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    card->add_view(para2);

    auto para3 = TextViewBuilder::create()
        ->text("GTK apps: miqusettings toggles dark/light mode via gsettings. For full color scheme styling on GTK 3 and GTK 4 apps, point ~/.config/gtk-3.0 and ~/.config/gtk-4.0 to miqusettings' generated palette (~/.config/miqusettings/current/gtk.css, e.g. symlinked as colors.css and imported in gtk.css).")
        ->caption(true)
        ->multiline(true)
        ->ellipsize(false)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    card->add_view(para3);

    auto btn_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::End)
        ->build();

    auto ok_btn = ButtonBuilder::create()
        ->text("Got it")
        ->primary(true)
        ->padding(14, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this]() {
            if (m_active_popup) {
                m_active_popup->dismiss();
                m_active_popup = nullptr;
            }
        })
        ->build();
    btn_row->add_view(ok_btn);
    card->add_view(btn_row);

    m_active_popup = PopupWindowBuilder::create()
        ->content(card)
        ->width(460)
        ->elevation(12)
        ->cornerRadius(get_card_radius(config))
        ->dismissOnOutsideClick(true)
        ->dismissOnEscape(true)
        ->build();

    auto anchor = m_preview_pillar ? m_preview_pillar : shared_from_this();
    m_active_popup->show_as_dropdown(anchor, PopupGravity::Center);
    request_redraw();
    if (auto* win = get_window()) {
        win->schedule_redraw();
    }
}

void MillerView::maybe_setup_miqutoolkit_source_and_notify(int delay_ms) {
    auto res = ensure_miqutoolkit_source_enabled();
    if (!res.needs_first_time_note() || m_shown_first_time_theming_note) {
        return;
    }
    m_shown_first_time_theming_note = true;

    if (delay_ms > 0) {
        if (auto* eng = AppEngine::instance()) {
            std::weak_ptr<bool> weak_alive = m_alive;
            eng->post_delayed(delay_ms, [this, weak_alive]() {
                auto a = weak_alive.lock();
                if (!a || !*a) return;
                show_first_time_theming_note_popup();
            });
            return;
        }
    }
    show_first_time_theming_note_popup();
}

class ColorSchemePreviewView : public View {
public:
    ColorSchemePreviewView(Color c1, Color c2, Color c3, std::string name, bool selected = false)
        : m_col1(c1), m_col2(c2), m_col3(c3), m_name(std::move(name)), m_selected(selected) {
        set_focusable(true);
        set_draw_focus_ring(false);
    }

    void set_selected(bool sel) {
        if (m_selected != sel) {
            m_selected = sel;
            request_redraw();
        }
    }
    bool is_selected() const { return m_selected; }
    const std::string& get_name() const { return m_name; }

    bool on_mouse_move(int lx, int ly, const Rect& bounds) override {
        bool in = bounds.contains(Point(lx, ly));
        if (in != m_hovered) {
            m_hovered = in;
            request_redraw();
        }
        return in;
    }

    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override {
        if (!is_visible() || !is_enabled()) return false;
        if (button == MouseButton::Left && pressed && bounds.contains(Point(lx, ly))) {
            request_focus();
            if (m_on_click) {
                m_on_click();
            }
            return true;
        }
        return false;
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        double r = get_inner_radius(config);

        int text_h = 16;
        int swatch_h = std::max(10, bounds.height - text_h - 4);
        int swatch_w = bounds.width;
        int sx = bounds.x;
        int sy = bounds.y;

        // Clip rounded rectangle for the swatch
        cairo_save(cr);
        CardView::draw_rounded_rect(cr, sx, sy, swatch_w, swatch_h, r);
        cairo_clip(cr);

        // 1. Left half (50%)
        double mid_x = sx + swatch_w / 2.0;
        cairo_rectangle(cr, sx, sy, mid_x - sx, swatch_h);
        cairo_set_source_rgba(cr, m_col1.r, m_col1.g, m_col1.b, m_col1.a);
        cairo_fill(cr);

        // 2. Right top quarter (25%)
        double mid_y = sy + swatch_h / 2.0;
        cairo_rectangle(cr, mid_x, sy, (sx + swatch_w) - mid_x, mid_y - sy);
        cairo_set_source_rgba(cr, m_col2.r, m_col2.g, m_col2.b, m_col2.a);
        cairo_fill(cr);

        // 3. Right bottom quarter (25%)
        cairo_rectangle(cr, mid_x, mid_y, (sx + swatch_w) - mid_x, (sy + swatch_h) - mid_y);
        cairo_set_source_rgba(cr, m_col3.r, m_col3.g, m_col3.b, m_col3.a);
        cairo_fill(cr);

        cairo_restore(cr);

        // Stroke border
        cairo_save(cr);
        CardView::draw_rounded_rect(cr, sx, sy, swatch_w, swatch_h, r);
        if (has_focus() || m_selected) {
            cairo_set_source_rgba(cr, config->colors.primary.r, config->colors.primary.g, config->colors.primary.b, 1.0f);
            cairo_set_line_width(cr, 2.0);
        } else if (m_hovered) {
            cairo_set_source_rgba(cr, config->colors.primary.r, config->colors.primary.g, config->colors.primary.b, 0.6f);
            cairo_set_line_width(cr, 1.5);
        } else {
            cairo_set_source_rgba(cr, config->colors.outline.r, config->colors.outline.g, config->colors.outline.b, 0.35f);
            cairo_set_line_width(cr, 1.0);
        }
        cairo_stroke(cr);
        cairo_restore(cr);

        // Name text
        if (!m_name.empty()) {
            cairo_save(cr);
            if (has_focus() || m_selected) {
                cairo_set_source_rgba(cr, config->colors.primary.r, config->colors.primary.g, config->colors.primary.b, 1.0f);
            } else {
                cairo_set_source_rgba(cr, config->colors.on_surface.r, config->colors.on_surface.g, config->colors.on_surface.b, 0.85f);
            }
            cairo_select_font_face(cr, "sans-serif", CAIRO_FONT_SLANT_NORMAL, (has_focus() || m_selected) ? CAIRO_FONT_WEIGHT_BOLD : CAIRO_FONT_WEIGHT_NORMAL);
            cairo_set_font_size(cr, config->metrics.caption_size > 0 ? config->metrics.caption_size : 11.0);

            cairo_text_extents_t ext;
            cairo_text_extents(cr, m_name.c_str(), &ext);
            double tx = bounds.x + (bounds.width - ext.width) / 2.0 - ext.x_bearing;
            double ty = sy + swatch_h + 3 + ext.height;
            cairo_move_to(cr, tx, ty);
            cairo_show_text(cr, m_name.c_str());
            cairo_restore(cr);
        }
    }

private:
    Color m_col1, m_col2, m_col3;
    std::string m_name;
    bool m_selected = false;
    bool m_hovered = false;
};

class PlaceholderSchemeView : public View {
public:
    PlaceholderSchemeView(std::string label = "") : m_label(std::move(label)) {
        set_focusable(true);
        set_draw_focus_ring(false);
    }

    bool on_mouse_move(int lx, int ly, const Rect& bounds) override {
        bool in = bounds.contains(Point(lx, ly));
        if (in != m_hovered) {
            m_hovered = in;
            request_redraw();
        }
        return in;
    }

    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override {
        if (!is_visible() || !is_enabled()) return false;
        if (button == MouseButton::Left && pressed && bounds.contains(Point(lx, ly))) {
            request_focus();
            if (m_on_click) {
                m_on_click();
            }
            return true;
        }
        return false;
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!is_visible() || !cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        double r = get_inner_radius(config);

        int text_h = 16;
        int swatch_h = std::max(10, bounds.height - text_h - 4);
        int swatch_w = bounds.width;
        int sx = bounds.x;
        int sy = bounds.y;

        // Background
        cairo_save(cr);
        CardView::draw_rounded_rect(cr, sx, sy, swatch_w, swatch_h, r);
        cairo_set_source_rgba(cr, config->colors.surface_variant.r, config->colors.surface_variant.g, config->colors.surface_variant.b, 0.35f);
        cairo_fill_preserve(cr);

        // Dashed border
        const double dashes[] = {4.0, 3.0};
        cairo_set_dash(cr, dashes, 2, 0);
        if (has_focus()) {
            cairo_set_source_rgba(cr, config->colors.primary.r, config->colors.primary.g, config->colors.primary.b, 1.0f);
            cairo_set_line_width(cr, 1.8);
        } else if (m_hovered) {
            cairo_set_source_rgba(cr, config->colors.outline.r, config->colors.outline.g, config->colors.outline.b, 0.6f);
            cairo_set_line_width(cr, 1.2);
        } else {
            cairo_set_source_rgba(cr, config->colors.outline.r, config->colors.outline.g, config->colors.outline.b, 0.3f);
            cairo_set_line_width(cr, 1.0);
        }
        cairo_stroke(cr);
        cairo_restore(cr);

        // Placeholder dots inside
        cairo_save(cr);
        cairo_set_source_rgba(cr, config->colors.on_surface_variant.r, config->colors.on_surface_variant.g, config->colors.on_surface_variant.b, 0.25f);
        double cx1 = sx + swatch_w * 0.3;
        double cx2 = sx + swatch_w * 0.5;
        double cx3 = sx + swatch_w * 0.7;
        double cy = sy + swatch_h * 0.5;
        cairo_arc(cr, cx1, cy, 3.5, 0, 2 * M_PI);
        cairo_fill(cr);
        cairo_arc(cr, cx2, cy, 3.5, 0, 2 * M_PI);
        cairo_fill(cr);
        cairo_arc(cr, cx3, cy, 3.5, 0, 2 * M_PI);
        cairo_fill(cr);
        cairo_restore(cr);

        if (!m_label.empty()) {
            cairo_save(cr);
            if (has_focus()) {
                cairo_set_source_rgba(cr, config->colors.primary.r, config->colors.primary.g, config->colors.primary.b, 1.0f);
            } else {
                cairo_set_source_rgba(cr, config->colors.on_surface_variant.r, config->colors.on_surface_variant.g, config->colors.on_surface_variant.b, 0.5f);
            }
            cairo_select_font_face(cr, "sans-serif", CAIRO_FONT_SLANT_NORMAL, has_focus() ? CAIRO_FONT_WEIGHT_BOLD : CAIRO_FONT_WEIGHT_NORMAL);
            cairo_set_font_size(cr, config->metrics.caption_size > 0 ? config->metrics.caption_size : 11.0);
            cairo_text_extents_t ext;
            cairo_text_extents(cr, m_label.c_str(), &ext);
            double tx = bounds.x + (bounds.width - ext.width) / 2.0 - ext.x_bearing;
            double ty = sy + swatch_h + 3 + ext.height;
            cairo_move_to(cr, tx, ty);
            cairo_show_text(cr, m_label.c_str());
            cairo_restore(cr);
        }
    }

private:
    std::string m_label;
    bool m_hovered = false;
};

void MillerView::render_wallpaper_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    if (!item || !item->wallpaper_cfg) return;

    if (!m_wallpaper_ready) {
        if (m_window) m_window->set_busy(true);

        auto loading_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->gravity(Gravity::Center)
            ->padding(24, 32)
            ->spacing(12)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        auto spinner_bar = ProgressBarBuilder::create()
            ->indeterminate(true)
            ->trackHeight(4)
            ->progressColor(config->colors.primary)
            ->trackColor(config->colors.surface_variant)
            ->build();
        loading_card->add_view(spinner_bar, LayoutParams(220, static_cast<int>(LayoutDimension::WrapContent), Gravity::Center));

        auto lbl = TextViewBuilder::create()
            ->text("Loading wallpaper & displays...")
            ->caption(true)
            ->textColor(config->colors.on_surface_variant)
            ->textAlignment(TextAlignment::Center)
            ->build();
        loading_card->add_view(lbl, LayoutParams(static_cast<int>(LayoutDimension::WrapContent), static_cast<int>(LayoutDimension::WrapContent), Gravity::Center));
        add_preview_card(loading_card);

        uint64_t gen = m_preview_load_gen;
        std::weak_ptr<View> weak_self = weak_from_this();
        std::string target_mon = item->wallpaper_cfg->target_monitor;
        bool has_pending = item->wallpaper_cfg->has_pending_selection;
        std::string existing_wp = item->wallpaper_cfg->wallpaper_path;

        std::thread([this, weak_self, gen, item, target_mon, has_pending, existing_wp]() {
            std::vector<std::string> monitors = {"All Displays"};
            auto detected = MonitorBackend::get_monitors();
            for (const auto& mon : detected) {
                if (!mon.name.empty()) {
                    monitors.push_back(mon.name);
                }
            }
            std::string resolved_target = target_mon;
            if (std::find(monitors.begin(), monitors.end(), resolved_target) == monitors.end()) {
                resolved_target = "All Displays";
            }

            bool loaded_cfg = false;
            std::string active_path, active_mode, active_color;
            std::string fallback_path;
            if (!has_pending) {
                loaded_cfg = load_miqubg_wallpaper_config(active_path, active_mode, active_color, resolved_target);
                if (!loaded_cfg && (existing_wp.empty() || !fs::exists(expand_wallpaper_path(existing_wp)))) {
                    for (const char* wp : {"/usr/share/miqubg/wallpaper.jpg", "/usr/local/share/miqubg/wallpaper.jpg", "shell/miqubg/assets/wallpaper.jpg"}) {
                        if (fs::exists(wp)) {
                            fallback_path = wp;
                            break;
                        }
                    }
                }
            }

            if (auto* eng = AppEngine::instance()) {
                eng->post([this, weak_self, gen, item, monitors = std::move(monitors), resolved_target,
                           has_pending, loaded_cfg, active_path, active_mode, fallback_path]() mutable {
                    if (weak_self.expired()) return;
                    if (gen != m_preview_load_gen || !item->wallpaper_cfg) return;

                    item->wallpaper_cfg->available_monitors = std::move(monitors);
                    item->wallpaper_cfg->target_monitor = resolved_target;

                    if (!has_pending) {
                        if (loaded_cfg) {
                            if (!active_path.empty()) {
                                item->wallpaper_cfg->wallpaper_path = active_path;
                                item->wallpaper_cfg->current_wallpaper = fs::path(active_path).filename().string();
                            }
                            if (!active_mode.empty()) {
                                std::string cap = active_mode;
                                if (!cap.empty()) cap[0] = std::toupper(cap[0]);
                                if (cap == "Fill") cap = "Stretch";
                                else if (cap == "Contain") cap = "Fit";
                                item->wallpaper_cfg->fit_mode = cap;
                            }
                        } else if (!fallback_path.empty()) {
                            item->wallpaper_cfg->wallpaper_path = fallback_path;
                            item->wallpaper_cfg->current_wallpaper = fs::path(fallback_path).filename().string();
                        }
                    }

                    m_wallpaper_ready = true;
                    if (m_window) m_window->set_busy(false);
                    rebuild_preview_column();
                });
            }
        }).detach();
        return;
    }

    auto main_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 16)
        ->spacing(14)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    // 1. Display Aspect Ratio Rectangle (16:9 Ratio - 320x180 px ImageView)
    std::string expanded_path = expand_wallpaper_path(item->wallpaper_cfg->wallpaper_path);

    auto img_view = ImageViewBuilder::create()
        ->source(expanded_path)
        ->qualityMode(ImageQuality::ThumbnailFast)
        ->fitMode(wallpaper_str_to_fit_mode(item->wallpaper_cfg->fit_mode))
        ->cornerRadius(get_inner_radius(config))
        ->border(1, config->colors.outline.with_alpha(0.35f))
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.45f))
        ->build();

    LayoutParams d_lp;
    d_lp.width = 320;
    d_lp.height = 180;
    d_lp.gravity = Gravity::CenterHorizontal;
    main_card->add_view(img_view, d_lp);

    std::weak_ptr<bool> weak_alive = m_alive;
    uint64_t gen = m_preview_load_gen;
    auto on_browse = [this, weak_alive, gen, item]() {
        std::thread([this, weak_alive, gen, item]() {
            miquproc::ProcessResult res;
            if (miquproc::exec_capture({"which", "zenity"}).ok()) {
                res = miquproc::exec_capture({
                    "zenity", "--file-selection", "--title=Select Wallpaper",
                    "--file-filter=Image files | *.png *.jpg *.jpeg *.webp *.svg *.bmp *.avif *.jxl",
                    "--file-filter=All files | *"
                });
            } else if (miquproc::exec_capture({"which", "kdialog"}).ok()) {
                res = miquproc::exec_capture({
                    "kdialog", "--getopenfilename", ":",
                    "Images (*.png *.jpg *.jpeg *.webp *.svg *.bmp *.avif *.jxl)"
                });
            } else {
                if (auto* eng = AppEngine::instance()) {
                    eng->post_delayed(0, [this, weak_alive, gen, item]() {
                        auto a = weak_alive.lock();
                        if (!a || !*a || m_preview_load_gen != gen) return;
                        item->last_action_message = "Install zenity or kdialog to browse files";
                        rebuild_preview_column();
                        notify_state_changed();
                    });
                }
                return;
            }
            std::string selected_path = res.stdout_str;
            while (!selected_path.empty() && (selected_path.back() == '\n' || selected_path.back() == '\r' || selected_path.back() == ' ')) {
                selected_path.pop_back();
            }
            if (!selected_path.empty() && fs::exists(selected_path)) {
                if (auto* eng = AppEngine::instance()) {
                    eng->post_delayed(0, [this, weak_alive, gen, item, selected_path]() {
                        auto a = weak_alive.lock();
                        if (!a || !*a || m_preview_load_gen != gen) return;
                        item->wallpaper_cfg->wallpaper_path = selected_path;
                        item->wallpaper_cfg->current_wallpaper = fs::path(selected_path).filename().string();
                        item->wallpaper_cfg->has_pending_selection = true;
                        item->last_action_message = "";
                        rebuild_preview_column();
                        notify_state_changed();
                    });
                }
            }
        }).detach();
    };

    // Current wallpaper filename label (centered, non-interactive)
    std::string display_name = item->wallpaper_cfg->current_wallpaper.empty()
        ? "No wallpaper selected"
        : item->wallpaper_cfg->current_wallpaper;
    auto wp_name = TextViewBuilder::create()
        ->text(display_name)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->center(true)
        ->build();
    LayoutParams name_lp(static_cast<int>(LayoutDimension::WrapContent), static_cast<int>(LayoutDimension::WrapContent));
    name_lp.gravity = Gravity::CenterHorizontal;
    main_card->add_view(wp_name, name_lp);

    // Editable full-path address bar + inline file picker icon button
    auto path_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->spacing(8)
        ->build();

    auto trim_path = [](const std::string& raw) -> std::string {
        size_t first = raw.find_first_not_of(" \t\r\n");
        size_t last = raw.find_last_not_of(" \t\r\n");
        if (first == std::string::npos) return "";
        return raw.substr(first, last - first + 1);
    };

    auto fb_view = TextViewBuilder::create()
        ->text(item->last_action_message)
        ->caption(true)
        ->textColor(config->colors.primary)
        ->center(true)
        ->build();
    if (item->last_action_message.empty()) {
        fb_view->set_visibility(Visibility::Gone);
    }

    auto reload_saved_wallpaper = [item](const std::string& monitor) {
        item->wallpaper_cfg->has_pending_selection = false;
        std::string mon_path, mon_mode, mon_color;
        if (load_miqubg_wallpaper_config(mon_path, mon_mode, mon_color, monitor)) {
            if (!mon_path.empty()) {
                item->wallpaper_cfg->wallpaper_path = mon_path;
                item->wallpaper_cfg->current_wallpaper = fs::path(mon_path).filename().string();
            }
            if (!mon_mode.empty()) {
                std::string cap = mon_mode;
                if (!cap.empty()) cap[0] = std::toupper(cap[0]);
                if (cap == "Fill") cap = "Stretch";
                else if (cap == "Contain") cap = "Fit";
                item->wallpaper_cfg->fit_mode = cap;
            }
        }
        item->last_action_message = "";
    };

    bool has_pending = item->wallpaper_cfg->has_pending_selection;
    auto reset_btn = ImageButtonBuilder::create()
        ->icon("edit-undo")
        ->iconSize(18)
        ->iconColor(has_pending ? config->colors.on_surface : config->colors.on_surface.with_alpha(0.35f))
        ->circle(false)
        ->cornerRadius(get_btn_radius(config))
        ->backgroundColor(config->colors.surface_variant.with_alpha(has_pending ? 0.35f : 0.15f))
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->tooltip("Reset to Applied Wallpaper")
        ->enabled(has_pending)
        ->onClick([this, item, reload_saved_wallpaper]() {
            reload_saved_wallpaper(item->wallpaper_cfg->target_monitor);
            rebuild_preview_column();
            notify_state_changed();
        })
        ->build();

    auto path_edit = EditTextBuilder::create()
        ->text(expanded_path)
        ->hint("Enter wallpaper file path...")
        ->fontSize(config->metrics.font_size - 1)
        ->padding(12, 6)
        ->onTextChanged([item, img_view, wp_name, fb_view, reset_btn, config, trim_path](std::shared_ptr<EditText>, const std::string& raw) {
            std::string trimmed = trim_path(raw);
            if (trimmed.empty()) return;
            std::string resolved = expand_wallpaper_path(trimmed);
            std::error_code ec;
            fs::path p(resolved);
            if (fs::exists(p, ec) && fs::is_regular_file(p, ec) && resolved != item->wallpaper_cfg->wallpaper_path) {
                item->wallpaper_cfg->wallpaper_path = resolved;
                item->wallpaper_cfg->current_wallpaper = p.filename().string();
                item->wallpaper_cfg->has_pending_selection = true;
                item->last_action_message.clear();
                if (img_view) img_view->set_image_resource(resolved);
                if (wp_name) wp_name->set_text(item->wallpaper_cfg->current_wallpaper);
                if (fb_view) {
                    fb_view->set_text("");
                    fb_view->set_visibility(Visibility::Gone);
                }
                if (reset_btn) {
                    reset_btn->set_enabled(true);
                    reset_btn->set_icon_color(config->colors.on_surface);
                    reset_btn->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
                }
            }
        })
        ->onSubmit([this, item, img_view, wp_name, fb_view, reset_btn, config, trim_path](const std::string& raw) {
            std::string trimmed = trim_path(raw);
            if (trimmed.empty()) {
                item->last_action_message = "Wallpaper path cannot be empty";
                if (fb_view) {
                    fb_view->set_text(item->last_action_message);
                    fb_view->set_text_color(Color(0.92f, 0.35f, 0.35f, 1.0f));
                    fb_view->set_visibility(Visibility::Visible);
                }
                if (m_window) m_window->schedule_redraw();
                return;
            }
            std::string resolved = expand_wallpaper_path(trimmed);
            std::error_code ec;
            fs::path p(resolved);
            if (fs::exists(p, ec) && fs::is_regular_file(p, ec)) {
                item->wallpaper_cfg->wallpaper_path = resolved;
                item->wallpaper_cfg->current_wallpaper = p.filename().string();
                item->wallpaper_cfg->has_pending_selection = true;
                item->last_action_message.clear();
                if (img_view) img_view->set_image_resource(resolved);
                if (wp_name) wp_name->set_text(item->wallpaper_cfg->current_wallpaper);
                if (fb_view) {
                    fb_view->set_text("");
                    fb_view->set_visibility(Visibility::Gone);
                }
                if (reset_btn) {
                    reset_btn->set_enabled(true);
                    reset_btn->set_icon_color(config->colors.on_surface);
                    reset_btn->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
                }
                if (m_window) m_window->schedule_redraw();
            } else {
                item->last_action_message = "Image not found: " + trimmed;
                if (fb_view) {
                    fb_view->set_text(item->last_action_message);
                    fb_view->set_text_color(Color(0.92f, 0.35f, 0.35f, 1.0f));
                    fb_view->set_visibility(Visibility::Visible);
                }
                if (m_window) m_window->schedule_redraw();
            }
        })
        ->build();
    LayoutParams path_edit_lp(0, 34, 1.0f);
    path_edit_lp.gravity = Gravity::CenterVertical;
    path_row->add_view(path_edit, path_edit_lp);

    path_row->add_view(reset_btn, LayoutParams(34, 34, Gravity::CenterVertical));

    auto browse_btn = ImageButtonBuilder::create()
        ->icon("folder-open")
        ->iconSize(18)
        ->iconColor(config->colors.on_surface)
        ->circle(false)
        ->cornerRadius(get_btn_radius(config))
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->tooltip("Browse Wallpaper")
        ->onClick(on_browse)
        ->build();
    path_row->add_view(browse_btn, LayoutParams(34, 34, Gravity::CenterVertical));

    LayoutParams path_row_lp(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::WrapContent));
    main_card->add_view(path_row, path_row_lp);

    // 2. Bottom Row: Monitor Spinner, Reset Button, Fit Mode Spinner, Apply Button (Centered)
    auto bottom_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::Center)
        ->spacing(10)
        ->build();

    // Monitor Selector Spinner
    int cur_mon_idx = 0;
    for (size_t i = 0; i < item->wallpaper_cfg->available_monitors.size(); ++i) {
        if (item->wallpaper_cfg->available_monitors[i] == item->wallpaper_cfg->target_monitor) {
            cur_mon_idx = static_cast<int>(i);
            break;
        }
    }

    auto mon_spinner = SpinnerBuilder::create()
        ->items(item->wallpaper_cfg->available_monitors)
        ->selectedIndex(cur_mon_idx)
        ->fontSize(config->metrics.font_size)
        ->padding(12, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onItemSelected([this, item, reload_saved_wallpaper](int idx, const std::string& val) {
            (void)idx;
            item->wallpaper_cfg->target_monitor = val;
            reload_saved_wallpaper(val);
            rebuild_preview_column();
            notify_state_changed();
        })
        ->build();
    LayoutParams m_lp(static_cast<int>(LayoutDimension::WrapContent), 36);
    m_lp.gravity = Gravity::CenterVertical;
    bottom_row->add_view(mon_spinner, m_lp);

    int cur_fit_idx = 0;
    for (size_t i = 0; i < item->wallpaper_cfg->fit_modes.size(); ++i) {
        if (item->wallpaper_cfg->fit_modes[i] == item->wallpaper_cfg->fit_mode) {
            cur_fit_idx = static_cast<int>(i);
            break;
        }
    }

    auto fit_spinner = SpinnerBuilder::create()
        ->items(item->wallpaper_cfg->fit_modes)
        ->selectedIndex(cur_fit_idx)
        ->fontSize(config->metrics.font_size)
        ->padding(12, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onItemSelected([item, img_view](int idx, const std::string& val) {
            (void)idx;
            item->wallpaper_cfg->fit_mode = val;
            if (img_view) {
                img_view->set_fit_mode(wallpaper_str_to_fit_mode(val));
            }
        })
        ->build();
    LayoutParams s_lp(static_cast<int>(LayoutDimension::WrapContent), 36);
    s_lp.gravity = Gravity::CenterVertical;
    bottom_row->add_view(fit_spinner, s_lp);

    auto on_apply = [this, item]() {
        std::string expanded = expand_wallpaper_path(item->wallpaper_cfg->wallpaper_path);
        if (!expanded.empty() && fs::exists(expanded)) {
            bool ok = sync_miqubg_wallpaper_config(expanded, item->wallpaper_cfg->fit_mode, "#000000", item->wallpaper_cfg->target_monitor);
            if (ok) {
                item->wallpaper_cfg->has_pending_selection = false;
                std::string target_desc = (item->wallpaper_cfg->target_monitor.empty() || item->wallpaper_cfg->target_monitor == "All Displays")
                    ? "all displays" : item->wallpaper_cfg->target_monitor;
                item->last_action_message = "Wallpaper applied to " + target_desc + " & saved to miqubg.conf";
            } else {
                item->last_action_message = "Failed to write miqubg configuration";
            }
        } else {
            item->last_action_message = "Image not found: " + item->wallpaper_cfg->current_wallpaper;
        }
        rebuild_preview_column();
        notify_state_changed();
    };

    auto apply_btn = ButtonBuilder::create()
        ->text("Apply")
        ->primary(true)
        ->padding(16, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick(on_apply)
        ->build();

    LayoutParams a_lp(static_cast<int>(LayoutDimension::WrapContent), 36);
    a_lp.gravity = Gravity::CenterVertical;
    bottom_row->add_view(apply_btn, a_lp);

    LayoutParams row_lp(static_cast<int>(LayoutDimension::WrapContent), static_cast<int>(LayoutDimension::WrapContent));
    row_lp.gravity = Gravity::CenterHorizontal;
    main_card->add_view(bottom_row, row_lp);

    LayoutParams fb_lp(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::WrapContent));
    fb_lp.gravity = Gravity::CenterHorizontal;
    main_card->add_view(fb_view, fb_lp);

    add_preview_card(main_card);

    // ==============================================================================
    // 2. Dark Section Card
    // ==============================================================================
    auto dark_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(16, 14)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto dark_icon = ImageViewBuilder::create()
        ->source("weather-clear-night")
        ->targetSize(20)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();
    dark_card->add_view(dark_icon, LayoutParams(20, 20, Gravity::CenterVertical));

    auto dark_label = TextViewBuilder::create()
        ->text("Dark Mode")
        ->textSize(config->metrics.font_size)
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build();
    LayoutParams lbl_lp(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::WrapContent));
    lbl_lp.weight = 1.0f;
    lbl_lp.gravity = Gravity::CenterVertical;
    dark_card->add_view(dark_label, lbl_lp);

    bool is_dark = is_dark_mode_enabled();
    auto dark_switch = SwitchBuilder::create()
        ->checked(is_dark)
        ->build();

    dark_switch->set_on_checked_changed_listener([this, item](bool checked) {
        set_dark_mode_enabled(checked);
        std::string cur_scheme = get_current_scheme_id();
        if (apply_scheme_preset(cur_scheme, checked)) {
            item->last_action_message = checked ? "Dark mode enabled" : "Light mode enabled";
        } else {
            item->last_action_message = "Failed to write theme configuration";
        }
        rebuild_preview_column();
        notify_state_changed();
        maybe_setup_miqutoolkit_source_and_notify();
    });

    LayoutParams sw_lp(44, 24);
    sw_lp.gravity = Gravity::CenterVertical;
    dark_card->add_view(dark_switch, sw_lp);

    add_preview_card(dark_card);

    // ==============================================================================
    // 3. Style Section Card
    // ==============================================================================
    auto style_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 16)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto style_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->spacing(8)
        ->build();

    auto style_icon = ImageViewBuilder::create()
        ->source("preferences-desktop-theme")
        ->targetSize(20)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();
    style_header->add_view(style_icon, LayoutParams(20, 20, Gravity::CenterVertical));

    auto style_title = TextViewBuilder::create()
        ->text("Style")
        ->textSize(static_cast<int>(config->metrics.font_size * 1.15f))
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build();
    style_header->add_view(style_title);

    style_card->add_view(style_header);

    // Segmented TabBar for switching between Preset Color and Wallpaper Color
    auto tab_bar = TabBarBuilder::create()
        ->tabs({"Preset Color", "Wallpaper Color"})
        ->selectedIndex(0)
        ->style(TabBarStyle::Segmented)
        ->equalWidths(true)
        ->fontSize(config->metrics.font_size + 1)
        ->build();

    LayoutParams tab_lp(static_cast<int>(LayoutDimension::MatchParent), 38);
    style_card->add_view(tab_bar, tab_lp);

    // Page 0: Preset Color
    auto preset_page = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(10)
        ->gravity(Gravity::Center)
        ->padding(0, 4)
        ->build();

    auto row1 = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(12)
        ->gravity(Gravity::Center)
        ->build();

    auto row2 = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(12)
        ->gravity(Gravity::Center)
        ->build();

    auto preset_schemes = load_active_preset_schemes();
    std::string cur_scheme = get_current_scheme_id();
    for (size_t i = 0; i < preset_schemes.size(); ++i) {
        if (preset_schemes[i].id == cur_scheme) {
            s_selected_scheme_idx = static_cast<int>(i);
            break;
        }
    }

    const char* home_env = std::getenv("HOME");
    if (home_env) {
        std::string current_gtk = std::string(home_env) + "/.config/miqusettings/current/gtk.css";
        std::error_code ec;
        if (!fs::exists(current_gtk, ec)) {
            bool dark = is_dark_mode_enabled();
            apply_scheme_preset(cur_scheme, dark);
        }
    }

    size_t split_idx = (preset_schemes.size() + 1) / 2;

    auto scheme_views = std::make_shared<std::vector<std::shared_ptr<ColorSchemePreviewView>>>();

    for (size_t i = 0; i < preset_schemes.size(); ++i) {
        const auto& s = preset_schemes[i];
        auto sv = std::make_shared<ColorSchemePreviewView>(
            s.primary, s.secondary, s.tertiary, s.name, static_cast<int>(i) == s_selected_scheme_idx
        );
        scheme_views->push_back(sv);

        sv->set_on_click_listener([this, item, i, scheme_views, preset_schemes]() {
            s_selected_scheme_idx = static_cast<int>(i);
            for (size_t j = 0; j < scheme_views->size(); ++j) {
                (*scheme_views)[j]->set_selected(static_cast<int>(j) == s_selected_scheme_idx);
            }
            bool dark = is_dark_mode_enabled();
            if (apply_scheme_preset(preset_schemes[i].id, dark)) {
                item->last_action_message = "Preset applied: " + preset_schemes[i].name;
            } else {
                item->last_action_message = "Failed to apply preset: " + preset_schemes[i].name;
            }
            rebuild_preview_column();
            notify_state_changed();
            maybe_setup_miqutoolkit_source_and_notify();
        });

        LayoutParams sv_lp(0, 68);
        sv_lp.weight = 1.0f;
        if (i < split_idx) {
            row1->add_view(sv, sv_lp);
        } else {
            row2->add_view(sv, sv_lp);
        }
    }

    preset_page->add_view(row1, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), 68));
    preset_page->add_view(row2, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), 68));

    // Page 1: Wallpaper Color (Placeholder grid + coming soon message)
    auto wp_page = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(12)
        ->gravity(Gravity::Center)
        ->padding(0, 4)
        ->build();

    auto wp_placeholder_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(12)
        ->gravity(Gravity::Center)
        ->build();

    for (int i = 1; i <= 4; ++i) {
        auto ph = std::make_shared<PlaceholderSchemeView>("Scheme " + std::to_string(i));
        ph->set_on_click_listener([this, item, i]() {
            item->last_action_message = "Wallpaper color extraction coming soon (Scheme " + std::to_string(i) + ")";
            rebuild_preview_column();
            notify_state_changed();
        });
        LayoutParams ph_lp(0, 68);
        ph_lp.weight = 1.0f;
        wp_placeholder_row->add_view(ph, ph_lp);
    }
    wp_page->add_view(wp_placeholder_row, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), 68));

    auto coming_soon_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->gravity(Gravity::Center)
        ->spacing(2)
        ->build();

    auto cs_title = TextViewBuilder::create()
        ->text("Coming soon")
        ->bold(true)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.primary)
        ->center(true)
        ->build();
    coming_soon_box->add_view(cs_title);

    auto cs_desc = TextViewBuilder::create()
        ->text("Dynamic palette extraction from current wallpaper")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->center(true)
        ->build();
    coming_soon_box->add_view(cs_desc);

    wp_page->add_view(coming_soon_box, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::WrapContent), Gravity::CenterHorizontal));

    // Inactive page is hidden so ViewGroup::collect_focusable_views only collects active page items
    wp_page->set_visibility(Visibility::Gone);

    // ViewPager with the two pages
    auto view_pager = ViewPagerBuilder::create()
        ->addPage(preset_page)
        ->addPage(wp_page)
        ->currentPage(0)
        ->build();

    tab_bar->set_on_tab_selected_listener([view_pager, preset_page, wp_page](int idx) {
        view_pager->set_current_page(idx);
        preset_page->set_visibility(idx == 0 ? Visibility::Visible : Visibility::Gone);
        wp_page->set_visibility(idx == 1 ? Visibility::Visible : Visibility::Gone);
    });

    view_pager->set_on_page_changed_listener([tab_bar, preset_page, wp_page](int old_idx, int new_idx) {
        (void)old_idx;
        tab_bar->set_selected_index(new_idx);
        preset_page->set_visibility(new_idx == 0 ? Visibility::Visible : Visibility::Gone);
        wp_page->set_visibility(new_idx == 1 ? Visibility::Visible : Visibility::Gone);
    });

    LayoutParams vp_lp(static_cast<int>(LayoutDimension::MatchParent), 158);
    style_card->add_view(view_pager, vp_lp);

    add_preview_card(style_card);

    // Window Transparency Card
    int curr_transparency = get_transparency();

    auto trans_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 14)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto trans_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->spacing(8)
        ->build();

    auto trans_icon = ImageViewBuilder::create()
        ->source("view-opacity-symbolic")
        ->targetSize(20)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();
    trans_header->add_view(trans_icon, LayoutParams(20, 20, Gravity::CenterVertical));

    auto trans_title = TextViewBuilder::create()
        ->text("Window Transparency")
        ->textSize(static_cast<int>(config->metrics.font_size * 1.15f))
        ->bold(true)
        ->textColor(config->colors.on_surface)
        ->build();

    auto trans_title_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->build();
    LayoutParams lp_trans_title(0, static_cast<int>(LayoutDimension::WrapContent), 1.0f);
    lp_trans_title.gravity = Gravity::CenterVertical;
    trans_title_box->add_view(trans_title);
    trans_header->add_view(trans_title_box, lp_trans_title);

    auto transparency_badge = TextViewBuilder::create()
        ->text(std::to_string(curr_transparency) + "%")
        ->bold(true)
        ->textColor(config->colors.primary)
        ->build();
    trans_header->add_view(transparency_badge);

    trans_card->add_view(trans_header);

    auto transparency_notice = TextViewBuilder::create()
        ->text("")
        ->caption(true)
        ->multiline(true)
        ->ellipsize(false)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    transparency_notice->set_visibility(Visibility::Gone);

    auto update_transparency_notice = [transparency_notice](int pct) {
        if (!transparency_notice) return;
        if (pct < 65) {
            transparency_notice->set_text(
                "Too much transparency can cause readability issues for apps, floating windows, and popups—"
                "for example, opening miqulauncher or a popup over a white webpage/wallpaper in Dark Mode, "
                "or over a dark wallpaper/webpage in Light Mode. Adjusting blur brightness, contrast, saturation, "
                "or passes for one mode also affects the other mode. Avoid excessive transparency for clean blur "
                "(or disable blur if you prefer). Alternatively, set a mode-specific wallpaper and enable blur x-ray "
                "so windows and popups always blur the wallpaper consistently. Mode-specific blur rules are planned "
                "for a future update."
            );
            transparency_notice->set_visibility(Visibility::Visible);
        } else if (pct > 95) {
            transparency_notice->set_text(
                "Above 95% opacity, surfaces are nearly opaque and compositor blur will barely be visible."
            );
            transparency_notice->set_visibility(Visibility::Visible);
        } else {
            transparency_notice->set_text("");
            transparency_notice->set_visibility(Visibility::Gone);
        }
        transparency_notice->request_redraw();
    };
    update_transparency_notice(curr_transparency);

    auto transparency_slider = SliderBuilder::create()
        ->value(curr_transparency / 100.0f)
        ->onValueChanged([this, item, transparency_badge, update_transparency_notice](float val, bool from_user) {
            int pct = std::clamp(static_cast<int>(std::round(val * 100.0f)), 0, 100);
            if (transparency_badge) {
                transparency_badge->set_text(std::to_string(pct) + "%");
                transparency_badge->request_redraw();
            }
            update_transparency_notice(pct);
            if (from_user) {
                set_transparency(pct);
                std::string cur_scheme = get_current_scheme_id();
                bool dark = is_dark_mode_enabled();
                if (apply_scheme_preset(cur_scheme, dark, false)) {
                    item->last_action_message = "Transparency set: " + std::to_string(pct) + "%";
                } else {
                    item->last_action_message = "Failed to update transparency";
                }
                notify_state_changed();
                maybe_setup_miqutoolkit_source_and_notify();
            }
        })
        ->build();
    LayoutParams slider_lp(static_cast<int>(LayoutDimension::MatchParent), 28);
    trans_card->add_view(transparency_slider, slider_lp);
    trans_card->add_view(transparency_notice);

    add_preview_card(trans_card);
}


} // namespace miqu
