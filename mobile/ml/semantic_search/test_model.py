#!/usr/bin/env python3
"""
Local test script for the fine-tuned Quran verse matcher model.

Usage:
  1. Interactive mode:
     ./.venv/bin/python test_model.py

  2. One-shot query mode:
     ./.venv/bin/python test_model.py "feeling anxious and overwhelmed"
"""

import json
import re
import sqlite3
import sys
from pathlib import Path

import numpy as np
from sentence_transformers import SentenceTransformer

TOOLS_DIR = Path(__file__).resolve().parent
MODEL_DIR = TOOLS_DIR / "quran_matcher_model"
DB_PATH = TOOLS_DIR.parent.parent / "recitation" / "app" / "src" / "main" / "assets" / "databases" / "quran.db"
CACHE_PATH = TOOLS_DIR / "quran_matcher_embeddings.npy"
TERMS_PATH = TOOLS_DIR / "islamic_terms.json"
KEYWORD_BOOST = 0.15
CANDIDATE_K = 100
STOPWORDS = {
    "the", "and", "for", "are", "but", "not", "you", "all", "can", "had",
    "her", "was", "one", "our", "out", "has", "him", "his", "how", "its",
    "may", "now", "see", "who", "did", "with", "from", "that", "this", "they",
    "have", "been", "will", "what", "when", "where", "which", "there", "their",
    "about", "into", "upon", "over", "does", "done", "also", "only", "very",
    "just", "like", "some", "than", "then", "them", "come", "comes", "quran",
    "verse", "ayat", "ayah", "surah",
}


def extract_keywords(query: str):
    """Extract lowercase content words (len >= 3) excluding stopwords."""
    words = re.findall(r"[a-z0-9]+", query.lower())
    seen = set()
    out = []
    for w in words:
        if len(w) >= 3 and w not in STOPWORDS and w not in seen:
            seen.add(w)
            out.append(w)
    return out


def keyword_boost(keywords, text: str) -> float:
    if not keywords or not text:
        return 0.0
    tokens = set(re.findall(r"[a-z0-9]+", text.lower()))
    matched = sum(1 for k in keywords if k in tokens)
    return KEYWORD_BOOST * (matched / len(keywords))


def damerau_levenshtein(a: str, b: str, max_dist: int) -> int:
    la, lb = len(a), len(b)
    if abs(la - lb) > max_dist:
        return max_dist + 1
    dp = [[0] * (lb + 1) for _ in range(la + 1)]
    for i in range(la + 1):
        dp[i][0] = i
    for j in range(lb + 1):
        dp[0][j] = j
    for i in range(1, la + 1):
        row_min = max_dist + 1
        ca = a[i - 1]
        for j in range(1, lb + 1):
            cb = b[j - 1]
            cost = 0 if ca == cb else 1
            val = min(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
            if i > 1 and j > 1 and ca == b[j - 2] and a[i - 2] == cb:
                val = min(val, dp[i - 2][j - 2] + 1)
            dp[i][j] = val
            if val < row_min:
                row_min = val
        if row_min > max_dist:
            return max_dist + 1
    return dp[la][lb]


def build_spell_vocab(db_path: Path, terms_path: Path):
    """Build word frequency + length-bucketed lookup from all 4 English translations + islamic_terms.json."""
    freq = {}
    with sqlite3.connect(str(db_path)) as conn:
        rows = conn.execute(
            "SELECT english, english_y, english_pickthall, english_shakir FROM Verses"
        ).fetchall()
    for row in rows:
        for text in row:
            if not text:
                continue
            for w in re.findall(r"[a-z]+", text.lower()):
                if len(w) >= 4:
                    freq[w] = freq.get(w, 0) + 1
    if terms_path.exists():
        data = json.loads(terms_path.read_text(encoding="utf-8"))
        for entry in data.get("entries", []):
            for group in (entry.get("aliases", []), entry.get("canonical", [])):
                for phrase in group:
                    for w in re.findall(r"[a-z]+", phrase.lower()):
                        if len(w) >= 4 and w not in freq:
                            freq[w] = 10
    by_len = {}
    for w in freq:
        by_len.setdefault(len(w), []).append(w)
    return freq, by_len


def correct_word(word: str, vocab_freq, vocab_by_len) -> str:
    lower = word.lower()
    length = len(lower)
    if length < 4 or lower in vocab_freq or lower in STOPWORDS:
        return word
    max_dist = 2 if length >= 7 else 1
    best = None
    best_dist = max_dist + 1
    best_same_first = False
    best_freq = -1
    first = lower[0]
    for target_len in range(length - max_dist, length + max_dist + 1):
        for cand in vocab_by_len.get(target_len, ()):
            d = damerau_levenshtein(lower, cand, min(max_dist, best_dist))
            if d > max_dist or d > best_dist:
                continue
            same_first = cand[0] == first
            f = vocab_freq.get(cand, 0)
            if (
                d < best_dist
                or (d == best_dist and same_first and not best_same_first)
                or (d == best_dist and same_first == best_same_first and f > best_freq)
            ):
                best = cand
                best_dist = d
                best_same_first = same_first
                best_freq = f
    return best if best is not None else word


def correct_query_spelling(query: str, vocab_freq, vocab_by_len) -> str:
    return re.sub(r"[a-zA-Z]+", lambda m: correct_word(m.group(0), vocab_freq, vocab_by_len), query)


def load_term_expander(terms_path: Path):
    """Build (alias_pattern, canonical_text) rules from islamic_terms.json."""
    if not terms_path.exists():
        return []
    data = json.loads(terms_path.read_text(encoding="utf-8"))
    rules = []
    for entry in data.get("entries", []):
        canon = " ".join(entry.get("canonical", [])[:2])
        aliases = sorted(entry.get("aliases", []), key=len, reverse=True)
        if canon and aliases:
            pat = re.compile(r"\b(" + "|".join(re.escape(a) for a in aliases) + r")\b", flags=re.IGNORECASE)
            rules.append((pat, canon))
    return rules


def expand_query(query: str, rules) -> str:
    additions = []
    lower_q = query.lower()
    for pat, canon in rules:
        if pat.search(query) and canon.lower() not in lower_q:
            additions.append(canon)
    return f"{query} {' '.join(additions)}" if additions else query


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

    rules = load_term_expander(TERMS_PATH)
    vocab_freq, vocab_by_len = build_spell_vocab(DB_PATH, TERMS_PATH)

    def search(query: str, top_k: int = 5):
        corrected = correct_query_spelling(query, vocab_freq, vocab_by_len)
        expanded = expand_query(corrected, rules)
        keywords = extract_keywords(corrected)
        q_emb = model.encode([expanded], normalize_embeddings=True)[0]
        raw_scores = np.dot(verse_embeddings, q_emb)
        cand_idx = np.argsort(raw_scores)[::-1][:CANDIDATE_K]
        ranked = []
        for idx in cand_idx:
            v = verses[idx]
            boost = keyword_boost(keywords, v["translation"])
            final_score = min(1.0, float(raw_scores[idx]) + boost)
            ranked.append((final_score, float(raw_scores[idx]), boost, idx))
        ranked.sort(key=lambda x: x[0], reverse=True)
        if corrected != query or expanded != corrected:
            notes = []
            if corrected != query:
                notes.append(f"corrected -> {corrected!r}")
            if expanded != corrected:
                notes.append(f"expanded -> {expanded!r}")
            print(f"\nQuery: {query!r}  ({', '.join(notes)})")
        else:
            print(f"\nQuery: {query!r}")
        print("-" * 70)
        for rank, (final_score, raw_score, boost, idx) in enumerate(ranked[:top_k], start=1):
            v = verses[idx]
            boost_note = f", +kw {boost:.2f}" if boost > 0 else ""
            print(f"{rank}. [{v['reference']}] (score: {final_score:.4f}{boost_note})")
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
