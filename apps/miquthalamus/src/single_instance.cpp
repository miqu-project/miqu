#include "single_instance.hpp"
#include <cerrno>
#include <cstdlib>
#include <cstring>
#include <poll.h>
#include <sys/eventfd.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>

namespace miquthalamus {

SingleInstance::SingleInstance() = default;

SingleInstance::~SingleInstance() {
    stop();
}

std::string SingleInstance::socket_path() {
    const char* rt = std::getenv("XDG_RUNTIME_DIR");
    if (rt && *rt) return std::string(rt) + "/miquthalamus.sock";
    return "/tmp/miquthalamus-" + std::to_string(::getuid()) + ".sock";
}

bool SingleInstance::send_command(const std::string& cmd) {
    std::string path = socket_path();
    struct sockaddr_un addr{};
    if (path.size() >= sizeof(addr.sun_path)) return false;

    int fd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return false;
    addr.sun_family = AF_UNIX;
    std::memcpy(addr.sun_path, path.c_str(), path.size() + 1);

    if (::connect(fd, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) != 0) {
        ::close(fd);
        return false;
    }

    size_t sent = 0;
    while (sent < cmd.size()) {
        ssize_t n = ::send(fd, cmd.data() + sent, cmd.size() - sent, MSG_NOSIGNAL);
        if (n < 0) {
            if (errno == EINTR) continue;
            break;
        }
        sent += static_cast<size_t>(n);
    }
    ::close(fd);
    return sent == cmd.size();
}

bool SingleInstance::start_server(std::function<void(const std::string& cmd)> on_command) {
    std::string path = socket_path();
    struct sockaddr_un addr{};
    if (path.size() >= sizeof(addr.sun_path)) return false;

    ::unlink(path.c_str());
    mode_t prev = ::umask(0077);
    m_listen_fd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC | SOCK_NONBLOCK, 0);
    if (m_listen_fd < 0) {
        ::umask(prev);
        return false;
    }
    addr.sun_family = AF_UNIX;
    std::memcpy(addr.sun_path, path.c_str(), path.size() + 1);
    if (::bind(m_listen_fd, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) != 0 ||
        ::listen(m_listen_fd, 4) != 0) {
        ::umask(prev);
        ::close(m_listen_fd);
        m_listen_fd = -1;
        return false;
    }
    ::umask(prev);

    m_stop_fd = ::eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    m_running.store(true);
    m_thread = std::thread([this, on_command = std::move(on_command)]() {
        while (m_running.load()) {
            struct pollfd fds[2];
            fds[0] = {m_listen_fd, POLLIN, 0};
            fds[1] = {m_stop_fd, POLLIN, 0};
            int pr = ::poll(fds, (m_stop_fd >= 0 ? 2 : 1), -1);
            if (pr < 0) {
                if (errno == EINTR) continue;
                break;
            }
            if (m_stop_fd >= 0 && (fds[1].revents & POLLIN)) break;
            if (fds[0].revents & POLLIN) {
                int cfd = ::accept4(m_listen_fd, nullptr, nullptr, SOCK_CLOEXEC);
                if (cfd < 0) continue;
                struct timeval tv{2, 0};
                ::setsockopt(cfd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
                std::string msg;
                char buf[1024];
                while (msg.size() < 65536) {
                    ssize_t n = ::recv(cfd, buf, sizeof(buf), 0);
                    if (n <= 0) break;
                    msg.append(buf, static_cast<size_t>(n));
                }
                ::close(cfd);
                if (!msg.empty() && on_command) {
                    on_command(msg);
                }
            }
        }
    });
    return true;
}

void SingleInstance::stop() {
    if (!m_running.exchange(false)) return;
    if (m_stop_fd >= 0) {
        uint64_t one = 1;
        (void)::write(m_stop_fd, &one, sizeof(one));
    }
    if (m_thread.joinable()) m_thread.join();
    if (m_stop_fd >= 0) { ::close(m_stop_fd); m_stop_fd = -1; }
    if (m_listen_fd >= 0) {
        ::close(m_listen_fd);
        m_listen_fd = -1;
        ::unlink(socket_path().c_str());
    }
}

} // namespace miquthalamus
