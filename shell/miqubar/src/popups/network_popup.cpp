#include "network_popup.hpp"
#include "miqutoolkit/core/app_engine.hpp"
#include "miqutoolkit/core/config.hpp"
#include "miqutoolkit/view/edit_text.hpp"
#include "miqutoolkit/view/scroll_view.hpp"
#include <thread>

using namespace miqu;

namespace miqubar {

NetworkPopupView::NetworkPopupView(std::function<void()> on_close)
    : m_on_close(std::move(on_close)) {
    scan_networks();
    setup_ui();
}

NetworkPopupView::~NetworkPopupView() {
    if (m_alive) *m_alive = false;
}

void NetworkPopupView::scan_networks() {
    m_networks.clear();
    m_active_connection.clear();
    m_wifi_enabled = miquwifi::is_radio_enabled();
    if (!m_wifi_enabled) return;

    m_networks = miquwifi::list_networks(false);
    for (const auto& net : m_networks) {
        if (net.is_active) {
            m_active_connection = net.ssid;
            break;
        }
    }
}

void NetworkPopupView::rebuild_ui() {
    clear_views();
    setup_ui();
    request_redraw();
}

void NetworkPopupView::setup_ui() {
    auto config = Config::get();

    auto root = std::make_shared<LinearLayout>(Orientation::Vertical);
    root->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent),
        static_cast<int>(LayoutDimension::MatchParent)
    ));
    root->set_padding(16, 16, 16, 14);

    int base_font_size = config->metrics.font_size;
    int h2_font_size = config->metrics.h2_size;

    // Header row: Title + Rescan button + Master Wi-Fi Switch
    auto header = std::make_shared<LinearLayout>(Orientation::Horizontal);
    header->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent),
        static_cast<int>(LayoutDimension::WrapContent)
    ));
    header->set_gravity(Gravity::CenterVertical);
    header->set_margin(0, 0, 0, 6);

    auto title = TextViewBuilder::create()
        ->text("Wi-Fi")
        ->bold(true)
        ->textSize(h2_font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    title->set_layout_params(LayoutParams(0, static_cast<int>(LayoutDimension::WrapContent), 1.0f));
    header->add_view(title);

    if (m_wifi_enabled) {
        auto refresh_btn = ButtonBuilder::create()
            ->text("↻")
            ->flat(true)
            ->textSize(base_font_size + 2)
            ->padding(8, 2)
            ->build();
        refresh_btn->set_tooltip("Rescan networks");
        refresh_btn->set_layout_params(LayoutParams(30, 26));
        refresh_btn->set_margin(0, 0, 6, 0);
        refresh_btn->set_on_click_listener([this]() {
            if (!m_busy) run_rescan();
        });
        header->add_view(refresh_btn);
    }

    m_switch = SwitchBuilder::create()
        ->checked(m_wifi_enabled)
        ->onCheckedChanged([this](bool checked) {
            if (!m_busy) set_wifi_enabled(checked);
        })
        ->build();
    m_switch->set_layout_params(LayoutParams(46, 26));
    header->add_view(m_switch);
    root->add_view(header);

    // Status subtitle
    std::string status_text;
    if (!m_status_message.empty()) {
        status_text = m_status_message;
    } else if (!m_active_connection.empty()) {
        status_text = "Connected to " + m_active_connection;
    } else if (m_wifi_enabled) {
        status_text = m_networks.empty() ? "No networks found" : "Available Networks";
    } else {
        status_text = "Wi-Fi is Off";
    }

    m_status_label = TextViewBuilder::create()
        ->text(status_text)
        ->caption(true)
        ->textColor(!m_status_message.empty() ? config->colors.primary : config->colors.on_surface_variant)
        ->ellipsize(true)
        ->build();
    m_status_label->set_layout_params(LayoutParams(
        static_cast<int>(LayoutDimension::MatchParent),
        static_cast<int>(LayoutDimension::WrapContent)
    ));
    m_status_label->set_margin(0, 0, 0, 10);
    root->add_view(m_status_label);

    if (m_wifi_enabled) {
        auto scroll = std::make_shared<ScrollView>();
        scroll->set_layout_params(LayoutParams(
            static_cast<int>(LayoutDimension::MatchParent),
            0,
            1.0f
        ));

        m_network_list = std::make_shared<LinearLayout>(Orientation::Vertical);
        m_network_list->set_divider_spacing(6);
        m_network_list->set_layout_params(LayoutParams(
            static_cast<int>(LayoutDimension::MatchParent),
            static_cast<int>(LayoutDimension::WrapContent)
        ));

        for (const auto& net : m_networks) {
            bool is_expanded = (m_expanded_ssid == net.ssid);

            auto card = std::make_shared<LinearLayout>(Orientation::Vertical);
            card->set_layout_params(LayoutParams(
                static_cast<int>(LayoutDimension::MatchParent),
                static_cast<int>(LayoutDimension::WrapContent)
            ));
            card->set_divider_spacing(4);

            std::string label = net.ssid;
            if (net.is_active) label += "  ✓";
            else if (net.is_saved) label += "  • Saved";

            auto btn = ButtonBuilder::create()
                ->text(label)
                ->icon(miquwifi::resolve_signal_icon(net.signal, true))
                ->textSize(base_font_size + 1)
                ->build();
            btn->set_layout_params(LayoutParams(
                static_cast<int>(LayoutDimension::MatchParent),
                36
            ));
            btn->set_content_gravity(Gravity::Left | Gravity::CenterVertical);
            btn->set_padding(10, 4);
            if (net.is_active) btn->set_selected(true);
            else btn->set_flat(true);
            btn->set_on_click_listener([this, net]() {
                if (m_busy) return;
                if (m_expanded_ssid == net.ssid && !m_force_password_prompt) {
                    m_expanded_ssid.clear();
                    rebuild_ui();
                    return;
                }
                m_force_password_prompt = false;
                if (!net.is_active && !net.is_saved && !net.is_secured) {
                    run_connect(net.ssid, "");
                    return;
                }
                m_expanded_ssid = net.ssid;
                rebuild_ui();
            });
            card->add_view(btn);

            if (is_expanded) {
                auto panel = std::make_shared<LinearLayout>(Orientation::Vertical);
                panel->set_layout_params(LayoutParams(
                    static_cast<int>(LayoutDimension::MatchParent),
                    static_cast<int>(LayoutDimension::WrapContent)
                ));
                panel->set_padding(10, 6, 10, 8);
                panel->set_divider_spacing(6);
                panel->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
                panel->set_corner_radius(8);

                bool show_pwd = (m_force_password_prompt || (!net.is_active && !net.is_saved && net.is_secured));
                if (show_pwd) {
                    auto pwd_edit = EditTextBuilder::create()
                        ->text("")
                        ->hint("Wi-Fi password")
                        ->passwordMode(true)
                        ->editable(true)
                        ->padding(10, 4)
                        ->build();
                    pwd_edit->set_layout_params(LayoutParams(
                        static_cast<int>(LayoutDimension::MatchParent),
                        32
                    ));
                    panel->add_view(pwd_edit);

                    auto show_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
                    show_row->set_gravity(Gravity::CenterVertical);
                    show_row->set_divider_spacing(6);

                    auto sw = SwitchBuilder::create()
                        ->checked(false)
                        ->onCheckedChanged([pwd_edit](bool checked) {
                            pwd_edit->set_password_mode(!checked);
                            pwd_edit->request_redraw();
                        })
                        ->build();
                    sw->set_layout_params(LayoutParams(38, 22));
                    show_row->add_view(sw);

                    auto lbl = TextViewBuilder::create()
                        ->text("Show password")
                        ->caption(true)
                        ->muted(true)
                        ->build();
                    show_row->add_view(lbl);
                    panel->add_view(show_row);

                    auto btn_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
                    btn_row->set_gravity(Gravity::End);
                    btn_row->set_divider_spacing(6);

                    auto cancel_btn = ButtonBuilder::create()
                        ->text("Cancel")
                        ->style(ButtonStyle::Outlined)
                        ->padding(10, 4)
                        ->onClick([this]() {
                            m_expanded_ssid.clear();
                            m_force_password_prompt = false;
                            rebuild_ui();
                        })
                        ->build();
                    btn_row->add_view(cancel_btn);

                    auto conn_btn = ButtonBuilder::create()
                        ->text("Connect")
                        ->primary(true)
                        ->padding(12, 4)
                        ->onClick([this, s = net.ssid, pwd_edit]() {
                            run_connect(s, pwd_edit->get_text());
                        })
                        ->build();
                    btn_row->add_view(conn_btn);

                    panel->add_view(btn_row);
                } else {
                    auto btn_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
                    btn_row->set_gravity(Gravity::End);
                    btn_row->set_divider_spacing(6);

                    auto forget_btn = ButtonBuilder::create()
                        ->text("Forget")
                        ->style(ButtonStyle::Outlined)
                        ->padding(10, 4)
                        ->onClick([this, s = net.ssid]() {
                            run_forget(s);
                        })
                        ->build();
                    btn_row->add_view(forget_btn);

                    if (net.is_active) {
                        auto disc_btn = ButtonBuilder::create()
                            ->text("Disconnect")
                            ->primary(true)
                            ->padding(10, 4)
                            ->onClick([this]() {
                                run_disconnect();
                            })
                            ->build();
                        btn_row->add_view(disc_btn);
                    } else if (net.is_saved) {
                        auto conn_btn = ButtonBuilder::create()
                            ->text("Connect")
                            ->primary(true)
                            ->padding(12, 4)
                            ->onClick([this, s = net.ssid]() {
                                run_connect(s, "");
                            })
                            ->build();
                        btn_row->add_view(conn_btn);
                    }

                    panel->add_view(btn_row);
                }

                card->add_view(panel);
            }

            m_network_list->add_view(card);
        }

        scroll->add_view(m_network_list);
        root->add_view(scroll);
    }

    add_view(root);
}

void NetworkPopupView::set_wifi_enabled(bool enabled) {
    m_busy = true;
    m_wifi_enabled = enabled;
    m_expanded_ssid.clear();
    m_force_password_prompt = false;
    m_status_message = enabled ? "Turning Wi-Fi on..." : "Turning Wi-Fi off...";
    rebuild_ui();

    std::weak_ptr<bool> weak = m_alive;
    std::thread([this, weak, enabled]() {
        miquwifi::set_radio_enabled(enabled);
        if (auto* eng = AppEngine::instance()) {
            eng->post_delayed(0, [this, weak]() {
                auto a = weak.lock();
                if (!a || !*a) return;
                m_busy = false;
                m_status_message.clear();
                scan_networks();
                rebuild_ui();
            });
        }
    }).detach();
}

void NetworkPopupView::run_rescan() {
    m_busy = true;
    m_status_message = "Scanning...";
    rebuild_ui();

    std::weak_ptr<bool> weak = m_alive;
    std::thread([this, weak]() {
        miquwifi::rescan();
        if (auto* eng = AppEngine::instance()) {
            eng->post_delayed(0, [this, weak]() {
                auto a = weak.lock();
                if (!a || !*a) return;
                m_busy = false;
                m_status_message.clear();
                scan_networks();
                rebuild_ui();
            });
        }
    }).detach();
}

void NetworkPopupView::run_connect(const std::string& ssid, const std::string& password) {
    m_busy = true;
    m_status_message = "Connecting to " + ssid + "...";
    rebuild_ui();

    std::weak_ptr<bool> weak = m_alive;
    std::thread([this, weak, ssid, password]() {
        miquwifi::WifiOpResult res = miquwifi::connect_network(ssid, password);
        if (auto* eng = AppEngine::instance()) {
            eng->post_delayed(0, [this, weak, ssid, res]() {
                auto a = weak.lock();
                if (!a || !*a) return;
                m_busy = false;
                scan_networks();
                if (res.ok) {
                    m_expanded_ssid.clear();
                    m_force_password_prompt = false;
                    m_status_message = "Connected to " + ssid;
                } else if (res.needs_password) {
                    m_expanded_ssid = ssid;
                    m_force_password_prompt = true;
                    m_status_message = res.error.empty() ? "Password required." : res.error;
                } else {
                    m_status_message = res.error.empty() ? ("Failed to connect to " + ssid) : res.error;
                }
                rebuild_ui();
            });
        }
    }).detach();
}

void NetworkPopupView::run_disconnect() {
    m_busy = true;
    m_status_message = "Disconnecting...";
    rebuild_ui();

    std::weak_ptr<bool> weak = m_alive;
    std::thread([this, weak]() {
        bool ok = miquwifi::disconnect_current();
        if (auto* eng = AppEngine::instance()) {
            eng->post_delayed(0, [this, weak, ok]() {
                auto a = weak.lock();
                if (!a || !*a) return;
                m_busy = false;
                m_expanded_ssid.clear();
                m_force_password_prompt = false;
                scan_networks();
                m_status_message = ok ? "Disconnected" : "Failed to disconnect";
                rebuild_ui();
            });
        }
    }).detach();
}

void NetworkPopupView::run_forget(const std::string& ssid) {
    m_busy = true;
    m_status_message = "Forgetting " + ssid + "...";
    rebuild_ui();

    std::weak_ptr<bool> weak = m_alive;
    std::thread([this, weak, ssid]() {
        bool ok = miquwifi::forget_network(ssid);
        if (auto* eng = AppEngine::instance()) {
            eng->post_delayed(0, [this, weak, ssid, ok]() {
                auto a = weak.lock();
                if (!a || !*a) return;
                m_busy = false;
                m_expanded_ssid.clear();
                m_force_password_prompt = false;
                scan_networks();
                m_status_message = ok ? ("Forgot " + ssid) : ("Failed to forget " + ssid);
                rebuild_ui();
            });
        }
    }).detach();
}

miqu::Size NetworkPopupView::measure_size() const {
    if (!m_wifi_enabled) {
        return {340, 120};
    }
    return {340, 360};
}

} // namespace miqubar
