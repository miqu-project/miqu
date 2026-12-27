#!/usr/bin/env python3
"""
Step 7: Export Line-by-Line Images (Station 1)
----------------------------------------------
Slices each page from the marked PDF between its red horizontal divider lines
into clean, divider-free `page_XXX/line_YY.webp` (or `.png`) images under
`data/output/lines/`.

Pass `--deploy` to copy the exported tree into the `recitation` app's
`app/src/main/assets/quran_lines/` directory.
"""

import sys
import time
import shutil
import argparse
from itertools import groupby
from operator import itemgetter
from multiprocessing import Pool
from pathlib import Path

import cv2
import numpy as np
import pikepdf

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT))
from pipeline.config import (
    FINAL_MARKED_PDF,
    LINES_MARKED_PDF,
    LINES_EXPORT_DIR,
    RECITATION_LINES_DIR,
    DEFAULT_WORKERS,
)

_worker_pdf = None
_worker_out_dir = None
_worker_fmt = "webp"
_worker_quality = 90


def _init_worker(pdf_path: str, out_dir: str, fmt: str, quality: int):
    global _worker_pdf, _worker_out_dir, _worker_fmt, _worker_quality
    _worker_pdf = pikepdf.open(pdf_path)
    _worker_out_dir = Path(out_dir)
    _worker_fmt = fmt
    _worker_quality = quality


def _detect_red_dividers(img_bgr: np.ndarray):
    """Return list of (top_y, bottom_y) bands for horizontal red divider lines."""
    _, w, _ = img_bgr.shape
    b, g, r = img_bgr[:, :, 0], img_bgr[:, :, 1], img_bgr[:, :, 2]
    red_rows = np.where(np.sum((r > 180) & (b < 70) & (g < 70), axis=1) > w * 0.4)[0]
    bands = []
    for _, g_iter in groupby(enumerate(red_rows), lambda ix: ix[0] - ix[1]):
        group = list(map(itemgetter(1), g_iter))
        bands.append((int(min(group)), int(max(group))))
    return bands


def _export_single_page(p_num: int):
    page = _worker_pdf.pages[p_num - 1]
    images = page.get_images()
    if not images:
        return p_num, 0

    img_name = list(images.keys())[0]
    pim = pikepdf.PdfImage(images[img_name])
    img_bgr = cv2.cvtColor(np.array(pim.as_pil_image()), cv2.COLOR_RGB2BGR)
    bands = _detect_red_dividers(img_bgr)
    if len(bands) < 2:
        return p_num, 0

    page_dir = _worker_out_dir / f"page_{p_num:03d}"
    page_dir.mkdir(parents=True, exist_ok=True)

    saved = 0
    for idx in range(len(bands) - 1):
        y_top = bands[idx][1] + 1
        y_bot = bands[idx + 1][0]
        if y_bot <= y_top + 4:
            continue

        crop = img_bgr[y_top:y_bot, :]
        out_path = page_dir / f"line_{idx + 1:02d}.{_worker_fmt}"
        if _worker_fmt == "webp":
            cv2.imwrite(str(out_path), crop, [cv2.IMWRITE_WEBP_QUALITY, _worker_quality])
        else:
            cv2.imwrite(str(out_path), crop, [cv2.IMWRITE_PNG_COMPRESSION, 3])
        saved += 1

    return p_num, saved


def _parse_page_range(pages_arg: str, total_pages: int):
    if not pages_arg:
        return list(range(1, total_pages + 1))
    result = []
    for part in pages_arg.split(","):
        part = part.strip()
        if "-" in part:
            start_s, end_s = part.split("-", 1)
            start = max(1, int(start_s))
            end = min(total_pages, int(end_s))
            result.extend(range(start, end + 1))
        else:
            p = int(part)
            if 1 <= p <= total_pages:
                result.append(p)
    return sorted(set(result))


def _resolve_input_pdf(input_path: Path = None) -> Path:
    if input_path:
        return Path(input_path)
    if FINAL_MARKED_PDF.exists():
        return FINAL_MARKED_PDF
    return LINES_MARKED_PDF


def export_lines(
    input_path: Path = None,
    output_dir: Path = None,
    fmt: str = "webp",
    quality: int = 90,
    workers: int = DEFAULT_WORKERS,
    pages: str = None,
    deploy: bool = False,
) -> bool:
    src_pdf = _resolve_input_pdf(input_path)
    out_dir = Path(output_dir or LINES_EXPORT_DIR)

    if not src_pdf.exists():
        print(f"[ERROR] Marked PDF not found: {src_pdf}")
        print("        Run Steps 1-3 (or up to Step 5) first.")
        return False

    pdf = pikepdf.open(str(src_pdf))
    total_pages = len(pdf.pages)
    pdf.close()

    target_pages = _parse_page_range(pages, total_pages)
    if not target_pages:
        print(f"[ERROR] No valid pages selected from '{pages}' (PDF has {total_pages} pages).")
        return False

    out_dir.mkdir(parents=True, exist_ok=True)
    print(f"[*] Exporting line images ({fmt}) from {src_pdf.name} -> {out_dir}")
    print(f"    Pages: {len(target_pages)}  quality={quality}  workers={workers}")

    t0 = time.time()
    total_lines = 0
    warn_pages = []
    done = 0

    with Pool(
        processes=workers,
        initializer=_init_worker,
        initargs=(str(src_pdf), str(out_dir), fmt, quality),
    ) as pool:
        for p_num, line_count in pool.imap_unordered(_export_single_page, target_pages):
            done += 1
            total_lines += line_count
            if line_count == 0:
                warn_pages.append(p_num)
            if done % 50 == 0 or done == len(target_pages):
                elapsed = time.time() - t0
                rate = done / max(0.01, elapsed)
                print(f"    Progress: {done}/{len(target_pages)} pages ({rate:.1f} p/s, {total_lines} lines)")

    elapsed = time.time() - t0
    print(f"[✓] Exported {total_lines} line images across {done} pages in {elapsed:.1f}s.")
    if warn_pages:
        print(f"    [!] Pages with no detected red dividers: {sorted(warn_pages)}")

    if deploy:
        print(f"[*] Deploying line images to {RECITATION_LINES_DIR}...")
        RECITATION_LINES_DIR.mkdir(parents=True, exist_ok=True)
        copied = 0
        for p_num in target_pages:
            src_page = out_dir / f"page_{p_num:03d}"
            if not src_page.exists():
                continue
            dst_page = RECITATION_LINES_DIR / f"page_{p_num:03d}"
            if dst_page.exists():
                shutil.rmtree(dst_page)
            shutil.copytree(src_page, dst_page)
            copied += 1
        print(f"[✓] Deployed {copied} page folders to {RECITATION_LINES_DIR}")

    return True


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Step 7: Export line-by-line images for Station 1.")
    parser.add_argument("-i", "--input", default=None, help="Marked PDF (defaults to 05_final_marked.pdf or 03_lines_marked.pdf)")
    parser.add_argument("-o", "--output", default=str(LINES_EXPORT_DIR), help="Output directory")
    parser.add_argument("--format", choices=("webp", "png"), default="webp", help="Output image format")
    parser.add_argument("--quality", type=int, default=90, help="WebP quality (1-100)")
    parser.add_argument("--workers", type=int, default=DEFAULT_WORKERS)
    parser.add_argument("--pages", type=str, default=None, help="Optional page range, e.g. 1-5 or 4,10-12")
    parser.add_argument("--deploy", action="store_true", help="Copy exported lines into recitation app assets")
    args = parser.parse_args()

    ok = export_lines(
        input_path=Path(args.input) if args.input else None,
        output_dir=Path(args.output),
        fmt=args.format,
        quality=args.quality,
        workers=args.workers,
        pages=args.pages,
        deploy=args.deploy,
    )
    sys.exit(0 if ok else 1)
