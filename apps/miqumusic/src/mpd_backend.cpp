#include "mpd_backend.hpp"

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <sstream>

namespace miqu {

namespace {

std::string basename_from_uri(const std::string& uri) {
    auto slash = uri.find_last_of('/');
    std::string base = (slash == std::string::npos) ? uri : uri.substr(slash + 1);
    auto dot = base.find_last_of('.');
    if (dot != std::string::npos && dot > 0) {
        return base.substr(0, dot);
    }
    return base.empty() ? uri : base;
}

std::string get_art_cache_dir() {
    const char* home = std::getenv("HOME");
    if (!home || !*home) return "/tmp/miqumusic-art";
    return std::string(home) + "/.cache/miqumusic/art";
}

std::string hash_key(const std::string& key) {
    uint64_t h1 = 14695981039346656037ULL;
    for (unsigned char c : key) {
        h1 ^= c;
        h1 *= 1099511628211ULL;
    }
    std::ostringstream oss;
    oss << std::hex << std::setw(16) << std::setfill('0') << h1;
    return oss.str();
}

const char* detect_image_ext(const std::vector<uint8_t>& data) {
    if (data.size() >= 8 && data[0] == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47) {
        return ".png";
    }
    if (data.size() >= 3 && data[0] == 0xFF && data[1] == 0xD8 && data[2] == 0xFF) {
        return ".jpg";
    }
    if (data.size() >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F' &&
        data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
        return ".webp";
    }
    return ".jpg";
}

std::string find_local_folder_cover(const std::string& track_uri) {
    const char* home = std::getenv("HOME");
    if (!home || !*home || track_uri.empty()) return "";
    namespace fs = std::filesystem;
    fs::path rel(track_uri);
    if (rel.is_absolute()) return "";
    for (const auto& comp : rel) {
        if (comp == "..") return "";
    }
    fs::path music_root = fs::path(home) / "Music";
    fs::path dir = (music_root / rel.parent_path()).lexically_normal();
    std::error_code ec;
    if (!fs::exists(dir, ec) || !fs::is_directory(dir, ec)) return "";
    static const char* kCandidates[] = {
        "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
        "Cover.jpg", "Cover.png",
        "folder.jpg", "folder.jpeg", "folder.png",
        "front.jpg", "front.png", "album.jpg", "album.png"
    };
    for (const char* name : kCandidates) {
        fs::path p = dir / name;
        if (fs::is_regular_file(p, ec)) {
            return p.string();
        }
    }
    return "";
}

std::vector<uint8_t> read_mpd_art_chunks(struct mpd_connection* conn, const char* uri, bool readpicture) {
    std::vector<uint8_t> out;
    if (!conn || !uri || !*uri) return out;
    uint8_t buf[16384];
    unsigned offset = 0;
    while (offset < 16U * 1024U * 1024U) {
        int r = readpicture
            ? mpd_run_readpicture(conn, uri, offset, buf, sizeof(buf))
            : mpd_run_albumart(conn, uri, offset, buf, sizeof(buf));
        if (r < 0) {
            if (mpd_connection_get_error(conn) == MPD_ERROR_SERVER) {
                mpd_connection_clear_error(conn);
            }
            out.clear();
            break;
        }
        if (r == 0) break;
        out.insert(out.end(), buf, buf + r);
        offset += static_cast<unsigned>(r);
    }
    return out;
}

} // namespace

MpdBackend::~MpdBackend() {
    disconnect();
}

bool MpdBackend::ensure_connected() {
    std::lock_guard<std::mutex> lock(m_mutex);
    return ensure_connected_locked();
}

void MpdBackend::disconnect() {
    std::lock_guard<std::mutex> lock(m_mutex);
    disconnect_locked();
}

bool MpdBackend::ensure_connected_locked() {
    if (m_conn) {
        if (mpd_connection_get_error(m_conn) == MPD_ERROR_SUCCESS) {
            return true;
        }
        disconnect_locked();
    }
    m_conn = mpd_connection_new(nullptr, 0, 500);
    if (!m_conn) return false;
    if (mpd_connection_get_error(m_conn) != MPD_ERROR_SUCCESS) {
        disconnect_locked();
        return false;
    }
    return true;
}

void MpdBackend::disconnect_locked() {
    if (m_conn) {
        mpd_connection_free(m_conn);
        m_conn = nullptr;
    }
}

bool MpdBackend::check_error_and_recover_locked() {
    if (!m_conn) return false;
    mpd_error err = mpd_connection_get_error(m_conn);
    if (err == MPD_ERROR_SUCCESS) return true;
    if (err == MPD_ERROR_SERVER && mpd_connection_clear_error(m_conn)) {
        return false;
    }
    disconnect_locked();
    return false;
}

MpdTrack MpdBackend::song_to_track(const struct mpd_song* song) {
    MpdTrack t;
    if (!song) return t;
    t.id = mpd_song_get_id(song);
    t.pos = mpd_song_get_pos(song);
    const char* uri = mpd_song_get_uri(song);
    t.uri = uri ? uri : "";
    const char* title = mpd_song_get_tag(song, MPD_TAG_TITLE, 0);
    t.title = (title && *title) ? title : basename_from_uri(t.uri);
    const char* artist = mpd_song_get_tag(song, MPD_TAG_ARTIST, 0);
    t.artist = (artist && *artist) ? artist : "Unknown Artist";
    const char* album = mpd_song_get_tag(song, MPD_TAG_ALBUM, 0);
    t.album = (album && *album) ? album : "Unknown Album";
    t.duration_sec = mpd_song_get_duration(song);
    return t;
}

std::string MpdBackend::format_duration(unsigned seconds) {
    unsigned mins = seconds / 60;
    unsigned secs = seconds % 60;
    char buf[32];
    std::snprintf(buf, sizeof(buf), "%u:%02u", mins, secs);
    return std::string(buf);
}

MpdStatus MpdBackend::fetch_status() {
    std::lock_guard<std::mutex> lock(m_mutex);
    MpdStatus out;
    if (!ensure_connected_locked()) return out;

    struct mpd_status* st = mpd_run_status(m_conn);
    if (!st) {
        check_error_and_recover_locked();
        return out;
    }

    out.connected = true;
    out.state = mpd_status_get_state(st);
    out.volume = mpd_status_get_volume(st);
    out.repeat = mpd_status_get_repeat(st);
    out.random = mpd_status_get_random(st);
    out.single = mpd_status_get_single(st);
    out.consume = mpd_status_get_consume(st);
    out.song_pos = mpd_status_get_song_pos(st);
    out.song_id = mpd_status_get_song_id(st);
    out.elapsed_sec = mpd_status_get_elapsed_time(st);
    out.total_sec = mpd_status_get_total_time(st);
    out.queue_version = mpd_status_get_queue_version(st);
    out.queue_length = mpd_status_get_queue_length(st);
    mpd_status_free(st);

    if (out.state == MPD_STATE_PLAY || out.state == MPD_STATE_PAUSE) {
        struct mpd_song* cur = mpd_run_current_song(m_conn);
        if (cur) {
            out.current_track = song_to_track(cur);
            if (out.total_sec == 0) {
                out.total_sec = out.current_track.duration_sec;
            }
            mpd_song_free(cur);
        } else {
            check_error_and_recover_locked();
        }
    }
    return out;
}

std::vector<MpdTrack> MpdBackend::fetch_queue() {
    std::lock_guard<std::mutex> lock(m_mutex);
    std::vector<MpdTrack> tracks;
    if (!ensure_connected_locked()) return tracks;

    if (!mpd_send_list_queue_meta(m_conn)) {
        check_error_and_recover_locked();
        return tracks;
    }

    while (struct mpd_song* song = mpd_recv_song(m_conn)) {
        tracks.push_back(song_to_track(song));
        mpd_song_free(song);
    }
    mpd_response_finish(m_conn);
    check_error_and_recover_locked();
    return tracks;
}

std::vector<MpdPlaylistInfo> MpdBackend::fetch_playlists() {
    std::lock_guard<std::mutex> lock(m_mutex);
    std::vector<MpdPlaylistInfo> out;
    if (!ensure_connected_locked()) return out;

    if (!mpd_send_list_playlists(m_conn)) {
        check_error_and_recover_locked();
        return out;
    }

    while (struct mpd_playlist* pl = mpd_recv_playlist(m_conn)) {
        MpdPlaylistInfo info;
        const char* path = mpd_playlist_get_path(pl);
        info.name = path ? path : "";
        info.last_modified = mpd_playlist_get_last_modified(pl);
        if (!info.name.empty()) {
            out.push_back(std::move(info));
        }
        mpd_playlist_free(pl);
    }
    mpd_response_finish(m_conn);
    check_error_and_recover_locked();
    return out;
}

std::vector<MpdTrack> MpdBackend::fetch_playlist_tracks(const std::string& name) {
    std::lock_guard<std::mutex> lock(m_mutex);
    std::vector<MpdTrack> tracks;
    if (name.empty() || !ensure_connected_locked()) return tracks;

    if (!mpd_send_list_playlist_meta(m_conn, name.c_str())) {
        check_error_and_recover_locked();
        return tracks;
    }

    while (struct mpd_song* song = mpd_recv_song(m_conn)) {
        tracks.push_back(song_to_track(song));
        mpd_song_free(song);
    }
    mpd_response_finish(m_conn);
    check_error_and_recover_locked();
    return tracks;
}

std::vector<std::string> MpdBackend::fetch_albums() {
    std::lock_guard<std::mutex> lock(m_mutex);
    std::vector<std::string> albums;
    if (!ensure_connected_locked()) return albums;

    if (!mpd_search_db_tags(m_conn, MPD_TAG_ALBUM) || !mpd_search_commit(m_conn)) {
        mpd_search_cancel(m_conn);
        check_error_and_recover_locked();
        return albums;
    }

    while (struct mpd_pair* pair = mpd_recv_pair_tag(m_conn, MPD_TAG_ALBUM)) {
        if (pair->value && *pair->value) {
            albums.emplace_back(pair->value);
        }
        mpd_return_pair(m_conn, pair);
    }
    mpd_response_finish(m_conn);
    check_error_and_recover_locked();
    std::sort(albums.begin(), albums.end());
    return albums;
}

std::vector<MpdTrack> MpdBackend::fetch_album_tracks(const std::string& album) {
    std::lock_guard<std::mutex> lock(m_mutex);
    std::vector<MpdTrack> tracks;
    if (!ensure_connected_locked()) return tracks;

    if (!mpd_search_db_songs(m_conn, true) ||
        !mpd_search_add_tag_constraint(m_conn, MPD_OPERATOR_DEFAULT, MPD_TAG_ALBUM, album.c_str()) ||
        !mpd_search_commit(m_conn)) {
        mpd_search_cancel(m_conn);
        check_error_and_recover_locked();
        return tracks;
    }

    while (struct mpd_song* song = mpd_recv_song(m_conn)) {
        tracks.push_back(song_to_track(song));
        mpd_song_free(song);
    }
    mpd_response_finish(m_conn);
    check_error_and_recover_locked();
    return tracks;
}

std::vector<MpdTrack> MpdBackend::fetch_all_songs() {
    std::lock_guard<std::mutex> lock(m_mutex);
    std::vector<MpdTrack> tracks;
    if (!ensure_connected_locked()) return tracks;

    if (!mpd_send_list_all_meta(m_conn, nullptr)) {
        check_error_and_recover_locked();
        return tracks;
    }

    while (struct mpd_entity* ent = mpd_recv_entity(m_conn)) {
        if (mpd_entity_get_type(ent) == MPD_ENTITY_TYPE_SONG) {
            tracks.push_back(song_to_track(mpd_entity_get_song(ent)));
        }
        mpd_entity_free(ent);
    }
    mpd_response_finish(m_conn);
    check_error_and_recover_locked();
    return tracks;
}

std::vector<MpdBrowseEntry> MpdBackend::fetch_directory(const std::string& uri) {
    std::lock_guard<std::mutex> lock(m_mutex);
    std::vector<MpdBrowseEntry> entries;
    if (!ensure_connected_locked()) return entries;

    if (!mpd_send_list_meta(m_conn, uri.c_str())) {
        check_error_and_recover_locked();
        return entries;
    }

    while (struct mpd_entity* ent = mpd_recv_entity(m_conn)) {
        MpdBrowseEntry e;
        switch (mpd_entity_get_type(ent)) {
            case MPD_ENTITY_TYPE_DIRECTORY: {
                const struct mpd_directory* dir = mpd_entity_get_directory(ent);
                const char* path = mpd_directory_get_path(dir);
                e.type = MpdBrowseEntry::Type::Directory;
                e.uri = path ? path : "";
                auto slash = e.uri.find_last_of('/');
                e.name = (slash == std::string::npos) ? e.uri : e.uri.substr(slash + 1);
                entries.push_back(std::move(e));
                break;
            }
            case MPD_ENTITY_TYPE_SONG: {
                e.type = MpdBrowseEntry::Type::Song;
                e.track = song_to_track(mpd_entity_get_song(ent));
                e.uri = e.track.uri;
                e.name = e.track.title;
                entries.push_back(std::move(e));
                break;
            }
            case MPD_ENTITY_TYPE_PLAYLIST: {
                const struct mpd_playlist* pl = mpd_entity_get_playlist(ent);
                const char* path = mpd_playlist_get_path(pl);
                e.type = MpdBrowseEntry::Type::Playlist;
                e.uri = path ? path : "";
                auto slash = e.uri.find_last_of('/');
                e.name = (slash == std::string::npos) ? e.uri : e.uri.substr(slash + 1);
                entries.push_back(std::move(e));
                break;
            }
            default:
                break;
        }
        mpd_entity_free(ent);
    }
    mpd_response_finish(m_conn);
    check_error_and_recover_locked();
    return entries;
}

bool MpdBackend::play_pos(unsigned pos) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_play_pos(m_conn, pos);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::toggle_pause() {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    struct mpd_status* st = mpd_run_status(m_conn);
    if (!st) {
        check_error_and_recover_locked();
        return false;
    }
    mpd_state state = mpd_status_get_state(st);
    mpd_status_free(st);

    bool ok = false;
    if (state == MPD_STATE_STOP || state == MPD_STATE_UNKNOWN) {
        ok = mpd_run_play(m_conn);
    } else {
        ok = mpd_run_toggle_pause(m_conn);
    }
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::stop() {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_stop(m_conn);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::next() {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_next(m_conn);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::previous() {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_previous(m_conn);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::seek_pos(unsigned pos, unsigned seconds) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_seek_pos(m_conn, pos, seconds);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::set_volume(int vol) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_set_volume(m_conn, static_cast<unsigned>(std::clamp(vol, 0, 100)));
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::set_repeat(bool enabled) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_repeat(m_conn, enabled);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::set_random(bool enabled) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_random(m_conn, enabled);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::set_single(bool enabled) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_single(m_conn, enabled);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::set_consume(bool enabled) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_consume(m_conn, enabled);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::remove_queue_ids(const std::vector<unsigned>& ids) {
    if (ids.empty()) return true;
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;

    if (!mpd_command_list_begin(m_conn, true)) {
        check_error_and_recover_locked();
        return false;
    }
    for (unsigned id : ids) {
        mpd_send_delete_id(m_conn, id);
    }
    bool ok = mpd_command_list_end(m_conn) && mpd_response_finish(m_conn);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::clear_queue() {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_clear(m_conn);
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::add_uri(const std::string& uri, bool play_now) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    if (play_now) {
        int id = mpd_run_add_id(m_conn, uri.c_str());
        if (id < 0) {
            check_error_and_recover_locked();
            return false;
        }
        bool ok = mpd_run_play_id(m_conn, static_cast<unsigned>(id));
        if (!ok) check_error_and_recover_locked();
        return ok;
    }
    bool ok = mpd_run_add(m_conn, uri.c_str());
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::add_uris(const std::vector<std::string>& uris, bool replace_queue) {
    if (uris.empty()) return false;
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;

    if (replace_queue) {
        if (!mpd_run_clear(m_conn)) {
            check_error_and_recover_locked();
            return false;
        }
    }
    if (!mpd_command_list_begin(m_conn, true)) {
        check_error_and_recover_locked();
        return false;
    }
    for (const auto& uri : uris) {
        mpd_send_add(m_conn, uri.c_str());
    }
    bool ok = mpd_command_list_end(m_conn) && mpd_response_finish(m_conn);
    if (!ok) {
        check_error_and_recover_locked();
        return false;
    }
    if (replace_queue) {
        ok = mpd_run_play_pos(m_conn, 0);
        if (!ok) check_error_and_recover_locked();
    }
    return ok;
}

bool MpdBackend::load_playlist(const std::string& name, bool replace_queue) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    if (replace_queue && !mpd_run_clear(m_conn)) {
        check_error_and_recover_locked();
        return false;
    }
    bool ok = mpd_run_load(m_conn, name.c_str());
    if (!ok) {
        check_error_and_recover_locked();
        return false;
    }
    if (replace_queue) {
        ok = mpd_run_play_pos(m_conn, 0);
        if (!ok) check_error_and_recover_locked();
    }
    return ok;
}

bool MpdBackend::delete_playlist(const std::string& name) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    bool ok = mpd_run_rm(m_conn, name.c_str());
    if (!ok) check_error_and_recover_locked();
    return ok;
}

bool MpdBackend::update_database() {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (!ensure_connected_locked()) return false;
    unsigned job = mpd_run_update(m_conn, nullptr);
    if (job == 0) {
        check_error_and_recover_locked();
        return false;
    }
    return true;
}

std::string MpdBackend::fetch_album_art_path(const std::string& track_uri, const std::string& album_hint) {
    if (track_uri.empty()) return "";
    namespace fs = std::filesystem;

    std::string dir_part;
    if (auto slash = track_uri.find_last_of('/'); slash != std::string::npos) {
        dir_part = track_uri.substr(0, slash);
    }
    const std::string cache_key = !album_hint.empty()
        ? ("album:" + album_hint + "|dir:" + dir_part)
        : ("uri:" + track_uri);

    {
        std::lock_guard<std::mutex> lock(m_mutex);
        auto it = m_art_cache.find(cache_key);
        if (it != m_art_cache.end()) {
            if (it->second.empty() || fs::exists(it->second)) {
                return it->second;
            }
        }
    }

    const std::string cache_dir = get_art_cache_dir();
    const std::string hashed = hash_key(cache_key);
    std::error_code ec;
    for (const char* ext : {".jpg", ".png", ".webp"}) {
        fs::path p = fs::path(cache_dir) / (hashed + ext);
        if (fs::is_regular_file(p, ec) && fs::file_size(p, ec) > 0) {
            std::lock_guard<std::mutex> lock(m_mutex);
            m_art_cache[cache_key] = p.string();
            return p.string();
        }
    }

    std::vector<uint8_t> bytes;
    {
        std::lock_guard<std::mutex> lock(m_mutex);
        if (ensure_connected_locked()) {
            bytes = read_mpd_art_chunks(m_conn, track_uri.c_str(), true);
            if (bytes.empty()) {
                bytes = read_mpd_art_chunks(m_conn, track_uri.c_str(), false);
            }
            if (mpd_connection_get_error(m_conn) != MPD_ERROR_SUCCESS) {
                check_error_and_recover_locked();
            }
        }
    }

    std::string resolved;
    if (!bytes.empty()) {
        fs::create_directories(cache_dir, ec);
        const char* ext = detect_image_ext(bytes);
        fs::path final_path = fs::path(cache_dir) / (hashed + ext);
        fs::path tmp_path = fs::path(cache_dir) / (hashed + ext + ".tmp");
        std::ofstream ofs(tmp_path, std::ios::binary | std::ios::trunc);
        if (ofs.is_open()) {
            ofs.write(reinterpret_cast<const char*>(bytes.data()),
                      static_cast<std::streamsize>(bytes.size()));
            ofs.close();
            fs::rename(tmp_path, final_path, ec);
            if (!ec) {
                resolved = final_path.string();
            }
        }
    }

    if (resolved.empty()) {
        resolved = find_local_folder_cover(track_uri);
    }

    std::lock_guard<std::mutex> lock(m_mutex);
    m_art_cache[cache_key] = resolved;
    return resolved;
}

std::string MpdBackend::fetch_album_art_for_album(const std::string& album) {
    if (album.empty()) return "";
    {
        std::lock_guard<std::mutex> lock(m_mutex);
        auto it = m_album_art_cache.find(album);
        if (it != m_album_art_cache.end()) {
            return it->second;
        }
    }
    auto tracks = fetch_album_tracks(album);
    std::string art;
    if (!tracks.empty()) {
        art = fetch_album_art_path(tracks.front().uri, album);
    }
    std::lock_guard<std::mutex> lock(m_mutex);
    m_album_art_cache[album] = art;
    return art;
}

} // namespace miqu
