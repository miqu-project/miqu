#pragma once

#include "miqutoolkit/view/frame_layout.hpp"
#include "miqutoolkit/view/button.hpp"
#include "miqutoolkit/view/image_view.hpp"
#include "miqutoolkit/view/slider.hpp"
#include "miqutoolkit/view/text_view.hpp"
#include "miqutoolkit/system/mpris_manager.hpp"
#include <cstdint>
#include <functional>
#include <memory>
#include <vector>

namespace miqubar {

class MediaPopupView : public miqu::FrameLayout {
public:
    explicit MediaPopupView(std::function<void()> on_close);
    ~MediaPopupView() override;

    miqu::Size measure_size() const override { return {330, 226}; }

private:
    void setup_ui();
    void update_ui(const miqu::MprisPlayerInfo& active,
                   const std::vector<miqu::MprisPlayerInfo>& all);
    void update_progress();
    void sync_progress_timer(bool should_run);

    std::function<void()> m_on_close;
    miqu::MprisPlayerInfo m_active;
    uint64_t m_progress_timer_id = 0;
    std::string m_loaded_art_path;

    std::shared_ptr<miqu::TextView> m_player_label;
    std::shared_ptr<miqu::Button> m_switch_btn;
    std::shared_ptr<miqu::Button> m_raise_btn;
    std::shared_ptr<miqu::ImageView> m_art_view;
    std::shared_ptr<miqu::TextView> m_title_label;
    std::shared_ptr<miqu::TextView> m_artist_label;
    std::shared_ptr<miqu::TextView> m_album_label;
    std::shared_ptr<miqu::Slider> m_progress_slider;
    std::shared_ptr<miqu::TextView> m_pos_label;
    std::shared_ptr<miqu::TextView> m_dur_label;
    std::shared_ptr<miqu::Button> m_prev_btn;
    std::shared_ptr<miqu::Button> m_play_pause_btn;
    std::shared_ptr<miqu::Button> m_next_btn;
};

} // namespace miqubar
