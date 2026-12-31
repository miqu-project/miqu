# miquvoice

Shared C++20 offline speech library wrapping `sherpa-onnx` and `onnxruntime` for local TTS and STT synthesis.

## Capabilities

- Local model loading from `~/.local/share/miqu/models/` or `/usr/share/miqu/models/`
- Streaming float32 PCM synthesis callback with thread-safe cancellation (`stop_tts()`)
- Zero cloud dependency; optional consumer integration (`miqureader` Speak Aloud, etc.)

## Build

Compiled automatically as part of the unified monorepo via `cd .. && ./install.sh`.
