#pragma once

namespace miquaudio {

struct VolumeInfo {
    int volume = 50; // 0..150 depending on target
    bool muted = false;
};

/// Query volume and mute state for the default PipeWire sink or source via wpctl.
VolumeInfo query_default_sink(int max_percent = 100);
VolumeInfo query_default_source(int max_percent = 150);

/// Set volume/mute for default PipeWire sink or source (falls back to pactl on sink when needed).
bool set_default_sink_volume(int percent, int max_percent = 100, bool detached = false);
bool set_default_sink_mute(bool muted, bool detached = false);
bool toggle_default_sink_mute(bool detached = false);

bool set_default_source_volume(int percent, int max_percent = 150, bool detached = false);
bool set_default_source_mute(bool muted, bool detached = false);
bool toggle_default_source_mute(bool detached = false);

/// Set default PipeWire sink/source node ID.
void set_default_node(int id);

} // namespace miquaudio
