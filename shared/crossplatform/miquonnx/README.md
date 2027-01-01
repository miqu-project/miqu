# miquonnx

Shared desktop ONNX Runtime target (`libonnxruntime.so`) for Miqu apps such as `miquvoice` and future local-AI apps (e.g., `recitation`).

## Design

- Exposes the global CMake imported target `miquonnx` (pinned to **ONNX Runtime `1.28.2`**, matching `sherpa-onnx` `v2.0.4`).
- Installs `libonnxruntime.so` once into `${CMAKE_INSTALL_LIBDIR}`.
- Resolves `third_party/linux-x64/lib/libonnxruntime.so` first, or reuses the pinned `libonnxruntime.so` shipped with `miqu/shared/crossplatform/miquvoice/third_party/sherpa-onnx/linux-x64/lib/` so `sherpa-onnx` and direct ONNX Runtime consumers never hit ABI mismatches or duplicate binaries.
- Fetch C/C++ headers (`onnxruntime_c_api.h`, `onnxruntime_cxx_api.h`) with:
  ```bash
  ./fetch_onnxruntime.sh              # headers only (default, reuses miquvoice's .so)
  ./fetch_onnxruntime.sh --with-lib   # headers + standalone libonnxruntime.so
  ```
- Shared models live under `~/.local/share/miqu/models/` (user) and `/usr/share/miqu/models/` (system fallback).
