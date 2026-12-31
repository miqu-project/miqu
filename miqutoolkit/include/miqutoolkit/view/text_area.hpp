#pragma once

#include "miqutoolkit/view/edit_text.hpp"

namespace miqu {

// Semantic multiline text area preset backed by EditText (word wrap + multiline enabled).
class TextArea : public EditText {
public:
    TextArea() {
        set_multiline(true);
        set_word_wrap(true);
    }
};

class TextAreaBuilder : public ViewBuilder<TextAreaBuilder, TextArea> {
public:
    using ViewBuilder<TextAreaBuilder, TextArea>::ViewBuilder;

    static std::shared_ptr<TextAreaBuilder> create() {
        return std::make_shared<TextAreaBuilder>();
    }

    std::shared_ptr<TextAreaBuilder> hint(std::string h) {
        m_view->set_hint(std::move(h));
        return shared_from_this();
    }

    std::shared_ptr<TextAreaBuilder> placeholder(std::string p) {
        m_view->set_hint(std::move(p));
        return shared_from_this();
    }

    std::shared_ptr<TextAreaBuilder> text(std::string t) {
        m_view->set_text(std::move(t));
        return shared_from_this();
    }

    std::shared_ptr<TextAreaBuilder> lineNumbers(bool show = true) {
        m_view->set_show_line_numbers(show);
        return shared_from_this();
    }

    std::shared_ptr<TextAreaBuilder> readOnly(bool ro = true) {
        m_view->set_editable(!ro);
        return shared_from_this();
    }

    std::shared_ptr<TextAreaBuilder> onTextChanged(std::function<void(const std::string&)> cb) {
        m_view->set_on_text_changed_listener([c = std::move(cb)](std::shared_ptr<EditText>, const std::string& t) {
            if (c) c(t);
        });
        return shared_from_this();
    }
};

} // namespace miqu
