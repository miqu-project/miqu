#include "miquaudio/audio_wpctl.hpp"
#include <miquproc/process_utils.hpp>

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <string>

namespace miquaudio {

namespace {

VolumeInfo parse_wpctl_volume(const std::string& target, int max_percent) {
    VolumeInfo info;
    std::string out = miquproc::exec_capture({"wpctl", "get-volume", target}).stdout_str;
    size_t pos = out.find("Volume:");
    if (pos != std::string::npos) {
        const char* start = out.c_str() + pos + 7;
        char* end = nullptr;
        float v = std::strtof(start, &end);
        if (end != start) {
            info.volume = std::clamp(static_cast<int>(std::round(v * 100.0f)), 0, max_percent);
        }
    }
    info.muted = (out.find("[MUTED]") != std::string::npos);
    return info;
}

bool run_cmd(const std::vector<std::string>& args, bool detached) {
    if (detached) return miquproc::exec_detached(args);
    return miquproc::exec_capture(args).ok();
}

} // namespace

VolumeInfo query_default_sink(int max_percent) {
    return parse_wpctl_volume("@DEFAULT_AUDIO_SINK@", max_percent);
}

VolumeInfo query_default_source(int max_percent) {
    return parse_wpctl_volume("@DEFAULT_AUDIO_SOURCE@", max_percent);
}

bool set_default_sink_volume(int percent, int max_percent, bool detached) {
    int p = std::clamp(percent, 0, max_percent);
    std::string limit = miquproc::format_c_float(max_percent / 100.0, 1);
    std::string val = miquproc::format_c_float(p / 100.0, 2);
    if (run_cmd({"wpctl", "set-volume", "-l", limit, "@DEFAULT_AUDIO_SINK@", val}, detached)) {
        return true;
    }
    return run_cmd({"pactl", "set-sink-volume", "@DEFAULT_SINK@", std::to_string(p) + "%"}, detached);
}

bool set_default_sink_mute(bool muted, bool detached) {
    return run_cmd({"wpctl", "set-mute", "@DEFAULT_AUDIO_SINK@", muted ? "1" : "0"}, detached);
}

bool toggle_default_sink_mute(bool detached) {
    if (run_cmd({"wpctl", "set-mute", "@DEFAULT_AUDIO_SINK@", "toggle"}, detached)) {
        return true;
    }
    return run_cmd({"pactl", "set-sink-mute", "@DEFAULT_SINK@", "toggle"}, detached);
}

bool set_default_source_volume(int percent, int max_percent, bool detached) {
    int p = std::clamp(percent, 0, max_percent);
    std::string limit = miquproc::format_c_float(max_percent / 100.0, 1);
    std::string val = miquproc::format_c_float(p / 100.0, 2);
    return run_cmd({"wpctl", "set-volume", "-l", limit, "@DEFAULT_AUDIO_SOURCE@", val}, detached);
}

bool set_default_source_mute(bool muted, bool detached) {
    return run_cmd({"wpctl", "set-mute", "@DEFAULT_AUDIO_SOURCE@", muted ? "1" : "0"}, detached);
}

bool toggle_default_source_mute(bool detached) {
    return run_cmd({"wpctl", "set-mute", "@DEFAULT_AUDIO_SOURCE@", "toggle"}, detached);
}

void set_default_node(int id) {
    if (id <= 0) return;
    miquproc::exec_detached({"wpctl", "set-default", std::to_string(id)});
}

} // namespace miquaudio
