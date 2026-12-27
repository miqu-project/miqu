#!/usr/bin/env python3
"""
word_candidates.py - Phase 2 Candidate Gap Detector & Visualizer
----------------------------------------------------------------
Lightweight, DB-free helper for the hybrid Vision-AI word-splitting workflow:
  1. `detect`: find whitespace valleys along the baseline core of each line
     image, save candidate X-coordinates to JSON, and render numbered tick
     previews / contact sheets for visual or VLM review.
  2. `render`: draw chosen word-boundary cuts onto clean line images (or a
     contact sheet) to verify the selected indices visually.
"""

import argparse
import json
import sys
from itertools import groupby
from operator import itemgetter
from pathlib import Path

import cv2
import numpy as np

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT))
from pipeline.config import LINES_EXPORT_DIR, OUTPUT_DIR

PILOT_DIR = OUTPUT_DIR / "pilot"


def find_candidate_gaps(img_bgr: np.ndarray, min_sep: int = 12):
    """
    Detect candidate vertical cut X-positions along the baseline core of a line.
    Returns (gaps, x_min, x_max) where gaps is a sorted list of dicts:
      {"id": 1, "x": int, "width": int, "full_ink": int}
    """
    h, w = img_bgr.shape[:2]
    gray = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2GRAY)
    _, bin_inv = cv2.threshold(gray, 200, 255, cv2.THRESH_BINARY_INV)

    # Ignore faint remnants hugging outer edges
    pad_y = min(6, h // 20)
    pad_x = min(20, w // 40)
    bin_inv[:pad_y, :] = 0
    bin_inv[-pad_y:, :] = 0
    bin_inv[:, :pad_x] = 0
    bin_inv[:, -pad_x:] = 0

    h_proj = np.sum(bin_inv > 0, axis=1)
    if np.sum(h_proj) == 0:
        return [], 0, w - 1

    # Tight core band around the horizontal baseline to ignore floating tashkeel
    base_y = int(np.argmax(h_proj))
    band_top = max(0, base_y - int(h * 0.22))
    band_bot = min(h, base_y + int(h * 0.16))
    core = bin_inv[band_top:band_bot, :]

    v_core = np.sum(core > 0, axis=0)
    v_full = np.sum(bin_inv > 0, axis=0)

    ink_cols = np.where(v_full > 0)[0]
    if len(ink_cols) == 0:
        return [], 0, w - 1

    x_min, x_max = int(ink_cols[0]), int(ink_cols[-1])

    valleys = []
    zero_core = np.where(v_core == 0)[0]
    for _, g_iter in groupby(enumerate(zero_core), lambda ix: ix[0] - ix[1]):
        group = list(map(itemgetter(1), g_iter))
        cx = int((group[0] + group[-1]) // 2)
        if x_min + 10 < cx < x_max - 10:
            valleys.append((cx, len(group), int(np.min(v_full[group[0]:group[-1] + 1]))))

    # Merge valleys that are too close together (keep the widest/cleanest)
    valleys.sort(key=lambda v: v[0])
    merged = []
    for v in valleys:
        if not merged or v[0] - merged[-1][0] >= min_sep:
            merged.append(v)
        else:
            prev = merged[-1]
            # Prefer wider gap, then lower full-column ink
            if (v[1], -v[2]) > (prev[1], -prev[2]):
                merged[-1] = v

    # Number RTL (1 = rightmost gap, matching Arabic reading order)
    merged.sort(key=lambda v: v[0], reverse=True)
    gaps = [
        {"id": idx + 1, "x": int(x), "width": int(gw), "full_ink": int(ink)}
        for idx, (x, gw, ink) in enumerate(merged)
    ]
    return gaps, x_min, x_max


def draw_candidate_overlay(img_bgr: np.ndarray, gaps: list, label: str = "") -> np.ndarray:
    """Draw thin colored vertical ticks and alternating RTL numbers above/below."""
    h, w = img_bgr.shape[:2]
    margin_top = 34
    margin_bot = 30
    canvas = np.full((h + margin_top + margin_bot, w, 3), 255, dtype=np.uint8)
    canvas[margin_top:margin_top + h, :] = img_bgr

    for g in gaps:
        x = g["x"]
        gid = g["id"]
        color = (220, 80, 0) if gid % 2 == 1 else (0, 140, 220)  # alternating blue / orange
        cv2.line(canvas, (x, margin_top), (x, margin_top + h), color, 1)
        # Put odd numbers on top, even numbers on bottom to avoid overlap
        text = str(gid)
        (tw, th), _ = cv2.getTextSize(text, cv2.FONT_HERSHEY_SIMPLEX, 0.55, 2)
        tx = max(0, min(w - tw, x - tw // 2))
        ty = margin_top - 8 if gid % 2 == 1 else margin_top + h + th + 6
        cv2.putText(canvas, text, (tx, ty), cv2.FONT_HERSHEY_SIMPLEX, 0.55, color, 2, cv2.LINE_AA)

    if label:
        cv2.putText(canvas, label, (8, 22), cv2.FONT_HERSHEY_SIMPLEX, 0.65, (40, 40, 40), 2, cv2.LINE_AA)
    return canvas


def draw_selected_cuts(img_bgr: np.ndarray, cuts_x: list, label: str = "") -> np.ndarray:
    """Draw crisp green vertical dividers at the selected word-boundary X positions."""
    h, w = img_bgr.shape[:2]
    canvas = img_bgr.copy()
    for x in cuts_x:
        cv2.line(canvas, (int(x), 0), (int(x), h), (0, 170, 0), 3)
    if label:
        cv2.putText(canvas, label, (8, 26), cv2.FONT_HERSHEY_SIMPLEX, 0.65, (0, 120, 0), 2, cv2.LINE_AA)
    return canvas


def _stack_sheets(overlays: list, out_dir: Path, prefix: str, per_sheet: int = 5):
    paths = []
    for s_idx in range(0, len(overlays), per_sheet):
        chunk = overlays[s_idx:s_idx + per_sheet]
        sep = np.full((6, chunk[0].shape[1], 3), (180, 180, 180), dtype=np.uint8)
        rows = []
        for i, im in enumerate(chunk):
            if i > 0:
                rows.append(sep)
            rows.append(im)
        sheet = np.vstack(rows)
        out_path = out_dir / f"{prefix}_sheet_{s_idx // per_sheet + 1:02d}.png"
        cv2.imwrite(str(out_path), sheet)
        paths.append(out_path)
    return paths


def cmd_detect(page_num: int, out_dir: Path, min_sep: int = 12, lines_root: Path = LINES_EXPORT_DIR):
    page_dir = lines_root / f"page_{page_num:03d}"
    if not page_dir.exists():
        print(f"[ERROR] Page folder not found: {page_dir}")
        return False

    line_files = sorted(page_dir.glob("line_*.*"))
    if not line_files:
        print(f"[ERROR] No line images found in {page_dir}")
        return False

    out_dir.mkdir(parents=True, exist_ok=True)
    data = {"page": page_num, "lines": {}}
    overlays = []

    for lf in line_files:
        img = cv2.imread(str(lf))
        if img is None:
            continue
        gaps, x_min, x_max = find_candidate_gaps(img, min_sep=min_sep)
        line_key = lf.stem
        data["lines"][line_key] = {
            "file": lf.name,
            "width": img.shape[1],
            "height": img.shape[0],
            "x_min": x_min,
            "x_max": x_max,
            "gaps": gaps,
        }
        overlays.append(draw_candidate_overlay(img, gaps, label=f"P{page_num:03d} {line_key}"))

    json_path = out_dir / f"page_{page_num:03d}_candidates.json"
    with open(json_path, "w") as f:
        json.dump(data, f, indent=2)

    sheets = _stack_sheets(overlays, out_dir, f"page_{page_num:03d}_cand", per_sheet=5)
    total_gaps = sum(len(v["gaps"]) for v in data["lines"].values())
    print(f"[✓] Page {page_num:03d}: {len(line_files)} lines, {total_gaps} candidate gaps")
    print(f"    JSON  : {json_path}")
    for s in sheets:
        print(f"    Sheet : {s}")
    return True


def cmd_render(page_num: int, cuts_json: Path, out_dir: Path, lines_root: Path = LINES_EXPORT_DIR):
    page_dir = lines_root / f"page_{page_num:03d}"
    with open(cuts_json) as f:
        cuts_data = json.load(f)

    cand_path = out_dir / f"page_{page_num:03d}_candidates.json"
    with open(cand_path) as f:
        cand_data = json.load(f)

    verified = {"page": page_num, "lines": {}}
    overlays = []

    for line_key, cand_info in sorted(cand_data["lines"].items()):
        lf = page_dir / cand_info["file"]
        img = cv2.imread(str(lf))
        if img is None:
            continue
        id_to_x = {g["id"]: g["x"] for g in cand_info["gaps"]}
        chosen_ids = cuts_data.get("selected_ids", {}).get(line_key, [])
        extra_x = cuts_data.get("extra_x", {}).get(line_key, [])
        cuts_x = sorted([id_to_x[i] for i in chosen_ids if i in id_to_x] + list(extra_x), reverse=True)

        # Build RTL word spans [x_start, x_end]
        x_min, x_max = cand_info["x_min"], cand_info["x_max"]
        edges = [x_max] + cuts_x + [x_min]
        spans = [[edges[i + 1], edges[i]] for i in range(len(edges) - 1)]
        verified["lines"][line_key] = {
            "selected_ids": chosen_ids,
            "cuts_x": cuts_x,
            "word_count": len(spans),
            "words_x": spans,
        }
        overlays.append(draw_selected_cuts(img, cuts_x, label=f"{line_key} ({len(spans)} words)"))

    out_json = out_dir / f"page_{page_num:03d}_words.json"
    with open(out_json, "w") as f:
        json.dump(verified, f, indent=2)

    sheets = _stack_sheets(overlays, out_dir, f"page_{page_num:03d}_verified", per_sheet=5)
    print(f"[✓] Rendered verified cuts for page {page_num:03d}:")
    print(f"    Words JSON: {out_json}")
    for s in sheets:
        print(f"    Sheet     : {s}")
    return True


def main():
    parser = argparse.ArgumentParser(description="Candidate word-gap detector and verifier for Phase 2.")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_det = sub.add_parser("detect", help="Detect candidate gaps and render numbered preview sheets.")
    p_det.add_argument("--page", type=int, required=True)
    p_det.add_argument("--min-sep", type=int, default=12)
    p_det.add_argument("--out-dir", type=Path, default=PILOT_DIR)

    p_ren = sub.add_parser("render", help="Render verified green cuts from selected gap IDs.")
    p_ren.add_argument("--page", type=int, required=True)
    p_ren.add_argument("--cuts", type=Path, required=True)
    p_ren.add_argument("--out-dir", type=Path, default=PILOT_DIR)

    args = parser.parse_args()
    if args.cmd == "detect":
        ok = cmd_detect(args.page, args.out_dir, min_sep=args.min_sep)
    else:
        ok = cmd_render(args.page, args.cuts, args.out_dir)
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
