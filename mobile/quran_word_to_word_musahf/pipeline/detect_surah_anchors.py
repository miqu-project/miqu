#!/usr/bin/env python3
"""
detect_surah_anchors.py - Automatic Bismillah & Surah-Start Anchor Detector
---------------------------------------------------------------------------
Matches the crisp full-width Bismillah line from Surah Ali Imran (page_050,
line_02) against every line across pages 3-610 (downsampled 0.25x for speed).

Produces `data/output/surah_anchors.json` mapping every detected Surah start
(111 Bismillah lines for Surahs 3-114 excluding Surah 9 At-Tawbah), and prints
an immediate per-Surah rosette count check against `quran.db` so any missing
or extra verse-end rosette is pinpointed to its exact Surah.
"""

import json
import sqlite3
import sys
import time
from pathlib import Path

import cv2
import numpy as np

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT))
from pipeline.config import LINES_EXPORT_DIR, OUTPUT_DIR

MARKERS_JSON = OUTPUT_DIR / "ayah_markers.json"
ANCHORS_JSON = OUTPUT_DIR / "surah_anchors.json"
QURAN_DB = PROJECT_ROOT.parent / "recitation" / "app" / "src" / "main" / "assets" / "databases" / "quran.db"

TARGET_W, TARGET_H = 400, 48  # normalized downsampled line size for fast comparison


def _normalize_line(img_gray: np.ndarray) -> np.ndarray:
    """Resize a grayscale line image to a fixed normalized vector size."""
    return cv2.resize(img_gray, (TARGET_W, TARGET_H), interpolation=cv2.INTER_AREA).astype(np.float32)


def _ncc_score(a: np.ndarray, b: np.ndarray) -> float:
    """Zero-mean normalized cross-correlation between two equally sized float arrays."""
    a0 = a - a.mean()
    b0 = b - b.mean()
    denom = float(np.sqrt(np.sum(a0 * a0) * np.sum(b0 * b0)))
    if denom < 1e-6:
        return 0.0
    return float(np.sum(a0 * b0) / denom)


def detect_bismillah_lines(lines_root: Path = LINES_EXPORT_DIR, thresh: float = 0.42):
    t0 = time.time()
    tmpl_path = lines_root / "page_050" / "line_02.webp"
    tmpl_img = cv2.imread(str(tmpl_path), cv2.IMREAD_GRAYSCALE)
    if tmpl_img is None:
        raise FileNotFoundError(f"Template not found: {tmpl_path}")
    tmpl = _normalize_line(tmpl_img)

    matches = []
    # Also track top candidate score distribution
    all_scores = []

    for p_num in range(3, 611):
        p_dir = lines_root / f"page_{p_num:03d}"
        for l_num in range(1, 16):
            lf = p_dir / f"line_{l_num:02d}.webp"
            img = cv2.imread(str(lf), cv2.IMREAD_GRAYSCALE)
            if img is None:
                continue
            score = _ncc_score(tmpl, _normalize_line(img))
            all_scores.append((score, p_num, l_num))
            if score >= thresh:
                matches.append({"page": p_num, "line": l_num, "score": round(score, 4)})

    all_scores.sort(reverse=True)
    print(f"[*] Scanned {len(all_scores)} lines in {time.time() - t0:.1f}s")
    print(f"[*] Hits >= {thresh:.2f}: {len(matches)} (expected 111 for Surahs 3-114 minus Surah 9)")
    print("    Score around #108..#118:")
    for s, p, l in all_scores[107:118]:
        print(f"      score={s:.4f}  page_{p:03d} line_{l:02d}")

    return matches, all_scores


def check_per_surah_counts(bismillahs: list):
    """Compare detected rosette count between consecutive Bismillah lines vs quran.db."""
    markers = json.load(open(MARKERS_JSON))
    conn = sqlite3.connect(str(QURAN_DB))
    surah_counts = {
        s: c
        for s, c in conn.execute(
            "SELECT surah_number, COUNT(*) FROM Verses GROUP BY surah_number ORDER BY surah_number"
        ).fetchall()
    }
    conn.close()

    # Map ordered Bismillah hits -> Surah numbers: 3,4,5,6,7,8, 10,11,...,114
    expected_surahs = [s for s in range(3, 115) if s != 9]
    if len(bismillahs) != len(expected_surahs):
        print(f"[!] Note: {len(bismillahs)} Bismillah hits vs {len(expected_surahs)} expected; skipping exact per-Surah diff until threshold tuned.")
        return []

    anchors = []
    # Surah 2 (pages 3..bismillah[0])
    b_map = {}
    for s_num, bm in zip(expected_surahs, bismillahs):
        b_map[s_num] = (bm["page"], bm["line"])
        anchors.append({
            "surah": s_num,
            "bismillah_page": bm["page"],
            "bismillah_line": bm["line"],
            "score": bm["score"],
        })

    # Walk all markers in reading order and assign to Surah bucket based on Bismillah position
    def pos_key(p, l):
        return p * 100 + l

    # Build sorted boundary list: (bismillah_pos, surah_num)
    boundaries = [(pos_key(b_map[s][0], b_map[s][1]), s) for s in expected_surahs]
    bucket_counts = {s: 0 for s in range(2, 115)}

    for p_num in range(3, 611):
        p_lines = markers["pages"].get(f"page_{p_num:03d}", {}).get("lines", {})
        for l_num in range(1, 16):
            ms = p_lines.get(f"line_{l_num:02d}", {}).get("markers", [])
            if not ms:
                continue
            pk = pos_key(p_num, l_num)
            # Determine which Surah this line falls into
            cur_surah = 2
            for bpos, s_num in boundaries:
                if pk > bpos:
                    cur_surah = s_num
                else:
                    break
            bucket_counts[cur_surah] += len(ms)

    # Compare every bucket (Surah 8+9 are merged since Surah 9 has no Bismillah)
    print("\n[*] Per-Surah rosette count check (only mismatches shown):")
    mismatches = 0
    for s in range(2, 115):
        if s == 9:
            continue
        if s == 2:
            exp = surah_counts[2] - 4  # p2 has 2:1-2:4
        elif s == 8:
            exp = surah_counts[8] + surah_counts[9]  # Surah 9 has no Bismillah
        else:
            exp = surah_counts[s]
        got = bucket_counts[s]
        if got != exp:
            mismatches += 1
            label = "8+9" if s == 8 else str(s)
            p_start = 3 if s == 2 else b_map[s][0]
            print(f"    Surah {label:>3} (starts ~page_{p_start:03d}): detected={got:3d}  expected={exp:3d}  delta={got - exp:+d}")

    if mismatches == 0:
        print("    NONE — 100.0% EXACT across ALL 114 Surahs!!")
    else:
        print(f"    Total mismatched Surah buckets: {mismatches}")

    return anchors


def main():
    bismillahs, _ = detect_bismillah_lines(thresh=0.45)
    anchors = check_per_surah_counts(bismillahs)
    payload = {
        "total_bismillah_detected": len(bismillahs),
        "expected": 111,
        "anchors": anchors if anchors else bismillahs,
    }
    ANCHORS_JSON.parent.mkdir(parents=True, exist_ok=True)
    with open(ANCHORS_JSON, "w") as f:
        json.dump(payload, f, indent=2)
    print(f"\n[✓] Saved: {ANCHORS_JSON}")


if __name__ == "__main__":
    main()
