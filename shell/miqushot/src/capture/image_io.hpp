#pragma once

#include <cairo.h>
#include <string>

namespace miqushot {

/// Save a Cairo image surface to disk (.png, .jpg, .jpeg, .bmp, .webp).
bool save_surface(cairo_surface_t* surf, const std::string& path);

/// Generate a timestamped output file path inside save_dir using strftime format.
std::string build_screenshot_path(const std::string& save_dir, const std::string& filename_format);

/// Copy a Cairo surface as PNG to the Wayland clipboard via wl-copy.
bool copy_surface_to_clipboard(cairo_surface_t* surf);

/// Copy plain UTF-8 text to the Wayland clipboard via wl-copy.
bool copy_text_to_clipboard(const std::string& text);

/// Send a desktop notification via notify-send (non-blocking).
void send_notification(const std::string& summary, const std::string& body, const std::string& icon = "");

} // namespace miqushot
