# Thalamus Intent Extractor

On-device **joint intent classification + BIO slot tagging** model for the Thalamus Android app, built with `google/electra-small-discriminator` (~14 MB INT8 ONNX) and WordPiece (`vocab.txt`) matching Recitation's pure-Java tokenizer pattern.

## Pattern (mirrors `semantic_search` ↔ `recitation`)

- `schema.json` is the **single source of truth** shared between Python training/export and the Android app (`intents`, `bio_labels`, `required_slots`, `confidence_threshold`, `max_len`).
- `export_for_android.py --deploy` writes directly into `thalamus/app/src/main/assets/model/`:
  - `model_int8.onnx`
  - `vocab.txt`
  - `schema.json`

## Quick Start

Uses the shared Python environment at `../.venv/bin/python` (already has `torch`, `transformers`, `onnxruntime`, `onnx`, `numpy`).

```bash
cd /home/anisur/miqu-project/miqu/mobile/ml/intent_extractor
PY=../.venv/bin/python

# 1. Regenerate dataset (already generated in data/train_examples.jsonl)
$PY generate_dataset.py

# 2. Fine-tune ELECTRA dual-head model
$PY train.py --epochs 12

# 3. Export INT8 ONNX + vocab.txt + schema.json
$PY export_for_android.py

# 4. Test predictions & confidence-gated routing
$PY test_model.py

# 5. Deploy to thalamus/app/src/main/assets/model/
$PY export_for_android.py --deploy
```
