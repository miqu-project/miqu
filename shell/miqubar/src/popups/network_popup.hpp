#pragma once

#include <miquwifi/wifi_nmcli.hpp>
#include "miqutoolkit/view/frame_layout.hpp"
#include "miqutoolkit/view/linear_layout.hpp"
#include "miqutoolkit/view/button.hpp"
#include "miqutoolkit/view/switch.hpp"
#include "miqutoolkit/view/text_view.hpp"
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace miqubar {

class NetworkPopupView : public miqu::FrameLayout {
public:
    explicit NetworkPopupView(std::function<void()> on_close);
    ~NetworkPopupView() override;

    miqu::Size measure_size() const override;

private:
    void setup_ui();
    void rebuild_ui();
    void scan_networks();
    void set_wifi_enabled(bool enabled);
    void run_connect(const std::string& ssid, const std::string& password);
    void run_disconnect();
    void run_forget(const std::string& ssid);
    void run_rescan();

    bool m_wifi_enabled = true;
    bool m_busy = false;
    std::string m_active_connection;
    std::string m_status_message;
    std::string m_expanded_ssid;
    bool m_force_password_prompt = false;
    std::vector<miquwifi::WifiScanEntry> m_networks;

    std::shared_ptr<bool> m_alive = std::make_shared<bool>(true);
    std::shared_ptr<miqu::TextView> m_status_label;
    std::shared_ptr<miqu::Switch> m_switch;
    std::shared_ptr<miqu::LinearLayout> m_network_list;

    std::function<void()> m_on_close;
};

} // namespace miqubar
