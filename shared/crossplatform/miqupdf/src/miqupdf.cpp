#include "miqupdf/miqupdf.hpp"

#include <fpdf_doc.h>
#include <fpdf_searchex.h>
#include <fpdf_text.h>
#include <fpdfview.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <cwctype>
#include <errno.h>
#include <mutex>
#include <sys/stat.h>
#include <unistd.h>

namespace miqu::pdf {

namespace {

// Virtual device coordinate grid for sub-pixel-accurate FPDF_PageToDevice normalization.
constexpr int kNormGrid = 100000;
constexpr int kMaxBookmarkDepth = 32;

std::mutex& pdfium_mutex() {
    static std::mutex s_mutex;
    return s_mutex;
}

void ensure_pdfium_initialized_locked() {
    static bool s_initialized = false;
    if (!s_initialized) {
        FPDF_LIBRARY_CONFIG config{};
        config.version = 2;
        FPDF_InitLibraryWithConfig(&config);
        s_initialized = true;
    }
}

PdfError map_last_error() {
    switch (FPDF_GetLastError()) {
        case FPDF_ERR_SUCCESS:  return PdfError::None;
        case FPDF_ERR_FILE:     return PdfError::NotFound;
        case FPDF_ERR_FORMAT:   return PdfError::InvalidFormat;
        case FPDF_ERR_PASSWORD: return PdfError::InvalidPassword;
        case FPDF_ERR_SECURITY: return PdfError::SecurityError;
        case FPDF_ERR_PAGE:     return PdfError::PageOutOfRange;
        default:                return PdfError::InternalError;
    }
}

// Encodes a UTF-8 string into null-terminated UTF-16LE (FPDF_WIDESTRING).
std::vector<uint16_t> utf8_to_utf16le(const std::string& utf8) {
    std::vector<uint16_t> out;
    out.reserve(utf8.size() + 1);

    size_t i = 0;
    const size_t n = utf8.size();
    while (i < n) {
        uint32_t cp = 0;
        const auto c = static_cast<uint8_t>(utf8[i]);
        if (c < 0x80) {
            cp = c;
            ++i;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < n) {
            cp = ((c & 0x1F) << 6) | (static_cast<uint8_t>(utf8[i + 1]) & 0x3F);
            i += 2;
        } else if ((c & 0xF0) == 0xE0 && i + 2 < n) {
            cp = ((c & 0x0F) << 12) |
                 ((static_cast<uint8_t>(utf8[i + 1]) & 0x3F) << 6) |
                 (static_cast<uint8_t>(utf8[i + 2]) & 0x3F);
            i += 3;
        } else if ((c & 0xF8) == 0xF0 && i + 3 < n) {
            cp = ((c & 0x07) << 18) |
                 ((static_cast<uint8_t>(utf8[i + 1]) & 0x3F) << 12) |
                 ((static_cast<uint8_t>(utf8[i + 2]) & 0x3F) << 6) |
                 (static_cast<uint8_t>(utf8[i + 3]) & 0x3F);
            i += 4;
        } else {
            cp = 0xFFFD;
            ++i;
        }

        if (cp <= 0xFFFF) {
            out.push_back(static_cast<uint16_t>(cp));
        } else if (cp <= 0x10FFFF) {
            cp -= 0x10000;
            out.push_back(static_cast<uint16_t>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<uint16_t>(0xDC00 + (cp & 0x3FF)));
        } else {
            out.push_back(0xFFFD);
        }
    }

    out.push_back(0);
    return out;
}

// Decodes UTF-16LE buffer (with optional length in code units, stopping at NUL) to UTF-8.
std::string utf16le_to_utf8(const uint16_t* data, size_t max_units) {
    if (!data || max_units == 0) return {};
    std::string out;
    out.reserve(max_units);

    size_t i = 0;
    while (i < max_units && data[i] != 0) {
        uint32_t cp = data[i++];
        if (cp >= 0xD800 && cp <= 0xDBFF && i < max_units && data[i] >= 0xDC00 && data[i] <= 0xDFFF) {
            uint32_t low = data[i++];
            cp = 0x10000 + (((cp - 0xD800) << 10) | (low - 0xDC00));
        }

        if (cp <= 0x7F) {
            out.push_back(static_cast<char>(cp));
        } else if (cp <= 0x7FF) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp <= 0xFFFF) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    return out;
}

std::string get_meta_text_locked(FPDF_DOCUMENT doc, const char* tag) {
    unsigned long bytes = FPDF_GetMetaText(doc, tag, nullptr, 0);
    if (bytes <= 2) return {};
    std::vector<uint16_t> buf((bytes + 1) / 2, 0);
    FPDF_GetMetaText(doc, tag, buf.data(), bytes);
    return utf16le_to_utf8(buf.data(), buf.size());
}

std::string get_bookmark_title_locked(FPDF_BOOKMARK bm) {
    unsigned long bytes = FPDFBookmark_GetTitle(bm, nullptr, 0);
    if (bytes <= 2) return {};
    std::vector<uint16_t> buf((bytes + 1) / 2, 0);
    FPDFBookmark_GetTitle(bm, buf.data(), bytes);
    return utf16le_to_utf8(buf.data(), buf.size());
}

std::string get_action_uri_locked(FPDF_DOCUMENT doc, FPDF_ACTION action) {
    unsigned long bytes = FPDFAction_GetURIPath(doc, action, nullptr, 0);
    if (bytes <= 1) return {};
    std::string buf(bytes, '\0');
    FPDFAction_GetURIPath(doc, action, buf.data(), bytes);
    if (!buf.empty() && buf.back() == '\0') {
        buf.pop_back();
    }
    return buf;
}

void collect_bookmarks_locked(FPDF_DOCUMENT doc,
                              FPDF_BOOKMARK parent,
                              std::vector<PdfBookmark>& out,
                              int depth) {
    if (depth >= kMaxBookmarkDepth) return;
    for (FPDF_BOOKMARK bm = FPDFBookmark_GetFirstChild(doc, parent);
         bm != nullptr;
         bm = FPDFBookmark_GetNextSibling(doc, bm)) {
        PdfBookmark item;
        item.title = get_bookmark_title_locked(bm);

        FPDF_DEST dest = FPDFBookmark_GetDest(doc, bm);
        if (!dest) {
            FPDF_ACTION action = FPDFBookmark_GetAction(bm);
            if (action) {
                dest = FPDFAction_GetDest(doc, action);
            }
        }
        if (dest) {
            item.page_index = FPDFDest_GetDestPageIndex(doc, dest);
        }

        collect_bookmarks_locked(doc, bm, item.children, depth + 1);
        out.push_back(std::move(item));
    }
}

PdfRect page_rect_to_norm_locked(FPDF_PAGE page,
                                 double left,
                                 double top,
                                 double right,
                                 double bottom) {
    int dx1 = 0, dy1 = 0, dx2 = 0, dy2 = 0;
    FPDF_PageToDevice(page, 0, 0, kNormGrid, kNormGrid, 0, left, top, &dx1, &dy1);
    FPDF_PageToDevice(page, 0, 0, kNormGrid, kNormGrid, 0, right, bottom, &dx2, &dy2);

    float l = std::min(dx1, dx2) / static_cast<float>(kNormGrid);
    float r = std::max(dx1, dx2) / static_cast<float>(kNormGrid);
    float t = std::min(dy1, dy2) / static_cast<float>(kNormGrid);
    float b = std::max(dy1, dy2) / static_cast<float>(kNormGrid);

    PdfRect rect;
    rect.left = std::clamp(l, 0.0f, 1.0f);
    rect.top = std::clamp(t, 0.0f, 1.0f);
    rect.right = std::clamp(r, rect.left, 1.0f);
    rect.bottom = std::clamp(b, rect.top, 1.0f);
    return rect;
}

std::vector<PdfRect> collect_text_rects_locked(FPDF_PAGE page,
                                               FPDF_TEXTPAGE text_page,
                                               int start_char,
                                               int char_count) {
    std::vector<PdfRect> rects;
    if (char_count <= 0) return rects;

    int count = FPDFText_CountRects(text_page, start_char, char_count);
    if (count <= 0) return rects;

    rects.reserve(static_cast<size_t>(count));
    for (int i = 0; i < count; ++i) {
        double left = 0, top = 0, right = 0, bottom = 0;
        if (FPDFText_GetRect(text_page, i, &left, &top, &right, &bottom)) {
            PdfRect nr = page_rect_to_norm_locked(page, left, top, right, bottom);
            if (nr.right > nr.left && nr.bottom > nr.top) {
                rects.push_back(nr);
            }
        }
    }
    return rects;
}

std::string extract_text_range_locked(FPDF_TEXTPAGE text_page, int start_char, int char_count) {
    if (char_count <= 0) return {};
    std::vector<unsigned short> buf(static_cast<size_t>(char_count) + 1, 0);
    int written = FPDFText_GetText(text_page, start_char, char_count, buf.data());
    if (written <= 1) return {};
    return utf16le_to_utf8(reinterpret_cast<const uint16_t*>(buf.data()),
                           static_cast<size_t>(written - 1));
}

bool is_word_separator(uint32_t ch) {
    return ch == 0 || ch == '\r' || ch == '\n' || ch == ' ' || ch == '\t' ||
           std::iswspace(static_cast<wint_t>(ch)) != 0 ||
           ch == '.' || ch == ',' || ch == ';' || ch == ':' || ch == '!' ||
           ch == '?' || ch == '(' || ch == ')' || ch == '[' || ch == ']' ||
           ch == '{' || ch == '}' || ch == '"' || ch == '\'' || ch == '/' ||
           ch == '\\';
}

void invert_rgb_pixels(uint8_t* pixels, int width, int height, int stride) {
    for (int y = 0; y < height; ++y) {
        uint8_t* row = pixels + static_cast<size_t>(y) * static_cast<size_t>(stride);
        for (int x = 0; x < width; ++x) {
            uint8_t* px = row + x * 4;
            px[0] = static_cast<uint8_t>(255 - px[0]);
            px[1] = static_cast<uint8_t>(255 - px[1]);
            px[2] = static_cast<uint8_t>(255 - px[2]);
            // Keep alpha channel (px[3]) unchanged.
        }
    }
}

struct FdFileReader {
    FPDF_FILEACCESS access{};
    int fd = -1;
    bool owns_fd = false;

    static int get_block(void* param, unsigned long position, unsigned char* buf, unsigned long size) {
        auto* self = static_cast<FdFileReader*>(param);
        if (!self || self->fd < 0 || !buf) return 0;

        unsigned long total_read = 0;
        while (total_read < size) {
            ssize_t n = ::pread(self->fd,
                                buf + total_read,
                                static_cast<size_t>(size - total_read),
                                static_cast<off_t>(position + total_read));
            if (n > 0) {
                total_read += static_cast<unsigned long>(n);
            } else if (n == 0) {
                break;
            } else if (errno == EINTR) {
                continue;
            } else {
                return 0;
            }
        }
        return total_read == size ? 1 : 0;
    }

    ~FdFileReader() {
        if (owns_fd && fd >= 0) {
            ::close(fd);
            fd = -1;
        }
    }
};

} // namespace

const char* pdf_error_string(PdfError err) {
    switch (err) {
        case PdfError::None:            return "No error";
        case PdfError::NotFound:        return "File not found or could not be opened";
        case PdfError::InvalidFormat:   return "Invalid or corrupted PDF format";
        case PdfError::InvalidPassword: return "Password required or incorrect";
        case PdfError::SecurityError:   return "Unsupported PDF security handler";
        case PdfError::PageOutOfRange:  return "Page index out of range";
        case PdfError::IoError:         return "I/O error reading PDF";
        case PdfError::InternalError:   return "PDFium internal error";
    }
    return "Unknown PDF error";
}

struct PdfDocument::Impl {
    FPDF_DOCUMENT doc = nullptr;
    std::unique_ptr<FdFileReader> fd_reader;
    int cached_page_index = -1;
    FPDF_PAGE cached_page = nullptr;
    FPDF_TEXTPAGE cached_text_page = nullptr;

    void clear_cached_page_locked() {
        if (cached_text_page) {
            FPDFText_ClosePage(cached_text_page);
            cached_text_page = nullptr;
        }
        if (cached_page) {
            FPDF_ClosePage(cached_page);
            cached_page = nullptr;
        }
        cached_page_index = -1;
    }

    FPDF_PAGE get_page_locked(int page_index) {
        if (!doc || page_index < 0) return nullptr;
        if (cached_page_index == page_index && cached_page) {
            return cached_page;
        }
        clear_cached_page_locked();
        FPDF_PAGE p = FPDF_LoadPage(doc, page_index);
        if (p) {
            cached_page_index = page_index;
            cached_page = p;
        }
        return p;
    }

    FPDF_TEXTPAGE get_text_page_locked(int page_index) {
        FPDF_PAGE p = get_page_locked(page_index);
        if (!p) return nullptr;
        if (!cached_text_page) {
            cached_text_page = FPDFText_LoadPage(p);
        }
        return cached_text_page;
    }

    void close_locked() {
        clear_cached_page_locked();
        if (doc) {
            FPDF_CloseDocument(doc);
            doc = nullptr;
        }
        fd_reader.reset();
    }
};

PdfDocument::PdfDocument(std::unique_ptr<Impl> impl) : m_impl(std::move(impl)) {}

PdfDocument::~PdfDocument() {
    close();
}

PdfDocument::PdfDocument(PdfDocument&& other) noexcept = default;
PdfDocument& PdfDocument::operator=(PdfDocument&& other) noexcept {
    if (this != &other) {
        close();
        m_impl = std::move(other.m_impl);
    }
    return *this;
}

void PdfDocument::close() {
    if (!m_impl) return;
    std::lock_guard<std::mutex> lock(pdfium_mutex());
    m_impl->close_locked();
    m_impl.reset();
}

std::pair<std::unique_ptr<PdfDocument>, PdfError> PdfDocument::open_path(
    const std::string& path,
    const std::string& password) {
    std::lock_guard<std::mutex> lock(pdfium_mutex());
    ensure_pdfium_initialized_locked();

    const char* pw = password.empty() ? nullptr : password.c_str();
    FPDF_DOCUMENT doc = FPDF_LoadDocument(path.c_str(), pw);
    if (!doc) {
        return {nullptr, map_last_error()};
    }

    auto impl = std::make_unique<Impl>();
    impl->doc = doc;
    return {std::unique_ptr<PdfDocument>(new PdfDocument(std::move(impl))), PdfError::None};
}

std::pair<std::unique_ptr<PdfDocument>, PdfError> PdfDocument::open_fd(
    int fd,
    bool take_ownership,
    const std::string& password) {
    if (fd < 0) {
        return {nullptr, PdfError::IoError};
    }

    struct stat st{};
    if (::fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size <= 0) {
        if (take_ownership) ::close(fd);
        return {nullptr, PdfError::IoError};
    }

    std::lock_guard<std::mutex> lock(pdfium_mutex());
    ensure_pdfium_initialized_locked();

    auto reader = std::make_unique<FdFileReader>();
    reader->fd = fd;
    reader->owns_fd = take_ownership;
    reader->access.m_FileLen = static_cast<unsigned long>(st.st_size);
    reader->access.m_GetBlock = &FdFileReader::get_block;
    reader->access.m_Param = reader.get();

    const char* pw = password.empty() ? nullptr : password.c_str();
    FPDF_DOCUMENT doc = FPDF_LoadCustomDocument(&reader->access, pw);
    if (!doc) {
        PdfError err = map_last_error();
        return {nullptr, err};
    }

    auto impl = std::make_unique<Impl>();
    impl->doc = doc;
    impl->fd_reader = std::move(reader);
    return {std::unique_ptr<PdfDocument>(new PdfDocument(std::move(impl))), PdfError::None};
}

int PdfDocument::page_count() const {
    if (!m_impl) return 0;
    std::lock_guard<std::mutex> lock(pdfium_mutex());
    return m_impl->doc ? FPDF_GetPageCount(m_impl->doc) : 0;
}

PdfPageSize PdfDocument::page_size(int page_index) const {
    PdfPageSize sz{};
    if (!m_impl) return sz;
    std::lock_guard<std::mutex> lock(pdfium_mutex());
    if (!m_impl->doc) return sz;
    FS_SIZEF s{};
    if (FPDF_GetPageSizeByIndexF(m_impl->doc, page_index, &s)) {
        sz.width = s.width;
        sz.height = s.height;
    }
    return sz;
}

std::vector<PdfPageSize> PdfDocument::all_page_sizes() const {
    std::vector<PdfPageSize> sizes;
    if (!m_impl) return sizes;
    std::lock_guard<std::mutex> lock(pdfium_mutex());
    if (!m_impl->doc) return sizes;
    int count = FPDF_GetPageCount(m_impl->doc);
    if (count <= 0) return sizes;
    sizes.reserve(static_cast<size_t>(count));
    for (int i = 0; i < count; ++i) {
        FS_SIZEF s{};
        if (FPDF_GetPageSizeByIndexF(m_impl->doc, i, &s)) {
            sizes.push_back({s.width, s.height});
        } else {
            sizes.push_back({612.0, 792.0});
        }
    }
    return sizes;
}

PdfMetadata PdfDocument::metadata() const {
    PdfMetadata meta;
    if (!m_impl) return meta;
    std::lock_guard<std::mutex> lock(pdfium_mutex());
    if (!m_impl->doc) return meta;

    meta.page_count = FPDF_GetPageCount(m_impl->doc);
    meta.title = get_meta_text_locked(m_impl->doc, "Title");
    meta.author = get_meta_text_locked(m_impl->doc, "Author");
    meta.subject = get_meta_text_locked(m_impl->doc, "Subject");
    meta.keywords = get_meta_text_locked(m_impl->doc, "Keywords");
    meta.creator = get_meta_text_locked(m_impl->doc, "Creator");
    meta.creation_date = get_meta_text_locked(m_impl->doc, "CreationDate");
    meta.mod_date = get_meta_text_locked(m_impl->doc, "ModDate");
    return meta;
}

std::vector<PdfBookmark> PdfDocument::bookmarks() const {
    std::vector<PdfBookmark> out;
    if (!m_impl) return out;
    std::lock_guard<std::mutex> lock(pdfium_mutex());
    if (!m_impl->doc) return out;
    collect_bookmarks_locked(m_impl->doc, nullptr, out, 0);
    return out;
}

std::vector<PdfLink> PdfDocument::page_links(int page_index) const {
    std::vector<PdfLink> out;
    if (!m_impl) return out;
    std::lock_guard<std::mutex> lock(pdfium_mutex());
    FPDF_PAGE page = m_impl->get_page_locked(page_index);
    if (!page) return out;

    int start_pos = 0;
    FPDF_LINK link = nullptr;
    while (FPDFLink_Enumerate(page, &start_pos, &link)) {
        FS_RECTF r{};
        if (!FPDFLink_GetAnnotRect(link, &r)) continue;

        PdfLink item;
        item.rect = page_rect_to_norm_locked(page, r.left, r.top, r.right, r.bottom);

        FPDF_ACTION action = FPDFLink_GetAction(link);
        if (action) {
            unsigned long type = FPDFAction_GetType(action);
            if (type == PDFACTION_URI) {
                item.uri = get_action_uri_locked(m_impl->doc, action);
            } else if (type == PDFACTION_GOTO) {
                FPDF_DEST dest = FPDFAction_GetDest(m_impl->doc, action);
                if (dest) {
                    item.dest_page = FPDFDest_GetDestPageIndex(m_impl->doc, dest);
                }
            }
        }
        if (item.uri.empty() && item.dest_page < 0) {
            FPDF_DEST dest = FPDFLink_GetDest(m_impl->doc, link);
            if (dest) {
                item.dest_page = FPDFDest_GetDestPageIndex(m_impl->doc, dest);
            }
        }

        if (!item.uri.empty() || item.dest_page >= 0) {
            out.push_back(std::move(item));
        }
    }
    return out;
}

bool PdfDocument::render_region(int page_index,
                                int full_page_w,
                                int full_page_h,
                                int clip_x,
                                int clip_y,
                                int clip_w,
                                int clip_h,
                                uint8_t* out_pixels,
                                int out_stride,
                                PixelFormat format,
                                bool night_mode,
                                bool render_annotations) {
    if (!m_impl || !out_pixels || full_page_w <= 0 || full_page_h <= 0 ||
        clip_w <= 0 || clip_h <= 0 || out_stride <= 0 ||
        static_cast<size_t>(clip_w) > static_cast<size_t>(out_stride) / 4) {
        return false;
    }

    std::lock_guard<std::mutex> lock(pdfium_mutex());
    FPDF_PAGE page = m_impl->get_page_locked(page_index);
    if (!page) return false;

    FPDF_BITMAP bitmap = FPDFBitmap_CreateEx(clip_w, clip_h, FPDFBitmap_BGRA, out_pixels, out_stride);
    if (!bitmap) return false;

    FPDFBitmap_FillRect(bitmap, 0, 0, clip_w, clip_h, 0xFFFFFFFF);

    int flags = FPDF_LCD_TEXT;
    if (render_annotations) flags |= FPDF_ANNOT;
    if (format == PixelFormat::RGBA) flags |= FPDF_REVERSE_BYTE_ORDER;

    FPDF_RenderPageBitmap(bitmap, page, -clip_x, -clip_y, full_page_w, full_page_h, 0, flags);
    FPDFBitmap_Destroy(bitmap);

    if (night_mode) {
        invert_rgb_pixels(out_pixels, clip_w, clip_h, out_stride);
    }
    return true;
}

std::vector<PdfSearchMatch> PdfDocument::search_page(int page_index,
                                                     const std::string& query_utf8,
                                                     bool match_case,
                                                     bool match_whole_word) {
    std::vector<PdfSearchMatch> matches;
    if (!m_impl || query_utf8.empty()) return matches;

    std::vector<uint16_t> query_u16 = utf8_to_utf16le(query_utf8);
    if (query_u16.size() <= 1) return matches;

    std::lock_guard<std::mutex> lock(pdfium_mutex());
    FPDF_PAGE page = m_impl->get_page_locked(page_index);
    FPDF_TEXTPAGE text_page = m_impl->get_text_page_locked(page_index);
    if (!page || !text_page) return matches;

    unsigned long flags = 0;
    if (match_case) flags |= FPDF_MATCHCASE;
    if (match_whole_word) flags |= FPDF_MATCHWHOLEWORD;

    FPDF_SCHHANDLE search = FPDFText_FindStart(text_page, query_u16.data(), flags, 0);
    if (!search) return matches;

    while (FPDFText_FindNext(search)) {
        int start = FPDFText_GetSchResultIndex(search);
        int count = FPDFText_GetSchCount(search);
        if (start < 0 || count <= 0) continue;

        PdfSearchMatch m;
        m.page_index = page_index;
        m.char_index = start;
        m.char_count = count;
        m.rects = collect_text_rects_locked(page, text_page, start, count);
        if (!m.rects.empty()) {
            matches.push_back(std::move(m));
        }
    }

    FPDFText_FindClose(search);
    return matches;
}

std::string PdfDocument::extract_page_text(int page_index) {
    if (!m_impl) return {};
    std::lock_guard<std::mutex> lock(pdfium_mutex());
    FPDF_TEXTPAGE text_page = m_impl->get_text_page_locked(page_index);
    if (!text_page) return {};
    int char_count = FPDFText_CountChars(text_page);
    if (char_count <= 0) return {};
    return extract_text_range_locked(text_page, 0, char_count);
}

PdfSelection PdfDocument::select_word_at(int page_index, double norm_x, double norm_y) {
    PdfSelection sel;
    sel.page_index = page_index;
    if (!m_impl) return sel;

    std::lock_guard<std::mutex> lock(pdfium_mutex());
    FPDF_PAGE page = m_impl->get_page_locked(page_index);
    FPDF_TEXTPAGE text_page = m_impl->get_text_page_locked(page_index);
    if (!page || !text_page) return sel;

    double px = 0.0, py = 0.0;
    int dx = static_cast<int>(std::clamp(norm_x, 0.0, 1.0) * kNormGrid);
    int dy = static_cast<int>(std::clamp(norm_y, 0.0, 1.0) * kNormGrid);
    if (!FPDF_DeviceToPage(page, 0, 0, kNormGrid, kNormGrid, 0, dx, dy, &px, &py)) {
        return sel;
    }

    int idx = FPDFText_GetCharIndexAtPos(text_page, px, py, 10.0, 10.0);
    int total = FPDFText_CountChars(text_page);
    if (idx < 0 || idx >= total) return sel;

    if (is_word_separator(FPDFText_GetUnicode(text_page, idx))) {
        return sel;
    }

    int start = idx;
    while (start > 0 && !is_word_separator(FPDFText_GetUnicode(text_page, start - 1))) {
        --start;
    }
    int end = idx;
    while (end + 1 < total && !is_word_separator(FPDFText_GetUnicode(text_page, end + 1))) {
        ++end;
    }

    sel.start_char = start;
    sel.char_count = end - start + 1;
    sel.text = extract_text_range_locked(text_page, sel.start_char, sel.char_count);
    sel.rects = collect_text_rects_locked(page, text_page, sel.start_char, sel.char_count);
    return sel;
}

PdfSelection PdfDocument::select_text_between(int page_index,
                                              double norm_x1,
                                              double norm_y1,
                                              double norm_x2,
                                              double norm_y2) {
    PdfSelection sel;
    sel.page_index = page_index;
    if (!m_impl) return sel;

    std::lock_guard<std::mutex> lock(pdfium_mutex());
    FPDF_PAGE page = m_impl->get_page_locked(page_index);
    FPDF_TEXTPAGE text_page = m_impl->get_text_page_locked(page_index);
    if (!page || !text_page) return sel;

    double px1 = 0.0, py1 = 0.0, px2 = 0.0, py2 = 0.0;
    int dx1 = static_cast<int>(std::clamp(norm_x1, 0.0, 1.0) * kNormGrid);
    int dy1 = static_cast<int>(std::clamp(norm_y1, 0.0, 1.0) * kNormGrid);
    int dx2 = static_cast<int>(std::clamp(norm_x2, 0.0, 1.0) * kNormGrid);
    int dy2 = static_cast<int>(std::clamp(norm_y2, 0.0, 1.0) * kNormGrid);
    if (!FPDF_DeviceToPage(page, 0, 0, kNormGrid, kNormGrid, 0, dx1, dy1, &px1, &py1) ||
        !FPDF_DeviceToPage(page, 0, 0, kNormGrid, kNormGrid, 0, dx2, dy2, &px2, &py2)) {
        return sel;
    }

    int i1 = FPDFText_GetCharIndexAtPos(text_page, px1, py1, 14.0, 14.0);
    int i2 = FPDFText_GetCharIndexAtPos(text_page, px2, py2, 14.0, 14.0);
    if (i1 < 0 || i2 < 0) return sel;

    int start = std::min(i1, i2);
    int end = std::max(i1, i2);
    sel.start_char = start;
    sel.char_count = end - start + 1;
    sel.text = extract_text_range_locked(text_page, sel.start_char, sel.char_count);
    sel.rects = collect_text_rects_locked(page, text_page, sel.start_char, sel.char_count);
    return sel;
}

} // namespace miqu::pdf
