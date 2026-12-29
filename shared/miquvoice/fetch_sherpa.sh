#!/usr/bin/env bash
set -euo pipefail

# Pinned sherpa-onnx v2.0.4 (Apache-2.0, v2.x series with espeak-ng removed from core).
readonly SHERPA_TAG="v2.0.4"
readonly BASE_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/${SHERPA_TAG}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEST_ROOT="${SCRIPT_DIR}/third_party/sherpa-onnx"

declare -A TARGET_ASSET=(
    ["linux-x64"]="sherpa-onnx-${SHERPA_TAG}-linux-x64-shared-lib.tar.bz2"
    ["android"]="sherpa-onnx-${SHERPA_TAG}-android-static-link-onnxruntime.tar.bz2"
)

declare -A TARGET_SHA256=(
    ["linux-x64"]="aa6c181dc00285bb56ad0c9d7dcce77e536d44e265f96cb87da29cc8761ab242"
    ["android"]="f2959b88ede92654116c19da10b0acc25022bbe399c289c257e080be3b15d77b"
)

if [[ $# -gt 0 ]]; then
    TARGETS=("$@")
else
    TARGETS=("linux-x64" "android")
fi

mkdir -p "${DEST_ROOT}"

for target in "${TARGETS[@]}"; do
    asset="${TARGET_ASSET[${target}]:-}"
    expected_sha="${TARGET_SHA256[${target}]:-}"
    if [[ -z "${asset}" || -z "${expected_sha}" ]]; then
        echo "[fetch_sherpa] Unknown target: ${target}" >&2
        exit 1
    fi

    out_dir="${DEST_ROOT}/${target}"
    stamp_file="${out_dir}/.sherpa_tag"
    if [[ -f "${stamp_file}" && "$(cat "${stamp_file}")" == "${SHERPA_TAG}" ]]; then
        echo "[fetch_sherpa] ${target} (${SHERPA_TAG}) already present."
        continue
    fi

    tmp_arc="$(mktemp --suffix=".tar.bz2")"
    trap 'rm -f "${tmp_arc}"' EXIT

    url="${BASE_URL}/${asset}"
    echo "[fetch_sherpa] Downloading ${url}..."
    curl -fsSL -o "${tmp_arc}" "${url}"

    actual_sha="$(sha256sum "${tmp_arc}" | awk '{print $1}')"
    if [[ "${actual_sha}" != "${expected_sha}" ]]; then
        echo "[fetch_sherpa] SHA-256 mismatch for ${target}: expected ${expected_sha}, got ${actual_sha}" >&2
        rm -f "${tmp_arc}"
        exit 1
    fi

    rm -rf "${out_dir}"
    mkdir -p "${out_dir}"
    tar -xjf "${tmp_arc}" -C "${out_dir}" --strip-components=1
    printf '%s\n' "${SHERPA_TAG}" > "${stamp_file}"
    rm -f "${tmp_arc}"
    trap - EXIT
    echo "[fetch_sherpa] Installed ${target} -> ${out_dir}"
done
