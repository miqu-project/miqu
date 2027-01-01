#include "wifi_backend.hpp"
#include <miquwifi/wifi_nmcli.hpp>
#include <filesystem>
#include <sstream>

namespace miqu {

namespace fs = std::filesystem;

bool WifiBackend::is_wifi_available() {
    std::error_code ec;
    if (!fs::exists("/usr/bin/nmcli", ec)) return false;
    return !miquwifi::find_wifi_interface().empty();
}

std::string WifiBackend::resolve_signal_icon(int signal) {
    return miquwifi::resolve_signal_icon(signal, false);
}

WifiAdapterInfo WifiBackend::get_adapter_info() {
    WifiAdapterInfo info;
    info.iface = miquwifi::find_wifi_interface();
    if (info.iface.empty()) {
        info.available = false;
        info.radio_enabled = false;
        return info;
    }

    info.available = true;
    info.radio_enabled = miquwifi::is_radio_enabled();

    std::string dev_out = miquwifi::exec_capture({
        "nmcli", "-t",
        "-f", "GENERAL.DEVICE,GENERAL.HWADDR,GENERAL.STATE,GENERAL.CONNECTION,IP4.ADDRESS,IP4.GATEWAY,IP4.DNS",
        "device", "show", info.iface
    }).stdout_str;

    std::stringstream ss(dev_out);
    std::string line;
    std::string dns_accum;

    while (std::getline(ss, line)) {
        auto parts = miquwifi::split_nmcli_terse(line);
        if (parts.size() < 2) continue;
        const std::string& key = parts[0];
        std::string val = parts[1];
        for (size_t i = 2; i < parts.size(); ++i) {
            val += ":" + parts[i];
        }

        if (key == "GENERAL.HWADDR") {
            info.mac_address = val;
        } else if (key == "GENERAL.STATE") {
            info.is_connected = (miquwifi::parse_nmcli_state_code(val) == 100);
        } else if (key == "GENERAL.CONNECTION") {
            info.connected_ssid = (val == "--") ? "" : val;
        } else if (key.rfind("IP4.ADDRESS", 0) == 0 && info.ipv4_address.empty()) {
            size_t slash = val.find('/');
            info.ipv4_address = (slash != std::string::npos) ? val.substr(0, slash) : val;
        } else if (key == "IP4.GATEWAY") {
            info.ipv4_gateway = (val == "--") ? "" : val;
        } else if (key.rfind("IP4.DNS", 0) == 0) {
            if (!val.empty() && val != "--") {
                if (!dns_accum.empty()) dns_accum += ", ";
                dns_accum += val;
            }
        }
    }
    info.dns_servers = dns_accum;

    if (info.is_connected && !info.connected_ssid.empty()) {
        for (const auto& net : miquwifi::list_networks(false)) {
            if (net.is_active) {
                info.channel = net.channel;
                info.frequency = net.frequency;
                info.bitrate = net.rate;
                info.signal_percent = net.signal;
                info.security = net.security;
                break;
            }
        }
    }

    return info;
}

bool WifiBackend::set_radio_enabled(bool enabled) {
    return miquwifi::set_radio_enabled(enabled);
}

std::vector<std::string> WifiBackend::get_saved_network_names() {
    return miquwifi::get_saved_ssids();
}

std::vector<WifiNetwork> WifiBackend::scan_networks() {
    std::vector<WifiNetwork> results;
    auto entries = miquwifi::list_networks(false);
    results.reserve(entries.size());

    for (const auto& e : entries) {
        std::string details = e.security;
        std::string freq_chan = e.frequency;
        if (!e.channel.empty()) freq_chan += " (Ch " + e.channel + ")";
        if (!freq_chan.empty()) details += " • " + freq_chan;
        if (e.signal > 0) details += " • " + std::to_string(e.signal) + "%";
        if (!e.rate.empty()) details += " • " + e.rate;
        if (!e.bssid.empty()) details += " • " + e.bssid;

        WifiNetwork net;
        net.ssid = e.ssid;
        net.status = e.is_active ? "Connected" : (e.is_saved ? "Saved" : "Connect");
        net.icon = miquwifi::resolve_signal_icon(e.signal, false);
        net.secured = e.is_secured;
        net.bssid = e.bssid;
        net.signal_percent = e.signal;
        net.frequency = e.frequency;
        net.channel = e.channel;
        net.security = e.security;
        net.rate = e.rate;
        net.details = details;
        results.push_back(std::move(net));
    }

    return results;
}

WifiOpResult WifiBackend::connect_network_detailed(const std::string& ssid, const std::string& password) {
    auto r = miquwifi::connect_network(ssid, password);
    return {r.ok, r.needs_password, r.error};
}

bool WifiBackend::connect_network(const std::string& ssid, const std::string& password) {
    return miquwifi::connect_network(ssid, password).ok;
}

bool WifiBackend::disconnect_current(const std::string& iface) {
    return miquwifi::disconnect_current(iface);
}

bool WifiBackend::forget_network(const std::string& ssid) {
    return miquwifi::forget_network(ssid);
}

void WifiBackend::rescan_async() {
    miquwifi::rescan();
}

void WifiBackend::sync_item_state(const std::shared_ptr<SettingItem>& item) {
    if (!item) return;
    if (!is_wifi_available()) return;

    WifiAdapterInfo info = get_adapter_info();
    item->switch_val = info.radio_enabled;

    if (info.radio_enabled) {
        item->wifi_networks = scan_networks();
    } else {
        item->wifi_networks.clear();
    }

    std::vector<TelemetryEntry> tele;
    if (!info.iface.empty()) {
        tele.push_back({"Interface", info.iface});
    }
    if (!info.mac_address.empty()) {
        tele.push_back({"MAC Address", info.mac_address});
    }
    if (info.is_connected && !info.connected_ssid.empty()) {
        tele.push_back({"Connected SSID", info.connected_ssid});
        if (!info.ipv4_address.empty()) tele.push_back({"IPv4 Address", info.ipv4_address});
        if (!info.ipv4_gateway.empty()) tele.push_back({"IPv4 Gateway", info.ipv4_gateway});
        if (!info.dns_servers.empty())  tele.push_back({"DNS Servers", info.dns_servers});
        if (!info.frequency.empty()) {
            std::string freq_val = info.frequency;
            if (!info.channel.empty()) freq_val += " (Channel " + info.channel + ")";
            tele.push_back({"Frequency Band", freq_val});
        }
        if (!info.bitrate.empty()) tele.push_back({"Link Speed", info.bitrate});
        if (info.signal_percent > 0) tele.push_back({"Signal Strength", std::to_string(info.signal_percent) + "%"});
        if (!info.security.empty()) tele.push_back({"Security Protocol", info.security});
    } else {
        tele.push_back({"Connection Status", info.radio_enabled ? "Disconnected" : "Wi-Fi Radio Disabled"});
    }
    item->telemetry = tele;
}

} // namespace miqu
