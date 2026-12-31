# miqupdf

Shared C++20 PDFium wrapper library powering native PDF rendering in the Miqu Desktop Ecosystem (`miqureader`).

## Capabilities

- Thread-safe document opening (`S_ISREG`-checked file descriptors, password support)
- Overflow-safe Cairo/ARGB stride-checked page rasterization
- Page text extraction, full-document search, bookmarks/TOC tree, and hyperlink metadata

## Build

Compiled automatically as part of the unified monorepo via `cd .. && ./install.sh`.
