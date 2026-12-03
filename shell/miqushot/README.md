# miqushot

> **Native Wayland Screenshot, Annotation & Screen-Pinning Utility**

`miqushot` is a fast, self-contained Wayland screenshot and annotation suite built natively for the Miqu desktop ecosystem using `zwlr_screencopy_manager_v1`, `wlr-layer-shell-unstable-v1`, Cairo/Pango, and `miqutoolkit`. It replaces external pipelines like `grim`, `slurp`, `swappy`/`satty`, and `wl-copy` with a single binary that integrates directly with `miquland` and `miquclip`.

Website & Documentation: [**miqu-project.github.io**](https://miqu-project.github.io)

![miqushot Region & Annotation Overlay](assets/screenshot.png)

---

## Features

- **Zero External Capture Tools**: Captures outputs directly over Wayland via `zwlr_screencopy_manager_v1` (`protocols/wlr-screencopy-unstable-v1.xml`) and copies PNGs directly through `miquclip`.
- **Multi-Monitor Layer-Shell Overlay**: Spans a `WindowRole::LayerOverlay` (`miqushot-overlay`) across every connected output simultaneously so selections can cross monitor boundaries seamlessly.
- **Smart Window Snapping**: Queries mapped windows on the active workspace from `miquland` via `miquctl -j` (`show_window_snap = true`)—hover a window to highlight it and click to select it, or drag anywhere for a custom region.
- **Zoomed Pixel Magnifier Loupe**: Displays a `13 × 13` pixel-grid loupe (`show_magnifier = true`) with a highlighted center pixel and live global `(x, y)` coordinates while selecting.
- **Interactive Region Adjustment**: Shows a live `W × H` dimension badge and 8 resize handles (4 corners + 4 edges) plus drag-to-move for fine-tuning after selection.
- **Built-in Annotation Editor**: Non-destructive vector/pixel annotation layer with 9 tools (Select, Arrow, Rectangle, Highlight, Ellipse, Freehand, Text, Blur/Pixelate, Step Counter), 8-color palette, 3 stroke widths, and Undo/Redo/Clear history.
- **Pin to Screen**: Float any captured/annotated region as a frameless-style toplevel reference window (`Pin` / `Ctrl+P`) with quick copy (`Ctrl+C`) and save (`Ctrl+S`).
- **Multi-Format Export & Notifications**: Saves `.png` natively via Cairo or `.jpg`/`.jpeg`/`.bmp`/`.webp` via `gdk-pixbuf`, with optional desktop notifications via `notify-send`.
- **Reusable Capture Library**: Exposes `miqushot_capture` (screencopy, window IPC, and image I/O) as a static library shared with `miqucolorpicker`.

---

## CLI Reference

```text
miqushot — Wayland Screenshot & Annotation Utility

Usage: miqushot [OPTIONS]

Capture Modes:
  -r, --region             Interactive region / window selection (default)
  -f, --full               Capture entire desktop (all outputs)
  -w, --window             Capture currently focused window
  -o, --output <name>      Capture specific monitor/output by name

Options:
  -e, --edit               Open captured fullscreen/window in annotation editor
  -c, --cursor             Include mouse cursor in capture
  -d, --delay <seconds>    Delay in seconds before capturing
  -s, --save <path>        Save output to specified file path
  --copy, --clipboard      Copy directly to clipboard (skip disk save in -f/-w/-o)
  --config <path>          Use custom configuration file
  --init-config            Generate default user configuration file
  -h, --help               Show this help message and exit
```

### Examples

```bash
# Interactive region / window selection with annotation toolbar (default)
miqushot

# Capture all outputs immediately and save to default save_dir
miqushot -f

# Capture all outputs and open immediately in the annotation editor
miqushot -f -e

# Capture the currently focused window and copy directly to clipboard
miqushot -w --copy

# Capture a specific monitor (e.g. DP-1) after a 3-second delay, including cursor
miqushot -o DP-1 -d 3 -c

# Save a region capture to a specific JPEG path
miqushot -s ~/Pictures/clip.jpg

# Generate ~/.config/miqushot/miqushot.conf from the default template
miqushot --init-config

# Run with a custom config file
miqushot --config /path/to/custom.conf
```

*(Note: In interactive mode (`-r` or `-f -e`), passing `-s <path>` overrides the destination used by `Save` / `Ctrl+S` / `Shift+Enter`.)*

---

## Interactive Overlay & Editor

### 1. Region & Window Selection
- **Drag anywhere** on the dimmed backdrop to draw a custom selection rectangle.
- **Hover & click a window** (when `show_window_snap = true`) to snap the selection to that window's exact bounds.
- **Move / Resize**: With the `Sel` (`1`) tool active, drag inside the selection to move it or drag any of the 8 corner/edge handles to resize it.
- **Magnifier**: While hovering before or during selection, a `13 × 13` zoomed pixel loupe tracks the cursor with global `(x, y)` coordinates.

### 2. Annotation Tools

Select tools by clicking the floating toolbar or pressing keys `1`–`9`:

| Key | Toolbar Label | Tool | Description |
| :--- | :--- | :--- | :--- |
| `1` | `Sel` | **Select / Adjust** | Move or resize the capture selection rectangle |
| `2` | `Arr` | **Arrow** | Draw a directional arrow (`start` → `end`) |
| `3` | `Box` | **Rectangle** | Draw an outlined rectangle |
| `4` | `Hi` | **Highlight** | Draw a translucent marker highlight |
| `5` | `Cir` | **Ellipse** | Draw an outlined ellipse / circle |
| `6` | `Pen` | **Freehand** | Draw smooth freehand strokes |
| `7` | `Txt` | **Text** | Click to place an inline text cursor, type UTF-8 text, press `Enter` to commit (`Esc` to cancel) |
| `8` | `Blur` | **Blur / Pixelate** | Pixelate sensitive regions using `pixelate_block_size` (default `12` px) |
| `9` | `123` | **Counter** | Click to stamp auto-incrementing numbered callout badges (`1`, `2`, `3`, …) |

*(When launched with `miqushot -f -e`, the entire desktop is pre-selected and the active tool defaults to `Arr`.)*

### 3. Colors, Stroke Width & History
- **Color Palette (8 swatches)**: `#ff4757` (Red, default), `#ffa502` (Orange), `#ffd32a` (Yellow), `#2ed573` (Green), `#1e90ff` (Blue), `#a55eea` (Purple), `#ffffff` (White), `#1e272e` (Dark).
- **Stroke Width Dot**: Click the dot button in the toolbar to cycle stroke widths between `2.0` px, `4.0` px, and `7.0` px (initial value comes from `default_stroke_width`).
- **History Buttons**: `Undo`, `Redo`, and `Clr` (clear all annotations).

### 4. Keyboard Shortcuts & Actions

| Input | Action |
| :--- | :--- |
| `1` – `9` | Switch active annotation/selection tool |
| `Ctrl+Z` | Undo last annotation |
| `Ctrl+Y` / `Ctrl+Shift+Z` | Redo annotation |
| `Ctrl+C` / `Enter` / **Copy** | Copy composited selection + annotations to clipboard and close |
| `Shift+Enter` | Save to disk **and** copy to clipboard, then close |
| `Ctrl+S` / **Save** | Save to disk (and also copy if `copy_on_save = true`), then close |
| `Ctrl+P` / **Pin** | Float selection as a pinned reference window and close overlay |
| `Esc` / **Cancel** | Cancel and close overlay without saving or copying |

---

## Pin-to-Screen Window (`Pin`)

Clicking **Pin** or pressing `Ctrl+P` closes the fullscreen overlay and opens a `WindowRole::Toplevel` window (`title = "miqushot — Pinned"`, `app_id = "org.miqu.miqushot.pin"`) displaying the composited screenshot with a subtle `1px` border:

| Shortcut | Action |
| :--- | :--- |
| `Ctrl+C` | Copy pinned screenshot to clipboard |
| `Ctrl+S` | Save pinned screenshot to `save_dir` |
| `Esc` / `q` | Close pinned window |

---

## Configuration

`miqushot` resolves its configuration file in the following order:
1. Custom path passed via `--config <path>`
2. `$XDG_CONFIG_HOME/miqushot/miqushot.conf` (default: `~/.config/miqushot/miqushot.conf`)
3. `/usr/share/miqushot/miqushot.conf` (installed from [assets/miqushot.conf](assets/miqushot.conf))
4. Built-in defaults if neither file exists.

Generate a user config file anytime with:
```bash
miqushot --init-config
```

### Default `miqushot.conf`

```ini
[general]
save_dir = ~/Pictures/Screenshots
filename_format = miqushot_%Y%m%d_%H%M%S.png
include_cursor = false
copy_on_save = false
notify_on_capture = true
show_magnifier = true
show_window_snap = true
backdrop_opacity = 0.45
default_annotation_color = #ff4757
default_stroke_width = 3.0
pixelate_block_size = 12

# Optional miqutoolkit theme override:
# source = ~/.config/miqusettings/current/miqutoolkit.conf
```

### Option Reference

| Key | Type | Default | Range / Notes | Description |
| :--- | :--- | :--- | :--- | :--- |
| `save_dir` | path | `~/Pictures/Screenshots` | Supports `~` expansion | Default directory for saved screenshots |
| `filename_format` | string | `miqushot_%Y%m%d_%H%M%S.png` | `strftime` tokens | Output filename template |
| `include_cursor` | bool | `false` | `true`/`false`, `1`/`0`, `yes`/`no`, `on`/`off` | Include mouse cursor in captures by default (`-c` overrides to `true`) |
| `copy_on_save` | bool | `false` | bool | Automatically copy to clipboard whenever saving to disk |
| `notify_on_capture` | bool | `true` | bool | Send desktop notification via `notify-send` on copy/save |
| `show_magnifier` | bool | `true` | bool | Show `13 × 13` pixel magnifier loupe during selection |
| `show_window_snap` | bool | `true` | bool | Highlight and snap to visible windows on hover |
| `backdrop_opacity` | float | `0.45` | `0.0` – `0.9` (clamped) | Dimming opacity outside the active selection |
| `default_annotation_color` | hex | `#ff4757` | `#RRGGBB` | Initial annotation color |
| `default_stroke_width` | float | `3.0` | `1.0` – `24.0` px (clamped) | Initial stroke width for vector annotations |
| `pixelate_block_size` | int | `12` | `4` – `48` px (clamped) | Block size used by the `Blur` pixelate tool |

UI colors (`surface`, `on_surface`, `surface_variant`, `primary`, `on_primary`, `outline`), `font_family`, `font_size`, and `corner_radius` are automatically inherited from `miqutoolkit` (`~/.config/miqutoolkit/miqutoolkit.conf` or `/usr/share/miqutoolkit/miqutoolkit.conf`), and can be overridden via `source = ...` inside `miqushot.conf`.

---

## Output Formats, Clipboard & Notifications

- **Disk Export**:
  - `.png` (or no extension): Written directly via `cairo_surface_write_to_png`.
  - `.jpg`, `.jpeg`, `.bmp`, `.webp`: Converted from Cairo ARGB32 to `GdkPixbuf` RGB and saved via `gdk_pixbuf_save`.
  - Parent directories are created automatically if missing.
- **Clipboard**: Calls `miquclip copy --type image/png` and pipes the PNG stream directly over stdin.
- **Notifications**: Calls `notify-send -a miqushot` (with the saved image path as the notification icon when saved to disk).

---

## Compositor Integration (`miquland`)

`miquland` ships with default keybindings in `miquland/assets/keybindings.conf` (and `~/.config/miquland/keybindings.conf`):

```ini
bind = Print, miqushot
bind = Ctrl+Print, miqushot -f
bind = Alt+Print, miqushot -w
```

- **Protocol requirement**: Requires a Wayland compositor exposing `zwlr_screencopy_manager_v1` (and `zwlr_layer_shell_v1` via `miqutoolkit` for the interactive overlay).
- **Window snapping & `-w`**: Queries `miquctl -j` for active workspace windows and the currently focused window.

---

## Build & Install

### Dependencies
- `miqutoolkit`
- `wayland-client` and `wayland-scanner`
- `cairo`, `pangocairo`, `gdk-pixbuf-2.0`
- `xkbcommon`
- C++20 compiler & CMake >= 3.20

### Building

```bash
# From monorepo root (recommended)
cmake -B build
cmake --build build --target miqushot

# Install into /usr (or run ./install.sh)
sudo cmake --install build
```

Installed files:
- `/usr/bin/miqushot`
- `/usr/share/miqushot/miqushot.conf`
- `/usr/share/applications/miqushot.desktop`
- `/usr/share/icons/hicolor/scalable/apps/miqushot.svg`

---

## Troubleshooting

- **`Compositor does not expose zwlr_screencopy_manager_v1`**:
  `miqushot` requires a wlroots-based Wayland compositor (`miquland`, Sway, Hyprland, etc.) with `wlr-screencopy-unstable-v1` enabled.
- **Window snapping or `miqushot -w` reports no active window**:
  Ensure `miquctl` is in `PATH` and `miquland` is running; `miqushot` falls back gracefully to manual drag selection if `miquctl` is unavailable.
- **Copy to clipboard does nothing**:
  Verify `miquclip` is installed and `miquclip --daemon` is running so clipboard contents persist after `miqushot` exits.
- **`Print` / `Ctrl+Print` / `Alt+Print` keybindings don't trigger**:
  Check `~/.config/miquland/keybindings.conf` for the `Print` bindings and run `miquctl reload`.
