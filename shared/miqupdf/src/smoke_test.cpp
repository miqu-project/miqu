#include "miqupdf/miqupdf.hpp"

#include <cmath>
#include <cstdint>
#include <iostream>
#include <string>
#include <vector>

int main(int argc, char* argv[]) {
    if (argc < 2) {
        std::cerr << "Usage: miqupdf_smoke <file.pdf> [search_query] [password]\n";
        return 1;
    }

    const std::string path = argv[1];
    const std::string query = argc >= 3 ? argv[2] : "";
    const std::string password = argc >= 4 ? argv[3] : "";

    auto [doc, err] = miqu::pdf::PdfDocument::open_path(path, password);
    if (!doc) {
        std::cerr << "Failed to open PDF: " << miqu::pdf::pdf_error_string(err) << "\n";
        return 2;
    }

    auto meta = doc->metadata();
    std::cout << "Pages: " << meta.page_count << "\n"
              << "Title: " << meta.title << "\n"
              << "Author: " << meta.author << "\n"
              << "Bookmarks: " << doc->bookmarks().size() << "\n";

    if (meta.page_count > 0) {
        auto sz = doc->page_size(0);
        int w = 400;
        int h = std::max(1, static_cast<int>(std::round(w * (sz.height / std::max(1.0, sz.width)))));
        std::vector<uint8_t> pixels(static_cast<size_t>(w) * static_cast<size_t>(h) * 4);
        bool ok = doc->render_region(0, w, h, 0, 0, w, h, pixels.data(), w * 4,
                                     miqu::pdf::PixelFormat::BGRA, false, true);
        std::cout << "Render page 0 (" << w << "x" << h << "): " << (ok ? "OK" : "FAIL") << "\n";

        auto links = doc->page_links(0);
        std::cout << "Page 0 links: " << links.size() << "\n";

        auto text = doc->extract_page_text(0);
        std::cout << "Page 0 text length: " << text.size() << " bytes\n";
    }

    if (!query.empty()) {
        int total_matches = 0;
        for (int p = 0; p < meta.page_count; ++p) {
            auto matches = doc->search_page(p, query);
            for (const auto& m : matches) {
                ++total_matches;
                if (total_matches <= 5 && !m.rects.empty()) {
                    const auto& r = m.rects.front();
                    std::cout << "  Match p" << (p + 1) << " [" << r.left << ", " << r.top
                              << ", " << r.right << ", " << r.bottom << "]\n";
                }
            }
        }
        std::cout << "Total matches for '" << query << "': " << total_matches << "\n";
    }

    return 0;
}
