#include "settings_app.hpp"
#include "preview_common.hpp"
#include <xkbcommon/xkbcommon-keysyms.h>
#include <iostream>
#include <cmath>

namespace miqu {

namespace {

class PowerIconView : public View {
public:
    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;

        Color col = config->colors.on_surface_variant;
        double cx = bounds.x + bounds.width / 2.0;
        double cy = bounds.y + bounds.height / 2.0 + 0.5;
        double radius = 5.5;

        cairo_save(cr);
        cairo_set_source_rgba(cr, col.r, col.g, col.b, col.a);
        cairo_set_line_width(cr, 1.4);
        cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);

        // Circle arc leaving the top ~70 degrees open
        cairo_arc(cr, cx, cy, radius, -M_PI / 2.0 + 0.65, 3 * M_PI / 2.0 - 0.65);
        cairo_stroke(cr);

        // Vertical line through the top
        cairo_move_to(cr, cx, cy - radius - 1.5);
        cairo_line_to(cr, cx, cy - 0.5);
        cairo_stroke(cr);

        cairo_restore(cr);
    }

    Size measure_size() const override { return Size(28, 28); }
    Size measure_size(int) const override { return Size(28, 28); }
};

} // anonymous namespace

SettingsApp::SettingsApp(std::shared_ptr<AppEngine> engine)
    : m_engine(std::move(engine)) {}

bool SettingsApp::init() {
    if (!m_engine) return false;

    setup_ui();

    m_window = WindowBuilder::create()
        ->title("Settings")
        ->appId("miqusettings")
        ->role(WindowRole::Toplevel)
        ->preferredSize(980, 640)
        ->closeOnEscape(false)
        ->keyboardInteractive(true)
        ->contentView(m_root_layout)
        ->onClose([this]() {
            if (m_engine) m_engine->quit();
        })
        ->onShortcut([this](const KeyPressEvent& ev) -> bool {
            if (!ev.pressed) return false;

            // When text editor is active and focused, let all typing and
            // cursor navigation pass directly to EditText, while Escape cancels editing
            // and Ctrl+S saves and exits editing.
            if (m_miller_view && m_miller_view->is_editor_focused()) {
                if (ev.has_ctrl() && (ev.keysym == XKB_KEY_s || ev.keysym == XKB_KEY_S)) {
                    m_miller_view->save_editing();
                    return true;
                }
                if (ev.keysym == XKB_KEY_Escape) {
                    m_miller_view->cancel_editing();
                    return true;
                }
                return false;
            }

            // Ctrl+F toggles search bar focus from anywhere
            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_f || ev.keysym == XKB_KEY_F)) {
                if (m_search_view) {
                    bool currently_focused = m_search_view->is_focused() || m_search_view->has_focus() ||
                                             (m_search_view->get_edit_text() && m_search_view->get_edit_text()->has_focus());
                    if (currently_focused) {
                        m_search_view->set_focused(false);
                        if (m_window) m_window->clear_focus();
                    } else {
                        m_search_view->set_focused(true);
                        if (m_window) m_window->set_focused_view(m_search_view.get());
                    }
                    if (m_window) m_window->schedule_redraw();
                    return true;
                }
            }

            // Ctrl+Q quits application
            if (ev.has_ctrl() && (ev.keysym == XKB_KEY_q || ev.keysym == XKB_KEY_Q)) {
                if (auto* eng = AppEngine::instance()) {
                    eng->quit(0);
                } else if (m_window) {
                    m_window->request_close();
                }
                return true;
            }

            // Tab / Shift+Tab switches active pillar
            if (ev.keysym == XKB_KEY_Tab || ev.keysym == XKB_KEY_ISO_Left_Tab) {
                if (m_search_view && (m_search_view->is_focused() || m_search_view->has_focus())) {
                    m_search_view->set_focused(false);
                }
                if (m_miller_view) {
                    m_miller_view->cycle_active_pillar(ev.has_shift() || ev.keysym == XKB_KEY_ISO_Left_Tab);
                }
                if (m_window) m_window->schedule_redraw();
                return true;
            }

            if (m_miller_view && m_miller_view->is_preview_content_focused()) {
                if (ev.has_shift() || ev.has_ctrl() || ev.has_alt()) {
                    return false;
                }
                if (ev.keysym == XKB_KEY_Down) {
                    if (m_window && m_window->focus_direction(FocusDirection::Down)) {
                        return true;
                    }
                    m_miller_view->scroll_preview(1.5);
                    return true;
                }
                if (ev.keysym == XKB_KEY_Up) {
                    if (m_window && m_window->focus_direction(FocusDirection::Up)) {
                        return true;
                    }
                    if (m_miller_view->is_preview_scroll_at_top()) {
                        m_miller_view->focus_preview_ribbon();
                    } else {
                        m_miller_view->scroll_preview(-1.5);
                    }
                    return true;
                }
                if (ev.keysym == XKB_KEY_Right) {
                    if (m_window && m_window->focus_direction(FocusDirection::Right)) {
                        return true;
                    }
                }
                if (ev.keysym == XKB_KEY_Left) {
                    if (m_window && m_window->focus_direction(FocusDirection::Left)) {
                        return true;
                    }
                }
                if (ev.keysym == XKB_KEY_Page_Down) {
                    m_miller_view->scroll_preview(8.0);
                    return true;
                }
                if (ev.keysym == XKB_KEY_Page_Up) {
                    m_miller_view->scroll_preview(-8.0);
                    return true;
                }
            } else if (m_miller_view && m_miller_view->is_preview_ribbon_focused()) {
                if (ev.keysym == XKB_KEY_Down) {
                    return m_miller_view->focus_preview_content();
                }
                if (ev.keysym == XKB_KEY_Up) {
                    return true; // Already at top ribbon
                }
                if (ev.keysym == XKB_KEY_Left) {
                    return m_miller_view->focus_prev_ribbon_control();
                }
                if (ev.keysym == XKB_KEY_Right) {
                    return m_miller_view->focus_next_ribbon_control();
                }
            }
            return false;
        })
        ->onKey([this](const KeyPressEvent& ev) {
            handle_key_press(ev);
        })
        ->build();

    if (!m_window) {
        std::cerr << "[miqusettings] Failed to build main window.\n";
        return false;
    }

    m_engine->register_window(m_window);
    sync_theme();
    update_header();
    ensure_active_theme_initialized();

    return true;
}

void SettingsApp::setup_ui() {
    auto config = Config::get();
    if (!config) return;

    m_root_layout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(0)
        ->backgroundColor(Color::transparent())
        ->build();

    constexpr int kToolbarItemH = 28;
    constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
    constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

    // 1. Top Bar (Horizontal header: App Logo + Spacer + Search + Power)
    m_top_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(8)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_top_bar, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    // Corner App Logo Box
    m_app_icon = ImageViewBuilder::create()
        ->source("preferences-system")
        ->targetSize(18)
        ->fitMode(FitMode::Contain)
        ->build();

    m_app_logo_box = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(get_btn_radius(config))
        ->tooltip("Settings")
        ->addView(m_app_icon)
        ->build();
    m_app_icon->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity::Center));
    m_app_logo_box->set_focusable(false);
    m_top_bar->add_view(m_app_logo_box, LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));

    // Flexible Spacer between Logo and Search / Power
    auto spacer = LinearLayoutBuilder::create()->build();
    m_top_bar->add_view(spacer, LayoutParams(0, kToolbarItemH, 1.0f));

    // Search Bar
    m_search_view = SearchViewBuilder::create()
        ->hint("Search")
        ->focused(false)
        ->focusBorder(false)
        ->padding(10, 2)
        ->elevation(0)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->stroke(0, Color::transparent())
        ->onQueryTextListener(
            [this](const std::string& query) {
                if (m_miller_view) {
                    m_miller_view->set_search_query(query);
                }
            },
            [this](const std::string&) {
                if (m_search_view) {
                    m_search_view->set_focused(false);
                }
                if (m_window) {
                    m_window->clear_focus();
                }
                if (m_miller_view) {
                    m_miller_view->navigate_enter();
                }
            }
        )
        ->build();
    m_search_view->set_focused(false);
    m_search_view->set_layout_params(LayoutParams(200, kToolbarItemH, Gravity::CenterVertical));
    m_top_bar->add_view(m_search_view);

    // Power / Close Button
    auto close_icon = std::make_shared<PowerIconView>();
    m_close_btn = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(get_btn_radius(config))
        ->tooltip("Quit Settings")
        ->tooltipShortcut("Ctrl+Q")
        ->addView(close_icon)
        ->build();
    close_icon->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity::Center));
    m_close_btn->set_focusable(false);
    m_close_btn->set_on_click_listener([this]() {
        if (auto* eng = AppEngine::instance()) {
            eng->quit(0);
        } else if (m_window) {
            m_window->request_close();
        }
    });
    m_top_bar->add_view(m_close_btn, LayoutParams(28, kToolbarItemH, Gravity::CenterVertical));

    // Divider separating top bar from MillerView
    auto top_div = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(top_div, LayoutParams(MATCH_PARENT, 1));

    // 2. Main Content: MillerView
    m_miller_view = std::make_shared<MillerView>();
    m_miller_view->init();
    m_miller_view->set_on_state_changed([this]() {
        update_header();
    });

    LayoutParams miller_lp;
    miller_lp.width = static_cast<int>(LayoutDimension::MatchParent);
    miller_lp.height = static_cast<int>(LayoutDimension::MatchParent);
    miller_lp.weight = 1.0f;
    m_root_layout->add_view(m_miller_view, miller_lp);
}

void SettingsApp::sync_theme() {
    auto config = Config::get();
    if (!config) return;

    m_root_layout->set_background_color(Color::transparent());

    if (m_top_bar) {
        m_top_bar->set_background_color(Color::transparent());
    }
    if (m_app_icon) {
        m_app_icon->invalidate_surface_cache();
        m_app_icon->request_redraw();
    }
    if (m_app_logo_box) {
        m_app_logo_box->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_app_logo_box->set_corner_radius(get_btn_radius(config));
    }
    if (m_search_view) {
        m_search_view->set_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_search_view->set_stroke(0, Color::transparent());
    }
    if (m_close_btn) {
        m_close_btn->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
        m_close_btn->set_corner_radius(get_btn_radius(config));
    }

    if (m_miller_view) {
        m_miller_view->sync_theme();
    }

    update_header();
    if (m_window) {
        m_window->schedule_redraw();
    }
}

void SettingsApp::update_header() {
    if (!m_miller_view) return;

    if (m_search_view && !m_miller_view->is_searching() && !m_search_view->get_query().empty()) {
        m_search_view->set_query("");
    }

    if (m_window) {
        m_window->schedule_redraw();
    }
}

void SettingsApp::handle_key_press(const KeyPressEvent& event) {
    if (!event.pressed || !m_miller_view) return;

    // F11: Toggle full-width / standard 3-column view on leaf settings
    if (event.keysym == XKB_KEY_F11) {
        auto item = m_miller_view->get_current_selected_item();
        if (item && !item->is_category) {
            m_miller_view->set_preview_expanded(!m_miller_view->is_preview_expanded());
            return;
        }
    }

    // State 1: Search Mode
    bool is_search_active = m_search_view && (m_search_view->is_focused() || m_search_view->has_focus() ||
                            (m_search_view->get_edit_text() && m_search_view->get_edit_text()->has_focus()));
    if (is_search_active) {
        if (event.keysym == XKB_KEY_Escape) {
            m_search_view->set_focused(false);
            m_search_view->set_query("");
            if (m_miller_view->is_searching()) {
                m_miller_view->set_search_query("");
            }
            if (m_window) m_window->clear_focus();
            return;
        }
        if (event.keysym == XKB_KEY_Up) {
            m_miller_view->navigate_up();
            return;
        }
        if (event.keysym == XKB_KEY_Down) {
            m_miller_view->navigate_down();
            return;
        }
        if (event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
            if (event.is_repeat) return;
            if (m_search_view) {
                m_search_view->set_focused(false);
            }
            if (m_window) {
                m_window->clear_focus();
            }
            m_miller_view->navigate_enter();
            return;
        }
        return;
    }

    // State 2: Detail Mode (Right Pillar Active)
    if (m_miller_view->is_preview_focused()) {
        if (m_miller_view->is_editor_focused()) {
            return;
        }

        // In full-width expanded leaf: Backspace or Escape collapses to 3-pillar mode
        if (m_miller_view->is_preview_expanded()) {
            if (event.keysym == XKB_KEY_BackSpace || event.keysym == XKB_KEY_Escape) {
                m_miller_view->set_preview_expanded(false);
                return;
            }
        }

        // If right pillar is active but no control has focus yet (e.g. empty space clicked)
        if (!m_window || !m_window->get_focused_view() || !m_window->get_focused_view()->has_focus()) {
            if (event.keysym == XKB_KEY_Down || event.keysym == XKB_KEY_Up ||
                event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) {
                if ((event.keysym == XKB_KEY_Return || event.keysym == XKB_KEY_KP_Enter) && event.is_repeat) {
                    return;
                }
                m_miller_view->focus_first_preview_control();
                return;
            }
        }
        return;
    }

    // State 3: List Mode (Left or Middle Pillar Active)
    switch (event.keysym) {
        case XKB_KEY_Up:
            m_miller_view->navigate_up();
            break;

        case XKB_KEY_Down:
            m_miller_view->navigate_down();
            break;

        case XKB_KEY_Return:
        case XKB_KEY_KP_Enter:
            if (event.is_repeat) break;
            m_miller_view->navigate_enter();
            break;

        case XKB_KEY_Escape:
            if (m_miller_view->is_searching() || m_miller_view->is_preview_expanded()) {
                m_miller_view->navigate_back();
            }
            break;

        default:
            break;
    }
}

} // namespace miqu
