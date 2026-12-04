#pragma once

#include <string>
#include <vector>
#include <filesystem>

namespace miqudesk {

enum class DesktopEntryType {
    Application,
    Directory,
    File
};

enum class DesktopSortField {
    Name,
    Kind,
    Size,
    Modified
};

struct DesktopShortcut {
    std::string id;
    std::string name;
    std::string exec;
    std::string icon;
    std::filesystem::path path;
    uintmax_t size = 0;
    std::filesystem::file_time_type modified_time{};
    bool terminal = false;
    bool is_symlink = false;
    bool is_broken_symlink = false;
    std::filesystem::path symlink_target;
    DesktopEntryType type = DesktopEntryType::Application;
};

class DesktopScanner {
public:
    static std::string get_desktop_dir();
    static std::vector<DesktopShortcut> get_shortcuts(
        DesktopSortField sort_field = DesktopSortField::Name,
        bool ascending = true,
        bool folders_first = true);
    static std::string clean_exec(const std::string& raw);
    static std::string get_icon_for_directory(const std::string& name);
    static std::string get_icon_for_file(const std::filesystem::path& path);
};

} // namespace miqudesk
