#pragma once

#include "paint_canvas.hpp"

#include <atomic>
#include <miqutoolkit/miqutoolkit.hpp>
#include <memory>
#include <string>
#include <vector>

namespace miqu {

struct PaintAppConfig {
    int window_width = 1160;
    int window_height = 780;
    int canvas_width = 960;
    int canvas_height = 600;
    bool show_status_bar = true;
};

class ColorSwatchView : public View {
public:
    ColorSwatchView(const Color& col,
                    std::function<void(const Color&)> on_left,
                    std::function<void(const Color&)> on_right)
        : m_color(col), m_on_left(std::move(on_left)), m_on_right(std::move(on_right)) {}

    void set_color(const Color& c) { m_color = c; request_redraw(); }
    const Color& color() const { return m_color; }

    void draw(cairo_t* cr, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;

private:
    Color m_color;
    bool m_hovered = false;
    std::function<void(const Color&)> m_on_left;
    std::function<void(const Color&)> m_on_right;
};

class PaintApp {
public:
    PaintApp(std::shared_ptr<AppEngine> engine, std::string initial_file = "");
    ~PaintApp() { if (m_alive) *m_alive = false; }
    bool init();
    void sync_theme();

private:
    enum class PromptMode { None, Open, SaveAs };

    void setup_ui();
    void load_app_config();
    void update_title();
    void update_tool_buttons();
    void update_size_buttons();
    void update_fill_button();
    void update_color_previews();
    void update_status_bar(int cx = -1, int cy = -1, bool inside = false);

    void new_document();
    void open_with_portal();
    void save_document();
    void save_with_portal();
    bool open_file(const std::string& path);
    bool save_file(const std::string& path);

    void show_prompt(PromptMode mode, const std::string& initial_text = "");
    void hide_prompt();
    void submit_prompt();
    bool handle_key_press(const KeyPressEvent& ev);

    std::shared_ptr<AppEngine> m_engine;
    std::shared_ptr<Window> m_window;
    PaintAppConfig m_app_config;

    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<AppHeaderBar> m_header_bar;
    std::shared_ptr<DividerView> m_top_divider;

    // Inline prompt
    PromptMode m_prompt_mode = PromptMode::None;
    std::shared_ptr<LinearLayout> m_prompt_bar;
    std::shared_ptr<TextView> m_prompt_label;
    std::shared_ptr<EditText> m_prompt_input;
    std::shared_ptr<Button> m_prompt_ok_btn;
    std::shared_ptr<Button> m_prompt_cancel_btn;

    // Main workspace
    std::shared_ptr<LinearLayout> m_body_row;
    std::shared_ptr<LinearLayout> m_tool_strip;
    std::shared_ptr<PaintCanvasView> m_canvas;

    struct ToolEntry {
        PaintTool tool;
        std::shared_ptr<Button> btn;
    };
    std::vector<ToolEntry> m_tool_buttons;

    struct SizeEntry {
        int size;
        std::shared_ptr<Button> btn;
    };
    std::vector<SizeEntry> m_size_buttons;
    std::shared_ptr<Button> m_fill_mode_btn;

    // Palette bar
    std::shared_ptr<LinearLayout> m_palette_bar;
    std::shared_ptr<ColorSwatchView> m_primary_swatch;
    std::shared_ptr<ColorSwatchView> m_secondary_swatch;

    // Status bar
    std::shared_ptr<LinearLayout> m_status_bar;
    std::shared_ptr<TextView> m_status_tool;
    std::shared_ptr<TextView> m_status_pos;
    std::shared_ptr<TextView> m_status_size;
    std::shared_ptr<TextView> m_status_zoom;

    std::string m_current_file;
    bool m_is_modified = false;
    bool m_portal_pending = false;
    int m_last_cx = -1;
    int m_last_cy = -1;
    bool m_last_inside = false;
    std::shared_ptr<std::atomic<bool>> m_alive = std::make_shared<std::atomic<bool>>(true);
};

} // namespace miqu
