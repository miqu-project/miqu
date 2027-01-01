#include "miquwifi/wifi_nmcli.hpp"

#include <algorithm>
#include <charconv>
#include <cctype>
#include <sstream>
#include <unordered_map>
#include <unordered_set>

namespace miquwifi {

using miquproc::trim_ws;

namespace {

std::string to_lower_copy(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return s;
}

bool is_auth_error(const std::string& stderr_str) {
    std::string low = to_lower_copy(stderr_str);
    return low.find("secrets were required") != std::string::npos ||
           low.find("no-secrets") != std::string::npos ||
           low.find("bad-password") != std::string::npos ||
           low.find("wrong password") != std::string::npos ||
           low.find("password") != std::string::npos ||
           low.find("passphrase") != std::string::npos ||
           low.find("authentication") != std::string::npos ||
           low.find("key-mgmt") != std::string::npos ||
           low.find("802-11-wireless-security") != std::string::npos;
}

std::string freq_mhz_to_band(const std::string& freq_str) {
    int mhz = 0;
    std::from_chars(freq_str.data(), freq_str.data() + freq_str.size(), mhz);
    if (mhz >= 5925) return "6 GHz";
    if (mhz >= 4900) return "5 GHz";
    return "2.4 GHz";
}

} // namespace

ProcessResult exec_capture(const std::vector<std::string>& args) {
    return miquproc::exec_capture(args);
}

std::vector<std::string> split_nmcli_terse(const std::string& line) {
    return miquproc::split_nmcli_terse(line);
}

int parse_nmcli_state_code(const std::string& state_val) {
    try {
        return std::stoi(state_val);
    } catch (...) {
        return -1;
    }
}

std::string find_wifi_interface() {
    auto res = exec_capture({"nmcli", "-t", "-f", "DEVICE,TYPE", "device"});
    std::stringstream ss(res.stdout_str);
    std::string line;
    while (std::getline(ss, line)) {
        auto parts = split_nmcli_terse(line);
        if (parts.size() >= 2 && parts[1] == "wifi") {
            return parts[0];
        }
    }
    return "";
}

bool is_radio_enabled() {
    auto res = exec_capture({"nmcli", "radio", "wifi"});
    return res.stdout_str.find("disabled") == std::string::npos;
}

bool set_radio_enabled(bool enabled) {
    return exec_capture({"nmcli", "radio", "wifi", enabled ? "on" : "off"}).ok();
}

std::string get_active_ssid(const std::string& iface) {
    std::string dev = iface.empty() ? find_wifi_interface() : iface;
    if (dev.empty()) return "";

    auto res = exec_capture({"nmcli", "-t", "-f", "GENERAL.STATE,GENERAL.CONNECTION", "device", "show", dev});
    bool connected = false;
    std::string conn;
    std::stringstream ss(res.stdout_str);
    std::string line;
    while (std::getline(ss, line)) {
        auto parts = split_nmcli_terse(line);
        if (parts.size() < 2) continue;
        std::string val = parts[1];
        for (size_t i = 2; i < parts.size(); ++i) val += ":" + parts[i];

        if (parts[0] == "GENERAL.STATE") {
            connected = (parse_nmcli_state_code(val) == 100);
        } else if (parts[0] == "GENERAL.CONNECTION") {
            conn = (val == "--") ? "" : val;
        }
    }
    return connected ? conn : "";
}

std::vector<std::string> find_saved_uuids_for_ssid(const std::string& ssid) {
    std::vector<std::string> matched;
    if (ssid.empty()) return matched;

    auto res = exec_capture({"nmcli", "-t", "-f", "UUID,NAME,TYPE", "connection", "show"});
    std::stringstream ss(res.stdout_str);
    std::string line;
    while (std::getline(ss, line)) {
        auto parts = split_nmcli_terse(line);
        if (parts.size() < 3) continue;
        const std::string& uuid = parts[0];
        const std::string& name = parts[1];
        const std::string& type = parts[2];
        if (type.find("wireless") == std::string::npos && type.find("wifi") == std::string::npos) {
            continue;
        }
        auto ssid_res = exec_capture({"nmcli", "-g", "802-11-wireless.ssid", "connection", "show", "uuid", uuid});
        std::string profile_ssid = trim_ws(ssid_res.stdout_str);
        if (profile_ssid == ssid || (profile_ssid.empty() && name == ssid)) {
            matched.push_back(uuid);
        }
    }
    return matched;
}

std::vector<std::string> get_saved_ssids() {
    std::vector<std::string> list;
    std::unordered_set<std::string> seen;

    auto res = exec_capture({"nmcli", "-t", "-f", "UUID,NAME,TYPE", "connection", "show"});
    std::stringstream ss(res.stdout_str);
    std::string line;
    while (std::getline(ss, line)) {
        auto parts = split_nmcli_terse(line);
        if (parts.size() < 3) continue;
        const std::string& uuid = parts[0];
        const std::string& name = parts[1];
        const std::string& type = parts[2];
        if (type.find("wireless") == std::string::npos && type.find("wifi") == std::string::npos) {
            continue;
        }
        auto ssid_res = exec_capture({"nmcli", "-g", "802-11-wireless.ssid", "connection", "show", "uuid", uuid});
        std::string profile_ssid = trim_ws(ssid_res.stdout_str);
        std::string key = !profile_ssid.empty() ? profile_ssid : name;
        if (!key.empty() && seen.insert(key).second) {
            list.push_back(key);
        }
    }
    return list;
}

std::vector<WifiScanEntry> list_networks(bool rescan_now) {
    std::vector<WifiScanEntry> results;
    std::unordered_set<std::string> saved_set;
    for (const auto& s : get_saved_ssids()) {
        saved_set.insert(s);
    }

    auto res = exec_capture({
        "nmcli", "-t",
        "-f", "IN-USE,SSID,BSSID,MODE,CHAN,FREQ,RATE,SIGNAL,BARS,SECURITY",
        "device", "wifi", "list",
        "--rescan", rescan_now ? "yes" : "no"
    });

    std::unordered_map<std::string, WifiScanEntry> best_by_ssid;
    std::stringstream ss(res.stdout_str);
    std::string line;
    while (std::getline(ss, line)) {
        if (line.empty()) continue;
        auto tokens = split_nmcli_terse(line);
        if (tokens.size() < 10) continue;

        bool in_use = (tokens[0] == "*");
        const std::string& ssid = tokens[1];
        if (ssid.empty()) continue;

        int signal = 0;
        std::from_chars(tokens[7].data(), tokens[7].data() + tokens[7].size(), signal);
        const std::string& sec_raw = tokens[9];
        bool is_secured = (!sec_raw.empty() && sec_raw != "--");

        WifiScanEntry entry;
        entry.ssid = ssid;
        entry.bssid = tokens[2];
        entry.channel = tokens[4];
        entry.frequency = freq_mhz_to_band(tokens[5]);
        entry.rate = tokens[6];
        entry.signal = signal;
        entry.is_active = in_use;
        entry.is_saved = (saved_set.find(ssid) != saved_set.end());
        entry.is_secured = is_secured;
        entry.security = is_secured ? sec_raw : "Open";

        auto it = best_by_ssid.find(ssid);
        if (it == best_by_ssid.end() || in_use || (!it->second.is_active && signal > it->second.signal)) {
            best_by_ssid[ssid] = std::move(entry);
        }
    }

    results.reserve(best_by_ssid.size());
    for (auto& kv : best_by_ssid) {
        results.push_back(std::move(kv.second));
    }

    std::sort(results.begin(), results.end(), [](const WifiScanEntry& a, const WifiScanEntry& b) {
        if (a.is_active != b.is_active) return a.is_active > b.is_active;
        if (a.is_saved != b.is_saved) return a.is_saved > b.is_saved;
        return a.signal > b.signal;
    });
    return results;
}

bool rescan(const std::string& iface) {
    if (iface.empty()) {
        return exec_capture({"nmcli", "device", "wifi", "rescan"}).ok();
    }
    return exec_capture({"nmcli", "device", "wifi", "rescan", "ifname", iface}).ok();
}

WifiOpResult connect_network(const std::string& ssid, const std::string& password) {
    WifiOpResult out;
    if (ssid.empty()) {
        out.error = "Empty network name.";
        return out;
    }

    std::string iface = find_wifi_interface();
    if (iface.empty()) {
        out.error = "No Wi-Fi adapter found.";
        return out;
    }

    if (!is_radio_enabled()) {
        set_radio_enabled(true);
    }

    std::string active_ssid = get_active_ssid(iface);
    if (!active_ssid.empty() && active_ssid == ssid && password.empty()) {
        out.ok = true;
        return out;
    }

    std::vector<std::string> prev_uuids = find_saved_uuids_for_ssid(ssid);
    std::unordered_set<std::string> prev_set(prev_uuids.begin(), prev_uuids.end());

    // Bring up a saved UUID, falling back to an explicit disconnect + retry only if
    // the driver refuses a direct AP switch for a non-authentication reason.
    auto try_up_uuid = [&](const std::string& uuid) -> ProcessResult {
        auto r = exec_capture({"nmcli", "connection", "up", "uuid", uuid, "ifname", iface});
        if (!r.ok() && !active_ssid.empty() && active_ssid != ssid && !is_auth_error(r.stderr_str)) {
            exec_capture({"nmcli", "device", "disconnect", iface});
            r = exec_capture({"nmcli", "connection", "up", "uuid", uuid, "ifname", iface});
        }
        return r;
    };

    // Case 1: Saved profile exists and no new password provided.
    if (!prev_uuids.empty() && password.empty()) {
        auto r = try_up_uuid(prev_uuids[0]);
        if (r.ok()) {
            out.ok = true;
            return out;
        }
        if (is_auth_error(r.stderr_str)) {
            out.needs_password = true;
            out.error = "Password required or incorrect.";
            return out;
        }
        out.error = trim_ws(r.stderr_str.empty() ? r.stdout_str : r.stderr_str);
        if (out.error.empty()) out.error = "Failed to connect to " + ssid + ".";
        return out;
    }

    // Case 2: Saved profile exists and a new password was provided -> update and activate.
    if (!prev_uuids.empty() && !password.empty()) {
        auto mod = exec_capture({
            "nmcli", "connection", "modify", "uuid", prev_uuids[0],
            "wifi-sec.key-mgmt", "wpa-psk",
            "wifi-sec.psk", password
        });
        if (mod.ok()) {
            auto r = try_up_uuid(prev_uuids[0]);
            if (r.ok()) {
                out.ok = true;
                return out;
            }
            if (is_auth_error(r.stderr_str)) {
                out.needs_password = true;
                out.error = "Incorrect password. Please try again.";
                return out;
            }
        }
        // Clear incompatible stale profiles before recreating via device wifi connect.
        for (const auto& u : prev_uuids) {
            exec_capture({"nmcli", "connection", "delete", "uuid", u});
        }
        prev_set.clear();
    }

    // Case 3: No saved profile (or cleared stale profile).
    std::vector<std::string> cmd = {"nmcli", "device", "wifi", "connect", ssid, "ifname", iface};
    if (!password.empty()) {
        cmd.push_back("password");
        cmd.push_back(password);
    }

    auto r = exec_capture(cmd);
    if (!r.ok() && !active_ssid.empty() && active_ssid != ssid && !is_auth_error(r.stderr_str)) {
        exec_capture({"nmcli", "device", "disconnect", iface});
        r = exec_capture(cmd);
    }

    if (r.ok()) {
        out.ok = true;
        return out;
    }

    if (is_auth_error(r.stderr_str)) {
        // Delete any broken profile auto-created by NetworkManager during this failed attempt.
        auto after_uuids = find_saved_uuids_for_ssid(ssid);
        for (const auto& u : after_uuids) {
            if (prev_set.find(u) == prev_set.end()) {
                exec_capture({"nmcli", "connection", "delete", "uuid", u});
            }
        }
        out.needs_password = true;
        out.error = password.empty()
            ? ("Password required for " + ssid + ".")
            : "Incorrect password. Please try again.";
        return out;
    }

    out.error = trim_ws(r.stderr_str.empty() ? r.stdout_str : r.stderr_str);
    if (out.error.empty()) out.error = "Failed to connect to " + ssid + ".";
    return out;
}

bool disconnect_current(const std::string& iface) {
    std::string dev = iface.empty() ? find_wifi_interface() : iface;
    if (dev.empty()) return false;
    auto res = exec_capture({"nmcli", "device", "disconnect", dev});
    if (res.ok()) return true;
    auto st = exec_capture({"nmcli", "-g", "GENERAL.STATE", "device", "show", dev});
    int code = parse_nmcli_state_code(st.stdout_str);
    return (code >= 0 && code < 40);
}

bool forget_network(const std::string& ssid) {
    auto uuids = find_saved_uuids_for_ssid(ssid);
    if (uuids.empty()) return false;
    bool all_ok = true;
    for (const auto& u : uuids) {
        if (!exec_capture({"nmcli", "connection", "delete", "uuid", u}).ok()) {
            all_ok = false;
        }
    }
    return all_ok;
}

std::string resolve_signal_icon(int signal, bool symbolic) {
    const char* suffix = symbolic ? "-symbolic" : "";
    if (signal >= 75) return std::string("network-wireless-signal-excellent") + suffix;
    if (signal >= 50) return std::string("network-wireless-signal-good") + suffix;
    if (signal >= 25) return std::string("network-wireless-signal-ok") + suffix;
    if (signal >= 1)  return std::string("network-wireless-signal-weak") + suffix;
    return std::string("network-wireless-signal-none") + suffix;
}

} // namespace miquwifi
