# miqureader

Native Wayland PDF reader built on `miqutoolkit` and shared library [`miqupdf`](../../shared/crossplatform/miqupdf/), with optional offline Speak Aloud via [`miquvoice`](../../shared/crossplatform/miquvoice/) and PulseAudio/PipeWire.

## Features

- Continuous scroll and single-page modes (`Ctrl+M`), zoom (`Ctrl++`/`-`/`0`), and night mode (`Ctrl+D`)
- Asynchronous full-document search (`Ctrl+F`, `F3`/`Shift+F3`) and collapsible TOC bookmarks (`Ctrl+B`)
- Safe external link opening (`http`/`https`/`mailto` scheme allowlist)
- Offline Speak Aloud (`Ctrl+R`) with RAII `pa_simple` handle and atomic cancellation

## Usage

```bash
miqureader document.pdf
miqureader --help
```
