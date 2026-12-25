#!/usr/bin/env python3
"""
Export the fine-tuned JointIntentSlotModel for the Thalamus Android app:
  1. Exports ONNX (float32 -> dynamic int8 quantized model_int8.onnx)
  2. Writes vocab.txt from tokenizer.json for pure-Java WordPiece tokenization
  3. Copies schema.json (intents, bio_labels, required_slots, confidence_threshold)
  4. Verifies PyTorch vs. ONNX INT8 parity

Usage:
  python export_for_android.py
  python export_for_android.py --deploy   # writes to thalamus/app/src/main/assets/intent_model/
"""

from __future__ import annotations

import argparse
import json
import shutil
from pathlib import Path

import numpy as np
import onnxruntime as ort
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic
from transformers import AutoTokenizer

from train import JointIntentSlotModel

BASE_DIR = Path(__file__).resolve().parent
DEFAULT_MODEL_DIR = BASE_DIR / "intent_model"
DEFAULT_OUT_DIR = DEFAULT_MODEL_DIR / "android"
THALAMUS_ASSETS_DIR = (
    BASE_DIR.parent.parent / "thalamus" / "app" / "src" / "main" / "assets" / "model"
)


def export_vocab(tokenizer_json_path: Path, out_vocab_path: Path) -> None:
    data = json.loads(tokenizer_json_path.read_text(encoding="utf-8"))
    vocab_map = data["model"]["vocab"]
    ordered = [None] * len(vocab_map)
    for token, idx in vocab_map.items():
        ordered[int(idx)] = token
    assert all(t is not None for t in ordered), "Vocab has missing token IDs"
    out_vocab_path.parent.mkdir(parents=True, exist_ok=True)
    out_vocab_path.write_text("\n".join(ordered) + "\n", encoding="utf-8")
    print(f"Wrote {out_vocab_path} ({len(ordered)} tokens)")


def export_onnx(model: JointIntentSlotModel, fp32_path: Path, int8_path: Path) -> None:
    model.eval()
    dummy_ids = torch.ones((1, 16), dtype=torch.long)
    dummy_mask = torch.ones((1, 16), dtype=torch.long)

    print(f"Exporting FP32 ONNX -> {fp32_path}")
    torch.onnx.export(
        model,
        (dummy_ids, dummy_mask),
        str(fp32_path),
        input_names=["input_ids", "attention_mask"],
        output_names=["intent_logits", "slot_logits"],
        dynamic_axes={
            "input_ids": {0: "batch", 1: "seq"},
            "attention_mask": {0: "batch", 1: "seq"},
            "intent_logits": {0: "batch"},
            "slot_logits": {0: "batch", 1: "seq"},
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


def parity_check(
    model: JointIntentSlotModel,
    int8_path: Path,
    tokenizer,
    schema: dict,
) -> None:
    intents = schema["intents"]
    max_len = int(schema["max_len"])
    session = ort.InferenceSession(str(int8_path), providers=["CPUExecutionProvider"])
    test_queries = [
        "open spotify",
        "whatsapp mom saying I am reaching in 5 minutes",
        "turn on the flashlight",
        "translate good morning to arabic",
    ]
    print("\nParity check (PyTorch FP32 vs ONNX INT8):")
    model.eval()
    for q in test_queries:
        enc = tokenizer(q, truncation=True, max_length=max_len, return_tensors="pt")
        with torch.no_grad():
            pt_i, pt_s = model(enc["input_ids"], enc["attention_mask"])
        ox_i, ox_s = session.run(
            ["intent_logits", "slot_logits"],
            {
                "input_ids": enc["input_ids"].numpy().astype(np.int64),
                "attention_mask": enc["attention_mask"].numpy().astype(np.int64),
            },
        )
        pt_intent = intents[int(pt_i.argmax(dim=-1).item())]
        ox_intent = intents[int(ox_i.argmax(axis=-1)[0])]
        max_i_diff = float(np.max(np.abs(pt_i.numpy() - ox_i)))
        max_s_diff = float(np.max(np.abs(pt_s.numpy() - ox_s)))
        print(
            f"  {q!r}: pt={pt_intent} ox={ox_intent} "
            f"(max_diff intent={max_i_diff:.4f}, slot={max_s_diff:.4f})"
        )


def main():
    parser = argparse.ArgumentParser(description="Export joint intent+slot model to INT8 ONNX")
    parser.add_argument("--model-dir", type=Path, default=DEFAULT_MODEL_DIR)
    parser.add_argument("--out-dir", type=Path, default=None)
    parser.add_argument("--deploy", action="store_true", help=f"Write directly to {THALAMUS_ASSETS_DIR}")
    args = parser.parse_args()

    out_dir = args.out_dir or (THALAMUS_ASSETS_DIR if args.deploy else DEFAULT_OUT_DIR)
    schema_path = args.model_dir / "schema.json"
    ckpt_path = args.model_dir / "joint_model.pt"
    schema = json.loads(schema_path.read_text(encoding="utf-8"))

    model = JointIntentSlotModel(
        schema["model_name"],
        num_intents=len(schema["intents"]),
        num_slots=len(schema["bio_labels"]),
    )
    state = torch.load(ckpt_path, map_location="cpu", weights_only=True)
    model.load_state_dict(state)

    out_dir.mkdir(parents=True, exist_ok=True)
    export_vocab(args.model_dir / "tokenizer.json", out_dir / "vocab.txt")
    shutil.copy2(schema_path, out_dir / "schema.json")

    tmp_fp32 = BASE_DIR / "_intent_fp32.onnx"
    int8_path = out_dir / "model_int8.onnx"
    export_onnx(model, tmp_fp32, int8_path)

    tokenizer = AutoTokenizer.from_pretrained(str(args.model_dir), use_fast=True)
    parity_check(model, int8_path, tokenizer, schema)
    print(f"\nAndroid bundle ready in {out_dir}")


if __name__ == "__main__":
    main()
