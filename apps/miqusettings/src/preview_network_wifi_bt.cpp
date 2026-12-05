#include "miller_view.hpp"
#include "preview_common.hpp"
#include "process_utils.hpp"
#include "wifi_backend.hpp"
#include "bluetooth_backend.hpp"
#include "bluetooth_agent.hpp"
#include "ethernet_backend.hpp"
#include "firewall_backend.hpp"
#include "airplane_backend.hpp"
#include "dns_backend.hpp"
#include "vpn_backend.hpp"
#include <miqutoolkit/view/popup_window.hpp>
#include <miqutoolkit/view/edit_text.hpp>
#include <miqutoolkit/core/app_engine.hpp>
#include <algorithm>
#include <chrono>
#include <iomanip>
#include <sstream>
#include <filesystem>
#include <thread>

namespace fs = std::filesystem;

namespace miqu {
void MillerView::render_wifi_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    // Sync with live backend if available and not actively in a background connect/scan
    if (WifiBackend::is_wifi_available()) {
        if (item->last_action_message.find("Connecting") == std::string::npos &&
            item->last_action_message.find("Scanning") == std::string::npos) {
            WifiBackend::sync_item_state(item);
        }
    }

    // Determine connected SSID
    std::string connected_ssid;
    if (item->switch_val) {
        for (const auto& n : item->wifi_networks) {
            if (n.status == "Connected") {
                connected_ssid = n.ssid;
                break;
            }
        }
    }

    // 1. Wi-Fi Power Toggle Card (Just like mute button of speaker)
    auto wifi_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(16, 14)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    std::string wifi_top_icon = !item->switch_val ? "network-wireless-offline" : (!connected_ssid.empty() ? "network-wireless-signal-excellent" : "network-wireless-signal-weak");

    auto wifi_icon = ImageViewBuilder::create()
        ->source(wifi_top_icon)
        ->targetSize(24)
        ->fitMode(FitMode::Contain)->autoTint(true)
        ->alpha((!item->switch_val || connected_ssid.empty()) ? 0.6f : 1.0f)
        ->build();
    LayoutParams wicon_lp;
    wicon_lp.width = 24;
    wicon_lp.height = 24;
    wicon_lp.gravity = Gravity::CenterVertical;
    wifi_card->add_view(wifi_icon, wicon_lp);

    auto wifi_lbl_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();

    auto wifi_title = TextViewBuilder::create()
        ->text("Wi-Fi")
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    wifi_lbl_box->add_view(wifi_title);

    std::string wifi_hint_str;
    if (!item->switch_val) {
        wifi_hint_str = "Wi-Fi is turned off";
    } else if (!connected_ssid.empty()) {
        wifi_hint_str = "Connected to " + connected_ssid;
    } else {
        wifi_hint_str = "Not connected to any network";
    }

    auto wifi_hint = TextViewBuilder::create()
        ->text(wifi_hint_str)
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    wifi_lbl_box->add_view(wifi_hint);

    LayoutParams wlbl_lp;
    wlbl_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    wlbl_lp.height = static_cast<int>(LayoutDimension::WrapContent);
    wlbl_lp.weight = 1.0f;
    wlbl_lp.gravity = Gravity::CenterVertical;
    wifi_card->add_view(wifi_lbl_box, wlbl_lp);

    auto primary_sw = SwitchBuilder::create()
        ->checked(item->switch_val)
        ->onCheckedChanged([this, item](bool checked) {
            item->switch_val = checked;
            item->last_action_message = checked ? "Turning Wi-Fi on..." : "Turning Wi-Fi off...";
            std::weak_ptr<bool> weak_alive = m_alive;
            std::thread([this, weak_alive, item, checked]() {
                bool ok = WifiBackend::set_radio_enabled(checked);
                if (auto* eng = AppEngine::instance()) {
                    eng->post_delayed(800, [this, weak_alive, item, ok]() {
                        auto a = weak_alive.lock();
                        if (!a || !*a) return;
                        WifiBackend::sync_item_state(item);
                        item->last_action_message = ok ? "" : "Failed to change Wi-Fi radio state";
                        rebuild_current_column();
                        deferred_rebuild_preview();
                        notify_state_changed();
                    });
                }
            }).detach();
            rebuild_current_column();
            deferred_rebuild_preview();
            notify_state_changed();
        })
        ->build();

    LayoutParams sw_lp;
    sw_lp.width = 44;
    sw_lp.height = 24;
    sw_lp.gravity = Gravity::CenterVertical;
    wifi_card->add_view(primary_sw, sw_lp);
    add_preview_card(wifi_card);

    // 2. Networks Section (Visible when Wi-Fi is enabled)
    if (item->switch_val) {
        auto net_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(8)
            ->padding(16, 14)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        // Header row with "Networks" title and "Scan" button
        auto net_header_row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->gravity(Gravity::CenterVertical)
            ->build();

        auto net_title = TextViewBuilder::create()
            ->text("Networks")
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();
        LayoutParams nt_lp;
        nt_lp.width = static_cast<int>(LayoutDimension::MatchParent);
        nt_lp.weight = 1.0f;
        nt_lp.gravity = Gravity::CenterVertical;
        net_header_row->add_view(net_title, nt_lp);

        auto on_scan = [this, item]() {
            item->last_action_message = "Scanning for networks...";
            rebuild_preview_column();
            std::weak_ptr<bool> weak_alive = m_alive;
            std::thread([this, weak_alive, item]() {
                WifiBackend::rescan_async();
                if (auto* eng = AppEngine::instance()) {
                    eng->post_delayed(1800, [this, weak_alive, item]() {
                        auto a = weak_alive.lock();
                        if (!a || !*a) return;
                        WifiBackend::sync_item_state(item);
                        item->last_action_message = "Scan completed • " + std::to_string(item->wifi_networks.size()) + " networks found";
                        deferred_rebuild_preview();
                        notify_state_changed();
                    });
                }
            }).detach();
        };

        auto scan_btn = ButtonBuilder::create()
            ->text("Scan")
            ->flat(true)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.primary)
            ->padding(10, 4)
            ->cornerRadius(get_btn_radius(config))
            ->onClick(on_scan)
            ->build();

        LayoutParams scan_lp;
        scan_lp.width = static_cast<int>(LayoutDimension::WrapContent);
        scan_lp.height = 28;
        scan_lp.gravity = Gravity::CenterVertical;
        net_header_row->add_view(scan_btn, scan_lp);
        net_card->add_view(net_header_row);

        if (!item->last_action_message.empty()) {
            auto scan_status = TextViewBuilder::create()
                ->text(item->last_action_message)
                ->caption(true)
                ->textColor(config->colors.primary)
                ->build();
            net_card->add_view(scan_status);
        }

        // Networks List
        for (size_t ni = 0; ni < item->wifi_networks.size(); ++ni) {
            const auto& net = item->wifi_networks[ni];
            bool is_conn = (net.status == "Connected");

            auto row_content = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->padding(12, 10)
                ->spacing(12)
                ->build();

            // Signal icon
            auto sig_view = ImageViewBuilder::create()
                ->source(net.icon.empty() ? "network-wireless" : net.icon)
                ->targetSize(20)
                ->fitMode(FitMode::Contain)->autoTint(true)
                ->alpha(is_conn ? 1.0f : 0.7f)
                ->build();
            LayoutParams sig_lp;
            sig_lp.width = 20;
            sig_lp.height = 20;
            sig_lp.gravity = Gravity::CenterVertical;
            row_content->add_view(sig_view, sig_lp);

            // 3-Line Network Information Box:
            // Line 1: Title (SSID)
            // Line 2: Status (Connected / Saved / Connect / Connecting...)
            // Line 3: Details (Security • Frequency/Channel • Signal • Bitrate • BSSID)
            auto text_box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(2)
                ->build();

            // Line 1: Title
            auto ssid_text = TextViewBuilder::create()
                ->text(net.ssid)
                ->textSize(config->metrics.font_size)
                ->textColor(is_conn ? config->colors.primary : config->colors.on_surface)
                ->bold(is_conn)
                ->ellipsize(true)
                ->build();
            text_box->add_view(ssid_text);

            // Line 2: Status
            Color sub_color = is_conn ? config->colors.primary :
                              (net.status == "Saved" ? config->colors.on_surface_variant : config->colors.on_surface_variant.with_alpha(0.7f));
            auto status_text = TextViewBuilder::create()
                ->text(net.status)
                ->caption(true)
                ->textColor(sub_color)
                ->build();
            text_box->add_view(status_text);

            // Line 3: Details
            std::string details_str = net.details;
            if (details_str.empty()) {
                std::vector<std::string> parts;
                if (!net.security.empty()) parts.push_back(net.security);
                std::string freq_chan = net.frequency;
                if (!net.channel.empty()) freq_chan += " (Ch " + net.channel + ")";
                if (!freq_chan.empty()) parts.push_back(freq_chan);
                if (net.signal_percent > 0) parts.push_back(std::to_string(net.signal_percent) + "%");
                if (!net.rate.empty()) parts.push_back(net.rate);
                if (!net.bssid.empty()) parts.push_back(net.bssid);

                for (size_t pi = 0; pi < parts.size(); ++pi) {
                    if (pi > 0) details_str += " • ";
                    details_str += parts[pi];
                }
            }
            if (!details_str.empty()) {
                auto details_text = TextViewBuilder::create()
                    ->text(details_str)
                    ->caption(true)
                    ->textColor(config->colors.on_surface_variant.with_alpha(0.65f))
                    ->ellipsize(true)
                    ->build();
                text_box->add_view(details_text);
            }

            LayoutParams tb_lp;
            tb_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            tb_lp.weight = 1.0f;
            tb_lp.gravity = Gravity::CenterVertical;
            row_content->add_view(text_box, tb_lp);

            // Trailing indicator: checkmark for connected, lock icon for secured
            if (is_conn) {
                auto check_view = TextViewBuilder::create()
                    ->text("✓")
                    ->textSize(config->metrics.font_size)
                    ->textColor(config->colors.primary)
                    ->bold(true)
                    ->build();
                LayoutParams chk_lp;
                chk_lp.width = static_cast<int>(LayoutDimension::WrapContent);
                chk_lp.gravity = Gravity::CenterVertical;
                row_content->add_view(check_view, chk_lp);
            } else if (net.secured) {
                auto lock_view = ImageViewBuilder::create()
                    ->source("system-lock-screen")
                    ->targetSize(16)
                    ->fitMode(FitMode::Contain)->autoTint(true)
                    ->alpha(0.6f)
                    ->build();
                LayoutParams lk_lp;
                lk_lp.width = 16;
                lk_lp.height = 16;
                lk_lp.gravity = Gravity::CenterVertical;
                row_content->add_view(lock_view, lk_lp);
            }

            Color row_bg = is_conn ? config->colors.primary_container.with_alpha(0.35f) : Color::transparent();
            int stroke_w = is_conn ? 1 : 0;
            Color stroke_col = is_conn ? config->colors.primary.with_alpha(0.5f) : Color::transparent();

            auto net_row_card = HoverCardViewBuilder::create()
                ->selected(is_conn, row_bg, stroke_w, stroke_col)
                ->cornerRadius(get_inner_radius(config))
                ->elevation(0)
                ->addView(row_content)
                ->build();

            // Connect / Manage Network Action
            auto on_connect = [this, item, net, net_row_card, config]() {
                if (m_active_popup) {
                    m_active_popup->dismiss();
                    m_active_popup = nullptr;
                }

                // If currently connected: show Disconnect / Forget options popup
                if (net.status == "Connected") {
                    auto popup_col = LinearLayoutBuilder::create()
                        ->orientation(Orientation::Vertical)
                        ->spacing(10)
                        ->padding(14, 12)
                        ->backgroundColor(config->colors.surface)
                        ->stroke(1, config->colors.outline.with_alpha(0.3f))
                        ->cornerRadius(get_card_radius(config))
                        ->build();

                    auto title = TextViewBuilder::create()
                        ->text(net.ssid)
                        ->textSize(config->metrics.font_size)
                        ->bold(true)
                        ->textColor(config->colors.on_surface)
                        ->build();
                    popup_col->add_view(title);

                    auto sub = TextViewBuilder::create()
                        ->text("Active Wi-Fi Connection")
                        ->caption(true)
                        ->textColor(config->colors.primary)
                        ->build();
                    popup_col->add_view(sub);

                    auto btn_row = LinearLayoutBuilder::create()
                        ->orientation(Orientation::Horizontal)
                        ->spacing(8)
                        ->gravity(Gravity::End)
                        ->build();

                    auto btn_forget = ButtonBuilder::create()
                        ->text("Forget")
                        ->style(ButtonStyle::Outlined)
                        ->padding(10, 4)
                        ->cornerRadius(get_btn_radius(config))
                        ->onClick([this, item, net]() {
                            if (m_active_popup) {
                                m_active_popup->dismiss();
                                m_active_popup = nullptr;
                            }
                            item->last_action_message = "Forgetting " + net.ssid + "...";
                            rebuild_preview_column();
                            std::weak_ptr<bool> weak_alive = m_alive;
                            std::thread([this, weak_alive, item, net]() {
                                bool ok = WifiBackend::forget_network(net.ssid);
                                if (auto* eng = AppEngine::instance()) {
                                    eng->post_delayed(500, [this, weak_alive, item, net, ok]() {
                                        auto a = weak_alive.lock();
                                        if (!a || !*a) return;
                                        WifiBackend::sync_item_state(item);
                                        item->last_action_message = ok ? ("Removed network " + net.ssid) : ("Failed to remove " + net.ssid);
                                        deferred_rebuild_preview();
                                        notify_state_changed();
                                    });
                                }
                            }).detach();
                        })
                        ->build();
                    btn_row->add_view(btn_forget);

                    auto btn_disc = ButtonBuilder::create()
                        ->text("Disconnect")
                        ->style(ButtonStyle::Standard)
                        ->textColor(config->colors.primary)
                        ->padding(10, 4)
                        ->cornerRadius(get_btn_radius(config))
                        ->onClick([this, item]() {
                            if (m_active_popup) {
                                m_active_popup->dismiss();
                                m_active_popup = nullptr;
                            }
                            item->last_action_message = "Disconnecting...";
                            rebuild_preview_column();
                            std::weak_ptr<bool> weak_alive = m_alive;
                            std::thread([this, weak_alive, item]() {
                                bool ok = WifiBackend::disconnect_current();
                                if (auto* eng = AppEngine::instance()) {
                                    eng->post_delayed(800, [this, weak_alive, item, ok]() {
                                        auto a = weak_alive.lock();
                                        if (!a || !*a) return;
                                        WifiBackend::sync_item_state(item);
                                        item->last_action_message = ok ? "Disconnected" : "Failed to disconnect Wi-Fi";
                                        deferred_rebuild_preview();
                                        notify_state_changed();
                                    });
                                }
                            }).detach();
                        })
                        ->build();
                    btn_row->add_view(btn_disc);

                    popup_col->add_view(btn_row);

                    m_active_popup = PopupWindowBuilder::create()
                        ->content(popup_col)
                        ->width(280)
                        ->elevation(6)
                        ->cornerRadius(get_card_radius(config))
                        ->dismissOnOutsideClick(true)
                        ->dismissOnEscape(true)
                        ->build();
                    m_active_popup->show_as_dropdown(net_row_card, PopupGravity::BottomCenter);
                    return;
                }

                // If saved or open: connect directly without prompting
                if (net.status == "Saved" || !net.secured) {
                    item->last_action_message = "Connecting to " + net.ssid + "...";
                    for (auto& n : item->wifi_networks) {
                        if (n.ssid == net.ssid) n.status = "Connecting...";
                    }
                    rebuild_preview_column();

                    std::weak_ptr<bool> weak_alive = m_alive;
                    std::thread([this, weak_alive, item, net]() {
                        bool ok = WifiBackend::connect_network(net.ssid);
                        if (auto* eng = AppEngine::instance()) {
                            eng->post_delayed(1500, [this, weak_alive, item, net, ok]() {
                                auto a = weak_alive.lock();
                                if (!a || !*a) return;
                                WifiBackend::sync_item_state(item);
                                item->last_action_message = ok ? ("Connected to " + net.ssid) : ("Failed to connect to " + net.ssid);
                                deferred_rebuild_preview();
                                notify_state_changed();
                            });
                        }
                    }).detach();
                    return;
                }

                // Otherwise, secured & not saved: prompt password in popup modal
                auto popup_col = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Vertical)
                    ->spacing(12)
                    ->padding(16, 14)
                    ->backgroundColor(config->colors.surface)
                    ->stroke(1, config->colors.outline.with_alpha(0.3f))
                    ->cornerRadius(get_card_radius(config))
                    ->build();

                auto title = TextViewBuilder::create()
                    ->text("Connect to " + net.ssid)
                    ->textSize(config->metrics.font_size)
                    ->bold(true)
                    ->textColor(config->colors.on_surface)
                    ->build();
                popup_col->add_view(title);

                if (!net.details.empty()) {
                    auto det = TextViewBuilder::create()
                        ->text(net.details)
                        ->caption(true)
                        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
                        ->ellipsize(true)
                        ->build();
                    popup_col->add_view(det);
                }

                auto pwd_edit = EditTextBuilder::create()
                    ->text("")
                    ->hint("Enter Wi-Fi password")
                    ->passwordMode(true)
                    ->editable(true)
                    ->padding(12, 6)
                    ->build();
                LayoutParams p_lp;
                p_lp.width = static_cast<int>(LayoutDimension::MatchParent);
                p_lp.height = 36;
                popup_col->add_view(pwd_edit, p_lp);

                // Show password row
                auto show_row = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->spacing(8)
                    ->gravity(Gravity::CenterVertical)
                    ->build();

                auto sw_reveal = SwitchBuilder::create()
                    ->checked(false)
                    ->onCheckedChanged([pwd_edit](bool checked) {
                        pwd_edit->set_password_mode(!checked);
                        pwd_edit->request_redraw();
                    })
                    ->build();
                LayoutParams swr_lp;
                swr_lp.width = 44;
                swr_lp.height = 24;
                show_row->add_view(sw_reveal, swr_lp);

                auto show_lbl = TextViewBuilder::create()
                    ->text("Show password")
                    ->caption(true)
                    ->textColor(config->colors.on_surface_variant)
                    ->build();
                show_row->add_view(show_lbl);
                popup_col->add_view(show_row);

                // Action buttons
                auto btn_box = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->spacing(8)
                    ->gravity(Gravity::End)
                    ->build();

                auto cancel_btn = ButtonBuilder::create()
                    ->text("Cancel")
                    ->style(ButtonStyle::Outlined)
                    ->padding(12, 4)
                    ->cornerRadius(get_btn_radius(config))
                    ->onClick([this]() {
                        if (m_active_popup) {
                            m_active_popup->dismiss();
                            m_active_popup = nullptr;
                        }
                    })
                    ->build();
                btn_box->add_view(cancel_btn);

                auto conn_btn = ButtonBuilder::create()
                    ->text("Connect")
                    ->primary(true)
                    ->padding(14, 4)
                    ->cornerRadius(get_btn_radius(config))
                    ->onClick([this, item, net, pwd_edit]() {
                        std::string pwd = pwd_edit->get_text();
                        if (m_active_popup) {
                            m_active_popup->dismiss();
                            m_active_popup = nullptr;
                        }
                        item->last_action_message = "Connecting to " + net.ssid + "...";
                        for (auto& n : item->wifi_networks) {
                            if (n.ssid == net.ssid) n.status = "Connecting...";
                        }
                        rebuild_preview_column();

                        std::weak_ptr<bool> weak_alive = m_alive;
                        std::thread([this, weak_alive, item, net, pwd]() {
                            bool ok = WifiBackend::connect_network(net.ssid, pwd);
                            if (auto* eng = AppEngine::instance()) {
                                eng->post_delayed(2000, [this, weak_alive, item, net, ok]() {
                                    auto a = weak_alive.lock();
                                    if (!a || !*a) return;
                                    WifiBackend::sync_item_state(item);
                                    item->last_action_message = ok ? ("Connected to " + net.ssid) : ("Failed to connect to " + net.ssid);
                                    deferred_rebuild_preview();
                                    notify_state_changed();
                                });
                            }
                        }).detach();
                    })
                    ->build();
                btn_box->add_view(conn_btn);

                popup_col->add_view(btn_box);

                m_active_popup = PopupWindowBuilder::create()
                    ->content(popup_col)
                    ->width(320)
                    ->elevation(6)
                    ->cornerRadius(get_card_radius(config))
                    ->dismissOnOutsideClick(true)
                    ->dismissOnEscape(true)
                    ->build();
                m_active_popup->show_as_dropdown(net_row_card, PopupGravity::BottomCenter);
            };

            net_row_card->set_on_click_listener(on_connect);
            net_card->add_view(net_row_card);
        }

        add_preview_card(net_card);
    }

    return;
}

void MillerView::init_bluetooth_agent() {
    if (!BluetoothBackend::is_bluetooth_installed() || !BluetoothBackend::is_bluetooth_available()) {
        return;
    }

    if (!m_bt_agent) {
        m_bt_agent = std::make_unique<BluetoothAgent>();
    }

    // 1. Numeric Comparison (SSP) pairing callback - standard for modern phones, tablets, PCs
    m_bt_agent->set_on_request_confirmation([this](const std::string& dev_name, const std::string& mac, uint32_t passkey, BluetoothAgent::ConfirmCallback cb) {
        show_numeric_comparison_dialog(dev_name, mac, passkey, cb);
    });

    // 2. Passkey Display callback - for typing passkey on wireless keyboards
    m_bt_agent->set_on_display_passkey([this](const std::string& dev_name, const std::string& mac, uint32_t passkey) {
        show_passkey_display_dialog(dev_name, mac, passkey);
    });

    // 3. Authorization callback - for incoming connection requests
    m_bt_agent->set_on_request_authorization([this](const std::string& dev_name, const std::string& mac, BluetoothAgent::AuthorizationCallback cb) {
        show_authorization_dialog(dev_name, mac, cb);
    });

    // 4. PIN code callback - for legacy devices or PIN verification (e.g. 0000 for headsets)
    m_bt_agent->set_on_request_pin([this](const std::string& dev_name, const std::string& mac, BluetoothAgent::PinCallback cb) {
        show_pin_request_dialog(dev_name, mac, cb);
    });

    // 5. Cancel callback - when pairing request expires or is cancelled on remote device
    m_bt_agent->set_on_cancel([this]() {
        if (m_active_pairing_popup) {
            m_active_pairing_popup->dismiss();
            m_active_pairing_popup = nullptr;
        }
        deferred_rebuild_preview();
    });

    m_bt_agent->start();
}

void MillerView::show_numeric_comparison_dialog(
    const std::string& dev_name,
    const std::string& mac,
    uint32_t passkey,
    std::function<void(bool)> cb
) {
    if (m_active_pairing_popup) {
        m_active_pairing_popup->dismiss();
        m_active_pairing_popup = nullptr;
    }

    auto config = Config::get();

    // Format 6-digit passkey with leading zeros (e.g. "384 291")
    std::ostringstream ss;
    ss << std::setw(6) << std::setfill('0') << passkey;
    std::string raw_code = ss.str();
    std::string formatted_code = raw_code.substr(0, 3) + " " + raw_code.substr(3, 3);

    auto card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(20, 18)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.35f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    // Header row with Bluetooth icon and device info
    auto hdr = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(10)
        ->gravity(Gravity::CenterVertical)
        ->build();

    auto icon = ImageViewBuilder::create()
        ->source("bluetooth")
        ->targetSize(24)
        ->fitMode(FitMode::Contain)->autoTint(true)
        ->build();
    hdr->add_view(icon, LayoutParams(24, 24, Gravity::CenterVertical));

    auto title_col = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();

    auto title = TextViewBuilder::create()
        ->text("Bluetooth Pairing Request")
        ->bold(true)
        ->textSize(config->metrics.font_size + 1)
        ->textColor(config->colors.on_surface)
        ->build();
    title_col->add_view(title);

    auto subtitle = TextViewBuilder::create()
        ->text(dev_name + " (" + mac + ")")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    title_col->add_view(subtitle);

    LayoutParams tcol_lp;
    tcol_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    tcol_lp.weight = 1.0f;
    hdr->add_view(title_col, tcol_lp);
    card->add_view(hdr);

    // Passkey display box
    auto pass_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(14, 12)
        ->spacing(4)
        ->gravity(Gravity::CenterHorizontal)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.5f))
        ->cornerRadius(get_inner_radius(config))
        ->build();

    auto pass_lbl = TextViewBuilder::create()
        ->text("CONFIRM PAIRING PASSKEY")
        ->caption(true)
        ->bold(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.8f))
        ->build();
    pass_box->add_view(pass_lbl);

    auto pass_code = TextViewBuilder::create()
        ->text(formatted_code)
        ->bold(true)
        ->textSize(config->metrics.font_size + 12)
        ->textColor(config->colors.primary)
        ->build();
    pass_box->add_view(pass_code);
    card->add_view(pass_box);

    auto desc = TextViewBuilder::create()
        ->text("Does the 6-digit code on " + dev_name + " match the passkey above? Confirm on both devices to authorize connection.")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    card->add_view(desc);

    // Button row
    auto btn_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->gravity(Gravity::End)
        ->build();

    auto cancel_btn = ButtonBuilder::create()
        ->text("Reject")
        ->style(ButtonStyle::Outlined)
        ->padding(12, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, cb, dev_name]() {
            if (m_active_pairing_popup) {
                m_active_pairing_popup->dismiss();
                m_active_pairing_popup = nullptr;
            }
            cb(false);
            auto cur = get_current_selected_item();
            if (cur) {
                cur->last_action_message = "Pairing rejected with " + dev_name;
                deferred_rebuild_preview();
                notify_state_changed();
            }
        })
        ->build();
    btn_row->add_view(cancel_btn);

    auto pair_btn = ButtonBuilder::create()
        ->text("Confirm & Pair")
        ->primary(true)
        ->padding(14, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, cb, dev_name]() {
            if (m_active_pairing_popup) {
                m_active_pairing_popup->dismiss();
                m_active_pairing_popup = nullptr;
            }
            cb(true);
            auto cur = get_current_selected_item();
            if (cur) {
                cur->last_action_message = "Pairing confirmed with " + dev_name + " • Bonding...";
                deferred_rebuild_preview();
                notify_state_changed();
            }
        })
        ->build();
    btn_row->add_view(pair_btn);
    card->add_view(btn_row);

    m_active_pairing_popup = PopupWindowBuilder::create()
        ->content(card)
        ->width(360)
        ->elevation(12)
        ->cornerRadius(get_card_radius(config))
        ->dismissOnOutsideClick(false)
        ->dismissOnEscape(true)
        ->build();

    auto anchor = m_preview_ribbon ? m_preview_ribbon : (m_preview_pillar ? m_preview_pillar : shared_from_this());
    m_active_pairing_popup->show_as_dropdown(anchor, PopupGravity::BottomCenter);
    request_redraw();
    if (auto* win = get_window()) {
        win->schedule_redraw();
    }
}

void MillerView::show_passkey_display_dialog(const std::string& dev_name, const std::string& mac, uint32_t passkey) {
    if (m_active_pairing_popup) {
        m_active_pairing_popup->dismiss();
        m_active_pairing_popup = nullptr;
    }
    auto config = Config::get();
    std::ostringstream ss;
    ss << std::setw(6) << std::setfill('0') << passkey;
    std::string raw_code = ss.str();
    std::string formatted_code = raw_code.substr(0, 3) + " " + raw_code.substr(3, 3);

    auto card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(20, 18)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.35f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto title = TextViewBuilder::create()
        ->text("Type Passkey on Keyboard")
        ->bold(true)
        ->textSize(config->metrics.font_size + 1)
        ->textColor(config->colors.on_surface)
        ->build();
    card->add_view(title);

    auto pass_code = TextViewBuilder::create()
        ->text(formatted_code)
        ->bold(true)
        ->textSize(config->metrics.font_size + 12)
        ->textColor(config->colors.primary)
        ->build();
    card->add_view(pass_code);

    auto desc = TextViewBuilder::create()
        ->text("Type this 6-digit code on " + dev_name + " (" + mac + ") and press Return / Enter.")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    card->add_view(desc);

    auto close_btn = ButtonBuilder::create()
        ->text("Dismiss")
        ->style(ButtonStyle::Outlined)
        ->padding(12, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this]() {
            if (m_active_pairing_popup) {
                m_active_pairing_popup->dismiss();
                m_active_pairing_popup = nullptr;
            }
        })
        ->build();
    card->add_view(close_btn);

    m_active_pairing_popup = PopupWindowBuilder::create()
        ->content(card)
        ->width(340)
        ->elevation(12)
        ->cornerRadius(get_card_radius(config))
        ->dismissOnOutsideClick(true)
        ->dismissOnEscape(true)
        ->build();

    auto anchor = m_preview_ribbon ? m_preview_ribbon : (m_preview_pillar ? m_preview_pillar : shared_from_this());
    m_active_pairing_popup->show_as_dropdown(anchor, PopupGravity::BottomCenter);
    request_redraw();
    if (auto* win = get_window()) {
        win->schedule_redraw();
    }
}

void MillerView::show_authorization_dialog(const std::string& dev_name, const std::string& mac, std::function<void(bool)> cb) {
    if (m_active_pairing_popup) {
        m_active_pairing_popup->dismiss();
        m_active_pairing_popup = nullptr;
    }
    auto config = Config::get();

    auto card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(18, 16)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.35f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto title = TextViewBuilder::create()
        ->text("Bluetooth Connection Request")
        ->bold(true)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    card->add_view(title);

    auto desc = TextViewBuilder::create()
        ->text("Device " + dev_name + " (" + mac + ") is requesting to connect. Authorize this connection?")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    card->add_view(desc);

    auto btn_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->gravity(Gravity::End)
        ->build();

    auto btn_deny = ButtonBuilder::create()
        ->text("Deny")
        ->style(ButtonStyle::Outlined)
        ->padding(10, 4)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, cb]() {
            if (m_active_pairing_popup) {
                m_active_pairing_popup->dismiss();
                m_active_pairing_popup = nullptr;
            }
            cb(false);
        })
        ->build();
    btn_row->add_view(btn_deny);

    auto btn_allow = ButtonBuilder::create()
        ->text("Allow")
        ->primary(true)
        ->padding(12, 4)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, cb]() {
            if (m_active_pairing_popup) {
                m_active_pairing_popup->dismiss();
                m_active_pairing_popup = nullptr;
            }
            cb(true);
        })
        ->build();
    btn_row->add_view(btn_allow);
    card->add_view(btn_row);

    m_active_pairing_popup = PopupWindowBuilder::create()
        ->content(card)
        ->width(320)
        ->elevation(12)
        ->cornerRadius(get_card_radius(config))
        ->dismissOnOutsideClick(false)
        ->dismissOnEscape(true)
        ->build();

    auto anchor = m_preview_ribbon ? m_preview_ribbon : (m_preview_pillar ? m_preview_pillar : shared_from_this());
    m_active_pairing_popup->show_as_dropdown(anchor, PopupGravity::BottomCenter);
    request_redraw();
    if (auto* win = get_window()) {
        win->schedule_redraw();
    }
}

void MillerView::show_pin_request_dialog(
    const std::string& dev_name,
    const std::string& mac,
    std::function<void(const std::string&)> cb
) {
    if (m_active_pairing_popup) {
        m_active_pairing_popup->dismiss();
        m_active_pairing_popup = nullptr;
    }
    auto config = Config::get();

    auto card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(18, 16)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.35f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto title = TextViewBuilder::create()
        ->text("Bluetooth PIN Request")
        ->bold(true)
        ->textSize(config->metrics.font_size + 1)
        ->textColor(config->colors.on_surface)
        ->build();
    card->add_view(title);

    auto subtitle = TextViewBuilder::create()
        ->text(dev_name + " (" + mac + ") requires a PIN code to pair. Standard audio accessories typically use 0000.")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    card->add_view(subtitle);

    auto btn_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->gravity(Gravity::End)
        ->build();

    auto btn_reject = ButtonBuilder::create()
        ->text("Reject")
        ->style(ButtonStyle::Outlined)
        ->padding(12, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, cb, dev_name]() {
            if (m_active_pairing_popup) {
                m_active_pairing_popup->dismiss();
                m_active_pairing_popup = nullptr;
            }
            cb("");
            auto cur = get_current_selected_item();
            if (cur) {
                cur->last_action_message = "PIN entry rejected for " + dev_name;
                deferred_rebuild_preview();
                notify_state_changed();
            }
        })
        ->build();
    btn_row->add_view(btn_reject);

    auto btn_default_pin = ButtonBuilder::create()
        ->text("Pair (0000)")
        ->primary(true)
        ->padding(14, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, cb, dev_name]() {
            if (m_active_pairing_popup) {
                m_active_pairing_popup->dismiss();
                m_active_pairing_popup = nullptr;
            }
            cb("0000");
            auto cur = get_current_selected_item();
            if (cur) {
                cur->last_action_message = "Pairing with " + dev_name + " • Sending PIN 0000...";
                deferred_rebuild_preview();
                notify_state_changed();
            }
        })
        ->build();
    btn_row->add_view(btn_default_pin);
    card->add_view(btn_row);

    m_active_pairing_popup = PopupWindowBuilder::create()
        ->content(card)
        ->width(340)
        ->elevation(12)
        ->cornerRadius(get_card_radius(config))
        ->dismissOnOutsideClick(false)
        ->dismissOnEscape(true)
        ->build();

    auto anchor = m_preview_ribbon ? m_preview_ribbon : (m_preview_pillar ? m_preview_pillar : shared_from_this());
    m_active_pairing_popup->show_as_dropdown(anchor, PopupGravity::BottomCenter);
    request_redraw();
    if (auto* win = get_window()) {
        win->schedule_redraw();
    }
}

void MillerView::render_bluetooth_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    init_bluetooth_agent();
    if (BluetoothBackend::is_bluetooth_installed() && BluetoothBackend::is_bluetooth_available()) {
        if (item->last_action_message.find("Connecting") == std::string::npos &&
            item->last_action_message.find("Scanning") == std::string::npos &&
            item->last_action_message.find("Pairing") == std::string::npos &&
            item->last_action_message.find("Removing") == std::string::npos &&
            item->last_action_message.find("Disconnecting") == std::string::npos &&
            item->last_action_message.find("Turning") == std::string::npos) {
            BluetoothBackend::sync_item_state(item);
        }
    }

    // 1. Bluetooth Power Toggle Card
    auto bt_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(16, 14)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto bt_icon = ImageViewBuilder::create()
        ->source("bluetooth")
        ->targetSize(24)
        ->fitMode(FitMode::Contain)->autoTint(true)
        ->alpha(item->switch_val ? 1.0f : 0.6f)
        ->build();
    LayoutParams bicon_lp;
    bicon_lp.width = 24;
    bicon_lp.height = 24;
    bicon_lp.gravity = Gravity::CenterVertical;
    bt_card->add_view(bt_icon, bicon_lp);

    auto bt_lbl_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();

    auto bt_title = TextViewBuilder::create()
        ->text("Bluetooth")
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    bt_lbl_box->add_view(bt_title);

    std::string connected_device_name;
    for (const auto& dev : item->bt_devices) {
        if (dev.status == "Connected") {
            connected_device_name = dev.name;
            break;
        }
    }

    std::string bt_hint_str;
    if (!item->switch_val) {
        bt_hint_str = "Bluetooth is turned off";
    } else if (!connected_device_name.empty()) {
        bt_hint_str = "Connected to " + connected_device_name;
    } else {
        BluetoothAdapterInfo adapter = BluetoothBackend::get_adapter_info();
        if (!adapter.name.empty()) {
            bt_hint_str = "Discoverable as " + adapter.name;
        } else {
            bt_hint_str = "Discoverable as Miqu-Desktop";
        }
    }

    auto bt_hint = TextViewBuilder::create()
        ->text(bt_hint_str)
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    bt_lbl_box->add_view(bt_hint);

    LayoutParams blbl_lp;
    blbl_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    blbl_lp.height = static_cast<int>(LayoutDimension::WrapContent);
    blbl_lp.weight = 1.0f;
    blbl_lp.gravity = Gravity::CenterVertical;
    bt_card->add_view(bt_lbl_box, blbl_lp);

    auto primary_sw = SwitchBuilder::create()
        ->checked(item->switch_val)
        ->onCheckedChanged([this, item](bool checked) {
            item->switch_val = checked;
            item->last_action_message = checked ? "Turning Bluetooth on..." : "Turning Bluetooth off...";
            std::weak_ptr<bool> weak_alive = m_alive;
            std::thread([this, weak_alive, item, checked]() {
                if (BluetoothBackend::is_bluetooth_installed() && BluetoothBackend::is_bluetooth_available()) {
                    BluetoothBackend::set_powered(checked);
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(600, [this, weak_alive, item]() {
                            auto a = weak_alive.lock();
                            if (!a || !*a) return;
                            BluetoothBackend::sync_item_state(item);
                            item->last_action_message = "";
                            rebuild_current_column();
                            deferred_rebuild_preview();
                            notify_state_changed();
                        });
                    }
                } else {
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(300, [this, item]() {
                            item->last_action_message = "";
                            rebuild_current_column();
                            deferred_rebuild_preview();
                            notify_state_changed();
                        });
                    }
                }
            }).detach();
            rebuild_current_column();
            deferred_rebuild_preview();
            notify_state_changed();
        })
        ->build();

    LayoutParams sw_lp;
    sw_lp.width = 44;
    sw_lp.height = 24;
    sw_lp.gravity = Gravity::CenterVertical;
    bt_card->add_view(primary_sw, sw_lp);
    add_preview_card(bt_card);

    // 2. Devices Section (Visible when Bluetooth is enabled)
    if (item->switch_val) {
        auto dev_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(8)
            ->padding(16, 14)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        // Header row with "Devices" title and "Scan" button
        auto dev_header_row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->gravity(Gravity::CenterVertical)
            ->build();

        auto dev_title = TextViewBuilder::create()
            ->text("Devices")
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();
        LayoutParams dt_lp;
        dt_lp.width = static_cast<int>(LayoutDimension::MatchParent);
        dt_lp.weight = 1.0f;
        dt_lp.gravity = Gravity::CenterVertical;
        dev_header_row->add_view(dev_title, dt_lp);

        auto on_scan = [this, item]() {
            item->last_action_message = "Scanning for nearby Bluetooth devices...";
            rebuild_preview_column();
            notify_state_changed();

            std::weak_ptr<bool> weak_alive = m_alive;
            std::thread([this, weak_alive, item]() {
                if (BluetoothBackend::is_bluetooth_installed() && BluetoothBackend::is_bluetooth_available()) {
                    BluetoothBackend::start_scan();
                    std::this_thread::sleep_for(std::chrono::milliseconds(3500));
                    BluetoothBackend::stop_scan();
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(0, [this, weak_alive, item]() {
                            auto a = weak_alive.lock();
                            if (!a || !*a) return;
                            BluetoothBackend::sync_item_state(item);
                            item->last_action_message = "Scan completed";
                            rebuild_preview_column();
                            notify_state_changed();
                        });
                    }
                } else {
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(1000, [this, item]() {
                            bool found_new = false;
                            bool already_has_bose = false;
                            for (const auto& d : item->bt_devices) {
                                if (d.name == "Bose QuietComfort 45") {
                                    already_has_bose = true;
                                    break;
                                }
                            }
                            if (!already_has_bose) {
                                item->bt_devices.push_back({"Bose QuietComfort 45", "Tap to pair", "audio-headphones", ""});
                                item->last_action_message = "Scan completed • Found Bose QuietComfort 45";
                                found_new = true;
                            } else {
                                bool already_has_mx = false;
                                for (const auto& d : item->bt_devices) {
                                    if (d.name == "MX Anywhere 3S") {
                                        already_has_mx = true;
                                        break;
                                    }
                                }
                                if (!already_has_mx) {
                                    item->bt_devices.push_back({"MX Anywhere 3S", "Tap to pair", "input-mouse", ""});
                                    item->last_action_message = "Scan completed • Found MX Anywhere 3S";
                                    found_new = true;
                                }
                            }
                            if (!found_new) {
                                item->last_action_message = "Scan completed • All nearby devices discovered";
                            }
                            rebuild_preview_column();
                            notify_state_changed();
                        });
                    }
                }
            }).detach();
        };

        auto scan_btn = ButtonBuilder::create()
            ->text("Scan")
            ->flat(true)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.primary)
            ->padding(10, 4)
            ->cornerRadius(get_btn_radius(config))
            ->onClick(on_scan)
            ->build();

        LayoutParams scan_lp;
        scan_lp.width = static_cast<int>(LayoutDimension::WrapContent);
        scan_lp.height = 28;
        scan_lp.gravity = Gravity::CenterVertical;
        dev_header_row->add_view(scan_btn, scan_lp);
        dev_card->add_view(dev_header_row);

        if (!item->last_action_message.empty()) {
            auto scan_status = TextViewBuilder::create()
                ->text(item->last_action_message)
                ->caption(true)
                ->textColor(config->colors.primary)
                ->build();
            dev_card->add_view(scan_status);
        }

        // Devices List
        for (size_t di = 0; di < item->bt_devices.size(); ++di) {
            auto& dev = item->bt_devices[di];
            bool is_conn = (dev.status == "Connected");

            auto row_content = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->padding(10, 8)
                ->spacing(12)
                ->build();

            // Device icon
            auto icon_view = ImageViewBuilder::create()
                ->source(dev.icon.empty() ? "bluetooth" : dev.icon)
                ->targetSize(20)
                ->fitMode(FitMode::Contain)->autoTint(true)
                ->alpha(is_conn ? 1.0f : 0.7f)
                ->build();
            LayoutParams icon_lp;
            icon_lp.width = 20;
            icon_lp.height = 20;
            icon_lp.gravity = Gravity::CenterVertical;
            row_content->add_view(icon_view, icon_lp);

            // Name and Status subtitle
            auto text_box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(2)
                ->build();

            auto name_text = TextViewBuilder::create()
                ->text(dev.name)
                ->textSize(config->metrics.font_size)
                ->textColor(is_conn ? config->colors.primary : config->colors.on_surface)
                ->ellipsize(true)
                ->build();
            text_box->add_view(name_text);

            std::string status_sub = dev.status;
            if (is_conn && !dev.battery.empty()) {
                status_sub = "Connected • " + dev.battery;
            }

            Color sub_color = is_conn ? config->colors.primary :
                              (dev.status == "Tap to pair" ? config->colors.primary :
                              (dev.status == "Paired" ? config->colors.on_surface_variant : config->colors.on_surface_variant.with_alpha(0.7f)));
            auto status_text = TextViewBuilder::create()
                ->text(status_sub)
                ->caption(true)
                ->textColor(sub_color)
                ->build();
            text_box->add_view(status_text);

            LayoutParams tb_lp;
            tb_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            tb_lp.weight = 1.0f;
            tb_lp.gravity = Gravity::CenterVertical;
            row_content->add_view(text_box, tb_lp);

            // Trailing indicator: checkmark for connected
            if (is_conn) {
                auto check_view = TextViewBuilder::create()
                    ->text("✓")
                    ->textSize(config->metrics.font_size)
                    ->textColor(config->colors.primary)
                    ->build();
                LayoutParams chk_lp;
                chk_lp.width = static_cast<int>(LayoutDimension::WrapContent);
                chk_lp.gravity = Gravity::CenterVertical;
                row_content->add_view(check_view, chk_lp);
            }

            Color row_bg = is_conn ? config->colors.primary_container.with_alpha(0.35f) : Color::transparent();
            int stroke_w = is_conn ? 1 : 0;
            Color stroke_col = is_conn ? config->colors.primary.with_alpha(0.5f) : Color::transparent();

            auto dev_row_card = HoverCardViewBuilder::create()
                ->selected(is_conn, row_bg, stroke_w, stroke_col)
                ->cornerRadius(get_inner_radius(config))
                ->elevation(0)
                ->addView(row_content)
                ->build();

            auto on_dev_connect = [this, item, di, dev_row_card]() {
                if (di >= item->bt_devices.size()) return;
                auto dev = item->bt_devices[di];

                if (BluetoothBackend::is_bluetooth_installed() && BluetoothBackend::is_bluetooth_available() && !dev.mac.empty()) {
                    auto config = Config::get();
                    auto popup_col = LinearLayoutBuilder::create()
                        ->orientation(Orientation::Vertical)
                        ->padding(16, 14)
                        ->spacing(10)
                        ->backgroundColor(config->colors.surface)
                        ->stroke(1, config->colors.outline.with_alpha(0.3f))
                        ->cornerRadius(get_card_radius(config))
                        ->build();

                    auto title = TextViewBuilder::create()
                        ->text(dev.name)
                        ->bold(true)
                        ->textSize(config->metrics.font_size)
                        ->textColor(config->colors.on_surface)
                        ->build();
                    popup_col->add_view(title);

                    std::string sub_info = dev.mac;
                    if (!dev.battery.empty()) {
                        sub_info += " • Battery " + dev.battery;
                    }
                    sub_info += " • " + dev.status;

                    auto sub = TextViewBuilder::create()
                        ->text(sub_info)
                        ->caption(true)
                        ->textColor(config->colors.on_surface_variant)
                        ->build();
                    popup_col->add_view(sub);

                    auto btn_row = LinearLayoutBuilder::create()
                        ->orientation(Orientation::Horizontal)
                        ->spacing(8)
                        ->gravity(Gravity::End)
                        ->build();

                    if (dev.is_paired) {
                        auto btn_forget = ButtonBuilder::create()
                            ->text("Forget")
                            ->style(ButtonStyle::Outlined)
                            ->padding(10, 4)
                            ->cornerRadius(get_btn_radius(config))
                            ->onClick([this, item, dev]() {
                                if (m_active_popup) {
                                    m_active_popup->dismiss();
                                    m_active_popup = nullptr;
                                }
                                item->last_action_message = "Removing " + dev.name + "...";
                                rebuild_preview_column();
                                std::weak_ptr<bool> weak_alive = m_alive;
                                std::thread([this, weak_alive, item, dev]() {
                                    BluetoothBackend::forget_device(dev.mac);
                                    if (auto* eng = AppEngine::instance()) {
                                        eng->post_delayed(500, [this, weak_alive, item, dev]() {
                                            auto a = weak_alive.lock();
                                            if (!a || !*a) return;
                                            BluetoothBackend::sync_item_state(item);
                                            item->last_action_message = "Removed device " + dev.name;
                                            deferred_rebuild_preview();
                                            notify_state_changed();
                                        });
                                    }
                                }).detach();
                            })
                            ->build();
                        btn_row->add_view(btn_forget);
                    }

                    if (dev.status == "Connected") {
                        auto btn_disc = ButtonBuilder::create()
                            ->text("Disconnect")
                            ->style(ButtonStyle::Standard)
                            ->textColor(config->colors.primary)
                            ->padding(10, 4)
                            ->cornerRadius(get_btn_radius(config))
                            ->onClick([this, item, dev]() {
                                if (m_active_popup) {
                                    m_active_popup->dismiss();
                                    m_active_popup = nullptr;
                                }
                                item->last_action_message = "Disconnecting " + dev.name + "...";
                                rebuild_preview_column();
                                std::weak_ptr<bool> weak_alive = m_alive;
                                std::thread([this, weak_alive, item, dev]() {
                                    BluetoothBackend::disconnect_device(dev.mac);
                                    if (auto* eng = AppEngine::instance()) {
                                        eng->post_delayed(800, [this, weak_alive, item]() {
                                            auto a = weak_alive.lock();
                                            if (!a || !*a) return;
                                            BluetoothBackend::sync_item_state(item);
                                            item->last_action_message = "Disconnected";
                                            deferred_rebuild_preview();
                                            notify_state_changed();
                                        });
                                    }
                                }).detach();
                            })
                            ->build();
                        btn_row->add_view(btn_disc);
                    } else if (dev.is_paired) {
                        auto btn_conn = ButtonBuilder::create()
                            ->text("Connect")
                            ->primary(true)
                            ->padding(10, 4)
                            ->cornerRadius(get_btn_radius(config))
                            ->onClick([this, item, dev]() {
                                if (m_active_popup) {
                                    m_active_popup->dismiss();
                                    m_active_popup = nullptr;
                                }
                                item->last_action_message = "Connecting to " + dev.name + "...";
                                rebuild_preview_column();
                                std::weak_ptr<bool> weak_alive = m_alive;
                                std::thread([this, weak_alive, item, dev]() {
                                    BluetoothBackend::connect_device(dev.mac);
                                    bool is_conn = false;
                                    for (int step = 0; step < 6; ++step) {
                                        std::this_thread::sleep_for(std::chrono::milliseconds(500));
                                        if (BluetoothBackend::is_device_connected(dev.mac)) {
                                            is_conn = true;
                                            break;
                                        }
                                    }
                                    if (auto* eng = AppEngine::instance()) {
                                        eng->post_delayed(0, [this, weak_alive, item, dev, is_conn]() {
                                            auto a = weak_alive.lock();
                                            if (!a || !*a) return;
                                            BluetoothBackend::sync_item_state(item);
                                            if (is_conn) {
                                                item->last_action_message = "Connected to " + dev.name;
                                            } else {
                                                item->last_action_message = "Connection failed to " + dev.name + " • Ensure device is powered on";
                                            }
                                            deferred_rebuild_preview();
                                            notify_state_changed();
                                        });
                                    }
                                }).detach();
                            })
                            ->build();
                        btn_row->add_view(btn_conn);
                    } else {
                        // "Tap to pair"
                        auto btn_pair = ButtonBuilder::create()
                            ->text("Pair & Connect")
                            ->primary(true)
                            ->padding(10, 4)
                            ->cornerRadius(get_btn_radius(config))
                            ->onClick([this, item, dev]() {
                                if (m_active_popup) {
                                    m_active_popup->dismiss();
                                    m_active_popup = nullptr;
                                }
                                BluetoothAgent::cache_device_name(dev.mac, dev.name);
                                item->last_action_message = "Pairing with " + dev.name + " • Confirm PIN on both devices...";
                                rebuild_preview_column();
                                std::weak_ptr<bool> weak_alive = m_alive;
                                std::thread([this, weak_alive, item, dev]() {
                                    BluetoothBackend::pair_and_connect(dev.mac);
                                    bool conn = false;
                                    for (int step = 0; step < 12; ++step) {
                                        std::this_thread::sleep_for(std::chrono::milliseconds(500));
                                        if (BluetoothBackend::is_device_connected(dev.mac)) {
                                            conn = true;
                                            break;
                                        }
                                    }
                                    if (auto* eng = AppEngine::instance()) {
                                        eng->post_delayed(0, [this, weak_alive, item, dev, conn]() {
                                            auto a = weak_alive.lock();
                                            if (!a || !*a) return;
                                            BluetoothBackend::sync_item_state(item);
                                            if (conn) {
                                                item->last_action_message = "Successfully paired and connected to " + dev.name;
                                            } else {
                                                bool is_p = false;
                                                for (const auto& d : item->bt_devices) {
                                                    if (d.mac == dev.mac && d.is_paired) {
                                                        is_p = true;
                                                        break;
                                                    }
                                                }
                                                if (is_p) {
                                                    item->last_action_message = "Paired with " + dev.name;
                                                } else if (!item->last_action_message.empty() && item->last_action_message.find("rejected") != std::string::npos) {
                                                    // Retain user rejection message
                                                } else {
                                                    item->last_action_message = "Pairing incomplete with " + dev.name;
                                                }
                                            }
                                            deferred_rebuild_preview();
                                            notify_state_changed();
                                        });
                                    }
                                }).detach();
                            })
                            ->build();
                        btn_row->add_view(btn_pair);
                    }

                    popup_col->add_view(btn_row);

                    m_active_popup = PopupWindowBuilder::create()
                        ->content(popup_col)
                        ->width(280)
                        ->elevation(6)
                        ->cornerRadius(get_card_radius(config))
                        ->dismissOnOutsideClick(true)
                        ->dismissOnEscape(true)
                        ->build();
                    m_active_popup->show_as_dropdown(dev_row_card, PopupGravity::BottomCenter);
                    return;
                }

                // Mock fallback
                for (size_t k = 0; k < item->bt_devices.size(); ++k) {
                    if (k == di) {
                        item->bt_devices[k].status = "Connected";
                        if (item->bt_devices[k].battery.empty()) {
                            item->bt_devices[k].battery = "85%";
                        }
                    } else if (item->bt_devices[k].status == "Connected") {
                        item->bt_devices[k].status = "Paired";
                    }
                }
                deferred_rebuild_preview();
                notify_state_changed();
            };

            dev_row_card->set_on_click_listener(on_dev_connect);
            dev_card->add_view(dev_row_card);
        }

        add_preview_card(dev_card);
    }

    return;
}


} // namespace miqu
