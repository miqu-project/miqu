#!/usr/bin/env bash
set -euo pipefail

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
DHU_DIR="$SDK_DIR/extras/google/auto"
DHU_BIN="$DHU_DIR/desktop-head-unit"
NDK_LLDB_LIB="$HOME/.local/programs/android-studio/plugins/android-ndk/resources/lldb/lib64"

if [[ ! -x "$DHU_BIN" ]]; then
  echo "Error: desktop-head-unit not found at $DHU_BIN" >&2
  echo "Install 'Android Auto Desktop Head Unit Emulator' in Android Studio SDK Tools." >&2
  exit 1
fi

SERIAL="${1:-${ADB_SERIAL:-}}"
if [[ -n "$SERIAL" && "$SERIAL" != -* ]]; then
  shift
else
  SERIAL="$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
fi

if [[ -z "$SERIAL" ]]; then
  echo "Error: no connected adb device found." >&2
  exit 1
fi

echo "Using device: $SERIAL"
echo "Make sure Android Auto -> Developer settings -> 'Start head unit server' is enabled on the phone."

adb -s "$SERIAL" forward tcp:5277 tcp:5277

export LD_LIBRARY_PATH="$SDK_DIR/emulator/lib64:$NDK_LLDB_LIB:$DHU_DIR${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
exec "$DHU_BIN" "$@"
