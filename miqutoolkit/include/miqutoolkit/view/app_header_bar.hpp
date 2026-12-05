#pragma once

#include "miqutoolkit/view/card_view.hpp"
#include "miqutoolkit/view/image_button.hpp"
#include "miqutoolkit/view/image_view.hpp"
#include "miqutoolkit/view/linear_layout.hpp"
#include "miqutoolkit/view/text_view.hpp"

#include <functional>
#include <memory>
#include <string>

namespace miqu {

/**
 * Standard top header bar shared across Miqu desktop applications:
 * [Back?] [App Icon] [Title] [Subtitle?] [Left Actions...] <--Spacer--> [Right Actions...] [Close]
 */
class AppHeaderBar : public LinearLayout {
public:
    AppHeaderBar(const std::string& icon_name,
                 const std::string& title,
                 const std::string& close_tooltip = "Quit");
    ~AppHeaderBar() override = default;

    void set_title(const std::string& title);
    void set_subtitle(const std::string& subtitle);
    void set_back_visible(bool visible);
    void set_on_back(std::function<void()> cb);
    void set_on_close(std::function<void()> cb);

    void add_left_view(std::shared_ptr<View> view, const LayoutParams& params);
    void add_right_view(std::shared_ptr<View> view, const LayoutParams& params);

    void sync_theme();

    std::shared_ptr<ImageButton> back_button() const { return m_back_btn; }
    std::shared_ptr<ImageButton> close_button() const { return m_close_btn; }

private:
    std::shared_ptr<ImageButton> m_back_btn;
    std::shared_ptr<ImageView> m_app_icon;
    std::shared_ptr<CardView> m_logo_box;
    std::shared_ptr<TextView> m_title_label;
    std::shared_ptr<TextView> m_subtitle_label;
    std::shared_ptr<LinearLayout> m_left_slot;
    std::shared_ptr<LinearLayout> m_right_slot;
    std::shared_ptr<ImageButton> m_close_btn;
    std::function<void()> m_on_back;
    std::function<void()> m_on_close;
};

} // namespace miqu
