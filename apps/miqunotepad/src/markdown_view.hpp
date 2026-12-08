#pragma once

#include <miqutoolkit/miqutoolkit.hpp>
#include <functional>
#include <memory>
#include <string>
#include <unordered_map>

namespace miqu {

class MarkdownView : public LinearLayout {
public:
    MarkdownView();
    ~MarkdownView() override = default;

    void set_markdown(const std::string& markdown);
    const std::string& get_markdown() const { return m_markdown; }

    void set_base_dir(const std::string& base_dir) { m_base_dir = base_dir; }
    const std::string& get_base_dir() const { return m_base_dir; }

    void set_on_link_click_listener(std::function<void(const std::string&)> cb) {
        m_on_link_click = std::move(cb);
    }

    void set_on_status_listener(std::function<void(const std::string&)> cb) {
        m_on_status = std::move(cb);
    }

    std::shared_ptr<View> find_anchor_view(const std::string& slug) const;

    void refresh_theme();

private:
    void rebuild_views();

    std::string m_markdown;
    std::string m_base_dir;
    std::function<void(const std::string&)> m_on_link_click;
    std::function<void(const std::string&)> m_on_status;
    std::unordered_map<std::string, std::shared_ptr<View>> m_anchors;
};

} // namespace miqu
