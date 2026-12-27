#!/usr/bin/env python3
"""
detect_ayah_markers.py - Verse-End Rosette Detector (Contour + Ring Template)
-----------------------------------------------------------------------------
Detects circular ayah-end markers (e.g. ﴿١٦﴾, ﴿١٧﴾, ...) on clean line images
produced by Station 1 (`data/output/lines/page_XXX/line_YY.webp`).

Two-pass detection:
  1. High-precision contour analysis (outer ring + hollow interior check).
  2. Ring-masked normalized template matching (`cv2.TM_CCORR_NORMED` /
     `TM_CCOEFF_NORMED`) built automatically from clean rosettes on page 4,
     ignoring interior digits so 1-, 2-, and 3-digit verses and rosettes
     touching diacritics/ink spills are still caught cleanly.
"""

import argparse
import json
import sys
import time
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import cv2
import numpy as np

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT))
from pipeline.config import LINES_EXPORT_DIR, OUTPUT_DIR, DEFAULT_WORKERS

PILOT_DIR = OUTPUT_DIR / "pilot"
ALL_MARKERS_JSON = OUTPUT_DIR / "ayah_markers.json"

# Shared per-worker template state
_WORKER_TMPL = None
_WORKER_MASK = None
_WORKER_TMPL_THRESH = 0.52


def detect_rosettes_contour(img_bgr: np.ndarray):
    """High-precision contour detector for clean unbroken rosette rings."""
    h, _ = img_bgr.shape[:2]
    gray = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2GRAY)
    _, bin_inv = cv2.threshold(gray, 190, 255, cv2.THRESH_BINARY_INV)

    kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3))
    closed = cv2.morphologyEx(bin_inv, cv2.MORPH_CLOSE, kernel, iterations=1)
    contours, _ = cv2.findContours(closed, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)

    min_dim = int(h * 0.28)
    max_dim = int(h * 0.72)

    candidates = []
    for cnt in contours:
        x, y, bw, bh = cv2.boundingRect(cnt)
        if not (min_dim <= bw <= max_dim and min_dim <= bh <= max_dim):
            continue
        aspect = bw / max(1.0, float(bh))
        if not (0.72 <= aspect <= 1.38):
            continue

        area = cv2.contourArea(cnt)
        extent = area / max(1.0, float(bw * bh))
        if extent < 0.45:
            continue

        roi = bin_inv[y:y + bh, x:x + bw]
        pad_x = max(2, int(bw * 0.20))
        pad_y = max(2, int(bh * 0.20))
        inner = roi[pad_y:bh - pad_y, pad_x:bw - pad_x]
        if inner.size == 0:
            continue
        inner_fill = float(np.mean(inner > 0))
        if not (0.08 <= inner_fill <= 0.62):
            continue

        perimeter = cv2.arcLength(cnt, True)
        circularity = (4.0 * np.pi * area) / max(1.0, perimeter * perimeter)
        if circularity < 0.35:
            continue

        score = round(float(circularity * 0.6 + extent * 0.4), 3)
        candidates.append({
            "x": int(x),
            "y": int(y),
            "w": int(bw),
            "h": int(bh),
            "cx": int(x + bw // 2),
            "cy": int(y + bh // 2),
            "score": score,
            "method": "contour",
        })

    return candidates


def build_ring_template(lines_root: Path = LINES_EXPORT_DIR, seed_page: int = 4, size: int = 76):
    """Build an average rosette grayscale template and ring mask from clean detections."""
    page_dir = lines_root / f"page_{seed_page:03d}"
    crops = []
    for lf in sorted(page_dir.glob("line_*.*")):
        img = cv2.imread(str(lf))
        if img is None:
            continue
        gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
        for m in detect_rosettes_contour(img):
            x, y, bw, bh = m["x"], m["y"], m["w"], m["h"]
            crop = gray[y:y + bh, x:x + bw]
            if crop.size > 0:
                crops.append(cv2.resize(crop, (size, size), interpolation=cv2.INTER_AREA))

    if not crops:
        raise RuntimeError(f"Could not find seed rosettes on page_{seed_page:03d}")

    avg = np.mean(np.stack(crops, axis=0), axis=0).astype(np.uint8)

    # Ring mask: keep the outer scalloped star ring, ignore center digits & extreme corners
    yy, xx = np.ogrid[:size, :size]
    c = (size - 1) / 2.0
    r = np.sqrt((xx - c) ** 2 + (yy - c) ** 2)
    mask = ((r >= size * 0.24) & (r <= size * 0.50)).astype(np.uint8) * 255
    return avg, mask


def _nms_merge(contour_hits: list, tmpl_hits: list, min_dist: int = 38):
    """Merge contour hits (priority) with non-overlapping template hits."""
    merged = list(contour_hits)
    # Sort template hits strongest-first
    for th in sorted(tmpl_hits, key=lambda d: d["score"], reverse=True):
        if any(abs(th["cx"] - mh["cx"]) < min_dist and abs(th["cy"] - mh["cy"]) < min_dist for mh in merged):
            continue
        merged.append(th)
    merged.sort(key=lambda c: c["cx"], reverse=True)
    return merged


def detect_rosettes_in_line(img_bgr: np.ndarray, tmpl=None, mask=None, tmpl_thresh: float = 0.56):
    """Detect rosettes using contour pass + optional ring-masked template fallback."""
    contour_hits = detect_rosettes_contour(img_bgr)
    if tmpl is None or mask is None:
        contour_hits.sort(key=lambda c: c["cx"], reverse=True)
        return contour_hits

    th, tw = tmpl.shape[:2]
    gray = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2GRAY)
    h, w = gray.shape[:2]
    if h < th or w < tw:
        contour_hits.sort(key=lambda c: c["cx"], reverse=True)
        return contour_hits

    res = cv2.matchTemplate(gray, tmpl, cv2.TM_CCOEFF_NORMED, mask=mask)
    ys, xs = np.where(res >= tmpl_thresh)
    tmpl_hits = []
    for y, x in zip(ys, xs):
        score = float(res[y, x])
        if not np.isfinite(score):
            continue
        # Basic sanity: ROI shouldn't be pure white or solid black blob
        roi = gray[y:y + th, x:x + tw]
        dark_frac = float(np.mean(roi < 190))
        if not (0.22 <= dark_frac <= 0.72):
            continue
        tmpl_hits.append({
            "x": int(x),
            "y": int(y),
            "w": int(tw),
            "h": int(th),
            "cx": int(x + tw // 2),
            "cy": int(y + th // 2),
            "score": round(score, 3),
            "method": "template",
        })

    return _nms_merge(contour_hits, tmpl_hits, min_dist=int(tw * 0.55))


def draw_markers_overlay(img_bgr: np.ndarray, markers: list, label: str = "") -> np.ndarray:
    canvas = img_bgr.copy()
    for idx, m in enumerate(markers, 1):
        x, y, bw, bh = m["x"], m["y"], m["w"], m["h"]
        color = (0, 0, 220) if m.get("method") == "contour" else (200, 100, 0)
        cv2.rectangle(canvas, (x - 3, y - 3), (x + bw + 3, y + bh + 3), color, 3)
        cv2.circle(canvas, (m["cx"], m["cy"]), 4, (0, 200, 0), -1)
        tag = f"A{idx}" if m.get("method") == "contour" else f"T{idx}"
        cv2.putText(
            canvas,
            tag,
            (max(0, x - 2), max(18, y - 6)),
            cv2.FONT_HERSHEY_SIMPLEX,
            0.55,
            color,
            2,
            cv2.LINE_AA,
        )
    if label:
        cv2.putText(canvas, label, (8, 26), cv2.FONT_HERSHEY_SIMPLEX, 0.65, (0, 120, 0), 2, cv2.LINE_AA)
    return canvas


def run_page(page_num: int, out_dir: Path = PILOT_DIR, lines_root: Path = LINES_EXPORT_DIR, tmpl_thresh: float = 0.56):
    page_dir = lines_root / f"page_{page_num:03d}"
    if not page_dir.exists():
        print(f"[ERROR] Page folder not found: {page_dir}")
        return False

    tmpl, mask = build_ring_template(lines_root)
    line_files = sorted(page_dir.glob("line_*.*"))
    out_dir.mkdir(parents=True, exist_ok=True)

    result = {"page": page_num, "total_markers": 0, "lines": {}}
    rows = []

    for lf in line_files:
        img = cv2.imread(str(lf))
        if img is None:
            continue
        markers = detect_rosettes_in_line(img, tmpl=tmpl, mask=mask, tmpl_thresh=tmpl_thresh)
        result["total_markers"] += len(markers)
        result["lines"][lf.stem] = {"file": lf.name, "markers": markers}
        label = f"{lf.stem} ({len(markers)} ayah end)" if markers else lf.stem
        rows.append(draw_markers_overlay(img, markers, label=label))

    json_path = out_dir / f"page_{page_num:03d}_ayah_markers.json"
    with open(json_path, "w") as f:
        json.dump(result, f, indent=2)

    sep = np.full((4, rows[0].shape[1], 3), (180, 180, 180), dtype=np.uint8)
    stacked = []
    for i, r in enumerate(rows):
        if i > 0:
            stacked.append(sep)
        stacked.append(r)
    sheet = np.vstack(stacked)
    sheet_path = out_dir / f"page_{page_num:03d}_ayah_markers.png"
    cv2.imwrite(str(sheet_path), sheet)

    print(f"[✓] Page {page_num:03d}: {result['total_markers']} markers (red=contour, blue=template)")
    for k, v in sorted(result["lines"].items()):
        if v["markers"]:
            info = [(m["cx"], m["method"][0], m["score"]) for m in v["markers"]]
            print(f"    {k}: {info}")
    print(f"    Sheet: {sheet_path}")
    return True


def _init_worker(tmpl, mask, tmpl_thresh: float):
    global _WORKER_TMPL, _WORKER_MASK, _WORKER_TMPL_THRESH
    _WORKER_TMPL = tmpl
    _WORKER_MASK = mask
    _WORKER_TMPL_THRESH = tmpl_thresh


def _scan_page_worker(page_dir_str: str):
    page_dir = Path(page_dir_str)
    page_num = int(page_dir.name.split("_")[1])
    line_files = sorted(page_dir.glob("line_*.*"))
    lines = {}
    count = 0
    tmpl_added = 0
    for lf in line_files:
        img = cv2.imread(str(lf))
        if img is None:
            continue
        markers = detect_rosettes_in_line(img, _WORKER_TMPL, _WORKER_MASK, _WORKER_TMPL_THRESH)
        if markers:
            lines[lf.stem] = {"file": lf.name, "markers": markers}
            count += len(markers)
            tmpl_added += sum(1 for m in markers if m["method"] == "template")
    return page_num, count, tmpl_added, lines


def run_all(
    out_json: Path = ALL_MARKERS_JSON,
    lines_root: Path = LINES_EXPORT_DIR,
    workers: int = DEFAULT_WORKERS,
    tmpl_thresh: float = 0.56,
):
    page_dirs = sorted([d for d in lines_root.glob("page_*") if d.is_dir()])
    if not page_dirs:
        print(f"[ERROR] No page_* folders found in {lines_root}")
        return False

    tmpl, mask = build_ring_template(lines_root)
    print(f"[*] Built ring-masked template ({tmpl.shape[1]}x{tmpl.shape[0]}) from page_004")
    print(f"[*] Scanning {len(page_dirs)} pages (contour + template thresh={tmpl_thresh}) with {workers} workers...")
    t0 = time.time()
    pages = {}
    zero_pages = []
    high_pages = []
    total_tmpl_added = 0

    with ProcessPoolExecutor(
        max_workers=workers,
        initializer=_init_worker,
        initargs=(tmpl, mask, tmpl_thresh),
    ) as ex:
        for idx, (p_num, count, t_add, lines) in enumerate(
            ex.map(_scan_page_worker, [str(d) for d in page_dirs]), 1
        ):
            pages[f"page_{p_num:03d}"] = {"page": p_num, "count": count, "lines": lines}
            total_tmpl_added += t_add
            if count == 0:
                zero_pages.append(p_num)
            elif count > 35:
                high_pages.append((p_num, count))
            if idx % 100 == 0 or idx == len(page_dirs):
                print(f"    Progress: {idx}/{len(page_dirs)} pages ({time.time() - t0:.1f}s)")

    total = 0
    for p_key in sorted(pages.keys()):
        for l_key in sorted(pages[p_key]["lines"].keys()):
            for m in pages[p_key]["lines"][l_key]["markers"]:
                total += 1
                m["global_idx"] = total

    payload = {
        "total_pages": len(page_dirs),
        "total_markers": total,
        "recovered_by_template": total_tmpl_added,
        "expected_quran_verses": 6236,
        "delta_from_6236": total - 6236,
        "template_thresh": tmpl_thresh,
        "pages": pages,
    }
    out_json.parent.mkdir(parents=True, exist_ok=True)
    with open(out_json, "w") as f:
        json.dump(payload, f, indent=2)

    elapsed = time.time() - t0
    print(f"\n[✓] Done in {elapsed:.1f}s!")
    print(f"    Total detected markers : {total} (expected ~6236, delta = {total - 6236:+d})")
    print(f"    Recovered by template  : {total_tmpl_added} (ink-spill / broken-ring / touching rosettes)")
    print(f"    Pages with 0 markers   : {len(zero_pages)} {zero_pages[:20]}")
    if high_pages:
        print(f"    Pages with >35 markers : {high_pages[:20]}")
    print(f"    Saved index            : {out_json} ({out_json.stat().st_size / 1e3:.1f} KB)")
    return True


def main():
    parser = argparse.ArgumentParser(description="Detect circular verse-end rosettes on Station 1 line images.")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--page", type=int, help="Run on a single page and save visual overlay sheet.")
    group.add_argument("--all", action="store_true", help="Scan all exported pages and save ayah_markers.json.")
    parser.add_argument("--out-dir", type=Path, default=PILOT_DIR)
    parser.add_argument("--out-json", type=Path, default=ALL_MARKERS_JSON)
    parser.add_argument("--workers", type=int, default=DEFAULT_WORKERS)
    parser.add_argument("--thresh", type=float, default=0.52, help="Ring template correlation threshold")
    args = parser.parse_args()
    if args.all:
        ok = run_all(out_json=args.out_json, workers=args.workers, tmpl_thresh=args.thresh)
    else:
        ok = run_page(args.page, out_dir=args.out_dir, tmpl_thresh=args.thresh)
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
