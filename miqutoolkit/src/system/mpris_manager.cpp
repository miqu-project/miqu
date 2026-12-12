#include "miqutoolkit/system/mpris_manager.hpp"
#include "miqutoolkit/core/app_engine.hpp"

#include <systemd/sd-bus.h>
#include <sys/eventfd.h>
#include <poll.h>
#include <unistd.h>

#include <algorithm>
#include <cctype>
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <iostream>

namespace miqu {

namespace {

constexpr const char* kMprisPrefix = "org.mpris.MediaPlayer2.";
constexpr const char* kMprisPath = "/org/mpris/MediaPlayer2";
constexpr const char* kRootIface = "org.mpris.MediaPlayer2";
constexpr const char* kPlayerIface = "org.mpris.MediaPlayer2.Player";
constexpr const char* kPropsIface = "org.freedesktop.DBus.Properties";

bool starts_with(const std::string& s, const char* prefix) {
    return s.rfind(prefix, 0) == 0;
}

bool read_var_str(sd_bus_message* m, std::string& out) {
    if (sd_bus_message_enter_container(m, 'v', "s") < 0) return false;
    const char* v = nullptr;
    if (sd_bus_message_read(m, "s", &v) > 0 && v) out = v;
    sd_bus_message_exit_container(m);
    return true;
}

bool read_var_bool(sd_bus_message* m, bool& out) {
    if (sd_bus_message_enter_container(m, 'v', "b") < 0) return false;
    int b = 0;
    if (sd_bus_message_read(m, "b", &b) > 0) out = (b != 0);
    sd_bus_message_exit_container(m);
    return true;
}

bool read_var_i64(sd_bus_message* m, int64_t& out) {
    if (sd_bus_message_enter_container(m, 'v', nullptr) < 0) return false;
    char t = 0;
    if (sd_bus_message_peek_type(m, &t, nullptr) >= 0) {
        if (t == 'x') {
            int64_t v = 0;
            if (sd_bus_message_read(m, "x", &v) > 0) out = v;
        } else if (t == 't') {
            uint64_t v = 0;
            if (sd_bus_message_read(m, "t", &v) > 0) out = static_cast<int64_t>(v);
        } else {
            sd_bus_message_skip(m, nullptr);
        }
    }
    sd_bus_message_exit_container(m);
    return true;
}

void parse_metadata_dict(sd_bus_message* m, MprisPlayerInfo& info) {
    if (sd_bus_message_enter_container(m, 'a', "{sv}") < 0) return;
    info.track_id.clear();
    info.title.clear();
    info.artist.clear();
    info.album.clear();
    info.art_url.clear();
    info.length_us = 0;

    while (sd_bus_message_enter_container(m, 'e', "sv") > 0) {
        const char* key = nullptr;
        if (sd_bus_message_read(m, "s", &key) < 0 || !key) {
            sd_bus_message_skip(m, "v");
            sd_bus_message_exit_container(m);
            continue;
        }
        std::string k(key);
        if (k == "xesam:title") {
            if (!read_var_str(m, info.title)) sd_bus_message_skip(m, "v");
        } else if (k == "xesam:album") {
            if (!read_var_str(m, info.album)) sd_bus_message_skip(m, "v");
        } else if (k == "mpris:artUrl") {
            if (!read_var_str(m, info.art_url)) sd_bus_message_skip(m, "v");
        } else if (k == "mpris:length") {
            if (!read_var_i64(m, info.length_us)) sd_bus_message_skip(m, "v");
        } else if (k == "mpris:trackid" && sd_bus_message_enter_container(m, 'v', nullptr) >= 0) {
            const char* val = nullptr;
            if (sd_bus_message_read(m, "o", &val) > 0 && val) info.track_id = val;
            else sd_bus_message_skip(m, nullptr);
            sd_bus_message_exit_container(m);
        } else if (k == "xesam:artist" && sd_bus_message_enter_container(m, 'v', "as") >= 0) {
            if (sd_bus_message_enter_container(m, 'a', "s") >= 0) {
                const char* item = nullptr;
                while (sd_bus_message_read(m, "s", &item) > 0) {
                    if (item && *item) {
                        if (!info.artist.empty()) info.artist += ", ";
                        info.artist += item;
                    }
                }
                sd_bus_message_exit_container(m);
            }
            sd_bus_message_exit_container(m);
        } else {
            sd_bus_message_skip(m, "v");
        }
        sd_bus_message_exit_container(m);
    }
    sd_bus_message_exit_container(m);
}

bool apply_property(sd_bus_message* m, const std::string& k, MprisPlayerInfo& info) {
    if (k == "PlaybackStatus") {
        std::string s;
        if (read_var_str(m, s)) {
            info.status = (s == "Playing") ? MprisPlaybackStatus::Playing :
                          (s == "Paused")  ? MprisPlaybackStatus::Paused :
                                             MprisPlaybackStatus::Stopped;
            return true;
        }
    } else if (k == "Metadata") {
        if (sd_bus_message_enter_container(m, 'v', "a{sv}") >= 0) {
            parse_metadata_dict(m, info);
            sd_bus_message_exit_container(m);
            return true;
        }
    } else if (k == "Position") {
        if (read_var_i64(m, info.position_us)) {
            info.position_us = std::max<int64_t>(0, info.position_us);
            info.position_timestamp = std::chrono::steady_clock::now();
            return true;
        }
    } else if (k == "Volume") {
        if (sd_bus_message_enter_container(m, 'v', "d") >= 0) {
            double v = 1.0;
            if (sd_bus_message_read(m, "d", &v) > 0) info.volume = std::clamp(v, 0.0, 1.0);
            sd_bus_message_exit_container(m);
            return true;
        }
    } else if (k == "Shuffle") {
        if (read_var_bool(m, info.shuffle)) return true;
    } else if (k == "LoopStatus") {
        if (read_var_str(m, info.loop_status)) return true;
    } else if (k == "Identity") {
        if (read_var_str(m, info.identity)) return true;
    } else if (k == "DesktopEntry") {
        if (read_var_str(m, info.desktop_entry)) return true;
    } else if (k == "CanControl") {
        if (read_var_bool(m, info.can_control)) return true;
    } else if (k == "CanPlay") {
        if (read_var_bool(m, info.can_play)) return true;
    } else if (k == "CanPause") {
        if (read_var_bool(m, info.can_pause)) return true;
    } else if (k == "CanGoNext") {
        if (read_var_bool(m, info.can_go_next)) return true;
    } else if (k == "CanGoPrevious") {
        if (read_var_bool(m, info.can_go_previous)) return true;
    } else if (k == "CanSeek") {
        if (read_var_bool(m, info.can_seek)) return true;
    }
    sd_bus_message_skip(m, "v");
    return false;
}

bool read_properties_dict(sd_bus_message* m, MprisPlayerInfo& info, bool* status_or_track = nullptr) {
    if (sd_bus_message_enter_container(m, 'a', "{sv}") < 0) return false;
    bool changed = false;
    while (sd_bus_message_enter_container(m, 'e', "sv") > 0) {
        const char* key = nullptr;
        if (sd_bus_message_read(m, "s", &key) >= 0 && key) {
            std::string k(key);
            if (apply_property(m, k, info)) {
                changed = true;
                if (status_or_track && (k == "PlaybackStatus" || k == "Metadata")) {
                    *status_or_track = true;
                }
            }
        } else {
            sd_bus_message_skip(m, "v");
        }
        sd_bus_message_exit_container(m);
    }
    sd_bus_message_exit_container(m);
    return changed;
}

} // namespace

int64_t MprisPlayerInfo::estimated_position_us() const {
    if (status != MprisPlaybackStatus::Playing ||
        position_timestamp == std::chrono::steady_clock::time_point{}) {
        return position_us;
    }
    auto elapsed = std::chrono::duration_cast<std::chrono::microseconds>(
        std::chrono::steady_clock::now() - position_timestamp).count();
    int64_t pos = position_us + std::max<int64_t>(0, elapsed);
    return (length_us > 0 && pos > length_us) ? length_us : pos;
}

std::string MprisPlayerInfo::local_art_path() const {
    constexpr const char* prefix = "file://";
    if (art_url.rfind(prefix, 0) != 0) return "";
    std::string raw = art_url.substr(7);
    std::string out;
    out.reserve(raw.size());
    for (size_t i = 0; i < raw.size(); ++i) {
        if (raw[i] == '%' && i + 2 < raw.size() &&
            std::isxdigit(static_cast<unsigned char>(raw[i + 1])) &&
            std::isxdigit(static_cast<unsigned char>(raw[i + 2]))) {
            auto hex = [](char c) -> unsigned int {
                if (c >= '0' && c <= '9') return static_cast<unsigned int>(c - '0');
                if (c >= 'a' && c <= 'f') return static_cast<unsigned int>(c - 'a' + 10);
                return static_cast<unsigned int>(c - 'A' + 10);
            };
            out.push_back(static_cast<char>((hex(raw[i + 1]) << 4) | hex(raw[i + 2])));
            i += 2;
        } else {
            out.push_back(raw[i]);
        }
    }
    return out;
}

std::string MprisPlayerInfo::format_duration(int64_t us) {
    if (us <= 0) return "0:00";
    int64_t sec = us / 1000000;
    char buf[32];
    std::snprintf(buf, sizeof(buf), "%lld:%02lld",
                  static_cast<long long>(sec / 60), static_cast<long long>(sec % 60));
    return std::string(buf);
}

struct MprisManager::Impl {
    sd_bus* bus = nullptr;
    sd_bus_slot* name_owner_slot = nullptr;
    sd_bus_slot* props_changed_slot = nullptr;
    sd_bus_slot* seeked_slot = nullptr;
    std::unordered_map<std::string, std::string> owner_to_bus_name;
    MprisManager* owner = nullptr;

    void get_all_iface(const std::string& bus_name, const char* iface, MprisPlayerInfo& info);
    void query_position(const std::string& bus_name, MprisPlayerInfo& info);
    void add_or_refresh_player(const std::string& bus_name);
    void remove_player(const std::string& bus_name);

    static int on_name_owner_changed(sd_bus_message* m, void* userdata, sd_bus_error*);
    static int on_properties_changed(sd_bus_message* m, void* userdata, sd_bus_error*);
    static int on_seeked(sd_bus_message* m, void* userdata, sd_bus_error*);
};

MprisManager& MprisManager::get() {
    static MprisManager s_instance;
    return s_instance;
}

MprisManager::~MprisManager() { shutdown(); }

void MprisManager::init(AppEngine* engine) {
    if (m_initialized.exchange(true)) {
        if (engine && !m_engine) m_engine = engine;
        return;
    }
    m_engine = engine ? engine : AppEngine::instance();
    m_impl = std::make_unique<Impl>();
    m_impl->owner = this;

    m_wakeup_fd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    if (m_wakeup_fd < 0) {
        std::cerr << "[miqutoolkit::MprisManager] eventfd failed: " << std::strerror(errno) << "\n";
        m_initialized.store(false);
        return;
    }
    m_running.store(true);
    m_worker = std::thread(&MprisManager::worker_loop, this);
}

void MprisManager::shutdown() {
    if (!m_initialized.exchange(false)) return;
    m_running.store(false);
    wake_worker();
    if (m_worker.joinable()) m_worker.join();
    if (m_wakeup_fd >= 0) { close(m_wakeup_fd); m_wakeup_fd = -1; }
    m_impl.reset();
}

void MprisManager::wake_worker() {
    if (m_wakeup_fd >= 0) {
        uint64_t val = 1;
        ssize_t r = write(m_wakeup_fd, &val, sizeof(val));
        (void)r;
    }
}

void MprisManager::enqueue_command(Command cmd) {
    if (!m_running.load()) return;
    {
        std::lock_guard<std::mutex> lock(m_cmd_mutex);
        m_pending_cmds.push_back(std::move(cmd));
    }
    wake_worker();
}

std::vector<MprisPlayerInfo> MprisManager::get_players() const {
    std::lock_guard<std::mutex> lock(m_state_mutex);
    return m_players;
}

MprisPlayerInfo MprisManager::get_active_player() const {
    std::lock_guard<std::mutex> lock(m_state_mutex);
    return compute_active_player_locked();
}

std::string MprisManager::get_selected_bus_name() const {
    std::lock_guard<std::mutex> lock(m_state_mutex);
    return m_selected_bus_name;
}

void MprisManager::select_player(const std::string& bus_name) {
    {
        std::lock_guard<std::mutex> lock(m_state_mutex);
        m_selected_bus_name = bus_name;
    }
    notify_listeners();
}

void MprisManager::cycle_player() {
    {
        std::lock_guard<std::mutex> lock(m_state_mutex);
        if (m_players.size() <= 1) return;
        MprisPlayerInfo cur = compute_active_player_locked();
        size_t idx = 0;
        for (size_t i = 0; i < m_players.size(); ++i) {
            if (m_players[i].bus_name == cur.bus_name) {
                idx = (i + 1) % m_players.size();
                break;
            }
        }
        m_selected_bus_name = m_players[idx].bus_name;
    }
    notify_listeners();
}

std::string MprisManager::resolve_target_bus(const std::string& bus_name) const {
    if (!bus_name.empty()) return bus_name;
    std::lock_guard<std::mutex> lock(m_state_mutex);
    return compute_active_player_locked().bus_name;
}

MprisPlayerInfo MprisManager::compute_active_player_locked() const {
    if (m_players.empty()) return {};
    if (!m_selected_bus_name.empty()) {
        for (const auto& p : m_players) {
            if (p.bus_name == m_selected_bus_name) return p;
        }
    }
    const MprisPlayerInfo* best = nullptr;
    for (const auto& p : m_players) {
        auto score = [](MprisPlaybackStatus s) {
            return s == MprisPlaybackStatus::Playing ? 2 : (s == MprisPlaybackStatus::Paused ? 1 : 0);
        };
        if (!best || score(p.status) > score(best->status) ||
            (score(p.status) == score(best->status) && p.last_activity_seq > best->last_activity_seq)) {
            best = &p;
        }
    }
    return best ? *best : MprisPlayerInfo{};
}

void MprisManager::play_pause(const std::string& b)       { enqueue_command({Command::Type::PlayPause, b, 0}); }
void MprisManager::play(const std::string& b)             { enqueue_command({Command::Type::Play, b, 0}); }
void MprisManager::pause(const std::string& b)            { enqueue_command({Command::Type::Pause, b, 0}); }
void MprisManager::stop(const std::string& b)             { enqueue_command({Command::Type::Stop, b, 0}); }
void MprisManager::next(const std::string& b)             { enqueue_command({Command::Type::Next, b, 0}); }
void MprisManager::previous(const std::string& b)         { enqueue_command({Command::Type::Previous, b, 0}); }
void MprisManager::seek(int64_t us, const std::string& b) { enqueue_command({Command::Type::Seek, b, us}); }
void MprisManager::set_position(int64_t us, const std::string& b) { enqueue_command({Command::Type::SetPosition, b, us}); }
void MprisManager::raise(const std::string& b)            { enqueue_command({Command::Type::Raise, b, 0}); }
void MprisManager::refresh_position(const std::string& b) { enqueue_command({Command::Type::RefreshPosition, b, 0}); }

void MprisManager::add_listener(void* subscriber, ChangeListener cb) {
    if (!subscriber || !cb) return;
    {
        std::lock_guard<std::mutex> lock(m_listener_mutex);
        m_listeners[subscriber] = std::move(cb);
    }
    MprisPlayerInfo active;
    std::vector<MprisPlayerInfo> all;
    {
        std::lock_guard<std::mutex> lock(m_state_mutex);
        all = m_players;
        active = compute_active_player_locked();
    }
    if (auto* eng = m_engine ? m_engine : AppEngine::instance()) {
        eng->post([this, subscriber, active, all]() {
            ChangeListener target;
            {
                std::lock_guard<std::mutex> lock(m_listener_mutex);
                auto it = m_listeners.find(subscriber);
                if (it != m_listeners.end()) target = it->second;
            }
            if (target) target(active, all);
        });
    }
}

void MprisManager::remove_listener(void* subscriber) {
    std::lock_guard<std::mutex> lock(m_listener_mutex);
    m_listeners.erase(subscriber);
}

void MprisManager::notify_listeners() {
    MprisPlayerInfo active;
    std::vector<MprisPlayerInfo> all;
    {
        std::lock_guard<std::mutex> lock(m_state_mutex);
        all = m_players;
        active = compute_active_player_locked();
    }
    auto dispatch = [this, active, all]() {
        std::vector<ChangeListener> cbs;
        {
            std::lock_guard<std::mutex> lock(m_listener_mutex);
            for (const auto& [_, cb] : m_listeners) if (cb) cbs.push_back(cb);
        }
        for (const auto& cb : cbs) cb(active, all);
    };
    if (auto* eng = m_engine ? m_engine : AppEngine::instance()) eng->post(std::move(dispatch));
    else dispatch();
}

void MprisManager::Impl::get_all_iface(const std::string& bus_name, const char* iface, MprisPlayerInfo& info) {
    sd_bus_error err = SD_BUS_ERROR_NULL;
    sd_bus_message* reply = nullptr;
    if (sd_bus_call_method(bus, bus_name.c_str(), kMprisPath, kPropsIface, "GetAll", &err, &reply, "s", iface) >= 0 && reply) {
        read_properties_dict(reply, info);
    }
    sd_bus_error_free(&err);
    sd_bus_message_unref(reply);
}

void MprisManager::Impl::query_position(const std::string& bus_name, MprisPlayerInfo& info) {
    sd_bus_error err = SD_BUS_ERROR_NULL;
    int64_t pos = 0;
    if (sd_bus_get_property_trivial(bus, bus_name.c_str(), kMprisPath, kPlayerIface, "Position", &err, 'x', &pos) >= 0) {
        info.position_us = std::max<int64_t>(0, pos);
        info.position_timestamp = std::chrono::steady_clock::now();
    }
    sd_bus_error_free(&err);
}

void MprisManager::Impl::add_or_refresh_player(const std::string& bus_name) {
    sd_bus_error err = SD_BUS_ERROR_NULL;
    sd_bus_message* reply = nullptr;
    if (sd_bus_call_method(bus, "org.freedesktop.DBus", "/org/freedesktop/DBus",
                           "org.freedesktop.DBus", "GetNameOwner", &err, &reply, "s", bus_name.c_str()) >= 0 && reply) {
        const char* uniq = nullptr;
        if (sd_bus_message_read(reply, "s", &uniq) > 0 && uniq) owner_to_bus_name[uniq] = bus_name;
    }
    sd_bus_error_free(&err);
    sd_bus_message_unref(reply);

    MprisPlayerInfo info;
    info.bus_name = bus_name;
    get_all_iface(bus_name, kRootIface, info);
    get_all_iface(bus_name, kPlayerIface, info);
    if (info.identity.empty()) info.identity = bus_name.substr(std::strlen(kMprisPrefix));
    if (info.position_timestamp == std::chrono::steady_clock::time_point{}) query_position(bus_name, info);

    {
        std::lock_guard<std::mutex> lock(owner->m_state_mutex);
        info.last_activity_seq = ++owner->m_activity_seq;
        auto it = std::find_if(owner->m_players.begin(), owner->m_players.end(),
                               [&](const MprisPlayerInfo& p) { return p.bus_name == bus_name; });
        if (it != owner->m_players.end()) *it = std::move(info);
        else owner->m_players.push_back(std::move(info));
    }
    owner->notify_listeners();
}

void MprisManager::Impl::remove_player(const std::string& bus_name) {
    for (auto it = owner_to_bus_name.begin(); it != owner_to_bus_name.end();) {
        it = (it->second == bus_name) ? owner_to_bus_name.erase(it) : std::next(it);
    }
    bool removed = false;
    {
        std::lock_guard<std::mutex> lock(owner->m_state_mutex);
        auto it = std::remove_if(owner->m_players.begin(), owner->m_players.end(),
                                 [&](const MprisPlayerInfo& p) { return p.bus_name == bus_name; });
        if (it != owner->m_players.end()) {
            owner->m_players.erase(it, owner->m_players.end());
            removed = true;
        }
        if (owner->m_selected_bus_name == bus_name) owner->m_selected_bus_name.clear();
    }
    if (removed) owner->notify_listeners();
}

int MprisManager::Impl::on_name_owner_changed(sd_bus_message* m, void* userdata, sd_bus_error*) {
    auto* self = static_cast<Impl*>(userdata);
    const char *name = nullptr, *old_o = nullptr, *new_o = nullptr;
    if (!self || sd_bus_message_read(m, "sss", &name, &old_o, &new_o) < 0 || !name) return 0;
    std::string bus_name(name);
    if (!starts_with(bus_name, kMprisPrefix)) return 0;
    if (new_o && *new_o) {
        self->owner_to_bus_name[new_o] = bus_name;
        self->add_or_refresh_player(bus_name);
    } else {
        self->remove_player(bus_name);
    }
    return 0;
}

int MprisManager::Impl::on_properties_changed(sd_bus_message* m, void* userdata, sd_bus_error*) {
    auto* self = static_cast<Impl*>(userdata);
    const char* sender = self ? sd_bus_message_get_sender(m) : nullptr;
    if (!sender) return 0;

    std::string bus_name;
    if (auto it = self->owner_to_bus_name.find(sender); it != self->owner_to_bus_name.end()) bus_name = it->second;
    else if (starts_with(sender, kMprisPrefix)) bus_name = sender;
    else return 0;

    const char* iface = nullptr;
    if (sd_bus_message_read(m, "s", &iface) < 0 || !iface) return 0;
    if (std::strcmp(iface, kPlayerIface) != 0 && std::strcmp(iface, kRootIface) != 0) return 0;

    bool changed = false, status_or_track = false;
    {
        std::lock_guard<std::mutex> lock(self->owner->m_state_mutex);
        auto it = std::find_if(self->owner->m_players.begin(), self->owner->m_players.end(),
                               [&](const MprisPlayerInfo& p) { return p.bus_name == bus_name; });
        if (it == self->owner->m_players.end()) return 0;
        changed = read_properties_dict(m, *it, &status_or_track);
        if (changed) it->last_activity_seq = ++self->owner->m_activity_seq;
    }

    if (status_or_track) {
        MprisPlayerInfo tmp;
        self->query_position(bus_name, tmp);
        std::lock_guard<std::mutex> lock(self->owner->m_state_mutex);
        for (auto& p : self->owner->m_players) {
            if (p.bus_name == bus_name) {
                p.position_us = tmp.position_us;
                p.position_timestamp = tmp.position_timestamp;
                break;
            }
        }
    }
    if (changed) self->owner->notify_listeners();
    return 0;
}

int MprisManager::Impl::on_seeked(sd_bus_message* m, void* userdata, sd_bus_error*) {
    auto* self = static_cast<Impl*>(userdata);
    const char* sender = self ? sd_bus_message_get_sender(m) : nullptr;
    if (!sender) return 0;
    auto map_it = self->owner_to_bus_name.find(sender);
    if (map_it == self->owner_to_bus_name.end()) return 0;
    int64_t pos = 0;
    if (sd_bus_message_read(m, "x", &pos) < 0) return 0;

    {
        std::lock_guard<std::mutex> lock(self->owner->m_state_mutex);
        for (auto& p : self->owner->m_players) {
            if (p.bus_name == map_it->second) {
                p.position_us = std::max<int64_t>(0, pos);
                p.position_timestamp = std::chrono::steady_clock::now();
                break;
            }
        }
    }
    self->owner->notify_listeners();
    return 0;
}

void MprisManager::worker_loop() {
    if (sd_bus_open_user(&m_impl->bus) < 0 || !m_impl->bus) {
        std::cerr << "[miqutoolkit::MprisManager] Failed to connect to session D-Bus\n";
        m_running.store(false);
        return;
    }

    sd_bus_match_signal(m_impl->bus, &m_impl->name_owner_slot, "org.freedesktop.DBus",
                        "/org/freedesktop/DBus", "org.freedesktop.DBus", "NameOwnerChanged",
                        Impl::on_name_owner_changed, m_impl.get());
    sd_bus_match_signal(m_impl->bus, &m_impl->props_changed_slot, nullptr,
                        kMprisPath, kPropsIface, "PropertiesChanged",
                        Impl::on_properties_changed, m_impl.get());
    sd_bus_match_signal(m_impl->bus, &m_impl->seeked_slot, nullptr,
                        kMprisPath, kPlayerIface, "Seeked",
                        Impl::on_seeked, m_impl.get());

    {
        sd_bus_error err = SD_BUS_ERROR_NULL;
        sd_bus_message* reply = nullptr;
        if (sd_bus_call_method(m_impl->bus, "org.freedesktop.DBus", "/org/freedesktop/DBus",
                               "org.freedesktop.DBus", "ListNames", &err, &reply, "") >= 0 &&
            reply && sd_bus_message_enter_container(reply, 'a', "s") >= 0) {
            std::vector<std::string> found;
            const char* name = nullptr;
            while (sd_bus_message_read(reply, "s", &name) > 0) {
                if (name && starts_with(name, kMprisPrefix)) found.emplace_back(name);
            }
            sd_bus_message_exit_container(reply);
            for (const auto& b : found) m_impl->add_or_refresh_player(b);
        }
        sd_bus_error_free(&err);
        sd_bus_message_unref(reply);
    }

    while (m_running.load()) {
        while (sd_bus_process(m_impl->bus, nullptr) > 0) {}

        std::vector<Command> cmds;
        {
            std::lock_guard<std::mutex> lock(m_cmd_mutex);
            cmds.swap(m_pending_cmds);
        }
        for (const auto& cmd : cmds) {
            std::string target = resolve_target_bus(cmd.bus_name);
            if (target.empty()) continue;
            sd_bus_error err = SD_BUS_ERROR_NULL;
            const char* method = nullptr;
            switch (cmd.type) {
                case Command::Type::PlayPause: method = "PlayPause"; break;
                case Command::Type::Play:      method = "Play"; break;
                case Command::Type::Pause:     method = "Pause"; break;
                case Command::Type::Stop:      method = "Stop"; break;
                case Command::Type::Next:      method = "Next"; break;
                case Command::Type::Previous:  method = "Previous"; break;
                default: break;
            }
            if (method) {
                sd_bus_call_method(m_impl->bus, target.c_str(), kMprisPath, kPlayerIface, method, &err, nullptr, "");
            } else if (cmd.type == Command::Type::Seek) {
                sd_bus_call_method(m_impl->bus, target.c_str(), kMprisPath, kPlayerIface, "Seek", &err, nullptr, "x", cmd.value);
            } else if (cmd.type == Command::Type::SetPosition) {
                std::string tid;
                {
                    std::lock_guard<std::mutex> lock(m_state_mutex);
                    for (const auto& p : m_players) if (p.bus_name == target) { tid = p.track_id; break; }
                }
                if (!tid.empty()) {
                    sd_bus_call_method(m_impl->bus, target.c_str(), kMprisPath, kPlayerIface,
                                       "SetPosition", &err, nullptr, "ox", tid.c_str(), cmd.value);
                }
            } else if (cmd.type == Command::Type::Raise) {
                sd_bus_call_method(m_impl->bus, target.c_str(), kMprisPath, kRootIface, "Raise", &err, nullptr, "");
            } else if (cmd.type == Command::Type::RefreshPosition) {
                MprisPlayerInfo tmp;
                m_impl->query_position(target, tmp);
                bool updated = false;
                {
                    std::lock_guard<std::mutex> lock(m_state_mutex);
                    for (auto& p : m_players) {
                        if (p.bus_name == target) {
                            p.position_us = tmp.position_us;
                            p.position_timestamp = tmp.position_timestamp;
                            updated = true;
                            break;
                        }
                    }
                }
                if (updated) notify_listeners();
            }
            sd_bus_error_free(&err);
        }

        if (!m_running.load()) break;

        uint64_t timeout_usec = 0;
        sd_bus_get_timeout(m_impl->bus, &timeout_usec);
        int timeout_ms = (timeout_usec == UINT64_MAX) ? -1 : static_cast<int>(std::min<uint64_t>(timeout_usec / 1000, 5000));

        struct pollfd fds[2] = {
            {sd_bus_get_fd(m_impl->bus), static_cast<short>(sd_bus_get_events(m_impl->bus)), 0},
            {m_wakeup_fd, POLLIN, 0}
        };
        if (poll(fds, 2, timeout_ms) < 0 && errno != EINTR) break;
        if (fds[1].revents & POLLIN) {
            uint64_t d = 0;
            ssize_t r = read(m_wakeup_fd, &d, sizeof(d));
            (void)r;
        }
    }

    m_impl->name_owner_slot = sd_bus_slot_unref(m_impl->name_owner_slot);
    m_impl->props_changed_slot = sd_bus_slot_unref(m_impl->props_changed_slot);
    m_impl->seeked_slot = sd_bus_slot_unref(m_impl->seeked_slot);
    m_impl->bus = sd_bus_flush_close_unref(m_impl->bus);
}

} // namespace miqu
