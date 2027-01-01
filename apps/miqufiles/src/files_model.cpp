#include "files_model.hpp"
#include <cstdio>
#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <fstream>
#include <iomanip>
#include <sstream>
#include <unordered_set>
#include <sys/stat.h>
#include <unistd.h>

namespace fs = std::filesystem;

namespace miqu {

std::string FilesModel::format_file_size(uintmax_t bytes) {
    if (bytes < 1024) {
        return std::to_string(bytes) + " B";
    }
    const char* units[] = {"KB", "MB", "GB", "TB"};
    double size = static_cast<double>(bytes) / 1024.0;
    int unit_idx = 0;
    while (size >= 1024.0 && unit_idx < 3) {
        size /= 1024.0;
        unit_idx++;
    }
    std::ostringstream ss;
    ss << std::fixed << std::setprecision(1) << size << " " << units[unit_idx];
    return ss.str();
}

std::string FilesModel::format_permissions(fs::perms p) {
    std::string s;
    s.reserve(9);
    s += (p & fs::perms::owner_read) != fs::perms::none ? "r" : "-";
    s += (p & fs::perms::owner_write) != fs::perms::none ? "w" : "-";
    s += (p & fs::perms::owner_exec) != fs::perms::none ? "x" : "-";
    s += (p & fs::perms::group_read) != fs::perms::none ? "r" : "-";
    s += (p & fs::perms::group_write) != fs::perms::none ? "w" : "-";
    s += (p & fs::perms::group_exec) != fs::perms::none ? "x" : "-";
    s += (p & fs::perms::others_read) != fs::perms::none ? "r" : "-";
    s += (p & fs::perms::others_write) != fs::perms::none ? "w" : "-";
    s += (p & fs::perms::others_exec) != fs::perms::none ? "x" : "-";
    return s;
}

std::string FilesModel::format_time(fs::file_time_type ftime) {
    try {
        auto sctp = std::chrono::time_point_cast<std::chrono::system_clock::duration>(
            ftime - fs::file_time_type::clock::now() + std::chrono::system_clock::now()
        );
        std::time_t tt = std::chrono::system_clock::to_time_t(sctp);
        std::tm tm_buf;
        if (localtime_r(&tt, &tm_buf)) {
            char buf[64];
            if (std::strftime(buf, sizeof(buf), "%Y-%m-%d %H:%M", &tm_buf)) {
                return std::string(buf);
            }
        }
    } catch (const std::exception& e) { std::fprintf(stderr, "[files_model] Ignored error: %s\n", e.what()); }
    return "Unknown";
}

FileCategory FilesModel::detect_category(const fs::path& path, bool is_dir) {
    if (is_dir) return FileCategory::Directory;

    std::string ext = path.extension().string();
    std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return std::tolower(c); });

    if (ext == ".png" || ext == ".jpg" || ext == ".jpeg" || ext == ".webp" ||
        ext == ".svg" || ext == ".bmp" || ext == ".gif"  || ext == ".ico"  ||
        ext == ".avif" || ext == ".tiff") {
        return FileCategory::Image;
    }

    if (ext == ".mp4" || ext == ".mkv" || ext == ".webm" || ext == ".avi" ||
        ext == ".mov" || ext == ".flv" || ext == ".wmv") {
        return FileCategory::Video;
    }

    if (ext == ".mp3" || ext == ".flac" || ext == ".wav" || ext == ".ogg" ||
        ext == ".m4a" || ext == ".aac"  || ext == ".opus") {
        return FileCategory::Audio;
    }

    if (ext == ".pdf" || ext == ".epub" || ext == ".doc" || ext == ".docx" ||
        ext == ".odt" || ext == ".xls"  || ext == ".xlsx"|| ext == ".ppt"  ||
        ext == ".pptx") {
        return FileCategory::Document;
    }

    if (ext == ".zip" || ext == ".tar" || ext == ".gz"  || ext == ".xz"  ||
        ext == ".bz2" || ext == ".7z"  || ext == ".rar" || ext == ".zst") {
        return FileCategory::Archive;
    }

    static const std::unordered_set<std::string> code_text_exts = {
        ".txt", ".text", ".log", ".md", ".markdown", ".rst", ".adoc", ".org", ".tex", ".bib",
        ".cpp", ".cc", ".cxx", ".hpp", ".hh", ".hxx", ".c", ".h",
        ".py", ".pyi", ".pyx", ".rs", ".js", ".mjs", ".cjs", ".ts", ".mts", ".cts", ".jsx", ".tsx",
        ".go", ".java", ".kt", ".kts", ".scala", ".swift", ".dart", ".rb", ".php", ".pl", ".pm",
        ".lua", ".r", ".cs", ".fs", ".vb", ".zig", ".nim", ".v", ".odin", ".hs", ".ml", ".mli",
        ".ex", ".exs", ".erl", ".clj", ".cljs", ".el", ".vim", ".sql", ".proto", ".graphql", ".gql",
        ".vue", ".svelte", ".astro", ".nix", ".cmake", ".mk", ".meson", ".ninja",
        ".sh", ".bash", ".zsh", ".fish", ".ps1", ".bat", ".cmd", ".asm", ".s",
        ".glsl", ".hlsl", ".wgsl",
        ".json", ".jsonl", ".json5", ".jsonc", ".yaml", ".yml", ".toml", ".xml",
        ".html", ".htm", ".css", ".scss", ".sass", ".less",
        ".conf", ".cfg", ".ini", ".env", ".properties", ".csv", ".tsv",
        ".patch", ".diff", ".service", ".desktop", ".lock"
    };
    if (code_text_exts.count(ext)) {
        return FileCategory::CodeText;
    }

    std::string fname = path.filename().string();
    std::transform(fname.begin(), fname.end(), fname.begin(), [](unsigned char c) { return std::tolower(c); });
    static const std::unordered_set<std::string> code_text_names = {
        "makefile", "gnumakefile", "dockerfile", "containerfile", "cmakelists.txt",
        "meson.build", "meson_options.txt", "justfile", "rakefile", "gemfile",
        "procfile", "vagrantfile", "jenkinsfile", "pkgbuild",
        "readme", "license", "copying", "authors", "changelog", "todo",
        ".gitignore", ".gitattributes", ".gitmodules", ".dockerignore", ".editorconfig",
        ".bashrc", ".bash_profile", ".zshrc", ".zprofile", ".profile", ".xinitrc"
    };
    if (code_text_names.count(fname)) {
        return FileCategory::CodeText;
    }

    std::error_code ec;
    auto perms = fs::status(path, ec).permissions();
    if (!ec && (perms & (fs::perms::owner_exec | fs::perms::group_exec | fs::perms::others_exec)) != fs::perms::none) {
        return FileCategory::Executable;
    }

    return FileCategory::Other;
}

bool FilesModel::is_text_previewable(const std::shared_ptr<FileItem>& item) {
    static constexpr uintmax_t kMaxTextPreviewBytes = 1024 * 1024 * 2;
    if (!item || item->is_dir || item->size_bytes > kMaxTextPreviewBytes) {
        return false;
    }
    if (item->is_text_file) {
        return true;
    }
    if (item->text_checked) {
        return false;
    }
    item->text_checked = true;

    if (item->category == FileCategory::CodeText) {
        item->is_text_file = true;
        return true;
    }

    if (item->category != FileCategory::Other && item->category != FileCategory::Executable) {
        return false;
    }

    std::ifstream ifs(item->path, std::ios::binary);
    if (!ifs.is_open()) {
        return false;
    }

    char buf[4096];
    ifs.read(buf, sizeof(buf));
    std::streamsize n = ifs.gcount();
    if (n <= 0) {
        item->is_text_file = true;
        return true;
    }

    std::streamsize ctrl_count = 0;
    for (std::streamsize i = 0; i < n; ++i) {
        unsigned char c = static_cast<unsigned char>(buf[i]);
        if (c == '\0') {
            return false;
        }
        if ((c < 0x20 && c != '\n' && c != '\r' && c != '\t' && c != '\f' && c != '\b') || c == 0x7f) {
            ++ctrl_count;
        }
    }

    if (ctrl_count * 10 > n) {
        return false;
    }

    item->is_text_file = true;
    return true;
}

std::string FilesModel::get_icon_for_category(FileCategory cat, const std::string& filename) {
    if (cat == FileCategory::Directory) {
        std::string lower = filename;
        std::transform(lower.begin(), lower.end(), lower.begin(), [](unsigned char c) { return std::tolower(c); });
        if (lower == "download" || lower == "downloads") return "folder-download";
        if (lower == "document" || lower == "documents") return "folder-documents";
        if (lower == "picture" || lower == "pictures" || lower == "photos" || lower == "images") return "folder-pictures";
        if (lower == "music" || lower == "audio") return "folder-music";
        if (lower == "video" || lower == "videos" || lower == "movies") return "folder-videos";
        if (lower == "desktop") return "user-desktop";
        if (lower == "public") return "folder-publicshare";
        if (lower == "templates") return "folder-templates";
        if (lower == "home" || filename == "~") return "user-home";
        if (filename == "/" || filename == "File System") return "drive-harddisk";
        if (lower == ".git") return "folder-git";
        return "folder";
    }

    std::string ext = "";
    auto dot_pos = filename.rfind('.');
    if (dot_pos != std::string::npos) {
        ext = filename.substr(dot_pos);
        std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return std::tolower(c); });
    }

    std::string lower_fname = filename;
    std::transform(lower_fname.begin(), lower_fname.end(), lower_fname.begin(), [](unsigned char c) { return std::tolower(c); });

    switch (cat) {
        case FileCategory::Image:
            return "image-x-generic";

        case FileCategory::Video:
            return "video-x-generic";

        case FileCategory::Audio:
            return "audio-x-generic";

        case FileCategory::Document:
            if (ext == ".pdf") return "application-pdf";
            if (ext == ".epub") return "application-epub+zip";
            if (ext == ".xls" || ext == ".xlsx" || ext == ".ods" || ext == ".csv") return "x-office-spreadsheet";
            if (ext == ".ppt" || ext == ".pptx" || ext == ".odp") return "x-office-presentation";
            return "x-office-document";

        case FileCategory::Archive:
            if (lower_fname.ends_with(".tar.gz") || lower_fname.ends_with(".tar.xz") ||
                lower_fname.ends_with(".tar.bz2") || lower_fname.ends_with(".tar.zst") ||
                ext == ".tar" || ext == ".tgz") {
                return "application-x-tar";
            }
            if (ext == ".zip") return "application-zip";
            if (ext == ".7z" || ext == ".rar") return "application-x-7z-compressed";
            if (ext == ".gz" || ext == ".xz" || ext == ".bz2" || ext == ".zst") return "application-x-compressed-tar";
            return "package-x-generic";

        case FileCategory::CodeText:
            if (ext == ".py") return "text-x-python";
            if (ext == ".cpp" || ext == ".cxx" || ext == ".cc") return "text-x-c++src";
            if (ext == ".hpp" || ext == ".hxx" || ext == ".hh") return "text-x-c++hdr";
            if (ext == ".c") return "text-x-csrc";
            if (ext == ".h") return "text-x-chdr";
            if (ext == ".rs") return "text-x-rust";
            if (ext == ".js" || ext == ".ts" || ext == ".mjs" || ext == ".cjs" || ext == ".tsx") return "text-x-javascript";
            if (ext == ".json") return "application-json";
            if (ext == ".html" || ext == ".htm") return "text-html";
            if (ext == ".css" || ext == ".scss" || ext == ".sass" || ext == ".less") return "text-css";
            if (ext == ".sh" || ext == ".bash" || ext == ".zsh" || ext == ".fish") return "application-x-shellscript";
            if (ext == ".lua") return "text-x-lua";
            if (ext == ".go") return "text-x-go";
            if (ext == ".java") return "text-x-java";
            if (ext == ".md" || ext == ".markdown") return "text-markdown";
            if (ext == ".txt") return "text-plain";
            if (ext == ".xml") return "application-xml";
            if (ext == ".patch" || ext == ".diff") return "text-x-patch";
            if (ext == ".service") return "system-run";
            if (ext == ".desktop") return "application-x-desktop";
            return "text-x-generic";

        case FileCategory::Executable:
            return "application-x-executable";

        case FileCategory::Other:
        default:
            return "text-x-generic";
    }
}

void FileItem::reload_children(bool show_hidden) {
    if (!is_dir || path.empty()) return;

    if (provider == nullptr) {
        children = FilesModel::scan_directory(path, show_hidden);
        child_count = children.size();
        size_formatted = std::to_string(child_count) + (child_count == 1 ? " item" : " items");
        subtitle = size_formatted;
    } else {
        auto p = path;
        provider = [p, show_hidden](FileItem* self) {
            self->children = FilesModel::scan_directory(p, show_hidden);
            self->child_count = self->children.size();
            self->size_formatted = std::to_string(self->child_count) + (self->child_count == 1 ? " item" : " items");
            self->subtitle = self->size_formatted;
        };
    }
}

std::shared_ptr<FileItem> FilesModel::create_directory_item(const fs::path& dir,
                                                           const std::string& custom_title,
                                                           const std::string& custom_icon,
                                                           bool show_hidden) {
    auto item = std::make_shared<FileItem>();
    item->path = dir;
    item->id = dir.string();
    item->is_dir = true;
    item->is_category = true;
    item->category = FileCategory::Directory;
    item->category_label = "Folder";

    std::string fname = custom_title.empty() ? dir.filename().string() : custom_title;
    if (fname.empty()) fname = dir.string();
    item->title = fname;
    item->is_hidden = (!item->title.empty() && item->title[0] == '.');
    item->icon = custom_icon.empty() ? get_icon_for_category(FileCategory::Directory, fname) : custom_icon;

    std::error_code ec;
    auto status = fs::symlink_status(dir, ec);
    if (!ec) {
        item->is_symlink = fs::is_symlink(status);
        item->permissions_str = "d" + format_permissions(status.permissions());
        auto mtime = fs::last_write_time(dir, ec);
        if (!ec) {
            item->mtime_formatted = format_time(mtime);
            item->mtime_epoch = static_cast<int64_t>(
                std::chrono::duration_cast<std::chrono::seconds>(mtime.time_since_epoch()).count());
        }
    }

    item->provider = [dir, show_hidden](FileItem* self) {
        self->children = FilesModel::scan_directory(dir, show_hidden);
        self->child_count = self->children.size();
        self->size_formatted = std::to_string(self->child_count) + (self->child_count == 1 ? " item" : " items");
        self->subtitle = self->size_formatted;
    };

    return item;
}

std::shared_ptr<FileItem> FilesModel::create_file_item(const fs::path& p) {
    auto item = std::make_shared<FileItem>();
    item->path = p;
    item->id = p.string();
    item->title = p.filename().string();
    if (item->title.empty()) item->title = p.string();
    item->is_hidden = (!item->title.empty() && item->title[0] == '.');
    item->is_dir = false;
    item->is_category = false;

    std::error_code ec;
    auto status = fs::symlink_status(p, ec);
    if (ec) {
        item->size_formatted = "Unknown";
        item->icon = "text-x-generic";
        return item;
    }

    item->is_symlink = fs::is_symlink(status);
    if (item->is_symlink) {
        auto target = fs::read_symlink(p, ec);
        if (!ec) item->symlink_target = target.string();
    }

    item->category = detect_category(p, false);
    item->icon = get_icon_for_category(item->category, item->title);

    switch (item->category) {
        case FileCategory::Image:      item->category_label = "Image"; break;
        case FileCategory::Video:      item->category_label = "Video"; break;
        case FileCategory::Audio:      item->category_label = "Audio"; break;
        case FileCategory::Document:   item->category_label = "Document"; break;
        case FileCategory::CodeText:   item->category_label = "Code/Text"; break;
        case FileCategory::Archive:    item->category_label = "Archive"; break;
        case FileCategory::Executable: item->category_label = "Executable"; break;
        case FileCategory::Other:
        default:                       item->category_label = "File"; break;
    }

    item->permissions_str = (item->is_symlink ? "l" : "-") + format_permissions(status.permissions());

    auto mtime = fs::last_write_time(p, ec);
    if (!ec) {
        item->mtime_formatted = format_time(mtime);
        item->mtime_epoch = static_cast<int64_t>(
            std::chrono::duration_cast<std::chrono::seconds>(mtime.time_since_epoch()).count());
    }

    item->size_bytes = fs::file_size(p, ec);
    if (!ec) {
        item->size_formatted = format_file_size(item->size_bytes);
    } else {
        item->size_formatted = "-";
    }

    item->is_text_file = (item->category == FileCategory::CodeText && item->size_bytes <= 1024 * 1024 * 2);

    item->subtitle = item->size_formatted + " • " + item->category_label;
    return item;
}

std::vector<std::shared_ptr<FileItem>> FilesModel::scan_directory(const fs::path& dir, bool show_hidden) {
    std::vector<std::shared_ptr<FileItem>> items;
    std::error_code ec;

    if (!fs::exists(dir, ec) || !fs::is_directory(dir, ec)) {
        return items;
    }

    for (fs::directory_iterator it(dir, fs::directory_options::skip_permission_denied, ec), end;
         !ec && it != end; ++it) {
        std::string fname = it->path().filename().string();
        if (!show_hidden && !fname.empty() && fname[0] == '.') {
            continue;
        }

        std::error_code is_dir_ec;
        bool is_sub_dir = fs::is_directory(it->path(), is_dir_ec);
        if (is_sub_dir) {
            items.push_back(create_directory_item(it->path(), "", "", show_hidden));
        } else {
            items.push_back(create_file_item(it->path()));
        }
    }

    // Sort: Folders first, then alphabetically case-insensitive
    std::sort(items.begin(), items.end(), [](const std::shared_ptr<FileItem>& a, const std::shared_ptr<FileItem>& b) {
        if (a->is_dir != b->is_dir) {
            return a->is_dir > b->is_dir; // Folders first
        }
        std::string a_lower = a->title;
        std::string b_lower = b->title;
        std::transform(a_lower.begin(), a_lower.end(), a_lower.begin(), [](unsigned char c) { return std::tolower(c); });
        std::transform(b_lower.begin(), b_lower.end(), b_lower.begin(), [](unsigned char c) { return std::tolower(c); });
        return a_lower < b_lower;
    });

    return items;
}

std::vector<std::string> FilesModel::tokenize_search_query(const std::string& query) {
    std::vector<std::string> tokens;
    std::string current;
    for (unsigned char ch : query) {
        if (std::isspace(ch)) {
            if (!current.empty()) {
                tokens.push_back(std::move(current));
                current.clear();
            }
        } else {
            current.push_back(static_cast<char>(std::tolower(ch)));
        }
    }
    if (!current.empty()) {
        tokens.push_back(std::move(current));
    }
    return tokens;
}

bool FilesModel::matches_search_tokens(const std::string& lower_name, const std::vector<std::string>& tokens) {
    for (const auto& tok : tokens) {
        if (lower_name.find(tok) == std::string::npos) return false;
    }
    return !tokens.empty();
}

int FilesModel::search_relevance_score(const std::string& lower_name,
                                       const std::string& lower_query,
                                       const std::vector<std::string>& tokens) {
    if (lower_name == lower_query) return 0;
    if (lower_name.rfind(lower_query, 0) == 0) return 1;
    if (!tokens.empty()) {
        bool all_word_prefix = true;
        for (const auto& tok : tokens) {
            size_t pos = lower_name.find(tok);
            if (pos == std::string::npos) {
                all_word_prefix = false;
                break;
            }
            if (pos > 0) {
                unsigned char prev = static_cast<unsigned char>(lower_name[pos - 1]);
                if (std::isalnum(prev)) {
                    all_word_prefix = false;
                }
            }
        }
        if (all_word_prefix) return 2;
    }
    if (lower_name.find(lower_query) != std::string::npos) return 3;
    return 4;
}

std::vector<std::shared_ptr<FileItem>> FilesModel::search_recursive(
    const fs::path& root_dir,
    const std::string& query,
    const SearchOptions& opts) {
    std::vector<std::shared_ptr<FileItem>> items;
    const auto tokens = tokenize_search_query(query);
    if (tokens.empty()) {
        if (opts.on_batch) opts.on_batch({}, true, false);
        return items;
    }

    std::error_code ec;
    if (!fs::exists(root_dir, ec) || !fs::is_directory(root_dir, ec)) {
        if (opts.on_batch) opts.on_batch({}, true, false);
        return items;
    }

    auto to_lower = [](const std::string& s) {
        std::string out = s;
        std::transform(out.begin(), out.end(), out.begin(),
                       [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        return out;
    };

    auto is_noisy_dir = [](const std::string& name) {
        return name == "node_modules" || name == "build" || name == "target"
            || name == "__pycache__" || name == "dist" || name == ".cache";
    };

    struct QueueEntry {
        fs::path dir;
        int depth;
    };
    std::vector<QueueEntry> queue;
    queue.push_back({root_dir, 0});

    std::vector<std::shared_ptr<FileItem>> batch;
    if (opts.batch_size > 0) batch.reserve(opts.batch_size);
    auto last_flush = std::chrono::steady_clock::now();
    bool truncated = false;
    bool cancelled = false;

    auto flush_batch = [&](bool force_done) {
        if (!opts.on_batch) return;
        if (!batch.empty() || force_done) {
            std::vector<std::shared_ptr<FileItem>> outgoing;
            outgoing.swap(batch);
            opts.on_batch(std::move(outgoing), force_done, truncated);
            last_flush = std::chrono::steady_clock::now();
        }
    };

    for (size_t head = 0; head < queue.size(); ++head) {
        if (opts.should_cancel && opts.should_cancel()) {
            cancelled = true;
            break;
        }
        if (items.size() >= opts.max_results) {
            truncated = true;
            break;
        }

        fs::path cur_dir = queue[head].dir;
        int depth = queue[head].depth;

        std::error_code it_ec;
        for (fs::directory_iterator it(cur_dir, fs::directory_options::skip_permission_denied, it_ec), end;
             !it_ec && it != end; it.increment(it_ec)) {
            if (opts.should_cancel && opts.should_cancel()) {
                cancelled = true;
                break;
            }
            if (items.size() >= opts.max_results) {
                truncated = true;
                break;
            }

            const fs::path entry_path = it->path();
            std::string fname = entry_path.filename().string();
            if (fname.empty()) continue;
            if (!opts.show_hidden && fname[0] == '.') continue;

            std::error_code st_ec;
            auto status = fs::symlink_status(entry_path, st_ec);
            if (st_ec) continue;

            bool is_sym = fs::is_symlink(status);
            bool is_dir = !is_sym && fs::is_directory(status);

            if (is_dir && cur_dir == fs::path("/")) {
                if (fname == "proc" || fname == "sys" || fname == "dev" || fname == "run") {
                    continue;
                }
            }

            const std::string lower_name = to_lower(fname);
            if (matches_search_tokens(lower_name, tokens)) {
                bool passes_filter = true;
                if (opts.filter && !opts.filter(entry_path, is_dir)) {
                    passes_filter = false;
                }
                if (passes_filter) {
                    auto item = is_dir
                        ? create_directory_item(entry_path, "", "", opts.show_hidden)
                        : create_file_item(entry_path);

                    std::error_code rel_ec;
                    fs::path rel_parent = fs::relative(cur_dir, root_dir, rel_ec);
                    if (!rel_ec && !rel_parent.empty() && rel_parent != ".") {
                        item->match_parent_rel = rel_parent.string();
                    }

                    if (opts.on_batch) {
                        batch.push_back(item);
                    }
                    items.push_back(std::move(item));

                    if (opts.on_batch) {
                        auto now = std::chrono::steady_clock::now();
                        bool size_hit = opts.batch_size > 0 && batch.size() >= opts.batch_size;
                        bool time_hit = std::chrono::duration_cast<std::chrono::milliseconds>(now - last_flush).count() >= 55;
                        if (size_hit || time_hit) {
                            flush_batch(false);
                        }
                    }
                }
            }

            if (is_dir) {
                if (!opts.show_hidden && is_noisy_dir(fname)) {
                    continue;
                }
                if (depth + 1 < opts.max_depth) {
                    queue.push_back({entry_path, depth + 1});
                } else {
                    truncated = true;
                }
            }
        }
        if (cancelled) break;
    }

    if (!cancelled) {
        flush_batch(true);
    }

    return items;
}

std::vector<std::shared_ptr<FileItem>> FilesModel::search_recursive(
    const fs::path& root_dir,
    const std::string& query,
    bool show_hidden,
    const std::function<bool()>& should_cancel,
    size_t max_results,
    int max_depth) {
    SearchOptions opts;
    opts.show_hidden = show_hidden;
    opts.should_cancel = should_cancel;
    opts.max_results = max_results;
    opts.max_depth = max_depth;
    return search_recursive(root_dir, query, opts);
}

std::vector<std::shared_ptr<FileItem>> FilesModel::build_default_tree(const std::string& start_path, bool show_hidden) {
    (void)start_path;
    return scan_directory("/", show_hidden);
}

} // namespace miqu
