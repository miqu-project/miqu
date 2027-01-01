#include "thalamus_config.hpp"
#include <cstdio>
#include <miquai/miquai.hpp>
#include <miqulocation/miqulocation.hpp>
#include <miqutoolkit/core/fs_utils.hpp>
#include <miqutoolkit/core/string_utils.hpp>
#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <sys/stat.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miquthalamus {

std::string ThalamusConfig::effective_api_key() const {
    if (const char* env = std::getenv("MIQUTHALAMUS_API_KEY"); env && *env) {
        return std::string(env);
    }
    return api_key;
}

bool ThalamusConfig::load() {
    std::string user_conf = miqu::FsUtils::get_user_config_file("miquthalamus");
    std::error_code ec;
    std::string target = (!user_conf.empty() && fs::exists(user_conf, ec))
        ? user_conf
        : miqu::FsUtils::get_system_config_file("miquthalamus");
    if (target.empty() || !fs::exists(target, ec)) return false;

    std::ifstream ifs(target);
    if (!ifs.is_open()) return false;

    std::string section;
    std::string line;

    while (std::getline(ifs, line)) {
        std::string trimmed = miqu::StringUtils::trim(line);
        if (trimmed.empty() || trimmed[0] == '#' || trimmed[0] == ';') continue;
        if (trimmed.front() == '[' && trimmed.back() == ']') {
            section = trimmed.substr(1, trimmed.size() - 2);
            for (char& c : section) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
            continue;
        }
        auto eq = trimmed.find('=');
        if (eq == std::string::npos) continue;
        std::string k = miqu::StringUtils::trim(trimmed.substr(0, eq));
        std::string v = miqu::StringUtils::trim(trimmed.substr(eq + 1));
        for (char& c : k) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));

        try {
            if (section == "window") {
                if (k == "width") window_width = std::clamp(std::stoi(v), 420, 1920);
                else if (k == "height") window_height = std::clamp(std::stoi(v), 420, 1440);
            } else if (section == "commands") {
                if (k == "search_url" && !v.empty()) search_url = v;
                else if (k == "translate_target" && !v.empty()) translate_target = v;
                else if (k == "voice_mode") voice_mode = (v == "true" || v == "1" || v == "yes");
                else if (k == "ocr_lang" && !v.empty()) ocr_lang = v;
            }
        } catch (const std::exception& e) { std::fprintf(stderr, "[thalamus_config] Ignored error: %s\n", e.what()); }
    }

    miquai::AiConfig ai_cfg;
    if (miquai::load_config(ai_cfg)) {
        endpoint = ai_cfg.endpoint;
        model = ai_cfg.model;
        api_key = ai_cfg.api_key;
        system_prompt = ai_cfg.system_prompt;
        max_history = ai_cfg.max_history;
        ai_source = "shared";
    } else {
        ai_source = "none";
    }

    miqulocation::LocationConfig loc_cfg;
    if (miqulocation::load_config(loc_cfg)) {
        latitude = loc_cfg.latitude;
        longitude = loc_cfg.longitude;
        timezone = loc_cfg.timezone;
        has_location = true;
        location_source = "shared";
    } else {
        has_location = false;
        timezone.clear();
        location_source = "none";
    }
    return true;
}

bool ThalamusConfig::save(std::string* out_error) const {
    std::string user_conf = miqu::FsUtils::get_user_config_file("miquthalamus");
    if (user_conf.empty()) {
        if (out_error) *out_error = "Could not resolve config path";
        return false;
    }
    std::error_code ec;
    fs::path p(user_conf);
    if (p.has_parent_path()) {
        fs::create_directories(p.parent_path(), ec);
        if (ec) {
            if (out_error) *out_error = ec.message();
            return false;
        }
    }

    std::string tmp_path = user_conf + ".tmp." + std::to_string(::getpid());
    mode_t prev = ::umask(0077);
    std::ofstream ofs(tmp_path, std::ios::binary | std::ios::trunc);
    ::umask(prev);
    if (!ofs.is_open()) {
        if (out_error) *out_error = "Unable to write config file";
        return false;
    }

    ofs << "# MiquThalamus user configuration\n"
        << "# Appearance inherits from ~/.config/miqutoolkit/miqutoolkit.conf.\n"
        << "# AI provider & Location are managed in ~/.config/miqusettings/{ai,location}.conf.\n\n"
        << "[window]\n"
        << "width = " << window_width << "\n"
        << "height = " << window_height << "\n\n"
        << "[commands]\n"
        << "search_url = " << search_url << "\n"
        << "translate_target = " << translate_target << "\n"
        << "voice_mode = " << (voice_mode ? "true" : "false") << "\n"
        << "ocr_lang = " << ocr_lang << "\n";
    ofs.flush();
    if (!ofs.good()) {
        ofs.close();
        fs::remove(tmp_path, ec);
        if (out_error) *out_error = "Failed flushing config";
        return false;
    }
    ofs.close();
    ::chmod(tmp_path.c_str(), 0600);
    fs::rename(tmp_path, user_conf, ec);
    if (ec) {
        fs::remove(tmp_path, ec);
        if (out_error) *out_error = ec.message();
        return false;
    }
    return true;
}

} // namespace miquthalamus
