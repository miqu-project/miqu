#!/usr/bin/env python3
"""
Offline embedding generator for Recitation (Quran verses + all translations + all Tafsir books).
Outputs compact 256-dim MRL int8-quantized QEMB v1 binary files for on-device Android dot-product search.

Recommended: Run on Google Colab T4 GPU via build_embeddings.ipynb (~2 minutes for all 13 indexes).
"""

import argparse
import os
import re
import sqlite3
import struct
from pathlib import Path
import numpy as np

MAGIC = b"QEMB"
VERSION = 1
MRL_DIM = 256
QUERY_PREFIX = "task: search query | text: "
DOC_PREFIX = "task: search result | text: "

VERSE_COLUMNS = [
    ("verses_arabic", "arabic"),
    ("verses_english", "english"),
    ("verses_english_y", "english_y"),
    ("verses_indonesian", "indonesian"),
    ("verses_urdu", "urdu"),
    ("verses_assamese", "assamese"),
    ("verses_bengali", "bengali"),
]

TAFSIR_FILES = [
    "tafsir_en_ibne_katheer.md",
    "tafsir_en_maarif_ul_quran.md",
    "tafsir_ben_ibne_katheer.md",
    "tafsir_ur_ibne_katheer.md",
    "tafsir_indo_jalalayn_tanzil.md",
    "tafsir_as_mokhtasar_islamhouse.md",
]


def load_verses(db_path: Path, col: str):
    conn = sqlite3.connect(str(db_path))
    cur = conn.cursor()
    cur.execute(f"SELECT id, {col} FROM Verses ORDER BY id ASC")
    rows = [(int(r[0]), (r[1] or "").strip()) for r in cur.fetchall() if (r[1] or "").strip()]
    conn.close()
    return rows


def clean_markdown(text: str) -> str:
    text = re.sub(r"<!--.*?-->", " ", text, flags=re.DOTALL)
    text = re.sub(r"[#*`_>\[\]()]", " ", text)
    text = re.sub(r"\s+", " ", text).strip()
    return text[:1800]


def load_tafsir(md_path: Path):
    rows = []
    current_id = None
    buf = []
    with open(md_path, "r", encoding="utf-8") as f:
        for line in f:
            trimmed = line.strip()
            if trimmed.startswith("# ") and trimmed[2:].strip().isdigit():
                if current_id is not None:
                    cleaned = clean_markdown(" ".join(buf))
                    if cleaned:
                        rows.append((current_id, cleaned))
                current_id = int(trimmed[2:].strip())
                buf = []
            elif current_id is not None:
                buf.append(trimmed)
    if current_id is not None:
        cleaned = clean_markdown(" ".join(buf))
        if cleaned:
            rows.append((current_id, cleaned))
    return rows


def quantize_mrl_int8(embeddings: np.ndarray, dim: int = MRL_DIM):
    # MRL slice + L2 normalize
    sliced = embeddings[:, :dim].astype(np.float32)
    norms = np.linalg.norm(sliced, axis=1, keepdims=True)
    norms = np.where(norms > 1e-12, norms, 1.0)
    normed = sliced / norms

    max_abs = np.max(np.abs(normed), axis=1)
    scales = np.where(max_abs > 1e-12, max_abs / 127.0, 1.0).astype(np.float32)
    quantized = np.clip(np.round(normed / scales[:, None]), -127, 127).astype(np.int8)
    return scales, quantized


def write_qemb(out_path: Path, ids: list[int], scales: np.ndarray, vectors: np.ndarray):
    out_path.parent.mkdir(parents=True, exist_ok=True)
    count, dim = vectors.shape
    with open(out_path, "wb") as f:
        f.write(struct.pack("<4sIII", MAGIC, VERSION, count, dim))
        f.write(np.asarray(ids, dtype=np.int32).tobytes())
        f.write(scales.astype(np.float32).tobytes())
        f.write(vectors.astype(np.int8).tobytes())
    size_mb = out_path.stat().st_size / (1024 * 1024)
    print(f"Wrote {out_path.name}: {count} vectors x {dim}d int8 ({size_mb:.2f} MB)")


def encode_with_torch(texts: list[str], model, batch_size: int = 64) -> np.ndarray:
    prefixed = [DOC_PREFIX + t for t in texts]
    emb = model.encode(
        prefixed,
        batch_size=batch_size,
        normalize_embeddings=True,
        show_progress_bar=True,
        convert_to_numpy=True,
    )
    return emb


def encode_with_tflite(texts: list[str], tflite_path: Path, sp_path: Path) -> np.ndarray:
    from ai_edge_litert.interpreter import Interpreter
    import sentencepiece as spm
    from tqdm import tqdm

    interp = Interpreter(model_path=str(tflite_path), num_threads=os.cpu_count() or 4)
    runner = interp.get_signature_runner("embed_256")
    sp = spm.SentencePieceProcessor(model_file=str(sp_path))
    bos, eos, pad = sp.bos_id(), sp.eos_id(), sp.pad_id()

    out = np.zeros((len(texts), 768), dtype=np.float32)
    for i, t in enumerate(tqdm(texts)):
        ids = [bos] + sp.encode(DOC_PREFIX + t, out_type=int)[:254] + [eos]
        ids = ids + [pad] * (256 - len(ids))
        arr = np.array([ids], dtype=np.int32)
        out[i] = runner(text_batch=arr)["encodings"][0]
    return out


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--assets-dir", type=Path, default=Path("app/src/main/assets"))
    parser.add_argument("--out-dir", type=Path, default=None)
    parser.add_argument("--mode", choices=["torch", "tflite"], default="torch")
    parser.add_argument("--model-id", default="google/embeddinggemma-300m")
    parser.add_argument("--batch-size", type=int, default=64)
    args = parser.parse_args()

    out_dir = args.out_dir or (args.assets_dir / "embeddings")
    db_path = args.assets_dir / "databases" / "quran.db"
    tafsir_dir = args.assets_dir / "tafsir"

    model = None
    if args.mode == "torch":
        import torch
        from sentence_transformers import SentenceTransformer

        device = "cuda" if torch.cuda.is_available() else "cpu"
        print(f"Loading {args.model_id} on {device}...")
        model = SentenceTransformer(args.model_id, device=device)

    def run_encode(texts):
        if args.mode == "torch":
            return encode_with_torch(texts, model, batch_size=args.batch_size)
        return encode_with_tflite(
            texts,
            args.assets_dir / "model" / "embeddinggemma-300M_seq256_mixed-precision.tflite",
            args.assets_dir / "model" / "sentencepiece.model",
        )

    for out_name, col in VERSE_COLUMNS:
        rows = load_verses(db_path, col)
        print(f"\n=== Encoding {out_name} ({len(rows)} verses) ===")
        ids = [r[0] for r in rows]
        texts = [r[1] for r in rows]
        emb = run_encode(texts)
        scales, vecs = quantize_mrl_int8(emb)
        write_qemb(out_dir / f"{out_name}.bin", ids, scales, vecs)

    for fname in TAFSIR_FILES:
        md_path = tafsir_dir / fname
        if not md_path.exists():
            print(f"Skipping missing {md_path}")
            continue
        rows = load_tafsir(md_path)
        out_name = fname.replace(".md", "")
        print(f"\n=== Encoding {out_name} ({len(rows)} sections) ===")
        ids = [r[0] for r in rows]
        texts = [r[1] for r in rows]
        emb = run_encode(texts)
        scales, vecs = quantize_mrl_int8(emb)
        write_qemb(out_dir / f"{out_name}.bin", ids, scales, vecs)


if __name__ == "__main__":
    main()
