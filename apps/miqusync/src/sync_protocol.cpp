#include "sync_protocol.hpp"
#include <miquai/json_mini.hpp>

namespace miqusync {
namespace json = miquai::json;
}

#include <miqutoolkit/system/app_manager.hpp>

#include <algorithm>
#include <arpa/inet.h>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <cstring>
#include <fcntl.h>
#include <filesystem>
#include <fstream>
#include <ifaddrs.h>
#include <netinet/in.h>
#include <openssl/bio.h>
#include <openssl/err.h>
#include <openssl/evp.h>
#include <openssl/pem.h>
#include <openssl/rand.h>
#include <openssl/sha.h>
#include <openssl/ssl.h>
#include <openssl/x509.h>
#include <poll.h>
#include <random>
#include <sstream>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miqusync {

namespace {
constexpr const char* kMulticastAddr = "239.255.77.77";
constexpr uint8_t kFrameJson = 0x01;
constexpr int64_t kPeerTtlMs = 15000;
constexpr int64_t kTrustedOnlineTtlMs = 30000;
constexpr int64_t kAnnounceIntervalMs = 3000;
constexpr int64_t kProbeCooldownMs = 10000;

int get_ssl_engine_ex_idx() {
    static int idx = SSL_get_ex_new_index(0, nullptr, nullptr, nullptr, nullptr);
    return idx;
}

std::string hex_encode(const unsigned char* data, size_t len) {
    static const char* kHex = "0123456789abcdef";
    std::string out;
    out.reserve(len * 2);
    for (size_t i = 0; i < len; ++i) {
        out.push_back(kHex[(data[i] >> 4) & 0x0F]);
        out.push_back(kHex[data[i] & 0x0F]);
    }
    return out;
}

std::string random_hex(size_t num_bytes) {
    std::vector<unsigned char> buf(num_bytes);
    if (RAND_bytes(buf.data(), static_cast<int>(num_bytes)) != 1) {
        std::random_device rd;
        for (size_t i = 0; i < num_bytes; ++i) buf[i] = static_cast<unsigned char>(rd());
    }
    return hex_encode(buf.data(), buf.size());
}

std::string base64_encode(const unsigned char* data, size_t len) {
    static const char kTbl[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string out;
    out.reserve(((len + 2) / 3) * 4);
    for (size_t i = 0; i < len; i += 3) {
        uint32_t v = static_cast<uint32_t>(data[i]) << 16;
        if (i + 1 < len) v |= static_cast<uint32_t>(data[i + 1]) << 8;
        if (i + 2 < len) v |= static_cast<uint32_t>(data[i + 2]);
        out.push_back(kTbl[(v >> 18) & 0x3F]);
        out.push_back(kTbl[(v >> 12) & 0x3F]);
        out.push_back((i + 1 < len) ? kTbl[(v >> 6) & 0x3F] : '=');
        out.push_back((i + 2 < len) ? kTbl[v & 0x3F] : '=');
    }
    return out;
}

bool base64_decode(const std::string& in, std::vector<unsigned char>& out) {
    static const int8_t kDec[256] = {
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,62,-1,-1,-1,63,
        52,53,54,55,56,57,58,59,60,61,-1,-1,-1,-1,-1,-1,
        -1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9,10,11,12,13,14,
        15,16,17,18,19,20,21,22,23,24,25,-1,-1,-1,-1,-1,
        -1,26,27,28,29,30,31,32,33,34,35,36,37,38,39,40,
        41,42,43,44,45,46,47,48,49,50,51,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,
        -1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1
    };
    out.clear();
    uint32_t buf = 0;
    int bits = 0;
    for (unsigned char c : in) {
        if (c == ' ' || c == '\n' || c == '\r' || c == '\t') continue;
        if (c == '=') break;
        int8_t v = kDec[c];
        if (v < 0) return false;
        buf = (buf << 6) | static_cast<uint32_t>(v);
        bits += 6;
        if (bits >= 8) {
            bits -= 8;
            out.push_back(static_cast<unsigned char>((buf >> bits) & 0xFF));
        }
    }
    return true;
}

std::string to_lower_hex(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return s;
}

std::string sanitize_filename(const std::string& raw) {
    fs::path p(raw);
    std::string name = p.filename().string();
    if (name.empty() || name == "." || name == "..") {
        name = "received_file";
    }
    return name;
}

std::string make_unique_path(const fs::path& dir, const std::string& filename) {
    std::error_code ec;
    fs::path target = dir / filename;
    if (!fs::exists(target, ec)) return target.string();
    std::string stem = target.stem().string();
    std::string ext = target.extension().string();
    for (int i = 1; i < 10000; ++i) {
        fs::path cand = dir / (stem + " (" + std::to_string(i) + ")" + ext);
        if (!fs::exists(cand, ec)) return cand.string();
    }
    return target.string();
}

bool find_executable(const char* name) {
    if (!name || !*name) return false;
    const char* path_env = std::getenv("PATH");
    if (!path_env) return false;
    std::stringstream ss(path_env);
    std::string dir;
    while (std::getline(ss, dir, ':')) {
        if (dir.empty()) continue;
        std::string full = dir + "/" + name;
        if (::access(full.c_str(), X_OK) == 0) return true;
    }
    return false;
}

int run_exec_sync(const std::vector<std::string>& args) {
    if (args.empty()) return -1;
    pid_t pid = ::fork();
    if (pid < 0) return -1;
    if (pid == 0) {
        std::vector<char*> argv;
        argv.reserve(args.size() + 1);
        for (const auto& s : args) {
            argv.push_back(const_cast<char*>(s.c_str()));
        }
        argv.push_back(nullptr);
        ::execvp(argv[0], argv.data());
        ::_exit(127);
    }
    int status = 0;
    if (::waitpid(pid, &status, 0) < 0) return -1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    return -1;
}

bool inject_text_linux(const std::string& text, std::string& out_error) {
    if (text.empty()) {
        out_error = "Empty text";
        return false;
    }
    bool wtype_tried = false;
    if (find_executable("wtype")) {
        wtype_tried = true;
        if (run_exec_sync({"wtype", "--", text}) == 0) return true;
    }
    if (find_executable("ydotool")) {
        if (run_exec_sync({"ydotool", "type", "--", text}) == 0) return true;
    }
    if (std::getenv("DISPLAY") && find_executable("xdotool")) {
        if (run_exec_sync({"xdotool", "type", "--clearmodifiers", "--", text}) == 0) return true;
    }
    if (std::getenv("WAYLAND_DISPLAY") && find_executable("wl-copy") && find_executable("hyprctl") &&
        std::getenv("HYPRLAND_INSTANCE_SIGNATURE")) {
        if (run_exec_sync({"wl-copy", "--", text}) == 0) {
            if (run_exec_sync({"hyprctl", "dispatch", "sendshortcut", "CTRL, V,"}) == 0) {
                return true;
            }
        }
    }
    out_error = wtype_tried
        ? "wtype unsupported by compositor (install/start ydotool, or add virtual-keyboard to miquland)"
        : "No working typing backend (install/start ydotool)";
    return false;
}

std::string expand_user_path(const std::string& path) {
    if (!path.empty() && path[0] == '~') {
        const char* home = std::getenv("HOME");
        if (home) {
            return std::string(home) + path.substr(1);
        }
    }
    return path;
}

std::string x509_sha256_hex(X509* cert) {
    if (!cert) return "";
    unsigned char md[EVP_MAX_MD_SIZE];
    unsigned int md_len = 0;
    if (X509_digest(cert, EVP_sha256(), md, &md_len) != 1 || md_len == 0) {
        return "";
    }
    return hex_encode(md, md_len);
}

std::string x509_to_der_b64(X509* cert) {
    if (!cert) return "";
    unsigned char* der = nullptr;
    int len = i2d_X509(cert, &der);
    if (len <= 0 || !der) return "";
    std::string b64 = base64_encode(der, static_cast<size_t>(len));
    OPENSSL_free(der);
    return b64;
}

bool create_self_signed_cert(long validity_days, EVP_PKEY** out_pkey, X509** out_x509) {
    EVP_PKEY* pkey = EVP_EC_gen("P-256");
    if (!pkey) return false;

    X509* x509 = X509_new();
    if (!x509) {
        EVP_PKEY_free(pkey);
        return false;
    }

    X509_set_version(x509, 2);
    unsigned char serial_buf[8];
    RAND_bytes(serial_buf, sizeof(serial_buf));
    serial_buf[0] &= 0x7F;
    if (serial_buf[0] == 0) serial_buf[0] = 1;
    BIGNUM* bn = BN_bin2bn(serial_buf, sizeof(serial_buf), nullptr);
    BN_to_ASN1_INTEGER(bn, X509_get_serialNumber(x509));
    BN_free(bn);

    X509_gmtime_adj(X509_getm_notBefore(x509), -60 * 60 * 24);
    X509_gmtime_adj(X509_getm_notAfter(x509), 60L * 60L * 24L * validity_days);
    X509_set_pubkey(x509, pkey);

    X509_NAME* name = X509_NAME_new();
    if (!name) {
        X509_free(x509);
        EVP_PKEY_free(pkey);
        return false;
    }
    X509_NAME_add_entry_by_txt(name, "CN", MBSTRING_ASC,
                               reinterpret_cast<const unsigned char*>("MiquSync"), -1, -1, 0);
    X509_set_subject_name(x509, name);
    X509_set_issuer_name(x509, name);
    X509_NAME_free(name);

    if (X509_sign(x509, pkey, EVP_sha256()) <= 0) {
        X509_free(x509);
        EVP_PKEY_free(pkey);
        return false;
    }

    *out_pkey = pkey;
    *out_x509 = x509;
    return true;
}

bool write_file_0600(const std::string& path, const std::string& content) {
    int fd = ::open(path.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) return false;
    ::fchmod(fd, 0600);
    const char* p = content.data();
    size_t left = content.size();
    while (left > 0) {
        ssize_t n = ::write(fd, p, left);
        if (n < 0) {
            if (errno == EINTR) continue;
            ::close(fd);
            return false;
        }
        p += n;
        left -= static_cast<size_t>(n);
    }
    ::close(fd);
    return true;
}

int verify_self_signed_mtls_cb(int /*preverify_ok*/, X509_STORE_CTX* ctx) {
    // Allow depth-0 self-signed cert through OpenSSL chain check; we strictly pin SHA-256 fp immediately below.
    if (!ctx) return 0;
    int depth = X509_STORE_CTX_get_error_depth(ctx);
    if (depth != 0) return 0;
    return 1;
}

} // namespace

SyncEngine::SyncEngine() {
    generate_identity();
    init_config_dir();
    init_persistent_identity();
    load_trusted_peers();
}

SyncEngine::~SyncEngine() {
    stop();
    if (m_identity_cert) {
        X509_free(static_cast<X509*>(m_identity_cert));
        m_identity_cert = nullptr;
    }
    if (m_identity_pkey) {
        EVP_PKEY_free(static_cast<EVP_PKEY*>(m_identity_pkey));
        m_identity_pkey = nullptr;
    }
}

int64_t SyncEngine::now_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

int64_t SyncEngine::wall_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::system_clock::now().time_since_epoch())
        .count();
}

std::string SyncEngine::fnv1a_hex(const std::string& data) {
    uint64_t h = 14695981039346656037ULL;
    for (unsigned char c : data) {
        h ^= c;
        h *= 1099511628211ULL;
    }
    char buf[17];
    snprintf(buf, sizeof(buf), "%016llx", static_cast<unsigned long long>(h));
    return std::string(buf);
}

std::string SyncEngine::format_sas_code(const std::string& code) {
    if (code.size() == 6) {
        return code.substr(0, 3) + " " + code.substr(3, 3);
    }
    return code;
}

void SyncEngine::generate_identity() {
    static const char* adjs[] = {
        "Amber", "Azure", "Brisk", "Calm", "Cobalt", "Coral",
        "Crisp", "Ember", "Frost", "Golden", "Jade", "Lunar",
        "Misty", "Nova", "Silver", "Solar", "Swift", "Velvet"
    };
    static const char* nouns[] = {
        "Falcon", "Fox", "Hawk", "Lynx", "Otter", "Owl",
        "Panda", "Puma", "Raven", "Robin", "Tiger", "Wolf",
        "Comet", "Peak", "River", "Spark", "Star", "Wave"
    };
    std::random_device rd;
    std::mt19937_64 rng(rd());
    uint64_t r = rng();
    char id_buf[32];
    snprintf(id_buf, sizeof(id_buf), "ms_%012llx", static_cast<unsigned long long>(r & 0xFFFFFFFFFFFFULL));
    m_session_id = id_buf;

    char host[64] = {};
    if (gethostname(host, sizeof(host) - 1) != 0 || host[0] == '\0') {
        std::snprintf(host, sizeof(host), "Linux");
    }
    m_device_name = std::string(host);

    size_t adj_idx = rng() % (sizeof(adjs) / sizeof(adjs[0]));
    size_t noun_idx = rng() % (sizeof(nouns) / sizeof(nouns[0]));
    m_alias = m_device_name + " · " + adjs[adj_idx] + " " + nouns[noun_idx];
}

bool SyncEngine::init_config_dir() {
    const char* xdg = std::getenv("XDG_CONFIG_HOME");
    const char* home = std::getenv("HOME");
    if (xdg && *xdg) {
        m_config_dir = std::string(xdg) + "/miqusync";
    } else if (home && *home) {
        m_config_dir = std::string(home) + "/.config/miqusync";
    } else {
        m_config_dir = "/tmp/miqusync";
    }
    std::error_code ec;
    fs::create_directories(m_config_dir, ec);
    ::chmod(m_config_dir.c_str(), 0700);
    return !ec;
}

bool SyncEngine::init_persistent_identity() {
    std::string key_path = m_config_dir + "/identity_key.pem";
    std::string cert_path = m_config_dir + "/identity_cert.pem";

    EVP_PKEY* pkey = nullptr;
    X509* cert = nullptr;

    std::error_code exists_ec;
    if (fs::exists(key_path, exists_ec) && fs::exists(cert_path, exists_ec)) {
        FILE* kf = ::fopen(key_path.c_str(), "r");
        if (kf) {
            pkey = PEM_read_PrivateKey(kf, nullptr, nullptr, nullptr);
            ::fclose(kf);
        }
        FILE* cf = ::fopen(cert_path.c_str(), "r");
        if (cf) {
            cert = PEM_read_X509(cf, nullptr, nullptr, nullptr);
            ::fclose(cf);
        }
        if (!pkey || !cert) {
            if (pkey) EVP_PKEY_free(pkey);
            if (cert) X509_free(cert);
            pkey = nullptr;
            cert = nullptr;
        }
    }

    if (!pkey || !cert) {
        if (!create_self_signed_cert(3650, &pkey, &cert)) {
            return false;
        }
        BIO* kbio = BIO_new(BIO_s_mem());
        if (kbio && PEM_write_bio_PrivateKey(kbio, pkey, nullptr, nullptr, 0, nullptr, nullptr) == 1) {
            BUF_MEM* mem = nullptr;
            BIO_get_mem_ptr(kbio, &mem);
            if (mem && mem->data && mem->length > 0) {
                write_file_0600(key_path, std::string(mem->data, mem->length));
            }
        }
        if (kbio) BIO_free(kbio);

        BIO* cbio = BIO_new(BIO_s_mem());
        if (cbio && PEM_write_bio_X509(cbio, cert) == 1) {
            BUF_MEM* mem = nullptr;
            BIO_get_mem_ptr(cbio, &mem);
            if (mem && mem->data && mem->length > 0) {
                write_file_0600(cert_path, std::string(mem->data, mem->length));
            }
        }
        if (cbio) BIO_free(cbio);
    }

    m_identity_pkey = pkey;
    m_identity_cert = cert;
    m_identity_fp = x509_sha256_hex(cert);
    m_identity_der_b64 = x509_to_der_b64(cert);
    if (m_identity_fp.size() >= 12) {
        m_device_id = "dev_" + m_identity_fp.substr(0, 12);
    } else {
        m_device_id = "dev_unknown";
    }
    return !m_identity_fp.empty();
}

void SyncEngine::load_trusted_peers() {
    std::string path = m_config_dir + "/trusted_peers.json";
    if (!fs::exists(path)) return;
    std::ifstream ifs(path);
    if (!ifs.is_open()) return;
    std::stringstream ss;
    ss << ifs.rdbuf();

    json::Value doc;
    if (!json::parse(ss.str(), doc) || !doc.is_array()) return;

    std::lock_guard<std::mutex> lock(m_peers_mutex);
    m_trusted_map.clear();
    for (const auto& item : doc.as_array()) {
        if (!item.is_object()) continue;
        TrustedPeer tp;
        tp.device_id = item.get("device_id").as_string();
        tp.name = item.get("name").as_string();
        tp.platform = item.get("platform").as_string("unknown");
        tp.cert_fp = to_lower_hex(item.get("cert_fp").as_string());
        tp.last_ip = item.get("last_ip").as_string();
        tp.trusted_port = static_cast<int>(item.get("trusted_port").as_int(53320));
        tp.paired_at_ms = item.get("paired_at_ms").as_int(0);
        if (!tp.cert_fp.empty()) {
            m_trusted_map[tp.cert_fp] = std::move(tp);
        }
    }
}

void SyncEngine::save_trusted_peers() {
    json::Array arr;
    {
        std::lock_guard<std::mutex> lock(m_peers_mutex);
        for (const auto& [fp, tp] : m_trusted_map) {
            json::Object obj;
            obj["device_id"] = tp.device_id;
            obj["name"] = tp.name;
            obj["platform"] = tp.platform;
            obj["cert_fp"] = tp.cert_fp;
            obj["last_ip"] = tp.last_ip;
            obj["trusted_port"] = tp.trusted_port;
            obj["paired_at_ms"] = tp.paired_at_ms;
            arr.push_back(json::Value(std::move(obj)));
        }
    }
    write_file_0600(m_config_dir + "/trusted_peers.json", json::Value(std::move(arr)).dump());
}

bool SyncEngine::is_cert_fp_trusted(const std::string& fp) const {
    if (fp.empty()) return false;
    std::string low = to_lower_hex(fp);
    std::lock_guard<std::mutex> lock(m_peers_mutex);
    return m_trusted_map.count(low) > 0;
}

bool SyncEngine::find_trusted_peer_by_fp(const std::string& fp, TrustedPeer& out) const {
    if (fp.empty()) return false;
    std::string low = to_lower_hex(fp);
    std::lock_guard<std::mutex> lock(m_peers_mutex);
    auto it = m_trusted_map.find(low);
    if (it == m_trusted_map.end()) return false;
    out = it->second;
    return true;
}

void SyncEngine::upsert_trusted_peer(const TrustedPeer& tp) {
    std::string low_fp = to_lower_hex(tp.cert_fp);
    {
        std::lock_guard<std::mutex> lock(m_peers_mutex);
        TrustedPeer copy = tp;
        copy.cert_fp = low_fp;
        m_trusted_map[low_fp] = copy;

        PeerInfo online;
        online.session_id = "trusted_" + copy.device_id;
        online.device_id = copy.device_id;
        online.identity_fp = low_fp;
        online.alias = copy.name;
        online.platform = copy.platform;
        online.ip = copy.last_ip;
        online.trusted_port = copy.trusted_port;
        online.is_trusted = true;
        online.online = true;
        online.last_seen_ms = now_ms();
        m_online_trusted[low_fp] = online;
    }
    save_trusted_peers();
    if (m_callbacks.on_peers_changed) m_callbacks.on_peers_changed();
}

void SyncEngine::update_trusted_peer_endpoint(const std::string& fp, const std::string& ip, int trusted_port) {
    std::string low_fp = to_lower_hex(fp);
    bool endpoint_changed = false;
    bool newly_online = false;
    {
        std::lock_guard<std::mutex> lock(m_peers_mutex);
        auto it = m_trusted_map.find(low_fp);
        if (it == m_trusted_map.end()) return;
        if (!ip.empty() && it->second.last_ip != ip) {
            it->second.last_ip = ip;
            endpoint_changed = true;
        }
        if (trusted_port > 0 && it->second.trusted_port != trusted_port) {
            it->second.trusted_port = trusted_port;
            endpoint_changed = true;
        }
        auto oit = m_online_trusted.find(low_fp);
        if (oit == m_online_trusted.end() || !oit->second.online || oit->second.ip != it->second.last_ip) {
            newly_online = true;
        }
        PeerInfo online;
        online.session_id = "trusted_" + it->second.device_id;
        online.device_id = it->second.device_id;
        online.identity_fp = low_fp;
        online.alias = it->second.name;
        online.platform = it->second.platform;
        online.ip = it->second.last_ip;
        online.trusted_port = it->second.trusted_port;
        online.is_trusted = true;
        online.online = true;
        online.last_seen_ms = now_ms();
        m_online_trusted[low_fp] = online;
    }
    if (endpoint_changed) save_trusted_peers();
    if (newly_online && m_callbacks.on_peers_changed) {
        m_callbacks.on_peers_changed();
    }
}

bool SyncEngine::unpair_device(const std::string& cert_fp) {
    std::string low_fp = to_lower_hex(cert_fp);
    bool removed = false;
    {
        std::lock_guard<std::mutex> lock(m_peers_mutex);
        removed = (m_trusted_map.erase(low_fp) > 0);
        m_online_trusted.erase(low_fp);
    }
    if (removed) {
        save_trusted_peers();
        if (m_callbacks.on_peers_changed) m_callbacks.on_peers_changed();
    }
    return removed;
}

void SyncEngine::set_nearby_discoverable(bool discoverable) {
    bool prev = m_nearby_discoverable.exchange(discoverable);
    if (prev && !discoverable && m_running) {
        send_udp_announce("BYE");
    } else if (!prev && discoverable && m_running) {
        send_udp_announce("ANNOUNCE");
    }
}

void SyncEngine::set_download_dir(const std::string& dir) {
    m_download_dir = expand_user_path(dir);
    if (m_download_dir.empty()) {
        m_download_dir = expand_user_path("~/Downloads/MiquSync");
    }
}

bool SyncEngine::sign_transcript(const std::string& transcript, std::string& out_sig_b64) const {
    if (!m_identity_pkey) return false;
    EVP_MD_CTX* md_ctx = EVP_MD_CTX_new();
    if (!md_ctx) return false;
    bool ok = false;
    if (EVP_DigestSignInit(md_ctx, nullptr, EVP_sha256(), nullptr, static_cast<EVP_PKEY*>(m_identity_pkey)) == 1) {
        size_t sig_len = 0;
        if (EVP_DigestSign(md_ctx, nullptr, &sig_len,
                           reinterpret_cast<const unsigned char*>(transcript.data()), transcript.size()) == 1) {
            std::vector<unsigned char> sig(sig_len);
            if (EVP_DigestSign(md_ctx, sig.data(), &sig_len,
                               reinterpret_cast<const unsigned char*>(transcript.data()), transcript.size()) == 1) {
                sig.resize(sig_len);
                out_sig_b64 = base64_encode(sig.data(), sig.size());
                ok = true;
            }
        }
    }
    EVP_MD_CTX_free(md_ctx);
    return ok;
}

bool SyncEngine::verify_cert_sig(const std::string& cert_der_b64, const std::string& transcript,
                                 const std::string& sig_b64, std::string& out_fp, std::string& out_err) {
    std::vector<unsigned char> cert_der;
    if (!base64_decode(cert_der_b64, cert_der) || cert_der.empty()) {
        out_err = "Invalid peer certificate encoding";
        return false;
    }
    std::vector<unsigned char> sig;
    if (!base64_decode(sig_b64, sig) || sig.empty()) {
        out_err = "Invalid peer signature encoding";
        return false;
    }
    const unsigned char* p = cert_der.data();
    X509* cert = d2i_X509(nullptr, &p, static_cast<long>(cert_der.size()));
    if (!cert) {
        out_err = "Invalid peer X.509 certificate";
        return false;
    }
    out_fp = x509_sha256_hex(cert);
    EVP_PKEY* pub = X509_get_pubkey(cert);
    X509_free(cert);
    if (!pub) {
        out_err = "Cannot extract peer public key";
        return false;
    }
    EVP_MD_CTX* md_ctx = EVP_MD_CTX_new();
    bool ok = false;
    if (md_ctx && EVP_DigestVerifyInit(md_ctx, nullptr, EVP_sha256(), nullptr, pub) == 1) {
        ok = (EVP_DigestVerify(md_ctx, sig.data(), sig.size(),
                               reinterpret_cast<const unsigned char*>(transcript.data()), transcript.size()) == 1);
    }
    if (md_ctx) EVP_MD_CTX_free(md_ctx);
    EVP_PKEY_free(pub);
    if (!ok) out_err = "Peer signature verification failed";
    return ok;
}

std::string SyncEngine::make_pair_transcript(const std::string& fp_a, const std::string& fp_b,
                                             const std::string& nonce_a, const std::string& nonce_b) {
    std::string la = to_lower_hex(fp_a);
    std::string lb = to_lower_hex(fp_b);
    std::string lo = (la <= lb) ? la : lb;
    std::string hi = (la <= lb) ? lb : la;
    return "miqusync-pair-v2|" + lo + "|" + hi + "|" + to_lower_hex(nonce_a) + "|" + to_lower_hex(nonce_b);
}

std::string SyncEngine::compute_sas_code(const std::string& fp_a, const std::string& fp_b,
                                         const std::string& nonce_a, const std::string& nonce_b) {
    std::string tr = make_pair_transcript(fp_a, fp_b, nonce_a, nonce_b);
    unsigned char md[SHA256_DIGEST_LENGTH];
    SHA256(reinterpret_cast<const unsigned char*>(tr.data()), tr.size(), md);
    uint32_t val = (static_cast<uint32_t>(md[0]) << 24) |
                   (static_cast<uint32_t>(md[1]) << 16) |
                   (static_cast<uint32_t>(md[2]) << 8) |
                   static_cast<uint32_t>(md[3]);
    uint32_t code = val % 1000000U;
    char buf[8];
    snprintf(buf, sizeof(buf), "%06u", code);
    return std::string(buf);
}

bool SyncEngine::init_tls() {
    cleanup_tls();

    // 1. Ephemeral cert for Nearby (53319)
    EVP_PKEY* eph_key = nullptr;
    X509* eph_cert = nullptr;
    if (!create_self_signed_cert(30, &eph_key, &eph_cert)) return false;
    m_cert_fp = x509_sha256_hex(eph_cert);

    SSL_CTX* ns_ctx = SSL_CTX_new(TLS_server_method());
    SSL_CTX* nc_ctx = SSL_CTX_new(TLS_client_method());
    SSL_CTX* ts_ctx = SSL_CTX_new(TLS_server_method());
    SSL_CTX* tc_ctx = SSL_CTX_new(TLS_client_method());

    if (!ns_ctx || !nc_ctx || !ts_ctx || !tc_ctx || !m_identity_pkey || !m_identity_cert) {
        if (ns_ctx) SSL_CTX_free(ns_ctx);
        if (nc_ctx) SSL_CTX_free(nc_ctx);
        if (ts_ctx) SSL_CTX_free(ts_ctx);
        if (tc_ctx) SSL_CTX_free(tc_ctx);
        X509_free(eph_cert);
        EVP_PKEY_free(eph_key);
        return false;
    }

    auto configure_common = [](SSL_CTX* ctx) {
        SSL_CTX_set_min_proto_version(ctx, TLS1_2_VERSION);
        SSL_CTX_set_options(ctx, SSL_OP_IGNORE_UNEXPECTED_EOF);
    };
    configure_common(ns_ctx);
    configure_common(nc_ctx);
    configure_common(ts_ctx);
    configure_common(tc_ctx);

    // Nearby server uses ephemeral cert, no client auth
    if (SSL_CTX_use_certificate(ns_ctx, eph_cert) != 1 ||
        SSL_CTX_use_PrivateKey(ns_ctx, eph_key) != 1 ||
        SSL_CTX_check_private_key(ns_ctx) != 1) {
        SSL_CTX_free(ns_ctx); SSL_CTX_free(nc_ctx);
        SSL_CTX_free(ts_ctx); SSL_CTX_free(tc_ctx);
        X509_free(eph_cert); EVP_PKEY_free(eph_key);
        return false;
    }
    SSL_CTX_set_verify(nc_ctx, SSL_VERIFY_NONE, nullptr); // Strictly pinned by advertised cert_fp in connect_tls_nearby

    // Trusted mTLS server uses persistent identity cert + STRICT client cert requirement
    X509* id_cert = static_cast<X509*>(m_identity_cert);
    EVP_PKEY* id_key = static_cast<EVP_PKEY*>(m_identity_pkey);
    if (SSL_CTX_use_certificate(ts_ctx, id_cert) != 1 ||
        SSL_CTX_use_PrivateKey(ts_ctx, id_key) != 1 ||
        SSL_CTX_check_private_key(ts_ctx) != 1 ||
        SSL_CTX_use_certificate(tc_ctx, id_cert) != 1 ||
        SSL_CTX_use_PrivateKey(tc_ctx, id_key) != 1 ||
        SSL_CTX_check_private_key(tc_ctx) != 1) {
        SSL_CTX_free(ns_ctx); SSL_CTX_free(nc_ctx);
        SSL_CTX_free(ts_ctx); SSL_CTX_free(tc_ctx);
        X509_free(eph_cert); EVP_PKEY_free(eph_key);
        return false;
    }

    SSL_CTX_set_verify(ts_ctx, SSL_VERIFY_PEER | SSL_VERIFY_FAIL_IF_NO_PEER_CERT, verify_self_signed_mtls_cb);
    SSL_CTX_set_verify(tc_ctx, SSL_VERIFY_PEER, verify_self_signed_mtls_cb);

    X509_free(eph_cert);
    EVP_PKEY_free(eph_key);

    m_ssl_nearby_server_ctx = ns_ctx;
    m_ssl_nearby_client_ctx = nc_ctx;
    m_ssl_trusted_server_ctx = ts_ctx;
    m_ssl_trusted_client_ctx = tc_ctx;
    return !m_cert_fp.empty() && !m_identity_fp.empty();
}

void SyncEngine::cleanup_tls() {
    auto free_ctx = [](void*& ptr) {
        if (ptr) {
            SSL_CTX_free(static_cast<SSL_CTX*>(ptr));
            ptr = nullptr;
        }
    };
    free_ctx(m_ssl_nearby_server_ctx);
    free_ctx(m_ssl_nearby_client_ctx);
    free_ctx(m_ssl_trusted_server_ctx);
    free_ctx(m_ssl_trusted_client_ctx);
    m_cert_fp.clear();
}

bool SyncEngine::start(int udp_port, int tcp_port, const std::string& download_dir, ProtocolCallbacks callbacks) {
    if (m_running) return true;
    std::signal(SIGPIPE, SIG_IGN);
    m_udp_port = udp_port;
    m_requested_tcp_port = tcp_port;
    set_download_dir(download_dir);
    m_callbacks = std::move(callbacks);

    if (!init_tls()) {
        if (m_callbacks.on_log) {
            m_callbacks.on_log("Failed to initialize TLS contexts");
        }
        return false;
    }

    auto bind_tcp = [](int requested_port, int& out_actual_port) -> int {
        int fd = ::socket(AF_INET, SOCK_STREAM, 0);
        if (fd < 0) return -1;
        int yes = 1;
        ::setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes));

        sockaddr_in addr{};
        addr.sin_family = AF_INET;
        addr.sin_addr.s_addr = htonl(INADDR_ANY);
        addr.sin_port = htons(static_cast<uint16_t>(requested_port));
        if (::bind(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
            addr.sin_port = 0;
            if (::bind(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
                ::close(fd);
                return -1;
            }
        }
        socklen_t len = sizeof(addr);
        if (::getsockname(fd, reinterpret_cast<sockaddr*>(&addr), &len) == 0) {
            out_actual_port = ntohs(addr.sin_port);
        }
        if (::listen(fd, 32) < 0) {
            ::close(fd);
            return -1;
        }
        return fd;
    };

    // 1. Nearby TCP listener (53319)
    m_tcp_fd = bind_tcp(m_requested_tcp_port, m_actual_tcp_port);
    if (m_tcp_fd < 0) return false;

    // 2. Trusted mTLS TCP listener (53320)
    m_trusted_fd = bind_tcp(m_requested_tcp_port + 1, m_actual_trusted_port);
    if (m_trusted_fd < 0) {
        ::close(m_tcp_fd);
        m_tcp_fd = -1;
        return false;
    }

    // 3. UDP discovery socket (53318)
    m_udp_fd = ::socket(AF_INET, SOCK_DGRAM, 0);
    if (m_udp_fd < 0) {
        ::close(m_tcp_fd);
        ::close(m_trusted_fd);
        m_tcp_fd = -1;
        m_trusted_fd = -1;
        return false;
    }
    int yes = 1;
    ::setsockopt(m_udp_fd, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes));
#ifdef SO_REUSEPORT
    ::setsockopt(m_udp_fd, SOL_SOCKET, SO_REUSEPORT, &yes, sizeof(yes));
#endif
    ::setsockopt(m_udp_fd, SOL_SOCKET, SO_BROADCAST, &yes, sizeof(yes));

    sockaddr_in udp_addr{};
    udp_addr.sin_family = AF_INET;
    udp_addr.sin_addr.s_addr = htonl(INADDR_ANY);
    udp_addr.sin_port = htons(static_cast<uint16_t>(m_udp_port));
    if (::bind(m_udp_fd, reinterpret_cast<sockaddr*>(&udp_addr), sizeof(udp_addr)) < 0) {
        if (m_callbacks.on_log) {
            m_callbacks.on_log("Warning: UDP port " + std::to_string(m_udp_port) + " bind failed (" + std::strerror(errno) + ")");
        }
    }

    ip_mreq mreq{};
    inet_pton(AF_INET, kMulticastAddr, &mreq.imr_multiaddr);
    mreq.imr_interface.s_addr = htonl(INADDR_ANY);
    ::setsockopt(m_udp_fd, IPPROTO_IP, IP_ADD_MEMBERSHIP, &mreq, sizeof(mreq));

    m_running = true;
    m_udp_thread = std::thread(&SyncEngine::udp_loop, this);
    m_tcp_thread = std::thread(&SyncEngine::tcp_accept_loop, this);
    m_trusted_thread = std::thread(&SyncEngine::trusted_accept_loop, this);

    if (m_nearby_discoverable.load()) {
        send_udp_announce("ANNOUNCE");
    }
    probe_all_known_trusted_async();
    return true;
}

void SyncEngine::stop() {
    if (!m_running.exchange(false)) return;
    if (m_udp_fd >= 0) {
        if (m_nearby_discoverable.load()) send_udp_announce("BYE");
        ::shutdown(m_udp_fd, SHUT_RDWR);
        ::close(m_udp_fd);
        m_udp_fd = -1;
    }
    if (m_tcp_fd >= 0) {
        ::shutdown(m_tcp_fd, SHUT_RDWR);
        ::close(m_tcp_fd);
        m_tcp_fd = -1;
    }
    if (m_trusted_fd >= 0) {
        ::shutdown(m_trusted_fd, SHUT_RDWR);
        ::close(m_trusted_fd);
        m_trusted_fd = -1;
    }
    if (m_udp_thread.joinable()) m_udp_thread.join();
    if (m_tcp_thread.joinable()) m_tcp_thread.join();
    if (m_trusted_thread.joinable()) m_trusted_thread.join();
    {
        std::lock_guard<std::mutex> lock(m_remote_type_mutex);
        m_allowed_remote_type_sessions.clear();
    }
    cleanup_tls();
}

std::vector<PeerInfo> SyncEngine::get_trusted_peers() {
    std::lock_guard<std::mutex> lock(m_peers_mutex);
    std::vector<PeerInfo> res;
    res.reserve(m_trusted_map.size());
    for (const auto& [fp, tp] : m_trusted_map) {
        auto oit = m_online_trusted.find(fp);
        if (oit != m_online_trusted.end() && oit->second.online) {
            res.push_back(oit->second);
        } else {
            PeerInfo off;
            off.session_id = "trusted_" + tp.device_id;
            off.device_id = tp.device_id;
            off.identity_fp = fp;
            off.alias = tp.name;
            off.platform = tp.platform;
            off.ip = tp.last_ip;
            off.trusted_port = tp.trusted_port;
            off.is_trusted = true;
            off.online = false;
            res.push_back(off);
        }
    }
    std::sort(res.begin(), res.end(), [](const PeerInfo& a, const PeerInfo& b) {
        if (a.online != b.online) return a.online > b.online;
        return a.alias < b.alias;
    });
    return res;
}

std::vector<PeerInfo> SyncEngine::get_nearby_peers() {
    std::lock_guard<std::mutex> lock(m_peers_mutex);
    std::unordered_set<std::string> trusted_ips;
    for (const auto& [fp, online] : m_online_trusted) {
        if (online.online && !online.ip.empty()) {
            trusted_ips.insert(online.ip + ":" + std::to_string(online.trusted_port));
        }
    }
    std::vector<PeerInfo> res;
    for (const auto& [id, peer] : m_nearby_peers) {
        // Hide duplicates that are already verified online in My Devices
        if (trusted_ips.count(peer.ip + ":" + std::to_string(peer.trusted_port)) > 0) continue;
        res.push_back(peer);
    }
    std::sort(res.begin(), res.end(), [](const PeerInfo& a, const PeerInfo& b) {
        return a.alias < b.alias;
    });
    return res;
}

std::vector<PeerInfo> SyncEngine::get_peers() {
    std::vector<PeerInfo> res;
    for (const auto& p : get_trusted_peers()) {
        if (p.online) res.push_back(p);
    }
    for (const auto& p : get_nearby_peers()) {
        res.push_back(p);
    }
    return res;
}

void SyncEngine::trigger_announce() {
    if (!m_running) return;
    if (m_nearby_discoverable.load()) {
        send_udp_announce("ANNOUNCE");
    }
    probe_all_known_trusted_async();
}

void SyncEngine::send_udp_announce(const std::string& type, const std::string& target_ip) {
    if (m_udp_fd < 0) return;

    json::Object obj;
    obj["v"] = 2;
    obj["type"] = type;
    obj["session_id"] = m_session_id;
    obj["alias"] = m_alias;
    obj["platform"] = "linux";
    obj["tcp_port"] = m_actual_tcp_port;
    obj["trusted_port"] = m_actual_trusted_port;
    obj["tls"] = true;
    obj["cert_fp"] = m_cert_fp;
    std::string payload = json::Value(std::move(obj)).dump();

    auto send_to = [&](const sockaddr_in& dst) {
        ::sendto(m_udp_fd, payload.data(), payload.size(), 0,
                 reinterpret_cast<const sockaddr*>(&dst), sizeof(dst));
    };

    if (!target_ip.empty()) {
        sockaddr_in dst{};
        dst.sin_family = AF_INET;
        dst.sin_port = htons(static_cast<uint16_t>(m_udp_port));
        if (inet_pton(AF_INET, target_ip.c_str(), &dst.sin_addr) == 1) {
            send_to(dst);
        }
        return;
    }

    sockaddr_in mcast{};
    mcast.sin_family = AF_INET;
    mcast.sin_port = htons(static_cast<uint16_t>(m_udp_port));
    inet_pton(AF_INET, kMulticastAddr, &mcast.sin_addr);
    send_to(mcast);

    sockaddr_in bcast{};
    bcast.sin_family = AF_INET;
    bcast.sin_port = htons(static_cast<uint16_t>(m_udp_port));
    bcast.sin_addr.s_addr = htonl(INADDR_BROADCAST);
    send_to(bcast);

    struct ifaddrs* ifaddr = nullptr;
    if (getifaddrs(&ifaddr) == 0 && ifaddr) {
        for (struct ifaddrs* ifa = ifaddr; ifa != nullptr; ifa = ifa->ifa_next) {
            if (!ifa->ifa_addr || ifa->ifa_addr->sa_family != AF_INET) continue;
            if (!ifa->ifa_broadaddr) continue;
            sockaddr_in dst = *reinterpret_cast<sockaddr_in*>(ifa->ifa_broadaddr);
            dst.sin_port = htons(static_cast<uint16_t>(m_udp_port));
            send_to(dst);
        }
        freeifaddrs(ifaddr);
    }
}

void SyncEngine::probe_all_known_trusted_async() {
    std::vector<TrustedPeer> targets;
    {
        std::lock_guard<std::mutex> lock(m_peers_mutex);
        for (const auto& [fp, tp] : m_trusted_map) {
            if (!tp.last_ip.empty() && tp.trusted_port > 0) {
                targets.push_back(tp);
            }
        }
    }
    for (const auto& tp : targets) {
        std::thread([this, tp]() {
            if (!m_running) return;
            TlsConn conn = connect_tls_trusted_raw(tp.last_ip, tp.trusted_port, tp.cert_fp, 2500);
            if (!conn.valid()) return;
            json::Object req{{"type", "PING"}, {"device_name", m_device_name}};
            if (send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
                uint8_t rt = 0;
                std::string resp;
                if (recv_frame(conn, rt, resp)) {
                    update_trusted_peer_endpoint(tp.cert_fp, tp.last_ip, tp.trusted_port);
                }
            }
            close_tls(conn);
        }).detach();
    }
}

void SyncEngine::probe_trusted_endpoint_async(const std::string& ip, int trusted_port) {
    if (ip.empty() || trusted_port <= 0) return;
    {
        std::lock_guard<std::mutex> lock(m_peers_mutex);
        if (m_trusted_map.empty()) return;
    }
    std::string key = ip + ":" + std::to_string(trusted_port);
    int64_t now = now_ms();
    {
        std::lock_guard<std::mutex> lock(m_probe_mutex);
        auto it = m_last_probe_ms.find(key);
        if (it != m_last_probe_ms.end() && now - it->second < kProbeCooldownMs) {
            return;
        }
        m_last_probe_ms[key] = now;
    }

    std::thread([this, ip, trusted_port]() {
        if (!m_running) return;
        // Try mTLS handshake; server checks our cert against its trusted list, we check server's cert against ours.
        TlsConn conn = connect_tls_trusted_raw(ip, trusted_port, "", 2500);
        if (!conn.valid()) return;
        json::Object req{{"type", "PING"}, {"device_name", m_device_name}};
        if (send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
            uint8_t rt = 0;
            std::string resp;
            if (recv_frame(conn, rt, resp)) {
                update_trusted_peer_endpoint(conn.peer_cert_fp, ip, trusted_port);
            }
        }
        close_tls(conn);
    }).detach();
}

void SyncEngine::prune_expired_peers() {
    int64_t now = now_ms();
    bool changed = false;
    {
        std::lock_guard<std::mutex> lock(m_peers_mutex);
        for (auto it = m_nearby_peers.begin(); it != m_nearby_peers.end();) {
            if (now - it->second.last_seen_ms > kPeerTtlMs) {
                it = m_nearby_peers.erase(it);
                changed = true;
            } else {
                ++it;
            }
        }
        for (auto& [fp, tp] : m_online_trusted) {
            if (tp.online && now - tp.last_seen_ms > kTrustedOnlineTtlMs) {
                tp.online = false;
                changed = true;
            }
        }
    }
    if (changed && m_callbacks.on_peers_changed) {
        m_callbacks.on_peers_changed();
    }
}

void SyncEngine::udp_loop() {
    int64_t last_announce = 0;
    int64_t last_trusted_ping = 0;
    char buf[4096];

    while (m_running) {
        int64_t now = now_ms();
        if (now - last_announce >= kAnnounceIntervalMs) {
            if (m_nearby_discoverable.load()) {
                send_udp_announce("ANNOUNCE");
            }
            prune_expired_peers();
            last_announce = now;
        }
        if (now - last_trusted_ping >= 10000) {
            probe_all_known_trusted_async();
            last_trusted_ping = now;
        }

        pollfd pfd{};
        pfd.fd = m_udp_fd;
        pfd.events = POLLIN;
        int ret = ::poll(&pfd, 1, 250);
        if (ret <= 0) continue;

        sockaddr_in src{};
        socklen_t src_len = sizeof(src);
        ssize_t n = ::recvfrom(m_udp_fd, buf, sizeof(buf) - 1, 0,
                               reinterpret_cast<sockaddr*>(&src), &src_len);
        if (n <= 0) continue;
        buf[n] = '\0';

        char ip_str[INET_ADDRSTRLEN] = {};
        inet_ntop(AF_INET, &src.sin_addr, ip_str, sizeof(ip_str));

        json::Value doc;
        if (!json::parse(std::string(buf, static_cast<size_t>(n)), doc) || !doc.is_object()) {
            continue;
        }

        std::string sid = doc.get("session_id").as_string();
        if (sid.empty() || sid == m_session_id) continue;

        std::string msg_type = doc.get("type").as_string();
        if (msg_type == "BYE") {
            bool removed = false;
            {
                std::lock_guard<std::mutex> lock(m_peers_mutex);
                removed = m_nearby_peers.erase(sid) > 0;
            }
            if (removed && m_callbacks.on_peers_changed) {
                m_callbacks.on_peers_changed();
            }
            continue;
        }

        if (msg_type == "ANNOUNCE") {
            PeerInfo peer;
            peer.session_id = sid;
            peer.alias = doc.get("alias").as_string(ip_str);
            peer.platform = doc.get("platform").as_string("unknown");
            peer.ip = ip_str;
            peer.tcp_port = static_cast<int>(doc.get("tcp_port").as_int(53319));
            peer.trusted_port = static_cast<int>(doc.get("trusted_port").as_int(0));
            peer.cert_fp = to_lower_hex(doc.get("cert_fp").as_string());
            peer.is_trusted = false;
            peer.online = true;
            peer.last_seen_ms = now_ms();

            // Fail closed on empty cert_fp
            if (peer.cert_fp.empty()) continue;

            bool is_new_or_changed = false;
            {
                std::lock_guard<std::mutex> lock(m_peers_mutex);
                auto it = m_nearby_peers.find(sid);
                if (it == m_nearby_peers.end() || it->second.ip != peer.ip ||
                    it->second.tcp_port != peer.tcp_port || it->second.cert_fp != peer.cert_fp ||
                    it->second.trusted_port != peer.trusted_port) {
                    is_new_or_changed = true;
                }
                m_nearby_peers[sid] = peer;
            }
            if (peer.trusted_port > 0) {
                probe_trusted_endpoint_async(peer.ip, peer.trusted_port);
            }
            if (is_new_or_changed) {
                if (m_nearby_discoverable.load()) {
                    send_udp_announce("ANNOUNCE", peer.ip);
                }
                if (m_callbacks.on_peers_changed) {
                    m_callbacks.on_peers_changed();
                }
            }
        }
    }
}

void SyncEngine::tcp_accept_loop() {
    while (m_running) {
        pollfd pfd{};
        pfd.fd = m_tcp_fd;
        pfd.events = POLLIN;
        int ret = ::poll(&pfd, 1, 250);
        if (ret <= 0) continue;

        sockaddr_in cli{};
        socklen_t cli_len = sizeof(cli);
        int client_fd = ::accept(m_tcp_fd, reinterpret_cast<sockaddr*>(&cli), &cli_len);
        if (client_fd < 0) continue;

        char ip_str[INET_ADDRSTRLEN] = {};
        inet_ntop(AF_INET, &cli.sin_addr, ip_str, sizeof(ip_str));

        std::thread(&SyncEngine::handle_nearby_client, this, client_fd, std::string(ip_str)).detach();
    }
}

void SyncEngine::trusted_accept_loop() {
    while (m_running) {
        pollfd pfd{};
        pfd.fd = m_trusted_fd;
        pfd.events = POLLIN;
        int ret = ::poll(&pfd, 1, 250);
        if (ret <= 0) continue;

        sockaddr_in cli{};
        socklen_t cli_len = sizeof(cli);
        int client_fd = ::accept(m_trusted_fd, reinterpret_cast<sockaddr*>(&cli), &cli_len);
        if (client_fd < 0) continue;

        char ip_str[INET_ADDRSTRLEN] = {};
        inet_ntop(AF_INET, &cli.sin_addr, ip_str, sizeof(ip_str));

        std::thread(&SyncEngine::handle_trusted_client, this, client_fd, std::string(ip_str)).detach();
    }
}

void SyncEngine::handle_nearby_client(int client_fd, std::string peer_ip) {
    timeval tv{};
    tv.tv_sec = 65;
    tv.tv_usec = 0;
    ::setsockopt(client_fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    ::setsockopt(client_fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    SSL_CTX* server_ctx = static_cast<SSL_CTX*>(m_ssl_nearby_server_ctx);
    if (!server_ctx) {
        ::close(client_fd);
        return;
    }
    SSL* ssl = SSL_new(server_ctx);
    if (!ssl) {
        ::close(client_fd);
        return;
    }
    SSL_set_fd(ssl, client_fd);
    if (SSL_accept(ssl) != 1) {
        SSL_free(ssl);
        ::close(client_fd);
        return;
    }
    TlsConn conn{client_fd, ssl, ""};

    uint8_t frame_type = 0;
    std::string payload;
    if (!recv_frame(conn, frame_type, payload) || frame_type != kFrameJson) {
        close_tls(conn);
        return;
    }

    json::Value req;
    if (!json::parse(payload, req) || !req.is_object()) {
        close_tls(conn);
        return;
    }

    std::string type = req.get("type").as_string();
    std::string peer_alias = req.get("alias").as_string(peer_ip);

    if (type == "CHAT_MSG") {
        std::string text = req.get("text").as_string();
        std::string scope = req.get("scope").as_string("public");
        if (m_callbacks.on_chat_received && !text.empty()) {
            m_callbacks.on_chat_received(peer_alias, scope, text, false);
        }
        json::Object ack{{"type", "ACK"}, {"ok", true}};
        send_frame(conn, kFrameJson, json::Value(std::move(ack)).dump());
    } else if (type == "FILE_SEND") {
        std::string tid = req.get("transfer_id").as_string();
        std::string scope = req.get("scope").as_string("public");
        std::string raw_name = req.get("filename").as_string();
        uint64_t total_size = static_cast<uint64_t>(std::max<int64_t>(0, req.get("size").as_int(0)));
        handle_incoming_file(conn, peer_alias, tid, scope, raw_name, total_size, false);
    } else if (type == "PAIR_REQ") {
        handle_pair_req(conn, peer_ip, payload);
    } else if (type == "CLIPBOARD_SYNC" || type == "APP_LIST_REQ" || type == "APP_LAUNCH" || type == "REMOTE_TYPE") {
        // Strictly reject privileged RPCs on the untrusted Nearby listener!
        json::Object err{{"type", "ERROR"}, {"ok", false}, {"error", "Pairing required (use trusted mTLS channel)"}};
        send_frame(conn, kFrameJson, json::Value(std::move(err)).dump());
        if (m_callbacks.on_log) {
            m_callbacks.on_log("Blocked unpaired " + type + " from " + peer_alias);
        }
    }

    close_tls(conn);
}

void SyncEngine::handle_trusted_client(int client_fd, std::string peer_ip) {
    timeval tv{};
    tv.tv_sec = 30;
    tv.tv_usec = 0;
    ::setsockopt(client_fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    ::setsockopt(client_fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    SSL_CTX* server_ctx = static_cast<SSL_CTX*>(m_ssl_trusted_server_ctx);
    if (!server_ctx) {
        ::close(client_fd);
        return;
    }
    SSL* ssl = SSL_new(server_ctx);
    if (!ssl) {
        ::close(client_fd);
        return;
    }
    SSL_set_ex_data(ssl, get_ssl_engine_ex_idx(), this);
    SSL_set_fd(ssl, client_fd);
    if (SSL_accept(ssl) != 1) {
        SSL_free(ssl);
        ::close(client_fd);
        return;
    }

    // Strictly verify client cert fingerprint against trusted_peers registry!
    X509* peer_cert = SSL_get1_peer_certificate(ssl);
    std::string client_fp = x509_sha256_hex(peer_cert);
    if (peer_cert) X509_free(peer_cert);

    TrustedPeer tp;
    if (!find_trusted_peer_by_fp(client_fp, tp)) {
        SSL_shutdown(ssl);
        SSL_free(ssl);
        ::close(client_fd);
        return;
    }

    update_trusted_peer_endpoint(client_fp, peer_ip, tp.trusted_port);
    TlsConn conn{client_fd, ssl, client_fp};

    uint8_t frame_type = 0;
    std::string payload;
    if (!recv_frame(conn, frame_type, payload) || frame_type != kFrameJson) {
        close_tls(conn);
        return;
    }

    json::Value req;
    if (!json::parse(payload, req) || !req.is_object()) {
        close_tls(conn);
        return;
    }

    std::string type = req.get("type").as_string();
    // Always use the verified trusted peer name from the mTLS cert registry, never self-reported JSON alias!
    std::string peer_label = tp.name;

    if (type == "PING") {
        json::Object pong{{"type", "PONG"}, {"ok", true}, {"device_name", m_device_name}};
        send_frame(conn, kFrameJson, json::Value(std::move(pong)).dump());
    } else if (type == "CHAT_MSG") {
        std::string text = req.get("text").as_string();
        if (m_callbacks.on_chat_received && !text.empty()) {
            m_callbacks.on_chat_received(peer_label, "private", text, true);
        }
        json::Object ack{{"type", "ACK"}, {"ok", true}};
        send_frame(conn, kFrameJson, json::Value(std::move(ack)).dump());
    } else if (type == "CLIPBOARD_SYNC") {
        std::string origin_id = req.get("origin_id").as_string();
        std::string hash = req.get("hash").as_string();
        std::string text = req.get("text").as_string();
        if (origin_id != m_device_id && m_callbacks.on_clipboard_received) {
            m_callbacks.on_clipboard_received(peer_label, origin_id, hash, text);
        }
        json::Object ack{{"type", "ACK"}, {"ok", true}};
        send_frame(conn, kFrameJson, json::Value(std::move(ack)).dump());
    } else if (type == "APP_LIST_REQ") {
        const auto& apps = miqu::AppManager::get()->get_installed_apps();
        json::Array arr;
        for (const auto& a : apps) {
            if (a.no_display || a.name.empty() || a.id.empty()) continue;
            json::Object item;
            item["id"] = a.id;
            item["name"] = a.name;
            arr.push_back(json::Value(std::move(item)));
        }
        json::Object resp;
        resp["type"] = "APP_LIST_RESP";
        resp["session_id"] = m_device_id;
        resp["apps"] = json::Value(std::move(arr));
        send_frame(conn, kFrameJson, json::Value(std::move(resp)).dump());
    } else if (type == "APP_LAUNCH") {
        std::string app_id = req.get("app_id").as_string();
        bool launched = false;
        std::string err;
        const auto& apps = miqu::AppManager::get()->get_installed_apps();
        for (const auto& a : apps) {
            if (a.id == app_id) {
                miqu::AppManager::launch(a);
                launched = true;
                break;
            }
        }
        if (!launched) err = "App not found: " + app_id;
        json::Object resp{{"type", "APP_LAUNCH_RESP"}, {"ok", launched}, {"error", err}};
        send_frame(conn, kFrameJson, json::Value(std::move(resp)).dump());
        if (m_callbacks.on_log) {
            m_callbacks.on_log(launched ? ("Remote launch by " + peer_label + ": " + app_id)
                                        : ("Failed remote launch: " + app_id));
        }
    } else if (type == "REMOTE_TYPE") {
        // Trusted mTLS peers type seamlessly without session nag prompt!
        std::string text = req.get("text").as_string();
        std::string preview = text.size() > 48 ? text.substr(0, 48) + "..." : text;
        std::string err;
        bool typed = inject_text_linux(text, err);
        json::Object resp{{"type", "REMOTE_TYPE_RESP"}, {"ok", typed}, {"error", err}};
        send_frame(conn, kFrameJson, json::Value(std::move(resp)).dump());
        if (m_callbacks.on_log) {
            m_callbacks.on_log(typed ? ("Remote type from " + peer_label + ": " + preview)
                                     : ("Remote type failed (" + err + ")"));
        }
    } else if (type == "FILE_SEND") {
        std::string tid = req.get("transfer_id").as_string();
        std::string scope = "private";
        std::string raw_name = req.get("filename").as_string();
        uint64_t total_size = static_cast<uint64_t>(std::max<int64_t>(0, req.get("size").as_int(0)));
        handle_incoming_file(conn, peer_label, tid, scope, raw_name, total_size, true);
    }

    close_tls(conn);
}

void SyncEngine::handle_incoming_file(const TlsConn& conn, const std::string& peer_alias, const std::string& tid,
                                      const std::string& scope, const std::string& raw_filename,
                                      uint64_t total_size, bool is_trusted) {
    std::string filename = sanitize_filename(raw_filename);

    // Nearby transfers prompt user unless trusted mTLS
    if (!is_trusted && m_callbacks.on_confirm_incoming_file) {
        std::lock_guard<std::mutex> lock(m_file_prompt_mutex);
        bool accepted = m_callbacks.on_confirm_incoming_file(peer_alias, filename, total_size);
        if (!accepted) {
            json::Object rej{{"type", "FILE_REJECT"}, {"transfer_id", tid}, {"error", "Declined by recipient"}};
            send_frame(conn, kFrameJson, json::Value(std::move(rej)).dump());
            if (m_callbacks.on_log) {
                m_callbacks.on_log("Declined " + filename + " from " + peer_alias);
            }
            return;
        }
    } else if (!is_trusted && !m_auto_accept_files.load()) {
        json::Object rej{{"type", "FILE_REJECT"}, {"transfer_id", tid}, {"error", "Recipient requires pairing or approval"}};
        send_frame(conn, kFrameJson, json::Value(std::move(rej)).dump());
        return;
    }

    std::error_code ec;
    fs::create_directories(m_download_dir, ec);
    if (ec) {
        json::Object rej{{"type", "FILE_REJECT"}, {"transfer_id", tid}, {"error", ec.message()}};
        send_frame(conn, kFrameJson, json::Value(std::move(rej)).dump());
        return;
    }

    std::string dest_path = make_unique_path(m_download_dir, filename);
    std::ofstream ofs(dest_path, std::ios::binary);
    if (!ofs.is_open()) {
        json::Object rej{{"type", "FILE_REJECT"}, {"transfer_id", tid}, {"error", "Cannot open destination"}};
        send_frame(conn, kFrameJson, json::Value(std::move(rej)).dump());
        return;
    }

    json::Object acc{{"type", "FILE_ACCEPT"}, {"transfer_id", tid}};
    if (!send_frame(conn, kFrameJson, json::Value(std::move(acc)).dump())) {
        return;
    }

    SSL* ssl = static_cast<SSL*>(conn.ssl);
    std::vector<char> chunk(65536);
    uint64_t received = 0;
    bool ok = true;
    while (received < total_size) {
        size_t to_read = static_cast<size_t>(std::min<uint64_t>(chunk.size(), total_size - received));
        int r = SSL_read(ssl, chunk.data(), static_cast<int>(to_read));
        if (r <= 0) {
            int err = SSL_get_error(ssl, r);
            if (err == SSL_ERROR_SYSCALL && errno == EINTR) continue;
            ok = false;
            break;
        }
        ofs.write(chunk.data(), r);
        if (!ofs) {
            ok = false;
            break;
        }
        received += static_cast<uint64_t>(r);
        if (m_callbacks.on_file_progress) {
            m_callbacks.on_file_progress(filename, peer_alias, scope, received, total_size, false, false, true, is_trusted);
        }
    }
    ofs.close();

    json::Object done{{"type", "FILE_DONE"}, {"transfer_id", tid}, {"ok", ok}};
    send_frame(conn, kFrameJson, json::Value(std::move(done)).dump());
    if (m_callbacks.on_file_progress) {
        m_callbacks.on_file_progress(filename, peer_alias, scope, received, total_size, false, true, ok, is_trusted);
    }
    if (m_callbacks.on_log) {
        m_callbacks.on_log(ok ? ("Received " + filename + " from " + peer_alias + " -> " + dest_path)
                              : ("Failed receiving " + filename + " from " + peer_alias));
    }
}

void SyncEngine::handle_pair_req(const TlsConn& conn, const std::string& peer_ip, const std::string& req_json) {
    json::Value req;
    if (!json::parse(req_json, req) || !req.is_object()) return;

    std::string nonce_a = to_lower_hex(req.get("nonce_a").as_string());
    std::string cert_a_b64 = req.get("cert_a").as_string();
    std::string name_a = req.get("name_a").as_string(peer_ip);
    std::string platform_a = req.get("platform").as_string("unknown");
    int trusted_port_a = static_cast<int>(req.get("trusted_port").as_int(53320));

    if (nonce_a.size() < 32 || cert_a_b64.empty()) {
        json::Object err{{"type", "PAIR_RESULT"}, {"accepted", false}, {"error", "Invalid pairing request"}};
        send_frame(conn, kFrameJson, json::Value(std::move(err)).dump());
        return;
    }

    // Parse cert_a to get fp_a
    std::vector<unsigned char> cert_a_der;
    if (!base64_decode(cert_a_b64, cert_a_der) || cert_a_der.empty()) {
        json::Object err{{"type", "PAIR_RESULT"}, {"accepted", false}, {"error", "Invalid certificate"}};
        send_frame(conn, kFrameJson, json::Value(std::move(err)).dump());
        return;
    }
    const unsigned char* cp = cert_a_der.data();
    X509* cert_a = d2i_X509(nullptr, &cp, static_cast<long>(cert_a_der.size()));
    if (!cert_a) {
        json::Object err{{"type", "PAIR_RESULT"}, {"accepted", false}, {"error", "Malformed certificate"}};
        send_frame(conn, kFrameJson, json::Value(std::move(err)).dump());
        return;
    }
    std::string fp_a = x509_sha256_hex(cert_a);
    X509_free(cert_a);

    if (fp_a.empty() || fp_a == m_identity_fp) {
        json::Object err{{"type", "PAIR_RESULT"}, {"accepted", false}, {"error", "Invalid peer identity"}};
        send_frame(conn, kFrameJson, json::Value(std::move(err)).dump());
        return;
    }

    std::string nonce_b = random_hex(32);
    std::string transcript = make_pair_transcript(fp_a, m_identity_fp, nonce_a, nonce_b);
    std::string sig_b_b64;
    if (!sign_transcript(transcript, sig_b_b64)) {
        json::Object err{{"type", "PAIR_RESULT"}, {"accepted", false}, {"error", "Failed to sign challenge"}};
        send_frame(conn, kFrameJson, json::Value(std::move(err)).dump());
        return;
    }

    json::Object chal;
    chal["type"] = "PAIR_CHALLENGE";
    chal["nonce_b"] = nonce_b;
    chal["cert_b"] = m_identity_der_b64;
    chal["name_b"] = m_device_name;
    chal["platform"] = "linux";
    chal["trusted_port"] = m_actual_trusted_port;
    chal["sig_b"] = sig_b_b64;
    if (!send_frame(conn, kFrameJson, json::Value(std::move(chal)).dump())) return;

    uint8_t ft = 0;
    std::string prove_str;
    if (!recv_frame(conn, ft, prove_str) || ft != kFrameJson) return;
    json::Value prove;
    if (!json::parse(prove_str, prove) || prove.get("type").as_string() != "PAIR_PROVE") return;

    std::string sig_a_b64 = prove.get("sig_a").as_string();
    std::string verified_fp;
    std::string verify_err;
    if (!verify_cert_sig(cert_a_b64, transcript, sig_a_b64, verified_fp, verify_err) || verified_fp != fp_a) {
        json::Object err{{"type", "PAIR_RESULT"}, {"accepted", false}, {"error", verify_err.empty() ? "Signature mismatch" : verify_err}};
        send_frame(conn, kFrameJson, json::Value(std::move(err)).dump());
        return;
    }

    std::string sas_code = compute_sas_code(fp_a, m_identity_fp, nonce_a, nonce_b);
    bool user_accepted = false;
    if (m_callbacks.on_confirm_pair) {
        std::lock_guard<std::mutex> lock(m_pair_prompt_mutex);
        user_accepted = m_callbacks.on_confirm_pair(name_a, platform_a, sas_code, fp_a);
    }

    // Receive peer's decision as well
    bool peer_accepted = false;
    std::string conf_str;
    if (recv_frame(conn, ft, conf_str) && ft == kFrameJson) {
        json::Value conf;
        if (json::parse(conf_str, conf) && conf.get("type").as_string() == "PAIR_CONFIRM") {
            peer_accepted = conf.get("accepted").as_bool(false);
        }
    }

    bool both_ok = user_accepted && peer_accepted;
    json::Object res;
    res["type"] = "PAIR_RESULT";
    res["accepted"] = user_accepted;
    send_frame(conn, kFrameJson, json::Value(std::move(res)).dump());

    if (both_ok) {
        TrustedPeer tp;
        tp.device_id = "dev_" + fp_a.substr(0, 12);
        tp.name = name_a;
        tp.platform = platform_a;
        tp.cert_fp = fp_a;
        tp.last_ip = peer_ip;
        tp.trusted_port = trusted_port_a;
        tp.paired_at_ms = wall_ms();
        upsert_trusted_peer(tp);
        if (m_callbacks.on_log) {
            m_callbacks.on_log("Paired with " + name_a + " (mTLS enabled)");
        }
    } else if (m_callbacks.on_log) {
        m_callbacks.on_log("Pairing cancelled with " + name_a);
    }
}

bool SyncEngine::pair_with_peer(const PeerInfo& peer, std::string& out_error) {
    if (peer.cert_fp.empty()) {
        out_error = "Missing peer certificate fingerprint";
        return false;
    }
    TlsConn conn = connect_tls_nearby(peer, 5000);
    if (!conn.valid()) {
        out_error = "Could not connect to " + peer.alias;
        return false;
    }

    timeval tv{};
    tv.tv_sec = 65;
    tv.tv_usec = 0;
    ::setsockopt(conn.fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));

    std::string nonce_a = random_hex(32);
    json::Object req;
    req["type"] = "PAIR_REQ";
    req["nonce_a"] = nonce_a;
    req["cert_a"] = m_identity_der_b64;
    req["name_a"] = m_device_name;
    req["platform"] = "linux";
    req["trusted_port"] = m_actual_trusted_port;
    if (!send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
        close_tls(conn);
        out_error = "Failed to send pair request";
        return false;
    }

    uint8_t ft = 0;
    std::string chal_str;
    if (!recv_frame(conn, ft, chal_str) || ft != kFrameJson) {
        close_tls(conn);
        out_error = "No response from peer";
        return false;
    }
    json::Value chal;
    if (!json::parse(chal_str, chal) || chal.get("type").as_string() != "PAIR_CHALLENGE") {
        close_tls(conn);
        out_error = chal.get("error").as_string("Peer rejected pairing request");
        return false;
    }

    std::string nonce_b = to_lower_hex(chal.get("nonce_b").as_string());
    std::string cert_b_b64 = chal.get("cert_b").as_string();
    std::string name_b = chal.get("name_b").as_string(peer.alias);
    std::string platform_b = chal.get("platform").as_string(peer.platform);
    int trusted_port_b = static_cast<int>(chal.get("trusted_port").as_int(53320));
    std::string sig_b_b64 = chal.get("sig_b").as_string();

    // Parse fp_b first to build transcript
    std::vector<unsigned char> cert_b_der;
    if (!base64_decode(cert_b_b64, cert_b_der) || cert_b_der.empty()) {
        close_tls(conn);
        out_error = "Invalid peer certificate";
        return false;
    }
    const unsigned char* cp = cert_b_der.data();
    X509* cert_b = d2i_X509(nullptr, &cp, static_cast<long>(cert_b_der.size()));
    if (!cert_b) {
        close_tls(conn);
        out_error = "Malformed peer certificate";
        return false;
    }
    std::string fp_b = x509_sha256_hex(cert_b);
    X509_free(cert_b);

    if (fp_b.empty() || fp_b == m_identity_fp) {
        close_tls(conn);
        out_error = "Invalid peer identity";
        return false;
    }

    std::string transcript = make_pair_transcript(m_identity_fp, fp_b, nonce_a, nonce_b);
    std::string verified_fp;
    if (!verify_cert_sig(cert_b_b64, transcript, sig_b_b64, verified_fp, out_error) || verified_fp != fp_b) {
        close_tls(conn);
        if (out_error.empty()) out_error = "Peer signature mismatch";
        return false;
    }

    std::string sig_a_b64;
    if (!sign_transcript(transcript, sig_a_b64)) {
        close_tls(conn);
        out_error = "Failed to sign transcript";
        return false;
    }
    json::Object prove{{"type", "PAIR_PROVE"}, {"sig_a", sig_a_b64}};
    if (!send_frame(conn, kFrameJson, json::Value(std::move(prove)).dump())) {
        close_tls(conn);
        out_error = "Failed to send proof";
        return false;
    }

    std::string sas_code = compute_sas_code(m_identity_fp, fp_b, nonce_a, nonce_b);
    bool user_accepted = false;
    if (m_callbacks.on_confirm_pair) {
        std::lock_guard<std::mutex> lock(m_pair_prompt_mutex);
        user_accepted = m_callbacks.on_confirm_pair(name_b, platform_b, sas_code, fp_b);
    }

    json::Object conf{{"type", "PAIR_CONFIRM"}, {"accepted", user_accepted}};
    send_frame(conn, kFrameJson, json::Value(std::move(conf)).dump());

    bool peer_accepted = false;
    std::string res_str;
    if (recv_frame(conn, ft, res_str) && ft == kFrameJson) {
        json::Value res;
        if (json::parse(res_str, res) && res.get("type").as_string() == "PAIR_RESULT") {
            peer_accepted = res.get("accepted").as_bool(false);
        }
    }
    close_tls(conn);

    if (user_accepted && peer_accepted) {
        TrustedPeer tp;
        tp.device_id = "dev_" + fp_b.substr(0, 12);
        tp.name = name_b;
        tp.platform = platform_b;
        tp.cert_fp = fp_b;
        tp.last_ip = peer.ip;
        tp.trusted_port = trusted_port_b;
        tp.paired_at_ms = wall_ms();
        upsert_trusted_peer(tp);
        if (m_callbacks.on_log) {
            m_callbacks.on_log("Paired with " + name_b + " (mTLS enabled)");
        }
        return true;
    }
    out_error = user_accepted ? "Peer declined pairing" : "Pairing cancelled";
    return false;
}

bool SyncEngine::send_all(const TlsConn& conn, const void* data, size_t len) {
    if (!conn.valid()) return false;
    SSL* ssl = static_cast<SSL*>(conn.ssl);
    const char* p = static_cast<const char*>(data);
    size_t sent = 0;
    while (sent < len) {
        int chunk = static_cast<int>(std::min<size_t>(len - sent, 1024 * 1024));
        int n = SSL_write(ssl, p + sent, chunk);
        if (n <= 0) {
            int err = SSL_get_error(ssl, n);
            if (err == SSL_ERROR_SYSCALL && errno == EINTR) continue;
            return false;
        }
        sent += static_cast<size_t>(n);
    }
    return true;
}

bool SyncEngine::recv_exact(const TlsConn& conn, void* data, size_t len) {
    if (!conn.valid()) return false;
    SSL* ssl = static_cast<SSL*>(conn.ssl);
    char* p = static_cast<char*>(data);
    size_t got = 0;
    while (got < len) {
        int chunk = static_cast<int>(std::min<size_t>(len - got, 1024 * 1024));
        int n = SSL_read(ssl, p + got, chunk);
        if (n <= 0) {
            int err = SSL_get_error(ssl, n);
            if (err == SSL_ERROR_SYSCALL && errno == EINTR) continue;
            return false;
        }
        got += static_cast<size_t>(n);
    }
    return true;
}

bool SyncEngine::send_frame(const TlsConn& conn, uint8_t frame_type, const std::string& payload) {
    uint32_t net_len = htonl(static_cast<uint32_t>(payload.size()));
    uint8_t header[5];
    std::memcpy(header, &net_len, 4);
    header[4] = frame_type;
    if (!send_all(conn, header, 5)) return false;
    if (!payload.empty() && !send_all(conn, payload.data(), payload.size())) return false;
    return true;
}

bool SyncEngine::recv_frame(const TlsConn& conn, uint8_t& frame_type, std::string& payload, uint32_t max_len) {
    uint8_t header[5];
    if (!recv_exact(conn, header, 5)) return false;
    uint32_t net_len = 0;
    std::memcpy(&net_len, header, 4);
    uint32_t len = ntohl(net_len);
    frame_type = header[4];
    if (len > max_len) return false;
    payload.resize(len);
    if (len > 0 && !recv_exact(conn, payload.data(), len)) return false;
    return true;
}

void SyncEngine::close_tls(TlsConn& conn) {
    if (conn.ssl) {
        SSL* ssl = static_cast<SSL*>(conn.ssl);
        SSL_shutdown(ssl);
        SSL_free(ssl);
        conn.ssl = nullptr;
    }
    if (conn.fd >= 0) {
        ::close(conn.fd);
        conn.fd = -1;
    }
}

SyncEngine::TlsConn SyncEngine::connect_tls_nearby(const PeerInfo& peer, int timeout_ms) {
    // Fail closed if certificate fingerprint is missing!
    if (peer.cert_fp.empty()) return {};
    SSL_CTX* client_ctx = static_cast<SSL_CTX*>(m_ssl_nearby_client_ctx);
    if (!client_ctx) return {};

    int fd = connect_tcp(peer.ip, peer.tcp_port, timeout_ms);
    if (fd < 0) return {};

    SSL* ssl = SSL_new(client_ctx);
    if (!ssl) {
        ::close(fd);
        return {};
    }
    SSL_set_fd(ssl, fd);
    if (SSL_connect(ssl) != 1) {
        SSL_free(ssl);
        ::close(fd);
        return {};
    }

    X509* cert = SSL_get1_peer_certificate(ssl);
    std::string actual_fp = to_lower_hex(x509_sha256_hex(cert));
    if (cert) X509_free(cert);
    if (actual_fp != to_lower_hex(peer.cert_fp)) {
        if (m_callbacks.on_log) {
            m_callbacks.on_log("TLS fingerprint mismatch for " + peer.alias);
        }
        SSL_shutdown(ssl);
        SSL_free(ssl);
        ::close(fd);
        return {};
    }

    return TlsConn{fd, ssl, actual_fp};
}

SyncEngine::TlsConn SyncEngine::connect_tls_trusted_raw(const std::string& ip, int port,
                                                        const std::string& expected_fp, int timeout_ms) {
    if (ip.empty() || port <= 0) return {};
    SSL_CTX* client_ctx = static_cast<SSL_CTX*>(m_ssl_trusted_client_ctx);
    if (!client_ctx) return {};

    int fd = connect_tcp(ip, port, timeout_ms);
    if (fd < 0) return {};

    SSL* ssl = SSL_new(client_ctx);
    if (!ssl) {
        ::close(fd);
        return {};
    }
    SSL_set_fd(ssl, fd);
    if (SSL_connect(ssl) != 1) {
        SSL_free(ssl);
        ::close(fd);
        return {};
    }

    X509* cert = SSL_get1_peer_certificate(ssl);
    std::string actual_fp = to_lower_hex(x509_sha256_hex(cert));
    if (cert) X509_free(cert);

    bool ok = false;
    if (!expected_fp.empty()) {
        ok = (actual_fp == to_lower_hex(expected_fp));
    } else {
        ok = is_cert_fp_trusted(actual_fp);
    }
    if (!ok) {
        SSL_shutdown(ssl);
        SSL_free(ssl);
        ::close(fd);
        return {};
    }

    return TlsConn{fd, ssl, actual_fp};
}

SyncEngine::TlsConn SyncEngine::connect_tls_trusted(const PeerInfo& peer, int timeout_ms) {
    if (!peer.is_trusted || peer.identity_fp.empty()) return {};
    return connect_tls_trusted_raw(peer.ip, peer.trusted_port, peer.identity_fp, timeout_ms);
}

int SyncEngine::connect_tcp(const std::string& ip, int port, int timeout_ms) {
    int fd = ::socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return -1;

    timeval tv{};
    tv.tv_sec = timeout_ms / 1000;
    tv.tv_usec = (timeout_ms % 1000) * 1000;
    ::setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    ::setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(static_cast<uint16_t>(port));
    if (inet_pton(AF_INET, ip.c_str(), &addr.sin_addr) != 1) {
        ::close(fd);
        return -1;
    }

    if (::connect(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

bool SyncEngine::send_chat(const PeerInfo& peer, const std::string& text, const std::string& scope) {
    TlsConn conn = peer.is_trusted ? connect_tls_trusted(peer) : connect_tls_nearby(peer);
    if (!conn.valid()) return false;

    json::Object req;
    req["type"] = "CHAT_MSG";
    req["session_id"] = peer.is_trusted ? m_device_id : m_session_id;
    req["alias"] = peer.is_trusted ? m_device_name : m_alias;
    req["scope"] = peer.is_trusted ? "private" : scope;
    req["text"] = text;
    bool ok = send_frame(conn, kFrameJson, json::Value(std::move(req)).dump());
    if (ok) {
        uint8_t rt = 0;
        std::string resp;
        ok = recv_frame(conn, rt, resp);
    }
    close_tls(conn);
    return ok;
}

int SyncEngine::broadcast_chat_nearby(const std::string& text) {
    auto peers = get_nearby_peers();
    int ok_count = 0;
    for (const auto& peer : peers) {
        if (send_chat(peer, text, "public")) ++ok_count;
    }
    return ok_count;
}

int SyncEngine::broadcast_clipboard(const std::string& text, const std::string& hash) {
    uint64_t seq = ++m_clip_seq;
    auto trusted = get_trusted_peers();
    int sent = 0;
    for (const auto& peer : trusted) {
        if (!peer.online) continue;
        ++sent;
        std::thread([this, peer, text, hash, seq]() {
            TlsConn conn = connect_tls_trusted(peer, 2500);
            if (!conn.valid()) return;
            json::Object req;
            req["type"] = "CLIPBOARD_SYNC";
            req["session_id"] = m_device_id;
            req["alias"] = m_device_name;
            req["origin_id"] = m_device_id;
            req["seq"] = seq;
            req["hash"] = hash;
            req["text"] = text;
            if (send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
                uint8_t rt = 0;
                std::string resp;
                recv_frame(conn, rt, resp);
            }
            close_tls(conn);
        }).detach();
    }
    return sent;
}

bool SyncEngine::fetch_remote_apps(const PeerInfo& peer, std::vector<RemoteAppInfo>& out_apps, std::string& out_error) {
    out_apps.clear();
    if (!peer.is_trusted) {
        out_error = "Pair with " + peer.alias + " first to browse apps";
        return false;
    }
    TlsConn conn = connect_tls_trusted(peer, 5000);
    if (!conn.valid()) {
        out_error = "Could not connect to " + peer.alias + " (mTLS)";
        return false;
    }

    json::Object req{{"type", "APP_LIST_REQ"}, {"session_id", m_device_id}, {"alias", m_device_name}};
    if (!send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
        close_tls(conn);
        out_error = "Failed to send app list request";
        return false;
    }

    uint8_t rt = 0;
    std::string resp_str;
    if (!recv_frame(conn, rt, resp_str)) {
        close_tls(conn);
        out_error = "Failed to read app list response";
        return false;
    }
    close_tls(conn);

    json::Value resp;
    if (!json::parse(resp_str, resp) || !resp.is_object()) {
        out_error = "Invalid app list response";
        return false;
    }
    if (resp.get("type").as_string() == "ERROR") {
        out_error = resp.get("error").as_string("Pairing required");
        return false;
    }
    for (const auto& item : resp.get("apps").as_array()) {
        RemoteAppInfo info;
        info.id = item.get("id").as_string();
        info.name = item.get("name").as_string();
        if (!info.id.empty() && !info.name.empty()) {
            out_apps.push_back(std::move(info));
        }
    }
    return true;
}

bool SyncEngine::launch_remote_app(const PeerInfo& peer, const std::string& app_id, std::string& out_error) {
    if (!peer.is_trusted) {
        out_error = "Pair with " + peer.alias + " first to launch apps";
        return false;
    }
    TlsConn conn = connect_tls_trusted(peer, 4000);
    if (!conn.valid()) {
        out_error = "Could not connect to " + peer.alias + " (mTLS)";
        return false;
    }
    json::Object req{{"type", "APP_LAUNCH"}, {"session_id", m_device_id}, {"alias", m_device_name}, {"app_id", app_id}};
    if (!send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
        close_tls(conn);
        out_error = "Failed to send launch request";
        return false;
    }
    uint8_t rt = 0;
    std::string resp_str;
    if (!recv_frame(conn, rt, resp_str)) {
        close_tls(conn);
        out_error = "No response from peer";
        return false;
    }
    close_tls(conn);

    json::Value resp;
    if (!json::parse(resp_str, resp)) {
        out_error = "Invalid response";
        return false;
    }
    if (!resp.get("ok").as_bool(false)) {
        out_error = resp.get("error").as_string("Launch failed");
        return false;
    }
    return true;
}

bool SyncEngine::send_remote_type(const PeerInfo& peer, const std::string& text, const std::string& scope, std::string& out_error) {
    if (!peer.is_trusted) {
        out_error = "Pair with " + peer.alias + " first to use remote typing";
        return false;
    }
    TlsConn conn = connect_tls_trusted(peer, 4000);
    if (!conn.valid()) {
        out_error = "Could not connect to " + peer.alias + " (mTLS)";
        return false;
    }
    json::Object req{
        {"type", "REMOTE_TYPE"},
        {"session_id", m_device_id},
        {"alias", m_device_name},
        {"scope", "private"},
        {"text", text}
    };
    if (!send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
        close_tls(conn);
        out_error = "Failed to send remote type";
        return false;
    }

    uint8_t rt = 0;
    std::string resp_str;
    if (!recv_frame(conn, rt, resp_str)) {
        close_tls(conn);
        out_error = "No response from peer";
        return false;
    }
    close_tls(conn);

    json::Value resp;
    if (!json::parse(resp_str, resp)) {
        out_error = "Invalid response";
        return false;
    }
    if (!resp.get("ok").as_bool(false)) {
        out_error = resp.get("error").as_string("Remote type failed");
        return false;
    }
    return true;
}

bool SyncEngine::send_file(const PeerInfo& peer, const std::string& local_path, std::string& out_error, const std::string& scope) {
    std::error_code ec;
    if (!fs::exists(local_path, ec) || !fs::is_regular_file(local_path, ec)) {
        out_error = "File does not exist";
        return false;
    }
    uint64_t total_size = fs::file_size(local_path, ec);
    if (ec) {
        out_error = "Cannot read file size";
        return false;
    }
    std::string filename = fs::path(local_path).filename().string();

    std::ifstream ifs(local_path, std::ios::binary);
    if (!ifs.is_open()) {
        out_error = "Cannot open file";
        return false;
    }

    TlsConn conn = peer.is_trusted ? connect_tls_trusted(peer, 10000) : connect_tls_nearby(peer, 10000);
    if (!conn.valid()) {
        out_error = "Connection failed";
        return false;
    }

    // Allow time for Nearby recipient to accept/decline prompt
    if (!peer.is_trusted) {
        timeval rcv_tv{};
        rcv_tv.tv_sec = 65;
        rcv_tv.tv_usec = 0;
        ::setsockopt(conn.fd, SOL_SOCKET, SO_RCVTIMEO, &rcv_tv, sizeof(rcv_tv));
    }

    std::string tid = "tx_" + std::to_string(now_ms());
    json::Object req;
    req["type"] = "FILE_SEND";
    req["transfer_id"] = tid;
    req["session_id"] = peer.is_trusted ? m_device_id : m_session_id;
    req["alias"] = peer.is_trusted ? m_device_name : m_alias;
    req["scope"] = peer.is_trusted ? "private" : scope;
    req["filename"] = filename;
    req["size"] = total_size;

    if (!send_frame(conn, kFrameJson, json::Value(std::move(req)).dump())) {
        close_tls(conn);
        out_error = "Failed to send file offer";
        return false;
    }

    uint8_t rt = 0;
    std::string resp_str;
    if (!recv_frame(conn, rt, resp_str)) {
        close_tls(conn);
        out_error = "Peer did not respond";
        return false;
    }
    json::Value resp;
    if (!json::parse(resp_str, resp) || resp.get("type").as_string() != "FILE_ACCEPT") {
        close_tls(conn);
        out_error = resp.get("error").as_string("Peer rejected transfer");
        return false;
    }

    std::vector<char> chunk(65536);
    uint64_t sent = 0;
    while (ifs) {
        ifs.read(chunk.data(), static_cast<std::streamsize>(chunk.size()));
        std::streamsize got = ifs.gcount();
        if (got <= 0) break;
        if (!send_all(conn, chunk.data(), static_cast<size_t>(got))) {
            close_tls(conn);
            out_error = "Socket write failed";
            return false;
        }
        sent += static_cast<uint64_t>(got);
        if (m_callbacks.on_file_progress) {
            m_callbacks.on_file_progress(filename, peer.alias, scope, sent, total_size, true, false, true, peer.is_trusted);
        }
    }

    uint8_t dt = 0;
    std::string done_str;
    bool ok = recv_frame(conn, dt, done_str);
    close_tls(conn);
    if (ok) {
        json::Value done;
        if (json::parse(done_str, done)) {
            ok = done.get("ok").as_bool(true);
        }
    }
    if (m_callbacks.on_file_progress) {
        m_callbacks.on_file_progress(filename, peer.alias, scope, sent, total_size, true, true, ok, peer.is_trusted);
    }
    if (!ok) out_error = "Transfer verification failed";
    return ok;
}

int SyncEngine::broadcast_file_nearby(const std::string& local_path, std::string& out_error) {
    auto peers = get_nearby_peers();
    int ok_count = 0;
    for (const auto& peer : peers) {
        std::string err;
        if (send_file(peer, local_path, err, "public")) {
            ++ok_count;
        } else if (out_error.empty()) {
            out_error = err;
        }
    }
    return ok_count;
}

} // namespace miqusync
