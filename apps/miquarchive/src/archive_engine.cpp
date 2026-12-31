#include "archive_engine.hpp"
#include <archive.h>
#include <archive_entry.h>
#include <algorithm>
#include <cctype>
#include <cstdio>
#include <fcntl.h>
#include <fstream>
#include <iomanip>
#include <memory>
#include <sstream>
#include <sys/stat.h>
#include <unistd.h>
#include <unordered_set>

namespace fs = std::filesystem;

namespace miqu {

namespace {

struct ArchiveReadDeleter {
    void operator()(struct archive* a) const {
        if (a) archive_read_free(a);
    }
};
struct ArchiveWriteDeleter {
    void operator()(struct archive* a) const {
        if (a) archive_write_free(a);
    }
};
struct ArchiveEntryDeleter {
    void operator()(struct archive_entry* e) const {
        if (e) archive_entry_free(e);
    }
};
using ArchiveReadPtr = std::unique_ptr<struct archive, ArchiveReadDeleter>;
using ArchiveWritePtr = std::unique_ptr<struct archive, ArchiveWriteDeleter>;
using ArchiveEntryPtr = std::unique_ptr<struct archive_entry, ArchiveEntryDeleter>;

bool is_safe_relative_path(const fs::path& p) {
    if (p.empty() || p.is_absolute()) return false;
    for (const auto& comp : p) {
        if (comp == "..") return false;
    }
    return true;
}

std::string normalize_archive_path(std::string p) {
    while (!p.empty() && (p.front() == '/' || p.front() == '.')) {
        if (p.rfind("./", 0) == 0) {
            p.erase(0, 2);
        } else if (p.front() == '/') {
            p.erase(0, 1);
        } else {
            break;
        }
    }
    while (!p.empty() && p.back() == '/') {
        p.pop_back();
    }
    if (p.empty()) return "";
    fs::path rel(p);
    if (!is_safe_relative_path(rel)) {
        return "";
    }
    std::string norm = rel.lexically_normal().generic_string();
    if (norm.empty() || norm == "." || !is_safe_relative_path(fs::path(norm))) {
        return "";
    }
    return norm;
}

bool is_safe_link_target(const fs::path& dest_root, const fs::path& entry_path, const std::string& target) {
    if (target.empty()) return false;
    fs::path t(target);
    if (t.is_absolute()) return false;
    fs::path resolved = (entry_path.parent_path() / t).lexically_normal();
    fs::path root_norm = dest_root.lexically_normal();
    auto r_it = root_norm.begin();
    auto p_it = resolved.begin();
    for (; r_it != root_norm.end(); ++r_it, ++p_it) {
        if (p_it == resolved.end() || *p_it != *r_it) return false;
    }
    return true;
}

std::string to_lower_copy(std::string s) {
    for (char& c : s) {
        c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    return s;
}

bool ends_with(const std::string& s, const std::string& suffix) {
    return s.size() >= suffix.size() &&
           s.compare(s.size() - suffix.size(), suffix.size(), suffix) == 0;
}

int copy_archive_data(struct archive* ar, struct archive* aw) {
    const void* buff = nullptr;
    size_t size = 0;
    la_int64_t offset = 0;
    while (true) {
        int r = archive_read_data_block(ar, &buff, &size, &offset);
        if (r == ARCHIVE_EOF) return ARCHIVE_OK;
        if (r < ARCHIVE_OK) return r;
        int w = archive_write_data_block(aw, buff, size, offset);
        if (w < ARCHIVE_OK) return w;
    }
}

} // namespace

std::string ArchiveEngine::format_size(uint64_t bytes) {
    static const char* units[] = {"B", "KB", "MB", "GB", "TB"};
    double val = static_cast<double>(bytes);
    int idx = 0;
    while (val >= 1024.0 && idx < 4) {
        val /= 1024.0;
        ++idx;
    }
    std::ostringstream oss;
    if (idx == 0) {
        oss << bytes << " B";
    } else {
        oss << std::fixed << std::setprecision(1) << val << " " << units[idx];
    }
    return oss.str();
}

bool ArchiveEngine::list_archive(const fs::path& archive_path,
                                 std::vector<ArchiveItem>& out_items,
                                 std::string& out_error) {
    out_items.clear();
    out_error.clear();

    ArchiveReadPtr a(archive_read_new());
    if (!a) {
        out_error = "Failed to allocate archive reader";
        return false;
    }
    archive_read_support_filter_all(a.get());
    archive_read_support_format_all(a.get());

    if (archive_read_open_filename(a.get(), archive_path.c_str(), 16384) != ARCHIVE_OK) {
        const char* err = archive_error_string(a.get());
        out_error = err ? err : "Failed to open archive";
        return false;
    }

    std::unordered_set<std::string> seen;
    struct archive_entry* entry = nullptr;
    while (true) {
        int r = archive_read_next_header(a.get(), &entry);
        if (r == ARCHIVE_EOF) break;
        if (r < ARCHIVE_OK) {
            const char* err = archive_error_string(a.get());
            out_error = err ? err : "Failed to read archive entry";
            return false;
        }

        const char* raw_path = archive_entry_pathname(entry);
        std::string norm = normalize_archive_path(raw_path ? raw_path : "");
        if (!norm.empty()) {
            bool is_dir = (archive_entry_filetype(entry) == AE_IFDIR);
            if (seen.insert(norm).second) {
                ArchiveItem item;
                item.full_path = norm;
                auto slash = norm.rfind('/');
                item.name = (slash == std::string::npos) ? norm : norm.substr(slash + 1);
                item.is_dir = is_dir;
                item.size = is_dir ? 0 : static_cast<uint64_t>(std::max<la_int64_t>(0, archive_entry_size(entry)));
                item.mtime = static_cast<int64_t>(archive_entry_mtime(entry));
                out_items.push_back(std::move(item));
            }

            // Synthesize implicit parent directories so tree browsing always works
            size_t pos = norm.find('/');
            while (pos != std::string::npos) {
                std::string parent = norm.substr(0, pos);
                if (!parent.empty() && seen.insert(parent).second) {
                    ArchiveItem dir_item;
                    dir_item.full_path = parent;
                    auto slash = parent.rfind('/');
                    dir_item.name = (slash == std::string::npos) ? parent : parent.substr(slash + 1);
                    dir_item.is_dir = true;
                    out_items.push_back(std::move(dir_item));
                }
                pos = norm.find('/', pos + 1);
            }
        }
        archive_read_data_skip(a.get());
    }

    archive_read_close(a.get());
    return true;
}

ArchiveOpResult ArchiveEngine::extract_archive(
        const fs::path& archive_path,
        const fs::path& dest_dir,
        const std::function<void(size_t done, size_t total, const std::string& current)>& on_progress) {
    ArchiveOpResult res;

    std::vector<ArchiveItem> listed;
    std::string list_err;
    if (!list_archive(archive_path, listed, list_err)) {
        res.error = list_err;
        return res;
    }
    const size_t total = std::max<size_t>(1, listed.size());

    std::error_code ec;
    fs::create_directories(dest_dir, ec);
    if (ec) {
        res.error = "Cannot create destination folder: " + ec.message();
        return res;
    }

    ArchiveReadPtr a(archive_read_new());
    ArchiveWritePtr ext(archive_write_disk_new());
    if (!a || !ext) {
        res.error = "Failed to initialize libarchive";
        return res;
    }
    archive_read_support_filter_all(a.get());
    archive_read_support_format_all(a.get());

    archive_write_disk_set_options(ext.get(),
        ARCHIVE_EXTRACT_TIME |
        ARCHIVE_EXTRACT_PERM |
        ARCHIVE_EXTRACT_SECURE_NODOTDOT |
        ARCHIVE_EXTRACT_SECURE_SYMLINKS |
        ARCHIVE_EXTRACT_SECURE_NOABSOLUTEPATHS);
    archive_write_disk_set_standard_lookup(ext.get());

    if (archive_read_open_filename(a.get(), archive_path.c_str(), 16384) != ARCHIVE_OK) {
        const char* err = archive_error_string(a.get());
        res.error = err ? err : "Failed to open archive";
        return res;
    }

    struct archive_entry* entry = nullptr;
    size_t count = 0;
    while (true) {
        int r = archive_read_next_header(a.get(), &entry);
        if (r == ARCHIVE_EOF) break;
        if (r < ARCHIVE_OK) {
            const char* err = archive_error_string(a.get());
            res.error = err ? err : "Error reading archive header";
            return res;
        }

        const char* raw_path = archive_entry_pathname(entry);
        std::string rel = normalize_archive_path(raw_path ? raw_path : "");
        if (rel.empty()) {
            archive_read_data_skip(a.get());
            continue;
        }

        fs::path out_path = dest_dir / rel;
        // Reject escaping symlinks and hardlinks
        if (const char* sl = archive_entry_symlink(entry)) {
            if (!is_safe_link_target(dest_dir, out_path, sl)) {
                res.error = "Refused unsafe symlink target escaping destination: " + std::string(sl);
                return res;
            }
        }
        if (const char* hl = archive_entry_hardlink(entry)) {
            std::string hl_rel = normalize_archive_path(hl);
            if (hl_rel.empty()) {
                res.error = "Refused unsafe hardlink target escaping destination: " + std::string(hl);
                return res;
            }
            fs::path hl_out = dest_dir / hl_rel;
            archive_entry_set_hardlink(entry, hl_out.c_str());
        }

        archive_entry_set_pathname(entry, out_path.c_str());

        if (on_progress) {
            on_progress(count, total, rel);
        }

        r = archive_write_header(ext.get(), entry);
        if (r < ARCHIVE_OK) {
            const char* err = archive_error_string(ext.get());
            res.error = err ? err : "Error writing extracted file";
            return res;
        }
        if (archive_entry_size(entry) > 0) {
            r = copy_archive_data(a.get(), ext.get());
            if (r < ARCHIVE_OK) {
                const char* err = archive_error_string(ext.get());
                res.error = err ? err : "Error extracting file data";
                return res;
            }
        }
        r = archive_write_finish_entry(ext.get());
        if (r < ARCHIVE_OK) {
            const char* err = archive_error_string(ext.get());
            res.error = err ? err : "Error finishing extracted file";
            return res;
        }
        ++count;
    }

    archive_read_close(a.get());
    archive_write_close(ext.get());

    if (on_progress) {
        on_progress(total, total, "Done");
    }

    res.ok = true;
    res.entries_processed = count;
    return res;
}

ArchiveOpResult ArchiveEngine::create_archive(
        const std::vector<fs::path>& sources,
        const fs::path& out_archive_path,
        const std::function<void(size_t done, size_t total, const std::string& current)>& on_progress) {
    ArchiveOpResult res;
    if (sources.empty()) {
        res.error = "No input files selected";
        return res;
    }

    struct SourceEntry {
        fs::path disk_path;
        std::string archive_rel;
        bool is_dir = false;
    };

    std::vector<SourceEntry> files_to_add;
    std::error_code ec;
    for (const auto& src : sources) {
        if (!fs::exists(src, ec)) continue;
        std::string base_name = src.filename().string();
        if (base_name.empty()) base_name = "archive_root";
        if (fs::is_directory(src, ec)) {
            files_to_add.push_back({src, base_name, true});
            for (const auto& entry : fs::recursive_directory_iterator(src, fs::directory_options::skip_permission_denied, ec)) {
                fs::path rel = fs::relative(entry.path(), src.parent_path(), ec);
                if (ec) continue;
                files_to_add.push_back({entry.path(), rel.generic_string(), entry.is_directory(ec)});
            }
        } else {
            files_to_add.push_back({src, base_name, false});
        }
    }

    if (files_to_add.empty()) {
        res.error = "No readable files found";
        return res;
    }

    struct archive* a = archive_write_new();
    std::string lower_name = to_lower_copy(out_archive_path.filename().string());

    if (ends_with(lower_name, ".zip")) {
        archive_write_set_format_zip(a);
    } else if (ends_with(lower_name, ".tar.gz") || ends_with(lower_name, ".tgz")) {
        archive_write_add_filter_gzip(a);
        archive_write_set_format_pax_restricted(a);
    } else if (ends_with(lower_name, ".tar.xz") || ends_with(lower_name, ".txz")) {
        archive_write_add_filter_xz(a);
        archive_write_set_format_pax_restricted(a);
    } else if (ends_with(lower_name, ".tar.zst") || ends_with(lower_name, ".tzst")) {
        archive_write_add_filter_zstd(a);
        archive_write_set_format_pax_restricted(a);
    } else if (ends_with(lower_name, ".tar.bz2") || ends_with(lower_name, ".tbz2")) {
        archive_write_add_filter_bzip2(a);
        archive_write_set_format_pax_restricted(a);
    } else if (ends_with(lower_name, ".tar")) {
        archive_write_set_format_pax_restricted(a);
    } else {
        archive_write_add_filter_gzip(a);
        archive_write_set_format_pax_restricted(a);
    }

    if (archive_write_open_filename(a, out_archive_path.c_str()) != ARCHIVE_OK) {
        const char* err = archive_error_string(a);
        res.error = err ? err : "Failed to create output archive";
        archive_write_free(a);
        return res;
    }

    const size_t total = files_to_add.size();
    char buf[16384];
    size_t done = 0;

    for (const auto& se : files_to_add) {
        struct stat st{};
        if (lstat(se.disk_path.c_str(), &st) != 0) continue;

        struct archive_entry* entry = archive_entry_new();
        archive_entry_set_pathname(entry, se.archive_rel.c_str());
        archive_entry_copy_stat(entry, &st);

        if (on_progress) {
            on_progress(done, total, se.archive_rel);
        }

        if (archive_write_header(a, entry) == ARCHIVE_OK && S_ISREG(st.st_mode)) {
            int fd = ::open(se.disk_path.c_str(), O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
            if (fd >= 0) {
                ssize_t len = 0;
                while ((len = ::read(fd, buf, sizeof(buf))) > 0) {
                    archive_write_data(a, buf, static_cast<size_t>(len));
                }
                ::close(fd);
            }
        }
        archive_entry_free(entry);
        ++done;
    }

    archive_write_close(a);
    archive_write_free(a);

    if (on_progress) {
        on_progress(total, total, "Done");
    }

    res.ok = true;
    res.entries_processed = done;
    return res;
}

} // namespace miqu
