#include "miqusync_app.hpp"
#include <cstdio>

#include <algorithm>
#include <cctype>
#include <cmath>
#include <filesystem>
#include <fstream>
#include <pango/pangocairo.h>
#include <thread>

namespace fs = std::filesystem;

namespace miqu {

namespace {
std::string to_lower_str(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return std::tolower(c); });
    return s;
}

std::string format_bytes(uint64_t bytes) {
    const char* units[] = {"B", "KB", "MB", "GB"};
    double val = static_cast<double>(bytes);
    int idx = 0;
    while (val >= 1024.0 && idx < 3) {
        val /= 1024.0;
        ++idx;
    }
    char buf[32];
    if (idx == 0) snprintf(buf, sizeof(buf), "%llu B", static_cast<unsigned long long>(bytes));
    else snprintf(buf, sizeof(buf), "%.1f %s", val, units[idx]);
    return std::string(buf);
}

void draw_bubble_path(cairo_t* cr, double x, double y, double w, double h,
                      double rtl, double rtr, double rbr, double rbl) {
    cairo_new_sub_path(cr);
    cairo_arc(cr, x + w - rtr, y + rtr, rtr, -M_PI / 2.0, 0.0);
    cairo_arc(cr, x + w - rbr, y + h - rbr, rbr, 0.0, M_PI / 2.0);
    cairo_arc(cr, x + rbl, y + h - rbl, rbl, M_PI / 2.0, M_PI);
    cairo_arc(cr, x + rtl, y + rtl, rtl, M_PI, 3.0 * M_PI / 2.0);
    cairo_close_path(cr);
}

std::string extract_random_name(const std::string& alias) {
    size_t pos = alias.find(" · ");
    return (pos != std::string::npos) ? alias.substr(pos + 3) : alias;
}

std::string extract_device_name(const std::string& alias) {
    size_t pos = alias.find(" · ");
    return (pos != std::string::npos) ? alias.substr(0, pos) : "";
}

class ChatBubbleView : public View {
public:
    ChatBubbleView(std::string title, std::string body, ActivityKind kind,
                   ActivityScope scope = ActivityScope::None,
                   std::string attach_name = "", std::string attach_meta = "",
                   std::string device_sub = "")
        : m_title(std::move(title)), m_body(std::move(body)), m_kind(kind),
          m_scope(scope), m_attach_name(std::move(attach_name)), m_attach_meta(std::move(attach_meta)),
          m_device_sub(std::move(device_sub)) {}

    void draw(cairo_t* cr, const Rect& bounds) override {
        auto cfg = Config::get();
        const auto& col = cfg->colors;
        const std::string& font_fam = cfg->metrics.font_family;

        auto make_layout = [&](const std::string& text, int size_pt, bool bold, int max_w) {
            PangoLayout* lay = pango_cairo_create_layout(cr);
            PangoFontDescription* desc = pango_font_description_new();
            pango_font_description_set_family(desc, font_fam.c_str());
            pango_font_description_set_size(desc, size_pt * PANGO_SCALE);
            if (bold) pango_font_description_set_weight(desc, PANGO_WEIGHT_BOLD);
            pango_layout_set_font_description(lay, desc);
            pango_font_description_free(desc);
            pango_layout_set_width(lay, max_w * PANGO_SCALE);
            pango_layout_set_wrap(lay, PANGO_WRAP_WORD_CHAR);
            pango_layout_set_ellipsize(lay, PANGO_ELLIPSIZE_END);
            pango_layout_set_text(lay, text.c_str(), -1);
            return lay;
        };

        if (m_kind == ActivityKind::System) {
            int max_w = std::max(80, bounds.width - 64);
            PangoLayout* lay = make_layout(m_body, 9, false, max_w);
            int tw = 0, th = 0;
            pango_layout_get_pixel_size(lay, &tw, &th);
            double pw = std::min<double>(max_w + 20.0, tw + 24.0);
            double ph = std::min<double>(bounds.height - 6.0, th + 10.0);
            double px = bounds.x + (bounds.width - pw) * 0.5;
            double py = bounds.y + (bounds.height - ph) * 0.5;

            draw_bubble_path(cr, px, py, pw, ph, 11.0, 11.0, 11.0, 11.0);
            cairo_set_source_rgba(cr, col.surface_variant.r, col.surface_variant.g, col.surface_variant.b, 0.65);
            cairo_fill(cr);

            cairo_set_source_rgba(cr, col.on_surface_variant.r, col.on_surface_variant.g, col.on_surface_variant.b, col.on_surface_variant.a);
            cairo_move_to(cr, px + (pw - tw) * 0.5, py + (ph - th) * 0.5);
            pango_cairo_show_layout(cr, lay);
            g_object_unref(lay);
            return;
        }

        std::string full_title = m_title;
        if (m_scope == ActivityScope::Trusted) full_title += "  [mTLS]";
        else if (m_scope == ActivityScope::Public) full_title += "  [Nearby]";

        bool has_attach = !m_attach_name.empty();
        bool has_body = !m_body.empty();
        bool has_dev = !m_device_sub.empty();

        int max_w = std::max(160, static_cast<int>(bounds.width * 0.72));
        PangoLayout* title_lay = make_layout(full_title, 9, true, max_w - 24);
        PangoLayout* dev_lay = has_dev ? make_layout(m_device_sub, 8, false, max_w - 24) : nullptr;
        PangoLayout* body_lay = has_body ? make_layout(m_body, 11, false, max_w - 24) : nullptr;
        PangoLayout* att_lay = has_attach ? make_layout(m_attach_name + (m_attach_meta.empty() ? "" : "  (" + m_attach_meta + ")"), 10, true, max_w - 36) : nullptr;

        int t_w = 0, t_h = 0, d_w = 0, d_h = 0, b_w = 0, b_h = 0, a_w = 0, a_h = 0;
        pango_layout_get_pixel_size(title_lay, &t_w, &t_h);
        if (dev_lay) pango_layout_get_pixel_size(dev_lay, &d_w, &d_h);
        if (body_lay) pango_layout_get_pixel_size(body_lay, &b_w, &b_h);
        if (att_lay) pango_layout_get_pixel_size(att_lay, &a_w, &a_h);

        double attach_card_h = has_attach ? (a_h + 10.0) : 0.0;
        double content_w = std::max({t_w, d_w, b_w, has_attach ? (a_w + 18) : 0});
        double bw = std::min<double>(max_w, content_w + 28.0);
        double bh = std::min<double>(bounds.height - 4.0, t_h + d_h + attach_card_h + b_h + (has_attach && has_body ? 24.0 : 18.0));
        double bx = (m_kind == ActivityKind::Sent)
                        ? (bounds.x + bounds.width - bw - 10.0)
                        : (bounds.x + 10.0);
        double by = bounds.y + (bounds.height - bh) * 0.5;

        if (m_kind == ActivityKind::Sent) {
            draw_bubble_path(cr, bx, by, bw, bh, 16.0, 16.0, 4.0, 16.0);
            if (m_scope == ActivityScope::Trusted || m_scope == ActivityScope::Private) {
                cairo_set_source_rgba(cr, 0.06, 0.31, 0.29, 0.94);
            } else {
                cairo_set_source_rgba(cr, col.primary_container.r, col.primary_container.g, col.primary_container.b, col.primary_container.a);
            }
            cairo_fill(cr);
        } else {
            draw_bubble_path(cr, bx, by, bw, bh, 16.0, 16.0, 16.0, 4.0);
            cairo_set_source_rgba(cr, col.surface_variant.r, col.surface_variant.g, col.surface_variant.b, col.surface_variant.a);
            cairo_fill_preserve(cr);
            if (m_scope == ActivityScope::Trusted) {
                cairo_set_source_rgba(cr, 0.176, 0.831, 0.749, 0.70);
                cairo_set_line_width(cr, 1.2);
            } else {
                cairo_set_source_rgba(cr, col.outline_variant.r, col.outline_variant.g, col.outline_variant.b, 0.45);
                cairo_set_line_width(cr, 1.0);
            }
            cairo_stroke(cr);
        }

        Color t_col = (m_kind == ActivityKind::Sent) ? col.on_primary_container : col.primary;
        Color b_col = (m_kind == ActivityKind::Sent) ? col.on_primary_container : col.on_surface;
        if (m_kind == ActivityKind::Sent && (m_scope == ActivityScope::Trusted || m_scope == ActivityScope::Private)) {
            t_col = {0.60, 0.96, 0.89, 1.0};
            b_col = {0.88, 0.99, 0.96, 1.0};
        } else if (m_kind == ActivityKind::Received && m_scope == ActivityScope::Trusted) {
            t_col = {0.176, 0.831, 0.749, 1.0};
        }

        double cur_y = by + 7.0;
        cairo_set_source_rgba(cr, t_col.r, t_col.g, t_col.b, t_col.a);
        cairo_move_to(cr, bx + 13.0, cur_y);
        pango_cairo_show_layout(cr, title_lay);
        cur_y += t_h + (dev_lay ? 1.0 : 4.0);

        if (dev_lay) {
            cairo_set_source_rgba(cr, b_col.r, b_col.g, b_col.b, 0.65);
            cairo_move_to(cr, bx + 13.0, cur_y);
            pango_cairo_show_layout(cr, dev_lay);
            cur_y += d_h + 4.0;
        }

        if (att_lay) {
            draw_bubble_path(cr, bx + 11.0, cur_y, bw - 22.0, attach_card_h, 8.0, 8.0, 8.0, 8.0);
            cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.12);
            cairo_fill(cr);
            cairo_set_source_rgba(cr, b_col.r, b_col.g, b_col.b, b_col.a);
            cairo_move_to(cr, bx + 19.0, cur_y + 5.0);
            pango_cairo_show_layout(cr, att_lay);
            cur_y += attach_card_h + 4.0;
        }

        if (body_lay) {
            cairo_set_source_rgba(cr, b_col.r, b_col.g, b_col.b, b_col.a);
            cairo_move_to(cr, bx + 13.0, cur_y);
            pango_cairo_show_layout(cr, body_lay);
        }

        g_object_unref(title_lay);
        if (dev_lay) g_object_unref(dev_lay);
        if (att_lay) g_object_unref(att_lay);
        if (body_lay) g_object_unref(body_lay);
    }

private:
    std::string m_title;
    std::string m_body;
    ActivityKind m_kind;
    ActivityScope m_scope;
    std::string m_attach_name;
    std::string m_attach_meta;
    std::string m_device_sub;
};
} // namespace

MiquSyncApp::MiquSyncApp(std::shared_ptr<AppEngine> engine)
    : m_engine(std::move(engine))
    , m_alive(std::make_shared<std::atomic<bool>>(true)) {}

MiquSyncApp::~MiquSyncApp() {
    if (m_alive) *m_alive = false;
    m_ipc.disconnect(); // Leaves miqusyncd running in the background!
}

void MiquSyncApp::load_config_options(const std::string& conf_path) {
    if (conf_path.empty() || !fs::exists(conf_path)) return;
    std::ifstream file(conf_path);
    if (!file.is_open()) return;

    auto trim = [](std::string s) {
        size_t a = s.find_first_not_of(" \t\r\n");
        if (a == std::string::npos) return std::string();
        size_t b = s.find_last_not_of(" \t\r\n");
        return s.substr(a, b - a + 1);
    };

    std::string line;
    while (std::getline(file, line)) {
        size_t hash_pos = line.find('#');
        if (hash_pos != std::string::npos) line = line.substr(0, hash_pos);
        line = trim(line);
        if (line.empty() || line[0] == '[') continue;
        size_t eq = line.find('=');
        if (eq == std::string::npos) continue;
        std::string key = trim(line.substr(0, eq));
        std::string val = trim(line.substr(eq + 1));
        if (key == "window_width") { try { m_app_config.window_width = std::stoi(val); } catch (const std::exception& e) { std::fprintf(stderr, "[miqusync_app] Ignored error: %s\n", e.what()); } }
        else if (key == "window_height") { try { m_app_config.window_height = std::stoi(val); } catch (const std::exception& e) { std::fprintf(stderr, "[miqusync_app] Ignored error: %s\n", e.what()); } }
    }
}

bool MiquSyncApp::init() {
    std::string user_conf = FsUtils::get_user_config_file("miqusync");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqusync");
    load_config_options(target_conf);

    setup_ui();

    m_window = WindowBuilder::create()
        ->title("MiquSync")
        ->appId("miqusync")
        ->role(WindowRole::Toplevel)
        ->preferredSize(m_app_config.window_width, m_app_config.window_height)
        ->keyboardInteractive(true)
        ->contentView(m_root_layout)
        ->onClose([this]() {
            if (m_engine) m_engine->quit();
        })
        ->onKeyboardEnter([this]() {
            m_window_focused = true;
            m_ipc.set_focused(true);
        })
        ->onKeyboardLeave([this]() {
            m_window_focused = false;
            m_ipc.set_focused(false);
        })
        ->build();

    if (!m_window) return false;

    m_engine->register_window(m_window);
    sync_theme();
    connect_daemon();
    return true;
}

void MiquSyncApp::relayout_and_redraw() {
    if (m_root_layout) m_root_layout->request_redraw();
    if (m_window) m_window->schedule_redraw();
}

void MiquSyncApp::set_status_notice(const std::string& msg, bool) {
    if (!m_notice_bar || !m_notice_text) return;
    if (msg.empty()) {
        m_notice_bar->set_visibility(Visibility::Gone);
    } else {
        m_notice_text->set_text(msg);
        m_notice_bar->set_visibility(Visibility::Visible);
    }
    relayout_and_redraw();
}

void MiquSyncApp::update_visibility_button() {
    if (!m_visibility_btn) return;
    m_visibility_btn->set_text(m_discoverable ? "Visible" : "Stealth");
    m_visibility_btn->set_outlined(m_discoverable);
    m_visibility_btn->set_primary(!m_discoverable);
}

void MiquSyncApp::setup_ui() {
    const auto& col = Config::get()->colors;

    LayoutParams wrap_w;
    wrap_w.width = static_cast<int>(LayoutDimension::MatchParent);
    wrap_w.height = static_cast<int>(LayoutDimension::WrapContent);

    LayoutParams fill_p;
    fill_p.width = static_cast<int>(LayoutDimension::MatchParent);
    fill_p.height = 0;
    fill_p.weight = 1.0f;

    LayoutParams div_h;
    div_h.width = static_cast<int>(LayoutDimension::MatchParent);
    div_h.height = 1;

    m_root_layout = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_root_layout->set_padding(0);

    m_header_bar = std::make_shared<AppHeaderBar>("folder-remote", "MiquSync", "Close");
    m_header_bar->set_subtitle("Connecting to miqusyncd...");
    m_header_bar->set_on_close([this]() {
        if (m_window) m_window->request_close();
    });

    LayoutParams hbp;
    hbp.height = 30;
    hbp.gravity = Gravity::CenterVertical;

    m_visibility_btn = std::make_shared<Button>("Visible");
    m_visibility_btn->set_outlined(true);
    m_visibility_btn->set_on_click_listener([this]() {
        m_ipc.set_discoverable(!m_discoverable);
    });
    m_header_bar->add_right_view(m_visibility_btn, hbp);

    auto refresh_peers_btn = std::make_shared<Button>("Scan");
    refresh_peers_btn->set_outlined(true);
    refresh_peers_btn->set_on_click_listener([this]() { m_ipc.scan(); });
    m_header_bar->add_right_view(refresh_peers_btn, hbp);

    m_root_layout->add_view(m_header_bar, wrap_w);
    m_top_divider = std::make_shared<DividerView>();
    m_root_layout->add_view(m_top_divider, div_h);

    m_body_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_root_layout->add_view(m_body_row, fill_p);

    m_sidebar = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_sidebar->set_padding(14);
    m_sidebar->set_divider_spacing(8);
    LayoutParams sp;
    sp.width = 264;
    sp.height = static_cast<int>(LayoutDimension::MatchParent);
    m_body_row->add_view(m_sidebar, sp);

    m_trusted_title = std::make_shared<TextView>("MY DEVICES (0)");
    m_trusted_title->set_bold(true);
    m_trusted_title->set_text_size(11);
    m_trusted_title->set_text_color(col.primary);
    m_sidebar->add_view(m_trusted_title, wrap_w);

    m_trusted_empty = std::make_shared<TextView>("No paired devices yet.\nSelect a Nearby device and click Pair.");
    m_trusted_empty->set_text_size(11);
    m_trusted_empty->set_text_color(col.on_surface_variant);
    m_sidebar->add_view(m_trusted_empty, wrap_w);

    m_trusted_list = std::make_shared<ListView>();
    m_trusted_list->set_item_height(52);
    m_trusted_list->set_spacing(4);
    m_trusted_list->set_selectable(true);
    m_trusted_list->set_visibility(Visibility::Gone);
    m_trusted_list->set_on_item_click_listener([this](size_t index, std::shared_ptr<View>) {
        select_trusted_peer(static_cast<int>(index));
    });
    LayoutParams tlp;
    tlp.width = static_cast<int>(LayoutDimension::MatchParent);
    tlp.height = 140;
    m_sidebar->add_view(m_trusted_list, tlp);

    m_sidebar_divider = std::make_shared<DividerView>();
    m_sidebar->add_view(m_sidebar_divider, div_h);

    m_nearby_title = std::make_shared<TextView>("NEARBY (0)");
    m_nearby_title->set_bold(true);
    m_nearby_title->set_text_size(11);
    m_nearby_title->set_text_color(col.on_surface_variant);
    m_sidebar->add_view(m_nearby_title, wrap_w);

    m_all_nearby_btn = std::make_shared<Button>("All Nearby (Broadcast)");
    m_all_nearby_btn->set_outlined(true);
    m_all_nearby_btn->set_on_click_listener([this]() { select_all_nearby(); });
    LayoutParams allbp;
    allbp.width = static_cast<int>(LayoutDimension::MatchParent);
    allbp.height = 34;
    m_sidebar->add_view(m_all_nearby_btn, allbp);

    m_nearby_empty = std::make_shared<TextView>("No unpaired devices on this Wi-Fi.");
    m_nearby_empty->set_text_size(11);
    m_nearby_empty->set_text_color(col.on_surface_variant);
    m_sidebar->add_view(m_nearby_empty, wrap_w);

    m_nearby_list = std::make_shared<ListView>();
    m_nearby_list->set_item_height(52);
    m_nearby_list->set_spacing(4);
    m_nearby_list->set_selectable(true);
    m_nearby_list->set_on_item_click_listener([this](size_t index, std::shared_ptr<View>) {
        select_nearby_peer(static_cast<int>(index));
    });
    m_sidebar->add_view(m_nearby_list, fill_p);

    m_sidebar_bottom_divider = std::make_shared<DividerView>();
    m_sidebar->add_view(m_sidebar_bottom_divider, div_h);

    auto clip_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    clip_row->set_gravity(Gravity::CenterVertical);
    clip_row->set_divider_spacing(8);

    m_auto_clip_label = std::make_shared<TextView>("Auto-clip (My Devices)");
    m_auto_clip_label->set_text_size(11);
    LayoutParams acl_p;
    acl_p.width = 0;
    acl_p.height = static_cast<int>(LayoutDimension::WrapContent);
    acl_p.weight = 1.0f;
    clip_row->add_view(m_auto_clip_label, acl_p);

    m_auto_clip_switch = std::make_shared<Switch>();
    m_auto_clip_switch->set_checked(true);
    m_auto_clip_switch->set_on_checked_changed_listener([this](bool checked) {
        if (m_suppress_switch_cb) return;
        m_ipc.set_auto_clipboard(checked);
    });
    LayoutParams sw_p;
    sw_p.width = static_cast<int>(LayoutDimension::WrapContent);
    sw_p.height = static_cast<int>(LayoutDimension::WrapContent);
    clip_row->add_view(m_auto_clip_switch, sw_p);
    m_sidebar->add_view(clip_row, wrap_w);

    auto clip_hint = std::make_shared<TextView>(
        "Paired mTLS only. PC→Phone is instant; Android 10+ restricts background Phone→PC reads (use notification \"Send Clipboard\" or optional ADB READ_LOGS).");
    clip_hint->set_text_size(9);
    clip_hint->set_text_color(col.on_surface_variant);
    m_sidebar->add_view(clip_hint, wrap_w);

    auto daemon_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    daemon_row->set_gravity(Gravity::CenterVertical);
    daemon_row->set_divider_spacing(8);

    m_device_id_label = std::make_shared<TextView>("Daemon: starting...");
    m_device_id_label->set_text_size(10);
    m_device_id_label->set_text_color(col.on_surface_variant);
    LayoutParams did_p;
    did_p.width = 0;
    did_p.height = static_cast<int>(LayoutDimension::WrapContent);
    did_p.weight = 1.0f;
    daemon_row->add_view(m_device_id_label, did_p);

    auto stop_daemon_btn = std::make_shared<Button>("Stop");
    stop_daemon_btn->set_outlined(true);
    stop_daemon_btn->set_text_size(10);
    stop_daemon_btn->set_on_click_listener([this]() {
        m_ipc.shutdown_daemon();
        m_ipc.disconnect();
        if (m_engine) m_engine->quit();
    });
    LayoutParams stop_p;
    stop_p.width = static_cast<int>(LayoutDimension::WrapContent);
    stop_p.height = 24;
    daemon_row->add_view(stop_daemon_btn, stop_p);
    m_sidebar->add_view(daemon_row, wrap_w);

    m_pane_divider = std::make_shared<DividerView>();
    m_pane_divider->set_orientation(Orientation::Vertical);
    LayoutParams pdp;
    pdp.width = 1;
    pdp.height = static_cast<int>(LayoutDimension::MatchParent);
    m_body_row->add_view(m_pane_divider, pdp);

    m_main_pane = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_main_pane->set_padding(14);
    m_main_pane->set_divider_spacing(10);
    LayoutParams mp;
    mp.width = 0;
    mp.height = static_cast<int>(LayoutDimension::MatchParent);
    mp.weight = 1.0f;
    m_body_row->add_view(m_main_pane, mp);

    m_transfer_page = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_transfer_page->set_divider_spacing(10);
    m_main_pane->add_view(m_transfer_page, fill_p);

    m_target_card = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_target_card->set_gravity(Gravity::CenterVertical);
    m_target_card->set_padding(14, 10, 14, 10);
    m_target_card->set_corner_radius(14);
    m_target_card->set_background_color(col.surface_variant);
    m_target_card->set_divider_spacing(8);

    auto target_text_col = std::make_shared<LinearLayout>(Orientation::Vertical);
    target_text_col->set_divider_spacing(2);
    LayoutParams ttcol_p;
    ttcol_p.width = 0;
    ttcol_p.height = static_cast<int>(LayoutDimension::WrapContent);
    ttcol_p.weight = 1.0f;

    m_target_title = std::make_shared<TextView>("All Nearby");
    m_target_title->set_text_size(14);
    m_target_title->set_bold(true);
    m_target_title->set_text_color(col.on_surface);
    target_text_col->add_view(m_target_title, wrap_w);

    m_target_subtitle = std::make_shared<TextView>("Broadcast to unpaired devices on this Wi-Fi");
    m_target_subtitle->set_text_size(11);
    m_target_subtitle->set_text_color(col.on_surface_variant);
    target_text_col->add_view(m_target_subtitle, wrap_w);
    m_target_card->add_view(target_text_col, ttcol_p);

    LayoutParams tbp;
    tbp.height = 32;

    m_pair_action_btn = std::make_shared<Button>("Pair Device");
    m_pair_action_btn->set_primary(true);
    m_pair_action_btn->set_visibility(Visibility::Gone);
    m_pair_action_btn->set_on_click_listener([this]() { pair_selected_peer(); });
    m_target_card->add_view(m_pair_action_btn, tbp);

    m_launch_action_btn = std::make_shared<Button>("Launch App");
    m_launch_action_btn->set_outlined(true);
    m_launch_action_btn->set_visibility(Visibility::Gone);
    m_launch_action_btn->set_on_click_listener([this]() {
        const auto* sel = get_selected_peer();
        if (sel && sel->is_trusted && sel->online) {
            m_msg_input->set_text("/launch @" + sel->alias + " ");
            ensure_remote_apps_loaded(*sel);
            update_inline_picker();
        }
    });
    m_target_card->add_view(m_launch_action_btn, tbp);

    m_unpair_action_btn = std::make_shared<Button>("Unpair");
    m_unpair_action_btn->set_outlined(true);
    m_unpair_action_btn->set_visibility(Visibility::Gone);
    m_unpair_action_btn->set_on_click_listener([this]() { unpair_selected_peer(); });
    m_target_card->add_view(m_unpair_action_btn, tbp);

    m_transfer_page->add_view(m_target_card, wrap_w);

    m_notice_bar = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_notice_bar->set_gravity(Gravity::CenterVertical);
    m_notice_bar->set_padding(12, 7, 10, 7);
    m_notice_bar->set_corner_radius(10);
    m_notice_bar->set_background_color(col.primary_container);
    m_notice_bar->set_visibility(Visibility::Gone);

    m_notice_text = std::make_shared<TextView>("");
    m_notice_text->set_text_size(12);
    m_notice_text->set_text_color(col.on_primary_container);
    LayoutParams nlp_txt;
    nlp_txt.width = 0;
    nlp_txt.height = static_cast<int>(LayoutDimension::WrapContent);
    nlp_txt.weight = 1.0f;
    m_notice_bar->add_view(m_notice_text, nlp_txt);

    m_notice_close_btn = std::make_shared<Button>("Dismiss");
    m_notice_close_btn->set_outlined(true);
    m_notice_close_btn->set_on_click_listener([this]() { set_status_notice(""); });
    LayoutParams ncbp;
    ncbp.height = 26;
    m_notice_bar->add_view(m_notice_close_btn, ncbp);
    m_transfer_page->add_view(m_notice_bar, wrap_w);

    m_progress_bar = std::make_shared<ProgressBar>();
    m_progress_bar->set_progress(0.0f);
    m_progress_bar->set_visibility(Visibility::Gone);
    LayoutParams pbp;
    pbp.width = static_cast<int>(LayoutDimension::MatchParent);
    pbp.height = 6;
    m_transfer_page->add_view(m_progress_bar, pbp);

    m_transfer_status = std::make_shared<TextView>("");
    m_transfer_status->set_text_size(11);
    m_transfer_status->set_visibility(Visibility::Gone);
    m_transfer_page->add_view(m_transfer_status, wrap_w);

    m_empty_card = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_empty_card->set_padding(20, 18, 20, 18);
    m_empty_card->set_corner_radius(16);
    m_empty_card->set_background_color(col.surface_variant);
    m_empty_card->set_divider_spacing(6);

    m_empty_title = std::make_shared<TextView>("Ready to share");
    m_empty_title->set_text_size(16);
    m_empty_title->set_bold(true);
    m_empty_title->set_text_color(col.on_surface);
    m_empty_card->add_view(m_empty_title, wrap_w);

    m_empty_body = std::make_shared<TextView>(
        "My Devices: Pair once with a 6-digit code for encrypted mTLS auto-clipboard, instant files, remote app launch, and typing.\n"
        "Nearby: Quick Wi-Fi chat and files with anyone nearby. Closing this window keeps miqusyncd running in the background.");
    m_empty_body->set_text_size(12);
    m_empty_body->set_text_color(col.on_surface_variant);
    m_empty_card->add_view(m_empty_body, wrap_w);
    m_transfer_page->add_view(m_empty_card, wrap_w);

    m_activity_list = std::make_shared<ListView>();
    m_activity_list->set_item_height(84);
    m_activity_list->set_spacing(4);
    m_transfer_page->add_view(m_activity_list, fill_p);

    m_mention_list = std::make_shared<ListView>();
    m_mention_list->set_item_height(42);
    m_mention_list->set_spacing(2);
    m_mention_list->set_visibility(Visibility::Gone);
    m_mention_list->set_on_item_click_listener([this](size_t index, std::shared_ptr<View>) {
        on_picker_item_clicked(index);
    });
    LayoutParams mlp;
    mlp.width = static_cast<int>(LayoutDimension::MatchParent);
    mlp.height = 176;
    m_transfer_page->add_view(m_mention_list, mlp);

    m_pair_banner = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_pair_banner->set_divider_spacing(8);
    m_pair_banner->set_padding(16, 14, 16, 14);
    m_pair_banner->set_corner_radius(14);
    m_pair_banner->set_background_color(col.primary_container);
    m_pair_banner->set_visibility(Visibility::Gone);

    m_pair_title = std::make_shared<TextView>("Pair Device");
    m_pair_title->set_text_size(14);
    m_pair_title->set_bold(true);
    m_pair_title->set_text_color(col.on_primary_container);
    m_pair_banner->add_view(m_pair_title, wrap_w);

    m_pair_code = std::make_shared<TextView>("000 000");
    m_pair_code->set_text_size(28);
    m_pair_code->set_bold(true);
    m_pair_code->set_text_color(col.primary);
    m_pair_banner->add_view(m_pair_code, wrap_w);

    m_pair_desc = std::make_shared<TextView>("");
    m_pair_desc->set_text_size(12);
    m_pair_desc->set_text_color(col.on_primary_container);
    m_pair_banner->add_view(m_pair_desc, wrap_w);

    auto pair_btn_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    pair_btn_row->set_divider_spacing(8);
    m_pair_accept_btn = std::make_shared<Button>("Match & Trust");
    m_pair_accept_btn->set_primary(true);
    m_pair_accept_btn->set_on_click_listener([this]() {
        if (m_active_pair_req_id != 0) {
            m_ipc.respond_consent("pair", m_active_pair_req_id, true);
            m_active_pair_req_id = 0;
        }
        m_pair_banner->set_visibility(Visibility::Gone);
        relayout_and_redraw();
    });
    m_pair_cancel_btn = std::make_shared<Button>("Cancel");
    m_pair_cancel_btn->set_outlined(true);
    m_pair_cancel_btn->set_on_click_listener([this]() {
        if (m_active_pair_req_id != 0) {
            m_ipc.respond_consent("pair", m_active_pair_req_id, false);
            m_active_pair_req_id = 0;
        }
        m_pair_banner->set_visibility(Visibility::Gone);
        relayout_and_redraw();
    });
    pair_btn_row->add_view(m_pair_accept_btn, tbp);
    pair_btn_row->add_view(m_pair_cancel_btn, tbp);
    m_pair_banner->add_view(pair_btn_row, wrap_w);
    m_transfer_page->add_view(m_pair_banner, wrap_w);

    m_file_banner = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_file_banner->set_divider_spacing(6);
    m_file_banner->set_padding(14, 12, 14, 12);
    m_file_banner->set_corner_radius(14);
    m_file_banner->set_background_color(col.surface_variant);
    m_file_banner->set_visibility(Visibility::Gone);

    m_file_title = std::make_shared<TextView>("Incoming File (Nearby)");
    m_file_title->set_text_size(13);
    m_file_title->set_bold(true);
    m_file_title->set_text_color(col.primary);
    m_file_banner->add_view(m_file_title, wrap_w);

    m_file_desc = std::make_shared<TextView>("");
    m_file_desc->set_text_size(12);
    m_file_desc->set_text_color(col.on_surface);
    m_file_banner->add_view(m_file_desc, wrap_w);

    auto file_btn_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    file_btn_row->set_divider_spacing(8);
    m_file_accept_btn = std::make_shared<Button>("Accept");
    m_file_accept_btn->set_primary(true);
    m_file_accept_btn->set_on_click_listener([this]() {
        if (m_active_file_req_id != 0) {
            m_ipc.respond_consent("file", m_active_file_req_id, true);
            m_active_file_req_id = 0;
        }
        m_file_banner->set_visibility(Visibility::Gone);
        relayout_and_redraw();
    });
    m_file_decline_btn = std::make_shared<Button>("Decline");
    m_file_decline_btn->set_outlined(true);
    m_file_decline_btn->set_on_click_listener([this]() {
        if (m_active_file_req_id != 0) {
            m_ipc.respond_consent("file", m_active_file_req_id, false);
            m_active_file_req_id = 0;
        }
        m_file_banner->set_visibility(Visibility::Gone);
        relayout_and_redraw();
    });
    file_btn_row->add_view(m_file_accept_btn, tbp);
    file_btn_row->add_view(m_file_decline_btn, tbp);
    m_file_banner->add_view(file_btn_row, wrap_w);
    m_transfer_page->add_view(m_file_banner, wrap_w);

    m_attachment_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_attachment_row->set_divider_spacing(8);
    m_attachment_row->set_gravity(Gravity::CenterVertical);
    m_attachment_row->set_visibility(Visibility::Gone);
    m_attachment_label = std::make_shared<TextView>("");
    m_attachment_label->set_text_size(12);
    m_attachment_label->set_bold(true);
    LayoutParams alp;
    alp.width = 0;
    alp.height = static_cast<int>(LayoutDimension::WrapContent);
    alp.weight = 1.0f;
    m_attachment_row->add_view(m_attachment_label, alp);
    m_attachment_clear_btn = std::make_shared<Button>("Remove");
    m_attachment_clear_btn->set_outlined(true);
    m_attachment_clear_btn->set_on_click_listener([this]() {
        m_pending_attachment_path.clear();
        m_attachment_row->set_visibility(Visibility::Gone);
        relayout_and_redraw();
    });
    LayoutParams acbp;
    acbp.height = 28;
    m_attachment_row->add_view(m_attachment_clear_btn, acbp);
    m_transfer_page->add_view(m_attachment_row, wrap_w);

    m_compose_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_compose_row->set_divider_spacing(8);

    m_attach_btn = std::make_shared<Button>("Attach");
    m_attach_btn->set_outlined(true);
    m_attach_btn->set_on_click_listener([this]() { pick_and_send_file(); });
    LayoutParams abp;
    abp.width = 74;
    abp.height = 38;
    m_compose_row->add_view(m_attach_btn, abp);

    m_msg_input = std::make_shared<EditText>();
    m_msg_input->set_hint("Message All Nearby...");
    m_msg_input->set_on_text_changed_listener([this](std::shared_ptr<EditText>, const std::string&) {
        update_inline_picker();
    });
    m_msg_input->set_on_submit_listener([this](const std::string&) { send_chat_message(); });
    LayoutParams mip;
    mip.width = 0;
    mip.height = 38;
    mip.weight = 1.0f;
    m_compose_row->add_view(m_msg_input, mip);

    m_commands_btn = std::make_shared<Button>("/");
    m_commands_btn->set_outlined(true);
    m_commands_btn->set_on_click_listener([this]() {
        std::string cur = m_msg_input->get_text();
        if (m_mention_list->get_visibility() == Visibility::Visible && !cur.empty() && cur[0] == '/') {
            m_msg_input->set_text("");
            m_mention_list->set_visibility(Visibility::Gone);
        } else {
            m_msg_input->set_text("/");
            update_inline_picker();
        }
        relayout_and_redraw();
    });
    LayoutParams cbp;
    cbp.width = 38;
    cbp.height = 38;
    m_compose_row->add_view(m_commands_btn, cbp);

    m_msg_send_btn = std::make_shared<Button>("Send");
    m_msg_send_btn->set_primary(true);
    m_msg_send_btn->set_on_click_listener([this]() { send_chat_message(); });
    LayoutParams sbp;
    sbp.width = 82;
    sbp.height = 38;
    m_compose_row->add_view(m_msg_send_btn, sbp);

    m_transfer_page->add_view(m_compose_row, wrap_w);
}

void MiquSyncApp::connect_daemon() {
    auto alive = m_alive;
    miqusync::IpcCallbacks cbs;

    cbs.on_state = [this, alive](const miqusync::DaemonState& st, const std::vector<miqusync::IpcActivity>& history) {
        m_engine->post([this, alive, st, history]() {
            if (!*alive) return;
            m_device_name = st.device_name;
            m_identity_fp = st.identity_fp;
            m_trusted_port = st.trusted_port;
            m_discoverable = st.discoverable;
            m_auto_clipboard = st.auto_clipboard;
            m_trusted_peers = st.trusted_peers;
            m_nearby_peers = st.nearby_peers;

            m_suppress_switch_cb = true;
            m_auto_clip_switch->set_checked(m_auto_clipboard);
            m_suppress_switch_cb = false;
            m_ipc.set_focused(m_window_focused);

            std::string short_fp = m_identity_fp.size() >= 12 ? m_identity_fp.substr(0, 12) : m_identity_fp;
            m_device_id_label->set_text("miqusyncd · ID " + short_fp + " · :" + std::to_string(m_trusted_port));
            update_visibility_button();

            for (const auto& h : history) append_activity_from_ipc(h);
            refresh_peers_ui();
        });
    };

    cbs.on_peers = [this, alive](const std::vector<miqusync::PeerInfo>& trusted, const std::vector<miqusync::PeerInfo>& nearby) {
        m_engine->post([this, alive, trusted, nearby]() {
            if (!*alive) return;
            m_trusted_peers = trusted;
            m_nearby_peers = nearby;
            refresh_peers_ui();
        });
    };

    cbs.on_settings = [this, alive](bool discoverable, bool auto_clip) {
        m_engine->post([this, alive, discoverable, auto_clip]() {
            if (!*alive) return;
            m_discoverable = discoverable;
            m_auto_clipboard = auto_clip;
            m_suppress_switch_cb = true;
            m_auto_clip_switch->set_checked(auto_clip);
            m_suppress_switch_cb = false;
            m_ipc.set_focused(m_window_focused);
            update_visibility_button();
            refresh_peers_ui();
        });
    };

    cbs.on_activity = [this, alive](const miqusync::IpcActivity& entry) {
        m_engine->post([this, alive, entry]() {
            if (*alive) append_activity_from_ipc(entry);
        });
    };

    cbs.on_notice = [this, alive](const std::string& text, bool is_error) {
        m_engine->post([this, alive, text, is_error]() {
            if (*alive) set_status_notice(text, is_error);
        });
    };

    cbs.on_file_progress = [this, alive](const std::string& filename, const std::string&,
                                         uint64_t done, uint64_t total, bool is_upload, bool finished, bool) {
        m_engine->post([this, alive, filename, done, total, is_upload, finished]() {
            if (!*alive) return;
            if (finished) {
                m_progress_bar->set_visibility(Visibility::Gone);
                m_transfer_status->set_visibility(Visibility::Gone);
            } else {
                float frac = total > 0 ? static_cast<float>(done) / static_cast<float>(total) : 0.0f;
                m_progress_bar->set_progress(frac);
                m_progress_bar->set_visibility(Visibility::Visible);
                m_transfer_status->set_visibility(Visibility::Visible);
                m_transfer_status->set_text((is_upload ? "Sending " : "Receiving ") + filename +
                                            " — " + format_bytes(done) + " / " + format_bytes(total));
            }
            relayout_and_redraw();
        });
    };

    cbs.on_apps_result = [this, alive](const std::string& sid, bool ok, const std::string& err,
                                       const std::vector<miqusync::RemoteAppInfo>& apps) {
        m_engine->post([this, alive, sid, ok, err, apps]() mutable {
            if (!*alive) return;
            if (m_fetching_session_id == sid) m_fetching_session_id.clear();
            if (!ok) {
                set_status_notice("Could not load apps: " + err, true);
                return;
            }
            auto sorted = apps;
            std::sort(sorted.begin(), sorted.end(), [](const auto& a, const auto& b) {
                return to_lower_str(a.name) < to_lower_str(b.name);
            });
            m_remote_apps_cache[sid] = std::move(sorted);
            update_inline_picker();
        });
    };

    cbs.on_pair_prompt = [this, alive](uint64_t req_id, const std::string& peer_name,
                                       const std::string& platform, const std::string& sas_code, const std::string&) {
        m_engine->post([this, alive, req_id, peer_name, platform, sas_code]() {
            if (!*alive) return;
            m_active_pair_req_id = req_id;
            m_pair_title->set_text("Pair with " + peer_name + " (" + platform + ")?");
            m_pair_code->set_text(miqusync::ipc::format_sas_code(sas_code));
            m_pair_desc->set_text("Confirm this 6-digit code matches on both screens to enable encrypted mTLS sync.");
            m_pair_banner->set_visibility(Visibility::Visible);
            relayout_and_redraw();
        });
    };

    cbs.on_file_prompt = [this, alive](uint64_t req_id, const std::string& peer_alias,
                                       const std::string& filename, uint64_t size_bytes) {
        m_engine->post([this, alive, req_id, peer_alias, filename, size_bytes]() {
            if (!*alive) return;
            m_active_file_req_id = req_id;
            m_file_title->set_text("Incoming file from " + peer_alias);
            m_file_desc->set_text(filename + " (" + format_bytes(size_bytes) + ") · Unpaired Nearby device");
            m_file_banner->set_visibility(Visibility::Visible);
            relayout_and_redraw();
        });
    };

    cbs.on_consent_clear = [this, alive](const std::string& kind, uint64_t req_id) {
        m_engine->post([this, alive, kind, req_id]() {
            if (!*alive) return;
            if (kind == "pair" && m_active_pair_req_id == req_id) {
                m_active_pair_req_id = 0;
                m_pair_banner->set_visibility(Visibility::Gone);
            } else if (kind == "file" && m_active_file_req_id == req_id) {
                m_active_file_req_id = 0;
                m_file_banner->set_visibility(Visibility::Gone);
            }
            relayout_and_redraw();
        });
    };

    cbs.on_pair_done = [this, alive](bool ok, const std::string& peer_alias, const std::string& error) {
        m_engine->post([this, alive, ok, peer_alias, error]() {
            if (!*alive) return;
            m_is_pairing = false;
            if (!ok) {
                m_last_pair_error = error.empty() ? "Pairing failed" : error;
                set_status_notice("Pairing failed with " + peer_alias + ": " + m_last_pair_error, true);
            } else {
                m_last_pair_error.clear();
                set_status_notice("Paired with " + peer_alias + " — mTLS sync is now active.");
            }
            update_target_ui();
            relayout_and_redraw();
        });
    };

    cbs.on_connection_changed = [this, alive](bool connected) {
        m_engine->post([this, alive, connected]() {
            if (!*alive) return;
            if (!connected) {
                m_header_bar->set_subtitle("miqusyncd disconnected");
                set_status_notice("Lost connection to miqusyncd daemon.", true);
            }
        });
    };

    if (!m_ipc.connect_or_spawn(std::move(cbs))) {
        m_header_bar->set_subtitle("Could not start miqusyncd");
        set_status_notice("Failed to connect to or start miqusyncd.", true);
    }
}

void MiquSyncApp::append_activity_from_ipc(const miqusync::IpcActivity& a) {
    ActivityKind k = ActivityKind::System;
    if (a.kind == "sent") k = ActivityKind::Sent;
    else if (a.kind == "received") k = ActivityKind::Received;

    ActivityScope s = ActivityScope::None;
    if (a.scope == "trusted") s = ActivityScope::Trusted;
    else if (a.scope == "public") s = ActivityScope::Public;
    else if (a.scope == "private") s = ActivityScope::Private;
    else if (a.scope == "multi") s = ActivityScope::Multi;

    std::string title = (s == ActivityScope::Private || s == ActivityScope::Public)
                            ? extract_random_name(a.title) : a.title;
    std::string sub = a.device_sub.empty() && s == ActivityScope::Private
                          ? extract_device_name(a.title) : a.device_sub;
    append_activity(title, a.body, k, s, a.attach_name, a.attach_meta, sub);
}

void MiquSyncApp::refresh_peers_ui() {
    m_peers.clear();
    for (const auto& p : m_trusted_peers) {
        if (p.online) m_peers.push_back(p);
    }
    for (const auto& p : m_nearby_peers) m_peers.push_back(p);

    int trusted_online = 0;
    std::vector<std::shared_ptr<View>> trusted_items;
    int selected_trusted_idx = -1;
    for (size_t i = 0; i < m_trusted_peers.size(); ++i) {
        const auto& p = m_trusted_peers[i];
        if (p.online) ++trusted_online;
        auto item = std::make_shared<ListItemView>(
            p.alias,
            p.online ? ("Online · mTLS · " + p.ip) : "Offline",
            p.platform == "android" ? "phone" : "computer");
        item->set_trailing_text(p.online ? "mTLS" : "Off");
        trusted_items.push_back(item);
        if (p.session_id == m_selected_session_id) selected_trusted_idx = static_cast<int>(i);
    }
    m_trusted_title->set_text("MY DEVICES (" + std::to_string(trusted_online) + "/" + std::to_string(m_trusted_peers.size()) + ")");
    m_trusted_empty->set_visibility(m_trusted_peers.empty() ? Visibility::Visible : Visibility::Gone);
    m_trusted_list->set_visibility(m_trusted_peers.empty() ? Visibility::Gone : Visibility::Visible);
    m_trusted_list->set_items(std::move(trusted_items));
    m_trusted_list->set_selected_index(selected_trusted_idx);

    std::vector<std::shared_ptr<View>> nearby_items;
    int selected_nearby_idx = -1;
    for (size_t i = 0; i < m_nearby_peers.size(); ++i) {
        const auto& p = m_nearby_peers[i];
        auto item = std::make_shared<ListItemView>(
            p.alias, p.platform + " · " + p.ip, p.platform == "android" ? "phone" : "computer");
        item->set_trailing_text("Pair");
        nearby_items.push_back(item);
        if (p.session_id == m_selected_session_id) selected_nearby_idx = static_cast<int>(i);
    }
    m_nearby_title->set_text("NEARBY (" + std::to_string(m_nearby_peers.size()) + ")");
    m_nearby_empty->set_visibility(m_nearby_peers.empty() ? Visibility::Visible : Visibility::Gone);
    m_nearby_list->set_items(std::move(nearby_items));
    m_nearby_list->set_selected_index(selected_nearby_idx);

    std::string sub = std::to_string(trusted_online) + " paired · " + std::to_string(m_nearby_peers.size()) + " nearby";
    if (!m_discoverable) sub += " · Stealth";
    m_header_bar->set_subtitle(sub);

    if (selected_trusted_idx < 0 && selected_nearby_idx < 0) {
        if (!m_trusted_peers.empty() && m_trusted_peers[0].online) {
            m_selected_session_id = m_trusted_peers[0].session_id;
            m_target_public = false;
            m_trusted_list->set_selected_index(0);
        } else {
            m_selected_session_id.clear();
            m_target_public = true;
        }
    }
    update_target_ui();
    relayout_and_redraw();
}

void MiquSyncApp::select_all_nearby() {
    m_target_public = true;
    m_selected_session_id.clear();
    m_last_pair_error.clear();
    m_trusted_list->set_selected_index(-1);
    m_nearby_list->set_selected_index(-1);
    update_target_ui();
    relayout_and_redraw();
}

void MiquSyncApp::select_trusted_peer(int index) {
    if (index < 0 || static_cast<size_t>(index) >= m_trusted_peers.size()) return;
    m_selected_session_id = m_trusted_peers[static_cast<size_t>(index)].session_id;
    m_target_public = false;
    m_last_pair_error.clear();
    m_trusted_list->set_selected_index(index);
    m_nearby_list->set_selected_index(-1);
    update_target_ui();
    relayout_and_redraw();
}

void MiquSyncApp::select_nearby_peer(int index) {
    if (index < 0 || static_cast<size_t>(index) >= m_nearby_peers.size()) return;
    m_selected_session_id = m_nearby_peers[static_cast<size_t>(index)].session_id;
    m_target_public = false;
    m_last_pair_error.clear();
    m_nearby_list->set_selected_index(index);
    m_trusted_list->set_selected_index(-1);
    update_target_ui();
    relayout_and_redraw();
}

const miqusync::PeerInfo* MiquSyncApp::get_selected_peer() const {
    if (m_target_public || m_selected_session_id.empty()) return nullptr;
    for (const auto& p : m_trusted_peers) {
        if (p.session_id == m_selected_session_id) return &p;
    }
    for (const auto& p : m_nearby_peers) {
        if (p.session_id == m_selected_session_id) return &p;
    }
    return nullptr;
}

void MiquSyncApp::update_target_ui() {
    const auto& col = Config::get()->colors;
    const auto* sel = get_selected_peer();

    m_all_nearby_btn->set_primary(sel == nullptr);
    m_all_nearby_btn->set_outlined(sel != nullptr);

    if (!sel) {
        m_target_public = true;
        m_target_card->set_background_color(col.surface_variant);
        m_target_title->set_text("All Nearby (" + std::to_string(m_nearby_peers.size()) + ")");
        m_target_title->set_text_color(col.on_surface);
        m_target_subtitle->set_text("Wi-Fi broadcast to unpaired devices · Files ask first");
        m_target_subtitle->set_text_color(col.on_surface_variant);
        m_pair_action_btn->set_visibility(Visibility::Gone);
        m_launch_action_btn->set_visibility(Visibility::Gone);
        m_unpair_action_btn->set_visibility(Visibility::Gone);
        if (m_msg_input) m_msg_input->set_hint("Message All Nearby...");
        return;
    }

    if (sel->is_trusted) {
        m_target_card->set_background_color({0.06, 0.25, 0.24, 0.90});
        m_target_title->set_text(sel->alias + "  [Encrypted mTLS]");
        m_target_title->set_text_color({0.82, 0.98, 0.95, 1.0});
        m_target_subtitle->set_text(sel->online
            ? "Auto-clipboard, instant files & remote control active"
            : "Currently offline · Will reconnect automatically");
        m_target_subtitle->set_text_color({0.62, 0.90, 0.85, 1.0});
        m_pair_action_btn->set_visibility(Visibility::Gone);
        m_launch_action_btn->set_visibility(sel->online ? Visibility::Visible : Visibility::Gone);
        m_unpair_action_btn->set_visibility(Visibility::Visible);
        if (m_msg_input) m_msg_input->set_hint("Message " + sel->alias + "...");
    } else {
        m_target_card->set_background_color(col.primary_container);
        m_target_title->set_text(sel->alias + "  [Nearby]");
        m_target_title->set_text_color(col.on_primary_container);
        if (m_is_pairing) {
            m_target_subtitle->set_text("Waiting for 6-digit code confirmation...");
            m_pair_action_btn->set_text("Pairing...");
        } else if (!m_last_pair_error.empty()) {
            m_target_subtitle->set_text("Pair failed: " + m_last_pair_error);
            m_pair_action_btn->set_text("Retry Pair");
        } else {
            m_target_subtitle->set_text("Unpaired LAN peer · Pair once for auto-clip & seamless sync");
            m_pair_action_btn->set_text("Pair Device");
        }
        m_target_subtitle->set_text_color(col.on_primary_container);
        m_pair_action_btn->set_visibility(Visibility::Visible);
        m_launch_action_btn->set_visibility(Visibility::Gone);
        m_unpair_action_btn->set_visibility(Visibility::Gone);
        if (m_msg_input) m_msg_input->set_hint("Message " + sel->alias + "...");
    }
}

void MiquSyncApp::update_empty_state() {
    if (m_empty_card) {
        m_empty_card->set_visibility(m_has_chat_entries ? Visibility::Gone : Visibility::Visible);
    }
}

void MiquSyncApp::pair_selected_peer() {
    if (m_is_pairing) return;
    const auto* sel = get_selected_peer();
    if (!sel || sel->is_trusted) {
        if (!m_nearby_peers.empty()) sel = &m_nearby_peers[0];
        else { set_status_notice("No Nearby device found to pair."); return; }
    }
    m_is_pairing = true;
    m_last_pair_error.clear();
    update_target_ui();
    relayout_and_redraw();
    m_ipc.pair(sel->session_id);
}

void MiquSyncApp::unpair_selected_peer() {
    const auto* sel = get_selected_peer();
    if (!sel || !sel->is_trusted) return;
    m_ipc.unpair(sel->identity_fp);
}

const miqusync::PeerInfo* MiquSyncApp::find_peer_by_alias_prefix(const std::string& after_at) const {
    std::string low = to_lower_str(after_at);
    for (const auto& p : m_peers) {
        std::string p_low = to_lower_str(p.alias);
        if (low.rfind(p_low, 0) == 0 && (after_at.size() == p.alias.size() || after_at[p.alias.size()] == ' ')) {
            return &p;
        }
    }
    return nullptr;
}

void MiquSyncApp::ensure_remote_apps_loaded(const miqusync::PeerInfo& peer) {
    if (!peer.is_trusted) {
        set_status_notice("Pair with " + peer.alias + " first to browse apps.");
        return;
    }
    if (m_remote_apps_cache.count(peer.session_id) || m_fetching_session_id == peer.session_id) return;
    m_fetching_session_id = peer.session_id;
    m_ipc.fetch_apps(peer.session_id);
}

void MiquSyncApp::update_inline_picker() {
    std::string text = m_msg_input->get_text();
    m_picker_items.clear();
    std::vector<std::shared_ptr<View>> items;

    if (!text.empty() && text[0] == '/') {
        std::string low = to_lower_str(text);
        if (low.rfind("/launch ", 0) == 0 || low.rfind("/apps ", 0) == 0) {
            size_t sp = text.find(' ');
            std::string cmd_prefix = text.substr(0, sp + 1);
            std::string rest = text.substr(sp + 1);
            size_t first_nb = rest.find_first_not_of(" \t");
            std::string rest_trim = (first_nb == std::string::npos) ? "" : rest.substr(first_nb);

            if (!rest_trim.empty() && rest_trim[0] == '@') {
                std::string after_at = rest_trim.substr(1);
                const miqusync::PeerInfo* target_peer = find_peer_by_alias_prefix(after_at);
                if (target_peer) {
                    std::string app_q = after_at.size() > target_peer->alias.size()
                                            ? to_lower_str(after_at.substr(target_peer->alias.size() + 1)) : "";
                    size_t q_nb = app_q.find_first_not_of(" \t");
                    app_q = (q_nb == std::string::npos) ? "" : app_q.substr(q_nb);

                    ensure_remote_apps_loaded(*target_peer);
                    auto cache_it = m_remote_apps_cache.find(target_peer->session_id);
                    if (cache_it == m_remote_apps_cache.end()) {
                        PickerItem item;
                        item.kind = PickerKind::RemoteApp;
                        item.peer = *target_peer;
                        m_picker_items.push_back(item);
                        items.push_back(std::make_shared<ListItemView>(
                            "Loading apps on " + target_peer->alias + "...", "Fetching over mTLS", "system-run"));
                    } else {
                        for (const auto& app : cache_it->second) {
                            if (app_q.empty() || to_lower_str(app.name).find(app_q) != std::string::npos ||
                                to_lower_str(app.id).find(app_q) != std::string::npos) {
                                PickerItem item;
                                item.kind = PickerKind::RemoteApp;
                                item.peer = *target_peer;
                                item.remote_app = app;
                                m_picker_items.push_back(item);
                                auto lv = std::make_shared<ListItemView>(app.name, app.id, "application-x-executable");
                                lv->set_trailing_text("Launch");
                                items.push_back(lv);
                                if (items.size() >= 30) break;
                            }
                        }
                    }
                    m_mention_list->set_items(std::move(items));
                    m_mention_list->set_visibility(m_picker_items.empty() ? Visibility::Gone : Visibility::Visible);
                    relayout_and_redraw();
                    return;
                }
            }
            std::string pq = (!rest_trim.empty() && rest_trim[0] == '@')
                                 ? to_lower_str(rest_trim.substr(1)) : to_lower_str(rest_trim);
            for (const auto& p : m_trusted_peers) {
                if (!p.online) continue;
                if (pq.empty() || to_lower_str(p.alias).find(pq) != std::string::npos) {
                    PickerItem item;
                    item.kind = PickerKind::Mention;
                    item.is_public = false;
                    item.token = cmd_prefix + "@" + p.alias + " ";
                    item.peer = p;
                    m_picker_items.push_back(item);
                    auto lv = std::make_shared<ListItemView>(
                        p.alias, "mTLS · " + p.ip, p.platform == "android" ? "phone" : "computer");
                    lv->set_trailing_text("Select");
                    items.push_back(lv);
                }
            }
            m_mention_list->set_items(std::move(items));
            m_mention_list->set_visibility(m_picker_items.empty() ? Visibility::Gone : Visibility::Visible);
            relayout_and_redraw();
            return;
        }

        if (text.find(' ') == std::string::npos) {
            std::string q = to_lower_str(text.substr(1));
            auto add_cmd = [&](const std::string& cmd, const std::string& desc) {
                if (q.empty() || cmd.find(q) != std::string::npos || to_lower_str(desc).find(q) != std::string::npos) {
                    PickerItem item;
                    item.kind = PickerKind::Command;
                    item.token = cmd;
                    m_picker_items.push_back(item);
                    auto lv = std::make_shared<ListItemView>(cmd, desc, "utilities-terminal");
                    lv->set_trailing_text("Run");
                    items.push_back(lv);
                }
            };
            add_cmd("/pair", "Pair selected Nearby device (6-digit code)");
            add_cmd("/type", "Type text on a paired device (mTLS)");
            add_cmd("/launch", "Launch an app on a paired device (mTLS)");
            add_cmd("/apps", "Browse remote apps on a paired device");
            add_cmd("/autoclip", "Toggle auto-clipboard sync");
            add_cmd("/scan", "Scan Wi-Fi for devices");
            add_cmd("/file", "Attach a file to send");

            m_mention_list->set_items(std::move(items));
            m_mention_list->set_visibility(m_picker_items.empty() ? Visibility::Gone : Visibility::Visible);
            relayout_and_redraw();
            return;
        }

        if (low.rfind("/type ", 0) != 0) {
            m_mention_list->set_visibility(Visibility::Gone);
            relayout_and_redraw();
            return;
        }
    }

    size_t at_pos = text.rfind('@');
    if (at_pos == std::string::npos || (at_pos > 0 && text[at_pos - 1] != ' ')) {
        m_mention_list->set_visibility(Visibility::Gone);
        return;
    }
    std::string query = to_lower_str(text.substr(at_pos + 1));
    if (query.find(' ') != std::string::npos) {
        m_mention_list->set_visibility(Visibility::Gone);
        return;
    }

    if (query.empty() || std::string("all").find(query) != std::string::npos) {
        PickerItem opt;
        opt.kind = PickerKind::Mention;
        opt.is_public = true;
        opt.label = "All Nearby";
        opt.token = "@all ";
        m_picker_items.push_back(opt);
        auto item = std::make_shared<ListItemView>("All Nearby", "Unpaired devices on Wi-Fi", "network-workgroup");
        item->set_trailing_text("Nearby");
        items.push_back(item);
    }

    for (const auto& p : m_peers) {
        if (query.empty() || to_lower_str(p.alias).find(query) != std::string::npos) {
            PickerItem opt;
            opt.kind = PickerKind::Mention;
            opt.is_public = false;
            opt.label = p.alias;
            opt.token = "@" + p.alias + " ";
            opt.peer = p;
            m_picker_items.push_back(opt);
            auto item = std::make_shared<ListItemView>(
                p.alias, (p.is_trusted ? "My Device · mTLS · " : "Nearby · ") + p.ip,
                p.platform == "android" ? "phone" : "computer");
            item->set_trailing_text(p.is_trusted ? "mTLS" : "Nearby");
            items.push_back(item);
        }
    }

    m_mention_list->set_items(std::move(items));
    m_mention_list->set_visibility(m_picker_items.empty() ? Visibility::Gone : Visibility::Visible);
    relayout_and_redraw();
}

void MiquSyncApp::on_picker_item_clicked(size_t index) {
    if (index >= m_picker_items.size()) return;
    const auto opt = m_picker_items[index];

    if (opt.kind == PickerKind::Command) {
        if (opt.token == "/clip" || opt.token == "/scan" || opt.token == "/file" ||
            opt.token == "/autoclip" || opt.token == "/pair") {
            m_msg_input->set_text("");
            m_mention_list->set_visibility(Visibility::Gone);
            execute_slash_command(opt.token);
            return;
        }
        if (opt.token == "/type") {
            m_msg_input->set_text("/type ");
            m_mention_list->set_visibility(Visibility::Gone);
            relayout_and_redraw();
            return;
        }
        for (const auto& p : m_trusted_peers) {
            if (p.online) {
                m_msg_input->set_text(opt.token + " @" + p.alias + " ");
                ensure_remote_apps_loaded(p);
                update_inline_picker();
                return;
            }
        }
        m_msg_input->set_text(opt.token + " ");
        update_inline_picker();
        return;
    }

    if (opt.kind == PickerKind::RemoteApp) {
        if (opt.remote_app.id.empty()) return;
        launch_remote_app_from_chat(opt.peer, opt.remote_app);
        m_msg_input->set_text("");
        m_mention_list->set_visibility(Visibility::Gone);
        relayout_and_redraw();
        return;
    }

    std::string text = m_msg_input->get_text();
    if (text.rfind("/launch ", 0) == 0 || text.rfind("/apps ", 0) == 0) {
        m_msg_input->set_text(opt.token);
        ensure_remote_apps_loaded(opt.peer);
        update_inline_picker();
        return;
    }

    size_t at_pos = text.rfind('@');
    m_msg_input->set_text((at_pos != std::string::npos ? text.substr(0, at_pos) : "") + opt.token);
    m_target_public = opt.is_public;
    if (!opt.is_public) m_selected_session_id = opt.peer.session_id;
    update_target_ui();
    m_mention_list->set_visibility(Visibility::Gone);
    relayout_and_redraw();
}

void MiquSyncApp::launch_remote_app_from_chat(const miqusync::PeerInfo& peer, const miqusync::RemoteAppInfo& app) {
    m_ipc.launch_app(peer.session_id, app.id, app.name);
}

bool MiquSyncApp::execute_slash_command(const std::string& raw) {
    std::string trimmed = raw;
    size_t s = trimmed.find_first_not_of(" \t");
    if (s != std::string::npos) trimmed = trimmed.substr(s);
    std::string low = to_lower_str(trimmed);

    if (low == "/scan") { m_ipc.scan(); return true; }
    if (low == "/pair") { pair_selected_peer(); return true; }
    if (low == "/autoclip" || low.rfind("/autoclip ", 0) == 0) {
        bool next = (low.size() >= 2 && low.substr(low.size() - 2) == "on")
                        ? true : ((low.size() >= 3 && low.substr(low.size() - 3) == "off") ? false : !m_auto_clipboard);
        m_ipc.set_auto_clipboard(next);
        return true;
    }
    if (low == "/file") { pick_and_send_file(); return true; }
    if (low == "/type" || low.rfind("/type ", 0) == 0) {
        std::string rest = trimmed.size() > 5 ? trimmed.substr(5) : "";
        bool is_public = true;
        std::vector<miqusync::PeerInfo> targets;
        std::string clean_text;
        resolve_target_from_input(rest, is_public, targets, clean_text);
        if (clean_text.empty() || targets.empty()) {
            set_status_notice("Usage: /type @device <text>");
            return true;
        }
        for (const auto& peer : targets) {
            if (!peer.is_trusted) set_status_notice("Pair with " + peer.alias + " first.");
            else m_ipc.remote_type(peer.session_id, clean_text);
        }
        return true;
    }
    if (low.rfind("/launch ", 0) == 0 || low.rfind("/apps ", 0) == 0) {
        size_t sp = trimmed.find(' ');
        std::string rest = trimmed.substr(sp + 1);
        size_t nb = rest.find_first_not_of(" \t");
        if (nb == std::string::npos || rest[nb] != '@') { update_inline_picker(); return true; }
        std::string after_at = rest.substr(nb + 1);
        const miqusync::PeerInfo* peer = find_peer_by_alias_prefix(after_at);
        if (!peer) { set_status_notice("Unknown device.", true); return true; }
        std::string app_q = after_at.size() > peer->alias.size()
                                ? to_lower_str(after_at.substr(peer->alias.size() + 1)) : "";
        size_t q_nb = app_q.find_first_not_of(" \t");
        app_q = (q_nb == std::string::npos) ? "" : app_q.substr(q_nb);
        if (app_q.empty()) { update_inline_picker(); return true; }
        auto cache_it = m_remote_apps_cache.find(peer->session_id);
        if (cache_it != m_remote_apps_cache.end()) {
            for (const auto& a : cache_it->second) {
                if (to_lower_str(a.name).find(app_q) != std::string::npos ||
                    to_lower_str(a.id).find(app_q) != std::string::npos) {
                    launch_remote_app_from_chat(*peer, a);
                    return true;
                }
            }
            set_status_notice("No app matching '" + app_q + "'");
        } else {
            ensure_remote_apps_loaded(*peer);
        }
        return true;
    }
    return false;
}

static bool is_mention_boundary(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == ',' || c == '.' || c == '!' || c == '?' || c == ':';
}

bool MiquSyncApp::resolve_target_from_input(const std::string& input, bool& out_is_public,
                                            std::vector<miqusync::PeerInfo>& out_peers, std::string& out_clean_text) const {
    out_peers.clear();
    std::string trimmed = input;
    size_t start = trimmed.find_first_not_of(" \t");
    trimmed = (start != std::string::npos) ? trimmed.substr(start) : "";

    auto add_peer_unique = [&](const miqusync::PeerInfo& p) {
        for (const auto& ex : out_peers) {
            if (ex.session_id == p.session_id) return;
        }
        out_peers.push_back(p);
    };

    auto find_peer_by_word = [&](const std::string& word) -> const miqusync::PeerInfo* {
        if (word.empty()) return nullptr;
        std::string w_low = to_lower_str(word);
        for (const auto& p : m_peers) {
            if (to_lower_str(p.alias) == w_low) return &p;
        }
        const miqusync::PeerInfo* match = nullptr;
        for (const auto& p : m_peers) {
            std::string p_low = to_lower_str(p.alias);
            size_t dot_pos = p_low.find(" · ");
            std::string short_name = (dot_pos != std::string::npos) ? p_low.substr(0, dot_pos) : p_low;
            if (short_name == w_low) {
                if (match != nullptr) return nullptr;
                match = &p;
            }
        }
        return match;
    };

    bool mention_all = false;
    std::string out;
    size_t i = 0;
    size_t n = trimmed.size();
    while (i < n) {
        char c = trimmed[i];
        bool at_word_start = (i == 0 || trimmed[i - 1] == ' ' || trimmed[i - 1] == '\t');
        if (c == '@' && at_word_start && i + 1 < n) {
            std::string after_at = trimmed.substr(i + 1);
            std::string after_low = to_lower_str(after_at);
            if (after_low == "all" || (after_low.rfind("all", 0) == 0 && is_mention_boundary(after_at[3]))) {
                mention_all = true;
                i += 4;
                while (i < n && (trimmed[i] == ' ' || trimmed[i] == '\t')) i++;
                continue;
            }
            const miqusync::PeerInfo* full_match = find_peer_by_alias_prefix(after_at);
            if (full_match) {
                add_peer_unique(*full_match);
                i += 1 + full_match->alias.size();
                while (i < n && (trimmed[i] == ' ' || trimmed[i] == '\t')) i++;
                continue;
            }
            size_t sp = i + 1;
            while (sp < n && trimmed[sp] != ' ' && trimmed[sp] != '\t' && trimmed[sp] != '\n') sp++;
            std::string raw_word = trimmed.substr(i + 1, sp - (i + 1));
            while (!raw_word.empty() && is_mention_boundary(raw_word.back())) raw_word.pop_back();
            const miqusync::PeerInfo* word_match = find_peer_by_word(raw_word);
            if (word_match) {
                add_peer_unique(*word_match);
                i = sp;
                while (i < n && (trimmed[i] == ' ' || trimmed[i] == '\t')) i++;
                continue;
            }
        }
        out.push_back(c);
        i++;
    }

    std::string collapsed;
    bool prev_space = false;
    for (char ch : out) {
        bool sp = (ch == ' ' || ch == '\t');
        if (sp) {
            if (!prev_space && !collapsed.empty()) collapsed.push_back(' ');
            prev_space = true;
        } else {
            collapsed.push_back(ch);
            prev_space = false;
        }
    }
    if (!collapsed.empty() && collapsed.back() == ' ') collapsed.pop_back();
    out_clean_text = collapsed;

    if (mention_all) { out_is_public = true; out_peers.clear(); return true; }
    if (!out_peers.empty()) { out_is_public = false; return true; }
    if (m_target_public) { out_is_public = true; return true; }
    const auto* sel = get_selected_peer();
    if (sel) { out_is_public = false; out_peers.push_back(*sel); return true; }
    out_is_public = true;
    return true;
}

void MiquSyncApp::append_activity(const std::string& title, const std::string& subtitle,
                                  ActivityKind kind, ActivityScope scope,
                                  const std::string& attachment_name, const std::string& attachment_meta,
                                  const std::string& device_sub) {
    if (!m_has_chat_entries) {
        m_has_chat_entries = true;
        update_empty_state();
    }
    m_activity_list->add_item(std::make_shared<ChatBubbleView>(title, subtitle, kind, scope, attachment_name, attachment_meta, device_sub));
    m_activity_list->on_scroll(1e6);
    relayout_and_redraw();
}

void MiquSyncApp::send_chat_message() {
    std::string raw = m_msg_input->get_text();
    size_t first_nb = raw.find_first_not_of(" \t");
    std::string trimmed = (first_nb == std::string::npos) ? "" : raw.substr(first_nb);

    if (!trimmed.empty() && trimmed[0] == '/') {
        if (execute_slash_command(trimmed)) {
            std::string low = to_lower_str(trimmed);
            if (low.rfind("/launch ", 0) != 0 && low.rfind("/apps ", 0) != 0) {
                m_msg_input->set_text("");
                m_mention_list->set_visibility(Visibility::Gone);
                relayout_and_redraw();
            }
            return;
        }
    }

    bool has_text = !trimmed.empty();
    bool has_file = !m_pending_attachment_path.empty();
    if (!has_text && !has_file) return;

    bool is_public = true;
    std::vector<miqusync::PeerInfo> targets;
    std::string clean_text;
    resolve_target_from_input(raw, is_public, targets, clean_text);

    std::vector<std::string> target_ids;
    for (const auto& t : targets) target_ids.push_back(t.session_id);

    std::string file_to_send = m_pending_attachment_path;
    if (has_file) {
        m_pending_attachment_path.clear();
        m_attachment_row->set_visibility(Visibility::Gone);
        m_ipc.send_file(is_public, target_ids, file_to_send, clean_text);
    } else if (!clean_text.empty()) {
        m_ipc.send_chat(is_public, target_ids, clean_text);
    }

    m_msg_input->set_text("");
    m_mention_list->set_visibility(Visibility::Gone);
    relayout_and_redraw();
}

void MiquSyncApp::pick_and_send_file() {
    auto alive = m_alive;
    std::thread([this, alive]() {
        auto pick = PortalFileChooser::pick_open_file("Attach file in MiquSync");
        if (!pick.accepted || pick.path.empty()) return;
        std::string fname = fs::path(pick.path).filename().string();
        m_engine->post([this, alive, path = pick.path, fname]() {
            if (!*alive) return;
            m_pending_attachment_path = path;
            m_attachment_label->set_text("Attached: " + fname);
            m_attachment_row->set_visibility(Visibility::Visible);
            relayout_and_redraw();
        });
    }).detach();
}

void MiquSyncApp::sync_theme() {
    if (m_header_bar) m_header_bar->sync_theme();
    relayout_and_redraw();
}

} // namespace miqu
