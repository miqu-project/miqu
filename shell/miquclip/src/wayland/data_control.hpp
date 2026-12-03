#pragma once

#include "core/clip_store.hpp"

#include <cstdint>
#include <string>
#include <vector>

namespace miquclip {

/// Read current Wayland selection (CLIPBOARD or PRIMARY) via zwlr_data_control_v1.
bool read_wayland_selection(bool primary, const std::string& preferred_mime,
                            std::string& out_mime, std::vector<uint8_t>& out_data);

/// Fork a lightweight Wayland background process to serve a selection until replaced.
bool serve_wayland_selection_forked(bool primary, const std::string& mime,
                                    const std::vector<uint8_t>& data);

/// Run the persistent clipboard daemon (Wayland data-control watcher + Unix socket).
int run_daemon(const ClipConfig& cfg);

} // namespace miquclip
