# miquclip

> **Native Wayland Clipboard Manager, Persistence Daemon, CLI & History Picker**

`miquclip` is a zero-external-tool Wayland clipboard suite built natively for the Miqu desktop ecosystem using `zwlr_data_control_v1` and `miqutoolkit`. It replaces `wl-clipboard` (`wl-copy` / `wl-paste`), `cliphist`, `wl-clip-persist`, `xclip`, and `xsel` with a single lightweight binary.

Website & Documentation: [**miqu-project.github.io**](https://miqu-project.github.io)

![miquclip Picker](assets/screenshot.png)

---

## Why `miquclip`?

On a bare Wayland compositor setup, clipboard behavior often breaks in subtle ways without multiple stitched-together utilities:
1. **Lost clipboard on app exit**: Wayland selections disappear as soon as the source window closes unless a persistence daemon holds and re-serves them.
2. **Terminal / Vim selection vs. `Ctrl+V`**: Highlighting text in a terminal or Vim sets `PRIMARY` selection rather than `CLIPBOARD`, so `Ctrl+V` in GUI apps pastes nothing unless `PRIMARY` is mirrored.
3. **No built-in history or image picker**: Standard Wayland tools provide no native UI with image thumbnails, pinning, or live search.
4. **Fragmented third-party dependencies**: Previously required installing and wiring `wl-clipboard`, `cliphist`, `wl-clip-persist`, and `xclip`.

`miquclip` solves all of these in **one self-contained binary**.

---

## Features

- **Clipboard Persistence (`persist = true`)**: Keeps copied text and images alive in the Wayland clipboard even after the originating application closes.
- **`PRIMARY` → `CLIPBOARD` Sync (`sync_primary = true`)**: Automatically mirrors `PRIMARY` selections (e.g. terminal/Vim highlights) into `CLIPBOARD` so `Ctrl+V` works seamlessly across apps.
- **Text & Image History**: Captures UTF-8 text (`text/plain;charset=utf-8`, `UTF8_STRING`, `text/plain`, `STRING`, `TEXT`) and images (`image/png`, `image/jpeg`) with FNV-1a deduplication and PNG dimension previews (`Image (W×H)`).
- **Password Manager Safety**: Automatically ignores clipboard offers carrying `x-kde-passwordManagerHint` so secrets are not persisted to disk.
- **Layer-Shell Popup Picker**: Centered `miqutoolkit` `LayerOverlay` popup (`appId = "miquclip"`) with live search, PNG/JPEG thumbnails, Pin/Delete/Clear controls, and instant copy-back on `Enter` or click.
- **Toggle Behavior**: Running `miquclip` while the picker is already open cleanly closes the existing picker via its PID file.
- **Drop-in CLI (`copy` / `paste` / `clear`)**: Replaces `wl-copy` / `wl-paste` across scripts and all Miqu apps. Talks directly to the running daemon over a Unix socket, or forks a lightweight Wayland selection server if the daemon is not running.

---

## Architecture

`miquclip` runs in three modes from the same executable:

1. **Daemon (`miquclip --daemon`)**
   - Binds `zwlr_data_control_manager_v1` (up to v2 for `PRIMARY` selection).
   - Watches `selection` and `primary_selection` events, stores entries in `ClipStore`, and re-serves the active `CLIPBOARD` offer when `persist = true`.
   - Listens on a Unix domain socket (`$XDG_RUNTIME_DIR/miquclip.sock`) for fast IPC from `miquclip copy`, `miquclip clear`, and the popup picker.
2. **Popup Picker (`miquclip` or `miquclip --picker`)**
   - Opens a `miqutoolkit` `WindowRole::LayerOverlay` window (`anchors(0)`, `keyboardInteractive(true)`, `transparent(true)`, `closeOnClickOutside(true)`, `closeOnEscape(true)`).
   - Reads `$XDG_DATA_HOME/miquclip/index.db` and renders thumbnails directly from stored image blobs.
   - Sends `SELECT` / `PIN` / `DELETE` / `CLEAR` commands to the daemon (with direct local `ClipStore` / forked-Wayland fallback if the daemon is stopped).
3. **One-Shot CLI (`miquclip copy` / `miquclip paste` / `miquclip clear`)**
   - `copy`: Sends payload to the daemon via socket (`COPY`), or falls back to a forked `zwlr_data_control_source_v1` helper (`serve_wayland_selection_forked`) that serves the selection until replaced.
   - `paste`: Performs a one-shot `zwlr_data_control_v1` read and writes raw bytes to `stdout`.
   - `clear`: Sends `CLEAR` to the daemon (or clears `ClipStore` directly) while preserving pinned entries.

---

## CLI Reference

```text
Usage:
  miquclip [--picker]               Open clipboard history popup (toggles if open)
  miquclip --daemon                 Run background persistence & history daemon
  miquclip copy [options] [text]    Copy stdin (or text args) to clipboard
  miquclip paste [options]          Print clipboard contents to stdout
  miquclip clear                    Clear unpinned clipboard history
  miquclip -h, --help               Show this help

Copy / Paste options:
  -p, --primary                     Use PRIMARY selection instead of CLIPBOARD
  -t, --type <mime>                 Specify MIME type (default: text/plain;charset=utf-8)
  -n, --no-newline                  (paste) Strip trailing newline if present
```

*(Note: `daemon` and `picker` without leading `--` are also accepted as subcommands.)*

### Examples

```bash
# Start the background daemon (usually launched by miquland autostart.conf)
miquclip --daemon

# Open (or toggle closed) the clipboard history popup
miquclip
miquclip --picker

# Copy text from arguments or stdin
miquclip copy "Hello from miquclip"
echo "piped text" | miquclip copy
printf "secret-free snippet" | miquclip copy -t text/plain

# Copy a PNG image to CLIPBOARD
miquclip copy -t image/png < screenshot.png

# Copy to PRIMARY selection
echo "primary text" | miquclip copy -p

# Paste CLIPBOARD or PRIMARY to stdout
miquclip paste
miquclip paste -n                 # strip trailing newline
miquclip paste -p                 # read PRIMARY selection
miquclip paste -t image/png > out.png

# Clear all unpinned history items (pinned items are kept)
miquclip clear
```

### Text MIME Aliasing
When serving `text/plain;charset=utf-8` or `text/plain`, `miquclip` automatically advertises standard compatibility aliases (`text/plain;charset=utf-8`, `text/plain`, `UTF8_STRING`, `STRING`, `TEXT`) so Wayland, GTK, Qt, Electron, and XWayland clients all negotiate text cleanly.

---

## Picker Controls & Shortcuts

| Input | Action |
| :--- | :--- |
| **Type in search box** | Live case-insensitive filter across entry preview text and MIME type |
| `Up` / `Down` / `PageUp` / `PageDown` | Navigate history list |
| `Enter` / **Click item** | Copy selected entry back to `CLIPBOARD` and close picker |
| `Ctrl+P` / **Pin** button | Toggle pinned state (`PINNED` badge; immune to `Clear` and `max_items` eviction) |
| `Delete` / **Delete** button | Permanently remove selected entry and its blob file |
| **Clear** button | Remove all unpinned entries (keeps pinned entries) |
| `Esc` / **Click outside** | Close picker without changing clipboard |

---

## Configuration

`miquclip` looks for configuration in the following order:
1. `$XDG_CONFIG_HOME/miquclip/miquclip.conf` (default: `~/.config/miquclip/miquclip.conf`)
2. `/usr/share/miquclip/miquclip.conf` (installed from [assets/miquclip.conf](assets/miquclip.conf))
3. Built-in defaults if neither file exists.

### Default `miquclip.conf`

```ini
# Maximum number of unpinned clipboard history items to retain
max_items = 100

# Maximum payload size per entry in bytes (default: 10 MiB)
max_entry_bytes = 10485760

# Persist clipboard contents after the source application closes
persist = true

# Mirror PRIMARY selection (terminal/Vim highlight) into CLIPBOARD for Ctrl+V
sync_primary = true

# Popup picker dimensions
picker_width = 580
picker_height = 520
```

### Option Reference

| Key | Type | Default | Range / Accepted Values | Description |
| :--- | :--- | :--- | :--- | :--- |
| `max_items` | int | `100` | `>= 1` | Max unpinned items retained in history (pinned items do not count toward eviction) |
| `max_entry_bytes` | size | `10485760` | `>= 0` (10 MiB default) | Max payload size in bytes stored per entry (one-shot reader cap is 32 MiB) |
| `persist` | bool | `true` | `true`/`false`, `1`/`0`, `yes`/`no`, `on`/`off` | Keep serving `CLIPBOARD` from daemon after source app exits |
| `sync_primary` | bool | `true` | `true`/`false`, `1`/`0`, `yes`/`no`, `on`/`off` | Mirror `PRIMARY` selection changes into `CLIPBOARD` & history |
| `picker_width` | int | `580` | `320` – `1400` px | Popup picker width |
| `picker_height` | int | `520` | `240` – `1200` px | Popup picker height |

---

## Storage & Runtime Files

| Purpose | Primary Path | Fallback (if env var unset) |
| :--- | :--- | :--- |
| **History index** | `$XDG_DATA_HOME/miquclip/index.db` | `~/.local/share/miquclip/index.db` |
| **Payload blobs** | `$XDG_DATA_HOME/miquclip/blobs/<id>.{png,jpg,txt,bin}` | `~/.local/share/miquclip/blobs/...` |
| **Daemon socket** | `$XDG_RUNTIME_DIR/miquclip.sock` | `/tmp/miquclip-<uid>.sock` |
| **Picker PID file** | `$XDG_RUNTIME_DIR/miquclip-picker.pid` | `/tmp/miquclip-picker-<uid>.pid` |

- `index.db` is a tab-separated index storing `id`, `timestamp`, `pinned`, `hash`, `mime`, `byte_size`, and escaped `preview`.
- Duplicate payloads (matching FNV-1a 64-bit hash and MIME type) are promoted to the top instead of creating duplicate entries, preserving their `pinned` state.

---

## Compositor & Desktop Integration (`miquland`)

`miquland` is pre-configured to run and style `miquclip`:

### 1. Autostart (`miquland/assets/autostart.conf` & `~/.config/miquland/autostart.conf`)
```ini
exec-once = miquclip --daemon
```

### 2. Keybinding (`miquland/assets/keybindings.conf` & `~/.config/miquland/keybindings.conf`)
```ini
bind = Super+Shift+V, miquclip
```
*(Note: `Super+V` is bound to `toggle_floating` in `miquland`.)*

### 3. Layer Rule (`miquland/assets/miquland.conf` & `~/.config/miquland/miquland.conf`)
Because `miquclip` uses `WindowRole::LayerOverlay` with `appId("miquclip")`, `miquland` styles it with backdrop blur, rounded corners, shadow, and `popin` animations:
```ini
layerrule "miquclip" {
    blur = true
    blur_ignore_opacity = true
    corner_radius = 18
    blur = true
    blur_ignore_opacity = true
    blur_corner_radius = 18
    shadow = true
    shadow_range = 8
    shadow_corner_radius = 18
    shadow_offset = 0 0
    animation_open = popin 82% 240ms md3_decel
    animation_close = popin 90% 150ms ease_out_cubic
}
```

### 4. Compositor Requirements & XWayland
- **Wayland protocol**: Requires a compositor exposing `zwlr_data_control_manager_v1` (v1 for `CLIPBOARD`, v2 for `PRIMARY`). `miquland` provides full v2 support and wires `request_set_primary_selection` via `wlr_seat_set_primary_selection`.
- **X11 / XWayland apps**: Cross-copying with legacy X11 windows still relies on `miquland`'s built-in `wlr_xwayland` bridge (and `xwayland` installed on the host), with no external `xclip`/`xsel` CLI needed.

---

## Daemon Unix Socket Protocol

For custom scripts or internal tooling, the daemon accepts newline-terminated commands on `$XDG_RUNTIME_DIR/miquclip.sock`:

| Command | Response | Behavior |
| :--- | :--- | :--- |
| `PING` | `PONG\n` | Liveness check |
| `CLEAR` | `OK\n` | Clear all unpinned entries |
| `SELECT <id>` | `OK\n` / `ERR not_found\n` / `ERR invalid_id\n` | Promote entry `<id>` and serve it on `CLIPBOARD` |
| `PIN <id>` | `OK\n` / `ERR not_found\n` / `ERR invalid_id\n` | Toggle `pinned` flag on `<id>` |
| `DELETE <id>` | `OK\n` / `ERR not_found\n` / `ERR invalid_id\n` | Delete `<id>` and its blob |
| `COPY <primary:0\|1> <bytes> <mime>\n<raw bytes>` | `OK\n` / `ERR too_large\n` / `ERR truncated\n` / `ERR bad_args\n` | Store payload and serve on `CLIPBOARD` (if `0` or `sync_primary = true`) |

---

## Ecosystem Integration

All Miqu components use `miquclip` directly with zero `wl-clipboard`, `cliphist`, or `xclip` calls:
- **`miqushot`**: Copies captured screenshots (`image/png`) via `miquclip copy -t image/png`.
- **`miqudesk`**: Copies desktop paths/text via `miquclip copy`.
- **`miqulauncher`**: Copies calculator results via `miquclip copy`.
- **`miqufiles`**: Copies file paths/URIs via `miquclip copy`.
- **`miqugallery`**: Copies image files via `miquclip copy -t image/png`.
- **`miqusettings`**: Copies Bluetooth/Ethernet details via `miquclip copy`, and includes `miquclip --daemon` in startup previews.
- **`miqutoolkit`**: `EditText` widgets read/write clipboard via `miquclip paste` / `miquclip copy`.

---

## Build & Install

### Dependencies
- `miqutoolkit`
- `wayland-client` and `wayland-scanner` (generates client bindings from [protocols/wlr-data-control-unstable-v1.xml](protocols/wlr-data-control-unstable-v1.xml))
- `xkbcommon`
- C++20 compiler & CMake >= 3.20

### Building

```bash
# From monorepo root (recommended)
cmake -B build
cmake --build build --target miquclip

# Install into /usr (or run ./install.sh)
sudo cmake --install build
```

Installed files:
- `/usr/bin/miquclip`
- `/usr/share/miquclip/miquclip.conf`

---

## Troubleshooting

- **Picker says `0 item(s)` or clipboard isn't saved after closing an app**:
  Check that `miquclip --daemon` is running (`pgrep -a miquclip`) and that `exec-once = miquclip --daemon` is in `~/.config/miquland/autostart.conf`.
- **`Super+Shift+V` doesn't open the picker**:
  Verify `bind = Super+Shift+V, miquclip` is in `~/.config/miquland/keybindings.conf` and run `miquctl reload`.
- **Changes to `miquclip.conf` didn't take effect**:
  `miquclip --daemon` reads `miquclip.conf` at startup; restart the daemon (`pkill -x miquclip && miquclip --daemon &`) to apply new daemon settings (`max_items`, `max_entry_bytes`, `persist`, `sync_primary`). Picker dimensions (`picker_width`, `picker_height`) apply on the next `miquclip` launch.
- **Socket / compositor error**:
  Confirm `WAYLAND_DISPLAY` and `XDG_RUNTIME_DIR` are set in the session environment and `miquland` is active.
