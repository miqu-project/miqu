#!/usr/bin/env python3
"""
Test the exported INT8 ONNX intent + slot model on sample commands or interactive input.

Usage:
  python test_model.py
  python test_model.py --onnx intent_model/android/model_int8.onnx "whatsapp ali saying on my way"
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np
import onnxruntime as ort
from transformers import AutoTokenizer

BASE_DIR = Path(__file__).resolve().parent
DEFAULT_MODEL_DIR = BASE_DIR / "intent_model"
DEFAULT_ONNX = DEFAULT_MODEL_DIR / "android" / "model_int8.onnx"

SAMPLE_COMMANDS = [
    "open spotify",
    "call ahmed khan",
    "whatsapp mom saying I will be home in 10 minutes",
    "turn on the flashlight",
    "play video flutter tutorial",
    "what does ephemeral mean",
    "synonyms of resilient",
    "translate good morning to arabic",
    "when does the sun set today",
    "car mode on",
    "dolphin explain quantum computing simply",
    "explain why the sky is blue",
]


def softmax(x: np.ndarray) -> np.ndarray:
    e = np.exp(x - np.max(x))
    return e / np.sum(e)


def decode_slots(words: list[str], word_ids: list[int | None], slot_pred_ids: list[int], bio_labels: list[str]) -> dict[str, str]:
    word_tags: list[str] = ["O"] * len(words)
    seen = set()
    for token_idx, word_id in enumerate(word_ids):
        if word_id is None or word_id in seen:
            continue
        seen.add(word_id)
        word_tags[word_id] = bio_labels[slot_pred_ids[token_idx]]

    slots: dict[str, list[str]] = {}
    current_type: str | None = None
    current_words: list[str] = []

    def flush():
        nonlocal current_type, current_words
        if current_type and current_words:
            slots.setdefault(current_type, []).append(" ".join(current_words))
        current_type = None
        current_words = []

    for word, tag in zip(words, word_tags):
        if tag.startswith("B-"):
            flush()
            current_type = tag[2:]
            current_words = [word]
        elif tag.startswith("I-"):
            tag_type = tag[2:]
            if current_type == tag_type:
                current_words.append(word)
            else:
                # Treat orphan I-<TYPE> as starting a new span (standard BIO hardening).
                flush()
                current_type = tag_type
                current_words = [word]
        else:
            flush()
    flush()
    return {k: " ".join(v) for k, v in slots.items()}


def predict(session: ort.InferenceSession, tokenizer, schema: dict, text: str) -> dict:
    intents = schema["intents"]
    bio_labels = schema["bio_labels"]
    required_slots = schema.get("required_slots", {})
    threshold = float(schema.get("confidence_threshold", 0.70))
    max_len = int(schema["max_len"])

    words = text.strip().split()
    enc = tokenizer(
        words,
        is_split_into_words=True,
        truncation=True,
        max_length=max_len,
        return_tensors="np",
    )
    word_ids = enc.word_ids(batch_index=0)
    intent_logits, slot_logits = session.run(
        ["intent_logits", "slot_logits"],
        {
            "input_ids": enc["input_ids"].astype(np.int64),
            "attention_mask": enc["attention_mask"].astype(np.int64),
        },
    )
    probs = softmax(intent_logits[0])
    intent_idx = int(np.argmax(probs))
    intent = intents[intent_idx]
    confidence = float(probs[intent_idx])
    slot_pred_ids = np.argmax(slot_logits[0], axis=-1).tolist()
    slots = decode_slots(words, word_ids, slot_pred_ids, bio_labels)

    missing = [s for s in required_slots.get(intent, []) if s not in slots]
    route = intent
    if confidence < threshold or missing:
        route = "CLOUD_AI (fallback)"

    return {
        "text": text,
        "intent": intent,
        "confidence": round(confidence, 4),
        "slots": slots,
        "missing_required": missing,
        "route": route,
    }


def main():
    parser = argparse.ArgumentParser(description="Test exported ONNX intent + slot model")
    parser.add_argument("--model-dir", type=Path, default=DEFAULT_MODEL_DIR)
    parser.add_argument("--onnx", type=Path, default=DEFAULT_ONNX)
    parser.add_argument("queries", nargs="*", help="Commands to test (defaults to built-in samples)")
    args = parser.parse_args()

    schema = json.loads((args.model_dir / "schema.json").read_text(encoding="utf-8"))
    tokenizer = AutoTokenizer.from_pretrained(str(args.model_dir), use_fast=True)
    session = ort.InferenceSession(str(args.onnx), providers=["CPUExecutionProvider"])

    queries = args.queries or SAMPLE_COMMANDS
    for q in queries:
        res = predict(session, tokenizer, schema, q)
        print(
            f"[{res['confidence']:.2f}] {res['intent']:14s} -> {res['route']:20s} "
            f"| slots={res['slots']} | {q!r}"
        )


if __name__ == "__main__":
    main()
