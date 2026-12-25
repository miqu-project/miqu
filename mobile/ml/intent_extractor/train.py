#!/usr/bin/env python3
"""
Fine-tune a dual-head Intent Classification + BIO Slot Tagging model
(default: google/electra-small-discriminator) for the Thalamus Android app.

Input JSONL format (one JSON object per line):
  {"intent": "WHATSAPP", "text": "whatsapp [mom](CONTACT) saying [on my way](MESSAGE)"}

Usage:
  python train.py
  python train.py --data data/seed_examples.jsonl --epochs 20 --out intent_model
"""

from __future__ import annotations

import argparse
import json
import random
import re
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn
from torch.utils.data import DataLoader, Dataset
from transformers import AutoConfig, AutoModel, AutoTokenizer, get_linear_schedule_with_warmup

BASE_DIR = Path(__file__).resolve().parent
DEFAULT_SCHEMA = BASE_DIR / "schema.json"
DEFAULT_DATA = BASE_DIR / "data" / "train_examples.jsonl"
DEFAULT_OUT = BASE_DIR / "intent_model"

SPAN_PATTERN = re.compile(r"\[([^\]]+)\]\(([A-Z0-9_]+)\)")


def set_seed(seed: int) -> None:
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)
    if torch.cuda.is_available():
        torch.cuda.manual_seed_all(seed)


def parse_annotated_text(text: str) -> tuple[list[str], list[str]]:
    """Parse inline [entity](SLOT_TYPE) markup into whitespace words and BIO tags."""
    words: list[str] = []
    tags: list[str] = []
    pos = 0
    for match in SPAN_PATTERN.finditer(text):
        prefix = text[pos : match.start()].strip()
        if prefix:
            for w in prefix.split():
                words.append(w)
                tags.append("O")
        entity_text = match.group(1).strip()
        slot_type = match.group(2).strip()
        entity_words = entity_text.split()
        for i, w in enumerate(entity_words):
            words.append(w)
            tags.append(f"B-{slot_type}" if i == 0 else f"I-{slot_type}")
        pos = match.end()
    suffix = text[pos:].strip()
    if suffix:
        for w in suffix.split():
            words.append(w)
            tags.append("O")
    return words, tags


@dataclass
class Example:
    intent: str
    words: list[str]
    tags: list[str]


def load_examples(path: Path, intent2id: dict[str, int], slot2id: dict[str, int]) -> list[Example]:
    examples: list[Example] = []
    with open(path, "r", encoding="utf-8") as f:
        for lineno, line in enumerate(f, start=1):
            line = line.strip()
            if not line:
                continue
            row = json.loads(line)
            intent = row["intent"]
            if intent not in intent2id:
                raise ValueError(f"{path}:{lineno}: unknown intent {intent!r}")
            words, tags = parse_annotated_text(row["text"])
            for t in tags:
                if t not in slot2id:
                    raise ValueError(f"{path}:{lineno}: unknown slot tag {t!r}")
            if not words:
                continue
            examples.append(Example(intent=intent, words=words, tags=tags))
    return examples


class IntentSlotDataset(Dataset):
    def __init__(
        self,
        examples: list[Example],
        tokenizer,
        intent2id: dict[str, int],
        slot2id: dict[str, int],
        max_len: int,
    ):
        self.items = []
        for ex in examples:
            enc = tokenizer(
                ex.words,
                is_split_into_words=True,
                truncation=True,
                max_length=max_len,
                padding="max_length",
                return_tensors="pt",
            )
            word_ids = enc.word_ids(batch_index=0)
            slot_labels = []
            prev_word_id = None
            for word_id in word_ids:
                if word_id is None:
                    slot_labels.append(-100)
                elif word_id != prev_word_id:
                    slot_labels.append(slot2id[ex.tags[word_id]])
                else:
                    # Only supervise the first subword token (matches standard BIO inference).
                    slot_labels.append(-100)
                prev_word_id = word_id

            self.items.append(
                {
                    "input_ids": enc["input_ids"].squeeze(0),
                    "attention_mask": enc["attention_mask"].squeeze(0),
                    "intent_label": torch.tensor(intent2id[ex.intent], dtype=torch.long),
                    "slot_labels": torch.tensor(slot_labels, dtype=torch.long),
                }
            )

    def __len__(self) -> int:
        return len(self.items)

    def __getitem__(self, idx: int) -> dict[str, torch.Tensor]:
        return self.items[idx]


class JointIntentSlotModel(nn.Module):
    def __init__(self, model_name: str, num_intents: int, num_slots: int, dropout: float = 0.1):
        super().__init__()
        self.config = AutoConfig.from_pretrained(model_name)
        self.encoder = AutoModel.from_pretrained(model_name, config=self.config)
        hidden = self.config.hidden_size
        self.dropout = nn.Dropout(dropout)
        self.intent_head = nn.Linear(hidden, num_intents)
        self.slot_head = nn.Linear(hidden, num_slots)

    def forward(self, input_ids: torch.Tensor, attention_mask: torch.Tensor):
        token_type_ids = torch.zeros_like(input_ids)
        outputs = self.encoder(
            input_ids=input_ids,
            attention_mask=attention_mask,
            token_type_ids=token_type_ids,
        )
        seq_out = self.dropout(outputs.last_hidden_state)
        cls_out = seq_out[:, 0, :]
        intent_logits = self.intent_head(cls_out)
        slot_logits = self.slot_head(seq_out)
        return intent_logits, slot_logits


def split_examples(examples: list[Example], val_ratio: float, seed: int) -> tuple[list[Example], list[Example]]:
    rng = random.Random(seed)
    by_intent: dict[str, list[Example]] = {}
    for ex in examples:
        by_intent.setdefault(ex.intent, []).append(ex)

    train_ex, val_ex = [], []
    for items in by_intent.values():
        rng.shuffle(items)
        if len(items) < 2 or val_ratio <= 0:
            train_ex.extend(items)
            continue
        n_val = max(1, int(round(len(items) * val_ratio)))
        n_val = min(n_val, len(items) - 1)
        val_ex.extend(items[:n_val])
        train_ex.extend(items[n_val:])
    rng.shuffle(train_ex)
    rng.shuffle(val_ex)
    return train_ex, val_ex


@torch.no_grad()
def evaluate(model: JointIntentSlotModel, loader: DataLoader, device: torch.device) -> tuple[float, float]:
    model.eval()
    intent_correct = 0
    intent_total = 0
    slot_correct = 0
    slot_total = 0
    for batch in loader:
        input_ids = batch["input_ids"].to(device)
        attention_mask = batch["attention_mask"].to(device)
        intent_labels = batch["intent_label"].to(device)
        slot_labels = batch["slot_labels"].to(device)

        intent_logits, slot_logits = model(input_ids, attention_mask)
        intent_preds = intent_logits.argmax(dim=-1)
        intent_correct += (intent_preds == intent_labels).sum().item()
        intent_total += intent_labels.size(0)

        slot_preds = slot_logits.argmax(dim=-1)
        mask = slot_labels != -100
        slot_correct += (slot_preds[mask] == slot_labels[mask]).sum().item()
        slot_total += mask.sum().item()

    intent_acc = intent_correct / max(1, intent_total)
    slot_acc = slot_correct / max(1, slot_total)
    return intent_acc, slot_acc


def main():
    parser = argparse.ArgumentParser(description="Train joint intent + BIO slot model")
    parser.add_argument("--schema", type=Path, default=DEFAULT_SCHEMA)
    parser.add_argument("--data", type=Path, default=DEFAULT_DATA)
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--model", type=str, default=None, help="Override schema model_name")
    parser.add_argument("--epochs", type=int, default=20)
    parser.add_argument("--batch-size", type=int, default=16)
    parser.add_argument("--lr", type=float, default=5e-5)
    parser.add_argument("--slot-loss-weight", type=float, default=1.0)
    parser.add_argument("--val-split", type=float, default=0.2)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    set_seed(args.seed)
    schema = json.loads(args.schema.read_text(encoding="utf-8"))
    model_name = args.model or schema["model_name"]
    max_len = int(schema["max_len"])
    intents: list[str] = schema["intents"]
    bio_labels: list[str] = schema["bio_labels"]

    intent2id = {name: i for i, name in enumerate(intents)}
    slot2id = {name: i for i, name in enumerate(bio_labels)}

    examples = load_examples(args.data, intent2id, slot2id)
    train_ex, val_ex = split_examples(examples, args.val_split, args.seed)
    print(f"Loaded {len(examples)} examples ({len(train_ex)} train, {len(val_ex)} val)")
    print(f"Base model: {model_name} | Intents: {len(intents)} | BIO labels: {len(bio_labels)}")

    tokenizer = AutoTokenizer.from_pretrained(model_name, use_fast=True)
    train_ds = IntentSlotDataset(train_ex, tokenizer, intent2id, slot2id, max_len)
    val_ds = IntentSlotDataset(val_ex, tokenizer, intent2id, slot2id, max_len) if val_ex else None

    train_loader = DataLoader(train_ds, batch_size=args.batch_size, shuffle=True)
    val_loader = DataLoader(val_ds, batch_size=args.batch_size) if val_ds else None

    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    print(f"Device: {device}")

    model = JointIntentSlotModel(model_name, len(intents), len(bio_labels)).to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=args.lr, weight_decay=0.01)
    total_steps = len(train_loader) * args.epochs
    scheduler = get_linear_schedule_with_warmup(
        optimizer,
        num_warmup_steps=int(0.1 * total_steps),
        num_training_steps=total_steps,
    )
    intent_loss_fn = nn.CrossEntropyLoss()
    slot_loss_fn = nn.CrossEntropyLoss(ignore_index=-100)

    best_score = -1.0
    args.out.mkdir(parents=True, exist_ok=True)
    best_ckpt = args.out / "joint_model.pt"

    for epoch in range(1, args.epochs + 1):
        model.train()
        total_loss = 0.0
        for batch in train_loader:
            optimizer.zero_grad()
            input_ids = batch["input_ids"].to(device)
            attention_mask = batch["attention_mask"].to(device)
            intent_labels = batch["intent_label"].to(device)
            slot_labels = batch["slot_labels"].to(device)

            intent_logits, slot_logits = model(input_ids, attention_mask)
            loss_i = intent_loss_fn(intent_logits, intent_labels)
            loss_s = slot_loss_fn(slot_logits.view(-1, len(bio_labels)), slot_labels.view(-1))
            loss = loss_i + args.slot_loss_weight * loss_s
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            scheduler.step()
            total_loss += loss.item()

        avg_loss = total_loss / max(1, len(train_loader))
        if val_loader:
            val_i, val_s = evaluate(model, val_loader, device)
            score = 0.5 * (val_i + val_s)
            print(f"Epoch {epoch:02d}/{args.epochs} | loss={avg_loss:.4f} | val_intent={val_i:.3f} | val_slot={val_s:.3f}")
            if score >= best_score:
                best_score = score
                torch.save(model.state_dict(), best_ckpt)
        else:
            print(f"Epoch {epoch:02d}/{args.epochs} | loss={avg_loss:.4f}")
            torch.save(model.state_dict(), best_ckpt)

    tokenizer.save_pretrained(str(args.out))
    saved_schema = dict(schema)
    saved_schema["model_name"] = model_name
    (args.out / "schema.json").write_text(json.dumps(saved_schema, indent=2) + "\n", encoding="utf-8")
    print(f"\nSaved checkpoint, tokenizer, and schema.json to {args.out}")


if __name__ == "__main__":
    main()
