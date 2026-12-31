# miqucalc

Native Wayland basic & scientific calculator built with `miqutoolkit`.

## Features

- Recursive-descent expression parser with correct operator precedence (`-2^2 = -4`, `2^-3 = 0.125`), parentheses, scientific notation, `sin`, `cos`, `tan`, `sqrt`, `ln`, `log`, `abs`, `pi`, `e`, and `ans`
- Live preview evaluation, calculation history drawer (`Ctrl+H`), sign toggle, and copy-to-clipboard (`Ctrl+C`)
- Keyboard & pointer parity (`Esc`/`Delete` clears, `Enter`/`=` evaluates) and live `sync_theme()`

## Usage

```bash
miqucalc --init-config   # ~/.config/miqucalc/miqucalc.conf
miqucalc --help
```
