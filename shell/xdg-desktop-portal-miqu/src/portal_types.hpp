#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace miqu_portal {

enum class ChooserMode {
    OpenFile,
    SaveFile,
    SaveFiles
};

struct FilterRule {
    uint32_t type = 0; // 0 = glob pattern, 1 = MIME type
    std::string pattern;
};

struct FileFilter {
    std::string name;
    std::vector<FilterRule> rules;
};

struct FileChooserRequest {
    std::string request_handle;
    std::string app_id;
    std::string parent_window;
    std::string title;
    ChooserMode mode = ChooserMode::OpenFile;

    std::string accept_label;
    bool multiple = false;
    bool directory = false;

    std::string current_folder;
    std::string current_name;
    std::string current_file;
    std::vector<std::string> files; // Used by SaveFiles

    std::vector<FileFilter> filters;
    int current_filter_index = -1;
};

struct FileChooserResult {
    uint32_t response = 1; // 0 = success, 1 = user cancelled, 2 = closed/error
    std::vector<std::string> uris;
    int selected_filter_index = -1;
};

} // namespace miqu_portal
