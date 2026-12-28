# Mushaf Extraction & Verse-Mapping Principles

This document is the repeatable playbook we used to turn a scanned 15-line Indo-Pak Quran PDF into tap-to-highlight Mushaf pages inside `recitation`'s `MushafActivity`. Use it directly when onboarding a new edition such as the **King Fahad (Madani) 15-line Mushaf**.

---

## 1. Core Design Decisions

1. **Line-by-line + verse-end rosettes (not word-by-word slicing):**
   - Straight vertical slicing (`pipeline/word_candidates.py`) fails on calligraphic/Nastaliq scripts because overhanging diacritics and diagonal ligatures overlap horizontally across adjacent words.
   - Instead, we slice every page into clean horizontal **line images** and detect **verse-end markers (rosettes)** plus **Surah-start anchors (Bismillah lines)**, then map verses sequentially against `recitation`'s `quran.db`.

2. **Self-contained workspace:**
   - Everything (source PDF, scripts, intermediate outputs, ground-truth JSONs) lives inside `miqu/mobile/quran_word_to_word_musahf/`.
   - Track in git: source PDF (if under GitHub's 100 MB limit), pipeline scripts, and compact JSON outputs (`ayah_markers.json`, `surah_anchors.json`, `verse_segments.json`).
   - Gitignore heavy intermediates: `data/output/*` (except the JSONs above), `studio/pages/`, `studio/modified/`. (For reference, `05_final_marked.pdf` was ~484 MB.)

3. **Single source of truth for coordinates:**
   - `verse_segments.json` stores normalized `[0.0 .. 1.0]` horizontal fractions (`[line_1based, x_left, x_right]`) computed against the **exact same cropped line WebPs** shipped to Android assets.
   - Mixing coordinates from one crop pass with images from another causes 2–3 word highlight drift.

4. **Transparent RGBA WebPs for Android:**
   - `QuranPageAdapter` tints line WebPs using `PorterDuff.Mode.SRC_IN` with `colorOnSurface` (so light/dark mode works automatically).
   - Exported line images **must** be transparent RGBA WebPs (paper/white = `alpha 0`, ink = `alpha 255`). Opaque black-on-white images render as solid dark-gray bars.

---

## 2. Repeatable Pipeline (Station 1 -> Verse Map -> Android)

Run commands from `miqu/mobile/quran_word_to_word_musahf/`.

### Step A — Inspect the PDF & Configure
- Put the source PDF in `data/input/`.
- Record:
  - Total pages after trimming covers/blank pages (e.g., Indo-Pak = **610**, King Fahad Madani = **604**).
  - Standard body lines per page (typically **15**).
  - Special opening pages (`page_001` Al-Fatihah, `page_002` Al-Baqarah) — ornate frames, fewer lines (e.g., 7 lines each on Indo-Pak).
  - Closing page (check for Dua of Khatmul Quran or extra tail pages).
- Update `pipeline/config.py` if adding a new edition or changing page counts/paths.

### Step B — Page & Line Extraction (Station 1)
1. **Trim covers & extra end pages** (`step01_trim.py`).
2. **Crop borders, perspective-warp & micro-deskew** (`step02_crop_borders.py`).
3. **Detect horizontal line dividers** (`step03_mark_lines.py`).
4. **Invert dark/white-on-black Juz-opening banners** (`step05_invert_juz_headers.py`) so text and rosette contrast match normal lines.
5. **Export line WebPs** (`step07_export_lines.py`, or run everything fast in parallel via `python3 run_pipeline.py --station1`).
   - Add safe horizontal padding (`pad >= 6px`) so edge glyphs — especially initial `ا` on the right edge of RTL lines — are never clipped.
   - Visually inspect `page_001` and `page_002` separately; handle custom framing crops explicitly.

### Step C — Detect Verse-End Rosettes (`ayah_markers.json`)
Run `pipeline/detect_ayah_markers.py`:
- **Pass 1 (contour):** finds clean, unbroken outer rosette rings with hollow interiors.
- **Pass 2 (ring-masked template matching):** averages clean seed rosettes (e.g., from `page_004`) and masks out the center digits so 1-, 2-, and 3-digit verses and rosettes touching diacritics/ink spills are still detected.
- **Known edge cases to check:**
  - Faded or ink-spilled rosettes.
  - Rosettes inside **inverted Juz-opening banners**.
  - Rosettes on ornate opening pages (`page_001`, `page_002`).

### Step D — Detect Hard Surah Anchors (`surah_anchors.json`)
Run `pipeline/detect_surah_anchors.py`:
- Detects **Bismillah lines** (and ornate Surah-header banners directly above them) for Surahs 3–114.
- **Surah 9 (At-Tawbah) has NO Bismillah** — handle the `8 -> 9` rollover explicitly.
- Verify whether Surah 1 Bismillah counts as a printed verse (yes in Indo-Pak) and whether Surah 2 Bismillah has a rosette (no in Indo-Pak).
- Hard anchors guarantee that a single missed or extra rosette in one Surah can never cascade into subsequent Surahs.

### Step E — Build & Audit `verse_segments.json`
Run `pipeline/build_verse_segments.py`:
- Walks pages in RTL reading order, skipping Surah-header and Bismillah lines, splitting lines at each rosette `x` coordinate.
- Compares every Surah's detected verse count against `recitation/app/src/main/assets/databases/quran.db` (**6,236** verses total).
- **Do not tune global thresholds to chase the last few outliers.** Visually inspect mismatches and fix them directly:
  - Edition quirks: e.g., Indo-Pak prints **57:13+14** combined without a rosette (**6,235** printed verses instead of 6,236).
  - Genuine missed/spurious detections: fix via targeted overrides in `ayah_markers.json` / `surah_anchors.json`.

### Step F — Deploy to `recitation`
- Output JSON schema consumed by `QuranPageAdapter`:
  ```json
  {
    "1": [
      { "s": 1, "a": 1, "r": [[1, 0.0778, 1.0]] }
    ]
  }
  ```
- Copy `verse_segments.json` and the matching RGBA `page_XXX/line_YY.webp` directory into `recitation/app/src/main/assets/`.
- Remove any stale extra page folders (e.g., old `page_611`–`page_615`) so asset count matches `TOTAL_PAGES`.

---

## 3. Checklist for King Fahad (Madani) 15-Line Mushaf

A digital/vector King Fahad PDF will be dramatically cleaner than a scanned Indo-Pak print (minimal skew, no ink spills, crisp vector rosettes, standard **604 pages**).

1. Place the PDF in `data/input/` and confirm page count (expected **604**) and special opening pages (`page_001`, `page_002`).
2. Parameterize `TOTAL_PAGES` and asset paths by `mushafId` in `MushafActivity` / `QuranPageAdapter` so Indo-Pak (`indopak_15_hifz`, 610 pages) and King Fahad (`madani_15_king_fahad`, 604 pages) coexist cleanly.
3. Run Station 1 to produce **transparent RGBA WebPs** with `>= 6px` edge padding; verify `page_001` and `page_002` visually.
4. Run `detect_ayah_markers.py` (using a seed rosette from `page_004` of *this* edition) and `detect_surah_anchors.py`.
5. Run `build_verse_segments.py` and verify all 114 Surahs against `quran.db` (**6,236** verses; expect no `57:13+14` merge in Madani).
6. Smoke-test on device:
   - Light & dark mode rendering (confirm transparent RGBA tinting).
   - Edge glyph margins on `page_001` and `page_002`.
   - Tap-to-highlight alignment rosette-to-rosette on a few random pages (including a Juz-start page and Surah 9).
   - Jump-to Surah/Verse from `ReaderActivity` (confirm no flash of `lastPage` and fallback for any edition-specific combined verses).
