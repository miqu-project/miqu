#!/usr/bin/env bash
set -euo pipefail

# Downloads permissive sherpa-onnx models for desktop Miqu apps:
#   - KittenTTS micro v0.8 (Apache-2.0, ~42 MB + ~6 MB English lexicon, zero espeak-ng/GPL)
#   - Moonshine Base en quantized (MIT, offline STT)
#
# Usage: fetch_models.sh [--tts-only | --stt-only]

FETCH_TTS=1
FETCH_STT=1
for arg in "$@"; do
    case "$arg" in
        --tts-only) FETCH_STT=0 ;;
        --stt-only) FETCH_TTS=0 ;;
        -h|--help)
            echo "Usage: $0 [--tts-only | --stt-only]"
            exit 0
            ;;
        *)
            echo "Unknown argument: $arg" >&2
            exit 1
            ;;
    esac
done

MODELS_ROOT="${XDG_DATA_HOME:-$HOME/.local/share}/miqu/models"
KITTEN_DIR="$MODELS_ROOT/kitten"
MOONSHINE_DIR="$MODELS_ROOT/moonshine"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

KITTEN_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kitten-micro-en-v0_8.tar.bz2"
KITTEN_SHA256="85faaea7511ca9d1d2f251fed0a4553bdf0d1ee046102fa60ddd8046c751f76f"

LEXICON_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/lexicon-en-us.txt"
LEXICON_SHA256="8b67ae549a465eee78f92ecb74644ad90c3c58ce65f19c68baf85878a10ef73a"

MOONSHINE_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-en-quantized-2026-02-27.tar.bz2"
MOONSHINE_SHA256="43232c1d13013d37317163baec3135bd771a186a4356f28c889bab453bb0e891"

mkdir -p "$MODELS_ROOT"

if [ "$FETCH_TTS" -eq 1 ]; then
    echo "Downloading KittenTTS micro v0.8 (Apache-2.0, ~42 MB)..."
    curl -fL "$KITTEN_URL" -o "$TMP_DIR/kitten.tar.bz2"
    echo "$KITTEN_SHA256  $TMP_DIR/kitten.tar.bz2" | sha256sum -c -

    echo "Downloading English lexicon (~6 MB, replaces GPL espeak-ng)..."
    curl -fL "$LEXICON_URL" -o "$TMP_DIR/lexicon-en-us.txt"
    echo "$LEXICON_SHA256  $TMP_DIR/lexicon-en-us.txt" | sha256sum -c -

    echo "Extracting to $KITTEN_DIR (excluding espeak-ng-data/)..."
    rm -rf "$KITTEN_DIR.tmp" && mkdir -p "$KITTEN_DIR.tmp"
    tar -xjf "$TMP_DIR/kitten.tar.bz2" --strip-components=1 --exclude='*/espeak-ng-data*' -C "$KITTEN_DIR.tmp"
    cp "$TMP_DIR/lexicon-en-us.txt" "$KITTEN_DIR.tmp/lexicon-en-us.txt"
    rm -rf "$KITTEN_DIR" "$MODELS_ROOT/kokoro"
    mv "$KITTEN_DIR.tmp" "$KITTEN_DIR"
    echo "Installed KittenTTS:"
    ls -lh "$KITTEN_DIR"
fi

if [ "$FETCH_STT" -eq 1 ]; then
    echo "Downloading Moonshine Base en quantized STT (MIT)..."
    curl -fL "$MOONSHINE_URL" -o "$TMP_DIR/moonshine.tar.bz2"
    echo "$MOONSHINE_SHA256  $TMP_DIR/moonshine.tar.bz2" | sha256sum -c -

    echo "Extracting to $MOONSHINE_DIR..."
    rm -rf "$MOONSHINE_DIR.tmp" && mkdir -p "$MOONSHINE_DIR.tmp"
    tar -xjf "$TMP_DIR/moonshine.tar.bz2" --strip-components=1 -C "$MOONSHINE_DIR.tmp"
    rm -rf "$MOONSHINE_DIR"
    mv "$MOONSHINE_DIR.tmp" "$MOONSHINE_DIR"
    echo "Installed Moonshine Base STT:"
    ls -lh "$MOONSHINE_DIR"
fi

echo "Done! Test with:"
echo "  miquvoice_smoke \"$KITTEN_DIR\" \"Hello from Miqu Reader.\" \"$MOONSHINE_DIR\""
