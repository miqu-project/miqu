#pragma once

#include <cstdint>
#include <filesystem>
#include <functional>
#include <string>
#include <vector>

namespace miqu {

struct ArchiveItem {
    std::string full_path;   // normalized path inside archive (no leading/trailing '/')
    std::string name;        // display basename
    bool is_dir = false;
    uint64_t size = 0;
    int64_t mtime = 0;
};

struct ArchiveOpResult {
    bool ok = false;
    std::string error;
    size_t entries_processed = 0;
};

class ArchiveEngine {
public:
    static bool list_archive(const std::filesystem::path& archive_path,
                             std::vector<ArchiveItem>& out_items,
                             std::string& out_error);

    static ArchiveOpResult extract_archive(
        const std::filesystem::path& archive_path,
        const std::filesystem::path& dest_dir,
        const std::function<void(size_t done, size_t total, const std::string& current)>& on_progress = nullptr);

    static ArchiveOpResult create_archive(
        const std::vector<std::filesystem::path>& sources,
        const std::filesystem::path& out_archive_path,
        const std::function<void(size_t done, size_t total, const std::string& current)>& on_progress = nullptr);

    static std::string format_size(uint64_t bytes);
};

} // namespace miqu
