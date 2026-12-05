# miqupaint

Classic, lightweight native Wayland raster paint application built with `miqutoolkit` and Cairo.

## Features
- **Tools**: Pencil (`P`), Brush (`B`), Eraser (`E`), Flood Fill (`G`), Color Picker (`I`), Line (`L`), Rectangle (`R`), Ellipse (`O`), Select & Move (`S`), Text (`T`).
- **Dual-Color Workflow**: Left-click draws/picks Primary color; Right-click draws/picks Secondary color; `X` swaps them.
- **Canvas Controls**: Middle-click pan, scroll zoom (`Ctrl++`/`Ctrl+-`/`Ctrl+0`), bottom-right resize handle, and 30-step Undo/Redo (`Ctrl+Z` / `Ctrl+Y`).
- **Image I/O**: Opens PNG, JPEG, BMP, WebP, GIF, etc., and saves PNG/JPEG/BMP/WebP via XDG Desktop Portal or inline path prompt.

## Usage
```bash
miqupaint [OPTIONS] [IMAGE_FILE]
```
- `--init-config`: Generate `~/.config/miqupaint/miqupaint.conf`
- `--auto-exit`: Initialize UI and exit immediately

## Closing
- **Quit**: `Super+Q` (compositor close) or the top-right Close button
