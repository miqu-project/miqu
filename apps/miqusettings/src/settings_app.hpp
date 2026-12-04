#pragma once

#include "miller_view.hpp"
#include <miqutoolkit/miqutoolkit.hpp>
#include <memory>

namespace miqu {

class SettingsApp {
public:
    explicit SettingsApp(std::shared_ptr<AppEngine> engine);
    ~SettingsApp() = default;

    bool init();
    void sync_theme();
    bool navigate_to(const std::string& category, const std::string& item = "", bool expand_leaf = false);
    void handle_key_press(const KeyPressEvent& event);

    std::shared_ptr<Window> get_window() const { return m_window; }

private:
    void setup_ui();
    void update_header();

    std::shared_ptr<AppEngine> m_engine;
    std::shared_ptr<Window> m_window;

    std::shared_ptr<LinearLayout> m_root_layout;
    std::shared_ptr<LinearLayout> m_top_bar;
    std::shared_ptr<ImageView> m_app_icon;
    std::shared_ptr<CardView> m_app_logo_box;
    std::shared_ptr<SearchView> m_search_view;
    std::shared_ptr<ImageButton> m_close_btn;
    std::shared_ptr<DividerView> m_top_divider;
    std::shared_ptr<MillerView> m_miller_view;
};

} // namespace miqu
