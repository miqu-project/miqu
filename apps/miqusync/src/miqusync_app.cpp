#include "miqusync_app.hpp"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <filesystem>
#include <fstream>
#include <future>
#include <pango/pangocairo.h>
#include <sys/wait.h>
#include <thread>
#include <unistd.h>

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
    if (idx == 0) {
        snprintf(buf, sizeof(buf), "%llu B", static_cast<unsigned long long>(bytes));
    } else {
        snprintf(buf, sizeof(buf), "%.1f %s", val, units[idx]);
    }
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

static std::string extract_random_name(const std::string& alias) {
    size_t pos = alias.find(" · ");
    return (pos != std::string::npos) ? alias.substr(pos + 3) : alias;
}

static std::string extract_device_name(const std::string& alias) {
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
            double pw = std::min<double>(max_w + 20.0, tw + 22.0);
            double ph = std::min<double>(bounds.height - 6.0, th + 10.0);
            double px = bounds.x + (bounds.width - pw) * 0.5;
            double py = bounds.y + (bounds.height - ph) * 0.5;

            draw_bubble_path(cr, px, py, pw, ph, 11.0, 11.0, 11.0, 11.0);
            cairo_set_source_rgba(cr, col.surface_variant.r, col.surface_variant.g, col.surface_variant.b, 0.55);
            cairo_fill(cr);

            cairo_set_source_rgba(cr, col.on_surface_variant.r, col.on_surface_variant.g, col.on_surface_variant.b, col.on_surface_variant.a);
            cairo_move_to(cr, px + (pw - tw) * 0.5, py + (ph - th) * 0.5);
            pango_cairo_show_layout(cr, lay);
            g_object_unref(lay);
            return;
        }

        std::string badge;
        if (m_scope == ActivityScope::Public) badge = "🌐 ";
        else if (m_scope == ActivityScope::Private) badge = "🔒 ";
        else if (m_scope == ActivityScope::Multi) badge = "👥 ";
        std::string full_title = badge + m_title;

        bool has_attach = !m_attach_name.empty();
        bool has_body = !m_body.empty();
        bool has_dev = !m_device_sub.empty();

        int max_w = std::max(140, static_cast<int>(bounds.width * 0.72));
        PangoLayout* title_lay = make_layout(full_title, 10, true, max_w - 24);
        PangoLayout* dev_lay = has_dev ? make_layout(m_device_sub, 8, false, max_w - 24) : nullptr;
        PangoLayout* body_lay = has_body ? make_layout(m_body, 11, false, max_w - 24) : nullptr;
        PangoLayout* att_lay = has_attach ? make_layout("📄 " + m_attach_name + (m_attach_meta.empty() ? "" : " · " + m_attach_meta), 10, true, max_w - 40) : nullptr;

        int t_w = 0, t_h = 0, d_w = 0, d_h = 0, b_w = 0, b_h = 0, a_w = 0, a_h = 0;
        pango_layout_get_pixel_size(title_lay, &t_w, &t_h);
        if (dev_lay) pango_layout_get_pixel_size(dev_lay, &d_w, &d_h);
        if (body_lay) pango_layout_get_pixel_size(body_lay, &b_w, &b_h);
        if (att_lay) pango_layout_get_pixel_size(att_lay, &a_w, &a_h);

        double attach_card_h = has_attach ? (a_h + 10.0) : 0.0;
        double content_w = std::max({t_w, d_w, b_w, has_attach ? (a_w + 16) : 0});
        double bw = std::min<double>(max_w, content_w + 26.0);
        double bh = std::min<double>(bounds.height - 4.0, t_h + d_h + attach_card_h + b_h + (has_attach && has_body ? 22.0 : 16.0));
        double bx = (m_kind == ActivityKind::Sent)
                        ? (bounds.x + bounds.width - bw - 8.0)
                        : (bounds.x + 8.0);
        double by = bounds.y + (bounds.height - bh) * 0.5;

        if (m_kind == ActivityKind::Sent) {
            if (m_scope == ActivityScope::Private) {
                draw_bubble_path(cr, bx, by, bw, bh, 18.0, 8.0, 4.0, 18.0);
                cairo_set_source_rgba(cr, 0.075, 0.306, 0.290, 0.92);
                cairo_fill_preserve(cr);
                cairo_set_source_rgba(cr, 0.176, 0.831, 0.749, 0.85);
                cairo_set_line_width(cr, 1.0);
                cairo_stroke(cr);
            } else if (m_scope == ActivityScope::Multi) {
                draw_bubble_path(cr, bx, by, bw, bh, 22.0, 22.0, 6.0, 14.0);
                cairo_set_source_rgba(cr, 0.271, 0.102, 0.012, 0.90);
                cairo_fill_preserve(cr);
                cairo_set_source_rgba(cr, 0.984, 0.749, 0.141, 0.85);
                cairo_set_line_width(cr, 1.0);
                cairo_stroke(cr);
            } else {
                draw_bubble_path(cr, bx, by, bw, bh, 16.0, 16.0, 4.0, 16.0);
                cairo_set_source_rgba(cr, col.primary_container.r, col.primary_container.g, col.primary_container.b, col.primary_container.a);
                cairo_fill(cr);
            }
        } else {
            if (m_scope == ActivityScope::Private) {
                draw_bubble_path(cr, bx, by, bw, bh, 8.0, 18.0, 18.0, 4.0);
                cairo_set_source_rgba(cr, col.surface_variant.r, col.surface_variant.g, col.surface_variant.b, col.surface_variant.a);
                cairo_fill_preserve(cr);
                cairo_set_source_rgba(cr, 0.176, 0.831, 0.749, 0.85);
                cairo_set_line_width(cr, 1.0);
                cairo_stroke(cr);
            } else {
                draw_bubble_path(cr, bx, by, bw, bh, 16.0, 16.0, 16.0, 4.0);
                cairo_set_source_rgba(cr, col.surface_variant.r, col.surface_variant.g, col.surface_variant.b, col.surface_variant.a);
                cairo_fill_preserve(cr);
                cairo_set_source_rgba(cr, col.outline_variant.r, col.outline_variant.g, col.outline_variant.b, 0.5);
                cairo_set_line_width(cr, 1.0);
                cairo_stroke(cr);
            }
        }

        Color t_col = (m_kind == ActivityKind::Sent) ? col.on_primary_container : col.primary;
        Color b_col = (m_kind == ActivityKind::Sent) ? col.on_primary_container : col.on_surface;
        if (m_kind == ActivityKind::Sent && m_scope == ActivityScope::Private) {
            t_col = {0.80, 0.98, 0.94, 1.0};
            b_col = {0.80, 0.98, 0.94, 1.0};
        } else if (m_kind == ActivityKind::Sent && m_scope == ActivityScope::Multi) {
            t_col = {0.996, 0.953, 0.780, 1.0};
            b_col = {0.996, 0.953, 0.780, 1.0};
        } else if (m_kind == ActivityKind::Received && m_scope == ActivityScope::Private) {
            t_col = {0.176, 0.831, 0.749, 1.0};
        }

        double cur_y = by + 6.0;
        cairo_set_source_rgba(cr, t_col.r, t_col.g, t_col.b, t_col.a);
        cairo_move_to(cr, bx + 12.0, cur_y);
        pango_cairo_show_layout(cr, title_lay);
        cur_y += t_h + (dev_lay ? 1.0 : 4.0);

        if (dev_lay) {
            cairo_set_source_rgba(cr, b_col.r, b_col.g, b_col.b, 0.65);
            cairo_move_to(cr, bx + 12.0, cur_y);
            pango_cairo_show_layout(cr, dev_lay);
            cur_y += d_h + 4.0;
        }

        if (att_lay) {
            draw_bubble_path(cr, bx + 10.0, cur_y, bw - 20.0, attach_card_h, 9.0, 9.0, 9.0, 9.0);
            cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.10);
            cairo_fill_preserve(cr);
            cairo_set_source_rgba(cr, 1.0, 1.0, 1.0, 0.22);
            cairo_set_line_width(cr, 0.8);
            cairo_stroke(cr);

            cairo_set_source_rgba(cr, b_col.r, b_col.g, b_col.b, b_col.a);
            cairo_move_to(cr, bx + 18.0, cur_y + 5.0);
            pango_cairo_show_layout(cr, att_lay);
            cur_y += attach_card_h + 4.0;
        }

        if (body_lay) {
            cairo_set_source_rgba(cr, b_col.r, b_col.g, b_col.b, b_col.a);
            cairo_move_to(cr, bx + 12.0, cur_y);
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
    if (m_clip_timer_id != 0 && m_engine) {
        m_engine->cancel_timer(m_clip_timer_id);
    }
    m_sync.stop();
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
        if (key == "window_width") { try { m_app_config.window_width = std::stoi(val); } catch (...) {} }
        else if (key == "window_height") { try { m_app_config.window_height = std::stoi(val); } catch (...) {} }
        else if (key == "udp_port") { try { m_app_config.udp_port = std::stoi(val); } catch (...) {} }
        else if (key == "tcp_port") { try { m_app_config.tcp_port = std::stoi(val); } catch (...) {} }
        else if (key == "auto_accept_files") { m_app_config.auto_accept_files = (val == "true" || val == "1"); }
        else if (key == "sync_clipboard") { m_app_config.sync_clipboard = (val == "true" || val == "1"); }
        else if (key == "download_dir" && !val.empty()) { m_app_config.download_dir = val; }
    }
    m_auto_clipboard = m_app_config.sync_clipboard;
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
        ->build();

    if (!m_window) {
        return false;
    }

    m_engine->register_window(m_window);
    sync_theme();

    start_network();

    auto alive = m_alive;
    m_clip_timer_id = m_engine->add_repeating_timer(600, [this, alive]() {
        if (!*alive) return;
        poll_clipboard();
    });

    return true;
}

void MiquSyncApp::setup_ui() {
    m_root_layout = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_root_layout->set_padding(0);

    // Header bar
    m_header_bar = std::make_shared<AppHeaderBar>("folder-remote", "MiquSync", "Quit");
    m_header_bar->set_subtitle("Starting network...");
    m_header_bar->set_on_close([this]() {
        if (m_window) m_window->request_close();
    });

    auto refresh_peers_btn = std::make_shared<Button>("Scan Wi-Fi");
    refresh_peers_btn->set_outlined(true);
    refresh_peers_btn->set_on_click_listener([this]() {
        m_sync.trigger_announce();
        append_activity("Network", "Broadcasted Wi-Fi discovery announce");
    });
    LayoutParams rbp;
    rbp.height = 30;
    rbp.gravity = Gravity::CenterVertical;
    m_header_bar->add_right_view(refresh_peers_btn, rbp);

    LayoutParams hp;
    hp.width = static_cast<int>(LayoutDimension::MatchParent);
    hp.height = static_cast<int>(LayoutDimension::WrapContent);
    m_root_layout->add_view(m_header_bar, hp);

    m_top_divider = std::make_shared<DividerView>();
    LayoutParams dp;
    dp.width = static_cast<int>(LayoutDimension::MatchParent);
    dp.height = 1;
    m_root_layout->add_view(m_top_divider, dp);

    // Body row: Left Sidebar + Right Workspace
    m_body_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    LayoutParams bp;
    bp.width = static_cast<int>(LayoutDimension::MatchParent);
    bp.height = 0;
    bp.weight = 1.0f;
    m_root_layout->add_view(m_body_row, bp);

    // Sidebar
    m_sidebar = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_sidebar->set_padding(12);
    m_sidebar->set_divider_spacing(8);
    LayoutParams sp;
    sp.width = 230;
    sp.height = static_cast<int>(LayoutDimension::MatchParent);
    m_body_row->add_view(m_sidebar, sp);

    m_peers_title = std::make_shared<TextView>("Wi-Fi Group (0)");
    m_peers_title->set_bold(true);
    m_peers_title->set_text_size(13);
    LayoutParams ptp;
    ptp.width = static_cast<int>(LayoutDimension::MatchParent);
    ptp.height = static_cast<int>(LayoutDimension::WrapContent);
    m_sidebar->add_view(m_peers_title, ptp);

    m_peers_list = std::make_shared<ListView>();
    m_peers_list->set_item_height(54);
    m_peers_list->set_spacing(4);
    m_peers_list->set_selectable(true);
    m_peers_list->set_on_item_click_listener([this](size_t index, std::shared_ptr<View>) {
        select_peer(static_cast<int>(index));
    });
    LayoutParams plp;
    plp.width = static_cast<int>(LayoutDimension::MatchParent);
    plp.height = 0;
    plp.weight = 1.0f;
    m_sidebar->add_view(m_peers_list, plp);

    m_pane_divider = std::make_shared<DividerView>();
    m_pane_divider->set_orientation(Orientation::Vertical);
    LayoutParams pdp;
    pdp.width = 1;
    pdp.height = static_cast<int>(LayoutDimension::MatchParent);
    m_body_row->add_view(m_pane_divider, pdp);

    // Right Main Pane (Unified Chat)
    m_main_pane = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_main_pane->set_padding(12);
    m_main_pane->set_divider_spacing(8);
    LayoutParams mp;
    mp.width = 0;
    mp.height = static_cast<int>(LayoutDimension::MatchParent);
    mp.weight = 1.0f;
    m_body_row->add_view(m_main_pane, mp);

    LayoutParams wrap_w;
    wrap_w.width = static_cast<int>(LayoutDimension::MatchParent);
    wrap_w.height = static_cast<int>(LayoutDimension::WrapContent);

    // --- Unified Transfer & Chat ---
    m_transfer_page = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_transfer_page->set_divider_spacing(8);
    LayoutParams fill_p;
    fill_p.width = static_cast<int>(LayoutDimension::MatchParent);
    fill_p.height = 0;
    fill_p.weight = 1.0f;
    m_main_pane->add_view(m_transfer_page, fill_p);

    m_action_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_action_row->set_divider_spacing(8);
    m_action_row->set_gravity(Gravity::CenterVertical);

    LayoutParams btn_p;
    btn_p.height = 34;

    m_target_btn = std::make_shared<Button>("To: @all (Public)");
    m_target_btn->set_outlined(true);
    m_target_btn->set_on_click_listener([this]() {
        m_target_public = true;
        update_target_label();
    });
    m_action_row->add_view(m_target_btn, btn_p);

    m_send_clip_btn = std::make_shared<Button>("Sync Clipboard Now");
    m_send_clip_btn->set_outlined(true);
    m_send_clip_btn->set_on_click_listener([this]() {
        sync_clipboard_now();
    });
    m_action_row->add_view(m_send_clip_btn, btn_p);

    auto spacer = std::make_shared<LinearLayout>();
    LayoutParams sp_p;
    sp_p.width = 0;
    sp_p.height = 1;
    sp_p.weight = 1.0f;
    m_action_row->add_view(spacer, sp_p);

    m_auto_clip_label = std::make_shared<TextView>("Auto Clipboard");
    m_auto_clip_label->set_text_size(12);
    LayoutParams acl_p;
    acl_p.width = static_cast<int>(LayoutDimension::WrapContent);
    acl_p.height = static_cast<int>(LayoutDimension::WrapContent);
    m_action_row->add_view(m_auto_clip_label, acl_p);

    m_auto_clip_switch = std::make_shared<Switch>();
    m_auto_clip_switch->set_checked(m_auto_clipboard);
    m_auto_clip_switch->set_on_checked_changed_listener([this](bool checked) {
        m_auto_clipboard = checked;
        append_activity("Clipboard", checked ? "Auto clipboard sync enabled" : "Auto clipboard sync paused");
    });
    LayoutParams sw_p;
    sw_p.width = static_cast<int>(LayoutDimension::WrapContent);
    sw_p.height = static_cast<int>(LayoutDimension::WrapContent);
    m_action_row->add_view(m_auto_clip_switch, sw_p);

    m_transfer_page->add_view(m_action_row, wrap_w);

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

    m_activity_list = std::make_shared<ListView>();
    m_activity_list->set_item_height(88);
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
    mlp.height = 180;
    m_transfer_page->add_view(m_mention_list, mlp);

    const auto& col = Config::get()->colors;
    m_remote_type_banner = std::make_shared<LinearLayout>(Orientation::Vertical);
    m_remote_type_banner->set_divider_spacing(6);
    m_remote_type_banner->set_padding(12, 10, 12, 10);
    m_remote_type_banner->set_corner_radius(12);
    m_remote_type_banner->set_background_color(col.surface_variant);
    m_remote_type_banner->set_visibility(Visibility::Gone);

    m_remote_type_title = std::make_shared<TextView>("Remote Typing Request");
    m_remote_type_title->set_text_size(13);
    m_remote_type_title->set_bold(true);
    m_remote_type_title->set_text_color(col.primary);
    m_remote_type_banner->add_view(m_remote_type_title, wrap_w);

    m_remote_type_desc = std::make_shared<TextView>("");
    m_remote_type_desc->set_text_size(12);
    m_remote_type_desc->set_text_color(col.on_surface);
    m_remote_type_banner->add_view(m_remote_type_desc, wrap_w);

    auto rt_btn_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    rt_btn_row->set_divider_spacing(8);
    rt_btn_row->set_gravity(Gravity::CenterVertical);
    m_remote_type_allow_btn = std::make_shared<Button>("Allow (This Session)");
    m_remote_type_deny_btn = std::make_shared<Button>("Deny");
    m_remote_type_deny_btn->set_outlined(true);
    LayoutParams rtbp;
    rtbp.height = 30;
    rt_btn_row->add_view(m_remote_type_allow_btn, rtbp);
    rt_btn_row->add_view(m_remote_type_deny_btn, rtbp);
    m_remote_type_banner->add_view(rt_btn_row, wrap_w);
    m_transfer_page->add_view(m_remote_type_banner, wrap_w);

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
    });
    LayoutParams acbp;
    acbp.height = 28;
    m_attachment_row->add_view(m_attachment_clear_btn, acbp);
    m_transfer_page->add_view(m_attachment_row, wrap_w);

    m_quick_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_quick_row->set_divider_spacing(6);
    m_quick_row->set_gravity(Gravity::CenterVertical);
    LayoutParams qbp;
    qbp.height = 30;

    m_quick_launch_btn = std::make_shared<Button>("Launch App");
    m_quick_launch_btn->set_outlined(true);
    m_quick_launch_btn->set_on_click_listener([this]() {
        if (m_peers.empty()) {
            append_activity("Notice", "No devices on Wi-Fi yet — click Scan Wi-Fi");
            return;
        }
        if (m_peers.size() == 1) {
            m_msg_input->set_text("/launch @" + m_peers[0].alias + " ");
            ensure_remote_apps_loaded(m_peers[0]);
        } else {
            m_msg_input->set_text("/launch ");
        }
        update_inline_picker();
    });
    m_quick_row->add_view(m_quick_launch_btn, qbp);

    m_quick_file_btn = std::make_shared<Button>("Send File");
    m_quick_file_btn->set_outlined(true);
    m_quick_file_btn->set_on_click_listener([this]() {
        pick_and_send_file();
    });
    m_quick_row->add_view(m_quick_file_btn, qbp);

    m_quick_clip_btn = std::make_shared<Button>("Sync Clip");
    m_quick_clip_btn->set_outlined(true);
    m_quick_clip_btn->set_on_click_listener([this]() {
        sync_clipboard_now();
    });
    m_quick_row->add_view(m_quick_clip_btn, qbp);

    m_quick_help_btn = std::make_shared<Button>("Commands (/)");
    m_quick_help_btn->set_outlined(true);
    m_quick_help_btn->set_on_click_listener([this]() {
        m_msg_input->set_text("/");
        update_inline_picker();
    });
    m_quick_row->add_view(m_quick_help_btn, qbp);

    m_transfer_page->add_view(m_quick_row, wrap_w);

    m_compose_row = std::make_shared<LinearLayout>(Orientation::Horizontal);
    m_compose_row->set_divider_spacing(6);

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
    });
    LayoutParams cbp;
    cbp.width = 36;
    cbp.height = 36;
    m_compose_row->add_view(m_commands_btn, cbp);

    m_attach_btn = std::make_shared<Button>("Attach");
    m_attach_btn->set_outlined(true);
    m_attach_btn->set_on_click_listener([this]() {
        pick_and_send_file();
    });
    LayoutParams abp;
    abp.width = 72;
    abp.height = 36;
    m_compose_row->add_view(m_attach_btn, abp);

    m_msg_input = std::make_shared<EditText>();
    m_msg_input->set_hint("Message @all, @device, or /command...");
    m_msg_input->set_on_text_changed_listener([this](std::shared_ptr<EditText>, const std::string&) {
        update_inline_picker();
    });
    m_msg_input->set_on_submit_listener([this](const std::string&) {
        send_chat_message();
    });
    LayoutParams mip;
    mip.width = 0;
    mip.height = 36;
    mip.weight = 1.0f;
    m_compose_row->add_view(m_msg_input, mip);

    m_msg_send_btn = std::make_shared<Button>("Send");
    m_msg_send_btn->set_primary(true);
    m_msg_send_btn->set_on_click_listener([this]() {
        send_chat_message();
    });
    LayoutParams sbp;
    sbp.width = 80;
    sbp.height = 36;
    m_compose_row->add_view(m_msg_send_btn, sbp);

    m_transfer_page->add_view(m_compose_row, wrap_w);
}

void MiquSyncApp::start_network() {
    auto alive = m_alive;
    miqusync::ProtocolCallbacks cbs;

    cbs.on_peers_changed = [this, alive]() {
        m_engine->post([this, alive]() {
            if (*alive) refresh_peers_ui();
        });
    };

    cbs.on_chat_received = [this, alive](const std::string& peer_alias, const std::string& scope, const std::string& text) {
        m_engine->post([this, alive, peer_alias, scope, text]() {
            if (*alive) {
                ActivityScope s = (scope == "private") ? ActivityScope::Private : ActivityScope::Public;
                append_activity(extract_random_name(peer_alias), text, ActivityKind::Received, s, "", "",
                                extract_device_name(peer_alias));
            }
        });
    };

    cbs.on_clipboard_received = [this, alive](const std::string& peer_alias, const std::string&, const std::string& hash, const std::string& text) {
        m_engine->post([this, alive, peer_alias, hash, text]() {
            if (!*alive || !m_auto_clipboard) return;
            if (hash == m_last_clip_hash) return;
            m_last_clip_hash = hash;
            m_engine->set_clipboard(text);
            std::string preview = text.size() > 80 ? (text.substr(0, 80) + "...") : text;
            append_activity(extract_random_name(peer_alias), preview, ActivityKind::Received, ActivityScope::Public,
                            "Clipboard Sync", "Auto-copied", extract_device_name(peer_alias));
        });
    };

    cbs.on_file_progress = [this, alive](const std::string& filename, const std::string& peer_alias, const std::string& scope,
                                           uint64_t done, uint64_t total, bool is_upload, bool finished, bool ok) {
        m_engine->post([this, alive, filename, peer_alias, scope, done, total, is_upload, finished, ok]() {
            if (!*alive) return;
            float frac = total > 0 ? static_cast<float>(done) / static_cast<float>(total) : (finished ? 1.0f : 0.0f);
            m_progress_bar->set_progress(frac);
            std::string dir = is_upload ? "Sending " : "Receiving ";
            if (finished) {
                m_progress_bar->set_visibility(Visibility::Gone);
                m_transfer_status->set_visibility(Visibility::Gone);
                if (!ok) {
                    append_activity("System", "Transfer failed: " + filename + " (" + peer_alias + ")", ActivityKind::System);
                } else if (!is_upload) {
                    ActivityScope s = (scope == "private") ? ActivityScope::Private : ActivityScope::Public;
                    append_activity(extract_random_name(peer_alias), "", ActivityKind::Received, s,
                                    filename, format_bytes(total), extract_device_name(peer_alias));
                }
            } else {
                m_progress_bar->set_visibility(Visibility::Visible);
                m_transfer_status->set_visibility(Visibility::Visible);
                m_transfer_status->set_text(dir + filename + " — " + format_bytes(done) + " / " + format_bytes(total));
            }
        });
    };

    cbs.on_confirm_remote_type = [this, alive](const std::string& /*session_id*/, const std::string& peer_alias, const std::string& preview) -> bool {
        if (!*alive) return false;
        auto decision = std::make_shared<std::promise<bool>>();
        auto fut = decision->get_future();
        auto resolved = std::make_shared<std::atomic<bool>>(false);

        m_engine->post([this, alive, peer_alias, preview, decision, resolved]() {
            if (!*alive) {
                if (!resolved->exchange(true)) decision->set_value(false);
                return;
            }
            m_remote_type_desc->set_text(
                peer_alias + " wants to type into any focused text box on this device.\n"
                "Preview: \"" + preview + "\"\n"
                "Allow for this session?");
            m_remote_type_allow_btn->set_on_click_listener([this, decision, resolved]() {
                if (!resolved->exchange(true)) {
                    m_remote_type_banner->set_visibility(Visibility::Gone);
                    decision->set_value(true);
                }
            });
            m_remote_type_deny_btn->set_on_click_listener([this, decision, resolved]() {
                if (!resolved->exchange(true)) {
                    m_remote_type_banner->set_visibility(Visibility::Gone);
                    decision->set_value(false);
                }
            });
            m_remote_type_banner->set_visibility(Visibility::Visible);
        });

        // Best-effort desktop notification in case MiquSync is behind another window
        std::thread([peer_alias]() {
            pid_t pid = ::fork();
            if (pid == 0) {
                std::string body = peer_alias + " wants to type into your focused text box. Open MiquSync to Allow or Deny.";
                ::execlp("notify-send", "notify-send", "-a", "MiquSync", "-u", "normal",
                         "MiquSync: Remote Typing Request", body.c_str(), nullptr);
                _exit(127);
            } else if (pid > 0) {
                int st = 0;
                ::waitpid(pid, &st, 0);
            }
        }).detach();

        if (fut.wait_for(std::chrono::seconds(25)) == std::future_status::ready) {
            return fut.get();
        }
        m_engine->post([this, alive, decision, resolved]() {
            if (*alive && !resolved->exchange(true)) {
                m_remote_type_banner->set_visibility(Visibility::Gone);
                decision->set_value(false);
            }
        });
        return false;
    };

    cbs.on_log = [this, alive](const std::string& msg) {
        m_engine->post([this, alive, msg]() {
            if (*alive) append_activity("System", msg);
        });
    };

    m_sync.set_auto_accept_files(m_app_config.auto_accept_files);
    if (m_sync.start(m_app_config.udp_port, m_app_config.tcp_port, m_app_config.download_dir, std::move(cbs))) {
        m_header_bar->set_subtitle("Session: " + m_sync.alias() + " (TCP :" + std::to_string(m_sync.tcp_port()) + ")");
        append_activity("Ready", "Listening as \"" + m_sync.alias() + "\" on UDP :" + std::to_string(m_sync.udp_port()) +
                                     " / TCP :" + std::to_string(m_sync.tcp_port()));
        append_activity("Tip", "Use the quick actions below, type @ to target a device, or type / for commands.");
    } else {
        m_header_bar->set_subtitle("Network bind failed");
        append_activity("Error", "Could not start UDP/TCP listener");
    }
}

void MiquSyncApp::refresh_peers_ui() {
    m_peers = m_sync.get_peers();
    m_peers_title->set_text("Wi-Fi Group (" + std::to_string(m_peers.size()) + ")");

    std::vector<std::shared_ptr<View>> items;
    int selected_idx = -1;
    for (size_t i = 0; i < m_peers.size(); ++i) {
        const auto& p = m_peers[i];
        auto item = std::make_shared<ListItemView>(
            "@" + p.alias,
            p.platform + " · " + p.ip,
            p.platform == "android" ? "phone" : "computer");
        items.push_back(item);
        if (p.session_id == m_selected_session_id) {
            selected_idx = static_cast<int>(i);
        }
    }
    m_peers_list->set_items(std::move(items));

    if (selected_idx >= 0) {
        m_peers_list->set_selected_index(selected_idx);
    } else if (!m_peers.empty()) {
        m_selected_session_id = m_peers[0].session_id;
        m_peers_list->set_selected_index(0);
    } else {
        m_selected_session_id.clear();
        m_target_public = true;
    }
    update_target_label();
}

void MiquSyncApp::select_peer(int index) {
    if (index < 0 || static_cast<size_t>(index) >= m_peers.size()) return;
    const auto& p = m_peers[static_cast<size_t>(index)];
    m_selected_session_id = p.session_id;
    m_target_public = false;
    update_target_label();
    m_peers_list->set_selected_index(index);
}

void MiquSyncApp::update_target_label() {
    if (!m_target_btn) return;
    if (m_target_public) {
        m_target_btn->set_text("To: @all (Public)");
        if (m_msg_input) m_msg_input->set_hint("Message @all, @device, or /command...");
        return;
    }
    for (const auto& p : m_peers) {
        if (p.session_id == m_selected_session_id) {
            m_target_btn->set_text("To: @" + p.alias + " (Private)");
            if (m_msg_input) m_msg_input->set_hint("Private to @" + p.alias + " (or /command)...");
            return;
        }
    }
    m_target_public = true;
    m_target_btn->set_text("To: @all (Public)");
    if (m_msg_input) m_msg_input->set_hint("Message @all, @device, or /command...");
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
    if (m_remote_apps_cache.count(peer.session_id)) return;
    if (m_fetching_session_id == peer.session_id) return;
    m_fetching_session_id = peer.session_id;
    auto alive = m_alive;
    std::thread([this, alive, peer]() {
        std::vector<miqusync::RemoteAppInfo> apps;
        std::string err;
        bool ok = m_sync.fetch_remote_apps(peer, apps, err);
        std::sort(apps.begin(), apps.end(), [](const auto& a, const auto& b) {
            return to_lower_str(a.name) < to_lower_str(b.name);
        });
        m_engine->post([this, alive, peer, apps = std::move(apps), ok, err]() mutable {
            if (!*alive) return;
            if (m_fetching_session_id == peer.session_id) m_fetching_session_id.clear();
            if (!ok) {
                append_activity("System", "Could not load apps from @" + peer.alias + ": " + err);
                return;
            }
            m_remote_apps_cache[peer.session_id] = std::move(apps);
            update_inline_picker();
        });
    }).detach();
}

void MiquSyncApp::update_inline_picker() {
    std::string text = m_msg_input->get_text();
    m_picker_items.clear();
    std::vector<std::shared_ptr<View>> items;

    // 1. Slash command mode
    if (!text.empty() && text[0] == '/') {
        std::string low = to_lower_str(text);
        bool is_launch = low.rfind("/launch ", 0) == 0 || low.rfind("/apps ", 0) == 0;
        if (is_launch) {
            size_t sp = text.find(' ');
            std::string cmd_prefix = text.substr(0, sp + 1);
            std::string rest = text.substr(sp + 1);
            size_t first_nb = rest.find_first_not_of(" \t");
            std::string rest_trim = (first_nb == std::string::npos) ? "" : rest.substr(first_nb);

            if (!rest_trim.empty() && rest_trim[0] == '@') {
                std::string after_at = rest_trim.substr(1);
                const miqusync::PeerInfo* target_peer = find_peer_by_alias_prefix(after_at);
                if (target_peer != nullptr) {
                    std::string app_q = after_at.size() > target_peer->alias.size()
                                            ? to_lower_str(after_at.substr(target_peer->alias.size() + 1))
                                            : "";
                    size_t q_nb = app_q.find_first_not_of(" \t");
                    app_q = (q_nb == std::string::npos) ? "" : app_q.substr(q_nb);

                    ensure_remote_apps_loaded(*target_peer);
                    auto cache_it = m_remote_apps_cache.find(target_peer->session_id);
                    if (cache_it == m_remote_apps_cache.end()) {
                        PickerItem item;
                        item.kind = PickerKind::RemoteApp;
                        item.peer = *target_peer;
                        m_picker_items.push_back(item);
                        auto lv = std::make_shared<ListItemView>(
                            "Loading apps on @" + target_peer->alias + "...",
                            "Fetching over Wi-Fi", "system-run");
                        items.push_back(lv);
                    } else {
                        for (const auto& app : cache_it->second) {
                            if (app_q.empty() || to_lower_str(app.name).find(app_q) != std::string::npos ||
                                to_lower_str(app.id).find(app_q) != std::string::npos) {
                                PickerItem item;
                                item.kind = PickerKind::RemoteApp;
                                item.peer = *target_peer;
                                item.remote_app = app;
                                m_picker_items.push_back(item);
                                auto lv = std::make_shared<ListItemView>(
                                    app.name,
                                    "Click to launch on @" + target_peer->alias + " · " + app.id,
                                    "application-x-executable");
                                lv->set_trailing_text("Launch");
                                items.push_back(lv);
                                if (items.size() >= 30) break;
                            }
                        }
                    }
                    if (items.empty()) {
                        m_mention_list->set_visibility(Visibility::Gone);
                    } else {
                        m_mention_list->set_items(std::move(items));
                        m_mention_list->set_visibility(Visibility::Visible);
                    }
                    return;
                }
                // Still typing peer name after @
                std::string pq = to_lower_str(after_at);
                for (const auto& p : m_peers) {
                    if (pq.empty() || to_lower_str(p.alias).find(pq) != std::string::npos) {
                        PickerItem item;
                        item.kind = PickerKind::Mention;
                        item.is_public = false;
                        item.token = cmd_prefix + "@" + p.alias + " ";
                        item.peer = p;
                        m_picker_items.push_back(item);
                        auto lv = std::make_shared<ListItemView>(
                            "@" + p.alias, p.platform + " · " + p.ip,
                            p.platform == "android" ? "phone" : "computer");
                        lv->set_trailing_text("Select");
                        items.push_back(lv);
                    }
                }
            } else {
                std::string pq = to_lower_str(rest_trim);
                for (const auto& p : m_peers) {
                    if (pq.empty() || to_lower_str(p.alias).find(pq) != std::string::npos) {
                        PickerItem item;
                        item.kind = PickerKind::Mention;
                        item.is_public = false;
                        item.token = cmd_prefix + "@" + p.alias + " ";
                        item.peer = p;
                        m_picker_items.push_back(item);
                        auto lv = std::make_shared<ListItemView>(
                            "@" + p.alias, p.platform + " · " + p.ip,
                            p.platform == "android" ? "phone" : "computer");
                        lv->set_trailing_text("Select");
                        items.push_back(lv);
                    }
                }
            }
            if (items.empty()) {
                m_mention_list->set_visibility(Visibility::Gone);
            } else {
                m_mention_list->set_items(std::move(items));
                m_mention_list->set_visibility(Visibility::Visible);
            }
            return;
        }

        // Command list before first space
        if (text.find(' ') == std::string::npos) {
            std::string q = to_lower_str(text.substr(1));
            auto add_cmd = [&](const std::string& cmd, const std::string& desc) {
                if (q.empty() || cmd.find(q) != std::string::npos || to_lower_str(desc).find(q) != std::string::npos) {
                    PickerItem item;
                    item.kind = PickerKind::Command;
                    item.token = cmd;
                    m_picker_items.push_back(item);
                    auto lv = std::make_shared<ListItemView>(cmd, desc, "utilities-terminal");
                    lv->set_trailing_text("Cmd");
                    items.push_back(lv);
                }
            };
            add_cmd("/type", "Type text into focused input on @all or @device");
            add_cmd("/launch", "Launch an app on any Wi-Fi device");
            add_cmd("/apps", "Browse & launch remote apps inline");
            add_cmd("/clip", "Broadcast clipboard to all devices");
            add_cmd("/autoclip", "Toggle auto-clipboard sync");
            add_cmd("/scan", "Scan Wi-Fi for nearby devices");
            add_cmd("/file", "Attach a file to send in chat");
            add_cmd("/help", "Show available chat commands");

            if (items.empty()) {
                m_mention_list->set_visibility(Visibility::Gone);
            } else {
                m_mention_list->set_items(std::move(items));
                m_mention_list->set_visibility(Visibility::Visible);
            }
            return;
        }

        if (low.rfind("/type ", 0) != 0) {
            m_mention_list->set_visibility(Visibility::Gone);
            return;
        }
    }

    // 2. Normal @mention autocomplete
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
        opt.label = "@all";
        opt.token = "@all ";
        m_picker_items.push_back(opt);
        auto item = std::make_shared<ListItemView>("@all", "Public — send to everyone on Wi-Fi", "network-workgroup");
        item->set_trailing_text("Public");
        items.push_back(item);
    }

    for (const auto& p : m_peers) {
        if (query.empty() || to_lower_str(p.alias).find(query) != std::string::npos) {
            PickerItem opt;
            opt.kind = PickerKind::Mention;
            opt.is_public = false;
            opt.label = "@" + p.alias;
            opt.token = "@" + p.alias + " ";
            opt.peer = p;
            m_picker_items.push_back(opt);
            auto item = std::make_shared<ListItemView>("@" + p.alias, "Private — " + p.platform + " · " + p.ip,
                                                       p.platform == "android" ? "phone" : "computer");
            item->set_trailing_text("Private");
            items.push_back(item);
        }
    }

    if (items.empty()) {
        m_mention_list->set_visibility(Visibility::Gone);
        return;
    }
    m_mention_list->set_items(std::move(items));
    m_mention_list->set_visibility(Visibility::Visible);
}

void MiquSyncApp::on_picker_item_clicked(size_t index) {
    if (index >= m_picker_items.size()) return;
    const auto opt = m_picker_items[index];

    if (opt.kind == PickerKind::Command) {
        if (opt.token == "/clip" || opt.token == "/scan" || opt.token == "/file" ||
            opt.token == "/help" || opt.token == "/autoclip") {
            m_msg_input->set_text("");
            m_mention_list->set_visibility(Visibility::Gone);
            execute_slash_command(opt.token);
            return;
        }
        if (opt.token == "/type") {
            m_msg_input->set_text("/type ");
            m_mention_list->set_visibility(Visibility::Gone);
            return;
        }
        if (m_peers.size() == 1) {
            m_msg_input->set_text(opt.token + " @" + m_peers[0].alias + " ");
            ensure_remote_apps_loaded(m_peers[0]);
        } else {
            m_msg_input->set_text(opt.token + " ");
        }
        update_inline_picker();
        return;
    }

    if (opt.kind == PickerKind::RemoteApp) {
        if (opt.remote_app.id.empty()) return;
        launch_remote_app_from_chat(opt.peer, opt.remote_app);
        m_msg_input->set_text("");
        m_mention_list->set_visibility(Visibility::Gone);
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
    if (at_pos != std::string::npos) {
        m_msg_input->set_text(text.substr(0, at_pos) + opt.token);
    } else {
        m_msg_input->set_text(opt.token + text);
    }
    m_target_public = opt.is_public;
    if (!opt.is_public) {
        m_selected_session_id = opt.peer.session_id;
    }
    update_target_label();
    m_mention_list->set_visibility(Visibility::Gone);
}

void MiquSyncApp::launch_remote_app_from_chat(const miqusync::PeerInfo& peer, const miqusync::RemoteAppInfo& app) {
    auto alive = m_alive;
    std::thread([this, alive, peer, app]() {
        std::string err;
        bool ok = m_sync.launch_remote_app(peer, app.id, err);
        m_engine->post([this, alive, peer, app, ok, err]() {
            if (!*alive) return;
            if (ok) {
                append_activity(extract_random_name(peer.alias), "🚀 Launched " + app.name,
                                ActivityKind::Sent, ActivityScope::Private, "", "", extract_device_name(peer.alias));
            } else {
                append_activity("System", "Failed to launch " + app.name + " on @" + peer.alias + ": " + err);
            }
        });
    }).detach();
}

bool MiquSyncApp::execute_slash_command(const std::string& raw) {
    std::string trimmed = raw;
    size_t s = trimmed.find_first_not_of(" \t");
    if (s != std::string::npos) trimmed = trimmed.substr(s);
    std::string low = to_lower_str(trimmed);

    if (low == "/scan") {
        m_sync.trigger_announce();
        append_activity("System", "Scanning Wi-Fi for nearby devices...");
        return true;
    }
    if (low == "/clip") {
        sync_clipboard_now();
        return true;
    }
    if (low == "/autoclip" || low.rfind("/autoclip ", 0) == 0) {
        bool next = (low.size() >= 2 && low.substr(low.size() - 2) == "on")
                        ? true
                        : ((low.size() >= 3 && low.substr(low.size() - 3) == "off") ? false : !m_auto_clipboard);
        m_auto_clipboard = next;
        if (m_auto_clip_switch) m_auto_clip_switch->set_checked(next);
        append_activity("System", next ? "Auto clipboard sync enabled" : "Auto clipboard sync disabled");
        return true;
    }
    if (low == "/file") {
        pick_and_send_file();
        return true;
    }
    if (low == "/help") {
        append_activity("System", "Commands: /type [@device|@all] text · /launch @device app · /apps @device · /clip · /autoclip · /scan · /file");
        return true;
    }
    if (low == "/type" || low.rfind("/type ", 0) == 0) {
        std::string rest = trimmed.size() > 5 ? trimmed.substr(5) : "";
        bool is_public = true;
        std::vector<miqusync::PeerInfo> targets;
        std::string clean_text;
        resolve_target_from_input(rest, is_public, targets, clean_text);
        if (clean_text.empty()) {
            append_activity("System", "Usage: /type [@device|@all] <text>");
            return true;
        }
        if (targets.empty()) {
            append_activity("System", is_public ? "No devices connected" : "Select a device or use @all");
            return true;
        }
        std::string wire_scope = is_public ? "public" : "private";
        ActivityScope ui_scope = is_public
            ? ActivityScope::Public
            : (targets.size() > 1 ? ActivityScope::Multi : ActivityScope::Private);
        std::string title = is_public
            ? "All Devices"
            : (targets.size() > 1
                ? (std::to_string(targets.size()) + " Devices")
                : extract_random_name(targets[0].alias));
        std::string sub = (!is_public && targets.size() == 1)
            ? extract_device_name(targets[0].alias)
            : "";
        append_activity(title, "⌨️ " + clean_text, ActivityKind::Sent, ui_scope, "", "", sub);

        auto alive = m_alive;
        for (const auto& peer : targets) {
            std::thread([this, alive, peer, clean_text, wire_scope]() {
                std::string err;
                bool ok = m_sync.send_remote_type(peer, clean_text, wire_scope, err);
                if (!ok) {
                    m_engine->post([this, alive, peer, err]() {
                        if (!*alive) return;
                        append_activity("System", "Remote type failed on @" + peer.alias + ": " + err);
                    });
                }
            }).detach();
        }
        return true;
    }
    if (low.rfind("/launch ", 0) == 0 || low.rfind("/apps ", 0) == 0) {
        size_t sp = trimmed.find(' ');
        std::string rest = trimmed.substr(sp + 1);
        size_t nb = rest.find_first_not_of(" \t");
        if (nb == std::string::npos || rest[nb] != '@') {
            update_inline_picker();
            return true;
        }
        std::string after_at = rest.substr(nb + 1);
        const miqusync::PeerInfo* peer = find_peer_by_alias_prefix(after_at);
        if (!peer) {
            append_activity("System", "Unknown device in command");
            return true;
        }
        std::string app_q = after_at.size() > peer->alias.size()
                                ? to_lower_str(after_at.substr(peer->alias.size() + 1))
                                : "";
        size_t q_nb = app_q.find_first_not_of(" \t");
        app_q = (q_nb == std::string::npos) ? "" : app_q.substr(q_nb);
        if (app_q.empty()) {
            update_inline_picker();
            return true;
        }
        auto cache_it = m_remote_apps_cache.find(peer->session_id);
        if (cache_it != m_remote_apps_cache.end()) {
            for (const auto& a : cache_it->second) {
                if (to_lower_str(a.name).find(app_q) != std::string::npos ||
                    to_lower_str(a.id).find(app_q) != std::string::npos) {
                    launch_remote_app_from_chat(*peer, a);
                    return true;
                }
            }
            append_activity("System", "No app matching '" + app_q + "' on @" + peer->alias);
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

    // Collapse double spaces and trim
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

    if (mention_all) {
        out_is_public = true;
        out_peers.clear();
        return true;
    }
    if (!out_peers.empty()) {
        out_is_public = (out_peers.size() >= m_peers.size() && m_peers.size() > 1);
        return true;
    }

    if (m_target_public) {
        out_is_public = true;
        return true;
    }
    for (const auto& p : m_peers) {
        if (p.session_id == m_selected_session_id) {
            out_is_public = false;
            out_peers.push_back(p);
            return true;
        }
    }
    out_is_public = true;
    return true;
}

void MiquSyncApp::append_activity(const std::string& title, const std::string& subtitle,
                                  ActivityKind kind, ActivityScope scope,
                                  const std::string& attachment_name, const std::string& attachment_meta,
                                  const std::string& device_sub) {
    m_activity_list->add_item(std::make_shared<ChatBubbleView>(title, subtitle, kind, scope, attachment_name, attachment_meta, device_sub));
    m_activity_list->on_scroll(1e6);
    m_activity_list->request_redraw();
    if (m_engine) {
        auto alive = m_alive;
        m_engine->post([this, alive]() {
            if (!*alive || !m_activity_list) return;
            m_activity_list->on_scroll(1e6);
            m_activity_list->request_redraw();
        });
    }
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
            }
            return;
        }
    }

    bool has_text = !trimmed.empty();
    bool has_file = !m_pending_attachment_path.empty();
    if (!has_text && !has_file) return;
    if (m_peers.empty()) {
        append_activity("Notice", "No devices on Wi-Fi yet");
        return;
    }

    bool is_public = true;
    std::vector<miqusync::PeerInfo> targets;
    std::string clean_text;
    resolve_target_from_input(raw, is_public, targets, clean_text);

    ActivityScope scope = ActivityScope::Public;
    std::string target_title = "@all";
    std::string target_device_sub = "Wi-Fi Group";
    if (!is_public && targets.size() == 1) {
        scope = ActivityScope::Private;
        target_title = extract_random_name(targets[0].alias);
        target_device_sub = extract_device_name(targets[0].alias);
    } else if (!is_public && targets.size() > 1) {
        scope = ActivityScope::Multi;
        target_title.clear();
        target_device_sub.clear();
        for (size_t i = 0; i < targets.size(); ++i) {
            if (i > 0) target_title += ", ";
            target_title += extract_random_name(targets[i].alias);
            std::string dev = extract_device_name(targets[i].alias);
            if (!dev.empty()) {
                if (!target_device_sub.empty()) target_device_sub += ", ";
                target_device_sub += dev;
            }
        }
    }

    std::string file_to_send = m_pending_attachment_path;
    std::string attach_name;
    std::string attach_meta;
    if (has_file) {
        attach_name = fs::path(file_to_send).filename().string();
        std::error_code ec;
        auto sz = fs::file_size(file_to_send, ec);
        attach_meta = ec ? "File" : format_bytes(sz);
        m_pending_attachment_path.clear();
        m_attachment_row->set_visibility(Visibility::Gone);
    }

    m_msg_input->set_text("");
    m_mention_list->set_visibility(Visibility::Gone);
    auto alive = m_alive;
    std::thread([this, alive, is_public, targets, clean_text, file_to_send, scope, target_title, target_device_sub, attach_name, attach_meta]() {
        bool file_ok = true;
        if (!file_to_send.empty()) {
            std::string err;
            if (is_public) {
                int count = m_sync.broadcast_file(file_to_send, err);
                if (count == 0 && !err.empty()) file_ok = false;
            } else {
                std::string proto_scope = (targets.size() == 1) ? "private" : "public";
                for (const auto& t : targets) {
                    if (!m_sync.send_file(t, file_to_send, err, proto_scope)) {
                        file_ok = false;
                    }
                }
            }
            if (!file_ok) {
                m_engine->post([this, alive, err]() {
                    if (*alive) append_activity("System", "File send failed: " + err);
                });
            }
        }

        bool chat_ok = true;
        if (!clean_text.empty()) {
            if (is_public) {
                chat_ok = m_sync.broadcast_chat(clean_text) > 0;
            } else {
                std::string proto_scope = (targets.size() == 1) ? "private" : "public";
                for (const auto& t : targets) {
                    if (!m_sync.send_chat(t, clean_text, proto_scope)) chat_ok = false;
                }
            }
        }

        m_engine->post([this, alive, target_title, target_device_sub, clean_text, scope, attach_name, attach_meta, file_ok, chat_ok]() {
            if (!*alive) return;
            if (!attach_name.empty() && file_ok) {
                append_activity(target_title, clean_text, ActivityKind::Sent, scope, attach_name, attach_meta, target_device_sub);
            } else if (attach_name.empty() && !clean_text.empty()) {
                append_activity(target_title, clean_text, chat_ok ? ActivityKind::Sent : ActivityKind::System, scope, "", "", target_device_sub);
            }
        });
    }).detach();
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
        });
    }).detach();
}

void MiquSyncApp::sync_clipboard_now() {
    std::string clip = m_engine->get_clipboard_text();
    if (clip.empty()) {
        append_activity("Clipboard", "Clipboard is empty");
        return;
    }
    std::string hash = miqusync::SyncEngine::fnv1a_hex(clip);
    m_last_clip_hash = hash;
    m_sync.broadcast_clipboard(clip, hash);
    std::string preview = clip.size() > 80 ? (clip.substr(0, 80) + "...") : clip;
    append_activity("@all", preview, ActivityKind::Sent, ActivityScope::Public, "Clipboard Sync", "Broadcasted");
}

void MiquSyncApp::poll_clipboard() {
    if (!m_auto_clipboard) return;
    std::string clip = m_engine->get_clipboard_text();
    if (clip.empty()) return;
    std::string hash = miqusync::SyncEngine::fnv1a_hex(clip);
    if (hash == m_last_clip_hash) return;
    m_last_clip_hash = hash;
    if (!m_peers.empty()) {
        m_sync.broadcast_clipboard(clip, hash);
        std::string preview = clip.size() > 80 ? (clip.substr(0, 80) + "...") : clip;
        append_activity("Clipboard -> All Devices", preview, ActivityKind::Sent);
    }
}

void MiquSyncApp::sync_theme() {
    if (m_header_bar) m_header_bar->sync_theme();
    if (m_window) m_window->schedule_redraw();
}

} // namespace miqu
