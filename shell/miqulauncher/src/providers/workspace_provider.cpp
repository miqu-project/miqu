#include "workspace_provider.hpp"
#include <cstdio>
#include <miqutoolkit/view/image_view.hpp>
#include <algorithm>
#include <cctype>

namespace miqu {

static std::string to_lower(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return std::tolower(c); });
    return s;
}

static int fuzzy_score(const std::string& text, const std::string& query) {
    size_t qi = 0;
    int score = 0;
    int streak = 0;
    for (size_t i = 0; i < text.size() && qi < query.size(); ++i) {
        if (text[i] == query[qi]) {
            ++qi;
            ++streak;
            score += 10 + streak * 5;
            if (i == 0 || text[i - 1] == ' ' || text[i - 1] == '-' || text[i - 1] == '_') {
                score += 15;
            }
        } else {
            streak = 0;
        }
    }
    return (qi == query.size()) ? score : 0;
}

std::vector<LauncherItem> WorkspaceProvider::get_items(const std::string& query, int* out_active_index) const {
    auto workspaces = WorkspaceManager::get()->get_workspaces();
    std::vector<LauncherItem> items;
    items.reserve(workspaces.size());

    int active_idx = -1;
    for (size_t i = 0; i < workspaces.size(); ++i) {
        if (workspaces[i].is_active) {
            active_idx = static_cast<int>(i);
        }
        LauncherItem item;
        item.id = std::to_string(workspaces[i].id);
        item.title = "Workspace " + (!workspaces[i].name.empty() ? workspaces[i].name : std::to_string(workspaces[i].id));
        item.is_active = workspaces[i].is_active;
        if (workspaces[i].is_active) {
            item.subtitle = "● Active";
        } else if (!workspaces[i].is_empty) {
            item.subtitle = "Occupied";
        } else {
            item.subtitle = "Empty";
        }
        item.icon_name = "preferences-desktop-workspaces";
        item.icon_path = "";
        items.push_back(std::move(item));
    }

    if (out_active_index) {
        *out_active_index = active_idx;
    }

    if (query.empty()) {
        return items;
    }

    std::string lower_query = to_lower(query);
    std::vector<std::pair<int, LauncherItem>> scored;
    scored.reserve(items.size());

    for (auto& item : items) {
        std::string lower_title = to_lower(item.title);
        int score = 0;
        if (item.id == query) {
            score = 10000;
        } else if (lower_title.rfind(lower_query, 0) == 0) {
            score = 5000;
        } else if (lower_title.find(' ' + lower_query) != std::string::npos) {
            score = 4000;
        } else if (lower_title.find(lower_query) != std::string::npos) {
            score = 2000;
        } else {
            score = fuzzy_score(lower_title, lower_query);
        }

        if (score > 0) {
            scored.push_back({score, std::move(item)});
        }
    }

    std::sort(scored.begin(), scored.end(), [](const auto& a, const auto& b) {
        return a.first > b.first;
    });

    std::vector<LauncherItem> filtered;
    filtered.reserve(scored.size());
    for (auto& s : scored) {
        filtered.push_back(std::move(s.second));
    }
    return filtered;
}

void WorkspaceProvider::activate(const LauncherItem& item) const {
    try {
        size_t ws_id = std::stoull(item.id);
        WorkspaceManager::get()->activate_workspace(ws_id);
    } catch (const std::exception& e) { std::fprintf(stderr, "[workspace_provider] Ignored error: %s\n", e.what()); }
}

void WorkspaceProvider::on_workspaces_changed(std::function<void()> cb) {
    WorkspaceManager::get()->on_workspaces_changed(std::move(cb));
}

} // namespace miqu
