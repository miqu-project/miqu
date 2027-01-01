#include "miller_view.hpp"
#include "preview_common.hpp"
#include <miquproc/process_utils.hpp>
#include "wifi_backend.hpp"
#include "bluetooth_backend.hpp"
#include "bluetooth_agent.hpp"
#include "ethernet_backend.hpp"
#include "firewall_backend.hpp"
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
void MillerView::render_dns_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    // 0. Live synchronization with backend if available and not actively applying or testing
    if (DnsBackend::is_available()) {
        if (item->last_action_message.find("Applying") == std::string::npos &&
            item->last_action_message.find("Testing") == std::string::npos &&
            item->last_action_message.find("Resetting") == std::string::npos &&
            item->last_action_message.find("authenticating") == std::string::npos &&
            item->last_action_message.find("Verifying") == std::string::npos) {
            DnsBackend::sync_item_state(item);
        }
    }

    // Helper to apply a DNS mode/provider in background with weak_alive guard
    auto apply_dns_async = [this, item](const std::string& opt, const std::string& host) {
        item->last_action_message = (opt == "Off")
            ? "Applying standard router / DHCP DNS..."
            : ("Applying " + opt + "...");
        rebuild_preview_column();
        rebuild_current_column();
        notify_state_changed();

        std::weak_ptr<bool> weak_alive = m_alive;
        std::thread([this, weak_alive, item, opt, host]() {
            if (opt != "Off" && !DnsBackend::is_dot_engine_active()) {
                if (auto* eng = AppEngine::instance()) {
                    eng->post([this, weak_alive, item]() {
                        auto a = weak_alive.lock();
                        if (!a || !*a) return;
                        item->last_action_message = "Activating DNS-over-TLS engine (authenticating)...";
                        rebuild_preview_column();
                    });
                }
                if (!DnsBackend::enable_dot_engine(true)) {
                    if (auto* eng = AppEngine::instance()) {
                        eng->post([this, weak_alive, item]() {
                            auto a = weak_alive.lock();
                            if (!a || !*a) return;
                            DnsBackend::sync_item_state(item);
                            item->last_action_message = "Authentication failed or cancelled";
                            rebuild_preview_column();
                            rebuild_current_column();
                            notify_state_changed();
                        });
                    }
                    return;
                }
            }

            bool ok = DnsBackend::apply_preset(opt, host);
            if (auto* eng = AppEngine::instance()) {
                eng->post_delayed(400, [this, weak_alive, item, ok, opt]() {
                    auto a = weak_alive.lock();
                    if (!a || !*a) return;
                    DnsBackend::sync_item_state(item);
                    item->last_action_message = ok
                        ? (opt == "Off" ? "Private DNS off (Standard DHCP DNS)" : (opt + " active (DNS-over-TLS)"))
                        : "Failed to apply DNS configuration";
                    rebuild_preview_column();
                    rebuild_current_column();
                    notify_state_changed();
                });
            }
        }).detach();
    };

    // 1. Unified Private DNS Card (Chrome-style: simple dropdown + conditional custom hostname input)
    auto cfg_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(10)
        ->padding(16, 14)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    const auto& presets = item->private_dns_cfg.presets;
    const PrivateDnsPreset* active_preset = &presets[0];
    for (const auto& p : presets) {
        if (p.name == item->private_dns_cfg.selected_option) {
            active_preset = &p;
            break;
        }
    }

    bool is_custom = (item->private_dns_cfg.selected_option == "Custom Hostname");
    std::string initial_ep_host = is_custom ? item->private_dns_cfg.custom_hostname : active_preset->hostname;

    auto host_val = TextViewBuilder::create()
        ->text(initial_ep_host.empty() ? "(Not set)" : initial_ep_host)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.primary)
        ->build();

    auto desc_val = TextViewBuilder::create()
        ->text(active_preset->description)
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();

    auto ip_val = TextViewBuilder::create()
        ->text(active_preset->endpoints)
        ->caption(true)
        ->textColor(config->colors.on_surface)
        ->build();

    // Conditional custom input container (only visible when "Custom Hostname" is selected)
    auto custom_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(8)
        ->build();
    custom_box->set_visibility(is_custom ? Visibility::Visible : Visibility::Gone);

    auto custom_edit = EditTextBuilder::create()
        ->text(item->private_dns_cfg.custom_hostname)
        ->hint("Enter custom DoT hostname (e.g. dns.nextdns.io)")
        ->editable(true)
        ->padding(14, 8)
        ->build();
    custom_edit->set_on_text_changed_listener([item](std::shared_ptr<EditText>, const std::string& new_text) {
        if (item->private_dns_cfg.selected_option == "Custom Hostname") {
            item->private_dns_cfg.custom_hostname = new_text;
        }
    });

    LayoutParams edit_lp;
    edit_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    edit_lp.height = 38;
    custom_box->add_view(custom_edit, edit_lp);

    auto apply_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::Right | Gravity::CenterVertical)
        ->build();

    auto apply_btn = ButtonBuilder::create()
        ->text("Apply Custom DNS")
        ->style(ButtonStyle::Standard)
        ->primary(true)
        ->textColor(config->colors.on_primary)
        ->backgroundColor(config->colors.primary)
        ->padding(14, 6)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([item, custom_edit, apply_dns_async]() {
            std::string host = custom_edit ? custom_edit->get_text() : item->private_dns_cfg.custom_hostname;
            item->private_dns_cfg.custom_hostname = host;
            apply_dns_async("Custom Hostname", host);
        })
        ->build();

    LayoutParams ab_lp;
    ab_lp.width = static_cast<int>(LayoutDimension::WrapContent);
    ab_lp.height = 32;
    apply_row->add_view(apply_btn, ab_lp);
    custom_box->add_view(apply_row);

    // Find selected index for Spinner
    int sel_idx = 0;
    for (size_t i = 0; i < item->private_dns_cfg.options.size(); ++i) {
        if (item->private_dns_cfg.options[i] == item->private_dns_cfg.selected_option) {
            sel_idx = static_cast<int>(i);
            break;
        }
    }

    auto dns_spinner = SpinnerBuilder::create()
        ->items(item->private_dns_cfg.options)
        ->selectedIndex(sel_idx)
        ->fontSize(config->metrics.font_size)
        ->padding(12, 6)
        ->cornerRadius(get_inner_radius(config))
        ->onItemSelected([item, custom_box, custom_edit, apply_dns_async](int idx, const std::string& val) {
            (void)idx;
            item->private_dns_cfg.selected_option = val;
            bool custom = (val == "Custom Hostname");
            custom_box->set_visibility(custom ? Visibility::Visible : Visibility::Gone);
            if (custom) {
                custom_edit->set_text(item->private_dns_cfg.custom_hostname);
                custom_box->request_redraw();
            } else {
                apply_dns_async(val, "");
            }
        })
        ->build();

    LayoutParams sp_lp(static_cast<int>(LayoutDimension::MatchParent), 36);
    cfg_card->add_view(dns_spinner, sp_lp);
    cfg_card->add_view(custom_box);

    add_preview_card(cfg_card);

    // 2. Active Endpoint & Verification Card
    auto ep_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(10)
        ->padding(16, 14)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto ep_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(6)
        ->gravity(Gravity::CenterVertical)
        ->build();

    auto ep_title = TextViewBuilder::create()
        ->text("Active endpoint & verification")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    LayoutParams ept_lp;
    ept_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    ept_lp.weight = 1.0f;
    ept_lp.gravity = Gravity::CenterVertical;
    ep_header->add_view(ep_title, ept_lp);

    auto test_btn = ButtonBuilder::create()
        ->text("Test Resolution")
        ->flat(true)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.primary)
        ->padding(10, 4)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, item]() {
            item->last_action_message = "Verifying TLS handshake on port 853...";
            rebuild_preview_column();
            std::weak_ptr<bool> weak_alive = m_alive;
            std::thread([this, weak_alive, item]() {
                float latency_ms = -1.0f;
                std::string details;
                bool ok = DnsBackend::test_resolution("cloudflare.com", &latency_ms, &details);
                if (auto* eng = AppEngine::instance()) {
                    eng->post_delayed(100, [this, weak_alive, item, ok, latency_ms, details]() {
                        auto a = weak_alive.lock();
                        if (!a || !*a) return;
                        DnsBackend::sync_item_state(item);
                        if (ok) {
                            std::ostringstream ss;
                            ss << std::fixed << std::setprecision(1) << latency_ms;
                            item->last_action_message = "DoT Verified • Latency: " + ss.str() + " ms (" + details + ")";
                        } else {
                            item->last_action_message = "Resolution failed: " + details;
                        }
                        rebuild_preview_column();
                        notify_state_changed();
                    });
                }
            }).detach();
        })
        ->build();
    LayoutParams tb_lp;
    tb_lp.width = static_cast<int>(LayoutDimension::WrapContent);
    tb_lp.height = 28;
    tb_lp.gravity = Gravity::CenterVertical;
    ep_header->add_view(test_btn, tb_lp);

    auto reset_btn = ButtonBuilder::create()
        ->text("Reset")
        ->flat(true)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface_variant)
        ->padding(10, 4)
        ->cornerRadius(get_btn_radius(config))
        ->onClick([this, item]() {
            item->last_action_message = "Resetting DNS & DoT engine (authenticating)...";
            rebuild_preview_column();
            std::weak_ptr<bool> weak_alive = m_alive;
            std::thread([this, weak_alive, item]() {
                DnsBackend::apply_preset("Off", "");
                bool eng_ok = DnsBackend::enable_dot_engine(false);
                if (eng_ok) {
                    DnsBackend::save_state("Off", "");
                }
                if (auto* eng = AppEngine::instance()) {
                    eng->post_delayed(400, [this, weak_alive, item, eng_ok]() {
                        auto a = weak_alive.lock();
                        if (!a || !*a) return;
                        if (eng_ok) {
                            item->private_dns_cfg.custom_hostname.clear();
                        }
                        DnsBackend::sync_item_state(item);
                        item->last_action_message = eng_ok
                            ? "Reset to first-time system DNS defaults"
                            : "Reset failed (authentication cancelled or failed)";
                        rebuild_preview_column();
                        rebuild_current_column();
                        notify_state_changed();
                    });
                }
            }).detach();
        })
        ->build();
    LayoutParams rb_lp;
    rb_lp.width = static_cast<int>(LayoutDimension::WrapContent);
    rb_lp.height = 28;
    rb_lp.gravity = Gravity::CenterVertical;
    ep_header->add_view(reset_btn, rb_lp);

    ep_card->add_view(ep_header);

    if (!item->last_action_message.empty()) {
        bool is_error = (item->last_action_message.find("failed") != std::string::npos ||
                         item->last_action_message.find("Failed") != std::string::npos);
        auto test_feedback = TextViewBuilder::create()
            ->text(item->last_action_message)
            ->caption(true)
            ->textColor(is_error ? Color(0.9f, 0.3f, 0.3f, 1.0f) : config->colors.primary)
            ->build();
        ep_card->add_view(test_feedback);
    }

    // Hostname row
    auto host_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();
    auto host_caption = TextViewBuilder::create()
        ->text("TLS Hostname")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    host_box->add_view(host_caption);
    host_box->add_view(host_val);
    ep_card->add_view(host_box);

    // Description box
    auto desc_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();
    auto desc_caption = TextViewBuilder::create()
        ->text("Protection Scope")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    desc_box->add_view(desc_caption);
    desc_box->add_view(desc_val);
    ep_card->add_view(desc_box);

    // Endpoints box
    auto ip_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();
    auto ip_caption = TextViewBuilder::create()
        ->text("Upstream Anycast Resolvers")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    ip_box->add_view(ip_caption);
    ip_box->add_view(ip_val);
    ep_card->add_view(ip_box);

    add_preview_card(ep_card);
    return;
}

void MillerView::render_firewall_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    // 0. Sync with live backend if available and not actively in a background authentication command
    if (FirewallBackend::is_available()) {
        if (item->last_action_message.find("authenticating") == std::string::npos &&
            item->last_action_message.find("Enabling") == std::string::npos &&
            item->last_action_message.find("Disabling") == std::string::npos &&
            item->last_action_message.find("Applying") == std::string::npos &&
            item->last_action_message.find("Updating") == std::string::npos &&
            item->last_action_message.find("Adding") == std::string::npos &&
            item->last_action_message.find("Deleting") == std::string::npos) {
            FirewallBackend::sync_item_state(item);
        }
    }

    // 1. Top Card: Master Firewall On/Off Switch (with Polkit authentication)
    auto fw_card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(16, 14)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto fw_icon = ImageViewBuilder::create()
        ->source("security-high")
        ->targetSize(24)
        ->fitMode(FitMode::Contain)->autoTint(true)
        ->alpha(item->firewall_cfg.enabled ? 1.0f : 0.6f)
        ->build();
    LayoutParams fwicon_lp;
    fwicon_lp.width = 24;
    fwicon_lp.height = 24;
    fwicon_lp.gravity = Gravity::CenterVertical;
    fw_card->add_view(fw_icon, fwicon_lp);

    auto fw_lbl_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();

    auto fw_title = TextViewBuilder::create()
        ->text("Firewall")
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    fw_lbl_box->add_view(fw_title);

    std::string fw_hint_str;
    if (item->firewall_cfg.enabled) {
        fw_hint_str = "Powered by UFW • Active (" + item->firewall_cfg.incoming_policy + " in, " + item->firewall_cfg.outgoing_policy + " out)";
    } else {
        fw_hint_str = "Powered by UFW • Disabled";
    }

    auto fw_hint = TextViewBuilder::create()
        ->text(fw_hint_str)
        ->caption(true)
        ->textColor(item->firewall_cfg.enabled ? config->colors.primary : config->colors.on_surface_variant.with_alpha(0.7f))
        ->build();
    fw_lbl_box->add_view(fw_hint);

    LayoutParams fwlbl_lp;
    fwlbl_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    fwlbl_lp.height = static_cast<int>(LayoutDimension::WrapContent);
    fwlbl_lp.weight = 1.0f;
    fwlbl_lp.gravity = Gravity::CenterVertical;
    fw_card->add_view(fw_lbl_box, fwlbl_lp);

    auto primary_sw = SwitchBuilder::create()
        ->checked(item->firewall_cfg.enabled)
        ->onCheckedChanged([this, item](bool checked) {
            item->firewall_cfg.enabled = checked;
            item->last_action_message = checked ? "Enabling firewall (authenticating)..." : "Disabling firewall (authenticating)...";
            rebuild_preview_column();
            std::weak_ptr<bool> weak_alive = m_alive;
            std::thread([this, weak_alive, item, checked]() {
                bool ok = FirewallBackend::set_enabled(checked);
                if (auto* eng = AppEngine::instance()) {
                    eng->post_delayed(800, [this, weak_alive, item, ok]() {
                        auto a = weak_alive.lock();
                        if (!a || !*a) return;
                        FirewallBackend::sync_item_state(item);
                        item->last_action_message = ok ? "" : "Authentication failed or cancelled";
                        rebuild_current_column();
                        deferred_rebuild_preview();
                        notify_state_changed();
                    });
                }
            }).detach();
            rebuild_current_column();
            notify_state_changed();
        })
        ->build();

    LayoutParams sw_lp;
    sw_lp.width = 44;
    sw_lp.height = 24;
    sw_lp.gravity = Gravity::CenterVertical;
    fw_card->add_view(primary_sw, sw_lp);

    add_preview_card(fw_card);

    // Feedback message banner
    if (!item->last_action_message.empty()) {
        auto msg_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->padding(12, 8)
            ->backgroundColor(config->colors.primary_container.with_alpha(0.25f))
            ->stroke(1, config->colors.primary.with_alpha(0.4f))
            ->cornerRadius(get_inner_radius(config))
            ->build();

        auto msg_tv = TextViewBuilder::create()
            ->text(item->last_action_message)
            ->caption(true)
            ->textColor(config->colors.primary)
            ->build();
        msg_card->add_view(msg_tv);
        add_preview_card(msg_card);
    }

    if (item->firewall_cfg.enabled) {
        // 2. Policy Card: Incoming Spinner, Outgoing Spinner (with Polkit authentication)
        auto policy_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(10)
            ->padding(16, 14)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        auto policy_title = TextViewBuilder::create()
            ->text("Default Policies")
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
            ->build();
        policy_card->add_view(policy_title);

        // Incoming traffic
        auto in_lbl = TextViewBuilder::create()
            ->text("Incoming traffic")
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();
        policy_card->add_view(in_lbl);

        std::vector<std::string> in_policies = {"Drop (Deny)", "Reject", "Allow"};
        int in_sel = 0;
        for (size_t i = 0; i < in_policies.size(); ++i) {
            if (in_policies[i] == item->firewall_cfg.incoming_policy) {
                in_sel = static_cast<int>(i);
                break;
            }
        }

        auto in_spinner = SpinnerBuilder::create()
            ->items(in_policies)
            ->selectedIndex(in_sel)
            ->fontSize(config->metrics.font_size)
            ->padding(12, 6)
            ->cornerRadius(get_inner_radius(config))
            ->onItemSelected([this, item, in_policies](int idx, const std::string& val) {
                (void)idx;
                if (val != item->firewall_cfg.incoming_policy) {
                    item->last_action_message = "Updating incoming policy to " + val + " (authenticating)...";
                    rebuild_preview_column();
                    std::weak_ptr<bool> weak_alive = m_alive;
                    std::thread([this, weak_alive, item, val]() {
                        bool ok = FirewallBackend::set_default_policy(true, val);
                        if (auto* eng = AppEngine::instance()) {
                            eng->post_delayed(800, [this, weak_alive, item, ok]() {
                                auto a = weak_alive.lock();
                                if (!a || !*a) return;
                                FirewallBackend::sync_item_state(item);
                                item->last_action_message = ok ? "Incoming policy updated" : "Authentication failed or cancelled";
                                deferred_rebuild_preview();
                                notify_state_changed();
                            });
                        }
                    }).detach();
                }
            })
            ->build();

        LayoutParams in_sp_lp(static_cast<int>(LayoutDimension::WrapContent), 36);
        policy_card->add_view(in_spinner, in_sp_lp);

        // Outgoing traffic
        auto out_lbl = TextViewBuilder::create()
            ->text("Outgoing traffic")
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();
        policy_card->add_view(out_lbl);

        std::vector<std::string> out_policies = {"Allow", "Drop (Deny)", "Reject"};
        int out_sel = 0;
        for (size_t i = 0; i < out_policies.size(); ++i) {
            if (out_policies[i] == item->firewall_cfg.outgoing_policy) {
                out_sel = static_cast<int>(i);
                break;
            }
        }

        auto out_spinner = SpinnerBuilder::create()
            ->items(out_policies)
            ->selectedIndex(out_sel)
            ->fontSize(config->metrics.font_size)
            ->padding(12, 6)
            ->cornerRadius(get_inner_radius(config))
            ->onItemSelected([this, item, out_policies](int idx, const std::string& val) {
                (void)idx;
                if (val != item->firewall_cfg.outgoing_policy) {
                    item->last_action_message = "Updating outgoing policy to " + val + " (authenticating)...";
                    rebuild_preview_column();
                    std::weak_ptr<bool> weak_alive = m_alive;
                    std::thread([this, weak_alive, item, val]() {
                        bool ok = FirewallBackend::set_default_policy(false, val);
                        if (auto* eng = AppEngine::instance()) {
                            eng->post_delayed(800, [this, weak_alive, item, ok]() {
                                auto a = weak_alive.lock();
                                if (!a || !*a) return;
                                FirewallBackend::sync_item_state(item);
                                item->last_action_message = ok ? "Outgoing policy updated" : "Authentication failed or cancelled";
                                deferred_rebuild_preview();
                                notify_state_changed();
                            });
                        }
                    }).detach();
                }
            })
            ->build();

        LayoutParams out_sp_lp(static_cast<int>(LayoutDimension::WrapContent), 36);
        policy_card->add_view(out_spinner, out_sp_lp);

        add_preview_card(policy_card);

        // 3. Preset Card: Home, Work, Cellular, Public
        auto preset_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(10)
            ->padding(16, 14)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        auto preset_hdr = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->gravity(Gravity::CenterVertical)
            ->build();

        auto preset_title = TextViewBuilder::create()
            ->text("Security Preset")
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
            ->build();
        LayoutParams phdr_lp;
        phdr_lp.width = static_cast<int>(LayoutDimension::MatchParent);
        phdr_lp.weight = 1.0f;
        phdr_lp.gravity = Gravity::CenterVertical;
        preset_hdr->add_view(preset_title, phdr_lp);

        auto btn_preset = ButtonBuilder::create()
            ->text("Apply Preset")
            ->style(ButtonStyle::Standard)
            ->textColor(config->colors.primary)
            ->padding(10, 4)
            ->cornerRadius(get_btn_radius(config))
            ->onClick([this, item]() {
                item->last_action_message = "Applying " + item->firewall_cfg.selected_preset + " preset (authenticating)...";
                rebuild_preview_column();
                std::weak_ptr<bool> weak_alive = m_alive;
                std::thread([this, weak_alive, item]() {
                    bool ok = FirewallBackend::apply_preset(item->firewall_cfg.selected_preset);
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(1000, [this, weak_alive, item, ok]() {
                            auto a = weak_alive.lock();
                            if (!a || !*a) return;
                            FirewallBackend::sync_item_state(item);
                            item->last_action_message = ok ? (item->firewall_cfg.selected_preset + " preset applied") : "Authentication failed or cancelled";
                            deferred_rebuild_preview();
                            notify_state_changed();
                        });
                    }
                }).detach();
            })
            ->build();
        LayoutParams bp_lp;
        bp_lp.width = static_cast<int>(LayoutDimension::WrapContent);
        bp_lp.height = 28;
        bp_lp.gravity = Gravity::CenterVertical;
        preset_hdr->add_view(btn_preset, bp_lp);
        preset_card->add_view(preset_hdr);

        auto preset_lbl = TextViewBuilder::create()
            ->text("Profile / Location")
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();
        preset_card->add_view(preset_lbl);

        auto get_preset_desc = [](const std::string& p) -> std::string {
            if (p == "Work") return "Restricts inbound traffic to corporate VPN and office intranet; enables managed remote access.";
            if (p == "Cellular") return "Minimizes background traffic and blocks non-essential inbound sockets to preserve metered data.";
            if (p == "Public") return "Strict stealth isolation. Silently drops all unsolicited probes and disables local discovery.";
            return "Permits local network device discovery, KDE Connect, and home media streaming while blocking external WAN probes.";
        };

        auto preset_desc = TextViewBuilder::create()
            ->text(get_preset_desc(item->firewall_cfg.selected_preset))
            ->caption(true)
            ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
            ->build();

        std::vector<std::string> presets = {"Home", "Work", "Cellular", "Public"};
        int preset_sel = 0;
        for (size_t i = 0; i < presets.size(); ++i) {
            if (presets[i] == item->firewall_cfg.selected_preset) {
                preset_sel = static_cast<int>(i);
                break;
            }
        }

        auto preset_spinner = SpinnerBuilder::create()
            ->items(presets)
            ->selectedIndex(preset_sel)
            ->fontSize(config->metrics.font_size)
            ->padding(12, 6)
            ->cornerRadius(get_inner_radius(config))
            ->onItemSelected([item, preset_desc, get_preset_desc](int idx, const std::string& val) {
                (void)idx;
                item->firewall_cfg.selected_preset = val;
                preset_desc->set_text(get_preset_desc(val));
                preset_desc->request_redraw();
            })
            ->build();

        LayoutParams preset_sp_lp(static_cast<int>(LayoutDimension::WrapContent), 36);
        preset_card->add_view(preset_spinner, preset_sp_lp);
        preset_card->add_view(preset_desc);

        add_preview_card(preset_card);

        // 4. Custom Rules Card: switches for common services + Add Rule popup button on header
        auto rules_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(12)
            ->padding(16, 14)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        // Card Header Row: Title on Left, Add Rule Button on Right
        auto rules_hdr = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->gravity(Gravity::CenterVertical)
            ->build();

        auto rules_title = TextViewBuilder::create()
            ->text("Custom Rules")
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();
        LayoutParams rtitle_lp;
        rtitle_lp.width = static_cast<int>(LayoutDimension::MatchParent);
        rtitle_lp.weight = 1.0f;
        rtitle_lp.gravity = Gravity::CenterVertical;
        rules_hdr->add_view(rules_title, rtitle_lp);

        auto add_btn = ButtonBuilder::create()
            ->text("+ Add Rule")
            ->style(ButtonStyle::Standard)
            ->textColor(config->colors.primary)
            ->padding(12, 4)
            ->cornerRadius(get_btn_radius(config))
            ->build();

        // When Add Rule button is clicked, show Popup
        auto on_open_add_rule = [this, item, config, add_btn]() {
            if (m_active_popup) {
                m_active_popup->dismiss();
                m_active_popup = nullptr;
            }

            auto popup_col = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->padding(16, 14)
                ->spacing(10)
                ->backgroundColor(config->colors.surface)
                ->stroke(1, config->colors.outline.with_alpha(0.4f))
                ->cornerRadius(get_card_radius(config))
                ->build();

            auto pop_title = TextViewBuilder::create()
                ->text("Add Firewall Rule")
                ->textSize(config->metrics.font_size)
                ->textColor(config->colors.on_surface)
                ->bold(true)
                ->build();
            popup_col->add_view(pop_title);

            auto name_lbl = TextViewBuilder::create()
                ->text("Rule Name / Service")
                ->caption(true)
                ->textColor(config->colors.on_surface_variant.with_alpha(0.8f))
                ->build();
            popup_col->add_view(name_lbl);

            auto name_edit = EditTextBuilder::create()
                ->text("")
                ->hint("e.g. Plex, Syncthing, Deluge")
                ->editable(true)
                ->padding(12, 6)
                ->build();
            LayoutParams n_lp;
            n_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            n_lp.height = 36;
            popup_col->add_view(name_edit, n_lp);

            auto port_lbl = TextViewBuilder::create()
                ->text("Port / Protocol")
                ->caption(true)
                ->textColor(config->colors.on_surface_variant.with_alpha(0.8f))
                ->build();
            popup_col->add_view(port_lbl);

            auto port_edit = EditTextBuilder::create()
                ->text("")
                ->hint("e.g. 8080/tcp, 22000/udp")
                ->editable(true)
                ->padding(12, 6)
                ->build();
            LayoutParams p_lp;
            p_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            p_lp.height = 36;
            popup_col->add_view(port_edit, p_lp);

            // Action buttons
            auto btn_box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->spacing(8)
                ->gravity(Gravity::End)
                ->build();

            auto cancel_btn = ButtonBuilder::create()
                ->text("Cancel")
                ->style(ButtonStyle::Standard)
                ->textColor(config->colors.on_surface_variant)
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

            auto submit_btn = ButtonBuilder::create()
                ->text("Add & Allow")
                ->style(ButtonStyle::Standard)
                ->primary(true)
                ->textColor(config->colors.on_primary)
                ->backgroundColor(config->colors.primary)
                ->padding(14, 4)
                ->cornerRadius(get_btn_radius(config))
                ->onClick([this, item, name_edit, port_edit]() {
                    std::string r_name = name_edit ? name_edit->get_text() : "";
                    std::string r_port = port_edit ? port_edit->get_text() : "";
                    if (r_name.empty()) r_name = "Custom Port";
                    if (r_port.empty()) r_port = "8080/tcp";

                    if (m_active_popup) {
                        m_active_popup->dismiss();
                        m_active_popup = nullptr;
                    }

                    item->last_action_message = "Adding rule for " + r_port + " (authenticating)...";
                    rebuild_preview_column();

                    std::weak_ptr<bool> weak_alive = m_alive;
                    std::thread([this, weak_alive, item, r_name, r_port]() {
                        bool ok = FirewallBackend::add_custom_rule(r_name, r_port);
                        if (auto* eng = AppEngine::instance()) {
                            eng->post_delayed(1000, [this, weak_alive, item, ok]() {
                                auto a = weak_alive.lock();
                                if (!a || !*a) return;
                                FirewallBackend::sync_item_state(item);
                                item->last_action_message = ok ? "Rule applied successfully" : "Authentication failed or cancelled";
                                deferred_rebuild_preview();
                                notify_state_changed();
                            });
                        }
                    }).detach();
                })
                ->build();
            btn_box->add_view(submit_btn);

            popup_col->add_view(btn_box);

            m_active_popup = PopupWindowBuilder::create()
                ->content(popup_col)
                ->width(300)
                ->elevation(6)
                ->cornerRadius(get_card_radius(config))
                ->dismissOnOutsideClick(true)
                ->dismissOnEscape(true)
                ->build();

            m_active_popup->show_as_dropdown(add_btn, PopupGravity::BottomEnd);
        };

        add_btn->set_on_click_listener(on_open_add_rule);

        LayoutParams add_btn_lp;
        add_btn_lp.width = static_cast<int>(LayoutDimension::WrapContent);
        add_btn_lp.height = 28;
        add_btn_lp.gravity = Gravity::CenterVertical;
        rules_hdr->add_view(add_btn, add_btn_lp);

        rules_card->add_view(rules_hdr);

        // Vertically stacked switches helper
        auto add_rule_row = [&](const std::string& name, const std::string& desc, bool is_checked, std::function<void(bool)> on_toggle) {
            auto row = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->spacing(12)
                ->padding(8, 4)
                ->backgroundColor(Color::transparent())
                ->cornerRadius(get_inner_radius(config))
                ->gravity(Gravity::CenterVertical)
                ->build();

            auto box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(2)
                ->build();

            auto lbl = TextViewBuilder::create()
                ->text(name)
                ->textSize(config->metrics.font_size)
                ->textColor(config->colors.on_surface)
                ->build();
            box->add_view(lbl);

            auto sub = TextViewBuilder::create()
                ->text(desc)
                ->caption(true)
                ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
                ->build();
            box->add_view(sub);

            LayoutParams box_lp;
            box_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            box_lp.weight = 1.0f;
            box_lp.gravity = Gravity::CenterVertical;
            row->add_view(box, box_lp);

            auto sw = SwitchBuilder::create()
                ->checked(is_checked)
                ->onCheckedChanged([on_toggle](bool c) {
                    if (on_toggle) on_toggle(c);
                })
                ->build();
            LayoutParams sw_lp;
            sw_lp.width = 44;
            sw_lp.height = 24;
            sw_lp.gravity = Gravity::CenterVertical;
            row->add_view(sw, sw_lp);

            rules_card->add_view(row);
        };

        // Predefined common rules (with Polkit authentication)
        add_rule_row("KDE Connect", "Allow local device pairing & clipboard sync (UDP/TCP 1714–1764)",
                     item->firewall_cfg.allow_kdeconnect, [this, item](bool c) {
                         item->firewall_cfg.allow_kdeconnect = c;
                         item->last_action_message = c ? "Allowing KDE Connect (authenticating)..." : "Revoking KDE Connect (authenticating)...";
                         rebuild_preview_column();
                         std::weak_ptr<bool> weak_alive = m_alive;
                         std::thread([this, weak_alive, item, c]() {
                             bool ok = FirewallBackend::toggle_service("kdeconnect", c);
                             if (auto* eng = AppEngine::instance()) {
                                 eng->post_delayed(800, [this, weak_alive, item, ok]() {
                                     auto a = weak_alive.lock();
                                     if (!a || !*a) return;
                                     FirewallBackend::sync_item_state(item);
                                     item->last_action_message = ok ? "" : "Authentication failed";
                                     deferred_rebuild_preview();
                                     notify_state_changed();
                                 });
                             }
                         }).detach();
                     });

        add_rule_row("MiquSync", "Allow LAN sharing, pairing & trusted mTLS sync (UDP 53318, TCP 53319–53320)",
                     item->firewall_cfg.allow_miqusync, [this, item](bool c) {
                         item->firewall_cfg.allow_miqusync = c;
                         item->last_action_message = c ? "Allowing MiquSync (authenticating)..." : "Revoking MiquSync (authenticating)...";
                         rebuild_preview_column();
                         std::weak_ptr<bool> weak_alive = m_alive;
                         std::thread([this, weak_alive, item, c]() {
                             bool ok = FirewallBackend::toggle_service("miqusync", c);
                             if (auto* eng = AppEngine::instance()) {
                                 eng->post_delayed(800, [this, weak_alive, item, ok]() {
                                     auto a = weak_alive.lock();
                                     if (!a || !*a) return;
                                     FirewallBackend::sync_item_state(item);
                                     item->last_action_message = ok ? "" : "Authentication failed";
                                     deferred_rebuild_preview();
                                     notify_state_changed();
                                 });
                             }
                         }).detach();
                     });

        add_rule_row("SSH Server", "Allow secure shell remote access (TCP 22)",
                     item->firewall_cfg.allow_ssh, [this, item](bool c) {
                         item->firewall_cfg.allow_ssh = c;
                         item->last_action_message = c ? "Allowing SSH (authenticating)..." : "Revoking SSH (authenticating)...";
                         rebuild_preview_column();
                         std::weak_ptr<bool> weak_alive = m_alive;
                         std::thread([this, weak_alive, item, c]() {
                             bool ok = FirewallBackend::toggle_service("ssh", c);
                             if (auto* eng = AppEngine::instance()) {
                                 eng->post_delayed(800, [this, weak_alive, item, ok]() {
                                     auto a = weak_alive.lock();
                                     if (!a || !*a) return;
                                     FirewallBackend::sync_item_state(item);
                                     item->last_action_message = ok ? "" : "Authentication failed";
                                     deferred_rebuild_preview();
                                     notify_state_changed();
                                 });
                             }
                         }).detach();
                     });

        add_rule_row("Samba File Sharing", "Allow local network folder sharing (TCP 445 / UDP 137–138)",
                     item->firewall_cfg.allow_samba, [this, item](bool c) {
                         item->firewall_cfg.allow_samba = c;
                         item->last_action_message = c ? "Allowing Samba (authenticating)..." : "Revoking Samba (authenticating)...";
                         rebuild_preview_column();
                         std::weak_ptr<bool> weak_alive = m_alive;
                         std::thread([this, weak_alive, item, c]() {
                             bool ok = FirewallBackend::toggle_service("samba", c);
                             if (auto* eng = AppEngine::instance()) {
                                 eng->post_delayed(800, [this, weak_alive, item, ok]() {
                                     auto a = weak_alive.lock();
                                     if (!a || !*a) return;
                                     FirewallBackend::sync_item_state(item);
                                     item->last_action_message = ok ? "" : "Authentication failed";
                                     deferred_rebuild_preview();
                                     notify_state_changed();
                                 });
                             }
                         }).detach();
                     });

        add_rule_row("Network Printing (CUPS)", "Allow local IPP printer discovery (UDP/TCP 631)",
                     item->firewall_cfg.allow_cups, [this, item](bool c) {
                         item->firewall_cfg.allow_cups = c;
                         item->last_action_message = c ? "Allowing CUPS (authenticating)..." : "Revoking CUPS (authenticating)...";
                         rebuild_preview_column();
                         std::weak_ptr<bool> weak_alive = m_alive;
                         std::thread([this, weak_alive, item, c]() {
                             bool ok = FirewallBackend::toggle_service("cups", c);
                             if (auto* eng = AppEngine::instance()) {
                                 eng->post_delayed(800, [this, weak_alive, item, ok]() {
                                     auto a = weak_alive.lock();
                                     if (!a || !*a) return;
                                     FirewallBackend::sync_item_state(item);
                                     item->last_action_message = ok ? "" : "Authentication failed";
                                     deferred_rebuild_preview();
                                     notify_state_changed();
                                 });
                             }
                         }).detach();
                     });

        // User-added custom rules with toggle and delete actions
        for (size_t i = 0; i < item->firewall_cfg.custom_rules.size(); ++i) {
            auto& crule = item->firewall_cfg.custom_rules[i];
            auto row = LinearLayoutBuilder::create()
                ->orientation(Orientation::Horizontal)
                ->spacing(12)
                ->padding(8, 4)
                ->backgroundColor(Color::transparent())
                ->cornerRadius(get_inner_radius(config))
                ->gravity(Gravity::CenterVertical)
                ->build();

            auto box = LinearLayoutBuilder::create()
                ->orientation(Orientation::Vertical)
                ->spacing(2)
                ->build();

            auto lbl = TextViewBuilder::create()
                ->text(crule.name)
                ->textSize(config->metrics.font_size)
                ->textColor(config->colors.on_surface)
                ->build();
            box->add_view(lbl);

            auto sub = TextViewBuilder::create()
                ->text("Port rule: " + crule.port_proto)
                ->caption(true)
                ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
                ->build();
            box->add_view(sub);

            LayoutParams box_lp;
            box_lp.width = static_cast<int>(LayoutDimension::MatchParent);
            box_lp.weight = 1.0f;
            box_lp.gravity = Gravity::CenterVertical;
            row->add_view(box, box_lp);

            auto del_btn = ButtonBuilder::create()
                ->text("✕")
                ->style(ButtonStyle::Standard)
                ->textColor(config->colors.on_surface_variant)
                ->padding(8, 4)
                ->cornerRadius(get_btn_radius(config))
                ->onClick([this, item, crule]() {
                    item->last_action_message = "Deleting rule " + crule.port_proto + " (authenticating)...";
                    rebuild_preview_column();
                    std::weak_ptr<bool> weak_alive = m_alive;
                    std::thread([this, weak_alive, item, crule]() {
                        bool ok = FirewallBackend::delete_custom_rule(crule);
                        if (auto* eng = AppEngine::instance()) {
                            eng->post_delayed(800, [this, weak_alive, item, ok]() {
                                auto a = weak_alive.lock();
                                if (!a || !*a) return;
                                FirewallBackend::sync_item_state(item);
                                item->last_action_message = ok ? "Rule deleted" : "Authentication failed";
                                deferred_rebuild_preview();
                                notify_state_changed();
                            });
                        }
                    }).detach();
                })
                ->build();
            LayoutParams del_lp;
            del_lp.width = static_cast<int>(LayoutDimension::WrapContent);
            del_lp.height = 24;
            del_lp.gravity = Gravity::CenterVertical;
            row->add_view(del_btn, del_lp);

            rules_card->add_view(row);
        }

        add_preview_card(rules_card);

        // 5. Monitor Card: Logging toggle + Live socket & probe auditing telemetry
        auto monitor_card = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(10)
            ->padding(16, 14)
            ->backgroundColor(config->colors.surface)
            ->stroke(1, config->colors.outline.with_alpha(0.3f))
            ->cornerRadius(get_card_radius(config))
            ->build();

        auto mon_hdr = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->spacing(12)
            ->gravity(Gravity::CenterVertical)
            ->build();

        auto mon_icon = ImageViewBuilder::create()
            ->source("security-high")
            ->targetSize(20)
            ->fitMode(FitMode::Contain)->autoTint(true)
            ->alpha(item->firewall_cfg.monitor_enabled ? 1.0f : 0.6f)
            ->build();
        LayoutParams mico_lp;
        mico_lp.width = 20;
        mico_lp.height = 20;
        mico_lp.gravity = Gravity::CenterVertical;
        mon_hdr->add_view(mon_icon, mico_lp);

        auto mon_lbl_box = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->spacing(2)
            ->build();

        auto mon_title = TextViewBuilder::create()
            ->text("Monitor & Packet Audit")
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->build();
        mon_lbl_box->add_view(mon_title);

        auto mon_sub = TextViewBuilder::create()
            ->text(item->firewall_cfg.monitor_enabled ? "Active • Real-time socket & probe auditing" : "Disabled • Logging and packet inspection inactive")
            ->caption(true)
            ->textColor(item->firewall_cfg.monitor_enabled ? config->colors.primary : config->colors.on_surface_variant.with_alpha(0.7f))
            ->build();
        mon_lbl_box->add_view(mon_sub);

        LayoutParams mlbl_lp;
        mlbl_lp.width = static_cast<int>(LayoutDimension::MatchParent);
        mlbl_lp.weight = 1.0f;
        mlbl_lp.gravity = Gravity::CenterVertical;
        mon_hdr->add_view(mon_lbl_box, mlbl_lp);

        auto refresh_telem_btn = ButtonBuilder::create()
            ->text("↻")
            ->style(ButtonStyle::Standard)
            ->textColor(config->colors.primary)
            ->padding(8, 2)
            ->cornerRadius(get_btn_radius(config))
            ->onClick([this, item]() {
                FirewallBackend::sync_item_state(item);
                rebuild_preview_column();
            })
            ->build();
        LayoutParams rbtn_lp;
        rbtn_lp.width = 28;
        rbtn_lp.height = 24;
        rbtn_lp.gravity = Gravity::CenterVertical;
        mon_hdr->add_view(refresh_telem_btn, rbtn_lp);

        auto mon_sw = SwitchBuilder::create()
            ->checked(item->firewall_cfg.monitor_enabled)
            ->onCheckedChanged([this, item](bool checked) {
                item->firewall_cfg.monitor_enabled = checked;
                item->last_action_message = checked ? "Enabling logging (authenticating)..." : "Disabling logging (authenticating)...";
                rebuild_preview_column();
                std::weak_ptr<bool> weak_alive = m_alive;
                std::thread([this, weak_alive, item, checked]() {
                    bool ok = FirewallBackend::set_logging(checked);
                    if (auto* eng = AppEngine::instance()) {
                        eng->post_delayed(800, [this, weak_alive, item, ok]() {
                            auto a = weak_alive.lock();
                            if (!a || !*a) return;
                            FirewallBackend::sync_item_state(item);
                            item->last_action_message = ok ? "" : "Authentication failed";
                            deferred_rebuild_preview();
                            notify_state_changed();
                        });
                    }
                }).detach();
            })
            ->build();
        LayoutParams mon_sw_lp;
        mon_sw_lp.width = 44;
        mon_sw_lp.height = 24;
        mon_sw_lp.gravity = Gravity::CenterVertical;
        mon_hdr->add_view(mon_sw, mon_sw_lp);

        monitor_card->add_view(mon_hdr);

        if (item->firewall_cfg.monitor_enabled) {
            std::vector<TelemetryEntry> mon_telemetry = {
                {"Backend Engine", "UFW (iptables / netfilter)"},
                {"Blocked Probes Today", std::to_string(item->firewall_cfg.blocked_today) + " unauthorized requests"},
                {"Active Connections", std::to_string(item->firewall_cfg.active_connections) + " running sockets"},
                {"Monitored Interfaces", item->firewall_cfg.monitored_interfaces},
                {"Last Blocked Event", item->firewall_cfg.last_blocked_probe}
            };

            for (const auto& entry : mon_telemetry) {
                auto mrow = LinearLayoutBuilder::create()
                    ->orientation(Orientation::Horizontal)
                    ->padding(2, 2)
                    ->build();

                auto mk = TextViewBuilder::create()
                    ->text(entry.key)
                    ->caption(true)
                    ->textColor(config->colors.on_surface_variant)
                    ->build();
                LayoutParams mk_lp;
                mk_lp.width = 150;
                mrow->add_view(mk, mk_lp);

                auto mv = TextViewBuilder::create()
                    ->text(entry.value)
                    ->caption(true)
                    ->textColor(config->colors.on_surface)
                    ->build();
                LayoutParams mv_lp;
                mv_lp.width = static_cast<int>(LayoutDimension::MatchParent);
                mv_lp.weight = 1.0f;
                mrow->add_view(mv, mv_lp);

                monitor_card->add_view(mrow);
            }

            if (!item->firewall_cfg.recent_blocks.empty()) {
                auto r_hdr = TextViewBuilder::create()
                    ->text("Recent Blocked Events")
                    ->caption(true)
                    ->bold(true)
                    ->textColor(config->colors.on_surface_variant.with_alpha(0.8f))
                    ->build();
                r_hdr->set_margin(0, 6, 0, 2);
                monitor_card->add_view(r_hdr);

                for (const auto& blk : item->firewall_cfg.recent_blocks) {
                    auto b_tv = TextViewBuilder::create()
                        ->text(blk)
                        ->caption(true)
                        ->textColor(config->colors.on_surface_variant.with_alpha(0.7f))
                        ->ellipsize(true)
                        ->build();
                    monitor_card->add_view(b_tv);
                }
            }
        }

        add_preview_card(monitor_card);
    }

    return;
}


void MillerView::render_app_network_preview(const std::shared_ptr<SettingItem>& item, const std::shared_ptr<Config>& config) {
    auto card = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(16, 14)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.3f))
        ->cornerRadius(get_card_radius(config))
        ->build();

    auto icon = ImageViewBuilder::create()
        ->source("help-about")
        ->targetSize(20)
        ->fitMode(FitMode::Contain)->autoTint(true)
        ->build();
    LayoutParams icon_lp;
    icon_lp.width = 20;
    icon_lp.height = 20;
    icon_lp.gravity = Gravity::CenterVertical;
    card->add_view(icon, icon_lp);

    auto hint = TextViewBuilder::create()
        ->text("Please go to Apps -> Installed App -> Network Access.")
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface_variant)
        ->wrap(true)
        ->ellipsize(false)
        ->build();

    LayoutParams hint_lp;
    hint_lp.width = 0;
    hint_lp.height = static_cast<int>(LayoutDimension::WrapContent);
    hint_lp.weight = 1.0f;
    hint_lp.gravity = Gravity::CenterVertical;
    card->add_view(hint, hint_lp);

    add_preview_card(card);
    return;
}


} // namespace miqu
