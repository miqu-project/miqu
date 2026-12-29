#pragma once

#include <cstdint>
#include <memory>
#include <string>
#include <utility>
#include <vector>

namespace miqu::pdf {

enum class PdfError {
    None = 0,
    NotFound,
    InvalidFormat,
    InvalidPassword,
    SecurityError,
    PageOutOfRange,
    IoError,
    InternalError,
};

const char* pdf_error_string(PdfError err);

enum class PixelFormat {
    /// B, G, R, A byte order in memory (matches Cairo CAIRO_FORMAT_ARGB32 on little-endian).
    BGRA,
    /// R, G, B, A byte order in memory (matches Android Bitmap.Config.ARGB_8888).
    RGBA,
};

struct PdfPageSize {
    double width = 0.0;   // PDF points (1/72 in), rotation-applied
    double height = 0.0;  // PDF points (1/72 in), rotation-applied
};

/// Normalized [0..1] rectangle in top-down rendered page coordinates.
struct PdfRect {
    float left = 0.0f;
    float top = 0.0f;
    float right = 0.0f;
    float bottom = 0.0f;
};

struct PdfMetadata {
    int page_count = 0;
    std::string title;
    std::string author;
    std::string subject;
    std::string keywords;
    std::string creator;
    std::string creation_date;
    std::string mod_date;
};

struct PdfBookmark {
    std::string title;
    int page_index = -1;
    std::vector<PdfBookmark> children;
};

struct PdfLink {
    PdfRect rect;
    std::string uri;
    int dest_page = -1;
};

struct PdfSearchMatch {
    int page_index = 0;
    int char_index = 0;
    int char_count = 0;
    std::vector<PdfRect> rects;
};

struct PdfSelection {
    int page_index = 0;
    int start_char = -1;
    int char_count = 0;
    std::string text;
    std::vector<PdfRect> rects;
};

/**
 * Thread-safe RAII wrapper around a single PDFium document.
 *
 * All PDFium library calls across the process are serialized behind an internal
 * mutex because PDFium itself is not thread-safe.
 */
class PdfDocument {
public:
    ~PdfDocument();

    PdfDocument(const PdfDocument&) = delete;
    PdfDocument& operator=(const PdfDocument&) = delete;
    PdfDocument(PdfDocument&& other) noexcept;
    PdfDocument& operator=(PdfDocument&& other) noexcept;

    static std::pair<std::unique_ptr<PdfDocument>, PdfError> open_path(
        const std::string& path,
        const std::string& password = "");

    /**
     * Opens a PDF from an open file descriptor via pread() with zero temp-file copies.
     * Useful for Android content:// URIs backed by ParcelFileDescriptor.
     */
    static std::pair<std::unique_ptr<PdfDocument>, PdfError> open_fd(
        int fd,
        bool take_ownership = false,
        const std::string& password = "");

    int page_count() const;
    PdfPageSize page_size(int page_index) const;
    std::vector<PdfPageSize> all_page_sizes() const;
    PdfMetadata metadata() const;
    std::vector<PdfBookmark> bookmarks() const;
    std::vector<PdfLink> page_links(int page_index) const;

    /**
     * Renders a rectangular region [clip_x, clip_y, clip_w, clip_h] of a page scaled
     * virtually to (full_page_w x full_page_h) into caller-provided pixel memory.
     */
    bool render_region(int page_index,
                       int full_page_w,
                       int full_page_h,
                       int clip_x,
                       int clip_y,
                       int clip_w,
                       int clip_h,
                       uint8_t* out_pixels,
                       int out_stride,
                       PixelFormat format = PixelFormat::BGRA,
                       bool night_mode = false,
                       bool render_annotations = true);

    std::vector<PdfSearchMatch> search_page(int page_index,
                                            const std::string& query_utf8,
                                            bool match_case = false,
                                            bool match_whole_word = false);

    std::string extract_page_text(int page_index);

    PdfSelection select_word_at(int page_index, double norm_x, double norm_y);

    PdfSelection select_text_between(int page_index,
                                     double norm_x1,
                                     double norm_y1,
                                     double norm_x2,
                                     double norm_y2);

    /// Closes the underlying PDFium document immediately (also called by destructor).
    void close();

private:
    struct Impl;
    explicit PdfDocument(std::unique_ptr<Impl> impl);
    std::unique_ptr<Impl> m_impl;
};

} // namespace miqu::pdf
