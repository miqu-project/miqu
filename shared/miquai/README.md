# miquai

Shared desktop C++20 AI streaming client reading `~/.config/miqusettings/ai.conf` (managed by `miqusettings`).

## Usage

Link against `miquai` in CMake:
```cmake
target_link_libraries(my_app PRIVATE miquai)
```

- `miquai::load_config()` reads `~/.config/miqusettings/ai.conf` (respecting `$XDG_CONFIG_HOME`, `/etc/miqusettings/ai.conf` fallback).
- `miquai::stream_chat(...)` / `miquai::stream_prompt(...)` stream OpenAI-compatible SSE responses via `libcurl` with cancellation support and graceful fallback for non-streaming JSON or native Ollama `/api/chat` replies.
