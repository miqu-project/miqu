#!/usr/bin/env bash
set -euo pipefail

# Pinned PDFium prebuilt release from bblanchon/pdfium-binaries (BSD-3-Clause).
readonly PDFIUM_TAG="chromium/8244"
readonly BASE_URL="https://github.com/bblanchon/pdfium-binaries/releases/download/${PDFIUM_TAG}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEST_ROOT="${SCRIPT_DIR}/third_party/pdfium"

declare -A TARGET_SHA256=(
    ["linux-x64"]="ad5d71bf468039425f6022ddcb1e4e30059dba4f5b72c65a22cd1f9b4d9aff44"
    ["android-arm64"]="96d482a85ab289643cc9ca611ac29087f0148857928ac3642d22d00bd70d0446"
    ["android-arm"]="a0ba14cf7fdd7281006c5fcd1f527e209b9dea22a8b0779f802798c8cb3a4172"
    ["android-x64"]="5f7b94c4f74868dcf87242053fc7b40afc4c8bf7f3d1426ee27700902ac3360d"
)

if [[ $# -gt 0 ]]; then
    TARGETS=("$@")
else
    TARGETS=("linux-x64" "android-arm64" "android-arm" "android-x64")
fi

mkdir -p "${DEST_ROOT}"

for target in "${TARGETS[@]}"; do
    expected_sha="${TARGET_SHA256[${target}]:-}"
    if [[ -z "${expected_sha}" ]]; then
        echo "[fetch_pdfium] Unknown target: ${target}" >&2
        exit 1
    fi

    out_dir="${DEST_ROOT}/${target}"
    stamp_file="${out_dir}/.pdfium_tag"
    if [[ -f "${stamp_file}" && "$(cat "${stamp_file}")" == "${PDFIUM_TAG}" && -f "${out_dir}/lib/libpdfium.so" ]]; then
        echo "[fetch_pdfium] ${target} (${PDFIUM_TAG}) already present."
        continue
    fi

    tmp_tgz="$(mktemp --suffix=".tgz")"
    trap 'rm -f "${tmp_tgz}"' EXIT

    url="${BASE_URL}/pdfium-${target}.tgz"
    echo "[fetch_pdfium] Downloading ${url}..."
    curl -fsSL -o "${tmp_tgz}" "${url}"

    actual_sha="$(sha256sum "${tmp_tgz}" | awk '{print $1}')"
    if [[ "${actual_sha}" != "${expected_sha}" ]]; then
        echo "[fetch_pdfium] SHA-256 mismatch for ${target}: expected ${expected_sha}, got ${actual_sha}" >&2
        rm -f "${tmp_tgz}"
        exit 1
    fi

    rm -rf "${out_dir}"
    mkdir -p "${out_dir}"
    tar -xzf "${tmp_tgz}" -C "${out_dir}"
    printf '%s\n' "${PDFIUM_TAG}" > "${stamp_file}"
    rm -f "${tmp_tgz}"
    trap - EXIT
    echo "[fetch_pdfium] Installed ${target} -> ${out_dir}"
done
