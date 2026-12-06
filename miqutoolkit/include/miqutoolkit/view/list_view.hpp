#pragma once

#include "miqutoolkit/view/view.hpp"
#include "miqutoolkit/view/view_builder.hpp"

#include "miqutoolkit/view/selection_model.hpp"
#include "miqutoolkit/view/marquee_selection.hpp"
#include <vector>
#include <memory>
#include <functional>
#include <unordered_set>
#include <chrono>

namespace miqu {

class ListView : public View {
public:
    ListView();
    ~ListView() override;

    void set_item_height(int h) { m_item_h = std::max(16, h); }
    int get_item_height() const { return m_item_h; }

    void set_spacing(int spacing) { m_spacing = std::max(0, spacing); }
    int get_spacing() const { return m_spacing; }

    void set_item_corner_radius(int radius) { m_corner_radius = radius; }
    int get_item_corner_radius() const { return m_corner_radius; }

    void set_show_dividers(bool show) { m_show_dividers = show; }
    bool get_show_dividers() const { return m_show_dividers; }

    void set_scrollbar_enabled(bool enabled) { m_scrollbar_enabled = enabled; request_redraw(); }
    bool is_scrollbar_enabled() const { return m_scrollbar_enabled; }

    // Item management
    void set_items(std::vector<std::shared_ptr<View>> items);
    void add_item(std::shared_ptr<View> item);
    void clear_items();
    size_t get_item_count() const { return m_items.size(); }
    std::shared_ptr<View> get_item_at(size_t index) const;

    // Selection Model
    void set_selection_model(std::shared_ptr<SelectionModel> model);
    std::shared_ptr<SelectionModel> get_selection_model() const { return m_selection_model; }

    void set_selectable(bool selectable);
    bool is_selectable() const { return m_selectable; }

    void set_selection_mode(SelectionMode mode);
    SelectionMode get_selection_mode() const;
    bool is_multi_select() const;

    const std::unordered_set<int>& get_selected_indices() const;
    bool is_index_selected(int index) const;
    size_t get_selected_count() const;

    void set_selected_indices(const std::unordered_set<int>& indices);
    void add_selected_index(int index);
    void remove_selected_index(int index);
    void toggle_selected_index(int index);
    void select_range(int from, int to);
    void select_all();
    void clear_selection();

    int get_anchor_index() const;
    void set_anchor_index(int index);

    void set_selected_index(int index);
    int get_selected_index() const;
    std::shared_ptr<View> get_selected_item() const;
    std::vector<std::shared_ptr<View>> get_selected_items() const;

    void set_on_selection_changed(std::function<void(const std::unordered_set<int>&)> cb) {
        m_on_selection_changed = std::move(cb);
    }
    void set_on_cursor_changed(std::function<void(int)> cb) {
        m_on_cursor_changed = std::move(cb);
    }

    void set_keyboard_navigation_enabled(bool enabled) { m_keyboard_navigation_enabled = enabled; }
    bool is_keyboard_navigation_enabled() const { return m_keyboard_navigation_enabled; }
    void scroll_to_top() { m_scroll_y = 0.0; request_redraw(); }

    // Event listeners
    void set_bottom_padding(int px) { m_bottom_padding = std::max(0, px); }
    void set_clear_selection_on_empty_click(bool clear) { m_clear_on_empty_click = clear; }
    void set_marquee_selection_enabled(bool enabled) { m_marquee_selection_enabled = enabled; }
    bool is_marquee_selection_enabled() const { return m_marquee_selection_enabled; }
    void set_wrap_content_items(bool enabled) { m_wrap_content_items = enabled; request_redraw(); }
    bool is_wrap_content_items() const { return m_wrap_content_items; }
    void set_item_content_width_provider(std::function<int(int index, int max_row_width)> fn) {
        m_item_content_width_fn = std::move(fn);
        request_redraw();
    }
    const std::vector<std::shared_ptr<View>>& get_items() const { return m_items; }
    void set_on_item_click_listener(std::function<void(size_t index, std::shared_ptr<View> item)> cb) {
        m_on_item_click = std::move(cb);
    }
    void set_on_item_double_click_listener(std::function<void(size_t index, std::shared_ptr<View> item)> cb) {
        m_on_item_double_click = std::move(cb);
    }
    void set_on_item_context_click_listener(std::function<void(size_t index, std::shared_ptr<View> item, int x, int y)> cb) {
        m_on_item_context_click = std::move(cb);
    }
    void set_on_empty_context_click_listener(std::function<void(int x, int y)> cb) {
        m_on_empty_context_click = std::move(cb);
    }

    void draw(cairo_t* cr, const Rect& bounds) override;
    Size measure_size() const override;
    Size measure_size(int avail_width) const override;
    bool on_key(const KeyPressEvent& event) override;
    bool on_mouse_move(int lx, int ly, const Rect& bounds) override;
    bool on_mouse_button(int lx, int ly, MouseButton button, bool pressed, const Rect& bounds) override;
    bool on_scroll(double delta, uint32_t axis_source = 0) override;
    bool on_scroll_stop(uint32_t axis_source = 0) override;
    bool on_touch(const TouchEvent& event, const Rect& bounds) override;

private:
    void setup_selection_model_listeners();
    void teardown_selection_model_listeners();
    void ensure_visible(int viewport_height);
    int item_at(int lx, int ly, const Rect& bounds) const;
    int item_content_width(int index, int max_row_width) const;
    Rect item_rect_at(int index, const Rect& bounds) const;
    void handle_item_left_click(int idx, bool is_shift, bool is_ctrl);

    int m_item_h = 44;
    int m_spacing = 2;
    int m_corner_radius = 6;
    bool m_show_dividers = false;
    bool m_scrollbar_enabled = true;

    bool m_selectable = true;
    bool m_keyboard_navigation_enabled = true;
    std::shared_ptr<SelectionModel> m_selection_model;
    size_t m_selection_listener_id = 0;
    size_t m_cursor_listener_id = 0;

    int m_hovered_index = -1;
    std::function<void(const std::unordered_set<int>&)> m_on_selection_changed;
    std::function<void(int)> m_on_cursor_changed;

    int32_t m_touch_id = -1;
    double m_touch_start_x = 0.0;
    double m_touch_start_y = 0.0;
    double m_touch_last_y = 0.0;
    bool m_touch_scrolling = false;
    double m_scroll_y = 0.0;

    mutable int m_last_height = 0;
    bool m_scroll_to_selected = false;

    int m_bottom_padding = 0;
    bool m_clear_on_empty_click = false;
    bool m_marquee_selection_enabled = true;
    bool m_wrap_content_items = false;
    std::function<int(int index, int max_row_width)> m_item_content_width_fn;
    MarqueeState m_marquee;
    int m_marquee_pending_row = -1;
    std::shared_ptr<View> m_pressed_child;
    Rect m_pressed_child_bounds;
    std::shared_ptr<View> m_touched_child;
    Rect m_touched_child_bounds;
    int m_last_click_index = -1;
    std::chrono::steady_clock::time_point m_last_click_time{};

    std::vector<std::shared_ptr<View>> m_items;
    std::function<void(size_t, std::shared_ptr<View>)> m_on_item_click;
    std::function<void(size_t, std::shared_ptr<View>)> m_on_item_double_click;
    std::function<void(size_t, std::shared_ptr<View>, int, int)> m_on_item_context_click;
    std::function<void(int, int)> m_on_empty_context_click;
};

class ListViewBuilder : public ViewBuilder<ListViewBuilder, ListView> {
public:
    using ViewBuilder<ListViewBuilder, ListView>::ViewBuilder;

    static std::shared_ptr<ListViewBuilder> create() {
        return std::make_shared<ListViewBuilder>();
    }

    std::shared_ptr<ListViewBuilder> itemHeight(int h) {
        m_view->set_item_height(h);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> spacing(int spacing) {
        m_view->set_spacing(spacing);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> itemCornerRadius(int r) {
        m_view->set_item_corner_radius(r);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> showDividers(bool show) {
        m_view->set_show_dividers(show);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> scrollbar(bool enabled) {
        m_view->set_scrollbar_enabled(enabled);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> selectable(bool selectable) {
        m_view->set_selectable(selectable);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> selectionModel(std::shared_ptr<SelectionModel> model) {
        m_view->set_selection_model(std::move(model));
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> selectionMode(SelectionMode mode) {
        m_view->set_selection_mode(mode);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> multiSelect(bool enabled = true) {
        m_view->set_selection_mode(enabled ? SelectionMode::Multiple : SelectionMode::Single);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> keyboardNavigation(bool enabled) {
        m_view->set_keyboard_navigation_enabled(enabled);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> items(std::vector<std::shared_ptr<View>> items) {
        m_view->set_items(std::move(items));
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> onSelectionChanged(std::function<void(const std::unordered_set<int>&)> cb) {
        m_view->set_on_selection_changed(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> onCursorChanged(std::function<void(int)> cb) {
        m_view->set_on_cursor_changed(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> bottomPadding(int px) {
        m_view->set_bottom_padding(px);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> clearSelectionOnEmptyClick(bool clear) {
        m_view->set_clear_selection_on_empty_click(clear);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> marqueeSelection(bool enabled) {
        m_view->set_marquee_selection_enabled(enabled);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> wrapContentItems(bool enabled) {
        m_view->set_wrap_content_items(enabled);
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> onItemClick(std::function<void(size_t, std::shared_ptr<View>)> cb) {
        m_view->set_on_item_click_listener(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> onItemDoubleClick(std::function<void(size_t, std::shared_ptr<View>)> cb) {
        m_view->set_on_item_double_click_listener(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> onItemContextClick(std::function<void(size_t, std::shared_ptr<View>, int, int)> cb) {
        m_view->set_on_item_context_click_listener(std::move(cb));
        return shared_from_this();
    }

    std::shared_ptr<ListViewBuilder> onEmptyContextClick(std::function<void(int, int)> cb) {
        m_view->set_on_empty_context_click_listener(std::move(cb));
        return shared_from_this();
    }
};

} // namespace miqu
