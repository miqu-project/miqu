#!/usr/bin/env bash
set -euo pipefail

# Pinned to match the libonnxruntime.so version bundled inside sherpa-onnx v2.0.4.
readonly ORT_VERSION="1.28.2"
readonly ORT_TAG="v${ORT_VERSION}"
readonly RAW_BASE="https://raw.githubusercontent.com/microsoft/onnxruntime/${ORT_TAG}/include/onnxruntime/core/session"
readonly ASSET="onnxruntime-linux-x64-${ORT_VERSION}.tgz"
readonly URL="https://github.com/microsoft/onnxruntime/releases/download/${ORT_TAG}/${ASSET}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
INCLUDE_DIR="${SCRIPT_DIR}/third_party/include"
LIB_DIR="${SCRIPT_DIR}/third_party/linux-x64/lib"
STAMP_FILE="${SCRIPT_DIR}/third_party/.ort_version"

HEADERS_ONLY=1
if [[ "${1:-}" == "--with-lib" ]]; then
    HEADERS_ONLY=0
elif [[ "${1:-}" == "--headers-only" || -z "${1:-}" ]]; then
    HEADERS_ONLY=1
else
    echo "Usage: $0 [--headers-only | --with-lib]" >&2
    exit 1
fi

if [[ -f "${STAMP_FILE}" && "$(cat "${STAMP_FILE}")" == "${ORT_VERSION}" && -f "${INCLUDE_DIR}/onnxruntime_c_api.h" ]]; then
    if [[ "${HEADERS_ONLY}" -eq 1 || -f "${LIB_DIR}/libonnxruntime.so" ]]; then
        echo "[fetch_onnxruntime] ONNX Runtime ${ORT_VERSION} already present."
        exit 0
    fi
fi

if [[ "${HEADERS_ONLY}" -eq 1 ]]; then
    rm -rf "${INCLUDE_DIR}"
    mkdir -p "${INCLUDE_DIR}"
    echo "[fetch_onnxruntime] Downloading headers (${ORT_TAG}) from GitHub raw..."
    for h in \
        onnxruntime_c_api.h \
        onnxruntime_cxx_api.h \
        onnxruntime_cxx_inline.h \
        onnxruntime_ep_c_api.h \
        onnxruntime_error_code.h \
        onnxruntime_float16.h \
        onnxruntime_run_options_config_keys.h \
        onnxruntime_session_options_config_keys.h; do
        curl -fsSL -o "${INCLUDE_DIR}/${h}" "${RAW_BASE}/${h}" || rm -f "${INCLUDE_DIR}/${h}"
    done
    test -f "${INCLUDE_DIR}/onnxruntime_c_api.h"
    printf '%s\n' "${ORT_VERSION}" > "${STAMP_FILE}"
    echo "[fetch_onnxruntime] Installed headers (${ORT_VERSION}) -> ${INCLUDE_DIR}"
    exit 0
fi

tmp_arc="$(mktemp --suffix=".tgz")"
tmp_extract="$(mktemp -d)"
trap 'rm -f "${tmp_arc}"; rm -rf "${tmp_extract}"' EXIT

echo "[fetch_onnxruntime] Downloading ${URL}..."
curl -fsSL -o "${tmp_arc}" "${URL}"
tar -xzf "${tmp_arc}" -C "${tmp_extract}" --strip-components=1

rm -rf "${INCLUDE_DIR}" "${LIB_DIR}"
mkdir -p "${INCLUDE_DIR}" "${LIB_DIR}"
cp -a "${tmp_extract}/include/." "${INCLUDE_DIR}/"
cp -a "${tmp_extract}/lib/libonnxruntime.so"* "${LIB_DIR}/"
printf '%s\n' "${ORT_VERSION}" > "${STAMP_FILE}"
echo "[fetch_onnxruntime] Installed headers + libonnxruntime.so (${ORT_VERSION})"
