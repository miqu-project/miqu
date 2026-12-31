#include "core/clip_store.hpp"
#include "ui/picker_window.hpp"
#include "wayland/data_control.hpp"
#include <miqutoolkit/miqutoolkit.hpp>

#include <cerrno>
#include <csignal>
#include <cstring>
#include <iostream>
#include <sstream>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/un.h>
#include <unistd.h>
#include <vector>

namespace {

void print_help() {
    std::cout
        << "miquclip - Native Wayland clipboard manager, daemon, and picker\n\n"
        << "Usage:\n"
        << "  miquclip [--picker]               Open clipboard history popup (toggles if open)\n"
        << "  miquclip --daemon                 Run background persistence & history daemon\n"
        << "  miquclip --init-config            Create user config in ~/.config/miquclip/\n"
        << "  miquclip copy [options] [text]    Copy stdin (or text args) to clipboard\n"
        << "  miquclip paste [options]          Print clipboard contents to stdout\n"
        << "  miquclip clear                    Clear unpinned clipboard history\n"
        << "  miquclip -h, --help               Show this help\n\n"
        << "Copy / Paste options:\n"
        << "  -p, --primary                     Use PRIMARY selection instead of CLIPBOARD\n"
        << "  -t, --type <mime>                 Specify MIME type (default: text/plain;charset=utf-8)\n"
        << "  -n, --no-newline                  (paste) Strip trailing newline if present\n";
}

bool send_copy_to_daemon(bool primary, const std::string& mime, const std::vector<uint8_t>& data) {
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return false;

    timeval tv{2, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    std::string path = miquclip::ClipStore::socket_path();
    if (path.size() >= sizeof(addr.sun_path)) {
        close(fd);
        return false;
    }
    std::snprintf(addr.sun_path, sizeof(addr.sun_path), "%s", path.c_str());

    if (connect(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
        close(fd);
        return false;
    }

    std::string header = "COPY " + std::string(primary ? "1" : "0") + " " +
                         std::to_string(data.size()) + " " + mime + "\n";

    auto write_all = [&](const uint8_t* p, size_t n) -> bool {
        size_t off = 0;
        while (off < n) {
            ssize_t w = write(fd, p + off, n - off);
            if (w < 0 && errno == EINTR) continue;
            if (w <= 0) return false;
            off += static_cast<size_t>(w);
        }
        return true;
    };

    bool ok = write_all(reinterpret_cast<const uint8_t*>(header.data()), header.size()) &&
              (data.empty() || write_all(data.data(), data.size()));

    char resp[64];
    ssize_t rn = -1;
    if (ok) {
        do {
            rn = read(fd, resp, sizeof(resp) - 1);
        } while (rn < 0 && errno == EINTR);
    }
    close(fd);
    return ok && rn > 0 && std::strncmp(resp, "OK", 2) == 0;
}

int cmd_copy(int argc, char* argv[], int start_idx) {
    bool primary = false;
    std::string mime = "text/plain;charset=utf-8";
    std::vector<std::string> positional;

    for (int i = start_idx; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "-p" || arg == "--primary") {
            primary = true;
        } else if ((arg == "-t" || arg == "--type") && i + 1 < argc) {
            mime = argv[++i];
        } else if (arg == "--") {
            for (int j = i + 1; j < argc; ++j) positional.emplace_back(argv[j]);
            break;
        } else {
            positional.push_back(arg);
        }
    }

    std::vector<uint8_t> data;
    if (!positional.empty()) {
        std::string joined;
        for (size_t i = 0; i < positional.size(); ++i) {
            if (i > 0) joined.push_back(' ');
            joined += positional[i];
        }
        data.assign(joined.begin(), joined.end());
    } else {
        char buf[16384];
        while (true) {
            ssize_t n = read(STDIN_FILENO, buf, sizeof(buf));
            if (n > 0) {
                data.insert(data.end(), reinterpret_cast<uint8_t*>(buf), reinterpret_cast<uint8_t*>(buf) + n);
            } else if (n < 0 && errno == EINTR) {
                continue;
            } else {
                break;
            }
        }
    }

    if (data.empty()) return 0;

    if (send_copy_to_daemon(primary, mime, data)) {
        return 0;
    }
    return miquclip::serve_wayland_selection_forked(primary, mime, data) ? 0 : 1;
}

int cmd_paste(int argc, char* argv[], int start_idx) {
    bool primary = false;
    bool no_newline = false;
    std::string preferred_mime;

    for (int i = start_idx; i < argc; ++i) {
        std::string arg = argv[i];
        if (arg == "-p" || arg == "--primary") {
            primary = true;
        } else if (arg == "-n" || arg == "--no-newline") {
            no_newline = true;
        } else if ((arg == "-t" || arg == "--type") && i + 1 < argc) {
            preferred_mime = argv[++i];
        }
    }

    std::string out_mime;
    std::vector<uint8_t> data;
    if (!miquclip::read_wayland_selection(primary, preferred_mime, out_mime, data)) {
        return 1;
    }

    if (no_newline && !data.empty() && data.back() == '\n') {
        data.pop_back();
    }

    if (!data.empty()) {
        size_t off = 0;
        while (off < data.size()) {
            ssize_t w = write(STDOUT_FILENO, data.data() + off, data.size() - off);
            if (w < 0 && errno == EINTR) continue;
            if (w <= 0) break;
            off += static_cast<size_t>(w);
        }
    }
    return 0;
}

} // namespace

int main(int argc, char* argv[]) {
    signal(SIGPIPE, SIG_IGN);
    auto cfg = miquclip::ClipConfig::load();

    if (argc <= 1) {
        return miquclip::run_picker(cfg);
    }

    std::string sub = argv[1];
    if (sub == "-h" || sub == "--help") {
        print_help();
        return 0;
    }
    if (sub == "--init-config") {
        std::string out = miqu::Config::init_user_config("miquclip");
        if (out.empty()) {
            std::cerr << "Failed to initialize user config for miquclip.\n";
            return 1;
        }
        std::cout << "Initialized config: " << out << "\n";
        return 0;
    }
    if (sub == "--daemon" || sub == "daemon") {
        return miquclip::run_daemon(cfg);
    }
    if (sub == "--picker" || sub == "picker") {
        return miquclip::run_picker(cfg);
    }
    if (sub == "copy") {
        return cmd_copy(argc, argv, 2);
    }
    if (sub == "paste") {
        return cmd_paste(argc, argv, 2);
    }
    if (sub == "clear") {
        std::string reply;
        if (!miquclip::ClipStore::send_daemon_command("CLEAR", &reply)) {
            miquclip::ClipStore store(cfg);
            store.clear_unpinned();
        }
        return 0;
    }

    std::cerr << "Unknown option: " << sub << "\n";
    print_help();
    return 1;
}
