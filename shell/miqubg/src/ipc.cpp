#include "ipc.hpp"
#include <sys/eventfd.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>
#include <cstdlib>
#include <iostream>
#include <cstring>
#include <cerrno>
#include <vector>
#include <poll.h>

namespace miqubg {

std::string IPC::get_socket_path() {
    const char* wayland_display = std::getenv("WAYLAND_DISPLAY");
    std::string display_name = (wayland_display && *wayland_display) ? wayland_display : "wayland-0";

    const char* runtime_dir = std::getenv("XDG_RUNTIME_DIR");
    if (runtime_dir && *runtime_dir) {
        return std::string(runtime_dir) + "/miqubg-" + display_name + ".sock";
    }

    return "/tmp/miqubg-" + std::to_string(getuid()) + "-" + display_name + ".sock";
}

bool IPC::send_command(const std::string& command, std::string& response) {
    std::string sock_path = get_socket_path();

    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return false;

    struct timeval tv;
    tv.tv_sec = 2;
    tv.tv_usec = 0;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    struct sockaddr_un addr;
    std::memset(&addr, 0, sizeof(addr));
    addr.sun_family = AF_UNIX;
    if (sock_path.size() >= sizeof(addr.sun_path)) {
        close(fd);
        return false;
    }
    std::strncpy(addr.sun_path, sock_path.c_str(), sizeof(addr.sun_path) - 1);

    if (connect(fd, (struct sockaddr*)&addr, sizeof(addr)) < 0) {
        close(fd);
        return false;
    }

    std::string msg = command;
    if (msg.empty() || msg.back() != '\n') {
        msg += '\n';
    }

    ssize_t sent = send(fd, msg.c_str(), msg.size(), MSG_NOSIGNAL);
    if (sent < 0) {
        close(fd);
        return false;
    }

    char buf[4096];
    std::string full_response;
    while (true) {
        ssize_t n = read(fd, buf, sizeof(buf));
        if (n <= 0) break;
        full_response.append(buf, n);
    }
    while (!full_response.empty() && (full_response.back() == '\n' || full_response.back() == '\r')) {
        full_response.pop_back();
    }
    response = full_response;

    close(fd);
    return true;
}

IPCServer::IPCServer(CommandHandler handler)
    : m_handler(std::move(handler))
    , m_socket_path(IPC::get_socket_path())
{
}

IPCServer::~IPCServer() {
    stop();
}

bool IPCServer::start() {
    if (m_running) return true;

    // Check if another instance is already actively listening
    std::string test_resp;
    if (IPC::send_command("PING", test_resp)) {
        std::cerr << "[miqubg] Another daemon is already running on " << m_socket_path << std::endl;
        return false;
    }

    // Unlink any stale socket file
    unlink(m_socket_path.c_str());

    m_server_fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (m_server_fd < 0) {
        std::cerr << "[miqubg] Failed to create IPC socket: " << strerror(errno) << std::endl;
        return false;
    }

    struct sockaddr_un addr;
    std::memset(&addr, 0, sizeof(addr));
    addr.sun_family = AF_UNIX;
    if (m_socket_path.size() >= sizeof(addr.sun_path)) {
        std::cerr << "[miqubg] IPC socket path too long: " << m_socket_path << std::endl;
        close(m_server_fd);
        m_server_fd = -1;
        return false;
    }
    std::strncpy(addr.sun_path, m_socket_path.c_str(), sizeof(addr.sun_path) - 1);

    if (bind(m_server_fd, (struct sockaddr*)&addr, sizeof(addr)) < 0) {
        std::cerr << "[miqubg] Failed to bind IPC socket to " << m_socket_path << ": " << strerror(errno) << std::endl;
        close(m_server_fd);
        m_server_fd = -1;
        return false;
    }

    chmod(m_socket_path.c_str(), 0600);

    if (listen(m_server_fd, 16) < 0) {
        std::cerr << "[miqubg] Failed to listen on IPC socket: " << strerror(errno) << std::endl;
        close(m_server_fd);
        m_server_fd = -1;
        unlink(m_socket_path.c_str());
        return false;
    }

    m_wake_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    if (m_wake_fd < 0) {
        std::cerr << "[miqubg] Failed to create IPC wake eventfd: " << strerror(errno) << std::endl;
        close(m_server_fd);
        m_server_fd = -1;
        unlink(m_socket_path.c_str());
        return false;
    }

    m_running = true;
    m_thread = std::thread(&IPCServer::listen_loop, this);
    return true;
}

void IPCServer::stop() {
    if (!m_running.exchange(false)) return;

    if (m_wake_fd >= 0) {
        uint64_t val = 1;
        ssize_t ignored = write(m_wake_fd, &val, sizeof(val));
        (void)ignored;
    }

    if (m_thread.joinable()) {
        m_thread.join();
    }

    if (m_wake_fd >= 0) {
        close(m_wake_fd);
        m_wake_fd = -1;
    }
    if (m_server_fd >= 0) {
        shutdown(m_server_fd, SHUT_RDWR);
        close(m_server_fd);
        m_server_fd = -1;
    }

    unlink(m_socket_path.c_str());
}

void IPCServer::listen_loop() {
    while (m_running.load()) {
        struct pollfd pfds[2];
        pfds[0].fd = m_server_fd;
        pfds[0].events = POLLIN;
        pfds[0].revents = 0;
        pfds[1].fd = m_wake_fd;
        pfds[1].events = POLLIN;
        pfds[1].revents = 0;

        int ret = poll(pfds, 2, -1);
        if (ret < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (pfds[1].revents & POLLIN) {
            uint64_t val = 0;
            ssize_t ignored = read(m_wake_fd, &val, sizeof(val));
            (void)ignored;
            if (!m_running.load()) break;
        }
        if (pfds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
            break;
        }
        if (!(pfds[0].revents & POLLIN)) {
            continue;
        }

        int client_fd = accept4(m_server_fd, nullptr, nullptr, SOCK_CLOEXEC);
        if (client_fd < 0) {
            if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) continue;
            break;
        }

        char buf[2048];
        std::memset(buf, 0, sizeof(buf));
        ssize_t n = read(client_fd, buf, sizeof(buf) - 1);
        if (n > 0) {
            std::string cmd(buf, n);
            while (!cmd.empty() && (cmd.back() == '\n' || cmd.back() == '\r')) {
                cmd.pop_back();
            }

            std::string resp = "OK";
            if (cmd == "PING") {
                resp = "PONG";
            } else if (m_handler) {
                resp = m_handler(cmd);
            }

            if (resp.empty() || resp.back() != '\n') {
                resp += '\n';
            }
            ssize_t ignored = send(client_fd, resp.c_str(), resp.size(), MSG_NOSIGNAL);
            (void)ignored;
        }

        close(client_fd);
    }
}

} // namespace miqubg
