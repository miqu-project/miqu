#!/usr/bin/env python3
"""
build_verse_segments.py - Hard-Anchored ayah_markers.json -> verse_segments.json
--------------------------------------------------------------------------------
Walks all detected verse-end rosettes in RTL reading order across pages 3-610,
splits each page's 15 lines into exact normalized RTL verse segments
`[line_1based, x_left_frac, x_right_frac]`, and maps each verse to
`(surah_number, verse_number)` from `recitation`'s `quran.db`.

Uses `surah_anchors.json` (111/111 verified Bismillah lines for Surahs 3-114
excluding Surah 9) as HARD Surah-start anchors so no single missed rosette can
ever drift into a subsequent Surah.
"""

import json
import sqlite3
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT))
from pipeline.config import OUTPUT_DIR

MARKERS_JSON = OUTPUT_DIR / "ayah_markers.json"
ANCHORS_JSON = OUTPUT_DIR / "surah_anchors.json"
SEGMENTS_JSON = OUTPUT_DIR / "verse_segments.json"
QURAN_DB = PROJECT_ROOT.parent / "recitation" / "app" / "src" / "main" / "assets" / "databases" / "quran.db"

LINE_WIDTH = 1748.0

# Virtual splits where this IndoPak print merges two Kufi/Hafs ayahs into one
# rosette (using a waqf mark instead), mapped as (page_1based, line_1based) ->
# list of normalized x_frac split points (0..1) so verse numbering aligns 1:1
# with Kufi/Hafs quran.db.
#
# - (539, 8) @ 0.8272: Surah Al-Hadid 57:13 ends at "الْعَذَابُ ط" and 57:14
#   begins at "يُنَادُونَهُمْ". This print omits the 13 rosette and labels the
#   combined verse as 13, shifting printed rosettes 14-28 down by 1 vs Kufi.
VIRTUAL_SPLITS = {
    (539, 8): [0.8272],
}


def load_surah_verse_counts(db_path: Path):
    conn = sqlite3.connect(str(db_path))
    counts = {
        s: c
        for s, c in conn.execute(
            "SELECT surah_number, COUNT(*) FROM Verses GROUP BY surah_number ORDER BY surah_number"
        ).fetchall()
    }
    conn.close()
    return counts


def build_segments(
    markers_path: Path = MARKERS_JSON,
    anchors_path: Path = ANCHORS_JSON,
    db_path: Path = QURAN_DB,
    out_path: Path = SEGMENTS_JSON,
):
    data = json.load(open(markers_path))
    anchors_data = json.load(open(anchors_path))
    surah_counts = load_surah_verse_counts(db_path)

    # Map (bismillah_page, bismillah_line) -> surah_number starting immediately after it
    bismillah_at = {
        (a["bismillah_page"], a["bismillah_line"]): a["surah"]
        for a in anchors_data["anchors"]
    }

    # Build ordered verse cursor state anchored per Surah
    cur_surah = 2
    cur_ayah = 5  # pages 1-2 hold 1:1-1:7 and 2:1-2:4
    current_rects = {}  # page_num -> list of [line_1based, x_left, x_right]
    # Track pages 1-2 (Al-Fatihah 1:1-1:7 & Al-Baqarah 2:1-2:4) on their clean 7-line crops
    pages_out = {
        "1": [
            {"s": 1, "a": 1, "r": [[1, 0.0778, 1.0]]},
            {"s": 1, "a": 2, "r": [[2, 0.2422, 1.0]]},
            {"s": 1, "a": 3, "r": [[2, 0.0, 0.2422], [3, 0.6533, 1.0]]},
            {"s": 1, "a": 4, "r": [[3, 0.0, 0.6533]]},
            {"s": 1, "a": 5, "r": [[4, 0.0, 1.0]]},
            {"s": 1, "a": 6, "r": [[5, 0.2511, 1.0]]},
            {"s": 1, "a": 7, "r": [[5, 0.0, 0.2511], [6, 0.0, 1.0], [7, 0.0, 1.0]]},
        ],
        "2": [
            {"s": 2, "a": 1, "r": [[2, 0.8022, 1.0]]},
            {"s": 2, "a": 2, "r": [[2, 0.0, 0.8022], [3, 0.4933, 1.0]]},
            {"s": 2, "a": 3, "r": [[3, 0.0, 0.4933], [4, 0.0, 1.0], [5, 0.4711, 1.0]]},
            {"s": 2, "a": 4, "r": [[5, 0.0, 0.4711], [6, 0.0, 1.0], [7, 0.0, 1.0]]},
        ],
    }
    total_mapped = 11

    def flush_verse():
        nonlocal cur_surah, cur_ayah, current_rects, total_mapped
        # Surah 8 -> 9 rollover (Surah 9 At-Tawbah has no Bismillah)
        if cur_surah == 8 and cur_ayah > surah_counts[8]:
            cur_surah = 9
            cur_ayah = 1
        s_num = cur_surah
        a_num = min(cur_ayah, surah_counts.get(cur_surah, cur_ayah))
        for pg, rects in current_rects.items():
            pages_out.setdefault(str(pg), []).append({
                "s": s_num,
                "a": a_num,
                "r": rects,
            })
        current_rects = {}
        cur_ayah += 1
        total_mapped += 1

    for p_num in range(3, 611):
        pk = f"page_{p_num:03d}"
        p_lines = data["pages"].get(pk, {}).get("lines", {})

        for l_num in range(1, 16):
            # Hard Surah-start anchor: Bismillah line (skip adding it to any verse)
            if (p_num, l_num) in bismillah_at:
                current_rects = {}
                cur_surah = bismillah_at[(p_num, l_num)]
                cur_ayah = 1
                continue

            # Also skip the ornate Surah-header line directly above a Bismillah line
            next_p, next_l = (p_num + 1, 1) if l_num == 15 else (p_num, l_num + 1)
            if (next_p, next_l) in bismillah_at:
                continue

            lk = f"line_{l_num:02d}"
            raw_markers = list(p_lines.get(lk, {}).get("markers", []))
            for x_frac in VIRTUAL_SPLITS.get((p_num, l_num), []):
                raw_markers.append({
                    "x": round(x_frac * LINE_WIDTH + 4),
                    "cx": round(x_frac * LINE_WIDTH),
                    "method": "virtual_split",
                })
            markers = sorted(
                raw_markers,
                key=lambda m: m["cx"],
                reverse=True,
            )

            cur_right = 1.0
            for m in markers:
                x_left = max(0.0, (m["x"] - 4) / LINE_WIDTH)
                x_right = round(cur_right, 4)
                x_left_r = round(x_left, 4)
                if x_right > x_left_r:
                    current_rects.setdefault(p_num, []).append([l_num, x_left_r, x_right])
                flush_verse()
                cur_right = x_left_r

            if cur_right > 0.02:
                current_rects.setdefault(p_num, []).append([l_num, 0.0, round(cur_right, 4)])

    print(f"[✓] Hard-anchored mapping complete: {total_mapped} verses mapped across pages 1-610")
    for check_p in (1, 2, 3, 4, 5, 48, 49, 50, 262, 322, 342, 502, 586, 610):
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
