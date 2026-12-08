#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace miquclip {

struct ClipConfig {
    int max_items = 100;
    size_t max_entry_bytes = 10 * 1024 * 1024;
    bool persist = true;
    bool sync_primary = false;
    int picker_width = 580;
    int picker_height = 520;

    static ClipConfig load();
};

struct ClipEntry {
    uint64_t id = 0;
    int64_t timestamp = 0;
    bool pinned = false;
    uint64_t hash = 0;
    std::string mime;
    size_t byte_size = 0;
    std::string preview;
    std::string blob_path;

    bool is_image() const {
        return mime.rfind("image/", 0) == 0;
    }
};

class ClipStore {
public:
    explicit ClipStore(const ClipConfig& cfg);

    void reload();
    uint64_t add_entry(const std::string& mime, const std::vector<uint8_t>& data);
    bool toggle_pin(uint64_t id);
    bool remove_entry(uint64_t id);
    void clear_unpinned();

    const std::vector<ClipEntry>& entries() const { return m_entries; }
    const ClipEntry* find_entry(uint64_t id) const;
    bool load_payload(uint64_t id, std::string& out_mime, std::vector<uint8_t>& out_data) const;

    static std::string socket_path();
    static std::string picker_pid_path();
    static bool send_daemon_command(const std::string& cmd, std::string* out_reply = nullptr);

private:
    void ensure_dirs();
    void save_index();
    std::string make_blob_path(uint64_t id, const std::string& mime) const;
    static uint64_t fnv1a_64(const uint8_t* data, size_t len);
    static std::string make_preview(const std::string& mime, const std::vector<uint8_t>& data);
    static std::string escape_field(const std::string& s);
    static std::string unescape_field(const std::string& s);

    ClipConfig m_cfg;
    std::string m_data_dir;
    std::string m_blobs_dir;
    std::string m_index_path;
    uint64_t m_next_id = 1;
    std::vector<ClipEntry> m_entries;
};

} // namespace miquclip
