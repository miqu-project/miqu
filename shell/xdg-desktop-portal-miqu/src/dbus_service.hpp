#pragma once

#include "portal_types.hpp"

#include <systemd/sd-bus.h>

#include <atomic>
#include <functional>
#include <memory>
#include <mutex>
#include <queue>
#include <string>
#include <thread>
#include <unordered_map>

namespace miqu_portal {

class PortalDBusService {
public:
    using OpenChooserCallback = std::function<void(
        const FileChooserRequest& req,
        std::function<void(FileChooserResult)> reply_cb)>;
    using CloseRequestCallback = std::function<void(const std::string& request_handle)>;

    PortalDBusService();
    ~PortalDBusService();

    bool start(OpenChooserCallback on_open_chooser, CloseRequestCallback on_close_request);
    void stop();

    // Thread-safe: can be called from the Wayland UI thread.
    void complete_request(const std::string& request_handle, FileChooserResult result);

private:
    struct PendingRequest {
        std::string handle;
        sd_bus_message* call_msg = nullptr;
        sd_bus_slot* request_slot = nullptr;
        std::vector<FileFilter> filters;
    };

    struct CompletedReply {
        std::string handle;
        FileChooserResult result;
    };

    void run_worker();
    void signal_wakeup();
    void drain_completed_replies();
    void send_reply(PendingRequest& pending, const FileChooserResult& result);

    int handle_file_chooser_call(sd_bus_message* m, ChooserMode mode);
    int handle_request_close(sd_bus_message* m, const std::string& handle);

    static int method_open_file(sd_bus_message* m, void* userdata, sd_bus_error* ret_error);
    static int method_save_file(sd_bus_message* m, void* userdata, sd_bus_error* ret_error);
    static int method_save_files(sd_bus_message* m, void* userdata, sd_bus_error* ret_error);
    static int method_request_close(sd_bus_message* m, void* userdata, sd_bus_error* ret_error);

    sd_bus* m_bus = nullptr;
    sd_bus_slot* m_portal_slot = nullptr;
    int m_wakeup_fd = -1;

    std::thread m_worker;
    std::atomic<bool> m_running{false};

    OpenChooserCallback m_on_open_chooser;
    CloseRequestCallback m_on_close_request;

    // Only accessed on the D-Bus worker thread (except cleanup on stop)
    std::unordered_map<std::string, std::unique_ptr<PendingRequest>> m_pending;

    std::mutex m_reply_mutex;
    std::queue<CompletedReply> m_completed_queue;
};

} // namespace miqu_portal
