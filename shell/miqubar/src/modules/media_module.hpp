#pragma once

#include "miqutoolkit/view/button.hpp"
#include "miqutoolkit/system/mpris_manager.hpp"
#include <functional>
#include <string>

namespace miqubar {

class MediaModuleView : public miqu::Button {
public:
    explicit MediaModuleView(std::function<void()> on_open_media);
    ~MediaModuleView() override;

    bool on_mouse_button(int lx, int ly, miqu::MouseButton button, bool pressed, const miqu::Rect& bounds) override;

private:
    void apply_player_state(const miqu::MprisPlayerInfo& active);

    std::function<void()> m_on_open_media;
    miqu::MprisPlayerInfo m_active;
};

} // namespace miqubar
