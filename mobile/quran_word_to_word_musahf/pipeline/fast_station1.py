#!/usr/bin/env python3
"""
fast_station1.py - Single-Pass Parallel Station 1 Pipeline
----------------------------------------------------------
Collapses Steps 2 -> 3 -> 5 -> 7 into ONE parallel in-memory pass:
  1. Parallel pdftoppm rasterization across worker chunks (instead of 1 process)
  2. Border crop + perspective warp + micro-deskew in memory (reuses step02 helpers)
  3. Horizontal verse line detection directly on cropped image (no Poppler/Cairo re-render)
  4. Juz negative header inversion in memory for the 29 Juz pages (reuses step05 helpers)
  5. Direct WebP line-slice export from the clean unmarked image (no red bleed, no JPEG loss)
  6. Single img2pdf pack for data/output/05_final_marked.pdf (unless --skip-pdf)
"""

import sys
import time
import shutil
import argparse
import subprocess
import tempfile
from itertools import groupby
from operator import itemgetter
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import cv2
import img2pdf
import numpy as np
import pikepdf

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT))

from pipeline.config import (
    RAW_INPUT_PDF,
    TRIMMED_PDF,
    FINAL_MARKED_PDF,
    LINES_EXPORT_DIR,
    RECITATION_LINES_DIR,
    DEFAULT_DPI,
    DEFAULT_WORKERS,
)
from pipeline.step01_trim import trim_pdf
from pipeline.step02_crop_borders import (
    detect_border_corners,
    micro_deskew_dividers,
    clean_edge_slivers,
)
from pipeline.step05_invert_juz_headers import JUZ_PAGES, enhance_text

TARGET_W, TARGET_H = 1748, 2908
JUZ_LINE3_PAGES = {282, 322, 342, 502, 542, 562, 586}
JUZ_SET = set(JUZ_PAGES)


def _crop_and_deskew(img_bgr: np.ndarray):
    """Run border detection, perspective warp, micro-deskew, and sliver cleanup in memory."""
    h, w = img_bgr.shape[:2]
    gray = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2GRAY)
    corners, _, _ = detect_border_corners(gray)

    if corners is not None:
        tl, tr, br, bl = corners
        out_w = max(100, min(int(max(np.linalg.norm(tr - tl), np.linalg.norm(br - bl))), w * 2))
        out_h = max(100, min(int(max(np.linalg.norm(bl - tl), np.linalg.norm(br - tr))), h * 2))
        dst = np.array([[0, 0], [out_w - 1, 0], [out_w - 1, out_h - 1], [0, out_h - 1]], dtype=np.float32)
        M = cv2.getPerspectiveTransform(corners, dst)
        warped = cv2.warpPerspective(
            img_bgr, M, (out_w, out_h),
            flags=cv2.INTER_LANCZOS4,
            borderMode=cv2.BORDER_CONSTANT,
            borderValue=(255, 255, 255),
        )
        final_img, _ = micro_deskew_dividers(warped)
        if final_img.shape[1] != TARGET_W or final_img.shape[0] != TARGET_H:
            final_img = cv2.resize(final_img, (TARGET_W, TARGET_H), interpolation=cv2.INTER_LANCZOS4)

        trimmed = final_img[20:TARGET_H - 18, 18:TARGET_W - 18]
        final_img = cv2.resize(trimmed, (TARGET_W, TARGET_H), interpolation=cv2.INTER_LANCZOS4)
        final_img, _, _ = clean_edge_slivers(final_img, max_margin_px=14)
        return final_img, False

    pad = 0.08
    y0, y1 = int(h * pad), int(h * (1 - pad))
    x0, x1 = int(w * pad), int(w * (1 - pad))
    cropped = img_bgr[y0:y1, x0:x1]
    return cv2.resize(cropped, (TARGET_W, TARGET_H), interpolation=cv2.INTER_LANCZOS4), True


def _detect_horizontal_lines(img_bgr: np.ndarray):
    """Detect horizontal verse divider Y-positions directly on the cropped BGR image."""
    ph, pw = img_bgr.shape[:2]
    gray = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2GRAY)
    _, thresh = cv2.threshold(gray, 200, 255, cv2.THRESH_BINARY_INV)

    kernel_len = pw // 3
    h_kernel = cv2.getStructuringElement(cv2.MORPH_RECT, (kernel_len, 1))
    lines_img = cv2.morphologyEx(thresh, cv2.MORPH_OPEN, h_kernel)
    proj = np.sum(lines_img, axis=1)
    line_indices = np.where(proj > 0)[0]

    lines = []
    for _, g in groupby(enumerate(line_indices), lambda ix: ix[0] - ix[1]):
        group = list(map(itemgetter(1), g))
        lines.append(int(np.mean(group)))

    if not lines:
        return []

    diffs = [lines[i + 1] - lines[i] for i in range(len(lines) - 1)]
    avg_spacing = np.median(diffs) if diffs else ph / 15.0

    if lines[0] > avg_spacing * 0.5:
        lines.insert(0, 4)
    if lines[-1] < ph - avg_spacing * 0.5:
        lines.append(ph - 4)

    row_density = np.sum(thresh, axis=1)
    all_lines = []
    for i in range(len(lines) - 1):
        y_curr = lines[i]
        y_next = lines[i + 1]
        all_lines.append(y_curr)
        gap = y_next - y_curr
        num_missing = int(round(gap / avg_spacing)) - 1
        if num_missing > 0:
            window = int(avg_spacing * 0.2)
            for m in range(1, num_missing + 1):
                approx_y = int(y_curr + m * (gap / (num_missing + 1)))
                s_y = max(0, approx_y - window)
                e_y = min(ph, approx_y + window)
                sub = row_density[s_y:e_y]
                if sub.size == 0:
                    continue
                zero_idx = np.where(sub == np.min(sub))[0]
                all_lines.append(s_y + int(np.mean(zero_idx)))

    all_lines.append(lines[-1])
    return sorted(set(all_lines))


def _snap_to_16_dividers(line_ys: list):
    """Snap over-detected lines (>16) onto the 16 evenly-spaced horizontal dividers."""
    if len(line_ys) <= 16:
        return line_ys
    y0, y1 = line_ys[0], line_ys[-1]
    step = (y1 - y0) / 15.0
    snapped = sorted({min(line_ys, key=lambda y: abs(y - (y0 + i * step))) for i in range(16)})
    return snapped if len(snapped) == 16 else line_ys


def _invert_juz_slot(img_bgr: np.ndarray, p_num: int, line_ys: list):
    """Invert white-on-black negative Juz header banner in memory using detected line Ys."""
    if len(line_ys) < 4:
        return img_bgr

    # Match 16 evenly-spaced divider positions if more than 16 lines were found
    if len(line_ys) >= 16:
        step = (line_ys[-1] - line_ys[0]) / 15.0
        picked = sorted({min(line_ys, key=lambda y: abs(y - (line_ys[0] + i * step))) for i in range(16)})
    else:
        picked = line_ys

    s_idx = 3 if p_num in JUZ_LINE3_PAGES else 1
    if s_idx >= len(picked):
        return img_bgr

    y_top = picked[s_idx - 1] + 2
    y_bot = picked[s_idx] - 1
    if y_bot <= y_top + 10:
        return img_bgr

    _, w = img_bgr.shape[:2]
    slot = img_bgr[y_top:y_bot, :].copy()
    gray = cv2.cvtColor(slot, cv2.COLOR_BGR2GRAY)
    dark_rows = np.where(np.mean(gray < 40, axis=1) > 0.50)[0]
    if dark_rows.size == 0:
        return img_bgr

    r_runs = []
    for _, g_iter in groupby(enumerate(dark_rows), lambda ix: ix[0] - ix[1]):
        group = list(map(itemgetter(1), g_iter))
        r_runs.append((group[0], group[-1], len(group)))
    r_runs.sort(key=lambda x: x[2], reverse=True)
    r_top, r_bot, _ = r_runs[0]

    banner = gray[r_top:r_bot + 1, :]
    margin = max(10, int(w * 0.01))
    valid_cols = np.where(np.mean(banner < 40, axis=0)[margin:w - margin] > 0.70)[0] + margin
    if valid_cols.size < 20:
        return img_bgr

    c_left, c_right = int(valid_cols[0]), int(valid_cols[-1])
    r_top_in, r_bot_in = r_top + 3, r_bot - 3
    c_left_in, c_right_in = c_left + 4, c_right - 4
    if r_bot_in <= r_top_in or c_right_in <= c_left_in:
        return img_bgr

    res = img_bgr.copy()
    res[y_top:y_bot, :] = 255
    box = slot[r_top_in:r_bot_in + 1, c_left_in:c_right_in + 1]
    res[y_top + r_top_in:y_top + r_bot_in + 1, c_left_in:c_right_in + 1] = enhance_text(255 - box)
    return res


def _process_chunk(args):
    pdf_path, page_nums, dpi, lines_out_dir, jpg_dir, fmt, quality, pdf_quality, skip_pdf = args
    lines_out = Path(lines_out_dir)
    jpg_out = Path(jpg_dir) if jpg_dir else None

    fallback_pages = []
    warn_pages = []
    line_total = 0
    saved_jpgs = []

    with tempfile.TemporaryDirectory(prefix="quran_chunk_") as tmp_dir:
        tmp_path = Path(tmp_dir)
        # Rasterize contiguous runs in this chunk with a single pdftoppm call
        for _, g in groupby(enumerate(page_nums), lambda ix: ix[0] - ix[1]):
            run = [x[1] for x in g]
            p_start, p_end = run[0], run[-1]
            prefix = tmp_path / f"r{p_start}"
            subprocess.run(
                [
                    "pdftoppm", "-r", str(dpi),
                    "-f", str(p_start), "-l", str(p_end),
                    pdf_path, str(prefix),
                ],
                check=True,
                capture_output=True,
            )
            ppm_files = sorted(tmp_path.glob(f"r{p_start}-*.ppm"))
            for p_num, ppm_file in zip(run, ppm_files):
                img_raw = cv2.imread(str(ppm_file))
                ppm_file.unlink(missing_ok=True)
                if img_raw is None:
                    warn_pages.append(p_num)
                    continue

                cropped, used_fallback = _crop_and_deskew(img_raw)
                if used_fallback:
                    fallback_pages.append(p_num)

                line_ys = _detect_horizontal_lines(cropped)
                if p_num not in (1, 2):
                    line_ys = _snap_to_16_dividers(line_ys)
                if p_num in JUZ_SET:
                    cropped = _invert_juz_slot(cropped, p_num, line_ys)

                # Export clean line slices directly from unmarked image
                if len(line_ys) >= 2:
                    page_dir = lines_out / f"page_{p_num:03d}"
                    page_dir.mkdir(parents=True, exist_ok=True)
                    count = 0
                    for idx in range(len(line_ys) - 1):
                        y_top = line_ys[idx] + 1
                        y_bot = line_ys[idx + 1]
                        if y_bot <= y_top + 4:
                            continue
                        crop = cropped[y_top:y_bot, :]
                        out_file = page_dir / f"line_{idx + 1:02d}.{fmt}"
                        if fmt == "webp":
                            cv2.imwrite(str(out_file), crop, [cv2.IMWRITE_WEBP_QUALITY, quality])
                        else:
                            cv2.imwrite(str(out_file), crop, [cv2.IMWRITE_PNG_COMPRESSION, 3])
                        count += 1
                    line_total += count
                    if count == 0:
                        warn_pages.append(p_num)
                else:
                    warn_pages.append(p_num)

                # Save marked page JPEG once for final PDF packing
                if not skip_pdf and jpg_out is not None:
                    marked = cropped.copy()
                    thickness = 4
                    ph, pw = marked.shape[:2]
                    for y in line_ys:
                        yc = max(thickness // 2 + 1, min(ph - thickness // 2 - 1, y))
                        cv2.line(marked, (0, yc), (pw, yc), (0, 0, 255), thickness)
                    jpg_path = jpg_out / f"page_{p_num:04d}.jpg"
                    cv2.imwrite(str(jpg_path), marked, [cv2.IMWRITE_JPEG_QUALITY, pdf_quality])
                    saved_jpgs.append((p_num, str(jpg_path)))

    return len(page_nums), line_total, fallback_pages, warn_pages, saved_jpgs


def _parse_pages(pages_arg: str, total_pages: int):
    if not pages_arg:
        return list(range(1, total_pages + 1))
    out = []
    for part in pages_arg.split(","):
        part = part.strip()
        if "-" in part:
            s, e = part.split("-", 1)
            out.extend(range(max(1, int(s)), min(total_pages, int(e)) + 1))
        else:
            p = int(part)
            if 1 <= p <= total_pages:
                out.append(p)
    return sorted(set(out))


def run_fast_station1(
    input_pdf: Path = None,
    output_pdf: Path = None,
    lines_dir: Path = None,
    dpi: int = DEFAULT_DPI,
    fmt: str = "webp",
    quality: int = 88,
    pdf_quality: int = 82,
    workers: int = DEFAULT_WORKERS,
    pages: str = None,
    skip_pdf: bool = False,
    deploy: bool = False,
) -> bool:
    t0 = time.time()
    src_pdf = Path(input_pdf or TRIMMED_PDF)
    if not src_pdf.exists():
        if not RAW_INPUT_PDF.exists():
            print(f"[ERROR] Source PDF not found: {RAW_INPUT_PDF}")
            return False
        if not trim_pdf(RAW_INPUT_PDF, TRIMMED_PDF):
            return False
        src_pdf = TRIMMED_PDF

    pdf = pikepdf.open(str(src_pdf))
    total_pages = len(pdf.pages)
    pdf.close()

    target_pages = _parse_pages(pages, total_pages)
    if not target_pages:
        print(f"[ERROR] No valid pages selected from '{pages}' (PDF has {total_pages} pages).")
        return False

    out_lines = Path(lines_dir or LINES_EXPORT_DIR)
    out_lines.mkdir(parents=True, exist_ok=True)
    out_pdf = Path(output_pdf or FINAL_MARKED_PDF)

    # Split pages into balanced contiguous chunks across workers
    num_chunks = max(1, min(workers, len(target_pages)))
    chunk_size = (len(target_pages) + num_chunks - 1) // num_chunks
    chunks = [target_pages[i:i + chunk_size] for i in range(0, len(target_pages), chunk_size)]

    print(f"[*] Fast Station 1: {len(target_pages)} pages | DPI={dpi} | {fmt} q={quality} | workers={num_chunks}")
    print(f"    Single pass: parallel pdftoppm -> crop/deskew -> detect lines -> invert Juz -> export {fmt}")

    total_lines = 0
    all_fallbacks = []
    all_warns = []
    all_jpgs = []

    with tempfile.TemporaryDirectory(prefix="quran_fast_jpg_") as jpg_tmp:
        tasks = [
            (str(src_pdf), chunk, dpi, str(out_lines), None if skip_pdf else jpg_tmp, fmt, quality, pdf_quality, skip_pdf)
            for chunk in chunks
        ]
        with ProcessPoolExecutor(max_workers=num_chunks) as ex:
            for done_pages, line_count, fallbacks, warns, jpgs in ex.map(_process_chunk, tasks):
                total_lines += line_count
                all_fallbacks.extend(fallbacks)
                all_warns.extend(warns)
                all_jpgs.extend(jpgs)
                print(f"    Chunk finished: {done_pages} pages, {line_count} lines", flush=True)

        if not skip_pdf and all_jpgs:
            all_jpgs.sort(key=lambda x: x[0])
            out_pdf.parent.mkdir(parents=True, exist_ok=True)
            print(f"[*] Packing {len(all_jpgs)} marked pages into {out_pdf.name}...")
            with open(str(out_pdf), "wb") as f:
                f.write(img2pdf.convert([p for _, p in all_jpgs]))
            print(f"[✓] Final marked PDF: {out_pdf} ({out_pdf.stat().st_size / 1e6:.1f} MB)")

    elapsed = time.time() - t0
    print(f"[✓] Exported {total_lines} {fmt} line images across {len(target_pages)} pages in {elapsed:.1f}s ({len(target_pages)/max(0.01, elapsed):.1f} pages/s)")
    if all_fallbacks:
        print(f"    [!] Border fallback pages: {sorted(all_fallbacks)}")
    if all_warns:
        print(f"    [!] Pages with missing/zero lines: {sorted(all_warns)}")

    if deploy:
        print(f"[*] Deploying to {RECITATION_LINES_DIR}...")
        RECITATION_LINES_DIR.mkdir(parents=True, exist_ok=True)
        for p_num in target_pages:
            src_page = out_lines / f"page_{p_num:03d}"
            if not src_page.exists():
                continue
            dst_page = RECITATION_LINES_DIR / f"page_{p_num:03d}"
            if dst_page.exists():
                shutil.rmtree(dst_page)
            shutil.copytree(src_page, dst_page)
        print(f"[✓] Deployed {len(target_pages)} page folders.")

    return True


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Fast single-pass parallel Station 1 pipeline.")
    parser.add_argument("-i", "--input", default=None, help="Input PDF (defaults to 01_trimmed.pdf, auto-trims raw if missing)")
    parser.add_argument("-o", "--output", default=str(FINAL_MARKED_PDF), help="Output final marked PDF path")
    parser.add_argument("--lines-dir", default=str(LINES_EXPORT_DIR), help="Output line images directory")
    parser.add_argument("--dpi", type=int, default=DEFAULT_DPI)
    parser.add_argument("--format", choices=("webp", "png"), default="webp")
    parser.add_argument("--quality", type=int, default=88, help="WebP quality (1-100)")
    parser.add_argument("--pdf-quality", type=int, default=82, help="JPEG quality for 05_final_marked.pdf")
    parser.add_argument("--workers", type=int, default=DEFAULT_WORKERS)
    parser.add_argument("--pages", type=str, default=None, help="Optional page range, e.g. 1-8 or 4,22")
    parser.add_argument("--skip-pdf", action="store_true", help="Skip generating 05_final_marked.pdf")
    parser.add_argument("--deploy", action="store_true", help="Copy exported lines into recitation app assets")
    args = parser.parse_args()

    ok = run_fast_station1(
        input_pdf=Path(args.input) if args.input else None,
        output_pdf=Path(args.output),
        lines_dir=Path(args.lines_dir),
        dpi=args.dpi,
        fmt=args.format,
        quality=args.quality,
        pdf_quality=args.pdf_quality,
        workers=args.workers,
        pages=args.pages,
        skip_pdf=args.skip_pdf,
        deploy=args.deploy,
    )
    sys.exit(0 if ok else 1)
