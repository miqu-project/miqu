"""Local CPU Round 3 trainer for Quran Verse Matcher (all-MiniLM-L6-v2).

Starts fresh from Round 1 (quran_matcher_model.zip) and trains on:
  1. quran.db (Yusuf Ali <-> Sahih International)
  2. roots.db word-by-word English glosses
  3. roots.db + dictionary.md (joined by Arabic root)
  4. English Tafsir (Maarif-ul-Quran + Ibn Kathir, Arabic & TODO stripped)
  5. islamic_terms.json (ALL aliases included)
  6. query_pairs.csv (train split) + focused hard-negative triplets

Uses only stdlib + numpy/torch/sentence-transformers already in .venv.
"""

from __future__ import annotations

import csv
import json
import os
import random
import re
import shutil
import sqlite3
import time
import zipfile
from collections import defaultdict
from pathlib import Path

import numpy as np
import torch
from sentence_transformers import InputExample, SentenceTransformer, losses
from torch.utils.data import DataLoader

os.environ["WANDB_DISABLED"] = "true"
os.environ["TOKENIZERS_PARALLELISM"] = "false"

BASE_DIR = Path(__file__).resolve().parent
ASSETS_DIR = BASE_DIR.parent / "recitation" / "app" / "src" / "main" / "assets"

DB_PATH = ASSETS_DIR / "databases" / "quran.db"
ROOTS_PATH = ASSETS_DIR / "databases" / "roots.db"
DICT_PATH = ASSETS_DIR / "metadata" / "dictionary.md"
MAARIF_PATH = ASSETS_DIR / "tafsir" / "tafsir_en_maarif_ul_quran.md"
IBNK_PATH = ASSETS_DIR / "tafsir" / "tafsir_en_ibne_katheer.md"

BASE_MODEL_ZIP = BASE_DIR / "quran_matcher_model.zip"
TERMS_JSON_PATH = BASE_DIR / "islamic_terms.json"
QUERIES_CSV_PATH = BASE_DIR / "query_pairs.csv"

EXTRACT_DIR = BASE_DIR / "_round1_extract_tmp"
OUTPUT_DIR = BASE_DIR / "quran_matcher_model_v3"
OUTPUT_ZIP = BASE_DIR / "quran_matcher_model_v3.zip"

ARABIC_RE = re.compile(r"[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\uFB50-\uFDFF\uFE70-\uFEFF]+")
SPACE_RE = re.compile(r"\s+")


def clean_english(text: str) -> str:
    text = ARABIC_RE.sub(" ", text)
    text = re.sub(r"\(\s*[,.;:–—-]*\s*\)", " ", text)
    text = re.sub(r"\[\s*\]", " ", text)
    text = re.sub(r"[`*_\\]", "", text)
    text = text.replace("\u200c", "").replace("\u200d", "")
    return SPACE_RE.sub(" ", text).strip()


def load_verses():
    with sqlite3.connect(DB_PATH) as conn:
        rows = conn.execute(
            """
            SELECT
                id,
                printf('%d:%d', surah_number, verse_number) AS reference,
                english,
                english_y
            FROM Verses
            ORDER BY surah_number, verse_number
            """
        ).fetchall()
    verses = [
        {
            "id": int(r[0]),
            "reference": r[1],
            "translation": (r[2] or "").strip(),
            "translation_alt": (r[3] or "").strip(),
        }
        for r in rows
    ]
    # Reproducible 90/10 split matching pandas sample(frac=1, random_state=42) closely
    # We use numpy RandomState(42).permutation so it's deterministic and zero-overlap.
    rng = np.random.RandomState(42)
    perm = rng.permutation(len(verses))
    split_idx = int(len(verses) * 0.9)
    train_verses = [verses[i] for i in perm[:split_idx]]
    test_verses = [verses[i] for i in perm[split_idx:]]
    return verses, train_verses, test_verses


def evaluate_recall(model: SentenceTransformer, all_verses, exam_verses, label: str):
    t0 = time.time()
    all_texts = [v["translation"] for v in all_verses]
    all_embs = model.encode(all_texts, batch_size=64, normalize_embeddings=True, show_progress_bar=False)
    q_texts = [v["translation_alt"] for v in exam_verses]
    q_embs = model.encode(q_texts, batch_size=64, normalize_embeddings=True, show_progress_bar=False)
    scores = np.matmul(q_embs, all_embs.T)
    ref_to_idx = {v["reference"]: i for i, v in enumerate(all_verses)}
    h1 = h5 = 0
    for i, v in enumerate(exam_verses):
        tidx = ref_to_idx[v["reference"]]
        top5 = np.argsort(scores[i])[::-1][:5]
        h1 += int(top5[0] == tidx)
        h5 += int(tidx in top5)
    r1 = h1 / len(exam_verses) * 100
    r5 = h5 / len(exam_verses) * 100
    print(f"{label} -> Recall@1: {r1:.2f}% | Recall@5: {r5:.2f}% ({len(exam_verses)} verses, {time.time()-t0:.1f}s)", flush=True)
    return r1, r5, all_embs


def evaluate_queries(model: SentenceTransformer, all_verses, all_embs, eval_rows, label: str):
    refs = [v["reference"] for v in all_verses]
    ref_to_idx = {r: i for i, r in enumerate(refs)}
    q_embs = model.encode([r["query"] for r in eval_rows], batch_size=32, normalize_embeddings=True, show_progress_bar=False)
    scores = np.matmul(q_embs, all_embs.T)
    h1 = h5 = 0
    print(f"\n{label} ({len(eval_rows)} held-out queries):", flush=True)
    for i, r in enumerate(eval_rows):
        tidx = ref_to_idx[r["reference"]]
        top5 = np.argsort(scores[i])[::-1][:5]
        rank = int(np.where(top5 == tidx)[0][0]) + 1 if tidx in top5 else -1
        h1 += int(top5[0] == tidx)
        h5 += int(tidx in top5)
        status = f"#{rank}" if rank != -1 else "miss"
        print(f"  [{status:>4}] '{r['query']}' -> expected {r['reference']} (top1: {refs[top5[0]]}, {scores[i, top5[0]]:.3f})", flush=True)
    r1 = h1 / len(eval_rows) * 100
    r5 = h5 / len(eval_rows) * 100
    print(f"  Summary -> Recall@1: {r1:.1f}% | Recall@5: {r5:.1f}%", flush=True)
    return r1, r5


def show_spot_checks(model: SentenceTransformer, all_verses, all_embs, queries):
    print("\nSpot checks:", flush=True)
    for q in queries:
        qe = model.encode([q], normalize_embeddings=True)[0]
        sc = np.dot(all_embs, qe)
        top3 = np.argsort(sc)[::-1][:3]
        hits = " | ".join(
            f"[{all_verses[idx]['reference']}] ({sc[idx]:.3f}) {all_verses[idx]['translation'][:48]}"
            for idx in top3
        )
        print(f"  '{q}' -> {hits}", flush=True)


def parse_tafsir(path: Path, train_ids: set[int], id_to_verse: dict[int, str], max_per_verse: int = 1):
    chunks = []
    cur_id, buf = None, []

    def flush():
        if cur_id is None or cur_id not in train_ids or not buf:
            return
        joined = "\n".join(buf)
        if "TODO" in joined.upper() and len(joined) < 120:
            return
        vt = id_to_verse.get(cur_id, "")
        if not vt:
            return
        added = 0
        for para in joined.split("\n\n"):
            p = clean_english(para)
            if p.startswith("<!--") or p.upper().startswith("TODO") or len(p) < 85:
                continue
            chunks.append(InputExample(texts=[p[:380], vt]))
            added += 1
            if added >= max_per_verse:
                break

    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            s = line.strip()
            m = re.match(r"^#\s+(\d+)\s*$", s)
            if m:
                flush()
                cur_id, buf = int(m.group(1)), []
            elif not s.startswith("<!--") and not s.startswith("-->"):
                buf.append(s)
        flush()
    return chunks


def main():
    random.seed(42)
    torch.set_num_threads(os.cpu_count() or 4)
    start_all = time.time()

    print(f"Loading Quran verses from {DB_PATH}...", flush=True)
    all_verses, train_verses, test_verses = load_verses()
    id_to_verse = {v["id"]: v["translation"] for v in all_verses}
    ref_to_verse = {v["reference"]: v["translation"] for v in all_verses}
    train_ids = {v["id"] for v in train_verses}
    train_refs = {v["reference"] for v in train_verses}

    with open(QUERIES_CSV_PATH, encoding="utf-8") as f:
        all_qrows = [
            {k: v.strip() for k, v in r.items()}
            for r in csv.DictReader(f)
        ]
    eval_rows = [r for r in all_qrows if r["split"].lower() == "eval"]
    train_qrows = [r for r in all_qrows if r["split"].lower() != "eval"]

    # Extract Round 1 model cleanly
    if EXTRACT_DIR.exists():
        shutil.rmtree(EXTRACT_DIR)
    EXTRACT_DIR.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(BASE_MODEL_ZIP, "r") as zf:
        zf.extractall(EXTRACT_DIR)

    model_dir = None
    for root, _, files in os.walk(EXTRACT_DIR):
        if "modules.json" in files:
            model_dir = root
            break
    assert model_dir is not None, f"modules.json not found in {BASE_MODEL_ZIP}"

    print(f"Loading Round 1 model from {model_dir} (CPU, {torch.get_num_threads()} threads)...", flush=True)
    model = SentenceTransformer(model_dir, device="cpu")
    model.max_seq_length = 128  # ~2x faster on CPU while fitting all queries & verses cleanly

    spots = [
        "Holy Spirit", "Gibreel", "Jibreel", "Gabriel",
        "Isa", "Musa", "riba", "namaz",
        "with hardship comes ease", "feeling anxious and overwhelmed",
    ]

    before_r1, before_r5, before_embs = evaluate_recall(model, all_verses, test_verses, "BEFORE Round 3 (624 verses)")
    before_qr1, before_qr5 = evaluate_queries(model, all_verses, before_embs, eval_rows, "BEFORE Round 3 Query Eval")
    show_spot_checks(model, all_verses, before_embs, spots)

    # Build CPU-friendly balanced Round 3 dataset
    print("\nBuilding Round 3 training dataset...", flush=True)

    # 1) Yusuf Ali <-> Sahih International (replay sample to preserve Round 1 score)
    yusuf_pool = [InputExample(texts=[v["translation_alt"], v["translation"]]) for v in train_verses]
    random.shuffle(yusuf_pool)
    yusuf_examples = yusuf_pool[:2400]

    # 2) roots.db word-by-word English glosses & root index
    wbw_by_ref = defaultdict(list)
    root_to_refs = defaultdict(set)
    with sqlite3.connect(ROOTS_PATH) as conn:
        for ref, eng, root in conn.execute(
            'SELECT "surah:verse", english, root FROM roots ORDER BY surah, verse, position'
        ):
            if ref not in train_refs:
                continue
            if eng and eng.strip():
                wbw_by_ref[ref].append(eng.strip())
            if root and root.strip():
                root_to_refs[root.strip()].add(ref)

    wbw_pool = [
        InputExample(texts=[clean_english(" ".join(words)), ref_to_verse[ref]])
        for ref, words in wbw_by_ref.items()
        if len(words) >= 3 and ref in ref_to_verse
    ]
    random.shuffle(wbw_pool)
    wbw_examples = wbw_pool[:1500]

    # 3) dictionary.md joined with roots.db by Arabic root
    dict_entries = []
    cur_root, cur_meanings, cur_translits = None, [], []
    with open(DICT_PATH, "r", encoding="utf-8") as f:
        for raw in f:
            line = raw.strip()
            if line.startswith("# "):
                if cur_root and cur_meanings:
                    dict_entries.append((cur_root, " ".join(cur_meanings), cur_translits))
                cur_root, cur_meanings, cur_translits = line[2:].strip(), [], []
            elif line.startswith("-"):
                t = line.lstrip("-").strip()
                if t:
                    cur_translits.append(t)
            elif line:
                cur_meanings.append(line)
        if cur_root and cur_meanings:
            dict_entries.append((cur_root, " ".join(cur_meanings), cur_translits))

    root_dict_pool = []
    for root, meaning, translits in dict_entries:
        refs = list(root_to_refs.get(root, ()))
        if not refs or len(refs) > 200:
            continue
        sampled_refs = random.sample(refs, min(len(refs), 2))
        short_meaning = clean_english(meaning)[:180]
        for ref in sampled_refs:
            if len(short_meaning) >= 12:
                root_dict_pool.append(InputExample(texts=[short_meaning, ref_to_verse[ref]]))
            for tr in translits[:1]:
                tr_clean = re.sub(r"\(.*?\)", "", tr).strip()
                if 3 <= len(tr_clean) <= 25 and tr_clean.isascii():
                    root_dict_pool.append(InputExample(texts=[f"Quran {tr_clean}: {short_meaning[:80]}", ref_to_verse[ref]]))
    random.shuffle(root_dict_pool)
    root_dict_examples = root_dict_pool[:1800]

    # 4) English Tafsir (Maarif-ul-Quran + Ibn Kathir), skipping TODO & Arabic
    maarif_chunks = parse_tafsir(MAARIF_PATH, train_ids, id_to_verse, max_per_verse=1)
    ibnk_chunks = parse_tafsir(IBNK_PATH, train_ids, id_to_verse, max_per_verse=1)
    tafsir_pool = maarif_chunks + ibnk_chunks
    random.shuffle(tafsir_pool)
    tafsir_examples = tafsir_pool[:2000]

    # 5) islamic_terms.json — ALL aliases included
    with open(TERMS_JSON_PATH, "r", encoding="utf-8") as f:
        terms_data = json.load(f)
    term_examples = []
    for entry in terms_data["entries"]:
        canonicals = entry["canonical"]
        aliases = entry["aliases"]
        pattern = re.compile(r"\b(" + "|".join(re.escape(c) for c in canonicals) + r")\b", flags=re.IGNORECASE)
        matched = [v for v in train_verses if pattern.search(v["translation"])]
        if not matched:
            continue
        sampled = random.sample(matched, min(len(matched), 10))
        for v in sampled:
            for alias in aliases:
                prompt = random.choice([alias, f"verses about {alias}", f"Quran {alias}"])
                term_examples.append(InputExample(texts=[prompt, v["translation"]]))
                swapped = pattern.sub(alias, v["translation"], count=1)
                if swapped != v["translation"]:
                    term_examples.append(InputExample(texts=[swapped, v["translation"]]))

    # 6) query_pairs.csv (train split, repeated x4)
    query_examples = []
    for r in train_qrows:
        vt = ref_to_verse.get(r["reference"])
        if vt:
            for _ in range(4):
                query_examples.append(InputExample(texts=[r["query"], vt]))

    # 7) Hard-negative triplets (Stage B polish)
    hn_triplets = [
        InputExample(texts=["riba", ref_to_verse["2:275"], ref_to_verse["86:7"]]),
        InputExample(texts=["riba interest usury", ref_to_verse["2:278"], ref_to_verse["86:7"]]),
        InputExample(texts=["why is riba forbidden", ref_to_verse["2:275"], ref_to_verse["86:7"]]),
        InputExample(texts=["Jibreel", ref_to_verse["2:97"], ref_to_verse["2:249"]]),
        InputExample(texts=["Gibreel", ref_to_verse["2:97"], ref_to_verse["26:95"]]),
        InputExample(texts=["Isa", ref_to_verse["3:45"], ref_to_verse["12:99"]]),
        InputExample(texts=["Prophet Isa son of Mary", ref_to_verse["19:30"], ref_to_verse["12:51"]]),
        InputExample(texts=["Holy Spirit", ref_to_verse["2:87"], ref_to_verse["20:30"]]),
        InputExample(texts=["Holy Spirit pure spirit", ref_to_verse["16:102"], ref_to_verse["20:30"]]),
    ] * 4

    pair_examples = yusuf_examples + wbw_examples + root_dict_examples + tafsir_examples + term_examples + query_examples
    random.shuffle(pair_examples)

    print(f"  Yusuf Ali replay:    {len(yusuf_examples)}", flush=True)
    print(f"  Word-by-word gloss:  {len(wbw_examples)}", flush=True)
    print(f"  Roots + dictionary:  {len(root_dict_examples)} (pool {len(root_dict_pool)})", flush=True)
    print(f"  Tafsir chunks:       {len(tafsir_examples)} (Maarif={len(maarif_chunks)}, IbnKathir={len(ibnk_chunks)})", flush=True)
    print(f"  Islamic terms (all): {len(term_examples)}", flush=True)
    print(f"  Query pairs (x4):    {len(query_examples)}", flush=True)
    print(f"  TOTAL Stage A pairs: {len(pair_examples)}", flush=True)
    print(f"  TOTAL Stage B HN:    {len(hn_triplets)}", flush=True)

    train_loss = losses.MultipleNegativesRankingLoss(model)

    t_train = time.time()
    batch_size = 32
    pair_loader = DataLoader(pair_examples, shuffle=True, batch_size=batch_size)
    warmup = max(15, int(len(pair_loader) * 0.1))
    print(f"\nStage A training: {len(pair_loader)} steps, 1 epoch, lr=2e-5, warmup={warmup}...", flush=True)
    model.fit(
        train_objectives=[(pair_loader, train_loss)],
        epochs=1,
        warmup_steps=warmup,
        optimizer_params={"lr": 2e-5},
        show_progress_bar=False,
    )
    print(f"Stage A finished in {(time.time()-t_train)/60:.1f} min.", flush=True)

    t_hn = time.time()
    hn_loader = DataLoader(hn_triplets, shuffle=True, batch_size=12)
    print(f"Stage B hard-negative polish: {len(hn_loader)} steps, 1 epoch, lr=1e-5...", flush=True)
    model.fit(
        train_objectives=[(hn_loader, train_loss)],
        epochs=1,
        warmup_steps=2,
        optimizer_params={"lr": 1e-5},
        show_progress_bar=False,
    )
    print(f"Stage B finished in {time.time()-t_hn:.1f}s.", flush=True)

    if OUTPUT_DIR.exists():
        shutil.rmtree(OUTPUT_DIR)
    model.save(str(OUTPUT_DIR))
    print(f"\nSaved Round 3 model to {OUTPUT_DIR}", flush=True)

    if OUTPUT_ZIP.exists():
        OUTPUT_ZIP.unlink()
    shutil.make_archive(str(OUTPUT_ZIP.with_suffix("")), "zip", root_dir=str(BASE_DIR), base_dir=OUTPUT_DIR.name)
    print(f"Zipped to {OUTPUT_ZIP} ({OUTPUT_ZIP.stat().st_size/(1024*1024):.2f} MB)", flush=True)

    # Restore default seq length for evaluation
    model.max_seq_length = 256
    after_r1, after_r5, after_embs = evaluate_recall(model, all_verses, test_verses, "AFTER  Round 3 (624 verses)")
    print(f"624-verse change -> Recall@1: {after_r1 - before_r1:+.2f}% | Recall@5: {after_r5 - before_r5:+.2f}%", flush=True)
    after_qr1, after_qr5 = evaluate_queries(model, all_verses, after_embs, eval_rows, "AFTER Round 3 Query Eval")
    print(f"Query eval change -> Recall@1: {after_qr1 - before_qr1:+.1f}% | Recall@5: {after_qr5 - before_qr5:+.1f}%", flush=True)
    show_spot_checks(model, all_verses, after_embs, spots)

    # Cleanup temp extract folder
    if EXTRACT_DIR.exists():
        shutil.rmtree(EXTRACT_DIR)

    print(f"\nALL DONE in {(time.time()-start_all)/60:.1f} min!", flush=True)


if __name__ == "__main__":
    main()
