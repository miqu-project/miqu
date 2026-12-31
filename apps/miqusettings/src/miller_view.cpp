#include "miller_view.hpp"
#include "preview_common.hpp"
#include "bluetooth_agent.hpp"
#include "bluetooth_backend.hpp"
#include "isolation_backend.hpp"
#include "display_backend.hpp"
#include "plugin_backend.hpp"
#include "apps_backend.hpp"
#include "wifi_backend.hpp"
#include <algorithm>
#include <chrono>
#include <iomanip>
#include <sstream>
#include <filesystem>
#include <cmath>
#include <thread>

namespace fs = std::filesystem;

namespace miqu {

namespace {

class EditSaveIconView : public View {
public:
    explicit EditSaveIconView(std::function<bool()> is_editing)
        : m_is_editing(std::move(is_editing)) {}

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;

        bool editing = m_is_editing ? m_is_editing() : false;
        Color col = editing ? config->colors.primary : config->colors.on_surface_variant;

        double cx = bounds.x + bounds.width / 2.0;
        double cy = bounds.y + bounds.height / 2.0;

        cairo_save(cr);
        cairo_set_source_rgba(cr, col.r, col.g, col.b, col.a);
        cairo_set_line_width(cr, 1.4);
        cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
        cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);

        if (!editing) {
            // Draw clean diagonal pencil/pen (tilted at -45 deg)
            cairo_save(cr);
            cairo_translate(cr, cx, cy);
            cairo_rotate(cr, -M_PI / 4.0);
            double hw = 2.0;
            double top_y = -6.0;
            double body_bottom_y = 3.5;
            double tip_y = 6.5;

            // Pen body & tip outline
            cairo_move_to(cr, -hw, top_y);
            cairo_line_to(cr, hw, top_y);
            cairo_line_to(cr, hw, body_bottom_y);
            cairo_line_to(cr, 0.0, tip_y);
            cairo_line_to(cr, -hw, body_bottom_y);
            cairo_close_path(cr);
            cairo_stroke(cr);

            // Divider separating tip
            cairo_move_to(cr, -hw, body_bottom_y);
            cairo_line_to(cr, hw, body_bottom_y);
            cairo_stroke(cr);

            cairo_restore(cr);
        } else {
            // Draw clean floppy disk / save icon
            double s = 5.5;
            cairo_move_to(cr, cx - s, cy - s);
            cairo_line_to(cr, cx + s - 2.5, cy - s);
            cairo_line_to(cr, cx + s, cy - s + 2.5);
            cairo_line_to(cr, cx + s, cy + s);
            cairo_line_to(cr, cx - s, cy + s);
            cairo_close_path(cr);
            cairo_stroke(cr);

            // Shutter slider at top
            cairo_rectangle(cr, cx - 2.5, cy - s, 4.5, 3.5);
            cairo_stroke(cr);

            // Label area at bottom
            cairo_rectangle(cr, cx - 3.5, cy + 0.5, 7.0, 4.0);
            cairo_stroke(cr);
        }

        cairo_restore(cr);
    }

    Size measure_size() const override { return Size(28, 28); }
    Size measure_size(int) const override { return Size(28, 28); }

private:
    std::function<bool()> m_is_editing;
};

class ExternalLaunchIconView : public View {
public:
    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;

        Color col = config->colors.on_surface_variant;
        double cx = bounds.x + bounds.width / 2.0;
        double cy = bounds.y + bounds.height / 2.0;

        cairo_save(cr);
        cairo_set_source_rgba(cr, col.r, col.g, col.b, col.a);
        cairo_set_line_width(cr, 1.4);
        cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
        cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);

        double x1 = cx - 5.5;
        double y1 = cy - 5.5;
        double x2 = cx + 5.5;
        double y2 = cy + 5.5;
        double gap_x = cx + 0.5;
        double gap_y = cy - 0.5;

        // Box outline with gap at top-right
        cairo_move_to(cr, gap_x, y1);
        cairo_line_to(cr, x1 + 1.5, y1);
        cairo_arc(cr, x1 + 1.5, y1 + 1.5, 1.5, -M_PI / 2.0, M_PI);
        cairo_line_to(cr, x1, y2 - 1.5);
        cairo_arc(cr, x1 + 1.5, y2 - 1.5, 1.5, M_PI, M_PI / 2.0);
        cairo_line_to(cr, x2 - 1.5, y2);
        cairo_arc(cr, x2 - 1.5, y2 - 1.5, 1.5, M_PI / 2.0, 0);
        cairo_line_to(cr, x2, gap_y);
        cairo_stroke(cr);

        // Arrow pointing up-right
        cairo_move_to(cr, cx - 1.0, cy + 1.0);
        cairo_line_to(cr, x2, y1);
        cairo_stroke(cr);

        // Arrowhead at (x2, y1)
        cairo_move_to(cr, x2 - 3.5, y1);
        cairo_line_to(cr, x2, y1);
        cairo_line_to(cr, x2, y1 + 3.5);
        cairo_stroke(cr);

        cairo_restore(cr);
    }

    Size measure_size() const override { return Size(28, 28); }
    Size measure_size(int) const override { return Size(28, 28); }
};

class RibbonRefreshIconView : public View {
public:
    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;

        Color col = config->colors.on_surface_variant;
        double cx = bounds.x + bounds.width / 2.0;
        double cy = bounds.y + bounds.height / 2.0;
        double r = 5.2;

        cairo_save(cr);
        cairo_set_source_rgba(cr, col.r, col.g, col.b, col.a);
        cairo_set_line_width(cr, 1.4);
        cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
        cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);

        // Circular arc leaving gap at top-right
        double start_angle = -M_PI / 2.0 + 0.7;
        double end_angle = 3 * M_PI / 2.0 - 0.7;
        cairo_arc(cr, cx, cy, r, start_angle, end_angle);
        cairo_stroke(cr);

        // Arrowhead at end of arc
        double ax = cx + r * std::cos(end_angle);
        double ay = cy + r * std::sin(end_angle);
        cairo_move_to(cr, ax - 1.0, ay - 3.5);
        cairo_line_to(cr, ax, ay);
        cairo_line_to(cr, ax + 3.5, ay - 0.5);
        cairo_stroke(cr);

        cairo_restore(cr);
    }

    Size measure_size() const override { return Size(28, 28); }
    Size measure_size(int) const override { return Size(28, 28); }
};

class RibbonExpandToggleIconView : public View {
public:
    explicit RibbonExpandToggleIconView(std::function<bool()> is_expanded)
        : m_is_expanded(std::move(is_expanded)) {}

    void draw(cairo_t* cr, const Rect& bounds) override {
        if (!cr || bounds.width <= 0 || bounds.height <= 0) return;
        auto config = Config::get();
        if (!config) return;

        bool expanded = m_is_expanded ? m_is_expanded() : false;
        Color col = config->colors.on_surface_variant;
        double cx = bounds.x + bounds.width / 2.0;
        double cy = bounds.y + bounds.height / 2.0;

        cairo_save(cr);
        cairo_set_source_rgba(cr, col.r, col.g, col.b, col.a);
        cairo_set_line_width(cr, 1.4);
        cairo_set_line_cap(cr, CAIRO_LINE_CAP_ROUND);
        cairo_set_line_join(cr, CAIRO_LINE_JOIN_ROUND);

        if (!expanded) {
            // Expand: two diagonal corner arrows pointing outward (top-right & bottom-left)
            // Top-right arrow
            cairo_move_to(cr, cx + 0.5, cy - 0.5);
            cairo_line_to(cr, cx + 5.5, cy - 5.5);
            cairo_move_to(cr, cx + 2.5, cy - 5.5);
            cairo_line_to(cr, cx + 5.5, cy - 5.5);
            cairo_line_to(cr, cx + 5.5, cy - 2.5);

            // Bottom-left arrow
            cairo_move_to(cr, cx - 0.5, cy + 0.5);
            cairo_line_to(cr, cx - 5.5, cy + 5.5);
            cairo_move_to(cr, cx - 2.5, cy + 5.5);
            cairo_line_to(cr, cx - 5.5, cy + 5.5);
            cairo_line_to(cr, cx - 5.5, cy + 2.5);
            cairo_stroke(cr);
        } else {
            // Collapse: two diagonal arrows pointing inward
            // Top-right pointing inward
            cairo_move_to(cr, cx + 5.5, cy - 5.5);
            cairo_line_to(cr, cx + 1.2, cy - 1.2);
            cairo_move_to(cr, cx + 4.2, cy - 1.2);
            cairo_line_to(cr, cx + 1.2, cy - 1.2);
            cairo_line_to(cr, cx + 1.2, cy - 4.2);

            // Bottom-left pointing inward
            cairo_move_to(cr, cx - 5.5, cy + 5.5);
            cairo_line_to(cr, cx - 1.2, cy + 1.2);
            cairo_move_to(cr, cx - 4.2, cy + 1.2);
            cairo_line_to(cr, cx - 1.2, cy + 1.2);
            cairo_line_to(cr, cx - 1.2, cy + 4.2);
            cairo_stroke(cr);
        }

        cairo_restore(cr);
    }

    Size measure_size() const override { return Size(28, 28); }
    Size measure_size(int) const override { return Size(28, 28); }

private:
    std::function<bool()> m_is_expanded;
};

} // anonymous namespace

constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);

MillerView::MillerView() : LinearLayout(Orientation::Horizontal) {}

MillerView::~MillerView() {
    if (m_alive) *m_alive = false;
    if (m_bt_agent) {
        m_bt_agent->stop();
        m_bt_agent.reset();
    }
}

bool MillerView::check_and_update_click_debounce() {
    auto now = std::chrono::steady_clock::now();
    uint64_t now_ms = std::chrono::duration_cast<std::chrono::milliseconds>(now.time_since_epoch()).count();
    constexpr uint64_t DEBOUNCE_THRESHOLD_MS = 250;
    if (m_last_click_time_ms > 0 && (now_ms - m_last_click_time_ms) < DEBOUNCE_THRESHOLD_MS) {
        return false;
    }
    m_last_click_time_ms = now_ms;
    return true;
}

void MillerView::execute_sibling_swap(const std::shared_ptr<SettingItem>& item, size_t index) {
    if (!item || !item->is_category) return;

    auto cur_item = get_current_selected_item();
    if (auto cfg = get_config_file_cfg(cur_item); cfg && cfg->is_editing) {
        cfg->raw_content = std::move(cfg->edit_backup_content);
        cfg->edit_backup_content.clear();
        cfg->is_editing = false;
    }

    if (!m_search_query.empty()) {
        m_search_query.clear();
        m_search_results.clear();
    } else if (!m_path.empty() && m_path.back() == item) {
        return;
    }

    m_left_index = static_cast<int>(index);
    m_path = { item };
    if (m_preview_expanded) {
        set_preview_expanded(false);
    }
    m_current_index = 0;
    m_active_pillar = ActivePillar::Left;
    if (m_window) {
        m_window->clear_focus();
    }
    rebuild_columns();
    notify_state_changed();
}

void MillerView::handle_parent_item_click(size_t idx) {
    if (!check_and_update_click_debounce()) return;
    if (idx >= m_root_tree.size()) return;
    execute_sibling_swap(m_root_tree[idx], idx);
}

void MillerView::init() {
    m_root_tree = SettingsModel::build_default_tree();
    if (!m_root_tree.empty()) {
        m_path = { m_root_tree[0] };
        m_left_index = 0;
        m_current_index = 0;
    }

    set_orientation(Orientation::Horizontal);
    set_padding(12, 0, 12, 12);
    set_divider_spacing(10);
    set_background_color(Color::transparent());

    auto config = Config::get();
    int inner_rad = config ? get_inner_radius(config) : 8;

    constexpr int kRibbonItemH = 28;
    int btn_rad = config ? get_btn_radius(config) : 6;
    Color on_surface_var = config ? config->colors.on_surface_variant : Color(1.0f, 1.0f, 1.0f, 1.0f);
    Color outline_col = config ? config->colors.outline.with_alpha(0.20f) : Color(1.0f, 1.0f, 1.0f, 0.20f);

    // 1. Column 1: Left Pillar - Main Categories (wrap content)
    m_parent_pillar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(4)
        ->padding(0, 0, 0, 10)
        ->backgroundColor(Color::transparent())
        ->build();

    m_parent_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(12, 5, 12, 5)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();

    m_parent_header_title = TextViewBuilder::create()
        ->text("Categories")
        ->caption(true)
        ->textColor(on_surface_var)
        ->ellipsize(true)
        ->verticalAlignment(TextVerticalAlignment::Center)
        ->build();
    m_parent_header_title->set_bold(true);

    m_parent_header->add_view(m_parent_header_title, LayoutParams(MATCH_PARENT, kRibbonItemH, 1.0f));
    m_parent_pillar->add_view(m_parent_header, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_parent_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(outline_col)
        ->build();
    m_parent_divider->set_margin(10, 0, 10, 0);
    m_parent_pillar->add_view(m_parent_divider, LayoutParams(MATCH_PARENT, 1));

    m_parent_list = ListViewBuilder::create()
        ->itemHeight(40)
        ->spacing(4)
        ->itemCornerRadius(inner_rad)
        ->scrollbar(false)
        ->wrapContentItems(false)
        ->build();
    m_parent_list->set_focusable(false);
    m_parent_list->set_draw_focus_ring(false);
    m_parent_list->set_keyboard_navigation_enabled(false);
    m_parent_list->set_margin(10, 0, 10, 0);
    m_parent_list->set_on_item_click_listener([this](size_t idx, std::shared_ptr<View>) {
        handle_parent_item_click(idx);
    });
    m_parent_pillar->add_view(m_parent_list, LayoutParams(WRAP_CONTENT, MATCH_PARENT, 1.0f));
    add_view(m_parent_pillar, LayoutParams(WRAP_CONTENT, MATCH_PARENT));

    // 2. Column 2: Middle Pillar - Category Items / Search Results (wrap content)
    m_current_pillar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(4)
        ->padding(0, 0, 0, 10)
        ->backgroundColor(Color::transparent())
        ->build();

    m_current_header = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(12, 5, 12, 5)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();

    m_current_header_title = TextViewBuilder::create()
        ->text(!m_path.empty() ? m_path.back()->title : "Settings")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->verticalAlignment(TextVerticalAlignment::Center)
        ->build();
    m_current_header_title->set_bold(true);

    m_current_header->add_view(m_current_header_title, LayoutParams(MATCH_PARENT, kRibbonItemH, 1.0f));
    m_current_pillar->add_view(m_current_header, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_current_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.20f))
        ->build();
    m_current_divider->set_margin(10, 0, 10, 0);
    m_current_pillar->add_view(m_current_divider, LayoutParams(MATCH_PARENT, 1));

    m_empty_search_box = create_empty_search_box(config);
    m_empty_search_box->set_visibility(Visibility::Gone);
    m_empty_search_box->set_margin(10, 0, 10, 0);
    m_current_pillar->add_view(m_empty_search_box, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    m_current_list = ListViewBuilder::create()
        ->itemHeight(40)
        ->spacing(4)
        ->itemCornerRadius(inner_rad)
        ->scrollbar(false)
        ->wrapContentItems(false)
        ->build();
    m_current_list->set_focusable(false);
    m_current_list->set_draw_focus_ring(false);
    m_current_list->set_keyboard_navigation_enabled(false);
    m_current_list->set_margin(10, 0, 10, 0);
    m_current_list->set_on_item_click_listener([this](size_t idx, std::shared_ptr<View>) {
        if (!check_and_update_click_debounce()) return;
        int clicked_idx = static_cast<int>(idx);
        if (clicked_idx != m_current_index) {
            auto cur_item = get_current_selected_item();
            if (auto cfg = get_config_file_cfg(cur_item); cfg && cfg->is_editing) {
                cfg->raw_content = std::move(cfg->edit_backup_content);
                cfg->edit_backup_content.clear();
                cfg->is_editing = false;
            }
            if (m_preview_expanded) {
                set_preview_expanded(false);
            }
            m_current_index = clicked_idx;
            m_active_pillar = ActivePillar::Middle;
            if (m_window) {
                m_window->clear_focus();
            }
            m_current_list->set_selected_index(m_current_index);
            rebuild_preview_column();
            notify_state_changed();
        } else {
            // Already selected item clicked again: stay in Middle pillar without auto transfer
            if (m_active_pillar != ActivePillar::Middle) {
                set_active_pillar(ActivePillar::Middle);
            }
        }
    });
    m_current_pillar->add_view(m_current_list, LayoutParams(WRAP_CONTENT, 0, 1.0f));
    add_view(m_current_pillar, LayoutParams(WRAP_CONTENT, MATCH_PARENT));

    // 3. Column 3: Preview (Right) Pillar Container (weight 1.0f)
    m_preview_pillar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(4)
        ->padding(0, 0, 0, 10)
        ->backgroundColor(Color::transparent())
        ->build();

    // 3a. Header Ribbon for Interactive Pillar
    m_preview_ribbon = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::CenterVertical)
        ->padding(12, 5, 12, 5)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();

    // Refresh specifications button
    m_preview_refresh_icon = std::make_shared<RibbonRefreshIconView>();
    m_preview_refresh_btn = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip("Refresh specifications")
        ->addView(m_preview_refresh_icon)
        ->build();
    m_preview_refresh_icon->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity::Center));
    m_preview_refresh_btn->set_on_click_listener([this]() {
        if (!check_and_update_click_debounce()) return;
        rebuild_preview_column();
    });
    m_preview_refresh_btn->set_focusable(true);

    // Expand / Collapse full width toggle button
    m_preview_toggle_icon = std::make_shared<RibbonExpandToggleIconView>([this]() {
        return m_preview_expanded;
    });
    m_preview_toggle_btn = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip("Expand full width")
        ->addView(m_preview_toggle_icon)
        ->build();
    m_preview_toggle_icon->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity::Center));
    m_preview_toggle_btn->set_on_click_listener([this]() {
        if (!check_and_update_click_debounce()) return;
        set_preview_expanded(!m_preview_expanded);
    });
    m_preview_toggle_btn->set_focusable(true);

    // Edit (Pen) / Save morphing button in ribbon
    m_preview_edit_icon = std::make_shared<EditSaveIconView>([this]() {
        auto item = get_current_selected_item();
        auto cfg = get_config_file_cfg(item);
        return item && cfg && cfg->is_editing;
    });
    m_preview_edit_btn = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip("Edit configuration (pen)")
        ->addView(m_preview_edit_icon)
        ->build();
    m_preview_edit_icon->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity::Center));
    m_preview_edit_btn->set_on_click_listener([this]() {
        if (!check_and_update_click_debounce()) return;
        auto item = get_current_selected_item();
        auto cfg = get_config_file_cfg(item);
        if (item && cfg) {
            if (!cfg->is_editing) {
                cfg->edit_backup_content = cfg->raw_content;
                cfg->is_editing = true;
                item->last_action_message.clear();
                update_preview_ribbon();
                rebuild_preview_column();
            } else {
                save_editing();
            }
        }
    });
    m_preview_edit_btn->set_focusable(true);

    // Open in external editor / Open With button
    m_preview_open_icon = std::make_shared<ExternalLaunchIconView>();
    m_preview_open_btn = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip("Open with external application...")
        ->addView(m_preview_open_icon)
        ->build();
    m_preview_open_icon->set_layout_params(LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity::Center));
    m_preview_open_btn->set_on_click_listener([this]() {
        if (!check_and_update_click_debounce()) return;
        auto item = get_current_selected_item();
        auto cfg = get_config_file_cfg(item);
        if (!item || !cfg || cfg->file_path.empty()) return;
        m_open_with_menu = FileOpener::build_open_with_menu(cfg->file_path);
        if (m_open_with_menu) {
            m_open_with_menu->show_as_dropdown(m_preview_open_btn, PopupGravity::BottomStart, 0, 4);
        }
    });
    m_preview_open_btn->set_focusable(true);

    m_preview_title = TextViewBuilder::create()
        ->text("")
        ->caption(true)
        ->textColor(config->colors.on_surface_variant)
        ->ellipsize(true)
        ->verticalAlignment(TextVerticalAlignment::Center)
        ->build();
    m_preview_title->set_bold(true);

    LayoutParams title_params(0, kRibbonItemH, 1.0f);
    title_params.gravity = Gravity::CenterVertical;
    m_preview_ribbon->add_view(m_preview_title, title_params);
    m_preview_ribbon->add_view(m_preview_edit_btn, LayoutParams(kRibbonItemH, kRibbonItemH, Gravity::CenterVertical));
    m_preview_ribbon->add_view(m_preview_open_btn, LayoutParams(kRibbonItemH, kRibbonItemH, Gravity::CenterVertical));
    m_preview_ribbon->add_view(m_preview_refresh_btn, LayoutParams(kRibbonItemH, kRibbonItemH, Gravity::CenterVertical));
    m_preview_ribbon->add_view(m_preview_toggle_btn, LayoutParams(kRibbonItemH, kRibbonItemH, Gravity::CenterVertical));
    m_preview_pillar->add_view(m_preview_ribbon, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    m_preview_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(config->colors.outline.with_alpha(0.20f))
        ->build();
    m_preview_divider->set_margin(10, 0, 10, 0);
    m_preview_pillar->add_view(m_preview_divider, LayoutParams(MATCH_PARENT, 1));

    // 3b. Category Overview ListView
    m_category_list = ListViewBuilder::create()
        ->itemHeight(40)
        ->spacing(4)
        ->itemCornerRadius(inner_rad)
        ->scrollbar(false)
        ->build();
    m_category_list->set_focusable(false);
    m_category_list->set_draw_focus_ring(false);
    m_category_list->set_selectable(false);
    m_category_list->set_keyboard_navigation_enabled(false);
    m_category_list->set_margin(10, 0, 10, 0);
    m_category_list->set_on_item_click_listener([this](size_t idx, std::shared_ptr<View>) {
        if (!check_and_update_click_debounce()) return;
        auto item = get_current_selected_item();
        if (!item || !item->is_category) return;

        item->ensure_children();
        if (idx >= item->children.size()) return;

        if (!m_search_query.empty()) {
            m_search_query.clear();
            m_search_results.clear();
        }

        m_path = { item };
        m_current_index = static_cast<int>(idx);
        m_active_pillar = ActivePillar::Middle;
        if (m_window) {
            m_window->clear_focus();
        }
        rebuild_columns();
        notify_state_changed();
    });
    m_preview_pillar->add_view(m_category_list, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    // 3c. Scrollable Interactive Cards Container
    m_preview_layout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->spacing(10)
        ->padding(14, 4, 14, 14)
        ->backgroundColor(Color::transparent())
        ->build();

    m_preview_scroll = ScrollViewBuilder::create()
        ->contentView(m_preview_layout)
        ->scrollbar(true)
        ->build();

    m_preview_pillar->add_view(m_preview_scroll, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));
    add_view(m_preview_pillar, LayoutParams(MATCH_PARENT, MATCH_PARENT, 1.0f));

    sync_theme();
}

void MillerView::sync_theme() {
    auto config = Config::get();
    if (config) {
        if (m_preview_toggle_btn) {
            m_preview_toggle_btn->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
        }
        if (m_preview_toggle_icon) {
            m_preview_toggle_icon->request_redraw();
        }
        if (m_preview_refresh_btn) {
            m_preview_refresh_btn->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
        }
        if (m_preview_refresh_icon) {
            m_preview_refresh_icon->request_redraw();
        }
        if (m_preview_open_btn) {
            m_preview_open_btn->set_card_background_color(config->colors.surface_variant.with_alpha(0.35f));
        }
        if (m_preview_open_icon) {
            m_preview_open_icon->request_redraw();
        }
        if (m_preview_edit_btn) {
            auto item = get_current_selected_item();
            auto cfg = get_config_file_cfg(item);
            bool editing = item && cfg && cfg->is_editing;
            m_preview_edit_btn->set_card_background_color(editing ? config->colors.primary.with_alpha(0.35f)
                                                                  : config->colors.surface_variant.with_alpha(0.35f));
            if (m_preview_edit_icon) {
                m_preview_edit_icon->request_redraw();
            }
        }
        Color div_col = config->colors.outline.with_alpha(0.20f);
        if (m_parent_divider) m_parent_divider->set_color(div_col);
        if (m_current_divider) m_current_divider->set_color(div_col);
        if (m_preview_divider) m_preview_divider->set_color(div_col);
        if (m_parent_header_title) {
            m_parent_header_title->set_text_color(config->colors.on_surface_variant);
        }
        if (m_current_header_title) {
            m_current_header_title->set_text_color(config->colors.on_surface_variant);
        }
        if (m_preview_title) {
            m_preview_title->set_text_color(config->colors.on_surface_variant);
        }
    }
    m_displayed_parent_items.clear();
    m_displayed_current_items.clear();
    m_displayed_category_items.clear();
    update_preview_ribbon();
    update_pillar_styles();
    rebuild_parent_column();
    rebuild_current_column();
    rebuild_preview_column();
    request_redraw();
}

void MillerView::update_pillar_styles() {
    auto config = Config::get();
    if (!config) return;

    int radius = get_card_radius(config);
    Color active_border = config->colors.primary.with_alpha(0.55f);

    // 1. Column 1: Left Pillar (Main Categories)
    if (m_parent_pillar) {
        m_parent_pillar->set_corner_radius(radius);
        bool show_border = (m_active_pillar == ActivePillar::Left) && !m_preview_expanded;
        m_parent_pillar->set_stroke(show_border ? 1 : 0, show_border ? active_border : Color::transparent());
        m_parent_pillar->set_background_color(Color::transparent());
    }

    // 2. Column 2: Middle Pillar (Category Items / Search Results)
    if (m_current_pillar) {
        m_current_pillar->set_corner_radius(radius);
        bool show_border = (m_active_pillar == ActivePillar::Middle) && !m_preview_expanded;
        m_current_pillar->set_stroke(show_border ? 1 : 0, show_border ? active_border : Color::transparent());
        m_current_pillar->set_background_color(Color::transparent());
    }

    // 3. Column 3: Right (Preview) Pillar Container
    if (m_preview_pillar) {
        m_preview_pillar->set_corner_radius(radius);
        bool show_border = (m_active_pillar == ActivePillar::Right) && !m_preview_expanded;
        m_preview_pillar->set_stroke(show_border ? 1 : 0, show_border ? active_border : Color::transparent());
        m_preview_pillar->set_background_color(Color::transparent());
    }
}

void MillerView::update_preview_ribbon() {
    if (!m_preview_ribbon) return;

    auto config = Config::get();
    auto item = get_current_selected_item();

    m_preview_ribbon->set_visibility(Visibility::Visible);
    if (m_preview_divider) {
        m_preview_divider->set_visibility(Visibility::Visible);
    }

    if (m_preview_title) {
        std::string title_str = item ? item->title : "";
        if (item && (item->id == "ws_wallpaper" || item->is_wallpaper)) {
            title_str = "Wallpaper";
        } else if (item && (item->id == "ws_icon_packs" || item->is_icon_packs)) {
            title_str = "Icon Packs";
        } else if (item && (item->id == "ws_cursor" || item->is_cursor)) {
            title_str = "Cursor";
        } else if (item && (item->id == "ws_gaps_border" || item->is_gaps_border)) {
            title_str = "Window Gaps and Border";
        } else if (item && (item->id == "ws_login_screen" || item->is_login_screen)) {
            title_str = "Login Screen";
        } else if (item && item->is_plugin) {
            title_str = !item->plugin_info.display_name.empty() ? item->plugin_info.display_name : item->title;
        } else if (item && get_config_file_cfg(item)) {
            title_str = item->title;
            if (!item->last_action_message.empty()) {
                title_str += " (" + item->last_action_message + ")";
            }
        }
        m_preview_title->set_text(title_str);
        if (config) {
            m_preview_title->set_text_color(config->colors.on_surface_variant);
        }
    }

    bool is_leaf = item && !item->is_category;

    auto config_file_cfg = is_leaf ? get_config_file_cfg(item) : nullptr;
    bool is_config_file = (config_file_cfg != nullptr);
    if (m_preview_edit_btn) {
        m_preview_edit_btn->set_visibility(is_config_file ? Visibility::Visible : Visibility::Gone);
        if (is_config_file && config_file_cfg) {
            bool editing = config_file_cfg->is_editing;
            if (config) {
                m_preview_edit_btn->set_card_background_color(editing ? config->colors.primary.with_alpha(0.35f)
                                                                      : config->colors.surface_variant.with_alpha(0.35f));
            }
            m_preview_edit_btn->set_tooltip(editing ? "Save configuration (Ctrl+S)" : "Edit configuration (pen)");
            if (m_preview_edit_icon) {
                m_preview_edit_icon->request_redraw();
            }
        }
    }
    bool has_config_file = is_config_file && config_file_cfg && !config_file_cfg->file_path.empty();
    if (m_preview_open_btn) {
        m_preview_open_btn->set_visibility(has_config_file ? Visibility::Visible : Visibility::Gone);
        if (m_preview_open_icon) {
            m_preview_open_icon->request_redraw();
        }
    }
    if (m_preview_open_with_btn) {
        m_preview_open_with_btn->set_visibility(Visibility::Gone);
    }

    bool is_spec = is_leaf && (item->is_hardware_spec || item->id.rfind("spec_", 0) == 0);
    if (m_preview_refresh_btn) {
        m_preview_refresh_btn->set_visibility(is_spec ? Visibility::Visible : Visibility::Gone);
        if (m_preview_refresh_icon) {
            m_preview_refresh_icon->request_redraw();
        }
    }

    if (m_preview_toggle_btn) {
        m_preview_toggle_btn->set_visibility(is_leaf ? Visibility::Visible : Visibility::Gone);
        m_preview_toggle_btn->set_tooltip(m_preview_expanded ? "Collapse to 3 pillars" : "Expand full width");
        m_preview_toggle_btn->set_tooltip_shortcut(m_preview_expanded ? "Esc" : "");
    }
    if (m_preview_toggle_icon) {
        m_preview_toggle_icon->request_redraw();
    }
}

bool MillerView::on_key(const KeyPressEvent& event) {
    if (event.pressed && event.has_ctrl() && (event.keysym == XKB_KEY_s || event.keysym == XKB_KEY_S)) {
        auto item = get_current_selected_item();
        auto cfg = get_config_file_cfg(item);
        if (item && cfg && cfg->is_editing) {
            save_editing();
            return true;
        }
    }
    if (event.pressed && event.keysym == XKB_KEY_space && m_active_pillar == ActivePillar::Middle) {
        auto cur = get_current_selected_item();
        if (cur && cur->is_show_system_toggle) {
            if (!event.is_repeat) {
                set_show_system_apps(!m_show_system_apps);
            }
            return true;
        }
        if (cur && cur->id == "net_wifi") {
            if (!event.is_repeat) {
                set_wifi_enabled(cur, !cur->switch_val);
            }
            return true;
        }
        if (cur && cur->id == "net_bluetooth") {
            if (!event.is_repeat) {
                set_bluetooth_enabled(cur, !cur->switch_val);
            }
            return true;
        }
        if (cur && cur->id == "net_airplane") {
            if (!event.is_repeat) {
                set_airplane_enabled(cur, !cur->switch_val);
            }
            return true;
        }
        if (cur && cur->id == "net_isolation") {
            if (!event.is_repeat) {
                set_isolation_enabled(cur, !cur->switch_val);
            }
            return true;
        }
        if (cur && cur->is_display_nightlight) {
            if (!event.is_repeat) {
                set_nightlight_enabled(cur, !cur->nightlight_cfg.enabled);
            }
            return true;
        }
        if (cur && cur->is_plugin && !cur->plugin_info.path.empty()) {
            if (!event.is_repeat) {
                set_plugin_enabled(cur, !cur->plugin_info.is_active);
            }
            return true;
        }
    }
    return false;
}

void MillerView::set_active_pillar(ActivePillar pillar) {
    if (m_preview_expanded) {
        pillar = ActivePillar::Right;
    }
    if (m_active_pillar == pillar) return;
    m_active_pillar = pillar;
    if (m_active_pillar != ActivePillar::Right) {
        if (m_window) {
            m_window->clear_focus();
        }
    } else {
        auto focused = m_window ? m_window->get_focused_view() : nullptr;
        if (!focused || !focused->has_focus()) {
            focus_first_preview_control();
        }
    }
    update_pillar_styles();
    notify_state_changed();
}

void MillerView::cycle_active_pillar(bool reverse) {
    if (m_preview_expanded) {
        set_active_pillar(ActivePillar::Right);
        return;
    }
    ActivePillar next = m_active_pillar;
    if (!reverse) {
        if (m_active_pillar == ActivePillar::Left) next = ActivePillar::Middle;
        else if (m_active_pillar == ActivePillar::Middle) next = ActivePillar::Right;
        else next = ActivePillar::Left;
    } else {
        if (m_active_pillar == ActivePillar::Left) next = ActivePillar::Right;
        else if (m_active_pillar == ActivePillar::Middle) next = ActivePillar::Left;
        else next = ActivePillar::Middle;
    }
    set_active_pillar(next);
}

void MillerView::set_preview_focused(bool focused) {
    set_active_pillar(focused ? ActivePillar::Right : ActivePillar::Middle);
}

void MillerView::set_preview_expanded(bool expanded) {
    if (m_preview_expanded == expanded) return;
    m_preview_expanded = expanded;

    update_parent_pillar_visibility();
    if (m_current_pillar) {
        m_current_pillar->set_visibility(m_preview_expanded ? Visibility::Gone : Visibility::Visible);
    }

    set_active_pillar(ActivePillar::Right);

    update_preview_ribbon();
    update_pillar_styles();
    request_redraw();
    notify_state_changed();
}

bool MillerView::on_mouse_move(int lx, int ly, const Rect& bounds) {
    m_last_mouse_x = lx;
    m_last_mouse_y = ly;
    return LinearLayout::on_mouse_move(lx, ly, bounds);
}

bool MillerView::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!is_visible() || !is_enabled()) return false;

    m_last_mouse_x = lx;
    m_last_mouse_y = ly;

    if (button == MouseButton::Left && pressed) {
        Point pt(lx, ly);
        if (m_preview_pillar && m_preview_pillar->is_visible() && m_preview_pillar->get_bounds().contains(pt)) {
            set_active_pillar(ActivePillar::Right);
        } else if (m_current_pillar && m_current_pillar->is_visible() && m_current_pillar->get_bounds().contains(pt)) {
            set_active_pillar(ActivePillar::Middle);
        } else if (m_parent_pillar && m_parent_pillar->is_visible() && m_parent_pillar->get_bounds().contains(pt)) {
            set_active_pillar(ActivePillar::Left);
        }
    }

    return LinearLayout::on_mouse_button(lx, ly, button, pressed, bounds);
}

bool MillerView::on_scroll(double delta, uint32_t axis_source) {
    if (!is_visible() || !is_enabled()) return false;
    Point pt(m_last_mouse_x, m_last_mouse_y);
    if (m_window && m_window->is_pointer_inside()) {
        pt = Point(static_cast<int>(m_window->get_last_pointer_x()), static_cast<int>(m_window->get_last_pointer_y()));
    }

    if (m_preview_pillar && m_preview_pillar->get_bounds().contains(pt)) {
        if (m_category_list && m_category_list->is_visible()) return m_category_list->on_scroll(delta, axis_source);
        if (m_preview_scroll && m_preview_scroll->is_visible()) return m_preview_scroll->on_scroll(delta, axis_source);
        return false;
    }

    if (m_current_pillar && m_current_pillar->get_bounds().contains(pt)) {
        return m_current_list && m_current_list->is_visible() && m_current_list->on_scroll(delta, axis_source);
    }
    if (m_parent_pillar && m_parent_pillar->get_bounds().contains(pt)) {
        return m_parent_list && m_parent_list->is_visible() && m_parent_list->on_scroll(delta, axis_source);
    }

    // Fallback: if pointer is not inside any pillar, scroll based on active pillar
    if (m_active_pillar == ActivePillar::Right) {
        if (m_category_list && m_category_list->is_visible()) return m_category_list->on_scroll(delta, axis_source);
        if (m_preview_scroll && m_preview_scroll->is_visible()) return m_preview_scroll->on_scroll(delta, axis_source);
    } else if (m_active_pillar == ActivePillar::Middle) {
        if (m_current_list && m_current_list->is_visible()) return m_current_list->on_scroll(delta, axis_source);
    } else if (m_active_pillar == ActivePillar::Left) {
        if (m_parent_list && m_parent_list->is_visible()) return m_parent_list->on_scroll(delta, axis_source);
    }

    return false;
}

bool MillerView::on_scroll_2d(double dx, double dy, uint32_t axis_source) {
    (void)dx;
    return on_scroll(dy, axis_source);
}

bool MillerView::on_scroll_stop(uint32_t axis_source) {
    if (!is_visible() || !is_enabled()) return false;
    bool handled = false;
    if (m_category_list && m_category_list->is_visible() && m_category_list->on_scroll_stop(axis_source)) handled = true;
    if (m_preview_scroll && m_preview_scroll->is_visible() && m_preview_scroll->on_scroll_stop(axis_source)) handled = true;
    if (m_current_list && m_current_list->is_visible() && m_current_list->on_scroll_stop(axis_source)) handled = true;
    if (m_parent_list && m_parent_list->is_visible() && m_parent_list->on_scroll_stop(axis_source)) handled = true;
    if (LinearLayout::on_scroll_stop(axis_source)) handled = true;
    return handled;
}

const std::vector<std::shared_ptr<SettingItem>>& MillerView::get_current_list() const {
    if (!m_search_query.empty()) {
        return m_search_results;
    }
    if (m_path.empty()) {
        return m_root_tree;
    }
    m_path.back()->ensure_children();
    if (is_apps_view()) {
        return m_combined_apps;
    }
    return m_path.back()->children;
}

std::shared_ptr<SettingItem> MillerView::get_current_selected_item() const {
    const auto& list = get_current_list();
    if (list.empty()) return nullptr;
    int idx = std::clamp(m_current_index, 0, static_cast<int>(list.size()) - 1);
    return list[idx];
}

void MillerView::notify_state_changed() {
    update_pillar_styles();
    if (m_on_state_changed) {
        m_on_state_changed();
    }
    request_redraw();
}

void MillerView::rebuild_columns() {
    update_pillar_styles();
    rebuild_parent_column();
    rebuild_current_column();
    rebuild_preview_column();
    request_redraw();
}

void MillerView::update_parent_pillar_visibility() {
    if (!m_parent_pillar) return;
    m_parent_pillar->set_visibility(m_preview_expanded ? Visibility::Gone : Visibility::Visible);
}

std::shared_ptr<View> MillerView::create_empty_search_box(const std::shared_ptr<Config>& config) {
    auto empty_box = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->gravity(Gravity::Center)
        ->padding(16, 32)
        ->spacing(8)
        ->build();

    auto empty_icon = ImageViewBuilder::create()
        ->source("system-search")
        ->targetSize(40)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->alpha(0.5f)
        ->build();
    empty_box->add_view(empty_icon, LayoutParams(40, 40, Gravity::CenterHorizontal));

    auto empty_text = TextViewBuilder::create()
        ->text("No settings found")
        ->build();
    empty_box->add_view(empty_text);

    auto empty_hint = TextViewBuilder::create()
        ->text("No matches for \"" + m_search_query + "\"")
        ->caption(true)
        ->muted()
        ->build();
    empty_box->add_view(empty_hint);

    return empty_box;
}

std::shared_ptr<View> MillerView::create_list_row_item(const std::shared_ptr<SettingItem>& item,
                                                        const std::shared_ptr<Config>& config) {
    auto item_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 0)
        ->spacing(10)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();

    auto icon_view = ImageViewBuilder::create()
        ->source(item->icon.empty() ? "preferences-system" : item->icon)
        ->targetSize(20)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();
    item_row->add_view(icon_view, LayoutParams(20, 20, Gravity::CenterVertical));

    auto title_view = TextViewBuilder::create()
        ->text(item->title)
        ->ellipsize(true)
        ->build();
    item_row->add_view(title_view, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1.0f));

    if (item->is_show_system_toggle) {
        item_row->set_layout_params(LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        auto sw = SwitchBuilder::create()
            ->checked(m_show_system_apps)
            ->onCheckedChanged([this](bool val) {
                if (m_show_system_apps != val) {
                    m_current_index = 0;
                }
                set_show_system_apps(val);
            })
            ->build();
        sw->set_focusable(false);
        m_show_system_switch = sw;
        item_row->add_view(sw, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));
    } else if (item->id == "net_wifi" || item->id == "net_bluetooth" || item->id == "net_airplane" ||
               item->id == "net_isolation" || item->is_display_nightlight ||
               (item->is_plugin && !item->plugin_info.path.empty())) {
        item_row->set_layout_params(LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        bool initial_checked = false;
        if (item->id == "net_wifi") {
            initial_checked = item->switch_val;
        } else if (item->id == "net_bluetooth") {
            if (BluetoothBackend::is_bluetooth_installed() && BluetoothBackend::is_bluetooth_available() &&
                item->last_action_message.find("Turning") == std::string::npos) {
                BluetoothBackend::sync_item_state(item);
            }
            initial_checked = item->switch_val;
        } else if (item->id == "net_airplane") {
            ConnectivityIsolationBackend::sync_airplane_state(item);
            initial_checked = item->switch_val;
        } else if (item->id == "net_isolation") {
            ConnectivityIsolationBackend::sync_isolation_state(item);
            initial_checked = item->switch_val;
        } else if (item->is_display_nightlight) {
            if (DisplayBackend::is_available()) {
                DisplayBackend::sync_nightlight_state(item);
            }
            initial_checked = item->nightlight_cfg.enabled;
        } else if (item->is_plugin) {
            initial_checked = item->plugin_info.is_active;
        }

        auto sw = SwitchBuilder::create()
            ->checked(initial_checked)
            ->onCheckedChanged([this, item](bool val) {
                if (item->id == "net_wifi") {
                    if (item->switch_val != val) select_current_item(item);
                    set_wifi_enabled(item, val);
                } else if (item->id == "net_bluetooth") {
                    if (item->switch_val != val) select_current_item(item);
                    set_bluetooth_enabled(item, val);
                } else if (item->id == "net_airplane") {
                    if (item->switch_val != val) select_current_item(item);
                    set_airplane_enabled(item, val);
                } else if (item->id == "net_isolation") {
                    if (item->switch_val != val) select_current_item(item);
                    set_isolation_enabled(item, val);
                } else if (item->is_display_nightlight) {
                    if (item->nightlight_cfg.enabled != val) select_current_item(item);
                    set_nightlight_enabled(item, val);
                } else if (item->is_plugin) {
                    if (item->plugin_info.is_active != val) select_current_item(item);
                    set_plugin_enabled(item, val);
                }
            })
            ->build();
        sw->set_focusable(false);
        if (item->id == "net_wifi") {
            m_wifi_switch = sw;
        } else if (item->id == "net_bluetooth") {
            m_bluetooth_switch = sw;
        } else if (item->id == "net_airplane") {
            m_airplane_switch = sw;
        } else if (item->id == "net_isolation") {
            m_isolation_switch = sw;
        } else if (item->is_display_nightlight) {
            m_nightlight_switch = sw;
        } else if (item->is_plugin) {
            m_plugin_switches[item->id] = sw;
        }
        item_row->add_view(sw, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));
    }

    return item_row;
}

void MillerView::rebuild_parent_column() {
    auto config = Config::get();
    update_parent_pillar_visibility();

    if (m_path.empty() && m_search_query.empty()) {
        m_displayed_parent_items.clear();
        if (m_parent_list) {
            m_parent_list->clear_items();
            m_parent_list->set_visibility(Visibility::Gone);
        }
        return;
    }

    if (m_parent_list) {
        m_parent_list->set_visibility(Visibility::Visible);

        if (m_path.size() >= 2) {
            m_path[m_path.size() - 2]->ensure_children();
        }
        const auto* parent_siblings = (!m_search_query.empty() || m_path.size() == 1)
            ? &m_root_tree
            : &(m_path[m_path.size() - 2]->children);

        auto active_parent = (!m_search_query.empty() || m_path.empty()) ? nullptr : m_path.back();
        int active_idx = -1;

        for (size_t i = 0; i < parent_siblings->size(); ++i) {
            if ((*parent_siblings)[i] == active_parent) {
                active_idx = static_cast<int>(i);
                break;
            }
        }

        bool items_match = (m_displayed_parent_items.size() == parent_siblings->size());
        if (items_match) {
            for (size_t i = 0; i < parent_siblings->size(); ++i) {
                if (m_displayed_parent_items[i] != (*parent_siblings)[i]) {
                    items_match = false;
                    break;
                }
            }
        }

        if (items_match) {
            if (m_parent_list->get_selected_index() != active_idx) {
                m_parent_list->set_selected_index(active_idx);
            }
        } else {
            m_displayed_parent_items = *parent_siblings;
            m_parent_list->clear_items();
            for (size_t i = 0; i < parent_siblings->size(); ++i) {
                const auto& item = (*parent_siblings)[i];
                m_parent_list->add_item(create_list_row_item(item, config));
            }
            m_parent_list->set_selected_index(active_idx);
        }
    }
}

bool MillerView::is_apps_view() const {
    return m_search_query.empty() && !m_path.empty() && m_path.back() &&
           m_path.back()->id == "cat_apps";
}

void MillerView::rebuild_combined_apps_list() {
    m_combined_apps.clear();
    if (m_path.empty() || !m_path.back()) return;
    m_path.back()->ensure_children();
    const auto& desktop_apps = m_path.back()->children;
    if (!m_show_system_item) {
        m_show_system_item = SettingItem::create_leaf(
            "apps_show_system", "Show System", "", "preferences-system");
        m_show_system_item->is_show_system_toggle = true;
    }
    m_combined_apps.reserve(1 + desktop_apps.size() + (m_show_system_apps ? m_system_packages.size() : 0));
    m_combined_apps.push_back(m_show_system_item);
    m_combined_apps.insert(m_combined_apps.end(), desktop_apps.begin(), desktop_apps.end());
    if (m_show_system_apps) {
        m_combined_apps.insert(m_combined_apps.end(), m_system_packages.begin(), m_system_packages.end());
        auto to_lower_copy = [](const std::string& s) {
            std::string out = s;
            std::transform(out.begin(), out.end(), out.begin(),
                           [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
            return out;
        };
        std::sort(m_combined_apps.begin() + 1, m_combined_apps.end(),
                  [&](const std::shared_ptr<SettingItem>& a, const std::shared_ptr<SettingItem>& b) {
                      std::string ta = a ? to_lower_copy(a->title) : "";
                      std::string tb = b ? to_lower_copy(b->title) : "";
                      if (ta != tb) return ta < tb;
                      std::string ia = a ? a->id : "";
                      std::string ib = b ? b->id : "";
                      return ia < ib;
                  });
    }
}

void MillerView::set_show_system_apps(bool show) {
    if (m_show_system_apps == show) return;
    auto prev_selected = get_current_selected_item();
    std::string prev_id = prev_selected ? prev_selected->id : "";

    m_show_system_apps = show;
    if (m_show_system_switch && m_show_system_switch->is_checked() != show) {
        m_show_system_switch->set_checked(show);
    }

    if (show) {
        if (m_system_packages.empty() && !m_system_packages_loading) {
            m_system_packages_loading = true;
            rebuild_combined_apps_list();
            std::weak_ptr<bool> weak_alive = m_alive;
            std::thread([this, weak_alive, prev_id]() {
                auto pkgs = AppsBackend::get_system_package_items();
                if (auto* eng = AppEngine::instance()) {
                    eng->post([this, weak_alive, pkgs = std::move(pkgs), prev_id]() mutable {
                        if (auto a = weak_alive.lock(); !a || !*a) return;
                        m_system_packages_loading = false;
                        m_system_packages = std::move(pkgs);
                        rebuild_combined_apps_list();
                        const auto& list = get_current_list();
                        int matched = 0;
                        if (!prev_id.empty()) {
                            for (size_t i = 0; i < list.size(); ++i) {
                                if (list[i] && list[i]->id == prev_id) {
                                    matched = static_cast<int>(i);
                                    break;
                                }
                            }
                        }
                        m_current_index = matched;
                        rebuild_current_column();
                        rebuild_preview_column();
                        notify_state_changed();
                        request_redraw();
                    });
                }
            }).detach();
        } else {
            rebuild_combined_apps_list();
        }
    }

    const auto& list = get_current_list();
    int matched = 0;
    if (!prev_id.empty()) {
        for (size_t i = 0; i < list.size(); ++i) {
            if (list[i] && list[i]->id == prev_id) {
                matched = static_cast<int>(i);
                break;
            }
        }
    }
    m_current_index = matched;

    rebuild_current_column();
    rebuild_preview_column();
    notify_state_changed();
    request_redraw();
}

void MillerView::set_wifi_enabled(const std::shared_ptr<SettingItem>& item, bool enabled) {
    if (!item || item->switch_val == enabled) return;

    item->switch_val = enabled;
    if (m_wifi_switch && m_wifi_switch->is_checked() != enabled) {
        m_wifi_switch->set_checked(enabled);
    }
    item->last_action_message = enabled ? "Turning Wi-Fi on..." : "Turning Wi-Fi off...";

    std::weak_ptr<bool> weak_alive = m_alive;
    std::thread([this, weak_alive, item, enabled]() {
        bool ok = WifiBackend::set_radio_enabled(enabled);
        if (auto* eng = AppEngine::instance()) {
            eng->post_delayed(800, [this, weak_alive, item, ok]() {
                auto a = weak_alive.lock();
                if (!a || !*a) return;
                WifiBackend::sync_item_state(item);
                item->last_action_message = ok ? "" : "Failed to change Wi-Fi radio state";
                if (m_wifi_switch && m_wifi_switch->is_checked() != item->switch_val) {
                    m_wifi_switch->set_checked(item->switch_val);
                }
                rebuild_current_column();
                deferred_rebuild_preview();
                notify_state_changed();
            });
        }
    }).detach();

    rebuild_current_column();
    rebuild_preview_column();
    notify_state_changed();
    request_redraw();
}

void MillerView::select_current_item(const std::shared_ptr<SettingItem>& item) {
    if (!item) return;
    const auto& list = get_current_list();
    for (size_t i = 0; i < list.size(); ++i) {
        if (list[i] == item) {
            m_current_index = static_cast<int>(i);
            break;
        }
    }
}

void MillerView::set_bluetooth_enabled(const std::shared_ptr<SettingItem>& item, bool enabled) {
    if (!item || item->switch_val == enabled) return;

    item->switch_val = enabled;
    if (m_bluetooth_switch && m_bluetooth_switch->is_checked() != enabled) {
        m_bluetooth_switch->set_checked(enabled);
    }
    item->last_action_message = enabled ? "Turning Bluetooth on..." : "Turning Bluetooth off...";

    std::weak_ptr<bool> weak_alive = m_alive;
    std::thread([this, weak_alive, item, enabled]() {
        if (BluetoothBackend::is_bluetooth_installed() && BluetoothBackend::is_bluetooth_available()) {
            BluetoothBackend::set_powered(enabled);
            if (auto* eng = AppEngine::instance()) {
                eng->post_delayed(600, [this, weak_alive, item]() {
                    auto a = weak_alive.lock();
                    if (!a || !*a) return;
                    BluetoothBackend::sync_item_state(item);
                    item->last_action_message = "";
                    if (m_bluetooth_switch && m_bluetooth_switch->is_checked() != item->switch_val) {
                        m_bluetooth_switch->set_checked(item->switch_val);
                    }
                    rebuild_current_column();
                    deferred_rebuild_preview();
                    notify_state_changed();
                });
            }
        } else {
            if (auto* eng = AppEngine::instance()) {
                eng->post_delayed(300, [this, weak_alive, item]() {
                    auto a = weak_alive.lock();
                    if (!a || !*a) return;
                    item->last_action_message = "";
                    rebuild_current_column();
                    deferred_rebuild_preview();
                    notify_state_changed();
                });
            }
        }
    }).detach();

    rebuild_current_column();
    rebuild_preview_column();
    notify_state_changed();
    request_redraw();
}

void MillerView::set_airplane_enabled(const std::shared_ptr<SettingItem>& item, bool enabled) {
    if (!item || item->switch_val == enabled) return;

    ConnectivityIsolationBackend::set_airplane_mode(enabled);
    ConnectivityIsolationBackend::sync_airplane_state(item);
    if (m_airplane_switch && m_airplane_switch->is_checked() != item->switch_val) {
        m_airplane_switch->set_checked(item->switch_val);
    }
    for (const auto& cur_item : m_displayed_current_items) {
        if (cur_item && cur_item->id == "net_isolation") {
            ConnectivityIsolationBackend::sync_isolation_state(cur_item);
            if (m_isolation_switch && m_isolation_switch->is_checked() != cur_item->switch_val) {
                m_isolation_switch->set_checked(cur_item->switch_val);
            }
            break;
        }
    }
    rebuild_current_column();
    deferred_rebuild_preview(50);
    notify_state_changed();
    request_redraw();
}

void MillerView::set_isolation_enabled(const std::shared_ptr<SettingItem>& item, bool enabled) {
    if (!item || item->switch_val == enabled) return;

    ConnectivityIsolationBackend::set_total_isolation(enabled);
    ConnectivityIsolationBackend::sync_isolation_state(item);
    if (m_isolation_switch && m_isolation_switch->is_checked() != item->switch_val) {
        m_isolation_switch->set_checked(item->switch_val);
    }
    for (const auto& cur_item : m_displayed_current_items) {
        if (cur_item && cur_item->id == "net_airplane") {
            ConnectivityIsolationBackend::sync_airplane_state(cur_item);
            if (m_airplane_switch && m_airplane_switch->is_checked() != cur_item->switch_val) {
                m_airplane_switch->set_checked(cur_item->switch_val);
            }
            break;
        }
    }
    rebuild_current_column();
    deferred_rebuild_preview(50);
    notify_state_changed();
    request_redraw();
}

void MillerView::set_nightlight_enabled(const std::shared_ptr<SettingItem>& item, bool enabled) {
    if (!item || item->nightlight_cfg.enabled == enabled) return;

    item->nightlight_cfg.enabled = enabled;
    if (m_nightlight_switch && m_nightlight_switch->is_checked() != enabled) {
        m_nightlight_switch->set_checked(enabled);
    }
    int k = DisplayBackend::kelvin_from_warmth(item->nightlight_cfg.warmth);
    DisplayBackend::set_night_light_enabled(enabled, k);
    DisplayBackend::sync_nightlight_state(item);
    if (m_nightlight_switch && m_nightlight_switch->is_checked() != item->nightlight_cfg.enabled) {
        m_nightlight_switch->set_checked(item->nightlight_cfg.enabled);
    }
    rebuild_current_column();
    deferred_rebuild_preview();
    notify_state_changed();
    request_redraw();
}

void MillerView::set_plugin_enabled(const std::shared_ptr<SettingItem>& item, bool enabled) {
    if (!item || item->plugin_info.path.empty() || item->plugin_info.is_active == enabled) return;

    if (PluginBackend::set_plugin_active(item->plugin_info.path, enabled)) {
        item->plugin_info.is_active = enabled;
        item->subtitle = enabled ? "Active" : "Inactive";
        item->last_action_message = "";
    } else {
        item->last_action_message = "Error updating plugins.conf";
    }
    auto it = m_plugin_switches.find(item->id);
    if (it != m_plugin_switches.end() && it->second && it->second->is_checked() != item->plugin_info.is_active) {
        it->second->set_checked(item->plugin_info.is_active);
    }
    rebuild_current_column();
    deferred_rebuild_preview();
    notify_state_changed();
    request_redraw();
}

void MillerView::rebuild_current_column() {
    auto config = Config::get();
    if (m_current_header_title) {
        std::string middle_title;
        if (!m_search_query.empty()) {
            middle_title = "Search Results";
        } else if (!m_path.empty()) {
            middle_title = m_path.back()->title;
        } else {
            middle_title = "Settings";
        }
        m_current_header_title->set_text(middle_title);
    }
    if (is_apps_view()) {
        rebuild_combined_apps_list();
    }
    const auto& list = get_current_list();

    if (m_current_pillar) {
        int cur_w = m_current_pillar->get_bounds().width;
        if (cur_w > 0 && !m_displayed_current_items.empty()) {
            m_latched_current_width = cur_w;
        }
        bool loading_current_children = (!m_path.empty() && m_loading_children_item == m_path.back());
        bool should_latch_width = list.empty() || m_system_packages_loading || loading_current_children;
        auto lp = m_current_pillar->get_layout_params();
        int target_min_w = should_latch_width ? m_latched_current_width : 0;
        if (lp.min_width != target_min_w) {
            lp.min_width = target_min_w;
            m_current_pillar->set_layout_params(lp);
        }
    }

    if (list.empty()) {
        m_displayed_current_items.clear();
        if (m_current_list) {
            m_current_list->clear_items();
            m_current_list->set_visibility(Visibility::Gone);
        }
        if (m_empty_search_box) {
            m_empty_search_box->set_visibility(Visibility::Visible);
        }
        return;
    }

    if (m_empty_search_box) m_empty_search_box->set_visibility(Visibility::Gone);
    if (m_current_list) {
        m_current_list->set_visibility(Visibility::Visible);

        m_current_index = std::clamp(m_current_index, 0, static_cast<int>(list.size()) - 1);
        int desired_sel = m_current_index;

        bool items_match = (m_displayed_current_items.size() == list.size());
        if (items_match) {
            for (size_t i = 0; i < list.size(); ++i) {
                if (m_displayed_current_items[i] != list[i]) {
                    items_match = false;
                    break;
                }
            }
        }

        if (items_match) {
            if (m_current_list->get_selected_index() != desired_sel) {
                m_current_list->set_selected_index(desired_sel);
            }
        } else {
            m_wifi_switch.reset();
            m_bluetooth_switch.reset();
            m_airplane_switch.reset();
            m_isolation_switch.reset();
            m_nightlight_switch.reset();
            m_plugin_switches.clear();
            m_displayed_current_items = list;
            std::vector<std::shared_ptr<View>> row_views;
            row_views.reserve(list.size());
            for (size_t i = 0; i < list.size(); ++i) {
                row_views.push_back(create_list_row_item(list[i], config));
            }
            m_current_list->set_items(std::move(row_views));
            m_current_list->set_selected_index(desired_sel);
        }
    }
}

void MillerView::add_preview_card(std::shared_ptr<View> card) {
    if (!card) return;
    LayoutParams lp = card->get_layout_params();
    lp.width = static_cast<int>(LayoutDimension::MatchParent);
    if (lp.height <= 0 && lp.height != static_cast<int>(LayoutDimension::MatchParent)) {
        lp.height = static_cast<int>(LayoutDimension::WrapContent);
    }
    m_preview_layout->add_view(std::move(card), lp);
}

// ==============================================================================
void MillerView::deferred_rebuild_preview(int delay_ms) {
    if (AppEngine::instance()) {
        post_ui_safe(delay_ms, [this]() {
            rebuild_preview_column();
            notify_state_changed();
        });
    } else {
        rebuild_preview_column();
        notify_state_changed();
    }
}
void MillerView::rebuild_preview_column() {
    ++m_preview_load_gen;
    if (m_window) m_window->set_busy(false);
    int focused_index = -1;
    if (m_window && m_preview_layout) {
        View* current_focus = m_window->get_focused_view();
        if (current_focus) {
            std::vector<View*> old_focusables;
            m_preview_layout->collect_focusable_views(old_focusables);
            for (size_t i = 0; i < old_focusables.size(); ++i) {
                if (old_focusables[i] == current_focus) {
                    focused_index = static_cast<int>(i);
                    break;
                }
            }
        }
    }

    m_preview_layout->clear_views();
    m_active_slider = nullptr;
    m_active_slider_label = nullptr;
    m_active_action_feedback = nullptr;

    auto config = Config::get();
    auto item = get_current_selected_item();
    if (item.get() != m_last_wallpaper_item) {
        m_wallpaper_ready = false;
        m_last_wallpaper_item = item.get();
    }

    update_preview_ribbon();

    if (!item) {
        m_displayed_category_items.clear();
        if (m_category_list) m_category_list->set_visibility(Visibility::Gone);
        if (m_preview_scroll) m_preview_scroll->set_visibility(Visibility::Visible);
        render_empty_preview(config);
        return;
    }

    if (item->is_category) {
        render_category_children_preview(item, config);
        return;
    }

    m_displayed_category_items.clear();

    // --- DEAD END PREVIEW: INTERACTIVE SETTINGS DETAIL PANEL ---
    if (m_category_list) m_category_list->set_visibility(Visibility::Gone);
    if (m_preview_scroll) m_preview_scroll->set_visibility(Visibility::Visible);
    m_preview_layout->set_padding(Padding(14, 4, 14, 14));
    m_preview_layout->set_divider_spacing(10);

    if (item->id == "sound_speaker" || item->id == "sound_mic") {
        render_sound_preview(item, config);
    } else if (item->id == "sound_voice_models") {
        render_voice_models_preview(item, config);
    } else if (item->id == "ai_onnx_runtime") {
        render_onnx_runtime_preview(item, config);
    } else if (item->id == "ai_ocr_check") {
        render_ocr_check_preview(item, config);
    } else if (item->id == "sys_location") {
        render_location_preview(item, config);
    } else if (item->id == "ai_provider") {
        render_ai_provider_preview(item, config);
    } else if (item->id == "net_wifi") {
        render_wifi_preview(item, config);
    } else if (item->id == "net_bluetooth") {
        render_bluetooth_preview(item, config);
    } else if (item->id == "net_ethernet") {
        render_ethernet_preview(item, config);
    } else if (item->is_vpn || item->id == "net_vpn") {
        render_vpn_preview(item, config);
    } else if (item->id == "net_airplane") {
        render_airplane_preview(item, config);
    } else if (item->id == "net_isolation") {
        render_isolation_preview(item, config);
    } else if (item->is_private_dns) {
        render_dns_preview(item, config);
    } else if (item->is_firewall) {
        render_firewall_preview(item, config);
    } else if (item->is_per_app_network) {
        render_app_network_preview(item, config);
    } else if (item->is_display_brightness) {
        render_brightness_preview(item, config);
    } else if (item->is_wallpaper || item->id == "ws_wallpaper") {
        render_wallpaper_preview(item, config);
    } else if (item->is_icon_packs || item->id == "ws_icon_packs") {
        render_icon_packs_preview(item, config);
    } else if (item->is_cursor || item->id == "ws_cursor") {
        render_cursor_preview(item, config);
    } else if (item->is_gaps_border || item->id == "ws_gaps_border") {
        render_gaps_border_preview(item, config);
    } else if (item->is_login_screen || item->id == "ws_login_screen") {
        render_login_screen_preview(item, config);
    } else if (item->is_bindings_keys || item->id == "bind_keys") {
        render_keybindings_preview(item, config);
    } else if (item->is_bindings_gestures || item->id == "bind_gestures") {
        render_gesture_bindings_preview(item, config);
    } else if (item->is_timeout_and_lock) {
        render_timeout_lock_preview(item, config);
    } else if (item->is_display_nightlight) {
        render_night_light_preview(item, config);
    } else if (item->is_battery_info) {
        render_battery_preview(item, config);
    } else if (item->is_power_mode) {
        render_power_mode_preview(item, config);
    } else if (item->is_monitor) {
        render_monitors_preview(item, config);
    } else if (item->is_plugin) {
        render_plugin_preview(item, config);
    } else if (item->is_show_system_toggle) {
        render_show_system_preview(item, config);
    } else if (item->is_installed_app) {
        render_installed_app_preview(item, config);
    } else if (item->is_default_app_role) {
        render_default_app_role_preview(item, config);
    } else if (item->is_autostart_config || item->id == "startup_autostart" || item->id == "startup_miqusession") {
        render_autostart_preview(item, config);
    } else if (item->is_input_keyboards || item->id == "input_keyboards") {
        render_keyboards_preview(item, config);
    } else if (item->is_input_repeat || item->id == "input_repeat") {
        render_repeat_preview(item, config);
    } else if (item->is_input_pointers || item->id == "input_pointers" || item->id == "input_touchpad") {
        render_pointers_preview(item, config);
    } else if (item->is_input_mouse || item->id == "input_mouse") {
        render_mouse_preview(item, config);
    } else if (item->is_input_touch || item->id == "input_touch") {
        render_touch_preview(item, config);
    } else if (item->is_hardware_spec || item->id.rfind("spec_", 0) == 0) {
        render_hardware_spec_preview(item, config);
    } else {
        render_generic_fallback_preview(item, config);
    }

    // Seamlessly preserve focus on the active control across live updates ONLY when preview is actively focused/expanded
    if (m_window && m_preview_layout) {
        if (is_preview_focused() || m_preview_expanded) {
            std::vector<View*> new_focusables;
            m_preview_layout->collect_focusable_views(new_focusables);
            if (focused_index >= 0) {
                if (focused_index < static_cast<int>(new_focusables.size())) {
                    m_window->set_focused_view(new_focusables[focused_index]);
                } else if (!new_focusables.empty()) {
                    m_window->set_focused_view(new_focusables.front());
                }
            } else if (!new_focusables.empty() && m_window->get_focused_view() == nullptr) {
                m_window->set_focused_view(new_focusables.front());
            }
        } else {
            // When preview is NOT focused or expanded, ensure window focus does not linger on preview controls
            View* cur = m_window->get_focused_view();
            if (cur) {
                std::vector<View*> preview_views;
                m_preview_layout->collect_focusable_views(preview_views);
                for (auto* pv : preview_views) {
                    if (pv == cur) {
                        m_window->clear_focus();
                        break;
                    }
                }
            }
        }
    }
}

bool MillerView::navigate_up() {
    if (m_preview_expanded) return false;
    if (m_active_pillar == ActivePillar::Right) {
        return focus_first_preview_control();
    }
    if (m_active_pillar == ActivePillar::Left) {
        if (m_root_tree.empty()) return false;
        if (m_left_index > 0) {
            m_left_index--;
            if (m_parent_list) {
                m_parent_list->set_selected_index(m_left_index);
            }
            execute_sibling_swap(m_root_tree[m_left_index], static_cast<size_t>(m_left_index));
            return true;
        }
        return false;
    }
    const auto& list = get_current_list();
    if (list.empty()) return false;

    if (m_current_index > 0) {
        m_current_index--;
        if (m_current_list) {
            m_current_list->set_selected_index(m_current_index);
        }
        rebuild_preview_column();
        notify_state_changed();
        return true;
    }
    return false;
}

bool MillerView::navigate_down() {
    if (m_preview_expanded) return false;
    if (m_active_pillar == ActivePillar::Right) {
        return focus_first_preview_control();
    }
    if (m_active_pillar == ActivePillar::Left) {
        if (m_root_tree.empty()) return false;
        if (m_left_index < static_cast<int>(m_root_tree.size()) - 1) {
            m_left_index++;
            if (m_parent_list) {
                m_parent_list->set_selected_index(m_left_index);
            }
            execute_sibling_swap(m_root_tree[m_left_index], static_cast<size_t>(m_left_index));
            return true;
        }
        return false;
    }
    const auto& list = get_current_list();
    if (list.empty()) return false;

    if (m_current_index < static_cast<int>(list.size()) - 1) {
        m_current_index++;
        if (m_current_list) {
            m_current_list->set_selected_index(m_current_index);
        }
        rebuild_preview_column();
        notify_state_changed();
        return true;
    }
    return false;
}

bool MillerView::navigate_enter() {
    if (m_preview_expanded) return false;
    if (m_active_pillar == ActivePillar::Right) {
        return focus_first_preview_control();
    }

    auto now = std::chrono::steady_clock::now();
    uint64_t now_ms = std::chrono::duration_cast<std::chrono::milliseconds>(now.time_since_epoch()).count();
    constexpr uint64_t NAV_DEBOUNCE_MS = 150;
    if (m_last_navigate_enter_time_ms > 0 && (now_ms - m_last_navigate_enter_time_ms) < NAV_DEBOUNCE_MS) {
        return false;
    }

    if (m_active_pillar == ActivePillar::Left) {
        if (m_left_index >= 0 && m_left_index < static_cast<int>(m_root_tree.size())) {
            m_last_navigate_enter_time_ms = now_ms;
            set_active_pillar(ActivePillar::Middle);
            return true;
        }
        return false;
    }

    auto item = get_current_selected_item();
    if (!item) return false;

    m_last_navigate_enter_time_ms = now_ms;

    if (item->is_category) {
        size_t root_idx = 0;
        for (size_t i = 0; i < m_root_tree.size(); ++i) {
            if (m_root_tree[i] == item) {
                root_idx = i;
                break;
            }
        }
        execute_sibling_swap(item, root_idx);
        set_active_pillar(ActivePillar::Middle);
        return true;
    } else if (item->has_action) {
        return trigger_active_action();
    }
    set_active_pillar(ActivePillar::Right);
    return true;
}

void MillerView::set_search_query(const std::string& query) {
    auto cur_item = get_current_selected_item();
    if (auto cfg = get_config_file_cfg(cur_item); cfg && cfg->is_editing) {
        cfg->raw_content = std::move(cfg->edit_backup_content);
        cfg->edit_backup_content.clear();
        cfg->is_editing = false;
    }
    m_search_query = query;
    m_search_results.clear();
    m_current_index = 0;
    if (m_preview_expanded) {
        set_preview_expanded(false);
    }
    m_active_pillar = ActivePillar::Middle;

    if (!m_search_query.empty()) {
        std::string lower_query = m_search_query;
        std::transform(lower_query.begin(), lower_query.end(), lower_query.begin(),
                       [](unsigned char c) { return std::tolower(c); });

        std::function<void(const std::vector<std::shared_ptr<SettingItem>>&)> search_recursive =
            [&](const std::vector<std::shared_ptr<SettingItem>>& items) {
                for (const auto& item : items) {
                    item->ensure_children();
                    std::string t = item->title;
                    std::transform(t.begin(), t.end(), t.begin(), [](unsigned char c) { return std::tolower(c); });
                    std::string sub = item->subtitle;
                    std::transform(sub.begin(), sub.end(), sub.begin(), [](unsigned char c) { return std::tolower(c); });
                    std::string lid = item->id;
                    std::transform(lid.begin(), lid.end(), lid.begin(), [](unsigned char c) { return std::tolower(c); });

                    if (t.find(lower_query) != std::string::npos ||
                        sub.find(lower_query) != std::string::npos ||
                        lid.find(lower_query) != std::string::npos) {
                        m_search_results.push_back(item);
                    }

                    if (!item->children.empty()) {
                        search_recursive(item->children);
                    }
                }
            };

        search_recursive(m_root_tree);
        if (m_show_system_apps) {
            if (m_system_packages.empty()) {
                m_system_packages = AppsBackend::get_system_package_items();
            }
            search_recursive(m_system_packages);
        }
    }

    rebuild_columns();
    notify_state_changed();
}

bool MillerView::navigate_back() {
    auto now = std::chrono::steady_clock::now();
    uint64_t now_ms = std::chrono::duration_cast<std::chrono::milliseconds>(now.time_since_epoch()).count();
    constexpr uint64_t NAV_DEBOUNCE_MS = 150;
    if (m_last_navigate_back_time_ms > 0 && (now_ms - m_last_navigate_back_time_ms) < NAV_DEBOUNCE_MS) {
        return false;
    }
    m_last_navigate_back_time_ms = now_ms;

    if (m_window) {
        m_window->clear_focus();
    }
    if (!m_search_query.empty()) {
        m_search_query.clear();
        m_search_results.clear();
        m_current_index = 0;
        if (m_preview_expanded) {
            set_preview_expanded(false);
        }
        m_active_pillar = ActivePillar::Middle;
        rebuild_columns();
        notify_state_changed();
        return true;
    }

    if (m_preview_expanded) {
        set_preview_expanded(false);
        return true;
    }

    if (m_active_pillar == ActivePillar::Right) {
        set_active_pillar(ActivePillar::Middle);
        return true;
    }

    return false;
}

void MillerView::navigate_to_depth(size_t target_depth) {
    (void)target_depth;
    if (m_window) {
        m_window->clear_focus();
    }
    if (!m_search_query.empty()) {
        m_search_query.clear();
        m_search_results.clear();
    }
    if (m_preview_expanded) {
        set_preview_expanded(false);
    }
    m_active_pillar = ActivePillar::Middle;

    rebuild_columns();
    notify_state_changed();
}

bool MillerView::navigate_to_target(const std::string& category_query,
                                      const std::string& item_query,
                                      bool expand_leaf) {
    if (category_query.empty() || m_root_tree.empty()) return false;

    auto to_lower = [](std::string s) {
        std::transform(s.begin(), s.end(), s.begin(), ::tolower);
        return s;
    };
    std::string lower_cat = to_lower(category_query);

    int cat_idx = -1;
    for (size_t i = 0; i < m_root_tree.size(); ++i) {
        const auto& cat = m_root_tree[i];
        if (!cat) continue;
        std::string lower_id = to_lower(cat->id);
        std::string lower_title = to_lower(cat->title);
        std::string stripped_id = (lower_id.rfind("cat_", 0) == 0) ? lower_id.substr(4) : lower_id;
        if (lower_id == lower_cat || stripped_id == lower_cat || lower_title == lower_cat) {
            cat_idx = static_cast<int>(i);
            break;
        }
    }
    if (cat_idx < 0) return false;

    execute_sibling_swap(m_root_tree[cat_idx], static_cast<size_t>(cat_idx));

    if (!item_query.empty()) {
        std::string lower_item = to_lower(item_query);
        std::string sanitized_app_id = "app_" + item_query;
        for (char& c : sanitized_app_id) {
            if (!std::isalnum(static_cast<unsigned char>(c)) && c != '_') c = '_';
        }
        std::string lower_sanitized = to_lower(sanitized_app_id);

        const auto& list = get_current_list();
        int matched_idx = -1;
        for (size_t i = 0; i < list.size(); ++i) {
            const auto& child = list[i];
            if (!child) continue;
            std::string cid = to_lower(child->id);
            std::string ctitle = to_lower(child->title);
            std::string cfile = to_lower(std::filesystem::path(child->app_info.desktop_file).filename().string());
            if (cid == lower_item || cid == lower_sanitized ||
                (!cfile.empty() && cfile == lower_item) ||
                ctitle == lower_item) {
                matched_idx = static_cast<int>(i);
                break;
            }
        }
        if (matched_idx < 0) {
            for (size_t i = 0; i < list.size(); ++i) {
                const auto& child = list[i];
                if (!child) continue;
                if (to_lower(child->title).find(lower_item) != std::string::npos) {
                    matched_idx = static_cast<int>(i);
                    break;
                }
            }
        }

        if (matched_idx >= 0) {
            m_current_index = matched_idx;
            if (m_current_list) {
                m_current_list->set_selected_index(matched_idx);
            }
            set_active_pillar(ActivePillar::Middle);
            rebuild_preview_column();
            if (expand_leaf) {
                set_preview_expanded(true);
                set_active_pillar(ActivePillar::Right);
            }
            notify_state_changed();
            request_redraw();
        }
    }
    return true;
}

void MillerView::collect_preview_focusable_views(std::vector<View*>& out) {
    if (m_preview_edit_btn && m_preview_edit_btn->is_visible() && m_preview_edit_btn->is_focusable()) {
        out.push_back(m_preview_edit_btn.get());
    }
    if (m_preview_open_btn && m_preview_open_btn->is_visible() && m_preview_open_btn->is_focusable()) {
        out.push_back(m_preview_open_btn.get());
    }
    if (m_preview_refresh_btn && m_preview_refresh_btn->is_visible() && m_preview_refresh_btn->is_focusable()) {
        out.push_back(m_preview_refresh_btn.get());
    }
    if (m_preview_toggle_btn && m_preview_toggle_btn->is_visible() && m_preview_toggle_btn->is_focusable()) {
        out.push_back(m_preview_toggle_btn.get());
    }
    if (m_preview_layout && m_preview_layout->is_visible()) {
        m_preview_layout->collect_focusable_views(out);
    }
}

bool MillerView::focus_first_preview_control() {
    if (!m_window) return false;
    std::vector<View*> focusables;
    collect_preview_focusable_views(focusables);
    if (focusables.empty()) return false;
    set_preview_focused(true);
    m_window->set_focused_view(focusables.front());
    return true;
}

bool MillerView::focus_next_preview_control() {
    if (!m_window) return false;
    std::vector<View*> focusables;
    collect_preview_focusable_views(focusables);
    if (focusables.empty()) return false;

    set_preview_focused(true);
    View* cur = m_window->get_focused_view();
    auto it = std::find(focusables.begin(), focusables.end(), cur);
    if (it == focusables.end() || it + 1 == focusables.end()) {
        m_window->set_focused_view(focusables.front());
    } else {
        m_window->set_focused_view(*(it + 1));
    }
    return true;
}

bool MillerView::focus_prev_preview_control() {
    if (!m_window) return false;
    std::vector<View*> focusables;
    collect_preview_focusable_views(focusables);
    if (focusables.empty()) return false;

    set_preview_focused(true);
    View* cur = m_window->get_focused_view();
    auto it = std::find(focusables.begin(), focusables.end(), cur);
    if (it == focusables.end() || it == focusables.begin()) {
        m_window->set_focused_view(focusables.back());
    } else {
        m_window->set_focused_view(*(it - 1));
    }
    return true;
}

bool MillerView::is_editor_focused() const {
    if (!m_window) return false;
    View* cur = m_window->get_focused_view();
    if (cur && cur->captures_text_input()) {
        return true;
    }
    return false;
}

void MillerView::save_editing() {
    auto item = get_current_selected_item();
    auto cfg = get_config_file_cfg(item);
    if (item && cfg && cfg->is_editing) {
        bool ok = save_config_file(*cfg);
        if (ok) {
            item->last_action_message = "Saved";
            cfg->edit_backup_content.clear();
            cfg->is_editing = false;
        } else {
            item->last_action_message = "Error saving";
        }
        update_preview_ribbon();
        rebuild_preview_column();
        notify_state_changed();
    }
}

void MillerView::cancel_editing() {
    auto item = get_current_selected_item();
    auto cfg = get_config_file_cfg(item);
    if (item && cfg && cfg->is_editing) {
        cfg->raw_content = std::move(cfg->edit_backup_content);
        cfg->edit_backup_content.clear();
        cfg->is_editing = false;
        update_preview_ribbon();
        rebuild_preview_column();
        notify_state_changed();
    }
}

bool MillerView::is_preview_content_focused() const {
    if (!m_window) return false;
    View* cur = m_window->get_focused_view();
    if (!cur) return false;
    if (m_preview_layout) {
        if (cur == m_preview_layout.get()) return true;
        ViewGroup* p = cur->get_parent();
        while (p) {
            if (p == m_preview_layout.get()) return true;
            p = p->get_parent();
        }
    }
    return false;
}

bool MillerView::is_preview_ribbon_focused() const {
    if (!m_window || !m_preview_ribbon) return false;
    View* cur = m_window->get_focused_view();
    if (!cur) return false;
    if (cur == m_preview_ribbon.get()) return true;
    ViewGroup* p = cur->get_parent();
    while (p) {
        if (p == m_preview_ribbon.get()) return true;
        p = p->get_parent();
    }
    return false;
}

bool MillerView::focus_preview_ribbon() {
    if (!m_window) return false;
    std::vector<View*> ribbon_focusables;
    if (m_preview_edit_btn && m_preview_edit_btn->is_visible() && m_preview_edit_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_edit_btn.get());
    }
    if (m_preview_open_btn && m_preview_open_btn->is_visible() && m_preview_open_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_open_btn.get());
    }
    if (m_preview_refresh_btn && m_preview_refresh_btn->is_visible() && m_preview_refresh_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_refresh_btn.get());
    }
    if (m_preview_toggle_btn && m_preview_toggle_btn->is_visible() && m_preview_toggle_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_toggle_btn.get());
    }
    if (ribbon_focusables.empty()) return false;
    set_preview_focused(true);
    m_window->set_focused_view(ribbon_focusables.front());
    return true;
}

bool MillerView::focus_prev_ribbon_control() {
    if (!m_window) return false;
    std::vector<View*> ribbon_focusables;
    if (m_preview_edit_btn && m_preview_edit_btn->is_visible() && m_preview_edit_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_edit_btn.get());
    }
    if (m_preview_open_btn && m_preview_open_btn->is_visible() && m_preview_open_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_open_btn.get());
    }
    if (m_preview_refresh_btn && m_preview_refresh_btn->is_visible() && m_preview_refresh_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_refresh_btn.get());
    }
    if (m_preview_toggle_btn && m_preview_toggle_btn->is_visible() && m_preview_toggle_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_toggle_btn.get());
    }
    if (ribbon_focusables.empty()) return false;

    View* cur = m_window->get_focused_view();
    auto it = std::find(ribbon_focusables.begin(), ribbon_focusables.end(), cur);
    if (it != ribbon_focusables.end()) {
        if (it != ribbon_focusables.begin()) {
            m_window->set_focused_view(*(it - 1));
            return true;
        }
        return false;
    }
    m_window->set_focused_view(ribbon_focusables.back());
    return true;
}

bool MillerView::focus_next_ribbon_control() {
    if (!m_window) return false;
    std::vector<View*> ribbon_focusables;
    if (m_preview_edit_btn && m_preview_edit_btn->is_visible() && m_preview_edit_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_edit_btn.get());
    }
    if (m_preview_open_btn && m_preview_open_btn->is_visible() && m_preview_open_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_open_btn.get());
    }
    if (m_preview_refresh_btn && m_preview_refresh_btn->is_visible() && m_preview_refresh_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_refresh_btn.get());
    }
    if (m_preview_toggle_btn && m_preview_toggle_btn->is_visible() && m_preview_toggle_btn->is_focusable()) {
        ribbon_focusables.push_back(m_preview_toggle_btn.get());
    }
    if (ribbon_focusables.empty()) return false;

    View* cur = m_window->get_focused_view();
    auto it = std::find(ribbon_focusables.begin(), ribbon_focusables.end(), cur);
    if (it != ribbon_focusables.end()) {
        if (it + 1 != ribbon_focusables.end()) {
            m_window->set_focused_view(*(it + 1));
        }
        return true;
    }
    m_window->set_focused_view(ribbon_focusables.front());
    return true;
}

bool MillerView::focus_preview_content() {
    if (!m_preview_layout || !m_window) return false;
    std::vector<View*> content_focusables;
    m_preview_layout->collect_focusable_views(content_focusables);
    if (content_focusables.empty()) return false;
    set_preview_focused(true);
    m_window->set_focused_view(content_focusables.front());
    return true;
}



bool MillerView::scroll_preview(double delta) {
    if (m_preview_scroll && m_preview_scroll->is_visible()) {
        return m_preview_scroll->on_scroll(delta);
    }
    return false;
}

bool MillerView::is_preview_scroll_at_top() const {
    if (m_preview_scroll && m_preview_scroll->is_visible()) {
        return m_preview_scroll->get_scroll_y() <= 0.0;
    }
    return true;
}

bool MillerView::trigger_active_action() {
    auto item = get_current_selected_item();
    if (item && item->has_action) {
        item->last_action_message = "Done at " + std::to_string(std::time(nullptr));
        if (m_active_action_feedback) {
            m_active_action_feedback->set_text(item->last_action_message);
        }
        rebuild_preview_column();
        notify_state_changed();
        return true;
    }
    return false;
}

} // namespace miqu
