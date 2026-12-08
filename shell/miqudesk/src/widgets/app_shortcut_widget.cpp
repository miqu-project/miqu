#include "app_shortcut_widget.hpp"
#include "core/desk_config.hpp"
#include <unistd.h>
#include <cstdlib>

namespace miqudesk {

static std::string truncate_label(const std::string& text, int max_chars) {
    if (max_chars <= 0 || text.empty()) return text;
    if (static_cast<int>(text.length()) <= max_chars) return text;
    if (max_chars <= 3) {
        return text.substr(0, max_chars);
    }
    return text.substr(0, max_chars - 1) + "…";
}

AppShortcutWidget::AppShortcutWidget(DesktopShortcut shortcut)
    : m_shortcut(std::move(shortcut))
{
    const auto& cfg = DeskConfig::get();

    bool is_image_thumb = (m_shortcut.type == DesktopEntryType::File &&
                           m_shortcut.icon == "image-x-generic" &&
                           !m_shortcut.is_broken_symlink &&
                           !m_shortcut.path.empty());

    if (is_image_thumb) {
        m_icon_view = miqu::ImageViewBuilder::create()
            ->imageResource(m_shortcut.path.string())
            ->fitMode(miqu::FitMode::Contain)
            ->qualityMode(miqu::ImageQuality::ThumbnailFast)
            ->cornerRadius(std::max(4, cfg.shortcut_corner_radius / 2))
            ->build();
    } else {
        m_icon_view = miqu::ImageViewBuilder::create()
            ->imageResource(m_shortcut.icon)
            ->targetSize(cfg.icon_size)
            ->fitMode(miqu::FitMode::Contain)
            ->autoTint(true)
            ->build();
    }

    std::shared_ptr<miqu::View> icon_container = m_icon_view;
    if (m_shortcut.is_symlink) {
        int badge_size = std::max(10, cfg.icon_size / 3);
        auto badge_icon = miqu::ImageViewBuilder::create()
            ->imageResource(m_shortcut.is_broken_symlink ? "emblem-unreadable" : "emblem-symbolic-link")
            ->targetSize(badge_size)
            ->build();
        auto lp = miqu::LayoutParams(
            static_cast<int>(miqu::LayoutDimension::WrapContent),
            static_cast<int>(miqu::LayoutDimension::WrapContent));
        lp.gravity = miqu::Gravity::Bottom | miqu::Gravity::Right;
        auto base_lp = is_image_thumb
            ? miqu::LayoutParams(cfg.icon_size, cfg.icon_size)
            : miqu::LayoutParams(
                static_cast<int>(miqu::LayoutDimension::WrapContent),
                static_cast<int>(miqu::LayoutDimension::WrapContent));
        icon_container = miqu::FrameLayoutBuilder::create()
            ->addView(m_icon_view, base_lp)
            ->addView(badge_icon, lp)
            ->build();
    }

    m_title_view = miqu::TextViewBuilder::create()
        ->text(truncate_label(m_shortcut.name, cfg.desktop_max_chars))
        ->fontFamily(cfg.font_family)
        ->textSize(cfg.font_size)
        ->bold(cfg.shortcut_bold)
        ->textColor(cfg.font_color)
        ->textAlignment(miqu::TextAlignment::Center)
        ->wrap(true)
        ->maxLines(2)
        ->ellipsize(true)
        ->padding(2, 0)
        ->build();

    auto icon_lp = (is_image_thumb && !m_shortcut.is_symlink)
        ? miqu::LayoutParams(cfg.icon_size, cfg.icon_size)
        : miqu::LayoutParams(
            static_cast<int>(miqu::LayoutDimension::WrapContent),
            static_cast<int>(miqu::LayoutDimension::WrapContent));

    auto content = miqu::LinearLayoutBuilder::create()
        ->orientation(miqu::Orientation::Vertical)
        ->gravity(miqu::Gravity::CenterHorizontal | miqu::Gravity::Top)
        ->spacing(4)
        ->padding(4, 6)
        ->addView(icon_container, icon_lp)
        ->addView(m_title_view)
        ->build();

    m_card = miqu::CardViewBuilder::create()
        ->backgroundColor(cfg.shortcut_background)
        ->stroke(1, cfg.shortcut_border_color)
        ->cornerRadius(cfg.shortcut_corner_radius)
        ->addView(content, miqu::LayoutParams(static_cast<int>(miqu::LayoutDimension::MatchParent), static_cast<int>(miqu::LayoutDimension::MatchParent)))
        ->build();

    m_card->set_on_click_listener([this]() {
        const auto& cfg = DeskConfig::get();
        if (!cfg.double_click_to_launch) {
            launch();
            return;
        }

        auto now = std::chrono::steady_clock::now();
        auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(now - m_last_click_time).count();
        if (m_last_click_time.time_since_epoch().count() > 0 && elapsed <= cfg.double_click_time_ms) {
            m_last_click_time = std::chrono::steady_clock::time_point{};
            launch();
        } else {
            m_last_click_time = now;
        }
    });
}

void AppShortcutWidget::launch() {
    if (m_shortcut.is_broken_symlink || m_shortcut.exec.empty()) return;

    std::string cmd = m_shortcut.exec;
    if (m_shortcut.terminal) {
        const char* term = getenv("TERMINAL");
        std::string term_bin = (term && *term) ? term : "kitty";
        cmd = term_bin + " -e " + cmd;
    }

    pid_t pid = fork();
    if (pid == 0) {
        setsid();
        execl("/bin/sh", "sh", "-c", cmd.c_str(), nullptr);
        _exit(1);
    }
}

void AppShortcutWidget::on_config_reload() {
    const auto& cfg = DeskConfig::get();
    if (m_card) {
        m_card->set_card_background_color(cfg.shortcut_background);
        m_card->set_stroke(1, cfg.shortcut_border_color);
        m_card->set_radius(cfg.shortcut_corner_radius);
    }
    if (m_title_view) {
        m_title_view->set_text(truncate_label(m_shortcut.name, cfg.desktop_max_chars));
        m_title_view->set_font_family(cfg.font_family);
        m_title_view->set_text_size(cfg.font_size);
        m_title_view->set_bold(cfg.shortcut_bold);
        m_title_view->set_text_color(cfg.font_color);
    }
}

} // namespace miqudesk
