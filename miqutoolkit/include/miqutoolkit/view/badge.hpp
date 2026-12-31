#pragma once

#include "miqutoolkit/view/view.hpp"
#include "miqutoolkit/view/view_builder.hpp"
#include <functional>
#include <string>

namespace miqu {

enum class BadgeTone {
    Neutral,
    Primary,
    Secondary,
    Success,
    Warning,
    Error,
    Info
};

class Badge : public View {
public:
    Badge() = default;
    explicit Badge(std::string text, BadgeTone tone = BadgeTone::Neutral)
        : m_text(std::move(text)), m_tone(tone) {}

    void set_text(std::string text) { m_text = std::move(text); request_redraw(); }
    const std::string& get_text() const { return m_text; }

    void set_tone(BadgeTone tone) { m_tone = tone; request_redraw(); }
    BadgeTone get_tone() const { return m_tone; }

    void set_custom_colors(const Color& bg, const Color& fg) {
        m_has_custom_colors = true;
        m_bg = bg;
        m_fg = fg;
        request_redraw();
    }

    void set_text_size(int size) { m_text_size = size; request_redraw(); }
    void set_outlined(bool outlined) { m_outlined = outlined; request_redraw(); }

    Size measure_size() const override;
    void draw(cairo_t* cr, const Rect& bounds) override;

protected:
    std::string m_text;
    BadgeTone m_tone = BadgeTone::Neutral;
    bool m_has_custom_colors = false;
    Color m_bg;
    Color m_fg;
    int m_text_size = -1;
    bool m_outlined = false;
};

class Chip : public Badge {
public:
    Chip();
    explicit Chip(std::string text, BadgeTone tone = BadgeTone::Neutral);

    void set_selectable(bool s) { m_selectable = s; }
    bool is_selectable() const { return m_selectable; }
    void set_selected(bool s, bool notify = false);
    bool is_selected() const { return m_selected; }

    void set_closable(bool c) { m_closable = c; request_redraw(); }
    bool is_closable() const { return m_closable; }

    void set_on_selected_changed(std::function<void(bool)> cb) { m_on_selected_changed = std::move(cb); }
    void set_on_close_listener(std::function<void()> cb) { m_on_close = std::move(cb); }

    Size measure_size() const override;
    void draw(cairo_t* cr, const Rect& bounds) override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    bool on_key(const KeyPressEvent& event) override;
    void on_focus_changed(bool focused) override { (void)focused; request_redraw(); }
    PointerShape get_cursor_shape(int lx, int ly) const override {
        (void)lx; (void)ly;
        return is_enabled() ? PointerShape::Pointer : PointerShape::Default;
    }

private:
    bool m_selectable = false;
    bool m_selected = false;
    bool m_closable = false;
    bool m_hovered = false;
    bool m_close_hovered = false;
    bool m_pressed = false;
    std::function<void(bool)> m_on_selected_changed;
    std::function<void()> m_on_close;
};

class BadgeBuilder : public ViewBuilder<BadgeBuilder, Badge> {
public:
    using ViewBuilder<BadgeBuilder, Badge>::ViewBuilder;

    static std::shared_ptr<BadgeBuilder> create(std::string text = "", BadgeTone tone = BadgeTone::Neutral) {
        auto b = std::make_shared<BadgeBuilder>();
        if (!text.empty()) b->m_view->set_text(std::move(text));
        b->m_view->set_tone(tone);
        return b;
    }

    std::shared_ptr<BadgeBuilder> text(std::string t) { m_view->set_text(std::move(t)); return shared_from_this(); }
    std::shared_ptr<BadgeBuilder> tone(BadgeTone t) { m_view->set_tone(t); return shared_from_this(); }
    std::shared_ptr<BadgeBuilder> textSize(int s) { m_view->set_text_size(s); return shared_from_this(); }
    std::shared_ptr<BadgeBuilder> outlined(bool o = true) { m_view->set_outlined(o); return shared_from_this(); }
    std::shared_ptr<BadgeBuilder> colors(const Color& bg, const Color& fg) {
        m_view->set_custom_colors(bg, fg);
        return shared_from_this();
    }
};

class ChipBuilder : public ViewBuilder<ChipBuilder, Chip> {
public:
    using ViewBuilder<ChipBuilder, Chip>::ViewBuilder;

    static std::shared_ptr<ChipBuilder> create(std::string text = "", BadgeTone tone = BadgeTone::Neutral) {
        auto b = std::make_shared<ChipBuilder>();
        if (!text.empty()) b->m_view->set_text(std::move(text));
        b->m_view->set_tone(tone);
        return b;
    }

    std::shared_ptr<ChipBuilder> text(std::string t) { m_view->set_text(std::move(t)); return shared_from_this(); }
    std::shared_ptr<ChipBuilder> tone(BadgeTone t) { m_view->set_tone(t); return shared_from_this(); }
    std::shared_ptr<ChipBuilder> textSize(int s) { m_view->set_text_size(s); return shared_from_this(); }
    std::shared_ptr<ChipBuilder> outlined(bool o = true) { m_view->set_outlined(o); return shared_from_this(); }
    std::shared_ptr<ChipBuilder> selectable(bool s = true) { m_view->set_selectable(s); return shared_from_this(); }
    std::shared_ptr<ChipBuilder> selected(bool s = true) { m_view->set_selected(s, false); return shared_from_this(); }
    std::shared_ptr<ChipBuilder> closable(bool c = true) { m_view->set_closable(c); return shared_from_this(); }
    std::shared_ptr<ChipBuilder> onSelectedChanged(std::function<void(bool)> cb) {
        m_view->set_on_selected_changed(std::move(cb));
        return shared_from_this();
    }
    std::shared_ptr<ChipBuilder> onClose(std::function<void()> cb) {
        m_view->set_on_close_listener(std::move(cb));
        return shared_from_this();
    }
};

} // namespace miqu
