# miqugallery

Native Wayland image browser and viewer built with `miqutoolkit`.

## Features
- **Home**: Automatically scans `~/Pictures`, `~/Downloads`, `~/Desktop`, `~/Documents`, and `~` for folders containing images, shown in Grid or List view.
- **Gallery View**: Displays image thumbnails for the selected folder in Grid or List view.
- **Viewer**: Zoom (`+`/`-`/`0`/`1`, scroll, pinch), pan, rotate (`Ctrl+Left`/`Ctrl+Right`), step between images (`Left`/`Right` or `PageUp`/`PageDown`), set wallpaper, copy path (`Ctrl+Shift+C`), and inspect properties (`i` or `Alt+Enter`).

## Usage
```bash
miqugallery [OPTIONS] [IMAGE_OR_FOLDER_PATH]
```
- `--init-config`: Generate `~/.config/miqugallery/miqugallery.conf`
- `--auto-exit`: Initialize UI and exit immediately

## Closing & Navigation
- **Navigate back**: `Esc`, `Alt+Left`, or the top-bar Back button (`Viewer -> Gallery -> Home`)
- **Quit**: `Super+Q` (compositor close) or the top-right Close button
