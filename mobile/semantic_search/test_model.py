#!/usr/bin/env python3
"""
Local test script for the fine-tuned Quran verse matcher model.

Usage:
  1. Interactive mode:
     ./.venv/bin/python test_model.py

  2. One-shot query mode:
     ./.venv/bin/python test_model.py "feeling anxious and overwhelmed"
"""

import sqlite3
import sys
from pathlib import Path

import numpy as np
from sentence_transformers import SentenceTransformer

TOOLS_DIR = Path(__file__).resolve().parent
MODEL_DIR = TOOLS_DIR / "quran_matcher_model"
DB_PATH = TOOLS_DIR.parent / "recitation" / "app" / "src" / "main" / "assets" / "databases" / "quran.db"
CACHE_PATH = TOOLS_DIR / "quran_matcher_embeddings.npy"


def load_verses(db_path: Path):
    with sqlite3.connect(str(db_path)) as conn:
        rows = conn.execute(
            """
            SELECT
                printf('%d:%d', surah_number, verse_number) AS reference,
                arabic,
                english
            FROM Verses
            ORDER BY surah_number, verse_number
            """
        ).fetchall()
    return [
        {"reference": r[0], "arabic": (r[1] or "").strip(), "translation": (r[2] or "").strip()}
        for r in rows
    ]


def main():
    print(f"Loading model from: {MODEL_DIR}")
    model = SentenceTransformer(str(MODEL_DIR), device="cpu")

    print(f"Loading verses from: {DB_PATH}")
    verses = load_verses(DB_PATH)
    print(f"Loaded {len(verses)} verses.")

    if CACHE_PATH.exists():
        print(f"Loading cached embeddings from: {CACHE_PATH}")
        verse_embeddings = np.load(str(CACHE_PATH))
    else:
        print("Encoding all verses on CPU (first run only, will be cached)...")
        verse_embeddings = model.encode(
            [v["translation"] for v in verses],
            batch_size=64,
            normalize_embeddings=True,
            show_progress_bar=True,
        )
        np.save(str(CACHE_PATH), verse_embeddings)
        print(f"Cached embeddings to: {CACHE_PATH}")

    def search(query: str, top_k: int = 5):
        q_emb = model.encode([query], normalize_embeddings=True)[0]
        scores = np.dot(verse_embeddings, q_emb)
        top_idx = np.argsort(scores)[::-1][:top_k]
        print(f"\nQuery: {query!r}")
        print("-" * 70)
        for rank, idx in enumerate(top_idx, start=1):
            v = verses[idx]
            print(f"{rank}. [{v['reference']}] (score: {scores[idx]:.4f})")
            print(f"   {v['translation']}")
            print(f"   {v['arabic']}")
        print()

    if len(sys.argv) > 1:
        search(" ".join(sys.argv[1:]))
        return

    sample_queries = [
        "with hardship comes ease",
        "feeling anxious and overwhelmed",
        "how to treat parents",
    ]
    for q in sample_queries:
        search(q)

    print("Interactive mode — type a query (or 'quit' to exit):")
    while True:
        try:
            query = input("> ").strip()
        except (EOFError, KeyboardInterrupt):
            print()
            break
        if not query or query.lower() in {"quit", "exit", "q"}:
            break
        search(query)


if __name__ == "__main__":
    main()
