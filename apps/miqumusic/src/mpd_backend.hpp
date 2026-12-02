#pragma once

#include <mpd/client.h>
#include <ctime>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace miqu {

struct MpdTrack {
    unsigned id = 0;
    unsigned pos = 0;
    std::string uri;
    std::string title;
    std::string artist;
    std::string album;
    unsigned duration_sec = 0;
};

struct MpdStatus {
    bool connected = false;
    mpd_state state = MPD_STATE_UNKNOWN;
    int volume = -1;
    bool repeat = false;
    bool random = false;
    bool single = false;
    bool consume = false;
    int song_pos = -1;
    unsigned song_id = 0;
    unsigned elapsed_sec = 0;
    unsigned total_sec = 0;
    unsigned queue_version = 0;
    unsigned queue_length = 0;
    MpdTrack current_track;
};

struct MpdPlaylistInfo {
    std::string name;
    time_t last_modified = 0;
};

struct MpdBrowseEntry {
    enum class Type { Directory, Song, Playlist };
    Type type = Type::Song;
    std::string name;
    std::string uri;
    MpdTrack track;
};

class MpdBackend {
public:
    MpdBackend() = default;
    ~MpdBackend();

    MpdBackend(const MpdBackend&) = delete;
    MpdBackend& operator=(const MpdBackend&) = delete;

    bool ensure_connected();
    void disconnect();

    MpdStatus fetch_status();
    std::vector<MpdTrack> fetch_queue();
    std::vector<MpdPlaylistInfo> fetch_playlists();
    std::vector<MpdTrack> fetch_playlist_tracks(const std::string& name);
    std::vector<std::string> fetch_albums();
    std::vector<MpdTrack> fetch_album_tracks(const std::string& album);
    std::vector<MpdTrack> fetch_all_songs();
    std::vector<MpdBrowseEntry> fetch_directory(const std::string& uri);

    bool play_pos(unsigned pos);
    bool toggle_pause();
    bool stop();
    bool next();
    bool previous();
    bool seek_pos(unsigned pos, unsigned seconds);
    bool set_volume(int vol);

    bool set_repeat(bool enabled);
    bool set_random(bool enabled);
    bool set_single(bool enabled);
    bool set_consume(bool enabled);

    bool remove_queue_ids(const std::vector<unsigned>& ids);
    bool clear_queue();

    bool add_uri(const std::string& uri, bool play_now = false);
    bool add_uris(const std::vector<std::string>& uris, bool replace_queue = false);

    bool load_playlist(const std::string& name, bool replace_queue = false);
    bool delete_playlist(const std::string& name);

    bool update_database();

    std::string fetch_album_art_path(const std::string& track_uri, const std::string& album_hint = "");
    std::string fetch_album_art_for_album(const std::string& album);

    static std::string format_duration(unsigned seconds);

private:
    bool ensure_connected_locked();
    void disconnect_locked();
    bool check_error_and_recover_locked();
    static MpdTrack song_to_track(const struct mpd_song* song);

    std::mutex m_mutex;
    struct mpd_connection* m_conn = nullptr;
    std::unordered_map<std::string, std::string> m_art_cache;
    std::unordered_map<std::string, std::string> m_album_art_cache;
};

} // namespace miqu
