#pragma once

#include <atomic>
#include <chrono>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

namespace miqu {

class AppEngine;

enum class MprisPlaybackStatus { Stopped, Paused, Playing };

struct MprisPlayerInfo {
    std::string bus_name;
    std::string identity;
    std::string desktop_entry;
    MprisPlaybackStatus status = MprisPlaybackStatus::Stopped;

    std::string track_id;
    std::string title;
    std::string artist;
    std::string album;
    std::string art_url;
    int64_t length_us = 0;
    int64_t position_us = 0;
    std::chrono::steady_clock::time_point position_timestamp{};

    double volume = 1.0;
    bool shuffle = false;
    std::string loop_status;

    bool can_control = false;
    bool can_play = false;
    bool can_pause = false;
    bool can_go_next = false;
    bool can_go_previous = false;
    bool can_seek = false;

    uint64_t last_activity_seq = 0;

    bool is_valid() const { return !bus_name.empty(); }
    int64_t estimated_position_us() const;
    std::string local_art_path() const;
    static std::string format_duration(int64_t us);
};

class MprisManager {
public:
    static MprisManager& get();

    void init(AppEngine* engine = nullptr);
    void shutdown();
    bool is_available() const { return m_running.load(); }

    std::vector<MprisPlayerInfo> get_players() const;
    MprisPlayerInfo get_active_player() const;
    std::string get_selected_bus_name() const;

    void select_player(const std::string& bus_name);
    void cycle_player();

    void play_pause(const std::string& bus_name = "");
    void play(const std::string& bus_name = "");
    void pause(const std::string& bus_name = "");
    void stop(const std::string& bus_name = "");
    void next(const std::string& bus_name = "");
    void previous(const std::string& bus_name = "");
    void seek(int64_t offset_us, const std::string& bus_name = "");
    void set_position(int64_t position_us, const std::string& bus_name = "");
    void raise(const std::string& bus_name = "");
    void refresh_position(const std::string& bus_name = "");

    using ChangeListener = std::function<void(const MprisPlayerInfo& active,
                                              const std::vector<MprisPlayerInfo>& all)>;
    void add_listener(void* subscriber, ChangeListener cb);
    void remove_listener(void* subscriber);

private:
    MprisManager() = default;
    ~MprisManager();
    MprisManager(const MprisManager&) = delete;
    MprisManager& operator=(const MprisManager&) = delete;

    struct Impl;
    std::unique_ptr<Impl> m_impl;

    struct Command {
        enum class Type { PlayPause, Play, Pause, Stop, Next, Previous, Seek, SetPosition, Raise, RefreshPosition };
        Type type;
        std::string bus_name;
        int64_t value = 0;
    };

    void worker_loop();
    void wake_worker();
    void enqueue_command(Command cmd);
    std::string resolve_target_bus(const std::string& bus_name) const;
    MprisPlayerInfo compute_active_player_locked() const;
    void notify_listeners();

    AppEngine* m_engine = nullptr;
    std::atomic<bool> m_running{false};
    std::atomic<bool> m_initialized{false};
    int m_wakeup_fd = -1;
    std::thread m_worker;

    mutable std::mutex m_state_mutex;
    std::vector<MprisPlayerInfo> m_players;
    std::string m_selected_bus_name;
    uint64_t m_activity_seq = 0;

    std::mutex m_cmd_mutex;
    std::vector<Command> m_pending_cmds;

    std::mutex m_listener_mutex;
    std::unordered_map<void*, ChangeListener> m_listeners;
};

} // namespace miqu
