#pragma once

#include "core/widget.hpp"
#include "miqutoolkit/system/mpris_manager.hpp"
#include <memory>
#include <string>
#include <vector>

namespace miqudesk {

class MediaWidget : public Widget {
public:
    MediaWidget();
    ~MediaWidget() override;

    std::string get_id() const override { return "media"; }
    std::string get_title() const override { return "Media Player"; }
    std::shared_ptr<miqu::View> get_view() override { return m_card; }

    void tick() override;
    void on_config_reload() override;

private:
    void update_ui(const miqu::MprisPlayerInfo& active,
                   const std::vector<miqu::MprisPlayerInfo>& all);
    void update_progress();

    miqu::MprisPlayerInfo m_active;
    std::string m_loaded_art_path;

    std::shared_ptr<miqu::CardView> m_card;
    std::shared_ptr<miqu::CardView> m_badge_card;
    std::shared_ptr<miqu::TextView> m_badge_text;
    std::shared_ptr<miqu::Button> m_switch_btn;
    std::shared_ptr<miqu::ImageView> m_art_view;
    std::shared_ptr<miqu::TextView> m_title_text;
    std::shared_ptr<miqu::TextView> m_artist_text;
    std::shared_ptr<miqu::Slider> m_progress_slider;
    std::shared_ptr<miqu::TextView> m_time_text;
    std::shared_ptr<miqu::Button> m_prev_btn;
    std::shared_ptr<miqu::Button> m_play_pause_btn;
    std::shared_ptr<miqu::Button> m_next_btn;
};

} // namespace miqudesk
