#include "udisks2_client.hpp"

#include <poll.h>
#include <systemd/sd-bus.h>
#include <unistd.h>

#include <cstdio>
#include <cstring>
#include <unordered_map>
#include <unordered_set>

namespace fs = std::filesystem;

namespace miqu {

namespace {

struct DriveInfo {
    std::string vendor;
    std::string model;
    std::string connection_bus;
    uint64_t size = 0;
    bool removable = false;
    bool media_removable = false;
    bool ejectable = false;
    bool optical = false;
    bool can_power_off = false;
};

struct BlockInfo {
    std::string object_path;
    std::string device_path;
    std::string preferred_device;
    std::string id_label;
    std::string id_type;
    std::string id_usage;
    std::string hint_name;
    std::string hint_icon_name;
    std::string drive_path;
    std::string mount_point;
    uint64_t size = 0;
    bool hint_ignore = false;
    bool hint_system = false;
    bool has_filesystem = false;
    bool is_loop = false;
};

std::string read_byte_array_string(sd_bus_message* m) {
    const void* data = nullptr;
    size_t len = 0;
    if (sd_bus_message_read_array(m, 'y', &data, &len) < 0 || !data || len == 0) {
        return {};
    }
    const char* bytes = static_cast<const char*>(data);
    while (len > 0 && bytes[len - 1] == '\0') {
        --len;
    }
    return std::string(bytes, len);
}

std::string format_size_short(uint64_t bytes) {
    if (bytes == 0) return {};
    static constexpr const char* units[] = {"B", "KB", "MB", "GB", "TB"};
    double val = static_cast<double>(bytes);
    size_t u = 0;
    while (val >= 1000.0 && u < 4) {
        val /= 1000.0;
        ++u;
    }
    char buf[32];
    if (u == 0) {
        std::snprintf(buf, sizeof(buf), "%llu B", static_cast<unsigned long long>(bytes));
    } else {
        std::snprintf(buf, sizeof(buf), "%.1f %s", val, units[u]);
    }
    return buf;
}

bool is_system_mount(const std::string& mp) {
    return mp == "/" || mp == "/boot" || mp == "/boot/efi" || mp == "/home" ||
           mp == "/var" || mp == "/usr" || mp == "/tmp" || mp == "/etc" ||
           mp == "/opt" || mp == "/srv" || mp == "[SWAP]";
}

std::string trim_copy(const std::string& s) {
    size_t a = 0;
    while (a < s.size() && (s[a] == ' ' || s[a] == '\t')) ++a;
    size_t b = s.size();
    while (b > a && (s[b - 1] == ' ' || s[b - 1] == '\t')) --b;
    return s.substr(a, b - a);
}

int append_empty_options(sd_bus_message* m) {
    int r = sd_bus_message_open_container(m, 'a', "{sv}");
    if (r < 0) return r;
    return sd_bus_message_close_container(m);
}

} // namespace

Udisks2Client::~Udisks2Client() {
    stop_monitor();
}

std::vector<Udisks2Volume> Udisks2Client::list_volumes() {
    std::vector<Udisks2Volume> out;

    sd_bus* bus = nullptr;
    if (sd_bus_open_system(&bus) < 0 || !bus) {
        return out;
    }

    sd_bus_error err = SD_BUS_ERROR_NULL;
    sd_bus_message* reply = nullptr;
    int r = sd_bus_call_method(
        bus,
        "org.freedesktop.UDisks2",
        "/org/freedesktop/UDisks2",
        "org.freedesktop.DBus.ObjectManager",
        "GetManagedObjects",
        &err,
        &reply,
        "");

    if (r < 0 || !reply) {
        sd_bus_error_free(&err);
        sd_bus_unref(bus);
        return out;
    }

    std::unordered_map<std::string, DriveInfo> drives;
    std::vector<BlockInfo> blocks;

    if (sd_bus_message_enter_container(reply, 'a', "{oa{sa{sv}}}") >= 0) {
        while (sd_bus_message_enter_container(reply, 'e', "oa{sa{sv}}") > 0) {
            const char* obj_path_c = nullptr;
            if (sd_bus_message_read_basic(reply, 'o', &obj_path_c) < 0 || !obj_path_c) {
                sd_bus_message_exit_container(reply);
                continue;
            }
            std::string obj_path = obj_path_c;
            bool is_drive_obj = obj_path.rfind("/org/freedesktop/UDisks2/drives/", 0) == 0;
            bool is_block_obj = obj_path.rfind("/org/freedesktop/UDisks2/block_devices/", 0) == 0;

            DriveInfo drive;
            BlockInfo block;
            block.object_path = obj_path;

            if (sd_bus_message_enter_container(reply, 'a', "{sa{sv}}") >= 0) {
                while (sd_bus_message_enter_container(reply, 'e', "sa{sv}") > 0) {
                    const char* iface_c = nullptr;
                    if (sd_bus_message_read_basic(reply, 's', &iface_c) < 0 || !iface_c) {
                        sd_bus_message_exit_container(reply);
                        continue;
                    }
                    std::string iface = iface_c;
                    if (iface == "org.freedesktop.UDisks2.Filesystem") {
                        block.has_filesystem = true;
                    } else if (iface == "org.freedesktop.UDisks2.Loop") {
                        block.is_loop = true;
                    }

                    if (sd_bus_message_enter_container(reply, 'a', "{sv}") >= 0) {
                        while (sd_bus_message_enter_container(reply, 'e', "sv") > 0) {
                            const char* prop_c = nullptr;
                            if (sd_bus_message_read_basic(reply, 's', &prop_c) < 0 || !prop_c) {
                                sd_bus_message_exit_container(reply);
                                continue;
                            }
                            std::string prop = prop_c;
                            const char* contents = nullptr;
                            char type = 0;
                            if (sd_bus_message_peek_type(reply, &type, &contents) < 0 || !contents) {
                                sd_bus_message_exit_container(reply);
                                continue;
                            }

                            if (sd_bus_message_enter_container(reply, 'v', contents) >= 0) {
                                bool handled = false;
                                if (is_drive_obj && iface == "org.freedesktop.UDisks2.Drive") {
                                    if (prop == "Vendor" && type == 's') {
                                        const char* v = nullptr;
                                        if (sd_bus_message_read_basic(reply, 's', &v) >= 0 && v) drive.vendor = v;
                                        handled = true;
                                    } else if (prop == "Model" && type == 's') {
                                        const char* v = nullptr;
                                        if (sd_bus_message_read_basic(reply, 's', &v) >= 0 && v) drive.model = v;
                                        handled = true;
                                    } else if (prop == "ConnectionBus" && type == 's') {
                                        const char* v = nullptr;
                                        if (sd_bus_message_read_basic(reply, 's', &v) >= 0 && v) drive.connection_bus = v;
                                        handled = true;
                                    } else if (prop == "Size" && type == 't') {
                                        sd_bus_message_read_basic(reply, 't', &drive.size);
                                        handled = true;
                                    } else if (prop == "Removable" && type == 'b') {
                                        int b = 0;
                                        if (sd_bus_message_read_basic(reply, 'b', &b) >= 0) drive.removable = (b != 0);
                                        handled = true;
                                    } else if (prop == "MediaRemovable" && type == 'b') {
                                        int b = 0;
                                        if (sd_bus_message_read_basic(reply, 'b', &b) >= 0) drive.media_removable = (b != 0);
                                        handled = true;
                                    } else if (prop == "Ejectable" && type == 'b') {
                                        int b = 0;
                                        if (sd_bus_message_read_basic(reply, 'b', &b) >= 0) drive.ejectable = (b != 0);
                                        handled = true;
                                    } else if (prop == "Optical" && type == 'b') {
                                        int b = 0;
                                        if (sd_bus_message_read_basic(reply, 'b', &b) >= 0) drive.optical = (b != 0);
                                        handled = true;
                                    } else if (prop == "CanPowerOff" && type == 'b') {
                                        int b = 0;
                                        if (sd_bus_message_read_basic(reply, 'b', &b) >= 0) drive.can_power_off = (b != 0);
                                        handled = true;
                                    }
                                } else if (is_block_obj && iface == "org.freedesktop.UDisks2.Block") {
                                    if (prop == "Device" && std::strcmp(contents, "ay") == 0) {
                                        block.device_path = read_byte_array_string(reply);
                                        handled = true;
                                    } else if (prop == "PreferredDevice" && std::strcmp(contents, "ay") == 0) {
                                        block.preferred_device = read_byte_array_string(reply);
                                        handled = true;
                                    } else if (prop == "IdLabel" && type == 's') {
                                        const char* v = nullptr;
                                        if (sd_bus_message_read_basic(reply, 's', &v) >= 0 && v) block.id_label = v;
                                        handled = true;
                                    } else if (prop == "IdType" && type == 's') {
                                        const char* v = nullptr;
                                        if (sd_bus_message_read_basic(reply, 's', &v) >= 0 && v) block.id_type = v;
                                        handled = true;
                                    } else if (prop == "IdUsage" && type == 's') {
                                        const char* v = nullptr;
                                        if (sd_bus_message_read_basic(reply, 's', &v) >= 0 && v) block.id_usage = v;
                                        handled = true;
                                    } else if (prop == "HintName" && type == 's') {
                                        const char* v = nullptr;
                                        if (sd_bus_message_read_basic(reply, 's', &v) >= 0 && v) block.hint_name = v;
                                        handled = true;
                                    } else if (prop == "HintIconName" && type == 's') {
                                        const char* v = nullptr;
                                        if (sd_bus_message_read_basic(reply, 's', &v) >= 0 && v) block.hint_icon_name = v;
                                        handled = true;
                                    } else if (prop == "Drive" && type == 'o') {
                                        const char* v = nullptr;
                                        if (sd_bus_message_read_basic(reply, 'o', &v) >= 0 && v) block.drive_path = v;
                                        handled = true;
                                    } else if (prop == "Size" && type == 't') {
                                        sd_bus_message_read_basic(reply, 't', &block.size);
                                        handled = true;
                                    } else if (prop == "HintIgnore" && type == 'b') {
                                        int b = 0;
                                        if (sd_bus_message_read_basic(reply, 'b', &b) >= 0) block.hint_ignore = (b != 0);
                                        handled = true;
                                    } else if (prop == "HintSystem" && type == 'b') {
                                        int b = 0;
                                        if (sd_bus_message_read_basic(reply, 'b', &b) >= 0) block.hint_system = (b != 0);
                                        handled = true;
                                    }
                                } else if (is_block_obj && iface == "org.freedesktop.UDisks2.Filesystem") {
                                    if (prop == "MountPoints" && std::strcmp(contents, "aay") == 0) {
                                        if (sd_bus_message_enter_container(reply, 'a', "ay") >= 0) {
                                            while (sd_bus_message_peek_type(reply, nullptr, nullptr) > 0) {
                                                std::string mp = read_byte_array_string(reply);
                                                if (!mp.empty() && block.mount_point.empty()) {
                                                    block.mount_point = mp;
                                                }
                                            }
                                            sd_bus_message_exit_container(reply);
                                        }
                                        handled = true;
                                    }
                                }

                                if (!handled) {
                                    sd_bus_message_skip(reply, contents);
                                }
                                sd_bus_message_exit_container(reply);
                            }
                            sd_bus_message_exit_container(reply);
                        }
                        sd_bus_message_exit_container(reply);
                    }
                    sd_bus_message_exit_container(reply);
                }
                sd_bus_message_exit_container(reply);
            }

            if (is_drive_obj) {
                drives[obj_path] = std::move(drive);
            } else if (is_block_obj) {
                blocks.push_back(std::move(block));
            }
            sd_bus_message_exit_container(reply);
        }
        sd_bus_message_exit_container(reply);
    }

    sd_bus_message_unref(reply);
    sd_bus_error_free(&err);
    sd_bus_unref(bus);

    for (const auto& b : blocks) {
        if (b.is_loop || b.hint_ignore) continue;
        if (b.device_path.empty()) continue;
        if (b.device_path.rfind("/dev/loop", 0) == 0 || b.device_path.rfind("/dev/zram", 0) == 0) continue;
        if (b.id_type == "swap") continue;
        if (!b.mount_point.empty() && is_system_mount(b.mount_point)) continue;

        DriveInfo d;
        bool has_drive = false;
        if (!b.drive_path.empty() && b.drive_path != "/") {
            auto it = drives.find(b.drive_path);
            if (it != drives.end()) {
                d = it->second;
                has_drive = true;
            }
        }

        if (!b.has_filesystem && !(has_drive && d.optical)) continue;

        bool removable = has_drive && (d.removable || d.media_removable || d.optical ||
                                       d.connection_bus == "usb" || d.connection_bus == "sdio");
        bool media_mount = b.mount_point.rfind("/run/media/", 0) == 0 ||
                           b.mount_point.rfind("/media/", 0) == 0 ||
                           b.mount_point.rfind("/mnt/", 0) == 0;
        if (!removable && !media_mount && b.hint_system) continue;
        if (!removable && !media_mount && !b.has_filesystem) continue;

        Udisks2Volume vol;
        vol.object_path = b.object_path;
        vol.drive_object_path = (b.drive_path != "/") ? b.drive_path : "";
        vol.device_path = !b.preferred_device.empty() ? b.preferred_device : b.device_path;
        vol.fstype = b.id_type;
        vol.size_bytes = b.size;
        vol.is_removable = removable;
        vol.is_optical = has_drive && d.optical;
        vol.ejectable = has_drive && d.ejectable;
        vol.can_power_off = has_drive && d.can_power_off;

        if (!b.mount_point.empty()) {
            vol.mount_point = fs::path(b.mount_point);
            vol.is_mounted = true;
        }

        if (!b.hint_name.empty()) {
            vol.title = b.hint_name;
        } else if (!b.id_label.empty()) {
            vol.title = b.id_label;
        } else {
            std::string dev_name = fs::path(vol.device_path).filename().string();
            std::string size_str = format_size_short(b.size);
            if (has_drive && (!d.vendor.empty() || !d.model.empty()) && size_str.empty()) {
                vol.title = trim_copy(d.vendor + " " + d.model);
            } else {
                vol.title = size_str.empty() ? dev_name : (dev_name + " (" + size_str + ")");
            }
        }

        if (!b.hint_icon_name.empty()) {
            vol.icon = b.hint_icon_name;
        } else if (vol.is_optical) {
            vol.icon = "media-optical";
        } else {
            vol.icon = "drive-removable-media";
        }

        out.push_back(std::move(vol));
    }

    return out;
}

Udisks2Result Udisks2Client::mount(const std::string& block_object_path) {
    Udisks2Result res;
    if (block_object_path.empty()) {
        res.error = "Missing UDisks2 block object path";
        return res;
    }

    sd_bus* bus = nullptr;
    if (sd_bus_open_system(&bus) < 0 || !bus) {
        res.error = "Failed to connect to system D-Bus";
        return res;
    }

    sd_bus_message* call = nullptr;
    sd_bus_message* reply = nullptr;
    sd_bus_error err = SD_BUS_ERROR_NULL;

    int r = sd_bus_message_new_method_call(
        bus, &call,
        "org.freedesktop.UDisks2",
        block_object_path.c_str(),
        "org.freedesktop.UDisks2.Filesystem",
        "Mount");
    if (r >= 0) r = append_empty_options(call);
    if (r >= 0) r = sd_bus_call(bus, call, 0, &err, &reply);

    if (r >= 0 && reply) {
        const char* mp = nullptr;
        if (sd_bus_message_read(reply, "s", &mp) >= 0 && mp) {
            res.mount_point = mp;
        }
        res.ok = true;
    } else {
        res.error = err.message ? err.message : "UDisks2 Mount failed";
    }

    if (call) sd_bus_message_unref(call);
    if (reply) sd_bus_message_unref(reply);
    sd_bus_error_free(&err);
    sd_bus_unref(bus);
    return res;
}

Udisks2Result Udisks2Client::unmount(const std::string& block_object_path) {
    Udisks2Result res;
    if (block_object_path.empty()) {
        res.error = "Missing UDisks2 block object path";
        return res;
    }

    sd_bus* bus = nullptr;
    if (sd_bus_open_system(&bus) < 0 || !bus) {
        res.error = "Failed to connect to system D-Bus";
        return res;
    }

    sd_bus_message* call = nullptr;
    sd_bus_message* reply = nullptr;
    sd_bus_error err = SD_BUS_ERROR_NULL;

    int r = sd_bus_message_new_method_call(
        bus, &call,
        "org.freedesktop.UDisks2",
        block_object_path.c_str(),
        "org.freedesktop.UDisks2.Filesystem",
        "Unmount");
    if (r >= 0) r = append_empty_options(call);
    if (r >= 0) r = sd_bus_call(bus, call, 0, &err, &reply);

    if (r >= 0) {
        res.ok = true;
    } else {
        res.error = err.message ? err.message : "UDisks2 Unmount failed";
    }

    if (call) sd_bus_message_unref(call);
    if (reply) sd_bus_message_unref(reply);
    sd_bus_error_free(&err);
    sd_bus_unref(bus);
    return res;
}

Udisks2Result Udisks2Client::power_off_or_eject(const std::string& drive_object_path, bool is_optical) {
    Udisks2Result res;
    if (drive_object_path.empty() || drive_object_path == "/") {
        res.error = "Missing UDisks2 drive object path";
        return res;
    }

    sd_bus* bus = nullptr;
    if (sd_bus_open_system(&bus) < 0 || !bus) {
        res.error = "Failed to connect to system D-Bus";
        return res;
    }

    sd_bus_message* call = nullptr;
    sd_bus_message* reply = nullptr;
    sd_bus_error err = SD_BUS_ERROR_NULL;

    const char* method = is_optical ? "Eject" : "PowerOff";
    int r = sd_bus_message_new_method_call(
        bus, &call,
        "org.freedesktop.UDisks2",
        drive_object_path.c_str(),
        "org.freedesktop.UDisks2.Drive",
        method);
    if (r >= 0) r = append_empty_options(call);
    if (r >= 0) r = sd_bus_call(bus, call, 0, &err, &reply);

    if (r >= 0) {
        res.ok = true;
    } else {
        res.error = err.message ? err.message : "UDisks2 Drive action failed";
    }

    if (call) sd_bus_message_unref(call);
    if (reply) sd_bus_message_unref(reply);
    sd_bus_error_free(&err);
    sd_bus_unref(bus);
    return res;
}

void Udisks2Client::start_monitor(std::function<void()> on_changed) {
    stop_monitor();
    if (!on_changed) return;

    if (pipe(m_wake_fds) != 0) {
        m_wake_fds[0] = m_wake_fds[1] = -1;
        return;
    }

    m_running.store(true);
    m_monitor_thread = std::thread([this, cb = std::move(on_changed)]() {
        sd_bus* bus = nullptr;
        if (sd_bus_open_system(&bus) < 0 || !bus) {
            return;
        }

        auto dirty = std::make_shared<std::atomic<bool>>(false);
        auto signal_cb = [](sd_bus_message*, void* userdata, sd_bus_error*) -> int {
            auto* flag = static_cast<std::atomic<bool>*>(userdata);
            if (flag) flag->store(true);
            return 0;
        };

        sd_bus_slot* slot_add = nullptr;
        sd_bus_slot* slot_rem = nullptr;
        sd_bus_slot* slot_prop = nullptr;

        sd_bus_match_signal(
            bus, &slot_add,
            "org.freedesktop.UDisks2",
            "/org/freedesktop/UDisks2",
            "org.freedesktop.DBus.ObjectManager",
            "InterfacesAdded",
            signal_cb, dirty.get());

        sd_bus_match_signal(
            bus, &slot_rem,
            "org.freedesktop.UDisks2",
            "/org/freedesktop/UDisks2",
            "org.freedesktop.DBus.ObjectManager",
            "InterfacesRemoved",
            signal_cb, dirty.get());

        sd_bus_match_signal(
            bus, &slot_prop,
            "org.freedesktop.UDisks2",
            nullptr,
            "org.freedesktop.DBus.Properties",
            "PropertiesChanged",
            signal_cb, dirty.get());

        int bus_fd = sd_bus_get_fd(bus);
        while (m_running.load()) {
            while (sd_bus_process(bus, nullptr) > 0) {}

            int timeout_ms = dirty->load() ? 120 : -1;
            struct pollfd fds[2];
            fds[0] = {bus_fd, POLLIN, 0};
            fds[1] = {m_wake_fds[0], POLLIN, 0};

            int pr = poll(fds, 2, timeout_ms);
            if (!m_running.load()) break;
            if (pr < 0) continue;
            if (fds[1].revents & POLLIN) break;

            if (pr == 0 && dirty->exchange(false)) {
                cb();
            } else if (fds[0].revents & POLLIN) {
                while (sd_bus_process(bus, nullptr) > 0) {}
            }
        }

        if (slot_add) sd_bus_slot_unref(slot_add);
        if (slot_rem) sd_bus_slot_unref(slot_rem);
        if (slot_prop) sd_bus_slot_unref(slot_prop);
        sd_bus_unref(bus);
    });
}

void Udisks2Client::stop_monitor() {
    m_running.store(false);
    if (m_wake_fds[1] >= 0) {
        char c = 1;
        ssize_t unused = write(m_wake_fds[1], &c, 1);
        (void)unused;
    }
    if (m_monitor_thread.joinable()) {
        m_monitor_thread.join();
    }
    if (m_wake_fds[0] >= 0) {
        close(m_wake_fds[0]);
        m_wake_fds[0] = -1;
    }
    if (m_wake_fds[1] >= 0) {
        close(m_wake_fds[1]);
        m_wake_fds[1] = -1;
    }
}

} // namespace miqu
