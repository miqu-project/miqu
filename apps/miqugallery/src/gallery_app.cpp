#include "gallery_app.hpp"
#include <xkbcommon/xkbcommon-keysyms.h>
#include <gdk-pixbuf/gdk-pixbuf.h>
#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <ctime>
#include <iomanip>
#include <sstream>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miqu {

constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

class ZoomableImageView : public ImageView {
public:
    ZoomableImageView() = default;

    void set_on_zoom_changed(std::function<void(double)> cb) {
        m_on_zoom_changed = std::move(cb);
    }

    void set_on_context_menu(std::function<void(int, int)> cb) {
        m_on_context_menu = std::move(cb);
    }

    void set_intrinsic_size(int w, int h) {
        m_intrinsic_w = w;
        m_intrinsic_h = h;
    }

    bool on_mouse_move(int lx, int ly, const Rect& bounds) override {
        m_last_lx = lx;
        m_last_ly = ly;
        if (m_dragging) {
            double nx = m_drag_start_pan_x + (lx - m_drag_start_x);
            double ny = m_drag_start_pan_y + (ly - m_drag_start_y);
            apply_clamped_pan(nx, ny, bounds);
            return true;
        }
        return false;
    }

    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override {
        if (!is_visible() || !is_enabled()) return false;
        m_last_lx = lx;
        m_last_ly = ly;

        if (button == MouseButton::Right && pressed) {
            if (bounds.contains(Point(lx, ly)) && m_on_context_menu) {
                m_on_context_menu(lx, ly);
                return true;
            }
        }

        if (button == MouseButton::Left) {
            if (pressed) {
                if (!bounds.contains(Point(lx, ly))) return false;
                auto now = std::chrono::steady_clock::now();
                auto dt = std::chrono::duration_cast<std::chrono::milliseconds>(now - m_last_click_time).count();
                int dx = lx - m_last_click_x;
                int dy = ly - m_last_click_y;
                m_last_click_time = now;
                m_last_click_x = lx;
                m_last_click_y = ly;

                if (dt > 0 && dt < 320 && (dx * dx + dy * dy) <= 64) {
                    m_dragging = false;
                    if (get_zoom() > 1.05) {
                        zoom_to_fit();
                    } else {
                        zoom_at(2.5, lx, ly, bounds);
                    }
                    return true;
                }

                if (get_zoom() > 1.001) {
                    m_dragging = true;
                    m_drag_start_x = lx;
                    m_drag_start_y = ly;
                    m_drag_start_pan_x = get_pan_x();
                    m_drag_start_pan_y = get_pan_y();
                    return true;
                }
            } else if (m_dragging) {
                m_dragging = false;
                return true;
            }
        }
        return ImageView::on_mouse_button(lx, ly, button, pressed, bounds);
    }

    bool on_scroll_2d(double dx, double dy, uint32_t axis_source = 0) override {
        if (!is_visible() || !is_enabled()) return false;
        const Rect& bounds = get_bounds();

        bool ctrl_held = (get_window() && get_window()->has_ctrl());

        // WL_POINTER_AXIS_SOURCE_FINGER == 1: two-finger touchpad pan (unless Ctrl is held to zoom)
        if (axis_source == 1 && !ctrl_held) {
            if (get_zoom() <= 1.001) {
                // At fit level: two-finger scroll also zooms (centered on view)
                if (std::abs(dy) < 1e-4) return false;
                double factor = std::pow(1.12, -dy / 10.0);
                double anchor_x = bounds.x + bounds.width / 2.0;
                double anchor_y = bounds.y + bounds.height / 2.0;
                zoom_at(get_zoom() * factor, anchor_x, anchor_y, bounds);
                return true;
            }
            apply_clamped_pan(get_pan_x() - dx, get_pan_y() - dy, bounds);
            return true;
        }

        // Mouse wheel / Ctrl+touchpad: zoom centered on cursor
        if (std::abs(dy) < 1e-4) return false;
        double factor = std::pow(1.12, -dy / 10.0);
        double anchor_x = (m_last_lx >= 0) ? m_last_lx : (bounds.x + bounds.width / 2.0);
        double anchor_y = (m_last_ly >= 0) ? m_last_ly : (bounds.y + bounds.height / 2.0);
        zoom_at(get_zoom() * factor, anchor_x, anchor_y, bounds);
        return true;
    }

    bool on_pinch_begin(int lx, int ly, uint32_t /*fingers*/) override {
        if (!is_visible() || !is_enabled()) return false;
        m_pinch_active = true;
        m_pinch_start_zoom = get_zoom();
        m_pinch_start_pan_x = get_pan_x();
        m_pinch_start_pan_y = get_pan_y();
        m_pinch_anchor_x = lx;
        m_pinch_anchor_y = ly;
        m_pinch_accum_dx = 0.0;
        m_pinch_accum_dy = 0.0;
        return true;
    }

    bool on_pinch_update(int /*lx*/, int /*ly*/, double scale, double dx, double dy) override {
        if (!m_pinch_active) return false;
        m_pinch_accum_dx += dx;
        m_pinch_accum_dy += dy;

        const Rect& bounds = get_bounds();
        double target_zoom = std::clamp(m_pinch_start_zoom * scale, 1.0, max_zoom(bounds));
        double ratio = (m_pinch_start_zoom > 1e-6) ? (target_zoom / m_pinch_start_zoom) : 1.0;

        double cx = 0.0, cy = 0.0;
        content_center(bounds, cx, cy);
        double ox = m_pinch_anchor_x - cx;
        double oy = m_pinch_anchor_y - cy;

        double new_pan_x = ox - (ox - m_pinch_start_pan_x) * ratio + m_pinch_accum_dx;
        double new_pan_y = oy - (oy - m_pinch_start_pan_y) * ratio + m_pinch_accum_dy;

        set_zoom_and_pan(target_zoom, new_pan_x, new_pan_y, bounds);
        return true;
    }

    bool on_pinch_end(bool cancelled) override {
        if (!m_pinch_active) return false;
        m_pinch_active = false;
        if (cancelled) {
            set_zoom_and_pan(m_pinch_start_zoom, m_pinch_start_pan_x, m_pinch_start_pan_y, get_bounds());
        }
        return true;
    }

    void zoom_by(double factor) {
        const Rect& bounds = get_bounds();
        double cx = 0.0, cy = 0.0;
        content_center(bounds, cx, cy);
        zoom_at(get_zoom() * factor, cx, cy, bounds);
    }

    void zoom_to_fit() {
        set_zoom_and_pan(1.0, 0.0, 0.0, get_bounds());
    }

    void zoom_to_native() {
        const Rect& bounds = get_bounds();
        double base = base_scale(bounds);
        if (base > 1e-6) {
            double cx = 0.0, cy = 0.0;
            content_center(bounds, cx, cy);
            zoom_at(1.0 / base, cx, cy, bounds);
        }
    }

    void pan_by(double dx, double dy) {
        if (get_zoom() <= 1.001) return;
        apply_clamped_pan(get_pan_x() + dx, get_pan_y() + dy, get_bounds());
    }

private:
    void content_rect(const Rect& bounds, double& x, double& y, double& w, double& h) const {
        const Padding& p = get_padding();
        x = bounds.x + p.left;
        y = bounds.y + p.top;
        w = std::max(1, bounds.width - p.left - p.right);
        h = std::max(1, bounds.height - p.top - p.bottom);
    }

    void content_center(const Rect& bounds, double& cx, double& cy) const {
        double x = 0.0, y = 0.0, w = 1.0, h = 1.0;
        content_rect(bounds, x, y, w, h);
        cx = x + w / 2.0;
        cy = y + h / 2.0;
    }

    void image_dims(int& sw, int& sh) const {
        sw = m_intrinsic_w > 0 ? m_intrinsic_w : get_source_width();
        sh = m_intrinsic_h > 0 ? m_intrinsic_h : get_source_height();
    }

    double base_scale(const Rect& bounds) const {
        int sw = 0, sh = 0;
        image_dims(sw, sh);
        if (sw <= 0 || sh <= 0) return 1.0;
        double x = 0.0, y = 0.0, w = 1.0, h = 1.0;
        content_rect(bounds, x, y, w, h);
        return std::min(w / sw, h / sh);
    }

    double max_zoom(const Rect& bounds) const {
        double base = base_scale(bounds);
        return std::max(16.0, 8.0 / std::max(base, 1e-4));
    }

    void clamp_pan(double zoom, double& px, double& py, const Rect& bounds) const {
        if (zoom <= 1.001) {
            px = 0.0;
            py = 0.0;
            return;
        }
        int sw = 0, sh = 0;
        image_dims(sw, sh);
        if (sw <= 0 || sh <= 0) return;

        double x = 0.0, y = 0.0, w = 1.0, h = 1.0;
        content_rect(bounds, x, y, w, h);
        double base = std::min(w / sw, h / sh);
        double scaled_w = sw * base * zoom;
        double scaled_h = sh * base * zoom;
        double max_x = std::max(0.0, (scaled_w - w) / 2.0);
        double max_y = std::max(0.0, (scaled_h - h) / 2.0);
        px = std::clamp(px, -max_x, max_x);
        py = std::clamp(py, -max_y, max_y);
    }

    void set_zoom_and_pan(double zoom, double px, double py, const Rect& bounds) {
        double clamped_zoom = std::clamp(zoom, 1.0, max_zoom(bounds));
        clamp_pan(clamped_zoom, px, py, bounds);
        bool changed = std::abs(get_zoom() - clamped_zoom) > 1e-4;
        set_zoom(clamped_zoom);
        set_pan(px, py);
        if (changed && m_on_zoom_changed) {
            m_on_zoom_changed(clamped_zoom);
        }
    }

    void apply_clamped_pan(double px, double py, const Rect& bounds) {
        double z = get_zoom();
        clamp_pan(z, px, py, bounds);
        set_pan(px, py);
    }

    void zoom_at(double new_zoom, double anchor_x, double anchor_y, const Rect& bounds) {
        double old_zoom = get_zoom();
        double clamped_zoom = std::clamp(new_zoom, 1.0, max_zoom(bounds));
        double ratio = (old_zoom > 1e-6) ? (clamped_zoom / old_zoom) : 1.0;

        double cx = 0.0, cy = 0.0;
        content_center(bounds, cx, cy);
        double ox = anchor_x - cx;
        double oy = anchor_y - cy;

        double new_pan_x = ox - (ox - get_pan_x()) * ratio;
        double new_pan_y = oy - (oy - get_pan_y()) * ratio;
        set_zoom_and_pan(clamped_zoom, new_pan_x, new_pan_y, bounds);
    }

    int m_intrinsic_w = 0;
    int m_intrinsic_h = 0;
    int m_last_lx = -1;
    int m_last_ly = -1;

    bool m_dragging = false;
    int m_drag_start_x = 0;
    int m_drag_start_y = 0;
    double m_drag_start_pan_x = 0.0;
    double m_drag_start_pan_y = 0.0;

    std::chrono::steady_clock::time_point m_last_click_time{};
    int m_last_click_x = 0;
    int m_last_click_y = 0;

    bool m_pinch_active = false;
    double m_pinch_start_zoom = 1.0;
    double m_pinch_start_pan_x = 0.0;
    double m_pinch_start_pan_y = 0.0;
    double m_pinch_anchor_x = 0.0;
    double m_pinch_anchor_y = 0.0;
    double m_pinch_accum_dx = 0.0;
    double m_pinch_accum_dy = 0.0;

    std::function<void(double)> m_on_zoom_changed;
    std::function<void(int, int)> m_on_context_menu;
};

class HoverCardView : public CardView {
public:
    HoverCardView() {
        update_visual_state();
    }
    ~HoverCardView() override = default;

    void set_default_background(const Color& bg) {
        m_default_bg = bg;
        update_visual_state();
    }

    void set_enabled(bool enabled) {
        if (m_enabled == enabled) return;
        m_enabled = enabled;
        if (!m_enabled) m_hovered = false;
        update_visual_state();
        request_redraw();
    }
    bool is_enabled() const { return m_enabled; }

    bool on_mouse_move(int lx, int ly, const Rect& bounds) override {
        bool was_hovered = m_hovered;
        m_hovered = m_enabled && bounds.contains(Point(lx, ly));
        if (m_hovered != was_hovered) {
            update_visual_state();
            request_redraw();
        }
        CardView::on_mouse_move(lx, ly, bounds);
        return (m_hovered != was_hovered) || m_hovered;
    }

private:
    void update_visual_state() {
        auto config = Config::get();
        if (m_enabled && m_hovered) {
            Color hover_col = config ? config->colors.on_surface.with_alpha(0.08f) : Color(1, 1, 1, 0.08f);
            set_card_background_color(hover_col);
            set_stroke(0, Color::transparent());
            set_style(CardStyle::Filled);
        } else {
            set_card_background_color(m_default_bg);
            set_stroke(0, Color::transparent());
            set_style(CardStyle::Filled);
        }
    }

    bool m_enabled = true;
    bool m_hovered = false;
    Color m_default_bg = Color::transparent();
};

class HoverCardViewBuilder : public std::enable_shared_from_this<HoverCardViewBuilder> {
public:
    HoverCardViewBuilder() : m_view(std::make_shared<HoverCardView>()) {}

    static std::shared_ptr<HoverCardViewBuilder> create() {
        return std::make_shared<HoverCardViewBuilder>();
    }

    std::shared_ptr<HoverCardViewBuilder> cornerRadius(int radius) {
        m_view->set_radius(radius);
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> elevation(double elev) {
        m_view->set_elevation(elev);
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> defaultBackground(const Color& bg) {
        m_view->set_default_background(bg);
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> tooltip(std::string text) {
        m_view->set_tooltip(std::move(text));
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> tooltipShortcut(std::string shortcut) {
        m_view->set_tooltip_shortcut(std::move(shortcut));
        return shared_from_this();
    }

    std::shared_ptr<HoverCardViewBuilder> addView(std::shared_ptr<View> child) {
        m_view->add_view(std::move(child));
        return shared_from_this();
    }

    std::shared_ptr<HoverCardView> build() {
        return m_view;
    }

private:
    std::shared_ptr<HoverCardView> m_view;
};

class CommandIconView : public View {
public:
    explicit CommandIconView(std::string icon_name)
        : m_icon_name(std::move(icon_name)) {
        m_image.set_image_resource(m_icon_name);
        m_image.set_target_size(20);
        m_image.set_fit_mode(FitMode::Contain);
        m_image.set_auto_tint(true);
    }

    void set_enabled(bool enabled) {
        if (m_enabled == enabled) return;
        m_enabled = enabled;
        m_image.set_alpha(m_enabled ? 1.0f : 0.32f);
        request_redraw();
    }

    void set_active(bool active) {
        if (m_active == active) return;
        m_active = active;
        request_redraw();
    }

    void invalidate_cache() {
        m_image.invalidate_surface_cache();
        request_redraw();
    }

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;

        Color tint = config->colors.on_surface.with_alpha(0.88f);
        if (!m_enabled) {
            tint = config->colors.on_surface_variant.with_alpha(0.32f);
        } else if (m_active) {
            tint = config->colors.primary;
        }
        m_image.set_tint_color(tint);
        m_image.set_alpha(m_enabled ? 1.0f : 0.32f);

        constexpr int kSz = 20;
        int ix = bounds.x + (bounds.width - kSz) / 2;
        int iy = bounds.y + (bounds.height - kSz) / 2;
        m_image.draw(cr, Rect(ix, iy, kSz, kSz));
    }

    Size measure_size() const override { return Size(20, 20); }
    Size measure_size(int) const override { return measure_size(); }

private:
    bool m_enabled = true;
    bool m_active = false;
    std::string m_icon_name;
    ImageView m_image;
};

static void copy_text_to_clipboard(const std::string& text) {
    if (text.empty()) return;
    int pipefd[2];
    if (pipe(pipefd) != 0) return;

    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        return;
    }
    if (pid == 0) {
        close(pipefd[1]);
        setsid();
        pid_t grandchild = fork();
        if (grandchild < 0) _exit(127);
        if (grandchild > 0) _exit(0);
        dup2(pipefd[0], STDIN_FILENO);
        close(pipefd[0]);
        execlp("miquclip", "miquclip", "copy", "--type", "text/plain;charset=utf-8", nullptr);
        _exit(127);
    }

    close(pipefd[0]);
    size_t written = 0;
    while (written < text.size()) {
        ssize_t n = write(pipefd[1], text.data() + written, text.size() - written);
        if (n < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (n == 0) break;
        written += static_cast<size_t>(n);
    }
    close(pipefd[1]);
}

static std::string format_bytes(uintmax_t bytes) {
    static const char* units[] = {"B", "KB", "MB", "GB", "TB"};
    double val = static_cast<double>(bytes);
    int idx = 0;
    while (val >= 1024.0 && idx < 4) {
        val /= 1024.0;
        idx++;
    }
    std::ostringstream oss;
    if (idx == 0) oss << bytes << " B";
    else oss << std::fixed << std::setprecision(1) << val << " " << units[idx];
    return oss.str();
}

static std::string format_mtime(const fs::path& p) {
    std::error_code ec;
    auto ftime = fs::last_write_time(p, ec);
    if (ec) return "";
    auto sctp = std::chrono::time_point_cast<std::chrono::system_clock::duration>(
        ftime - fs::file_time_type::clock::now() + std::chrono::system_clock::now());
    std::time_t tt = std::chrono::system_clock::to_time_t(sctp);
    std::tm tm_val{};
    localtime_r(&tt, &tm_val);
    char buf[64];
    if (std::strftime(buf, sizeof(buf), "%Y-%m-%d %H:%M", &tm_val) == 0) return "";
    return buf;
}

static std::string format_perms(fs::perms p) {
    std::string s(9, '-');
    if ((p & fs::perms::owner_read)   != fs::perms::none) s[0] = 'r';
    if ((p & fs::perms::owner_write)  != fs::perms::none) s[1] = 'w';
    if ((p & fs::perms::owner_exec)   != fs::perms::none) s[2] = 'x';
    if ((p & fs::perms::group_read)   != fs::perms::none) s[3] = 'r';
    if ((p & fs::perms::group_write)  != fs::perms::none) s[4] = 'w';
    if ((p & fs::perms::group_exec)   != fs::perms::none) s[5] = 'x';
    if ((p & fs::perms::others_read)  != fs::perms::none) s[6] = 'r';
    if ((p & fs::perms::others_write) != fs::perms::none) s[7] = 'w';
    if ((p & fs::perms::others_exec)  != fs::perms::none) s[8] = 'x';
    return s;
}

GalleryApp::GalleryApp(std::shared_ptr<AppEngine> engine, const std::string& image_path)
    : m_engine(std::move(engine)) {
    if (!image_path.empty()) {
        std::error_code ec;
        fs::path p(image_path);
        fs::path can = fs::weakly_canonical(p, ec);
        m_image_path = ec ? p : can;
    }
}

GalleryApp::~GalleryApp() = default;

bool GalleryApp::init() {
    if (!m_engine) return false;

    setup_ui();
    load_image();

    std::string win_title = "Gallery";
    if (!m_image_path.empty() && !m_image_path.filename().empty()) {
        win_title = m_image_path.filename().string();
    }

    m_window = WindowBuilder::create()
        ->title(win_title)
        ->appId("miqugallery")
        ->role(WindowRole::Toplevel)
        ->preferredSize(960, 680)
        ->closeOnEscape(false)
        ->keyboardInteractive(true)
        ->contentView(m_root_layout)
        ->onClose([this]() {
            if (m_engine) m_engine->quit();
        })
        ->onKey([this](const KeyPressEvent& ev) -> bool {
            if (!ev.pressed) return false;
            bool ctrl = (m_window && m_window->has_ctrl());
            bool shift = (m_window && m_window->has_shift());
            bool alt = (m_window && m_window->has_alt());
            if ((alt && (ev.keysym == XKB_KEY_Return || ev.keysym == XKB_KEY_KP_Enter)) ||
                ev.keysym == XKB_KEY_i || ev.keysym == XKB_KEY_I) {
                show_properties_popup();
                return true;
            }
            if (ctrl && shift && (ev.keysym == XKB_KEY_C || ev.keysym == XKB_KEY_c)) {
                copy_image_path();
                return true;
            }
            if (!m_image_view) return false;
            switch (ev.keysym) {
                case XKB_KEY_plus:
                case XKB_KEY_equal:
                case XKB_KEY_KP_Add:
                    m_image_view->zoom_by(1.25);
                    return true;
                case XKB_KEY_minus:
                case XKB_KEY_KP_Subtract:
                    m_image_view->zoom_by(1.0 / 1.25);
                    return true;
                case XKB_KEY_0:
                case XKB_KEY_KP_0:
                    m_image_view->zoom_to_fit();
                    return true;
                case XKB_KEY_1:
                case XKB_KEY_KP_1:
                    m_image_view->zoom_to_native();
                    return true;
                case XKB_KEY_Left:
                    if (ctrl) {
                        rotate_by(-90);
                        return true;
                    }
                    m_image_view->pan_by(48.0, 0.0);
                    return true;
                case XKB_KEY_Right:
                    if (ctrl) {
                        rotate_by(90);
                        return true;
                    }
                    m_image_view->pan_by(-48.0, 0.0);
                    return true;
                case XKB_KEY_Up:
                    m_image_view->pan_by(0.0, 48.0);
                    return true;
                case XKB_KEY_Down:
                    m_image_view->pan_by(0.0, -48.0);
                    return true;
                default:
                    break;
            }
            return false;
        })
        ->build();

    return m_window != nullptr;
}

void GalleryApp::setup_ui() {
    auto config = Config::get();
    if (!config) return;

    m_root_layout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->backgroundColor(Color::transparent())
        ->build();

    constexpr int kToolbarItemH = 28;
    const int btn_rad = std::max(0, config->metrics.corner_radius - 6);

    // 1. Top Bar (Horizontal header: Logo + Spacer + Power)
    m_top_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(8)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_top_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_app_icon = ImageViewBuilder::create()
        ->source("image-x-generic")
        ->targetSize(20)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();

    m_app_logo_box = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip("Gallery")
        ->addView(m_app_icon)
        ->build();
    m_app_icon->set_layout_params(LayoutParams(20, 20, Gravity::Center));
    m_app_logo_box->set_focusable(false);
    m_top_bar->add_view(m_app_logo_box, LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));

    m_title_label = TextViewBuilder::create("Gallery")
        ->bold(true)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->build();
    m_top_bar->add_view(m_title_label, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));

    auto top_spacer = LinearLayoutBuilder::create()->build();
    m_top_bar->add_view(top_spacer, LayoutParams(0, kToolbarItemH, 1.0f));

    m_close_btn = ImageButtonBuilder::create()
        ->icon("system-shutdown")
        ->iconSize(18)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->hoverColor(config->colors.surface_variant.with_alpha(0.70f))
        ->tooltip("Quit Gallery")
        ->tooltipShortcut("Ctrl+Q")
        ->onClick([this]() {
            if (m_engine) m_engine->quit(0);
        })
        ->build();
    m_close_btn->set_focusable(false);
    m_top_bar->add_view(m_close_btn, LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));

    m_top_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_top_divider, LayoutParams(MATCH_PARENT, 1));

    // 2. Command Bar (Zoom | Rotate | Set Wallpaper & Copy Path ... Info)
    constexpr int kCmdBtnH = 32;
    constexpr int kCmdIconBtnW = 36;

    m_command_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(6)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_command_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto make_cmd_icon_btn = [&](std::shared_ptr<HoverCardView>& card_out,
                                 std::shared_ptr<CommandIconView>& icon_out,
                                 const std::string& icon_name,
                                 const std::string& tooltip,
                                 const std::string& shortcut,
                                 std::function<void()> on_click) {
        icon_out = std::make_shared<CommandIconView>(icon_name);
        card_out = HoverCardViewBuilder::create()
            ->cornerRadius(btn_rad)
            ->elevation(0)
            ->defaultBackground(Color::transparent())
            ->tooltip(tooltip)
            ->tooltipShortcut(shortcut)
            ->addView(icon_out)
            ->build();
        icon_out->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity::Center));
        card_out->set_focusable(false);
        card_out->set_on_click_listener([card_out, cb = std::move(on_click)]() {
            if (card_out && card_out->is_enabled() && cb) cb();
        });
        card_out->set_layout_params(LayoutParams(kCmdIconBtnW, kCmdBtnH, Gravity::CenterVertical));
        m_command_bar->add_view(card_out);
    };

    auto make_cmd_sep = [&](std::shared_ptr<DividerView>& sep_out) {
        sep_out = DividerViewBuilder::create()
            ->orientation(Orientation::Vertical)
            ->thickness(1)
            ->color(config->colors.outline.with_alpha(0.25f))
            ->build();
        sep_out->set_margin(4, 0, 4, 0);
        m_command_bar->add_view(sep_out, LayoutParams(1, 18, Gravity::CenterVertical));
    };

    make_cmd_icon_btn(m_zoom_out_btn, m_zoom_out_icon, "zoom-out", "Zoom Out", "-", [this]() {
        if (m_image_view) m_image_view->zoom_by(1.0 / 1.25);
    });
    make_cmd_icon_btn(m_zoom_in_btn, m_zoom_in_icon, "zoom-in", "Zoom In", "+", [this]() {
        if (m_image_view) m_image_view->zoom_by(1.25);
    });
    make_cmd_icon_btn(m_zoom_fit_btn, m_zoom_fit_icon, "zoom-fit-best", "Fit to Window", "0", [this]() {
        if (m_image_view) m_image_view->zoom_to_fit();
    });
    make_cmd_icon_btn(m_zoom_native_btn, m_zoom_native_icon, "zoom-original", "Actual Size (1:1)", "1", [this]() {
        if (m_image_view) m_image_view->zoom_to_native();
    });

    make_cmd_sep(m_cmd_sep1);

    make_cmd_icon_btn(m_rotate_left_btn, m_rotate_left_icon, "object-rotate-left", "Rotate Left", "Ctrl+Left", [this]() {
        rotate_by(-90);
    });
    make_cmd_icon_btn(m_rotate_right_btn, m_rotate_right_icon, "object-rotate-right", "Rotate Right", "Ctrl+Right", [this]() {
        rotate_by(90);
    });

    make_cmd_sep(m_cmd_sep2);

    make_cmd_icon_btn(m_wallpaper_btn, m_wallpaper_icon, "preferences-desktop-wallpaper", "Set as Wallpaper", "", [this]() {
        set_as_wallpaper();
    });
    make_cmd_icon_btn(m_copy_path_btn, m_copy_path_icon, "edit-copy", "Copy Image Path", "Ctrl+Shift+C", [this]() {
        copy_image_path();
    });
    make_cmd_icon_btn(m_properties_btn, m_properties_icon, "dialog-information", "Properties", "Alt+Enter", [this]() {
        show_properties_popup();
    });

    auto cmd_spacer = LinearLayoutBuilder::create()->build();
    m_command_bar->add_view(cmd_spacer, LayoutParams(0, kCmdBtnH, 1.0f));

    m_command_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_command_divider, LayoutParams(MATCH_PARENT, 1));

    m_canvas_frame = FrameLayoutBuilder::create()
        ->padding(12, 12)
        ->backgroundColor(Color::transparent())
        ->build();

    m_root_layout->add_view(m_canvas_frame, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
}

void GalleryApp::load_image() {
    auto config = Config::get();
    if (!config || !m_canvas_frame) return;

    m_canvas_frame->clear_views();
    m_image_view.reset();

    int card_rad = config->metrics.corner_radius;

    std::error_code ec;
    if (!has_valid_image()) {
        auto empty_box = LinearLayoutBuilder::create()
            ->orientation(Orientation::Vertical)
            ->gravity(Gravity::Center)
            ->spacing(8)
            ->padding(24, 24)
            ->build();

        auto icon = ImageViewBuilder::create()
            ->source("image-x-generic")
            ->targetSize(56)
            ->fitMode(FitMode::Contain)
            ->alpha(0.5f)
            ->build();
        empty_box->add_view(icon, LayoutParams(56, 56, Gravity::CenterHorizontal));

        auto msg = TextViewBuilder::create()
            ->text(m_image_path.empty() ? "No Image Provided" : "Image Not Found")
            ->bold(true)
            ->textSize(config->metrics.font_size)
            ->textColor(config->colors.on_surface)
            ->center(true)
            ->build();
        empty_box->add_view(msg);

        auto hint = TextViewBuilder::create()
            ->text("Open an image file with Gallery to view it at full quality")
            ->caption(true)
            ->textColor(config->colors.on_surface_variant)
            ->center(true)
            ->build();
        empty_box->add_view(hint);

        m_canvas_frame->add_view(empty_box, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::Center));
        update_title();
        update_command_bar_state();
        return;
    }

    // 1. Full-quality ZoomableImageView filling the canvas
    m_image_view = std::make_shared<ZoomableImageView>();
    m_image_view->set_image_resource(m_image_path.string());
    m_image_view->set_fit_mode(FitMode::Contain);
    m_image_view->set_quality_mode(ImageQuality::FullOriginal);
    m_image_view->set_corner_radius(card_rad);
    m_image_view->set_padding(4, 4);
    m_image_view->set_rotation_angle(static_cast<double>(m_rotation_deg));
    m_image_view->set_on_context_menu([this](int lx, int ly) {
        show_context_menu(lx, ly);
    });

    int img_w = 0, img_h = 0;
    if (gdk_pixbuf_get_file_info(m_image_path.c_str(), &img_w, &img_h) != nullptr && img_w > 0 && img_h > 0) {
        m_image_view->set_intrinsic_size(img_w, img_h);
    }

    m_canvas_frame->add_view(m_image_view, LayoutParams(MATCH_PARENT, MATCH_PARENT));

    update_title();
    update_command_bar_state();
}

bool GalleryApp::has_valid_image() const {
    if (m_image_path.empty()) return false;
    std::error_code ec;
    return fs::exists(m_image_path, ec) && !fs::is_directory(m_image_path, ec);
}

void GalleryApp::update_title() {
    std::string title = "Gallery";
    if (!m_image_path.empty() && !m_image_path.filename().empty()) {
        title = m_image_path.filename().string();
    }
    if (m_title_label) m_title_label->set_text(title);
    if (m_window) m_window->set_title(title);
}

void GalleryApp::update_command_bar_state() {
    bool has_img = has_valid_image() && m_image_view != nullptr;
    auto set_btn = [](const std::shared_ptr<HoverCardView>& btn,
                      const std::shared_ptr<CommandIconView>& icon,
                      bool enabled) {
        if (btn) btn->set_enabled(enabled);
        if (icon) icon->set_enabled(enabled);
    };
    set_btn(m_zoom_out_btn, m_zoom_out_icon, has_img);
    set_btn(m_zoom_in_btn, m_zoom_in_icon, has_img);
    set_btn(m_zoom_fit_btn, m_zoom_fit_icon, has_img);
    set_btn(m_zoom_native_btn, m_zoom_native_icon, has_img);
    set_btn(m_rotate_left_btn, m_rotate_left_icon, has_img);
    set_btn(m_rotate_right_btn, m_rotate_right_icon, has_img);
    set_btn(m_wallpaper_btn, m_wallpaper_icon, has_img);
    set_btn(m_copy_path_btn, m_copy_path_icon, has_img);
    set_btn(m_properties_btn, m_properties_icon, has_img);
}

void GalleryApp::rotate_by(int delta_degrees) {
    if (!m_image_view) return;
    m_rotation_deg = ((m_rotation_deg + delta_degrees) % 360 + 360) % 360;
    m_image_view->set_rotation_angle(static_cast<double>(m_rotation_deg));
}

void GalleryApp::set_as_wallpaper() {
    if (!has_valid_image()) return;
    FileOpener::spawn_detached({"miqubg", "img", m_image_path.string()});
}

void GalleryApp::copy_image_path() {
    if (m_image_path.empty()) return;
    copy_text_to_clipboard(m_image_path.string());
}

void GalleryApp::show_properties_popup() {
    auto config = Config::get();
    if (!config || !m_window || !has_valid_image()) return;

    if (m_properties_popup && m_properties_popup->is_showing()) {
        m_properties_popup->dismiss();
        m_properties_popup = nullptr;
    }

    int card_rad = config->metrics.corner_radius;
    auto popup_col = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(16, 16)
        ->spacing(12)
        ->backgroundColor(config->colors.surface)
        ->stroke(1, config->colors.outline.with_alpha(0.35f))
        ->cornerRadius(card_rad)
        ->build();

    auto header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(12)
        ->gravity(Gravity::CenterVertical)
        ->build();

    auto icon = ImageViewBuilder::create()
        ->source("image-x-generic")
        ->targetSize(40)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();
    header->add_view(icon, LayoutParams(40, 40));

    auto title_col = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(2)
        ->build();

    std::string fname = m_image_path.filename().string();
    auto title_view = TextViewBuilder::create()
        ->text(fname.empty() ? "Image" : fname)
        ->bold(true)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->ellipsize(true)
        ->build();
    title_col->add_view(title_view);

    std::string ext = m_image_path.extension().string();
    if (!ext.empty() && ext[0] == '.') ext = ext.substr(1);
    for (char& c : ext) c = static_cast<char>(std::toupper(static_cast<unsigned char>(c)));
    std::string type_label = ext.empty() ? "Image" : (ext + " Image");
    auto type_view = TextViewBuilder::create()
        ->text(type_label)
        ->caption(true)
        ->textColor(config->colors.primary)
        ->build();
    title_col->add_view(type_view);

    header->add_view(title_col, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));
    popup_col->add_view(header);

    auto div = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.2f))
        ->build();
    popup_col->add_view(div, LayoutParams(MATCH_PARENT, 1));

    auto add_row = [&](const std::string& label, const std::string& val) {
        if (val.empty()) return;
        auto row = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->spacing(10)
            ->gravity(Gravity::CenterVertical)
            ->build();

        auto lbl = TextViewBuilder::create()
            ->text(label)
            ->caption(true)
            ->textColor(config->colors.on_surface_variant)
            ->build();
        row->add_view(lbl, LayoutParams(72, WRAP_CONTENT));

        auto v = TextViewBuilder::create()
            ->text(val)
            ->caption(true)
            ->textColor(config->colors.on_surface)
            ->ellipsize(true)
            ->build();
        row->add_view(v, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));

        popup_col->add_view(row);
    };

    std::error_code ec;
    uintmax_t sz = fs::file_size(m_image_path, ec);
    if (!ec) {
        add_row("Size", format_bytes(sz) + " (" + std::to_string(sz) + " B)");
    }
    add_row("Location", m_image_path.string());
    add_row("Modified", format_mtime(m_image_path));
    auto st = fs::symlink_status(m_image_path, ec);
    if (!ec) {
        add_row("Perms", format_perms(st.permissions()));
        if (fs::is_symlink(st)) {
            fs::path target = fs::read_symlink(m_image_path, ec);
            if (!ec && !target.empty()) {
                add_row("Target", target.string());
            }
        }
    }
    int img_w = 0, img_h = 0;
    if (gdk_pixbuf_get_file_info(m_image_path.c_str(), &img_w, &img_h) != nullptr && img_w > 0 && img_h > 0) {
        add_row("Dimensions", std::to_string(img_w) + " × " + std::to_string(img_h) + " px");
    }

    constexpr int kPopupW = 320;
    m_properties_popup = PopupWindowBuilder::create()
        ->content(popup_col)
        ->width(kPopupW)
        ->elevation(6)
        ->cornerRadius(card_rad)
        ->dismissOnOutsideClick(true)
        ->dismissOnEscape(true)
        ->onDismiss([this]() {
            m_properties_popup = nullptr;
        })
        ->build();

    Size measured = popup_col->measure_size(kPopupW);
    int popup_h = std::max(160, measured.height);
    int px = std::max(16, (m_window->get_width() - kPopupW) / 2);
    int py = std::max(16, (m_window->get_height() - popup_h) / 2);
    m_properties_popup->show_at_location(m_window.get(), px, py);
}

void GalleryApp::show_context_menu(int lx, int ly) {
    if (!m_window || !has_valid_image() || !m_image_view) return;

    auto builder = PopupMenuBuilder::create()
        ->minWidth(220)
        ->maxVisibleItems(18)
        ->itemHeight(34);

    builder->item("Zoom In", "zoom-in", "+", [this]() {
        if (m_image_view) m_image_view->zoom_by(1.25);
    });
    builder->item("Zoom Out", "zoom-out", "-", [this]() {
        if (m_image_view) m_image_view->zoom_by(1.0 / 1.25);
    });
    builder->item("Fit to Window", "zoom-fit-best", "0", [this]() {
        if (m_image_view) m_image_view->zoom_to_fit();
    });
    builder->item("Actual Size (1:1)", "zoom-original", "1", [this]() {
        if (m_image_view) m_image_view->zoom_to_native();
    });

    builder->separator();

    builder->item("Rotate Left", "object-rotate-left", "Ctrl+Left", [this]() {
        rotate_by(-90);
    });
    builder->item("Rotate Right", "object-rotate-right", "Ctrl+Right", [this]() {
        rotate_by(90);
    });

    builder->separator();

    builder->item("Set as Wallpaper", "preferences-desktop-wallpaper", [this]() {
        set_as_wallpaper();
    });
    builder->item("Copy Image Path", "edit-copy", "Ctrl+Shift+C", [this]() {
        copy_image_path();
    });

    builder->separator();

    builder->item("Properties", "dialog-information", "Alt+Enter", [this]() {
        show_properties_popup();
    });

    m_context_menu = builder->build();
    m_context_menu->show_at_location(m_window.get(), lx, ly);
}

void GalleryApp::sync_theme() {
    auto config = Config::get();
    if (config) {
        Color div_col = config->colors.outline.with_alpha(0.25f);
        if (m_top_bar) m_top_bar->set_background_color(Color::transparent());
        if (m_command_bar) m_command_bar->set_background_color(Color::transparent());
        if (m_top_divider) m_top_divider->set_color(div_col);
        if (m_command_divider) m_command_divider->set_color(div_col);
        if (m_cmd_sep1) m_cmd_sep1->set_color(div_col);
        if (m_cmd_sep2) m_cmd_sep2->set_color(div_col);
        if (m_title_label) m_title_label->set_text_color(config->colors.on_surface);
        if (m_app_icon) {
            m_app_icon->invalidate_surface_cache();
            m_app_icon->request_redraw();
        }
        for (const auto& icon : {m_zoom_out_icon, m_zoom_in_icon, m_zoom_fit_icon, m_zoom_native_icon,
                                 m_rotate_left_icon, m_rotate_right_icon,
                                 m_wallpaper_icon, m_copy_path_icon, m_properties_icon}) {
            if (icon) icon->invalidate_cache();
        }
        int rad = std::max(0, config->metrics.corner_radius - 6);
        if (m_app_logo_box) {
            m_app_logo_box->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
            m_app_logo_box->set_corner_radius(rad);
        }
        for (const auto& btn : {m_zoom_out_btn, m_zoom_in_btn, m_zoom_fit_btn, m_zoom_native_btn,
                                m_rotate_left_btn, m_rotate_right_btn,
                                m_wallpaper_btn, m_copy_path_btn, m_properties_btn}) {
            if (btn) btn->set_corner_radius(rad);
        }
        if (m_close_btn) {
            m_close_btn->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
            m_close_btn->set_hover_color(config->colors.surface_variant.with_alpha(0.70f));
            m_close_btn->set_corner_radius(rad);
        }
    }
    load_image();
    if (m_canvas_frame) m_canvas_frame->request_redraw();
}

} // namespace miqu
