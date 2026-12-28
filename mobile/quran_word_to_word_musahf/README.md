# Quran Word-by-Word Extraction Pipeline

Self-contained workspace for converting the 15-line Indo-Pak Quran PDF scan into:
- **Station 1 (current):** Deskewed, cropped **line-by-line** WebP images (`page_XXX/line_YY.webp`) for `recitation`'s `MushafActivity`.
- **Phase 2 (next):** Word-by-word segmentation using `pipeline/mark_pdf_words.py` and `studio/app.py`.

Everything lives inside this folder — no external `/home/...` or `/tmp/...` paths.

For the full repeatable playbook (including design decisions, Android rendering invariants, edge-case checklist, and notes for onboarding the **King Fahad / Madani Mushaf**), see [PRINCIPLES.md](PRINCIPLES.md).

---

## Folder Layout

```text
quran_word_to_word_musahf/
├── run_pipeline.py              # CLI runner for Steps 1–7
├── pipeline/
│   ├── config.py                # Single source of truth for all paths & defaults
│   ├── step01_trim.py           # Trim cover & end pages (616 -> 610)
│   ├── step02_crop_borders.py   # Border crop, perspective warp & micro-deskew
│   ├── step03_mark_lines.py     # Detect 15 horizontal lines & draw red dividers
│   ├── step04_normalize_headers.py  # Optional (needs data/assets/quran_lines.db)
│   ├── step05_invert_juz_headers.py # Invert 29 white-on-black Juz headers
│   ├── step06_extract_pages.py  # Export page PNGs to studio/pages/
│   ├── step07_export_lines.py   # Slice red-bounded lines from marked PDF to WebP/PNG
│   ├── fast_station1.py         # Fast single-pass parallel runner for Station 1
│   └── mark_pdf_words.py        # Phase 2: word-by-word DP divider marker
├── studio/
│   └── app.py                   # Interactive review studio (requires Flask)
└── data/
    ├── input/                   # Source PDF (tracked in git): QuranMajeed-15Lines-PakistaniPrint.pdf
    ├── assets/                  # Optional (tracked in git): quran_lines.db, p001/p002 custom PNGs
    └── output/                  # Heavy PDFs/images gitignored; ayah_markers.json tracked
```

`data/output/*` (except `ayah_markers.json`), `studio/pages/`, and `studio/modified/` are gitignored in `miqu/.gitignore` (`05_final_marked.pdf` is ~484 MB, over GitHub's 100 MB limit).

---

## Usage (Station 1: Line-by-Line)

Run from inside `miqu/mobile/quran_word_to_word_musahf/`:

```bash
# 1. Check status of inputs & outputs
python3 run_pipeline.py --status

# 2. Run Station 1 end-to-end (fast single-pass parallel: trim -> crop/deskew -> lines -> Juz invert -> WebP + 05_final_marked.pdf)
python3 run_pipeline.py --station1

# 3. Quick test / preview on a few pages (or run individual steps)
python3 pipeline/fast_station1.py --pages 1-8 --skip-pdf
python3 run_pipeline.py --step 1
python3 pipeline/step02_crop_borders.py --pages 1-5 --debug   # quick skew/crop check
python3 pipeline/step07_export_lines.py --deploy               # copy to recitation app assets
```

## Phase 2 (Word-by-Word, later)

1. Place `quran_lines.db` in `data/assets/`.
2. Run `python3 pipeline/mark_pdf_words.py` (reads/writes inside `data/`).
3. Review cuts with `python3 studio/app.py` (install `flask` first if needed).
