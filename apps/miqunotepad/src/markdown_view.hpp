#pragma once

#include <miqutoolkit/miqutoolkit.hpp>
#include <string>

namespace miqu {

class MarkdownView : public LinearLayout {
public:
    MarkdownView();
    ~MarkdownView() override = default;

    void set_markdown(const std::string& markdown);
    const std::string& get_markdown() const { return m_markdown; }

    void refresh_theme();

private:
    void rebuild_views();

    std::string m_markdown;
};

} // namespace miqu
