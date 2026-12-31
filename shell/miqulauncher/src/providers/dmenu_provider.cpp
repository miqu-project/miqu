#include "dmenu_provider.hpp"
#include <miqutoolkit/view/image_view.hpp>
#include <miqutoolkit/core/fs_utils.hpp>
#include <iostream>
#include <sstream>
#include <algorithm>
#include <cctype>
#include <filesystem>
#include <unistd.h>

namespace miqu {

namespace fs = std::filesystem;

namespace {

std::string to_lower_str(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return std::tolower(c); });
    return s;
}

int fuzzy_score(const std::string& hay, const std::string& needle) {
    if (needle.empty()) return 1;
    if (hay.rfind(needle, 0) == 0) return 10000 - static_cast<int>(hay.size());
    size_t pos = hay.find(needle);
    if (pos != std::string::npos) return 5000 - static_cast<int>(pos);
    size_t ni = 0;
    int score = 0;
    int streak = 0;
    for (size_t i = 0; i < hay.size() && ni < needle.size(); ++i) {
        if (hay[i] == needle[ni]) {
            ++ni;
            ++streak;
            score += 10 + streak * 5;
        } else {
            streak = 0;
        }
    }
    return (ni == needle.size()) ? score : 0;
}

} // namespace

DmenuProvider::DmenuProvider() {}

LauncherItem DmenuProvider::parse_line(const std::string& line, size_t index) {
    LauncherItem item;
    item.id = std::to_string(index);
    item.icon_name = "application-x-executable";

    size_t null_pos = line.find('\0');
    if (null_pos != std::string::npos) {
        item.title = line.substr(0, null_pos);
        item.return_value = item.title;

        std::string meta_part = line.substr(null_pos + 1);
        std::vector<std::string> tokens;
        std::stringstream ss(meta_part);
        std::string tok;
        while (std::getline(ss, tok, '\x1f')) {
            tokens.push_back(tok);
        }

        for (size_t i = 0; i + 1 < tokens.size(); i += 2) {
            std::string key = to_lower_str(tokens[i]);
            std::string val = tokens[i + 1];

            if (key == "icon") {
                std::string expanded = FsUtils::expand_user_path(val);
                if (FsUtils::has_image_extension(expanded) || expanded.find('/') != std::string::npos) {
                    item.icon_path = expanded;
                    item.is_image = true;
                } else {
                    item.icon_name = val;
                }
            } else if (key == "info") {
                item.return_value = val;
            } else if (key == "meta") {
                item.meta_tags = val;
            } else if (key == "actions") {
                item.custom_actions_spec = val;
            } else if (key == "nonselectable") {
                val = to_lower_str(val);
                item.non_selectable = (val == "true" || val == "1");
            }
        }
    } else {
        std::string expanded = FsUtils::expand_user_path(line);
        if (FsUtils::has_image_extension(expanded) && (expanded[0] == '/' || expanded.find('/') != std::string::npos)) {
            item.title = fs::path(expanded).filename().string();
            item.icon_path = expanded;
            item.is_image = true;
            item.return_value = line;
        } else {
            item.title = line;
            item.return_value = line;
        }
    }

    return item;
}

void DmenuProvider::load_from_stdin() {
    if (isatty(STDIN_FILENO)) {
        return;
    }

    m_items.clear();
    std::string line;
    size_t index = 0;
    while (std::getline(std::cin, line)) {
        if (!line.empty() && line.back() == '\r') {
            line.pop_back();
        }
        if (!line.empty()) {
            auto item = parse_line(line, index++);
            if (item.is_image) {
                ImageView::preload(item.icon_path.empty() ? item.icon_name : item.icon_path);
            }
            m_items.push_back(std::move(item));
        }
    }
}

std::vector<LauncherItem> DmenuProvider::query(const std::string& filter_text) {
    if (filter_text.empty()) {
        return m_items;
    }

    std::string lower_filter = to_lower_str(filter_text);

    std::vector<std::pair<int, LauncherItem>> scored;
    for (const auto& item : m_items) {
        int s = fuzzy_score(to_lower_str(item.title), lower_filter);
        if (!item.meta_tags.empty()) {
            s = std::max(s, fuzzy_score(to_lower_str(item.meta_tags), lower_filter) - 50);
        }
        if (s > 0) {
            scored.push_back({s, item});
        }
    }
    std::stable_sort(scored.begin(), scored.end(), [](const auto& a, const auto& b) {
        return a.first > b.first;
    });
    std::vector<LauncherItem> results;
    results.reserve(scored.size());
    for (auto& kv : scored) results.push_back(std::move(kv.second));
    return results;
}

void DmenuProvider::activate(const LauncherItem& item) {
    if (item.non_selectable) return;
    std::cout << (item.return_value.empty() ? item.title : item.return_value) << std::endl;
}

void DmenuProvider::submit(const std::string& raw_text) {
    std::cout << raw_text << std::endl;
}

} // namespace miqu
