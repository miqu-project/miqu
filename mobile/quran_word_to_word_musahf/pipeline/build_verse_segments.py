#!/usr/bin/env python3
"""
build_verse_segments.py - Convert ayah_markers.json -> verse_segments.json
---------------------------------------------------------------------------
Walks all detected verse-end rosettes in RTL reading order across pages 3-610,
splits each page's 15 lines into exact normalized RTL verse segments
`[line_1based, x_left_frac, x_right_frac]`, and maps each verse sequentially
to `(surah_number, verse_number)` from `recitation`'s `quran.db`.

Note: Because pages 1-2 (Al-Fatihah 1:1-7 + Al-Baqarah 2:1-5 = 12 verses) are
not yet marked in ayah_markers.json, mapping starts at 2:6 (global verse #13).
"""

import json
import sqlite3
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT))
from pipeline.config import OUTPUT_DIR

MARKERS_JSON = OUTPUT_DIR / "ayah_markers.json"
SEGMENTS_JSON = OUTPUT_DIR / "verse_segments.json"
QURAN_DB = PROJECT_ROOT.parent / "recitation" / "app" / "src" / "main" / "assets" / "databases" / "quran.db"

LINE_WIDTH = 1748.0


def load_verse_list(db_path: Path):
    conn = sqlite3.connect(str(db_path))
    rows = conn.execute(
        "SELECT surah_number, verse_number FROM Verses ORDER BY surah_number, verse_number"
    ).fetchall()
    conn.close()
    return rows


def build_segments(
    markers_path: Path = MARKERS_JSON,
    db_path: Path = QURAN_DB,
    out_path: Path = SEGMENTS_JSON,
    start_verse_idx: int = 11,  # 0-based index: skip 1:1-7 (7) + 2:1-4 (4) = 11
):
    data = json.load(open(markers_path))
    verses = load_verse_list(db_path)

    # Track the current open verse across line & page boundaries
    v_idx = start_verse_idx
    current_rects = {}  # page_num -> list of [line_1based, x_left, x_right]
    pages_out = {}

    def flush_verse(end_page: int):
        nonlocal v_idx, current_rects
        if v_idx < len(verses):
            s_num, a_num = verses[v_idx]
        else:
            s_num, a_num = 0, 0
        # Attach each page's slice of this verse to pages_out
        for pg, rects in current_rects.items():
            pg_key = str(pg)
            pages_out.setdefault(pg_key, []).append({
                "s": s_num,
                "a": a_num,
                "r": rects,
            })
        current_rects = {}
        v_idx += 1

    # Walk pages 3..610, lines 1..15, RTL within each line
    for p_num in range(3, 611):
        pk = f"page_{p_num:03d}"
        p_info = data["pages"].get(pk, {"lines": {}})
        p_lines = p_info.get("lines", {})

        for l_num in range(1, 16):
            lk = f"line_{l_num:02d}"
            markers = p_lines.get(lk, {}).get("markers", [])
            # Markers are already sorted RTL (descending cx)
            markers = sorted(markers, key=lambda m: m["cx"], reverse=True)

            cur_right = 1.0
            for m in markers:
                # Left edge of this verse ends right after the rosette's left side
                x_left = max(0.0, (m["x"] - 4) / LINE_WIDTH)
                x_right = round(cur_right, 4)
                x_left_r = round(x_left, 4)
                if x_right > x_left_r:
                    current_rects.setdefault(p_num, []).append([l_num, x_left_r, x_right])
                flush_verse(p_num)
                cur_right = x_left_r

            # Remainder of line belongs to the next (still-open) verse
            if cur_right > 0.02:
                current_rects.setdefault(p_num, []).append([l_num, 0.0, round(cur_right, 4)])

    # Check alignment at known anchors
    print(f"[✓] Mapped {v_idx - start_verse_idx} verses (expected {len(verses) - start_verse_idx}, delta = {v_idx - len(verses):+d})")
    for check_p in (3, 4, 5, 48, 49, 610):
        entries = pages_out.get(str(check_p), [])
        if entries:
            first, last = entries[0], entries[-1]
            print(f"    page_{check_p:03d}: {first['s']}:{first['a']} -> {last['s']}:{last['a']} ({len(entries)} segments)")

    out_path.parent.mkdir(parents=True, exist_ok=True)
    with open(out_path, "w") as f:
        json.dump(pages_out, f, separators=(",", ":"))
    print(f"[✓] Saved compact asset: {out_path} ({out_path.stat().st_size / 1e3:.1f} KB)")
    return True


if __name__ == "__main__":
    build_segments()
