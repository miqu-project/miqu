#pragma once

#include <miquai/json_mini.hpp>
#include "sync_protocol.hpp"

#include <cstdlib>
#include <string>
#include <unistd.h>

namespace miqusync {
namespace json = miquai::json;
}

namespace miqusync::ipc {

inline std::string get_socket_path() {
    const char* xdg = std::getenv("XDG_RUNTIME_DIR");
    if (xdg && *xdg) {
        return std::string(xdg) + "/miqusync.sock";
    }
    return "/tmp/miqusync-" + std::to_string(static_cast<unsigned long>(::getuid())) + ".sock";
}

inline json::Object peer_to_json(const PeerInfo& p) {
    json::Object o;
    o["session_id"] = p.session_id;
    o["alias"] = p.alias;
    o["platform"] = p.platform;
    o["ip"] = p.ip;
    o["tcp_port"] = p.tcp_port;
    o["trusted_port"] = p.trusted_port;
    o["cert_fp"] = p.cert_fp;
    o["device_id"] = p.device_id;
    o["identity_fp"] = p.identity_fp;
    o["is_trusted"] = p.is_trusted;
    o["online"] = p.online;
    return o;
}

inline PeerInfo peer_from_json(const json::Value& v) {
    PeerInfo p;
    p.session_id = v.get("session_id").as_string();
    p.alias = v.get("alias").as_string();
    p.platform = v.get("platform").as_string("unknown");
    p.ip = v.get("ip").as_string();
    p.tcp_port = static_cast<int>(v.get("tcp_port").as_int(53319));
    p.trusted_port = static_cast<int>(v.get("trusted_port").as_int(53320));
    p.cert_fp = v.get("cert_fp").as_string();
    p.device_id = v.get("device_id").as_string();
    p.identity_fp = v.get("identity_fp").as_string();
    p.is_trusted = v.get("is_trusted").as_bool(false);
    p.online = v.get("online").as_bool(false);
    return p;
}

inline bool write_all_fd(int fd, const char* data, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        ssize_t n = ::write(fd, data + sent, len - sent);
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        sent += static_cast<size_t>(n);
    }
    return true;
}

inline bool send_json_line(int fd, const json::Object& obj) {
    std::string line = json::Value(obj).dump();
    line.push_back('\n');
    return write_all_fd(fd, line.data(), line.size());
}

inline std::string format_sas_code(const std::string& code) {
    if (code.size() == 6) {
        return code.substr(0, 3) + " " + code.substr(3, 3);
    }
    return code;
}

} // namespace miqusync::ipc
