#include "miqulocation/miqulocation.hpp"

#include <algorithm>
#include <cstdio>
#include <cctype>
#include <cmath>
#include <cstdlib>
#include <ctime>
#include <fstream>
#include <iomanip>
#include <sstream>
#include <sys/stat.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miqulocation {

namespace {

std::string trim(const std::string& s) {
    size_t start = 0;
    while (start < s.size() && std::isspace(static_cast<unsigned char>(s[start]))) ++start;
    size_t end = s.size();
    while (end > start && std::isspace(static_cast<unsigned char>(s[end - 1]))) --end;
    return s.substr(start, end - start);
}

} // namespace

fs::path shared_config_path() {
    if (const char* xdg = std::getenv("XDG_CONFIG_HOME"); xdg && *xdg) {
        return fs::path(xdg) / "miqusettings" / "location.conf";
    }
    if (const char* home = std::getenv("HOME"); home && *home) {
        return fs::path(home) / ".config" / "miqusettings" / "location.conf";
    }
    return fs::path("/etc/miqusettings/location.conf");
}

bool load_config(LocationConfig& out) {
    out = LocationConfig{};
    fs::path conf = shared_config_path();
    std::error_code ec;
    if (conf.empty() || !fs::exists(conf, ec)) return false;

    std::ifstream ifs(conf);
    if (!ifs.is_open()) return false;

    std::string section;
    std::string line;
    bool got_lat = false;
    bool got_lon = false;
    double lat = 0.0;
    double lon = 0.0;

    while (std::getline(ifs, line)) {
        std::string t = trim(line);
        if (t.empty() || t[0] == '#' || t[0] == ';') continue;
        if (t.front() == '[' && t.back() == ']') {
            section = t.substr(1, t.size() - 2);
            std::transform(section.begin(), section.end(), section.begin(),
                [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
            continue;
        }
        auto eq = t.find('=');
        if (eq == std::string::npos) continue;
        std::string k = trim(t.substr(0, eq));
        std::string v = trim(t.substr(eq + 1));
        std::transform(k.begin(), k.end(), k.begin(),
            [](unsigned char c) { return static_cast<char>(std::tolower(c)); });

        if (section == "location" || section.empty()) {
            try {
                if (k == "latitude" && !v.empty()) { lat = std::stod(v); got_lat = true; }
                else if (k == "longitude" && !v.empty()) { lon = std::stod(v); got_lon = true; }
                else if (k == "timezone") { out.timezone = v; }
            } catch (const std::exception& e) {
                std::fprintf(stderr, "[miqulocation] Ignoring invalid config value for '%s': %s\n", k.c_str(), e.what());
            }
        }
    }

    if (got_lat && got_lon && lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0) {
        out.latitude = lat;
        out.longitude = lon;
        out.has_location = true;
        return true;
    }
    return false;
}

bool save_config(const LocationConfig& cfg, std::string* out_error) {
    fs::path conf = shared_config_path();
    std::error_code ec;
    if (conf.has_parent_path()) {
        fs::create_directories(conf.parent_path(), ec);
        if (ec) {
            if (out_error) *out_error = ec.message();
            return false;
        }
    }

    std::string tmp_path = conf.string() + ".tmp." + std::to_string(::getpid());
    mode_t prev = ::umask(0077);
    std::ofstream ofs(tmp_path, std::ios::binary | std::ios::trunc);
    ::umask(prev);
    if (!ofs.is_open()) {
        if (out_error) *out_error = "Unable to open config file for writing.";
        return false;
    }

    ofs << "# Shared Miqu desktop location configuration\n"
        << "# Managed by miqusettings; read via shared miqulocation library.\n\n"
        << "[location]\n";
    if (cfg.has_location) {
        ofs << std::setprecision(10)
            << "latitude = " << cfg.latitude << "\n"
            << "longitude = " << cfg.longitude << "\n";
    } else {
        ofs << "latitude =\n"
            << "longitude =\n";
    }
    ofs << "timezone = " << cfg.timezone << "\n";
    ofs.flush();
    if (!ofs.good()) {
        ofs.close();
        fs::remove(tmp_path, ec);
        if (out_error) *out_error = "Failed flushing config file.";
        return false;
    }
    ofs.close();
    ::chmod(tmp_path.c_str(), 0600);
    fs::rename(tmp_path, conf, ec);
    if (ec) {
        fs::remove(tmp_path, ec);
        if (out_error) *out_error = ec.message();
        return false;
    }
    return true;
}

std::string compute_sun_time(double lat, double lon, bool want_sunrise, bool want_sunset) {
    std::time_t now = std::time(nullptr);
    std::tm loc_tm{};
    localtime_r(&now, &loc_tm);
    double tz_offset_hours = static_cast<double>(loc_tm.tm_gmtoff) / 3600.0;
    int yday = loc_tm.tm_yday + 1;

    constexpr double kPi = 3.14159265358979323846;
    auto deg2rad = [](double d) { return d * kPi / 180.0; };
    auto rad2deg = [](double r) { return r * 180.0 / kPi; };

    auto calc = [&](bool sunrise) -> std::string {
        double lng_hour = lon / 15.0;
        double t = yday + ((sunrise ? 6.0 : 18.0) - lng_hour) / 24.0;
        double M = (0.9856 * t) - 3.289;
        double L = std::fmod(M + (1.916 * std::sin(deg2rad(M))) + (0.020 * std::sin(deg2rad(2 * M))) + 282.634 + 360.0, 360.0);
        double RA = std::fmod(rad2deg(std::atan(0.91764 * std::tan(deg2rad(L)))) + 360.0, 360.0);
        double l_quad = std::floor(L / 90.0) * 90.0;
        double ra_quad = std::floor(RA / 90.0) * 90.0;
        RA = (RA + (l_quad - ra_quad)) / 15.0;
        double sin_dec = 0.39782 * std::sin(deg2rad(L));
        double cos_dec = std::cos(std::asin(sin_dec));
        double cos_H = (std::cos(deg2rad(90.833)) - (sin_dec * std::sin(deg2rad(lat)))) /
                       (cos_dec * std::cos(deg2rad(lat)));
        if (cos_H > 1.0) return sunrise ? "Polar night (no sunrise)" : "Polar night";
        if (cos_H < -1.0) return sunrise ? "Midnight sun" : "Midnight sun (no sunset)";
        double H = sunrise ? (360.0 - rad2deg(std::acos(cos_H))) : rad2deg(std::acos(cos_H));
        H /= 15.0;
        double T = H + RA - (0.06571 * t) - 6.622;
        double UT = std::fmod(T - lng_hour + 48.0, 24.0);
        double local = std::fmod(UT + tz_offset_hours + 48.0, 24.0);
        int hh = static_cast<int>(local);
        int mm = static_cast<int>(std::round((local - hh) * 60.0));
        if (mm == 60) { mm = 0; hh = (hh + 1) % 24; }
        std::ostringstream oss;
        oss << std::setfill('0') << std::setw(2) << hh << ":" << std::setw(2) << mm;
        return oss.str();
    };

    std::ostringstream out;
    if (want_sunrise) out << "Sunrise today: " << calc(true);
    if (want_sunrise && want_sunset) out << "\n";
    if (want_sunset) out << "Sunset today: " << calc(false);
    return out.str();
}

} // namespace miqulocation
