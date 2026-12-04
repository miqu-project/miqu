#include "paint_app.hpp"
#include "portal_file_chooser.hpp"

#include <xkbcommon/xkbcommon-keysyms.h>
#include <algorithm>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <thread>

namespace fs = std::filesystem;

namespace miqu {

namespace {

constexpr int kMatchParent = static_cast<int>(LayoutDimension::MatchParent);
constexpr int kWrapContent = static_cast<int>(LayoutDimension::WrapContent);

std::string tool_display_name(PaintTool t) {
    switch (t) {
        case PaintTool::Pencil: return "Pencil";
        case PaintTool::Brush: return "Brush";
        case PaintTool::Eraser: return "Eraser";
        case PaintTool::Fill: return "Fill";
        case PaintTool::Eyedropper: return "Picker";
        case PaintTool::Line: return "Line";
        case PaintTool::Rect: return "Rectangle";
        case PaintTool::Ellipse: return "Ellipse";
        case PaintTool::Select: return "Select";
        case PaintTool::Text: return "Text";
    }
    return "Pencil";
}

Color hex_rgb(uint32_t rgb) {
    float r = ((rgb >> 16) & 0xFF) / 255.0f;
    float g = ((rgb >> 8) & 0xFF) / 255.0f;
    float b = (rgb & 0xFF) / 255.0f;
    return Color(r, g, b, 1.0f);
}

} // namespace

void ColorSwatchView::draw(cairo_t* cr, const Rect& bounds) {
    cairo_save(cr);
    double r = 4.0;
    double x = bounds.x + 1.0;
    double y = bounds.y + 1.0;
    double w = std::max(4.0, bounds.width - 2.0);
    double h = std::max(4.0, bounds.height - 2.0);

    cairo_new_sub_path(cr);
    cairo_arc(cr, x + w - r, y + r, r, -M_PI * 0.5, 0.0);
    cairo_arc(cr, x + w - r, y + h - r, r, 0.0, M_PI * 0.5);
    cairo_arc(cr, x + r, y + h - r, r, M_PI * 0.5, M_PI);
    cairo_arc(cr, x + r, y + r, r, M_PI, M_PI * 1.5);
    cairo_close_path(cr);

    cairo_set_source_rgba(cr, m_color.r, m_color.g, m_color.b, m_color.a);
    cairo_fill_preserve(cr);

    const auto cfg = Config::get();
    if (m_hovered) {
        cairo_set_source_rgba(cr, cfg->colors.primary.r, cfg->colors.primary.g, cfg->colors.primary.b, 0.95);
        cairo_set_line_width(cr, 2.0);
    } else {
        cairo_set_source_rgba(cr, cfg->colors.outline.r, cfg->colors.outline.g, cfg->colors.outline.b, 0.55);
        cairo_set_line_width(cr, 1.0);
    }
    cairo_stroke(cr);
    cairo_restore(cr);
}

bool ColorSwatchView::on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) {
    if (!pressed || !bounds.contains(Point(lx, ly))) return false;
    if (button == MouseButton::Left && m_on_left) {
        m_on_left(m_color);
        return true;
    }
    if (button == MouseButton::Right && m_on_right) {
        m_on_right(m_color);
        return true;
    }
    return false;
}

bool ColorSwatchView::on_mouse_move(int lx, int ly, const Rect& bounds) {
    bool h = bounds.contains(Point(lx, ly));
    if (h != m_hovered) {
        m_hovered = h;
        request_redraw();
    }
    return h;
}

PaintApp::PaintApp(std::shared_ptr<AppEngine> engine, std::string initial_file)
    : m_engine(std::move(engine)), m_current_file(std::move(initial_file)) {}

void PaintApp::load_app_config() {
    std::string user_conf = FsUtils::get_user_config_file("miqupaint");
    std::string target_conf = fs::exists(user_conf) ? user_conf : FsUtils::get_system_config_file("miqupaint");
    std::ifstream file(target_conf);
    if (!file.is_open()) return;

    std::string line;
    std::string section;
    while (std::getline(file, line)) {
        auto hash = line.find('#');
        if (hash != std::string::npos) line = line.substr(0, hash);
        auto ltrim = line.find_first_not_of(" \t\r\n");
        if (ltrim == std::string::npos) continue;
        line = line.substr(ltrim, line.find_last_not_of(" \t\r\n") - ltrim + 1);
        if (line.front() == '[' && line.back() == ']') {
            section = line.substr(1, line.size() - 2);
            continue;
        }
        auto eq = line.find('=');
        if (eq == std::string::npos || section != "general") continue;
        std::string key = line.substr(0, eq);
        std::string val = line.substr(eq + 1);
        key.erase(std::remove_if(key.begin(), key.end(), ::isspace), key.end());
        val.erase(std::remove_if(val.begin(), val.end(), ::isspace), val.end());
        try {
            if (key == "window_width") m_app_config.window_width = std::clamp(std::stoi(val), 600, 3840);
            else if (key == "window_height") m_app_config.window_height = std::clamp(std::stoi(val), 420, 2160);
            else if (key == "canvas_width") m_app_config.canvas_width = std::clamp(std::stoi(val), 64, 4096);
            else if (key == "canvas_height") m_app_config.canvas_height = std::clamp(std::stoi(val), 64, 4096);
            else if (key == "show_status_bar") m_app_config.show_status_bar = (val == "true" || val == "1");
        } catch (...) {}
    }
}

bool PaintApp::init() {
    load_app_config();
    setup_ui();

    m_window = WindowBuilder::create()
        ->role(WindowRole::Toplevel)
        ->appId("miqupaint")
        ->title("Miqu Paint")
        ->preferredSize(m_app_config.window_width, m_app_config.window_height)
        ->keyboardInteractive(true)
        ->closeOnEscape(false)
        ->contentView(m_root_layout)
        ->onClose([this]() {
            if (m_engine) m_engine->quit();
        })
        ->onShortcut([this](const KeyPressEvent& ev) -> bool {
            return handle_key_press(ev);
        })
        ->build();

    if (!m_window) {
        std::cerr << "[miqupaint] Failed to create window.\n";
        return false;
    }

    m_engine->register_window(m_window);

    if (!m_current_file.empty()) {
        open_file(m_current_file);
    }

    update_title();
    update_tool_buttons();
    update_size_buttons();
    update_fill_button();
    update_color_previews();
    update_status_bar();

    m_window->show();
    return true;
}

void PaintApp::setup_ui() {
    auto cfg = Config::get();
    constexpr int kToolbarItemH = 28;
    const int btn_rad = std::max(0, cfg->metrics.corner_radius - 6);

    m_root_layout = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->backgroundColor(cfg->colors.background)
        ->build();

    // 1. Top Bar
    m_top_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(6)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_top_bar, LayoutParams(kMatchParent, kWrapContent));

    auto app_icon = ImageViewBuilder::create()
        ->source("applications-graphics")
        ->targetSize(20)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();
    auto app_logo_box = CardViewBuilder::create()
        ->style(CardStyle::Filled)
        ->backgroundColor(cfg->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->cornerRadius(btn_rad)
        ->tooltip("Miqu Paint")
        ->addView(app_icon)
        ->build();
    app_icon->set_layout_params(LayoutParams(20, 20, Gravity::Center));
    app_logo_box->set_focusable(false);
    m_top_bar->add_view(app_logo_box, LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));

    m_title_label = TextViewBuilder::create("Paint")
        ->bold(true)
        ->textSize(cfg->metrics.font_size)
        ->textColor(cfg->colors.on_surface)
        ->build();
    m_top_bar->add_view(m_title_label, LayoutParams(kWrapContent, kWrapContent, Gravity::CenterVertical));

    m_doc_label = TextViewBuilder::create("untitled.png")
        ->textSize(cfg->metrics.font_size - 1)
        ->textColor(cfg->colors.on_surface_variant)
        ->build();
    m_top_bar->add_view(m_doc_label, LayoutParams(kWrapContent, kWrapContent, Gravity::CenterVertical));

    auto add_icon_action = [&](const std::string& icon, const std::string& tip, const std::string& shortcut, std::function<void()> cb) {
        auto btn = ImageButtonBuilder::create()
            ->icon(icon)
            ->iconSize(17)
            ->circle(false)
            ->cornerRadius(btn_rad)
            ->backgroundColor(cfg->colors.surface_variant.with_alpha(0.30f))
            ->hoverColor(cfg->colors.surface_variant.with_alpha(0.65f))
            ->tooltip(tip)
            ->tooltipShortcut(shortcut)
            ->onClick(std::move(cb))
            ->build();
        btn->set_focusable(false);
        m_top_bar->add_view(btn, LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));
    };

    auto left_spacer = LinearLayoutBuilder::create()->build();
    m_top_bar->add_view(left_spacer, LayoutParams(8, kToolbarItemH));

    add_icon_action("document-new", "New Canvas", "Ctrl+N", [this]() { new_document(); });
    add_icon_action("document-open", "Open Image", "Ctrl+O", [this]() { open_with_portal(); });
    add_icon_action("document-save", "Save", "Ctrl+S", [this]() { save_document(); });
    add_icon_action("document-save-as", "Save As", "Ctrl+Shift+S", [this]() { save_with_portal(); });
    add_icon_action("edit-undo", "Undo", "Ctrl+Z", [this]() { if (m_canvas) m_canvas->undo(); });
    add_icon_action("edit-redo", "Redo", "Ctrl+Y", [this]() { if (m_canvas) m_canvas->redo(); });
    add_icon_action("edit-clear", "Clear Canvas", "", [this]() { if (m_canvas) m_canvas->clear_canvas(); });
    add_icon_action("zoom-in", "Zoom In", "Ctrl++", [this]() { if (m_canvas) m_canvas->zoom_in(); });
    add_icon_action("zoom-out", "Zoom Out", "Ctrl+-", [this]() { if (m_canvas) m_canvas->zoom_out(); });
    add_icon_action("zoom-original", "Reset Zoom", "Ctrl+0", [this]() { if (m_canvas) m_canvas->reset_zoom(); });

    auto right_spacer = LinearLayoutBuilder::create()->build();
    m_top_bar->add_view(right_spacer, LayoutParams(0, kToolbarItemH, 1.0f));

    m_close_btn = ImageButtonBuilder::create()
        ->icon("system-shutdown")
        ->iconSize(18)
        ->circle(false)
        ->cornerRadius(btn_rad)
        ->backgroundColor(cfg->colors.surface_variant.with_alpha(0.35f))
        ->hoverColor(cfg->colors.surface_variant.with_alpha(0.70f))
        ->tooltip("Quit Paint")
        ->onClick([this]() {
            if (m_engine) m_engine->quit();
        })
        ->build();
    m_close_btn->set_focusable(false);
    m_top_bar->add_view(m_close_btn, LayoutParams(kToolbarItemH, kToolbarItemH, Gravity::CenterVertical));

    m_top_divider = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(cfg->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(m_top_divider, LayoutParams(kMatchParent, 1));

    // 2. Inline Prompt Bar (hidden by default)
    m_prompt_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(8)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(cfg->colors.surface_variant.with_alpha(0.30f))
        ->build();
    m_prompt_label = TextViewBuilder::create("Path:")
        ->bold(true)
        ->textSize(cfg->metrics.font_size - 1)
        ->textColor(cfg->colors.on_surface)
        ->build();
    m_prompt_bar->add_view(m_prompt_label, LayoutParams(kWrapContent, kWrapContent, Gravity::CenterVertical));

    m_prompt_input = EditTextBuilder::create()
        ->hint("/path/to/image.png")
        ->multiline(false)
        ->onSubmit([this](const std::string&) { submit_prompt(); })
        ->build();
    m_prompt_bar->add_view(m_prompt_input, LayoutParams(0, 28, 1.0f));

    m_prompt_ok_btn = ButtonBuilder::create()
        ->text("OK")
        ->style(ButtonStyle::Primary)
        ->onClick([this]() { submit_prompt(); })
        ->build();
    m_prompt_bar->add_view(m_prompt_ok_btn, LayoutParams(64, 28));

    m_prompt_cancel_btn = ButtonBuilder::create()
        ->text("Cancel")
        ->style(ButtonStyle::Outlined)
        ->onClick([this]() { hide_prompt(); })
        ->build();
    m_prompt_bar->add_view(m_prompt_cancel_btn, LayoutParams(72, 28));

    m_prompt_bar->set_visibility(Visibility::Gone);
    m_root_layout->add_view(m_prompt_bar, LayoutParams(kMatchParent, kWrapContent));

    // 3. Body Row: Left Tool Strip + Canvas
    m_body_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->backgroundColor(Color::transparent())
        ->build();
    m_root_layout->add_view(m_body_row, LayoutParams(kMatchParent, 0, 1.0f));

    m_tool_strip = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->padding(8, 8, 8, 8)
        ->spacing(4)
        ->backgroundColor(cfg->colors.surface.with_alpha(0.65f))
        ->build();
    m_body_row->add_view(m_tool_strip, LayoutParams(106, kMatchParent));

    auto add_tool_btn = [&](PaintTool t, const std::string& label, const std::string& tip) {
        auto btn = ButtonBuilder::create()
            ->text(label)
            ->style(ButtonStyle::Flat)
            ->cornerRadius(btn_rad)
            ->tooltip(tip)
            ->onClick([this, t]() {
                if (m_canvas) m_canvas->set_tool(t);
                update_tool_buttons();
            })
            ->build();
        btn->set_focusable(false);
        m_tool_strip->add_view(btn, LayoutParams(kMatchParent, 28));
        m_tool_buttons.push_back({t, btn});
    };

    add_tool_btn(PaintTool::Pencil, "Pencil", "Pencil (P)");
    add_tool_btn(PaintTool::Brush, "Brush", "Brush (B)");
    add_tool_btn(PaintTool::Eraser, "Eraser", "Eraser (E)");
    add_tool_btn(PaintTool::Fill, "Fill", "Flood Fill (G)");
    add_tool_btn(PaintTool::Eyedropper, "Picker", "Color Picker (I)");
    add_tool_btn(PaintTool::Line, "Line", "Line (L)");
    add_tool_btn(PaintTool::Rect, "Rect", "Rectangle (R)");
    add_tool_btn(PaintTool::Ellipse, "Oval", "Ellipse (O)");
    add_tool_btn(PaintTool::Select, "Select", "Select & Move (S)");
    add_tool_btn(PaintTool::Text, "Text", "Text (T)");

    auto tool_div1 = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(cfg->colors.outline.with_alpha(0.25f))
        ->build();
    m_tool_strip->add_view(tool_div1, LayoutParams(kMatchParent, 1));

    auto size_row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->spacing(3)
        ->build();
    m_tool_strip->add_view(size_row, LayoutParams(kMatchParent, kWrapContent));

    for (int sz : {1, 3, 6, 12}) {
        auto sb = ButtonBuilder::create()
            ->text(std::to_string(sz))
            ->style(ButtonStyle::Outlined)
            ->cornerRadius(btn_rad)
            ->tooltip("Brush Size " + std::to_string(sz) + "px")
            ->onClick([this, sz]() {
                if (m_canvas) m_canvas->set_stroke_size(sz);
                update_size_buttons();
            })
            ->build();
        sb->set_focusable(false);
        size_row->add_view(sb, LayoutParams(0, 26, 1.0f));
        m_size_buttons.push_back({sz, sb});
    }

    m_fill_mode_btn = ButtonBuilder::create()
        ->text("Outline")
        ->style(ButtonStyle::Outlined)
        ->cornerRadius(btn_rad)
        ->tooltip("Cycle Shape Fill: Outline / Filled / Both")
        ->onClick([this]() {
            if (!m_canvas) return;
            auto cur = m_canvas->fill_mode();
            auto next = (cur == ShapeFillMode::Outline) ? ShapeFillMode::Filled
                      : (cur == ShapeFillMode::Filled) ? ShapeFillMode::Both
                      : ShapeFillMode::Outline;
            m_canvas->set_fill_mode(next);
            update_fill_button();
        })
        ->build();
    m_fill_mode_btn->set_focusable(false);
    m_tool_strip->add_view(m_fill_mode_btn, LayoutParams(kMatchParent, 28));

    auto body_div = DividerViewBuilder::create()
        ->orientation(Orientation::Vertical)
        ->thickness(1)
        ->color(cfg->colors.outline.with_alpha(0.25f))
        ->build();
    m_body_row->add_view(body_div, LayoutParams(1, kMatchParent));

    m_canvas = std::make_shared<PaintCanvasView>(m_app_config.canvas_width, m_app_config.canvas_height);
    m_canvas->set_on_state_changed([this]() {
        m_is_modified = true;
        update_title();
        update_tool_buttons();
        update_status_bar(m_last_cx, m_last_cy, m_last_inside);
    });
    m_canvas->set_on_colors_changed([this]() {
        update_color_previews();
    });
    m_canvas->set_on_cursor_moved([this](int cx, int cy, bool inside) {
        m_last_cx = cx;
        m_last_cy = cy;
        m_last_inside = inside;
        update_status_bar(cx, cy, inside);
    });
    m_body_row->add_view(m_canvas, LayoutParams(0, kMatchParent, 1.0f));

    // 4. Bottom Color Palette Bar
    auto pal_div = DividerViewBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->thickness(1)
        ->color(cfg->colors.outline.with_alpha(0.25f))
        ->build();
    m_root_layout->add_view(pal_div, LayoutParams(kMatchParent, 1));

    m_palette_bar = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(12, 6, 12, 6)
        ->spacing(6)
        ->gravity(Gravity::CenterVertical)
        ->backgroundColor(cfg->colors.surface.with_alpha(0.65f))
        ->build();
    m_root_layout->add_view(m_palette_bar, LayoutParams(kMatchParent, kWrapContent));

    m_primary_swatch = std::make_shared<ColorSwatchView>(
        m_canvas->primary_color(),
        nullptr,
        nullptr
    );
    m_primary_swatch->set_tooltip("Primary Color (Left-Click Palette)");
    m_palette_bar->add_view(m_primary_swatch, LayoutParams(26, 26, Gravity::CenterVertical));

    m_secondary_swatch = std::make_shared<ColorSwatchView>(
        m_canvas->secondary_color(),
        nullptr,
        nullptr
    );
    m_secondary_swatch->set_tooltip("Secondary Color (Right-Click Palette)");
    m_palette_bar->add_view(m_secondary_swatch, LayoutParams(22, 22, Gravity::CenterVertical));

    auto swap_btn = ButtonBuilder::create()
        ->text("Swap")
        ->style(ButtonStyle::Outlined)
        ->cornerRadius(btn_rad)
        ->tooltip("Swap Primary & Secondary Colors (X)")
        ->onClick([this]() {
            if (m_canvas) m_canvas->swap_colors();
        })
        ->build();
    swap_btn->set_focusable(false);
    m_palette_bar->add_view(swap_btn, LayoutParams(54, 24, Gravity::CenterVertical));

    const uint32_t palette_hex[] = {
        0x000000, 0x7F7F7F, 0x880015, 0xED1C24, 0xFF7F27, 0xFFF200, 0x22B14C, 0x00A2E8, 0x3F48CC, 0xA349A4,
        0xFFFFFF, 0xC3C3C3, 0xB97A57, 0xFFAEC9, 0xFFC90E, 0xEFE4B0, 0xB5E61D, 0x99D9EA, 0x7092BE, 0xC8BFE7
    };
    for (uint32_t rgb : palette_hex) {
        auto sw = std::make_shared<ColorSwatchView>(
            hex_rgb(rgb),
            [this](const Color& c) {
                if (m_canvas) {
                    m_canvas->set_primary_color(c);
                    update_color_previews();
                }
            },
            [this](const Color& c) {
                if (m_canvas) {
                    m_canvas->set_secondary_color(c);
                    update_color_previews();
                }
            }
        );
        m_palette_bar->add_view(sw, LayoutParams(22, 22, Gravity::CenterVertical));
    }

    // 5. Status Bar
    if (m_app_config.show_status_bar) {
        auto st_div = DividerViewBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->thickness(1)
            ->color(cfg->colors.outline.with_alpha(0.20f))
            ->build();
        m_root_layout->add_view(st_div, LayoutParams(kMatchParent, 1));

        m_status_bar = LinearLayoutBuilder::create()
            ->orientation(Orientation::Horizontal)
            ->padding(12, 4, 12, 4)
            ->spacing(16)
            ->gravity(Gravity::CenterVertical)
            ->backgroundColor(cfg->colors.surface.with_alpha(0.45f))
            ->build();
        m_root_layout->add_view(m_status_bar, LayoutParams(kMatchParent, kWrapContent));

        m_status_tool = TextViewBuilder::create("Pencil")
            ->textSize(12)
            ->textColor(cfg->colors.on_surface_variant)
            ->build();
        m_status_pos = TextViewBuilder::create("")
            ->textSize(12)
            ->textColor(cfg->colors.on_surface_variant)
            ->build();
        m_status_size = TextViewBuilder::create("960 x 600 px")
            ->textSize(12)
            ->textColor(cfg->colors.on_surface_variant)
            ->build();
        m_status_zoom = TextViewBuilder::create("100%")
            ->textSize(12)
            ->textColor(cfg->colors.on_surface_variant)
            ->build();

        m_status_bar->add_view(m_status_tool, LayoutParams(80, kWrapContent));
        m_status_bar->add_view(m_status_pos, LayoutParams(110, kWrapContent));
        auto st_spacer = LinearLayoutBuilder::create()->build();
        m_status_bar->add_view(st_spacer, LayoutParams(0, 16, 1.0f));
        m_status_bar->add_view(m_status_size, LayoutParams(kWrapContent, kWrapContent));
        m_status_bar->add_view(m_status_zoom, LayoutParams(kWrapContent, kWrapContent));
    }
}

void PaintApp::sync_theme() {
    auto cfg = Config::get();
    if (m_root_layout) m_root_layout->set_background_color(cfg->colors.background);
    if (m_window) m_window->schedule_redraw();
}

void PaintApp::update_title() {
    std::string name = m_current_file.empty()
        ? "untitled.png"
        : fs::path(m_current_file).filename().string();
    if (m_is_modified) name += " ●";
    if (m_doc_label) m_doc_label->set_text(name);
    if (m_window) m_window->set_title("Miqu Paint — " + name);
}

void PaintApp::update_tool_buttons() {
    if (!m_canvas) return;
    PaintTool cur = m_canvas->tool();
    for (auto& entry : m_tool_buttons) {
        if (entry.btn) {
            entry.btn->set_style(entry.tool == cur ? ButtonStyle::Primary : ButtonStyle::Flat);
        }
    }
}

void PaintApp::update_size_buttons() {
    if (!m_canvas) return;
    int cur = m_canvas->stroke_size();
    for (auto& entry : m_size_buttons) {
        if (entry.btn) {
            entry.btn->set_style(entry.size == cur ? ButtonStyle::Primary : ButtonStyle::Outlined);
        }
    }
}

void PaintApp::update_fill_button() {
    if (!m_canvas || !m_fill_mode_btn) return;
    switch (m_canvas->fill_mode()) {
        case ShapeFillMode::Outline: m_fill_mode_btn->set_text("Outline"); break;
        case ShapeFillMode::Filled:  m_fill_mode_btn->set_text("Filled"); break;
        case ShapeFillMode::Both:    m_fill_mode_btn->set_text("Both"); break;
    }
}

void PaintApp::update_color_previews() {
    if (!m_canvas) return;
    if (m_primary_swatch) m_primary_swatch->set_color(m_canvas->primary_color());
    if (m_secondary_swatch) m_secondary_swatch->set_color(m_canvas->secondary_color());
}

void PaintApp::update_status_bar(int cx, int cy, bool inside) {
    if (!m_app_config.show_status_bar || !m_canvas) return;
    if (m_status_tool) m_status_tool->set_text(tool_display_name(m_canvas->tool()));
    if (m_status_pos) {
        m_status_pos->set_text(inside ? (std::to_string(cx) + ", " + std::to_string(cy) + " px") : "");
    }
    if (m_status_size) {
        m_status_size->set_text(std::to_string(m_canvas->canvas_width()) + " x " + std::to_string(m_canvas->canvas_height()) + " px");
    }
    if (m_status_zoom) {
        int pct = static_cast<int>(std::round(m_canvas->zoom() * 100.0));
        m_status_zoom->set_text(std::to_string(pct) + "%");
    }
}

void PaintApp::new_document() {
    if (!m_canvas) return;
    m_canvas->new_canvas(m_app_config.canvas_width, m_app_config.canvas_height);
    m_current_file.clear();
    m_is_modified = false;
    update_title();
    update_status_bar();
}

void PaintApp::open_with_portal() {
    if (m_portal_pending) return;
    m_portal_pending = true;
    std::string dir = m_current_file.empty() ? "" : fs::path(m_current_file).parent_path().string();
    std::thread([this, dir]() {
        auto res = PortalFileChooser::pick_open_file("Open Image", dir);
        if (m_engine) {
            m_engine->post([this, res]() {
                m_portal_pending = false;
                if (res.available) {
                    if (res.accepted && !res.path.empty()) open_file(res.path);
                } else {
                    show_prompt(PromptMode::Open, m_current_file);
                }
            });
        }
    }).detach();
}

void PaintApp::save_document() {
    if (m_current_file.empty()) {
        save_with_portal();
        return;
    }
    save_file(m_current_file);
}

void PaintApp::save_with_portal() {
    if (m_portal_pending) return;
    m_portal_pending = true;
    std::string dir = m_current_file.empty() ? "" : fs::path(m_current_file).parent_path().string();
    std::string name = m_current_file.empty() ? "Untitled.png" : fs::path(m_current_file).filename().string();
    std::thread([this, dir, name]() {
        auto res = PortalFileChooser::pick_save_file("Save Image", name, dir);
        if (m_engine) {
            m_engine->post([this, res]() {
                m_portal_pending = false;
                if (res.available) {
                    if (res.accepted && !res.path.empty()) save_file(res.path);
                } else {
                    show_prompt(PromptMode::SaveAs, m_current_file.empty() ? "untitled.png" : m_current_file);
                }
            });
        }
    }).detach();
}

bool PaintApp::open_file(const std::string& path) {
    if (!m_canvas || path.empty()) return false;
    if (!m_canvas->load_image(path)) {
        std::cerr << "[miqupaint] Failed to open image: " << path << "\n";
        return false;
    }
    m_current_file = path;
    m_is_modified = false;
    update_title();
    update_status_bar();
    return true;
}

bool PaintApp::save_file(const std::string& path) {
    if (!m_canvas || path.empty()) return false;
    m_canvas->commit_selection();
    m_canvas->commit_text();
    if (!m_canvas->save_image(path)) {
        std::cerr << "[miqupaint] Failed to save image: " << path << "\n";
        return false;
    }
    m_current_file = path;
    m_is_modified = false;
    update_title();
    return true;
}

void PaintApp::show_prompt(PromptMode mode, const std::string& initial_text) {
    m_prompt_mode = mode;
    if (m_prompt_label) {
        m_prompt_label->set_text(mode == PromptMode::Open ? "Open:" : "Save As:");
    }
    if (m_prompt_input) {
        m_prompt_input->set_text(initial_text);
        m_prompt_input->set_focused(true);
    }
    if (m_prompt_bar) {
        m_prompt_bar->set_visibility(Visibility::Visible);
    }
    if (m_window && m_prompt_input) {
        m_window->set_focused_view(m_prompt_input.get());
        m_window->schedule_redraw();
    }
}

void PaintApp::hide_prompt() {
    m_prompt_mode = PromptMode::None;
    if (m_prompt_bar) {
        m_prompt_bar->set_visibility(Visibility::Gone);
    }
    if (m_window && m_canvas) {
        m_window->set_focused_view(m_canvas.get());
        m_window->schedule_redraw();
    }
}

void PaintApp::submit_prompt() {
    if (!m_prompt_input) return;
    std::string path = m_prompt_input->get_text();
    PromptMode mode = m_prompt_mode;
    hide_prompt();
    if (path.empty()) return;
    if (mode == PromptMode::Open) open_file(path);
    else if (mode == PromptMode::SaveAs) save_file(path);
}

bool PaintApp::handle_key_press(const KeyPressEvent& ev) {
    if (!ev.pressed) return false;

    if (m_prompt_mode != PromptMode::None) {
        if (ev.keysym == XKB_KEY_Escape) {
            hide_prompt();
            return true;
        }
        return false;
    }

    if (m_canvas && m_canvas->is_text_active()) {
        return false; // Let canvas handle text input / Enter / Esc
    }

    if (ev.has_ctrl()) {
        if (ev.keysym == XKB_KEY_n || ev.keysym == XKB_KEY_N) { new_document(); return true; }
        if (ev.keysym == XKB_KEY_o || ev.keysym == XKB_KEY_O) { open_with_portal(); return true; }
        if (ev.keysym == XKB_KEY_s || ev.keysym == XKB_KEY_S) {
            if (ev.has_shift()) save_with_portal();
            else save_document();
            return true;
        }
        if (ev.keysym == XKB_KEY_z || ev.keysym == XKB_KEY_Z) {
            if (m_canvas) {
                if (ev.has_shift()) m_canvas->redo();
                else m_canvas->undo();
            }
            return true;
        }
        if (ev.keysym == XKB_KEY_y || ev.keysym == XKB_KEY_Y) {
            if (m_canvas) m_canvas->redo();
            return true;
        }
        if (ev.keysym == XKB_KEY_plus || ev.keysym == XKB_KEY_equal) {
            if (m_canvas) m_canvas->zoom_in();
            return true;
        }
        if (ev.keysym == XKB_KEY_minus) {
            if (m_canvas) m_canvas->zoom_out();
            return true;
        }
        if (ev.keysym == XKB_KEY_0) {
            if (m_canvas) m_canvas->reset_zoom();
            return true;
        }
        return false;
    }

    if (!ev.has_alt() && m_canvas) {
        PaintTool next = m_canvas->tool();
        bool set = true;
        switch (ev.keysym) {
            case XKB_KEY_p: case XKB_KEY_P: next = PaintTool::Pencil; break;
            case XKB_KEY_b: case XKB_KEY_B: next = PaintTool::Brush; break;
            case XKB_KEY_e: case XKB_KEY_E: next = PaintTool::Eraser; break;
            case XKB_KEY_g: case XKB_KEY_G: next = PaintTool::Fill; break;
            case XKB_KEY_i: case XKB_KEY_I: next = PaintTool::Eyedropper; break;
            case XKB_KEY_l: case XKB_KEY_L: next = PaintTool::Line; break;
            case XKB_KEY_r: case XKB_KEY_R: next = PaintTool::Rect; break;
            case XKB_KEY_o: case XKB_KEY_O: next = PaintTool::Ellipse; break;
            case XKB_KEY_s: case XKB_KEY_S: next = PaintTool::Select; break;
            case XKB_KEY_t: case XKB_KEY_T: next = PaintTool::Text; break;
            case XKB_KEY_x: case XKB_KEY_X:
                m_canvas->swap_colors();
                return true;
            case XKB_KEY_bracketleft:
                m_canvas->set_stroke_size(m_canvas->stroke_size() - 1);
                update_size_buttons();
                return true;
            case XKB_KEY_bracketright:
                m_canvas->set_stroke_size(m_canvas->stroke_size() + 1);
                update_size_buttons();
                return true;
            default: set = false; break;
        }
        if (set) {
            m_canvas->set_tool(next);
            update_tool_buttons();
            return true;
        }
    }

    return false;
}

} // namespace miqu
