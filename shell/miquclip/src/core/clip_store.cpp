#include "core/clip_store.hpp"
#include <cstdio>

#include <algorithm>
#include <cctype>
#include <cerrno>
#include <cstdlib>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <sys/un.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miquclip {

namespace {

std::string trim(const std::string& s) {
    size_t b = 0;
    while (b < s.size() && std::isspace(static_cast<unsigned char>(s[b]))) ++b;
    size_t e = s.size();
    while (e > b && std::isspace(static_cast<unsigned char>(s[e - 1]))) --e;
    return s.substr(b, e - b);
}

bool parse_bool(const std::string& v) {
    return v == "true" || v == "1" || v == "yes" || v == "on";
}

std::string get_xdg_dir(const char* env_var, const char* fallback_suffix) {
    const char* val = std::getenv(env_var);
    if (val && val[0] != '\0') {
        return std::string(val);
    }
    const char* home = std::getenv("HOME");
    if (!home) home = "/tmp";
    return std::string(home) + "/" + fallback_suffix;
}

} // namespace

ClipConfig ClipConfig::load() {
    ClipConfig cfg;
    std::string user_path = get_xdg_dir("XDG_CONFIG_HOME", ".config") + "/miquclip/miquclip.conf";
    std::string sys_path = "/usr/share/miquclip/miquclip.conf";

    std::error_code ec;
    std::string path = fs::exists(user_path, ec) ? user_path : (fs::exists(sys_path, ec) ? sys_path : "");
    if (path.empty()) return cfg;

    std::ifstream in(path);
    std::string line;
    while (std::getline(in, line)) {
        auto hash_pos = line.find('#');
        if (hash_pos != std::string::npos) line = line.substr(0, hash_pos);
        line = trim(line);
        if (line.empty()) continue;

        auto eq = line.find('=');
        if (eq == std::string::npos) continue;
        std::string key = trim(line.substr(0, eq));
        std::string val = trim(line.substr(eq + 1));

        try {
            if (key == "max_items") cfg.max_items = std::max(1, std::stoi(val));
            else if (key == "max_entry_bytes") cfg.max_entry_bytes = std::stoull(val);
            else if (key == "persist") cfg.persist = parse_bool(val);
            else if (key == "sync_primary") cfg.sync_primary = parse_bool(val);
            else if (key == "picker_width") cfg.picker_width = std::clamp(std::stoi(val), 320, 1400);
            else if (key == "picker_height") cfg.picker_height = std::clamp(std::stoi(val), 240, 1200);
        } catch (const std::exception& e) { std::fprintf(stderr, "[clip_store] Ignored error: %s\n", e.what()); }
    }
    return cfg;
}

ClipStore::ClipStore(const ClipConfig& cfg) : m_cfg(cfg) {
    m_data_dir = get_xdg_dir("XDG_DATA_HOME", ".local/share") + "/miquclip";
    m_blobs_dir = m_data_dir + "/blobs";
    m_index_path = m_data_dir + "/index.db";
    ensure_dirs();
    reload();
}

void ClipStore::ensure_dirs() {
    std::error_code ec;
    fs::create_directories(m_blobs_dir, ec);
    chmod(m_data_dir.c_str(), 0700);
    chmod(m_blobs_dir.c_str(), 0700);
}

std::string ClipStore::make_blob_path(uint64_t id, const std::string& mime) const {
    std::string ext = ".bin";
    if (mime == "image/png") ext = ".png";
    else if (mime == "image/jpeg") ext = ".jpg";
    else if (mime.rfind("text/", 0) == 0 || mime == "UTF8_STRING") ext = ".txt";
    return m_blobs_dir + "/" + std::to_string(id) + ext;
}

uint64_t ClipStore::fnv1a_64(const uint8_t* data, size_t len) {
    uint64_t h = 14695981039346656037ULL;
    for (size_t i = 0; i < len; ++i) {
        h ^= data[i];
        h *= 1099511628211ULL;
    }
    return h;
}

std::string ClipStore::make_preview(const std::string& mime, const std::vector<uint8_t>& data) {
    if (mime.rfind("image/", 0) == 0) {
        // Check PNG IHDR dimensions if available
        if (mime == "image/png" && data.size() >= 24 &&
            data[0] == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            uint32_t w = (uint32_t(data[16]) << 24) | (uint32_t(data[17]) << 16) |
                         (uint32_t(data[18]) << 8) | uint32_t(data[19]);
            uint32_t h = (uint32_t(data[20]) << 24) | (uint32_t(data[21]) << 16) |
                         (uint32_t(data[22]) << 8) | uint32_t(data[23]);
            return "Image (" + std::to_string(w) + "×" + std::to_string(h) + ")";
        }
        return "Image (" + std::to_string(data.size() / 1024) + " KB)";
    }

    std::string out;
    out.reserve(std::min<size_t>(data.size(), 160));
    bool last_space = false;
    for (size_t i = 0; i < data.size() && out.size() < 140; ++i) {
        unsigned char c = data[i];
        if (c == '\n' || c == '\r' || c == '\t' || c == ' ') {
            if (!out.empty() && !last_space) {
                out.push_back(' ');
                last_space = true;
            }
        } else if (c >= 0x20 || c >= 0x80) {
            out.push_back(static_cast<char>(c));
            last_space = false;
        }
    }
    while (!out.empty() && out.back() == ' ') out.pop_back();
    if (data.size() > 140) out += "...";
    if (out.empty()) out = "(empty)";
    return out;
}

std::string ClipStore::escape_field(const std::string& s) {
    std::string out;
    out.reserve(s.size());
    for (char c : s) {
        if (c == '\\') out += "\\\\";
        else if (c == '\t') out += "\\t";
        else if (c == '\n') out += "\\n";
        else if (c == '\r') out += "\\r";
        else out.push_back(c);
    }
    return out;
}

std::string ClipStore::unescape_field(const std::string& s) {
    std::string out;
    out.reserve(s.size());
    for (size_t i = 0; i < s.size(); ++i) {
        if (s[i] == '\\' && i + 1 < s.size()) {
            char n = s[i + 1];
            if (n == '\\') { out.push_back('\\'); ++i; continue; }
            if (n == 't') { out.push_back('\t'); ++i; continue; }
            if (n == 'n') { out.push_back('\n'); ++i; continue; }
            if (n == 'r') { out.push_back('\r'); ++i; continue; }
        }
        out.push_back(s[i]);
    }
    return out;
}

void ClipStore::reload() {
    m_entries.clear();
    m_next_id = 1;

    std::ifstream in(m_index_path);
    if (!in.is_open()) return;

    std::string line;
    while (std::getline(in, line)) {
        if (line.empty()) continue;
        std::vector<std::string> cols;
        std::stringstream ss(line);
        std::string col;
        while (std::getline(ss, col, '\t')) {
            cols.push_back(col);
        }
        if (cols.size() < 7) continue;

        ClipEntry e;
        try {
            e.id = std::stoull(cols[0]);
            e.timestamp = std::stoll(cols[1]);
            e.pinned = (cols[2] == "1");
            e.hash = std::stoull(cols[3]);
            e.mime = unescape_field(cols[4]);
            e.byte_size = std::stoull(cols[5]);
            e.preview = unescape_field(cols[6]);
            e.blob_path = make_blob_path(e.id, e.mime);
        } catch (...) {
            continue;
        }
        std::error_code ec;
        if (fs::exists(e.blob_path, ec)) {
            m_next_id = std::max(m_next_id, e.id + 1);
            m_entries.push_back(std::move(e));
        }
    }
}

void ClipStore::save_index() {
    ensure_dirs();
    std::string tmp_path = m_index_path + ".tmp";
    bool ok = false;
    {
        mode_t old_umask = umask(0077);
        std::ofstream out(tmp_path, std::ios::trunc);
        umask(old_umask);
        for (const auto& e : m_entries) {
            out << e.id << '\t'
                << e.timestamp << '\t'
                << (e.pinned ? "1" : "0") << '\t'
                << e.hash << '\t'
                << escape_field(e.mime) << '\t'
                << e.byte_size << '\t'
                << escape_field(e.preview) << '\n';
        }
        out.flush();
        ok = out.good();
    }
    chmod(tmp_path.c_str(), 0600);
    std::error_code ec;
    if (ok) {
        fs::rename(tmp_path, m_index_path, ec);
    } else {
        fs::remove(tmp_path, ec);
    }
}

uint64_t ClipStore::add_entry(const std::string& mime, const std::vector<uint8_t>& data) {
    if (data.empty() || data.size() > m_cfg.max_entry_bytes) return 0;

    // Ignore whitespace-only text
    if (mime.rfind("image/", 0) != 0) {
        bool has_non_ws = false;
        for (uint8_t c : data) {
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                has_non_ws = true;
                break;
            }
        }
        if (!has_non_ws) return 0;
    }

    uint64_t hash = fnv1a_64(data.data(), data.size());
    int64_t now = static_cast<int64_t>(std::time(nullptr));

    // Deduplicate: promote existing entry with matching hash & mime
    for (size_t i = 0; i < m_entries.size(); ++i) {
        if (m_entries[i].hash == hash && m_entries[i].byte_size == data.size()) {
            ClipEntry existing = std::move(m_entries[i]);
            m_entries.erase(m_entries.begin() + static_cast<std::ptrdiff_t>(i));
            existing.timestamp = now;
            // Keep pinned items grouped at top, or unpinned at top of unpinned
            auto insert_pos = m_entries.begin();
            if (!existing.pinned) {
                while (insert_pos != m_entries.end() && insert_pos->pinned) ++insert_pos;
            }
            uint64_t ret_id = existing.id;
            m_entries.insert(insert_pos, std::move(existing));
            save_index();
            return ret_id;
        }
    }

    ClipEntry e;
    e.id = m_next_id++;
    e.timestamp = now;
    e.pinned = false;
    e.hash = hash;
    e.mime = mime;
    e.byte_size = data.size();
    e.preview = make_preview(mime, data);
    e.blob_path = make_blob_path(e.id, mime);

    ensure_dirs();
    {
        mode_t old_umask = umask(0077);
        std::ofstream out(e.blob_path, std::ios::binary | std::ios::trunc);
        umask(old_umask);
        if (!out.is_open()) return 0;
        out.write(reinterpret_cast<const char*>(data.data()), static_cast<std::streamsize>(data.size()));
        out.flush();
        if (!out.good()) {
            std::error_code ec;
            fs::remove(e.blob_path, ec);
            return 0;
        }
    }
    chmod(e.blob_path.c_str(), 0600);

    auto insert_pos = m_entries.begin();
    while (insert_pos != m_entries.end() && insert_pos->pinned) ++insert_pos;
    m_entries.insert(insert_pos, e);

    // Trim unpinned entries beyond max_items
    int unpinned_count = 0;
    for (size_t i = 0; i < m_entries.size();) {
        if (!m_entries[i].pinned) {
            ++unpinned_count;
            if (unpinned_count > m_cfg.max_items) {
                std::error_code ec;
                fs::remove(m_entries[i].blob_path, ec);
                m_entries.erase(m_entries.begin() + static_cast<std::ptrdiff_t>(i));
                continue;
            }
        }
        ++i;
    }

    save_index();
    return e.id;
}

bool ClipStore::toggle_pin(uint64_t id) {
    for (size_t i = 0; i < m_entries.size(); ++i) {
        if (m_entries[i].id == id) {
            ClipEntry item = std::move(m_entries[i]);
            m_entries.erase(m_entries.begin() + static_cast<std::ptrdiff_t>(i));
            item.pinned = !item.pinned;

            auto insert_pos = m_entries.begin();
            if (item.pinned) {
                // Place at top of pinned
            } else {
                while (insert_pos != m_entries.end() && insert_pos->pinned) ++insert_pos;
                while (insert_pos != m_entries.end() && insert_pos->timestamp > item.timestamp) ++insert_pos;
            }
            m_entries.insert(insert_pos, std::move(item));
            save_index();
            return true;
        }
    }
    return false;
}

bool ClipStore::remove_entry(uint64_t id) {
    for (size_t i = 0; i < m_entries.size(); ++i) {
        if (m_entries[i].id == id) {
            std::error_code ec;
            fs::remove(m_entries[i].blob_path, ec);
            m_entries.erase(m_entries.begin() + static_cast<std::ptrdiff_t>(i));
            save_index();
            return true;
        }
    }
    return false;
}

void ClipStore::clear_unpinned() {
    std::error_code ec;
    for (size_t i = 0; i < m_entries.size();) {
        if (!m_entries[i].pinned) {
            fs::remove(m_entries[i].blob_path, ec);
            m_entries.erase(m_entries.begin() + static_cast<std::ptrdiff_t>(i));
        } else {
            ++i;
        }
    }
    save_index();
}

const ClipEntry* ClipStore::find_entry(uint64_t id) const {
    for (const auto& e : m_entries) {
        if (e.id == id) return &e;
    }
    return nullptr;
}

bool ClipStore::load_payload(uint64_t id, std::string& out_mime, std::vector<uint8_t>& out_data) const {
    const ClipEntry* e = find_entry(id);
    if (!e) return false;
    std::ifstream in(e->blob_path, std::ios::binary | std::ios::ate);
    if (!in.is_open()) return false;
    std::streamsize sz = in.tellg();
    if (sz < 0) return false;
    in.seekg(0, std::ios::beg);
    out_data.resize(static_cast<size_t>(sz));
    if (sz > 0 && !in.read(reinterpret_cast<char*>(out_data.data()), sz)) {
        return false;
    }
    out_mime = e->mime;
    return true;
}

std::string ClipStore::socket_path() {
    const char* rt = std::getenv("XDG_RUNTIME_DIR");
    if (rt && rt[0] != '\0') {
        return std::string(rt) + "/miquclip.sock";
    }
    return "/tmp/miquclip-" + std::to_string(getuid()) + ".sock";
}

std::string ClipStore::picker_pid_path() {
    const char* rt = std::getenv("XDG_RUNTIME_DIR");
    if (rt && rt[0] != '\0') {
        return std::string(rt) + "/miquclip-picker.pid";
    }
    return "/tmp/miquclip-picker-" + std::to_string(getuid()) + ".pid";
}

bool ClipStore::send_daemon_command(const std::string& cmd, std::string* out_reply) {
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return false;

    timeval tv{2, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    std::string path = socket_path();
    if (path.size() >= sizeof(addr.sun_path)) {
        close(fd);
        return false;
    }
    std::snprintf(addr.sun_path, sizeof(addr.sun_path), "%s", path.c_str());

    if (connect(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
        close(fd);
        return false;
    }

    std::string msg = cmd + "\n";
    size_t off = 0;
    while (off < msg.size()) {
        ssize_t sent = write(fd, msg.data() + off, msg.size() - off);
        if (sent < 0) {
            if (errno == EINTR) continue;
            close(fd);
            return false;
        }
        off += static_cast<size_t>(sent);
    }

    if (out_reply) {
        out_reply->clear();
        char buf[1024];
        while (true) {
            ssize_t n = read(fd, buf, sizeof(buf));
            if (n > 0) {
                out_reply->append(buf, static_cast<size_t>(n));
            } else if (n < 0 && errno == EINTR) {
                continue;
            } else {
                break;
            }
        }
    }
    close(fd);
    return true;
}

} // namespace miquclip
