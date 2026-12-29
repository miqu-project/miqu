#!/usr/bin/env python3
"""
Export the fine-tuned MiniLM model (quran_matcher_model) for Miqu Services + Recitation:
  1. Exports ONNX (float32 -> dynamic int8 quantized model_int8.onnx) to mobile/services
  2. Writes vocab.txt from tokenizer.json for pure-Java WordPiece tokenization to mobile/services
  3. Builds QEMB v1 int8 index (verses_english.bin, 384-dim) for Recitation (all 6,236 Sahih International verses)
  4. Verifies parity vs. PyTorch SentenceTransformer

Usage:
  ./.venv/bin/python export_for_android.py
"""

import json
import sqlite3
import struct
from pathlib import Path

import numpy as np
import onnxruntime as ort
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic
from sentence_transformers import SentenceTransformer
from transformers import AutoModel, AutoTokenizer

BASE_DIR = Path(__file__).resolve().parent
MODEL_DIR = BASE_DIR / "quran_matcher_model"
APP_ASSETS = BASE_DIR.parent.parent / "recitation" / "app" / "src" / "main" / "assets"
SERVICES_ASSETS = BASE_DIR.parent.parent / "services" / "app" / "src" / "main" / "assets"
DB_PATH = APP_ASSETS / "databases" / "quran.db"
OUT_MODEL_DIR = SERVICES_ASSETS / "model"
OUT_EMB_PATH = APP_ASSETS / "embeddings" / "verses_english.bin"

TMP_FP32_ONNX = BASE_DIR / "_model_fp32.onnx"
OUT_INT8_ONNX = OUT_MODEL_DIR / "model_int8.onnx"
OUT_VOCAB = OUT_MODEL_DIR / "vocab.txt"

MAGIC = b"QEMB"
VERSION = 1
MAX_LEN = 128


def export_vocab(tokenizer_json_path: Path, out_vocab_path: Path):
    data = json.loads(tokenizer_json_path.read_text(encoding="utf-8"))
    vocab_map = data["model"]["vocab"]
    ordered = [None] * len(vocab_map)
    for token, idx in vocab_map.items():
        ordered[int(idx)] = token
    assert all(t is not None for t in ordered), "Vocab has missing token IDs"
    out_vocab_path.parent.mkdir(parents=True, exist_ok=True)
    out_vocab_path.write_text("\n".join(ordered) + "\n", encoding="utf-8")
    print(f"Wrote {out_vocab_path} ({len(ordered)} tokens)")


class MeanPoolingWrapper(torch.nn.Module):
    """Wraps MiniLM encoder with mean pooling + L2 normalization baked into ONNX."""
    def __init__(self, encoder: torch.nn.Module):
        super().__init__()
        self.encoder = encoder

    def forward(self, input_ids: torch.Tensor, attention_mask: torch.Tensor) -> torch.Tensor:
        token_type_ids = torch.zeros_like(input_ids)
        outputs = self.encoder(
            input_ids=input_ids,
            attention_mask=attention_mask,
            token_type_ids=token_type_ids,
        )
        token_embeddings = outputs.last_hidden_state
        mask = attention_mask.unsqueeze(-1).expand(token_embeddings.size()).float()
        summed = torch.sum(token_embeddings * mask, dim=1)
        counts = torch.clamp(mask.sum(dim=1), min=1e-9)
        pooled = summed / counts
        norm = torch.clamp(torch.linalg.norm(pooled, dim=1, keepdim=True), min=1e-12)
        return pooled / norm


def export_onnx(model_dir: Path, fp32_path: Path, int8_path: Path):
    print("Loading PyTorch encoder for ONNX export...")
    encoder = AutoModel.from_pretrained(str(model_dir))
    encoder.eval()
    wrapped = MeanPoolingWrapper(encoder)
    wrapped.eval()

    dummy_ids = torch.ones((1, 16), dtype=torch.long)
    dummy_mask = torch.ones((1, 16), dtype=torch.long)

    print(f"Exporting FP32 ONNX -> {fp32_path}")
    torch.onnx.export(
        wrapped,
        (dummy_ids, dummy_mask),
        str(fp32_path),
        input_names=["input_ids", "attention_mask"],
        output_names=["embedding"],
        dynamic_axes={
            "input_ids": {0: "batch", 1: "seq"},
            "attention_mask": {0: "batch", 1: "seq"},
            "embedding": {0: "batch"},
        },
        opset_version=17,
        do_constant_folding=True,
        dynamo=False,
    )

    int8_path.parent.mkdir(parents=True, exist_ok=True)
    print(f"Quantizing to INT8 ONNX -> {int8_path}")
    quantize_dynamic(
        model_input=str(fp32_path),
        model_output=str(int8_path),
        weight_type=QuantType.QInt8,
    )
    fp32_mb = fp32_path.stat().st_size / (1024 * 1024)
    int8_mb = int8_path.stat().st_size / (1024 * 1024)
    print(f"ONNX sizes: FP32={fp32_mb:.2f} MB -> INT8={int8_mb:.2f} MB")
    fp32_path.unlink(missing_ok=True)


def encode_onnx(session: ort.InferenceSession, tokenizer, texts: list[str], batch_size: int = 64) -> np.ndarray:
    all_vecs = []
    for start in range(0, len(texts), batch_size):
        batch = texts[start : start + batch_size]
        enc = tokenizer(
            batch,
            padding=True,
            truncation=True,
            max_length=MAX_LEN,
            return_tensors="np",
        )
        out = session.run(
            ["embedding"],
            {
                "input_ids": enc["input_ids"].astype(np.int64),
                "attention_mask": enc["attention_mask"].astype(np.int64),
            },
        )[0]
        all_vecs.append(out.astype(np.float32))
    return np.vstack(all_vecs)


def write_qemb(out_path: Path, ids: list[int], embeddings: np.ndarray):
    norms = np.linalg.norm(embeddings, axis=1, keepdims=True)
    norms = np.where(norms > 1e-12, norms, 1.0)
    normed = (embeddings / norms).astype(np.float32)

    max_abs = np.max(np.abs(normed), axis=1)
    scales = np.where(max_abs > 1e-12, max_abs / 127.0, 1.0).astype(np.float32)
    quantized = np.clip(np.round(normed / scales[:, None]), -127, 127).astype(np.int8)

    out_path.parent.mkdir(parents=True, exist_ok=True)
    count, dim = quantized.shape
    with open(out_path, "wb") as f:
        f.write(struct.pack("<4sIII", MAGIC, VERSION, count, dim))
        f.write(np.asarray(ids, dtype=np.int32).tobytes())
        f.write(scales.astype(np.float32).tobytes())
        f.write(quantized.astype(np.int8).tobytes())
    size_mb = out_path.stat().st_size / (1024 * 1024)
    print(f"Wrote {out_path} ({count} x {dim}d int8, {size_mb:.2f} MB)")


def main():
    export_vocab(MODEL_DIR / "tokenizer.json", OUT_VOCAB)
    export_onnx(MODEL_DIR, TMP_FP32_ONNX, OUT_INT8_ONNX)

    print("Building QEMB v1 index from Sahih International verses...")
    with sqlite3.connect(str(DB_PATH)) as conn:
        rows = conn.execute(
            "SELECT id, english FROM Verses ORDER BY id ASC"
        ).fetchall()
    ids = [int(r[0]) for r in rows]
    texts = [(r[1] or "").strip() for r in rows]

    tokenizer = AutoTokenizer.from_pretrained(str(MODEL_DIR))
    session = ort.InferenceSession(str(OUT_INT8_ONNX), providers=["CPUExecutionProvider"])
    emb = encode_onnx(session, tokenizer, texts, batch_size=64)
    write_qemb(OUT_EMB_PATH, ids, emb)

    # Parity check vs PyTorch SentenceTransformer
    print("\nParity check (PyTorch vs ONNX INT8):")
    st_model = SentenceTransformer(str(MODEL_DIR), device="cpu")
    test_queries = [
        "with hardship comes ease",
        "feeling anxious and overwhelmed",
        "how to treat parents",
    ]
    pt_vecs = st_model.encode(test_queries, normalize_embeddings=True)
    ox_vecs = encode_onnx(session, tokenizer, test_queries)
    for q, p, o in zip(test_queries, pt_vecs, ox_vecs):
        cos = float(np.dot(p, o))
        print(f"  cosine({q!r}) = {cos:.5f}")


if __name__ == "__main__":
    main()
