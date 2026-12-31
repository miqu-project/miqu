#include "media_module.hpp"
#include "../config/bar_config.hpp"
#include "miqutoolkit/core/config.hpp"
#include <algorithm>

namespace miqubar {

namespace {

std::string truncate_utf8_approx(const std::string& s, size_t max_chars) {
    size_t chars = 0;
    size_t i = 0;
    while (i < s.size()) {
        if ((static_cast<unsigned char>(s[i]) & 0xC0) != 0x80) {
            if (chars == max_chars) break;
            ++chars;
        }
        ++i;
    }
    if (i >= s.size()) return s;
    if (max_chars <= 3) {
        size_t cut = 0;
        size_t c = 0;
        while (cut < s.size()) {
            if ((static_cast<unsigned char>(s[cut]) & 0xC0) != 0x80) {
                if (c == max_chars) break;
                ++c;
            }
            ++cut;
        }
        return s.substr(0, cut);
    }
    size_t target = max_chars - 3;
    size_t cut = 0;
    size_t c = 0;
    while (cut < s.size()) {
        if ((static_cast<unsigned char>(s[cut]) & 0xC0) != 0x80) {
            if (c == target) break;
            ++c;
        }
        ++cut;
    }
    return s.substr(0, cut) + "...";
}

} // namespace

MediaModuleView::MediaModuleView(std::function<void()> on_open_media)
    : m_on_open_media(std::move(on_open_media)) {
    const auto& cfg = BarConfig::get();
    int item_h = cfg.get_item_height();

    auto toolkit_cfg = miqu::Config::get();
    int font_sz = (toolkit_cfg && toolkit_cfg->metrics.font_size > 0)
                      ? toolkit_cfg->metrics.font_size
                      : cfg.font_size;

    set_flat(true);
    set_text_size(font_sz);
    set_icon_size(18);
    set_padding(10, 2);
    set_layout_params(miqu::LayoutParams(
        static_cast<int>(miqu::LayoutDimension::WrapContent),
        item_h
    ));
    set_focusable(false);
    set_on_click_listener(m_on_open_media);

    miqu::MprisManager::get().add_listener(this, [this](const miqu::MprisPlayerInfo& active,
                                                        const std::vector<miqu::MprisPlayerInfo>&) {
        apply_player_state(active);
    });

    apply_player_state(miqu::MprisManager::get().get_active_player());
}

MediaModuleView::~MediaModuleView() {
    miqu::MprisManager::get().remove_listener(this);
}

void MediaModuleView::apply_player_state(const miqu::MprisPlayerInfo& active) {
    m_active = active;

    if (!active.is_valid()) {
        set_visibility(miqu::Visibility::Gone);
        set_text("");
        set_tooltip("");
        request_redraw();
        return;
    }

    set_visibility(miqu::Visibility::Visible);

    const auto& cfg = BarConfig::get();
    std::string label;
    if (!active.title.empty() && !active.artist.empty()) {
        label = active.title + " - " + active.artist;
    } else if (!active.title.empty()) {
        label = active.title;
    } else if (!active.identity.empty()) {
        label = active.identity;
    } else {
        label = "Media";
    }

    set_text(truncate_utf8_approx(label, static_cast<size_t>(std::max(8, cfg.media_max_chars))));

    if (active.status == miqu::MprisPlaybackStatus::Playing) {
        set_icon("media-playback-start-symbolic");
    } else if (active.status == miqu::MprisPlaybackStatus::Paused) {
        set_icon("media-playback-pause-symbolic");
    } else {
        set_icon("audio-x-generic-symbolic");
    }

    std::string tip = active.title.empty() ? active.identity : active.title;
    if (!active.artist.empty()) tip += "\n" + active.artist;
    if (!active.identity.empty()) tip += " (" + active.identity + ")";
    tip += "\nClick: controls | Middle: play/pause | Right: switch player";
    set_tooltip(tip);

    request_redraw();
}

bool MediaModuleView::on_mouse_button(int lx, int ly, miqu::MouseButton button, bool pressed, const miqu::Rect& bounds) {
    if (pressed && button == miqu::MouseButton::Middle) {
        miqu::MprisManager::get().play_pause();
        return true;
    }
    if (pressed && button == miqu::MouseButton::Right) {
        miqu::MprisManager::get().cycle_player();
        return true;
    }
    return miqu::Button::on_mouse_button(lx, ly, button, pressed, bounds);
}

} // namespace miqubar
