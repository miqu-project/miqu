# miqucolorpicker

Pixel-exact Wayland screen color picker built on `wlr-screencopy-v1` and `miqutoolkit`.

## Features

- Live zoomed magnifier loupe with crosshair pixel readout
- Full keyboard nudging (`Arrow` keys, `Shift+Arrow` coarse steps, `Enter` pick, `Esc` cancel)
- Copy output in HEX, RGB, RGBA, HSL, or HSV (integrates with `miquclip` when installed)
- Hex-safe comment stripping and Two-Tier configuration

## Usage

```bash
miqucolorpicker --init-config   # ~/.config/miqucolorpicker/miqucolorpicker.conf
miqucolorpicker --help
```
