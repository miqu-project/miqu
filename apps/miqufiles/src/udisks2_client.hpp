#pragma once

#include <atomic>
#include <filesystem>
#include <functional>
#include <string>
#include <thread>
#include <vector>

namespace miqu {

struct Udisks2Volume {
    std::string object_path;       // /org/freedesktop/UDisks2/block_devices/...
    std::string drive_object_path; // /org/freedesktop/UDisks2/drives/...
    std::string device_path;       // /dev/sdb1
    std::string title;             // Display label
    std::string icon;              // Icon name
    std::string fstype;            // e.g. ext4, vfat, exfat
    std::filesystem::path mount_point;
    uint64_t size_bytes = 0;
    bool is_mounted = false;
    bool is_removable = false;
    bool is_optical = false;
    bool ejectable = false;
    bool can_power_off = false;
};

struct Udisks2Result {
    bool ok = false;
    std::string mount_point; // Populated by mount()
    std::string error;
};

class Udisks2Client {
public:
    Udisks2Client() = default;
    ~Udisks2Client();

    Udisks2Client(const Udisks2Client&) = delete;
    Udisks2Client& operator=(const Udisks2Client&) = delete;

    // Enumerate removable/external/mountable volumes via org.freedesktop.UDisks2.
    static std::vector<Udisks2Volume> list_volumes();

    // Synchronous DBus actions (call from worker thread).
    static Udisks2Result mount(const std::string& block_object_path);
    static Udisks2Result unmount(const std::string& block_object_path);
    static Udisks2Result power_off_or_eject(const std::string& drive_object_path, bool is_optical);

    // Background hotplug & mount-change monitor using system sd-bus.
    void start_monitor(std::function<void()> on_changed);
    void stop_monitor();

private:
    std::atomic<bool> m_running{false};
    int m_wake_fds[2] = {-1, -1};
    std::thread m_monitor_thread;
};

} // namespace miqu
