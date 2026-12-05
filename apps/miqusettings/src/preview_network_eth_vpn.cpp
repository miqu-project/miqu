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
void MillerView::render_ethernet_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    if (EthernetBackend::is_networkmanager_available()) {
        if (item->last_action_message.find("Enabling") == std::string::npos &&
            item->last_action_message.find("Disabling") == std::string::npos &&
            item->last_action_message.find("Renewing") == std::string::npos &&
            item->last_action_message.find("Applying") == std::string::npos &&
            item->last_action_message.find("Connecting") == std::string::npos) {
            EthernetBackend::sync_item_state(item);
        }
    }

    bool is_conn = (item->eth_profile.status == "Connected");
    bool has_carrier = item->eth_profile.has_carrier;
    // 1. Primary Ethernet Status Card
    auto eth_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(16, 14)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    std::string eth_icon = is_conn ? "network-wired" : (has_carrier ? "network-wired" : "network-wired-disconnected");
    auto eth_icon_view = ImageViewBuilder::create()
        ->source(eth_icon)
        ->targetSize(24)
        ->fitMode(FitMode::Contain)->autoTint(true)
        ->alpha(is_conn ? 1.0f : 0.6f)
        ->build();
    LayoutParams eicon_lp;
    eicon_lp.width = 24;
    eicon_lp.height = 24;
    eicon_lp.gravity = Gravity::CenterVertical;
    eth_card->add_view(eth_icon_view, eicon_lp);

    auto eth_lbl_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();

    auto eth_title = TextViewBuilder::create()
        ->text("Ethernet")
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    eth_lbl_box->add_view(eth_title);

    std::string eth_hint_str;
    if (is_conn) {
        eth_hint_str = item->eth_profile.iface + " • Connected (" + item->eth_profile.ip_address + ")";
        if (item->eth_profile.speed_mbps > 0) {
            eth_hint_str += " • " + std::to_string(item->eth_profile.speed_mbps) + " Mbps";
        }
    } else if (has_carrier) {
        eth_hint_str = item->eth_profile.iface + " • Physical Link Active • Disconnected";
    } else {
        eth_hint_str = item->eth_profile.iface + " • Cable Unplugged";
    }

    auto eth_hint = TextViewBuilder::create()
        ->text(eth_hint_str)
        ->caption(true)
        ->textColor(is_conn ? config->colors.primary : config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    eth_lbl_box->add_view(eth_hint);

    LayoutParams elbl_lp;
    elbl_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    elbl_lp.height = static_cast<int>(LayoutDimension::WrapContent);
    elbl_lp.weight = 1.0f;
    elbl_lp.gravity = Gravity::CenterVertical;
    eth_card->add_view(eth_lbl_box, elbl_lp);

    // Status Badge
    std::string badge_text = is_conn ? "✓ Connected" : (has_carrier ? "Link Active" : "Unplugged");
    auto badge_tv = TextViewBuilder::create()
        ->text(badge_text)
        ->caption(true)
        ->textColor(is_conn ? config->colors.primary : config->colors.on_surface_variant)
        ->build();

    auto badge_card = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(is_conn ? config->colors.primary_container.with_alpha(0.35f) : config->colors.surface_variant.with_alpha(0.5f))
        ->cornerRadius(get_inner_radius(config))
        ->elevation(0)
        ->padding(8, 4)
        ->addView(badge_tv)
        ->build();
    LayoutParams badge_lp;
    badge_lp.width = static_cast<int>(LayoutDimension::WrapContent);
    badge_lp.height = static_cast<int>(LayoutDimension::WrapContent);
    badge_lp.gravity = Gravity::CenterVertical;
    eth_card->add_view(badge_card, badge_lp);

    add_preview_card(eth_card);

    // 2. Wired Connection & Configuration Card
    auto profile_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(10)

            ->padding(16, 14)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        // Header row with "Wired Connection" title and action buttons
        auto header_row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->gravity(Gravity::CenterVertical)
            ->spacing(8)
            ->build();

        auto header_title = TextViewBuilder::create()
            ->text("Wired Connection")
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();
        LayoutParams ht_lp;
        ht_lp.width = static_cast<int>(LayoutDimension::MatchParent);
        ht_lp.weight = 1.0f;
        ht_lp.gravity = Gravity::CenterVertical;
        header_row->add_view(header_title, ht_lp);

        // Copy IP button (if assigned)
        if (is_conn && !item->eth_profile.ip_address.empty() && item->eth_profile.ip_address != "None") {
            auto copy_btn = ButtonBuilder::create()
                ->text("Copy IP")
                ->style(ButtonStyle::Standard)
                ->textColor(config->colors.on_surface_variant)
                ->padding(10, 4)
                ->cornerRadius(get_btn_radius(config))
                ->onClick([this, item]() {
                    EthernetBackend::copy_to_clipboard(item->eth_profile.ip_address);
                    item->last_action_message = "Copied " + item->eth_profile.ip_address + " to clipboard";
                    rebuild_preview_column();
                })
                ->build();
            LayoutParams cpy_lp;
            cpy_lp.width = static_cast<int>(LayoutDimension::WrapContent);
            cpy_lp.height = 28;
            cpy_lp.gravity = Gravity::CenterVertical;
            header_row->add_view(copy_btn, cpy_lp);
        }

        // Renew DHCP button (when carrier active and in DHCP mode)
        if (has_carrier && item->eth_profile.mode.find("DHCP") != std::string::npos) {
            auto on_renew = [this, item]() {
                item->last_action_message = "Renewing DHCP lease...";
                rebuild_preview_column();
                std::weak_ptr<bool> weak_alive = m_alive;
                std::thread([this, weak_alive, item]() {
                    bool ok = EthernetBackend::configure_ipv4_auto(item->eth_profile.name);
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(1200, [this, weak_alive, item, ok]() {
                            auto a = weak_alive.lock();
                            if (!a || !*a) return;
                            EthernetBackend::sync_item_state(item);
                            if (ok && item->eth_profile.ip_address != "None") {
                                item->last_action_message = "DHCP lease renewed • IPv4 " + item->eth_profile.ip_address;
                            } else {
                                item->last_action_message = "DHCP lease renewed";
                            }
                            deferred_rebuild_preview();
                            notify_state_changed();
                        });
                    }
                }).detach();
            };

            auto renew_btn = ButtonBuilder::create()
                ->text("Renew DHCP")
                ->style(ButtonStyle::Standard)
                ->textColor(config->colors.primary)
                ->padding(10, 4)
                ->cornerRadius(get_btn_radius(config))
                ->onClick(on_renew)
                ->build();

            LayoutParams renew_lp;
            renew_lp.width = static_cast<int>(LayoutDimension::WrapContent);
            renew_lp.height = 28;
            renew_lp.gravity = Gravity::CenterVertical;
            header_row->add_view(renew_btn, renew_lp);
        }

        // Configure button (opens popup modal for IPv4 settings)
        auto config_btn = ButtonBuilder::create()
            ->icon("preferences-system")
            ->text("Configure")
            ->style(ButtonStyle::Standard)
            ->textColor(config->colors.primary)
            ->padding(10, 4)
            ->cornerRadius(get_btn_radius(config))
            ->build();

        config_btn->set_on_click_listener([this, item, config, config_btn]() {
            if (m_active_popup) {
                m_active_popup->dismiss();
                m_active_popup = nullptr;
            }

            auto popup_col = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->padding(16, 14)
                ->spacing(12)
                ->backgroundColor(config->colors.surface)
                ->build();

            auto p_title = TextViewBuilder::create()
                ->text("Configure IPv4 Network")
                ->textSize(config->metrics.font_size)
                ->textColor(config->colors.on_surface)
                ->bold(true)
                ->build();
            popup_col->add_view(p_title);

            auto p_desc = TextViewBuilder::create()
                ->text("Choose whether to obtain your IP address automatically via DHCP or specify static parameters.")
                ->caption(true)
                ->textColor(config->colors.on_surface_variant)
                ->build();
            popup_col->add_view(p_desc);

            // Mode Selector Row
            auto mode_row = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->spacing(8)
                ->build();

            bool is_manual_initial = (item->eth_profile.mode.find("Manual") != std::string::npos ||
                                      item->eth_profile.mode.find("Static") != std::string::npos);
            auto is_manual_ref = std::make_shared<bool>(is_manual_initial);

            auto btn_dhcp = ButtonBuilder::create()
                ->text("Automatic (DHCP)")
                ->textSize(config->metrics.caption_size)
                ->style(ButtonStyle::Standard)
                ->primary(!*is_manual_ref)
                ->backgroundColor(!*is_manual_ref ? config->colors.primary : config->colors.surface_variant)
                ->textColor(!*is_manual_ref ? config->colors.on_primary : config->colors.on_surface)
                ->cornerRadius(get_btn_radius(config))
                ->padding(12, 6)
                ->build();
            LayoutParams dhcp_lp;
            dhcp_lp.width = 0;
            dhcp_lp.weight = 1.0f;
            dhcp_lp.height = 32;
            mode_row->add_view(btn_dhcp, dhcp_lp);

            auto btn_static = ButtonBuilder::create()
                ->text("Manual (Static IP)")
                ->textSize(config->metrics.caption_size)
                ->style(ButtonStyle::Standard)
                ->primary(*is_manual_ref)
                ->backgroundColor(*is_manual_ref ? config->colors.primary : config->colors.surface_variant)
                ->textColor(*is_manual_ref ? config->colors.on_primary : config->colors.on_surface)
                ->cornerRadius(get_btn_radius(config))
                ->padding(12, 6)
                ->build();
            LayoutParams static_lp;
            static_lp.width = 0;
            static_lp.weight = 1.0f;
            static_lp.height = 32;
            mode_row->add_view(btn_static, static_lp);

            popup_col->add_view(mode_row);

            // Manual fields container
            auto manual_container = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(8)
                ->build();
            manual_container->set_visibility(*is_manual_ref ? Visibility::Visible : Visibility::Gone);

            auto ip_lbl = TextViewBuilder::create()
                ->text("IP Address & Subnet (e.g. 192.168.1.100/24)")
                ->caption(true)
                ->textColor(config->colors.on_surface_variant)
                ->build();
            manual_container->add_view(ip_lbl);

            std::string def_ip = (item->eth_profile.ip_address != "None" && !item->eth_profile.ip_address.empty())
                ? (item->eth_profile.ip_address + "/" + (item->eth_profile.ipv4_prefix.empty() ? "24" : item->eth_profile.ipv4_prefix))
                : "";
            auto ip_edit = EditTextBuilder::create()
                ->text(def_ip)
                ->hint("192.168.1.100/24")
                ->editable(true)
                ->padding(10, 6)
                ->build();
            LayoutParams ipe_lp;
            ipe_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            ipe_lp.height = 34;
            manual_container->add_view(ip_edit, ipe_lp);

            auto gw_lbl = TextViewBuilder::create()
                ->text("Default Gateway (Router IP)")
                ->caption(true)
                ->textColor(config->colors.on_surface_variant)
                ->build();
            manual_container->add_view(gw_lbl);

            std::string def_gw = (item->eth_profile.gateway != "None") ? item->eth_profile.gateway : "";
            auto gw_edit = EditTextBuilder::create()
                ->text(def_gw)
                ->hint("192.168.1.1")
                ->editable(true)
                ->padding(10, 6)
                ->build();
            LayoutParams gwe_lp;
            gwe_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            gwe_lp.height = 34;
            manual_container->add_view(gw_edit, gwe_lp);

            auto dns_lbl = TextViewBuilder::create()
                ->text("DNS Servers (comma separated)")
                ->caption(true)
                ->textColor(config->colors.on_surface_variant)
                ->build();
            manual_container->add_view(dns_lbl);

            std::string def_dns = (item->eth_profile.dns != "None") ? item->eth_profile.dns : "";
            auto dns_edit = EditTextBuilder::create()
                ->text(def_dns)
                ->hint("1.1.1.1, 8.8.8.8")
                ->editable(true)
                ->padding(10, 6)
                ->build();
            LayoutParams dnse_lp;
            dnse_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            dnse_lp.height = 34;
            manual_container->add_view(dns_edit, dnse_lp);

            popup_col->add_view(manual_container);

            btn_dhcp->set_on_click_listener([btn_dhcp, btn_static, manual_container, config, is_manual_ref]() {
                *is_manual_ref = false;
                btn_dhcp->set_primary(true);
                btn_dhcp->set_background_color(config->colors.primary);
                btn_dhcp->set_text_color(config->colors.on_primary);
                btn_static->set_primary(false);
                btn_static->set_background_color(config->colors.surface_variant);
                btn_static->set_text_color(config->colors.on_surface);
                manual_container->set_visibility(Visibility::Gone);
            });

            btn_static->set_on_click_listener([btn_dhcp, btn_static, manual_container, config, is_manual_ref]() {
                *is_manual_ref = true;
                btn_static->set_primary(true);
                btn_static->set_background_color(config->colors.primary);
                btn_static->set_text_color(config->colors.on_primary);
                btn_dhcp->set_primary(false);
                btn_dhcp->set_background_color(config->colors.surface_variant);
                btn_dhcp->set_text_color(config->colors.on_surface);
                manual_container->set_visibility(Visibility::Visible);
            });

            // Dialog buttons row: Cancel / Save
            auto btn_row = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->spacing(8)
                ->gravity(Gravity::Right)
                ->build();

            auto cancel_btn = ButtonBuilder::create()
                ->text("Cancel")
                ->style(ButtonStyle::Standard)
                ->textColor(config->colors.on_surface_variant)
                ->padding(12, 6)
                ->cornerRadius(get_btn_radius(config))
                ->onClick([this]() {
                    if (m_active_popup) {
                        m_active_popup->dismiss();
                        m_active_popup = nullptr;
                    }
                })
                ->build();
            btn_row->add_view(cancel_btn);

            auto save_btn = ButtonBuilder::create()
                ->text("Save & Apply")
                ->style(ButtonStyle::Standard)
                ->primary(true)
                ->textColor(config->colors.on_primary)
                ->backgroundColor(config->colors.primary)
                ->padding(12, 6)
                ->cornerRadius(get_btn_radius(config))
                ->onClick([this, item, is_manual_ref, ip_edit, gw_edit, dns_edit]() {
                    bool manual = *is_manual_ref;
                    std::string ip = ip_edit ? ip_edit->get_text() : "";
                    std::string gw = gw_edit ? gw_edit->get_text() : "";
                    std::string dns = dns_edit ? dns_edit->get_text() : "";

                    if (m_active_popup) {
                        m_active_popup->dismiss();
                        m_active_popup = nullptr;
                    }

                    item->last_action_message = manual ? "Applying static IPv4 configuration..." : "Applying Automatic (DHCP)...";
                    rebuild_preview_column();

                    std::weak_ptr<bool> weak_alive = m_alive;
                    std::thread([this, weak_alive, item, manual, ip, gw, dns]() {
                        bool ok = false;
                        if (!manual) {
                            ok = EthernetBackend::configure_ipv4_auto(item->eth_profile.name);
                        } else {
                            ok = EthernetBackend::configure_ipv4_manual(item->eth_profile.name, ip, gw, dns);
                        }
                        if (auto* eng = AppEngine::instance()) {
                            eng->post_delayed(1200, [this, weak_alive, item, ok]() {
                                auto a = weak_alive.lock();
                                if (!a || !*a) return;
                                EthernetBackend::sync_item_state(item);
                                item->last_action_message = ok ? "Network configuration applied" : "Failed to apply network configuration";
                                deferred_rebuild_preview();
                                notify_state_changed();
                            });
                        }
                    }).detach();
                })
                ->build();
            btn_row->add_view(save_btn);

            popup_col->add_view(btn_row);

            m_active_popup = PopupWindowBuilder::create()
                ->content(popup_col)
                ->width(360)
                ->elevation(6)
                ->cornerRadius(get_card_radius(config))
                ->dismissOnOutsideClick(true)
                ->dismissOnEscape(true)
                ->build();
            m_active_popup->show_as_dropdown(config_btn, PopupGravity::BottomEnd);
        });

        LayoutParams cfg_lp;
        cfg_lp.width = static_cast<int>(LayoutDimension::WrapContent);
        cfg_lp.height = 28;
        cfg_lp.gravity = Gravity::CenterVertical;
        header_row->add_view(config_btn, cfg_lp);

        profile_card->add_view(header_row);

        // Feedback message
        if (!item->last_action_message.empty()) {
            auto action_status = TextViewBuilder::create()
                ->text(item->last_action_message)
                ->caption(true)
                ->textColor(config->colors.primary)
                ->build();
            profile_card->add_view(action_status);
        }

        // Active Connection Highlight or Link Status
        if (is_conn) {
            auto conn_row_content = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->padding(10, 8)
                ->spacing(12)
                ->build();

            auto conn_icon = ImageViewBuilder::create()
                ->source("network-wired")
                ->targetSize(20)
                ->fitMode(FitMode::Contain)->autoTint(true)
                ->build();
            LayoutParams cicon_lp;
            cicon_lp.width = 20;
            cicon_lp.height = 20;
            cicon_lp.gravity = Gravity::CenterVertical;
            conn_row_content->add_view(conn_icon, cicon_lp);

            auto text_box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(2)
                ->build();

            auto profile_name = TextViewBuilder::create()
                ->text(item->eth_profile.name)
                ->textSize(config->metrics.font_size)
                ->textColor(config->colors.primary)
                ->build();
            text_box->add_view(profile_name);

            auto profile_sub = TextViewBuilder::create()
                ->text(item->eth_profile.mode + " • " + item->eth_profile.status)
                ->caption(true)
                ->textColor(config->colors.primary)
                ->build();
            text_box->add_view(profile_sub);

            LayoutParams tb_lp;
            tb_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            tb_lp.weight = 1.0f;
            tb_lp.gravity = Gravity::CenterVertical;
            conn_row_content->add_view(text_box, tb_lp);

            auto check_view = TextViewBuilder::create()
                ->text("✓")
                ->textSize(config->metrics.font_size)
                ->textColor(config->colors.primary)
                ->build();
            LayoutParams chk_lp;
            chk_lp.width = static_cast<int>(LayoutDimension::WrapContent);
            chk_lp.gravity = Gravity::CenterVertical;
            conn_row_content->add_view(check_view, chk_lp);

            auto conn_row_card = CardViewBuilder::create()
                ->style(CardStyle::Filled)
                ->backgroundColor(config->colors.primary_container.with_alpha(0.35f))
                ->cornerRadius(get_inner_radius(config))
                ->elevation(0)
                ->addView(conn_row_content)
                ->build();
            profile_card->add_view(conn_row_card);

            // IP Parameters Details Table
            std::vector<std::pair<std::string, std::string>> ip_params = {
                {"IP Address", item->eth_profile.ip_address + (item->eth_profile.ipv4_prefix.empty() ? "" : " (/" + item->eth_profile.ipv4_prefix + ")")},
                {"Subnet Mask", item->eth_profile.subnet},
                {"Default Gateway", item->eth_profile.gateway},
                {"DNS Servers", item->eth_profile.dns}
            };
            if (!item->eth_profile.mac_address.empty()) {
                ip_params.push_back({"MAC Address", item->eth_profile.mac_address});
            }

            for (const auto& [k, v] : ip_params) {
                auto row = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->padding(2, 2)
                    ->build();

                auto k_view = TextViewBuilder::create()
                    ->text(k)
                    ->caption(true)
                    ->textColor(config->colors.on_surface_variant)
                    ->build();
                LayoutParams k_lp;
                k_lp.width = 140;
                row->add_view(k_view, k_lp);

                auto v_view = TextViewBuilder::create()
                    ->text(v)
                    ->caption(true)
                    ->textColor(config->colors.on_surface)
                    ->build();
                LayoutParams v_lp;
                v_lp.width = static_cast<int>(LayoutDimension::MatchParent);
                v_lp.weight = 1.0f;
                row->add_view(v_view, v_lp);

                profile_card->add_view(row);
            }
        } else if (has_carrier) {
            // Physical carrier active, but connection profile disconnected
            auto link_box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->padding(10, 8)
                ->spacing(12)
                ->gravity(Gravity::CenterVertical)
                ->build();

            auto conn_icon = ImageViewBuilder::create()
                ->source("network-wired")
                ->targetSize(20)
                ->fitMode(FitMode::Contain)->autoTint(true)
                ->build();
            LayoutParams cicon_lp;
            cicon_lp.width = 20;
            cicon_lp.height = 20;
            cicon_lp.gravity = Gravity::CenterVertical;
            link_box->add_view(conn_icon, cicon_lp);

            auto text_box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(2)
                ->build();

            auto profile_name = TextViewBuilder::create()
                ->text(item->eth_profile.name)
                ->textSize(config->metrics.font_size)
                ->textColor(config->colors.on_surface)
                ->build();
            text_box->add_view(profile_name);

            auto profile_sub = TextViewBuilder::create()
                ->text("Physical Link Active • Disconnected")
                ->caption(true)
                ->textColor(config->colors.on_surface_variant)
                ->build();
            text_box->add_view(profile_sub);

            LayoutParams tb_lp;
            tb_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            tb_lp.weight = 1.0f;
            tb_lp.gravity = Gravity::CenterVertical;
            link_box->add_view(text_box, tb_lp);

            auto connect_btn = ButtonBuilder::create()
                ->text("Connect")
                ->style(ButtonStyle::Standard)
                ->primary(true)
                ->textColor(config->colors.on_primary)
                ->backgroundColor(config->colors.primary)
                ->padding(12, 4)
                ->cornerRadius(get_btn_radius(config))
                ->onClick([this, item]() {
                    item->last_action_message = "Connecting " + item->eth_profile.name + "...";
                    rebuild_preview_column();
                    std::string con_name = item->eth_profile.name;
                    std::weak_ptr<bool> weak_alive = m_alive;
                    std::thread([this, weak_alive, item, con_name]() {
                        bool ok = exec_capture({"nmcli", "connection", "up", con_name}).ok();
                        if (auto* eng = AppEngine::instance()) {
                            eng->post_delayed(1200, [this, weak_alive, item, ok]() {
                                auto a = weak_alive.lock();
                                if (!a || !*a) return;
                                EthernetBackend::sync_item_state(item);
                                item->last_action_message = (item->eth_profile.status == "Connected")
                                    ? "Connected"
                                    : (ok ? "Connection requested" : "Failed to activate Ethernet connection");
                                deferred_rebuild_preview();
                                notify_state_changed();
                            });
                        }
                    }).detach();
                })
                ->build();
            LayoutParams conn_lp;
            conn_lp.width = static_cast<int>(LayoutDimension::WrapContent);
            conn_lp.height = 28;
            link_box->add_view(connect_btn, conn_lp);

            auto link_card = CardViewBuilder::create()
                ->style(CardStyle::Filled)
                ->backgroundColor(config->colors.surface_variant.with_alpha(0.5f))
                ->cornerRadius(get_inner_radius(config))
                ->elevation(0)
                ->addView(link_box)
                ->build();
            profile_card->add_view(link_card);
        } else {
            // Cable unplugged
            auto unplugged_box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->padding(12, 10)
                ->spacing(12)
                ->gravity(Gravity::CenterVertical)
                ->build();

            auto u_icon = ImageViewBuilder::create()
                ->source("network-wired-disconnected")
                ->targetSize(20)
                ->fitMode(FitMode::Contain)->autoTint(true)
                ->alpha(0.6f)
                ->build();
            LayoutParams uicon_lp;
            uicon_lp.width = 20;
            uicon_lp.height = 20;
            uicon_lp.gravity = Gravity::CenterVertical;
            unplugged_box->add_view(u_icon, uicon_lp);

            auto u_text_box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(2)
                ->build();

            auto u_title = TextViewBuilder::create()
                ->text("Cable Unplugged")
                ->textSize(config->metrics.font_size)
                ->textColor(config->colors.on_surface)
                ->build();
            u_text_box->add_view(u_title);

            auto u_desc = TextViewBuilder::create()
                ->text("No physical Ethernet link detected on interface " + item->eth_profile.iface + ". Connect an RJ-45 cable to activate.")
                ->caption(true)
                ->textColor(config->colors.on_surface_variant.with_alpha(0.8f))
                ->build();
            u_text_box->add_view(u_desc);

            LayoutParams utb_lp;
            utb_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            utb_lp.weight = 1.0f;
            utb_lp.gravity = Gravity::CenterVertical;
            unplugged_box->add_view(u_text_box, utb_lp);

            auto u_card = CardViewBuilder::create()
                ->style(CardStyle::Filled)
                ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
                ->cornerRadius(get_inner_radius(config))
                ->elevation(0)
                ->addView(unplugged_box)
                ->build();
            profile_card->add_view(u_card);
        }

        add_preview_card(profile_card);

    return;
}


void MillerView::render_airplane_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    // 1. Live synchronization with AirplaneBackend
    AirplaneBackend::sync_item_state(item);
    auto state = AirplaneBackend::get_state();

    // 1. Airplane Mode Primary Switch Card
    auto airplane_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(16, 14)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto plane_icon = ImageViewBuilder::create()
        ->source("airplane-mode")
        ->targetSize(24)
        ->fitMode(FitMode::Contain)->autoTint(true)
        ->alpha(state.is_airplane_mode ? 1.0f : 0.6f)
        ->build();
    LayoutParams picon_lp;
    picon_lp.width = 24;
    picon_lp.height = 24;
    picon_lp.gravity = Gravity::CenterVertical;
    airplane_card->add_view(plane_icon, picon_lp);

    auto plane_lbl_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();

    auto plane_title = TextViewBuilder::create()
        ->text("Airplane Mode")
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    plane_lbl_box->add_view(plane_title);

    std::string plane_sub = state.is_airplane_mode
        ? "Ultimate air-gapped isolation • Outer network connectivity severed"
        : "Standard operational mode • Wireless & wired communications active";
    auto plane_hint = TextViewBuilder::create()
        ->text(plane_sub)
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    plane_lbl_box->add_view(plane_hint);

    LayoutParams plbl_lp;
    plbl_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    plbl_lp.height = static_cast<int>(LayoutDimension::WrapContent);
    plbl_lp.weight = 1.0f;
    plbl_lp.gravity = Gravity::CenterVertical;
    airplane_card->add_view(plane_lbl_box, plbl_lp);

    auto primary_sw = SwitchBuilder::create()
        ->checked(state.is_airplane_mode)
        ->onCheckedChanged([this, item](bool checked) {
            AirplaneBackend::set_airplane_mode(checked);
            AirplaneBackend::sync_item_state(item);
            rebuild_current_column();
            deferred_rebuild_preview(50);
            notify_state_changed();
        })
        ->build();

    LayoutParams sw_lp;
    sw_lp.width = 44;
    sw_lp.height = 24;
    sw_lp.gravity = Gravity::CenterVertical;
    airplane_card->add_view(primary_sw, sw_lp);
    add_preview_card(airplane_card);

    // 2. Subsystems Protection & Isolation Grid Card
    auto info_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(8)
        ->padding(16, 14)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto info_title = TextViewBuilder::create()
        ->text("Communications Subsystems & Isolation")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    info_card->add_view(info_title);

    struct SubsystemImpact {
        std::string name;
        std::string icon;
        std::string desc;
        bool is_blocked;
    };

    std::vector<SubsystemImpact> subsystems = {
        {"Wi-Fi Radio (802.11)", "network-wireless", "Shuts down wireless transmitters, background probe requests, and AP associations", state.wifi_blocked || state.is_airplane_mode},
        {"Bluetooth Controller", "bluetooth", "Powers off Bluetooth hardware, halts BLE advertising, peripherals, and discovery", state.bluetooth_blocked || state.is_airplane_mode},
        {"Wired Ethernet & LAN", "network-wired", "Drops physical network links, releases DHCP leases, and flushes default routes", !state.global_networking_enabled || state.is_airplane_mode},
        {"Cellular & WWAN", "network-cellular-signal-good", "Powers down mobile broadband modems, SIM card interfaces, and packet data", state.wwan_blocked || state.is_airplane_mode},
        {"Global Network Stack", "network-workgroup", "Halts NetworkManager daemon sockets, active VPN tunnels, and wireguard bridges", !state.global_networking_enabled || state.is_airplane_mode}
    };

    for (const auto& sub : subsystems) {
        auto row_content = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->padding(10, 8)
            ->spacing(12)
            ->gravity(Gravity::CenterVertical)
            ->build();

        auto r_icon = ImageViewBuilder::create()
            ->source(sub.icon)
            ->targetSize(20)
            ->fitMode(FitMode::Contain)->autoTint(true)
            ->alpha(sub.is_blocked ? 0.5f : 1.0f)
            ->build();
        LayoutParams ricon_lp;
        ricon_lp.width = 20;
        ricon_lp.height = 20;
        ricon_lp.gravity = Gravity::CenterVertical;
        row_content->add_view(r_icon, ricon_lp);

        auto text_box = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(2)
            ->build();

        auto r_name = TextViewBuilder::create()
            ->text(sub.name)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();
        text_box->add_view(r_name);

        auto r_desc = TextViewBuilder::create()
            ->text(sub.desc)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
            ->build();
        text_box->add_view(r_desc);

        LayoutParams tb_lp;
        tb_lp.width = static_cast<int>(LayoutDimension::MatchParent);
        tb_lp.weight = 1.0f;
        tb_lp.gravity = Gravity::CenterVertical;
        row_content->add_view(text_box, tb_lp);

        std::string status_str = sub.is_blocked ? "Isolated" : "Active";
        Color badge_bg = sub.is_blocked ? config->colors.surface_variant.with_alpha(0.6f) : config->colors.primary_container.with_alpha(0.45f);
        Color badge_fg = sub.is_blocked ? config->colors.on_surface_variant : config->colors.primary;

        auto status_view = TextViewBuilder::create()
            ->text(status_str)
            ->caption(true)
            ->textColor(badge_fg)
            ->padding(8, 4)
            ->build();

        auto pill = CardViewBuilder::create()
            ->style(CardStyle::Filled)
            ->backgroundColor(badge_bg)
            ->cornerRadius(get_btn_radius(config))
            ->elevation(0)
            ->addView(status_view)
            ->build();

        LayoutParams pill_lp;
        pill_lp.width = static_cast<int>(LayoutDimension::WrapContent);
        pill_lp.height = static_cast<int>(LayoutDimension::WrapContent);
        pill_lp.gravity = Gravity::CenterVertical;
        row_content->add_view(pill, pill_lp);

        Color row_bg = sub.is_blocked ? config->colors.surface_variant.with_alpha(0.18f) : Color::transparent();
        auto row_card = CardViewBuilder::create()
            ->style(CardStyle::Filled)
            ->backgroundColor(row_bg)
            ->cornerRadius(get_inner_radius(config))
            ->elevation(0)
            ->addView(row_content)
            ->build();

        info_card->add_view(row_card);
    }
    add_preview_card(info_card);

    // 3. Hardware RFKill Devices Card (Physical & Kernel Devices from /sys/class/rfkill)
    if (!state.radios.empty()) {
        auto rf_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(6)
            ->padding(16, 14)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        auto rf_title = TextViewBuilder::create()
            ->text("Kernel RFKill Hardware Switches")
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
            ->build();
        rf_card->add_view(rf_title);

        for (const auto& dev : state.radios) {
            auto dev_row = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->padding(10, 6)
                ->spacing(10)
                ->gravity(Gravity::CenterVertical)
                ->build();

            std::string dev_label = dev.name + " (" + dev.type + ")";
            auto dev_name_tv = TextViewBuilder::create()
                ->text(dev_label)
                ->textSize(config->metrics.font_size)
                ->textColor(config->colors.on_surface)
                ->build();
            dev_row->add_view(dev_name_tv, LayoutParams(static_cast<int>(LayoutDimension::MatchParent), static_cast<int>(LayoutDimension::WrapContent), 1.0f));

            std::string rf_status = dev.hard_blocked ? "Hard Blocked" : (dev.soft_blocked ? "Soft Blocked" : "Unblocked");
            Color rf_fg = (dev.hard_blocked || dev.soft_blocked) ? config->colors.on_surface_variant : config->colors.primary;
            Color rf_bg = (dev.hard_blocked || dev.soft_blocked) ? config->colors.surface_variant.with_alpha(0.6f) : config->colors.primary_container.with_alpha(0.45f);

            auto dev_badge = TextViewBuilder::create()
                ->text(rf_status)
                ->caption(true)
                ->textColor(rf_fg)
                ->padding(8, 3)
                ->build();

            auto dev_pill = CardViewBuilder::create()
                ->style(CardStyle::Filled)
                ->backgroundColor(rf_bg)
                ->cornerRadius(get_chip_radius(config))
                ->elevation(0)
                ->addView(dev_badge)
                ->build();
            dev_row->add_view(dev_pill, LayoutParams(static_cast<int>(LayoutDimension::WrapContent), static_cast<int>(LayoutDimension::WrapContent), Gravity::CenterVertical));

            rf_card->add_view(dev_row);
        }
        add_preview_card(rf_card);
    }
}

void MillerView::render_vpn_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    // 0. Live synchronization with backend if available and not actively transitioning
    if (VpnBackend::is_available()) {
        if (item->last_action_message.find("Connecting") == std::string::npos &&
            item->last_action_message.find("Disconnecting") == std::string::npos &&
            item->last_action_message.find("Importing") == std::string::npos) {
            VpnBackend::sync_item_state(item);
        }
    }

    // 1. VPN Profiles & Connection Card (only shown when real profiles exist)
    if (!item->vpn_cfg.profiles.empty()) {
        auto prof_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(10)
            ->padding(16, 14)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        std::vector<std::string> profile_names;
        int selected_prof_idx = 0;
        for (size_t i = 0; i < item->vpn_cfg.profiles.size(); ++i) {
            profile_names.push_back(item->vpn_cfg.profiles[i].name);
            if (item->vpn_cfg.profiles[i].name == item->vpn_cfg.active_profile) {
                selected_prof_idx = static_cast<int>(i);
            }
        }

        const VpnProfile* active_prof_ptr = &item->vpn_cfg.profiles[selected_prof_idx];

        auto ep_val = TextViewBuilder::create()
            ->text(active_prof_ptr->endpoint)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();

        auto ip_val = TextViewBuilder::create()
            ->text(active_prof_ptr->client_ip)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
            ->build();

        auto prof_spinner = SpinnerBuilder::create()
            ->items(profile_names)
            ->selectedIndex(selected_prof_idx)
            ->fontSize(config->metrics.font_size)
            ->padding(12, 6)
            ->cornerRadius(get_inner_radius(config))
            ->onItemSelected([item, ep_val, ip_val](int idx, const std::string& val) {
                if (idx >= 0 && idx < static_cast<int>(item->vpn_cfg.profiles.size())) {
                    item->vpn_cfg.active_profile = val;
                    const auto& p = item->vpn_cfg.profiles[idx];
                    ep_val->set_text(p.endpoint);
                    ip_val->set_text(p.client_ip);
                    ep_val->request_redraw();
                    ip_val->request_redraw();
                }
            })
            ->build();
        LayoutParams psp_lp(static_cast<int>(LayoutDimension::MatchParent), 36);
        prof_card->add_view(prof_spinner, psp_lp);

        // Endpoint details box
        auto detail_box = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(3)
            ->padding(10, 8)
            ->backgroundColor(config->colors.surface_variant.with_alpha(0.2f))
            ->cornerRadius(get_inner_radius(config))
            ->build();

        auto ep_caption = TextViewBuilder::create()
            ->text("Server Endpoint & Client Address")
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
            ->build();
        detail_box->add_view(ep_caption);
        detail_box->add_view(ep_val);
        detail_box->add_view(ip_val);
        prof_card->add_view(detail_box);

        // Profile action buttons row
        auto act_row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->spacing(8)
            ->gravity(Gravity::Right | Gravity::CenterVertical)
            ->build();

        bool selected_is_connected = item->vpn_cfg.connected &&
                                     active_prof_ptr->name == item->vpn_cfg.active_profile &&
                                     active_prof_ptr->is_active;

        auto conn_btn = ButtonBuilder::create()
            ->text(selected_is_connected ? "Disconnect" : "Connect")
            ->style(ButtonStyle::Standard)
            ->primary(!selected_is_connected)
            ->textColor(selected_is_connected ? config->colors.on_surface : config->colors.on_primary)
            ->backgroundColor(selected_is_connected ? config->colors.surface_variant.with_alpha(0.6f) : config->colors.primary)
            ->padding(14, 6)
            ->cornerRadius(get_btn_radius(config))
            ->onClick([this, item, selected_is_connected]() {
                bool conn = !selected_is_connected;
                std::string prof = item->vpn_cfg.active_profile;
                if (conn && prof.empty() && !item->vpn_cfg.profiles.empty()) {
                    prof = item->vpn_cfg.profiles[0].name;
                    item->vpn_cfg.active_profile = prof;
                }
                item->last_action_message = conn ? ("Connecting to " + prof + "...") : "Disconnecting...";
                rebuild_preview_column();
                std::weak_ptr<bool> weak_alive = m_alive;
                std::thread([this, weak_alive, item, conn, prof]() {
                    bool ok = conn ? VpnBackend::connect_profile(prof) : VpnBackend::disconnect();
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(350, [this, weak_alive, item, ok, conn]() {
                            auto a = weak_alive.lock();
                            if (!a || !*a) return;
                            VpnBackend::sync_item_state(item);
                            item->last_action_message = ok
                                ? (conn ? "Connected successfully" : "Disconnected successfully")
                                : "Failed to update VPN connection";
                            rebuild_preview_column();
                            rebuild_current_column();
                            notify_state_changed();
                        });
                    }
                }).detach();
            })
            ->build();
        LayoutParams cb_lp(static_cast<int>(LayoutDimension::WrapContent), 32);
        act_row->add_view(conn_btn, cb_lp);

        auto del_btn = ButtonBuilder::create()
            ->text("Delete")
            ->flat(true)
            ->textColor(config->colors.on_surface_variant)
            ->padding(10, 6)
            ->cornerRadius(get_btn_radius(config))
            ->onClick([this, item]() {
                std::string prof = item->vpn_cfg.active_profile;
                if (prof.empty()) return;
                bool ok = VpnBackend::delete_profile(prof);
                VpnBackend::sync_item_state(item);
                item->last_action_message = ok ? ("Deleted profile: " + prof) : ("Failed to delete profile: " + prof);
                rebuild_preview_column();
                rebuild_current_column();
                notify_state_changed();
            })
            ->build();
        LayoutParams db_lp(static_cast<int>(LayoutDimension::WrapContent), 32);
        act_row->add_view(del_btn, db_lp);

        prof_card->add_view(act_row);
        add_preview_card(prof_card);
    }

    // 2. Import VPN Profile Card (.conf / .ovpn with Browse file picker)
    auto import_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(10)
        ->padding(16, 14)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto import_title = TextViewBuilder::create()
        ->text(item->vpn_cfg.profiles.empty()
               ? "No VPN profiles configured — import a WireGuard (.conf) or OpenVPN (.ovpn) file"
               : "Import VPN profile (.conf / .ovpn)")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    import_card->add_view(import_title);

    auto file_edit = EditTextBuilder::create()
        ->text("")
        ->hint("Path to .conf or .ovpn file")
        ->padding(12, 8)
        ->build();
    LayoutParams fe_lp;
    fe_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    fe_lp.height = 36;
    import_card->add_view(file_edit, fe_lp);

    auto import_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(8)
        ->gravity(Gravity::Right | Gravity::CenterVertical)
        ->build();

    auto browse_btn = ButtonBuilder::create()
        ->text("Browse...")
        ->style(ButtonStyle::Outlined)
        ->padding(12, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, item, file_edit]() {
            std::weak_ptr<bool> weak_alive = m_alive;
            uint64_t gen = m_preview_load_gen;
            std::thread([this, weak_alive, gen, item, file_edit]() {
                ProcessResult res;
                if (exec_capture({"which", "zenity"}).ok()) {
                    res = exec_capture({
                        "zenity", "--file-selection", "--title=Select VPN Profile",
                        "--file-filter=VPN Configs (*.conf *.ovpn) | *.conf *.ovpn",
                        "--file-filter=All files | *"
                    });
                } else if (exec_capture({"which", "kdialog"}).ok()) {
                    res = exec_capture({
                        "kdialog", "--getopenfilename", ":",
                        "VPN Configs (*.conf *.ovpn)"
                    });
                } else {
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(0, [this, weak_alive, gen, item]() {
                            auto a = weak_alive.lock();
                            if (!a || !*a || m_preview_load_gen != gen) return;
                            item->last_action_message = "Install zenity or kdialog to browse files";
                            rebuild_preview_column();
                        });
                    }
                    return;
                }
                std::string picked = StringUtils::trim(res.stdout_str);
                if (!picked.empty() && fs::exists(picked)) {
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(0, [this, weak_alive, gen, file_edit, picked]() {
                            auto a = weak_alive.lock();
                            if (!a || !*a || m_preview_load_gen != gen) return;
                            if (file_edit) {
                                file_edit->set_text(picked);
                                file_edit->request_redraw();
                            }
                        });
                    }
                }
            }).detach();
        })
        ->build();
    LayoutParams br_lp(static_cast<int>(LayoutDimension::WrapContent), 32);
    import_row->add_view(browse_btn, br_lp);

    auto import_btn = ButtonBuilder::create()
        ->text("Import")
        ->style(ButtonStyle::Standard)
        ->primary(true)
        ->textColor(config->colors.on_primary)
        ->backgroundColor(config->colors.primary)
        ->padding(14, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, item, file_edit]() {
            std::string path = file_edit ? file_edit->get_text() : "";
            path = StringUtils::trim(path);
            if (!path.empty() && path[0] == '~') {
                if (const char* home = std::getenv("HOME")) {
                    path = std::string(home) + path.substr(1);
                }
            }
            if (path.empty()) {
                item->last_action_message = "Please choose or enter a .conf / .ovpn file path";
                rebuild_preview_column();
                return;
            }
            std::string out_name, out_err;
            bool ok = VpnBackend::import_profile(path, &out_name, &out_err);
            VpnBackend::sync_item_state(item);
            if (ok) {
                item->vpn_cfg.active_profile = out_name;
                item->last_action_message = "Imported VPN profile: " + out_name;
            } else {
                item->last_action_message = out_err.empty() ? "Import failed" : out_err;
            }
            rebuild_preview_column();
            rebuild_current_column();
            notify_state_changed();
        })
        ->build();
    LayoutParams ib_lp(static_cast<int>(LayoutDimension::WrapContent), 32);
    import_row->add_view(import_btn, ib_lp);
    import_card->add_view(import_row);

    add_preview_card(import_card);

    // Feedback message
    if (!item->last_action_message.empty()) {
        bool is_err = (item->last_action_message.find("failed") != std::string::npos ||
                       item->last_action_message.find("Failed") != std::string::npos ||
                       item->last_action_message.find("Invalid") != std::string::npos);
        auto feedback = TextViewBuilder::create()
            ->text(item->last_action_message)
            ->caption(true)
            ->textColor(is_err ? Color(0.9f, 0.3f, 0.3f, 1.0f) : config->colors.primary)
            ->build();
        add_preview_card(feedback);
    }
}


} // namespace miqu
