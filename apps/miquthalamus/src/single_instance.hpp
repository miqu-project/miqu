#pragma once

#include <atomic>
#include <functional>
#include <string>
#include <thread>

namespace miquthalamus {

class SingleInstance {
public:
    SingleInstance();
    ~SingleInstance();

    static std::string socket_path();
    // Attempts to forward a command ("SHOW", "OCR", "SETTINGS", "QUERY:<text>") to a running instance.
    static bool send_command(const std::string& cmd);

    bool start_server(std::function<void(const std::string& cmd)> on_command);
    void stop();

private:
    int m_listen_fd = -1;
    int m_stop_fd = -1;
    std::atomic<bool> m_running{false};
    std::thread m_thread;
};

} // namespace miquthalamus
