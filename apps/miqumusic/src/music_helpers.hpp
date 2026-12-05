#pragma once

#include "music_app.hpp"
#include <algorithm>
#include <cctype>
#include <unordered_set>

namespace miqu {
namespace detail {

constexpr int MATCH_PARENT = static_cast<int>(LayoutDimension::MatchParent);
constexpr int WRAP_CONTENT = static_cast<int>(LayoutDimension::WrapContent);
constexpr int kToolbarItemH = 28;

inline int get_btn_radius(const std::shared_ptr<Config>& config) {
    return config ? std::max(0, config->metrics.corner_radius - 6) : 6;
}

inline int get_inner_radius(const std::shared_ptr<Config>& config) {
    return config ? std::max(0, config->metrics.corner_radius - 4) : 8;
}

inline bool icase_contains(const std::string& haystack, const std::string& needle) {
    if (needle.empty()) return true;
    auto it = std::search(
        haystack.begin(), haystack.end(),
        needle.begin(), needle.end(),
        [](unsigned char a, unsigned char b) {
            return std::tolower(a) == std::tolower(b);
        });
    return it != haystack.end();
}

inline bool track_matches(const MpdTrack& t, const std::string& q) {
    if (q.empty()) return true;
    return icase_contains(t.title, q) || icase_contains(t.artist, q) ||
           icase_contains(t.album, q) || icase_contains(t.uri, q);
}

inline ActionButtonRefs make_header_action(const std::shared_ptr<LinearLayout>& header,
                                    const std::shared_ptr<Config>& config,
                                    const std::string& icon_name,
                                    const std::string& label_text,
                                    const std::string& tooltip_text,
                                    std::function<void()> on_click) {
    ActionButtonRefs refs;
    refs.icon = ImageViewBuilder::create()
        ->source(icon_name)
        ->targetSize(16)
        ->fitMode(FitMode::Contain)
        ->autoTint(true)
        ->build();

    refs.label = TextViewBuilder::create(label_text)
        ->textSize(12)
        ->textColor(config->colors.on_surface_variant)
        ->build();

    auto content = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(10, 0)
        ->spacing(6)
        ->gravity(Gravity::CenterVertical)
        ->addView(refs.icon, LayoutParams(16, 16, Gravity::CenterVertical))
        ->addView(refs.label, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical))
        ->build();

    refs.btn = std::make_shared<QueueHoverCard>();
    refs.btn->set_corner_radius(get_btn_radius(config));
    refs.btn->set_elevation(0);
    refs.btn->set_default_background(Color::transparent());
    refs.btn->set_tooltip(tooltip_text);
    refs.btn->set_focusable(false);
    refs.btn->add_view(content, LayoutParams(WRAP_CONTENT, MATCH_PARENT, Gravity::Center));
    auto btn_ptr = refs.btn;
    refs.btn->set_on_click_listener([btn_ptr, cb = std::move(on_click)]() {
        if (btn_ptr && btn_ptr->is_enabled() && cb) cb();
    });
    header->add_view(refs.btn, LayoutParams(WRAP_CONTENT, kToolbarItemH, Gravity::CenterVertical));
    return refs;
}

inline void set_action_state(const ActionButtonRefs& refs,
                      const std::shared_ptr<Config>& config,
                      bool enabled,
                      const std::string& text = "") {
    if (refs.btn) refs.btn->set_enabled(enabled);
    if (refs.icon) refs.icon->set_alpha(enabled ? 1.0f : 0.32f);
    if (refs.label) {
        if (!text.empty()) refs.label->set_text(text);
        refs.label->set_text_color(enabled ? config->colors.on_surface
                                           : config->colors.on_surface_variant.with_alpha(0.32f));
    }
}

inline std::shared_ptr<LinearLayout> make_track_row(const std::shared_ptr<Config>& config,
                                             size_t display_index,
                                             const MpdTrack& track,
                                             bool is_active,
                                             bool is_paused = false) {
    auto row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(16, 10)
        ->spacing(14)
        ->gravity(Gravity::CenterVertical)
        ->build();

    auto leading = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->gravity(Gravity::Center)
        ->build();
    if (is_active) {
        auto icon = ImageViewBuilder::create()
            ->source(is_paused ? "media-playback-pause" : "media-playback-start")
            ->targetSize(14)
            ->fitMode(FitMode::Contain)
            ->autoTint(true)
            ->build();
        leading->add_view(icon, LayoutParams(14, 14, Gravity::Center));
    } else {
        auto num = TextViewBuilder::create(std::to_string(display_index + 1))
            ->textSize(12)
            ->textColor(config->colors.on_surface_variant)
            ->build();
        leading->add_view(num, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::Center));
    }
    row->add_view(leading, LayoutParams(22, 22, Gravity::CenterVertical));

    auto col = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->gravity(Gravity::CenterVertical)
        ->spacing(3)
        ->build();

    auto title = TextViewBuilder::create(track.title)
        ->textSize(13)
        ->bold(is_active)
        ->ellipsize(true)
        ->maxLines(1)
        ->textColor(is_active ? config->colors.primary : config->colors.on_surface)
        ->build();
    col->add_view(title, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    auto sub = TextViewBuilder::create(track.artist + " \u2022 " + track.album)
        ->textSize(11)
        ->ellipsize(true)
        ->maxLines(1)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    col->add_view(sub, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    row->add_view(col, LayoutParams(0, WRAP_CONTENT, 1.0f));

    auto dur = TextViewBuilder::create(MpdBackend::format_duration(track.duration_sec))
        ->textSize(12)
        ->textColor(config->colors.on_surface_variant)
        ->build();
    row->add_view(dur, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));
    return row;
}

inline std::shared_ptr<LinearLayout> make_icon_row(const std::shared_ptr<Config>& config,
                                            const std::string& icon_name,
                                            const std::string& primary_text,
                                            const std::string& trailing_text = "",
                                            bool is_thumbnail = false) {
    auto row = LinearLayoutBuilder::create()
        ->orientation(Orientation::Horizontal)
        ->padding(16, 10)
        ->spacing(14)
        ->gravity(Gravity::CenterVertical)
        ->build();

    const int icon_sz = is_thumbnail ? 28 : 18;
    auto icon = ImageViewBuilder::create()
        ->source(icon_name)
        ->targetSize(icon_sz)
        ->fitMode(is_thumbnail ? FitMode::Cover : FitMode::Contain)
        ->autoTint(!is_thumbnail)
        ->build();
    if (is_thumbnail) {
        icon->set_corner_radius(4);
        icon->set_quality_mode(ImageQuality::ThumbnailFast);
    }
    row->add_view(icon, LayoutParams(icon_sz, icon_sz, Gravity::CenterVertical));

    auto label = TextViewBuilder::create(primary_text)
        ->textSize(config->metrics.font_size)
        ->textColor(config->colors.on_surface)
        ->ellipsize(true)
        ->maxLines(1)
        ->build();
    row->add_view(label, LayoutParams(0, WRAP_CONTENT, 1.0f));

    if (!trailing_text.empty()) {
        auto trail = TextViewBuilder::create(trailing_text)
            ->textSize(12)
            ->textColor(config->colors.on_surface_variant)
            ->build();
        row->add_view(trail, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity::CenterVertical));
    }
    return row;
}

template <typename CollectionView>
inline std::unordered_set<int> get_effective_selection(const std::shared_ptr<CollectionView>& list) {
    if (!list) return {};
    const auto& marks = list->get_selected_indices();
    if (!marks.empty()) return marks;
    int cursor = list->get_selected_index();
    if (cursor >= 0) return {cursor};
    return {};
}

inline std::shared_ptr<LinearLayout> make_album_grid_tile(const std::shared_ptr<Config>& config,
                                                   const std::string& album_name,
                                                   const std::string& art_path,
                                                   int inner_rad) {
    auto tile = LinearLayoutBuilder::create()
        ->orientation(Orientation::Vertical)
        ->gravity(Gravity::CenterHorizontal)
        ->padding(10, 10)
        ->spacing(8)
        ->backgroundColor(Color::transparent())
        ->build();

    const bool has_art = !art_path.empty();
    auto img = ImageViewBuilder::create()
        ->source(has_art ? art_path : "media-optical")
        ->targetSize(has_art ? 124 : 48)
        ->fitMode(has_art ? FitMode::Cover : FitMode::Contain)
        ->autoTint(!has_art)
        ->build();
    if (has_art) {
        img->set_corner_radius(inner_rad);
        img->set_quality_mode(ImageQuality::ThumbnailFast);
    }

    auto card = CardViewBuilder::create()
        ->cornerRadius(inner_rad)
        ->backgroundColor(config->colors.surface_variant.with_alpha(0.35f))
        ->elevation(0)
        ->addView(img)
        ->build();
    img->set_layout_params(has_art ? LayoutParams(124, 124, Gravity::Center)
                                   : LayoutParams(48, 48, Gravity::Center));
    tile->add_view(card, LayoutParams(124, 124));

    auto title = TextViewBuilder::create(album_name)
        ->textSize(12)
        ->bold(true)
        ->ellipsize(true)
        ->maxLines(2)
        ->textAlignment(TextAlignment::Center)
        ->textColor(config->colors.on_surface)
        ->build();
    tile->add_view(title, LayoutParams(MATCH_PARENT, WRAP_CONTENT));

    return tile;
}

inline std::shared_ptr<ListView> make_content_list(int inner_rad,
                                            int item_h,
                                            SelectionMode mode,
                                            std::function<void()> on_sel,
                                            std::function<void()> on_click,
                                            std::function<void(size_t)> on_dbl) {
    auto list = ListViewBuilder::create()
        ->itemHeight(item_h)
        ->spacing(6)
        ->itemCornerRadius(inner_rad)
        ->scrollbar(true)
        ->selectionMode(mode)
        ->clearSelectionOnEmptyClick(true)
        ->keyboardNavigation(false)
        ->onSelectionChanged([cb = on_sel](const std::unordered_set<int>&) {
            if (cb) cb();
        })
        ->onCursorChanged([cb = std::move(on_sel)](int) {
            if (cb) cb();
        })
        ->onItemClick([cb = std::move(on_click)](size_t, std::shared_ptr<View>) {
            if (cb) cb();
        })
        ->onItemDoubleClick([cb = std::move(on_dbl)](size_t idx, std::shared_ptr<View>) {
            if (cb) cb(idx);
        })
        ->build();
    list->set_focusable(false);
    list->set_margin(14, 10, 14, 6);
    return list;
}

} // namespace detail
using namespace detail;

} // namespace miqu
