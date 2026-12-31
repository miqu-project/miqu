#include "image_io.hpp"
#include <miqutoolkit/core/fs_utils.hpp>

#include <gdk-pixbuf/gdk-pixbuf.h>
#include <algorithm>
#include <cctype>
#include <cerrno>
#include <csignal>
#include <ctime>
#include <fcntl.h>
#include <filesystem>
#include <iostream>
#include <sys/wait.h>
#include <unistd.h>
#include <vector>

namespace fs = std::filesystem;

namespace miqushot {

namespace {

bool pipe_bytes_to_command(const char* cmd, const char* const argv[], const uint8_t* data, size_t len) {
    int pipefd[2];
    if (pipe2(pipefd, O_CLOEXEC) != 0) return false;

    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        return false;
    }

    if (pid == 0) {
        close(pipefd[1]);
        dup2(pipefd[0], STDIN_FILENO);
        close(pipefd[0]);
        execvp(cmd, const_cast<char* const*>(argv));
        _exit(127);
    }

    close(pipefd[0]);
    auto prev_sigpipe = std::signal(SIGPIPE, SIG_IGN);
    size_t written = 0;
    while (written < len) {
        ssize_t n = write(pipefd[1], data + written, len - written);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) break;
        written += static_cast<size_t>(n);
    }
    close(pipefd[1]);
    std::signal(SIGPIPE, prev_sigpipe);

    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    return written == len && WIFEXITED(status) && WEXITSTATUS(status) == 0;
}

cairo_status_t png_write_to_vec(void* closure, const unsigned char* data, unsigned int length) {
    auto* buf = static_cast<std::vector<uint8_t>*>(closure);
    buf->insert(buf->end(), data, data + length);
    return CAIRO_STATUS_SUCCESS;
}

std::string to_lower(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return std::tolower(c); });
    return s;
}

} // namespace

bool save_surface(cairo_surface_t* surf, const std::string& path) {
    if (!surf || path.empty()) return false;

    std::string expanded = miqu::FsUtils::expand_user_path(path);
    std::error_code ec;
    fs::path p(expanded);
    if (p.has_parent_path()) {
        fs::create_directories(p.parent_path(), ec);
    }

    std::string ext = to_lower(p.extension().string());
    if (ext.empty() || ext == ".png") {
        cairo_status_t st = cairo_surface_write_to_png(surf, expanded.c_str());
        return st == CAIRO_STATUS_SUCCESS;
    }

    // Convert Cairo ARGB32 (BGRA premultiplied) to GdkPixbuf (RGBA) for JPEG, BMP, WebP, etc.
    cairo_surface_flush(surf);
    int w = cairo_image_surface_get_width(surf);
    int h = cairo_image_surface_get_height(surf);
    int src_stride = cairo_image_surface_get_stride(surf);
    const uint8_t* src_data = cairo_image_surface_get_data(surf);
    if (!src_data || w <= 0 || h <= 0) return false;

    GdkPixbuf* pixbuf = gdk_pixbuf_new(GDK_COLORSPACE_RGB, FALSE, 8, w, h);
    if (!pixbuf) return false;

    int dst_stride = gdk_pixbuf_get_rowstride(pixbuf);
    guchar* dst_data = gdk_pixbuf_get_pixels(pixbuf);
    for (int y = 0; y < h; ++y) {
        const uint32_t* srow = reinterpret_cast<const uint32_t*>(src_data + static_cast<size_t>(y) * src_stride);
        guchar* drow = dst_data + static_cast<size_t>(y) * dst_stride;
        for (int x = 0; x < w; ++x) {
            uint32_t p = srow[x];
            drow[x * 3 + 0] = static_cast<guchar>((p >> 16) & 0xFFu);
            drow[x * 3 + 1] = static_cast<guchar>((p >> 8) & 0xFFu);
            drow[x * 3 + 2] = static_cast<guchar>(p & 0xFFu);
        }
    }

    std::string fmt = ext.substr(1);
    if (fmt == "jpg") fmt = "jpeg";

    GError* err = nullptr;
    gboolean ok = gdk_pixbuf_save(pixbuf, expanded.c_str(), fmt.c_str(), &err, nullptr);
    if (err) {
        std::cerr << "[miqushot] Save error: " << err->message << "\n";
        g_error_free(err);
    }
    g_object_unref(pixbuf);
    return ok == TRUE;
}

std::string build_screenshot_path(const std::string& save_dir, const std::string& filename_format) {
    std::string dir = miqu::FsUtils::expand_user_path(save_dir);
    if (dir.empty()) {
        dir = miqu::FsUtils::expand_user_path("~/Pictures/Screenshots");
    }

    std::time_t now = std::time(nullptr);
    std::tm tm_now{};
    localtime_r(&now, &tm_now);

    char name_buf[256];
    std::string fmt = filename_format.empty() ? "miqushot_%Y%m%d_%H%M%S.png" : filename_format;
    if (std::strftime(name_buf, sizeof(name_buf), fmt.c_str(), &tm_now) == 0) {
        std::snprintf(name_buf, sizeof(name_buf), "miqushot_%lld.png", static_cast<long long>(now));
    }

    fs::path full = fs::path(dir) / name_buf;
    return full.string();
}

bool copy_surface_to_clipboard(cairo_surface_t* surf) {
    if (!surf) return false;
    std::vector<uint8_t> png_bytes;
    if (cairo_surface_write_to_png_stream(surf, png_write_to_vec, &png_bytes) != CAIRO_STATUS_SUCCESS) {
        return false;
    }
    const char* argv[] = {"miquclip", "copy", "--type", "image/png", nullptr};
    return pipe_bytes_to_command("miquclip", argv, png_bytes.data(), png_bytes.size());
}

bool copy_text_to_clipboard(const std::string& text) {
    if (text.empty()) return false;
    const char* argv[] = {"miquclip", "copy", "--type", "text/plain;charset=utf-8", nullptr};
    return pipe_bytes_to_command(
        "miquclip", argv,
        reinterpret_cast<const uint8_t*>(text.data()),
        text.size()
    );
}

void send_notification(const std::string& summary, const std::string& body, const std::string& icon) {
    pid_t pid = fork();
    if (pid == 0) {
        if (!icon.empty()) {
            const char* argv[] = {"notify-send", "-a", "miqushot", "-i", icon.c_str(), summary.c_str(), body.c_str(), nullptr};
            execvp("notify-send", const_cast<char* const*>(argv));
        } else {
            const char* argv[] = {"notify-send", "-a", "miqushot", summary.c_str(), body.c_str(), nullptr};
            execvp("notify-send", const_cast<char* const*>(argv));
        }
        _exit(127);
    }
    if (pid > 0) {
        int status = 0;
        while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    }
}

} // namespace miqushot
