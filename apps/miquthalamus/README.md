# miquthalamus

Native C++20 AI assistant and deterministic command router for the Miqu Desktop Ecosystem, built on `miqutoolkit` and `libcurl`.

## Design

Mirroring Android [`thalamus`](../../mobile/thalamus/README.md), `miquthalamus` routes exact commands and canonical prefixes locally before falling through to any OpenAI-compatible streaming chat endpoint (local [Ollama](https://ollama.com) by default — works offline with zero cloud keys required).

All optional ecosystem integrations (`miqushot`, `tesseract`, `mpc`, `playerctl`) are detected at runtime and degrade gracefully when absent.

## Deterministic Commands

| Command | Behavior |
|---|---|
| `clear chat` / `clear` | Clears conversation history and view |
| `define <word>` | Fetches English definitions, phonetics, and examples |
| `synonyms <word>` | Fetches synonyms for `<word>` |
| `translate <text> [to <lang>]` | Translates text (19 named languages supported) |
| `search <query>` | Opens `search_url` in the default browser via `xdg-open` |
| `open <app>` / `<Exact App Name>` | Launches installed desktop applications via `.desktop` entries |
| `play <query>` | Queues via MPD (`mpc`), resumes MPRIS (`playerctl`), or opens search |
| `calc <expr>` / inline math | Evaluates arithmetic expressions locally |
| `ocr` | Captures screen region (`miqushot` or `grim`+`slurp`) and runs `tesseract` |
| `sunrise` / `sunset` | Offline NOAA sunrise/sunset calculation from `[location]` |
| `voice on` / `voice off` | Persists voice mode preference |
| `cmd <script> [args]` | Runs an executable inside `~/.config/miquthalamus/scripts/` without shell interpolation |

Everything else streams directly to `[ai] endpoint` via Server-Sent Events (SSE).

## CLI

```bash
miquthalamus --init-config     # Initialize ~/.config/miquthalamus/miquthalamus.conf
miquthalamus --toggle          # Focus running instance or launch
miquthalamus --query "define lucidity"
miquthalamus --ocr             # Trigger region OCR capture
miquthalamus --settings        # Open with provider settings expanded
miquthalamus --help
```

## Shortcuts

- `Enter` — Submit query / command
- `Ctrl+L` — Clear chat
- `Ctrl+,` — Toggle AI & location settings panel
- `Esc` — Cancel active stream, close settings, or exit
- `Ctrl+Q` — Quit
