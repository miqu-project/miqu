#!/usr/bin/env python3
"""
build_kfqc_assets.py - King Fahd Complex (KFQC) SVG/JSON -> Android Assets
---------------------------------------------------------------------------
Converts official KFQC vector SVGs (Hafs or Warsh) into transparent RGBA WebPs
(for `PorterDuff.Mode.SRC_IN` light/dark mode tinting in `QuranPageAdapter`)
and normalizes `json/001.json..604.json` ayah polygons to `[0..1]` relative
to each page's actual SVG `viewBox`.

Output schema (`polygons.json`):
  {
    "1": [
      { "s": 1, "a": 1, "p": [[[x0, y0], [x1, y1], ...]] }
    ]
  }
"""

import argparse
import json
import os
import re
import subprocess
import tempfile
import time
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

from PIL import Image

PROJECT_ROOT = Path(__file__).resolve().parent.parent
RECITATION_ASSETS = (
    PROJECT_ROOT.parent / "recitation" / "app" / "src" / "main" / "assets"
)

EDITIONS = {
    "hafs": {
        "input_dir": PROJECT_ROOT / "data" / "input" / "king_fahad_kfqc",
        "out_json_local": PROJECT_ROOT / "data" / "output" / "kfqc_polygons.json",
        "android_dir": RECITATION_ASSETS / "mushaf_kfqc",
        "total_pages": 604,
    },
    "warsh": {
        "input_dir": PROJECT_ROOT / "data" / "input" / "king_fahad_warsh",
        "out_json_local": PROJECT_ROOT / "data" / "output" / "kfqc_warsh_polygons.json",
        "android_dir": RECITATION_ASSETS / "mushaf_kfqc_warsh",
        "total_pages": 604,
    },
    "qalon": {
        "input_dir": PROJECT_ROOT / "data" / "input" / "king_fahad_qalon",
        "out_json_local": PROJECT_ROOT / "data" / "output" / "kfqc_qalon_polygons.json",
        "android_dir": RECITATION_ASSETS / "mushaf_kfqc_qalon",
        "total_pages": 604,
    },
}


def find_svg_dir(input_dir: Path) -> Path:
    nested = input_dir / "svg" / "svg"
    if nested.is_dir():
        return nested
    return input_dir / "svg"


def parse_viewbox(svg_path: Path):
    head = svg_path.read_text(encoding="utf-8", errors="ignore")[:1500]
    m = re.search(r'viewBox="([^"]+)"', head)
    if not m:
        return (0.0, 0.0, 345.0, 550.0)
    parts = [float(x) for x in m.group(1).split()]
    return tuple(parts)


def parse_polygon_subpaths(poly_str: str, vb):
    vx, vy, vw, vh = vb
    poly = poly_str.strip()
    subpaths = []

    def norm_pt(x, y):
        nx = max(0.0, min(1.0, (x - vx) / vw))
        ny = max(0.0, min(1.0, (y - vy) / vh))
        return [round(nx, 4), round(ny, 4)]

    if poly.startswith("M"):
        for sub in re.findall(r"M\s*([^Z]+?)\s*Z", poly):
            pts = [
                norm_pt(float(x), float(y))
                for x, y in re.findall(r"(-?\d+(?:\.\d+)?)\s+(-?\d+(?:\.\d+)?)", sub)
            ]
            if len(pts) >= 3:
                subpaths.append(pts)
    else:
        pts = []
        for tok in poly.split():
            if "," not in tok:
                continue
            x_s, y_s = tok.split(",", 1)
            pts.append(norm_pt(float(x_s), float(y_s)))
        if len(pts) >= 3:
            subpaths.append(pts)

    return subpaths


def save_indexed_alpha_png(rgba: Image.Image, out_path: Path, colors: int = 2):
    """Save RGBA ink-on-transparent image as a compact indexed PNG with tRNS alpha.

    Android BitmapFactory decodes PLTE+tRNS directly to a transparent bitmap,
    so PorterDuff.Mode.SRC_IN light/dark tinting works with zero Java conversion.
    """
    alpha = rgba.split()[3]
    if colors == 2:
        idx = alpha.point(lambda a: 1 if a > 128 else 0, mode="P")
        idx.putpalette([0, 0, 0, 0, 0, 0])
        idx.save(out_path, "PNG", transparency=0, optimize=True, bits=1)
    else:
        step = 255 / (colors - 1)
        q = alpha.point(lambda a: int(round(a / step)))
        idx = q.convert("P")
        pal = [0, 0, 0] * colors
        trns = bytes(int(round(i * step)) for i in range(colors))
        idx.putpalette(pal)
        idx.save(out_path, "PNG", transparency=trns, optimize=True)


def render_one_page(args):
    page_num, svg_dir, width, quality, fmt, out_pages_dir = args
    svg_path = Path(svg_dir) / f"{page_num:03d}.svg"
    ext = "webp" if fmt == "webp" else "png"
    out_file = Path(out_pages_dir) / f"page_{page_num:03d}.{ext}"
    other_ext = "png" if ext == "webp" else "webp"
    stale_file = Path(out_pages_dir) / f"page_{page_num:03d}.{other_ext}"

    with tempfile.NamedTemporaryFile(suffix=".png", delete=False) as tf:
        tmp_png = tf.name
    try:
        subprocess.run(
            ["rsvg-convert", "-w", str(width), str(svg_path), "-o", tmp_png],
            check=True,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        with Image.open(tmp_png) as im:
            rgba = im.convert("RGBA")
            if fmt == "webp":
                rgba.save(out_file, "WEBP", quality=quality, method=4)
            elif fmt == "png4":
                save_indexed_alpha_png(rgba, out_file, colors=4)
            else:
                save_indexed_alpha_png(rgba, out_file, colors=2)
        if stale_file.exists():
            stale_file.unlink()
        return page_num, out_file.stat().st_size
    finally:
        if os.path.exists(tmp_png):
            os.remove(tmp_png)


def build_polygons(svg_dir: Path, json_dir: Path, total_pages: int, out_local: Path, out_android: Path):
    all_pages = {}
    unique_ayahs = set()
    total_polys = 0

    for page_num in range(1, total_pages + 1):
        svg_path = svg_dir / f"{page_num:03d}.svg"
        json_path = json_dir / f"{page_num:03d}.json"
        if not svg_path.exists() or not json_path.exists():
            continue
        vb = parse_viewbox(svg_path)
        items = json.loads(json_path.read_text(encoding="utf-8"))

        page_list = []
        for item in items:
            s = int(item["surahNumber"])
            a = int(item["ayahNumber"])
            subpaths = parse_polygon_subpaths(item["polygon"], vb)
            if not subpaths:
                continue
            page_list.append({"s": s, "a": a, "p": subpaths})
            unique_ayahs.add((s, a))
            total_polys += len(subpaths)

        all_pages[str(page_num)] = page_list

    payload = json.dumps(all_pages, separators=(",", ":"))
    out_local.parent.mkdir(parents=True, exist_ok=True)
    out_local.write_text(payload, encoding="utf-8")
    out_android.parent.mkdir(parents=True, exist_ok=True)
    out_android.write_text(payload, encoding="utf-8")

    return len(unique_ayahs), total_polys, len(payload), len(all_pages)


def main():
    parser = argparse.ArgumentParser(description="Build KFQC Mushaf assets for Android")
    parser.add_argument("--edition", choices=sorted(EDITIONS.keys()), default="hafs")
    parser.add_argument("--width", type=int, default=1080, help="Target image width in px")
    parser.add_argument(
        "--format",
        choices=["png1", "png4", "webp"],
        default="png4",
        help="Output format: png4 (4-level alpha indexed PNG, recommended for fine strokes), png1 (1-bit indexed PNG, smallest), or webp",
    )
    parser.add_argument("--quality", type=int, default=65, help="WebP quality (0-100, used only with --format webp)")
    parser.add_argument("--workers", type=int, default=max(1, (os.cpu_count() or 4)))
    parser.add_argument("--polygons-only", action="store_true")
    args = parser.parse_args()

    cfg = EDITIONS[args.edition]
    svg_dir = find_svg_dir(cfg["input_dir"])
    json_dir = cfg["input_dir"] / "json"
    android_dir = cfg["android_dir"]
    android_pages_dir = android_dir / "pages"
    android_polygons_json = android_dir / "polygons.json"

    t0 = time.time()
    print(f"[{args.edition}] Building polygons.json from {json_dir} ...")
    unique_ayahs, total_polys, json_bytes, page_count = build_polygons(
        svg_dir, json_dir, cfg["total_pages"], cfg["out_json_local"], android_polygons_json
    )
    print(
        f"  Pages: {page_count} | Unique ayahs: {unique_ayahs} | "
        f"Sub-polygons: {total_polys} | Size: {json_bytes / 1024:.1f} KB"
    )

    if args.polygons_only:
        return

    android_pages_dir.mkdir(parents=True, exist_ok=True)
    tasks = [
        (p, str(svg_dir), args.width, args.quality, args.format, str(android_pages_dir))
        for p in range(1, cfg["total_pages"] + 1)
        if (svg_dir / f"{p:03d}.svg").exists()
    ]
    print(
        f"[{args.edition}] Rendering {len(tasks)} SVGs -> {args.format} "
        f"(w={args.width}, workers={args.workers}) ..."
    )

    total_bytes = 0
    done = 0
    with ProcessPoolExecutor(max_workers=args.workers) as pool:
        for _, sz in pool.map(render_one_page, tasks, chunksize=8):
            total_bytes += sz
            done += 1
            if done % 100 == 0 or done == len(tasks):
                print(f"  {done}/{len(tasks)} pages ({total_bytes / (1024 * 1024):.1f} MB so far)")

    dt = time.time() - t0
    print(
        f"[{args.edition}] Done in {dt:.1f}s! Total size: "
        f"{total_bytes / (1024 * 1024):.1f} MB -> {android_dir}"
    )


if __name__ == "__main__":
    main()
