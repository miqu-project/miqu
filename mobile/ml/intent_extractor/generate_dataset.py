#!/usr/bin/env python3
"""
Generate a balanced, realistic JSONL training dataset for Thalamus intent + BIO slot tagging.
Combines hand-crafted seed_examples.jsonl with diverse templated phrasings, polite prefixes,
voice-transcription variations, and ambiguous CLOUD_AI / OLLAMA queries.

Usage:
  python generate_dataset.py
  python generate_dataset.py --out data/train_examples.jsonl --seed 42
"""

from __future__ import annotations

import argparse
import json
import random
import re
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent
SCHEMA_PATH = BASE_DIR / "schema.json"
SEED_PATH = BASE_DIR / "data" / "seed_examples.jsonl"
DEFAULT_OUT = BASE_DIR / "data" / "train_examples.jsonl"

APPS = [
    "spotify", "youtube", "whatsapp", "telegram", "camera", "chrome",
    "google maps", "maps", "settings", "gmail", "calculator", "calendar",
    "clock", "gallery", "photos", "notes", "play store", "phone", "contacts",
    "messages", "termux", "recitation", "miqu news", "brave", "firefox",
    "instagram", "reddit", "github", "obsidian", "vlc", "files",
]

CONTACTS = [
    "mom", "dad", "ami", "abu", "brother", "sister", "wife", "husband",
    "ali", "ahmed", "ahmed khan", "sara", "ayesha", "zain", "umar", "usman",
    "fatima", "rahul", "priya", "john", "alex", "dr. sharma", "boss",
    "bilal", "hamza", "yusuf", "hassan", "hussain", "maryam", "noor",
]

MESSAGES = [
    "I will be home in 10 minutes",
    "reached safely",
    "call me when you are free",
    "on my way",
    "running 15 minutes late",
    "can we meet at 5pm",
    "the meeting is moved to 4pm",
    "did you eat dinner",
    "please bring milk",
    "are you free tonight",
    "ok got it thanks",
    "I am outside",
    "send me the location",
    "talk to you later",
    "happy birthday",
    "check your email",
    "almost there",
    "dont forget the keys",
    "see you tomorrow morning",
    "I need the pdf file",
]

MEDIA_QUERIES = [
    "surah rahman", "surah mulk", "surah yaseen", "surah kahf",
    "lofi beats", "rain sounds", "ambient music", "jazz classics",
    "pink floyd", "radiohead", "nasheed", "quran recitation",
    "flutter tutorial", "python crash course", "cooking pasta",
    "latest tech news", "android compose guide", "workout playlist",
    "relaxing piano", "acoustic guitar", "morning nasheeds",
    "documentary on space", "podcast about history", "coldplay",
]

WORDS = [
    "ephemeral", "ubiquitous", "pragmatic", "resilient", "serendipity",
    "ambiguous", "benevolent", "candid", "diligent", "eloquent",
    "fast", "happy", "bright", "strong", "calm", "brave", "clever",
    "generous", "humble", "lucid", "melancholy", "nostalgia", "obscure",
    "paradigm", "quixotic", "sincere", "tenacious", "vivid", "zealous",
]

TRANSLATE_PHRASES = [
    "good morning", "thank you", "where is the station", "how are you",
    "good night", "please help me", "excuse me", "how much is this",
    "i am sorry", "nice to meet you", "see you soon", "i love this",
    "what is your name", "open the door", "peace be upon you",
    "good afternoon", "water please", "where is the bathroom",
    "call a doctor", "i am lost", "bon voyage", "bonjour", "shukran",
]

LANGUAGES = [
    "arabic", "french", "spanish", "urdu", "hindi", "bengali", "turkish",
    "german", "japanese", "chinese", "korean", "italian", "russian",
    "portuguese", "malay", "indonesian", "persian", "english",
]

TERMUX_CMDS = [
    "ls -la", "git status", "git pull", "pwd", "df -h", "top", "htop",
    "python3 script.py", "backup", "update", "whoami", "cat notes.txt",
    "ping google.com", "ip addr", "uname -a", "mkdir test",
]

OLLAMA_PROMPTS = [
    "explain quantum entanglement simply",
    "write a haiku about rain",
    "summarize this concept for me",
    "give me a bash one liner to find large files",
    "what is the difference between tcp and udp",
    "brainstorm five app names",
    "explain recursion like i am ten",
    "help me debug a null pointer exception",
    "write a short poem about mountains",
    "list pros and cons of sqlite",
]

CLOUD_AI_PROMPTS = [
    "explain why the sky is blue",
    "write an email declining a meeting politely",
    "what is the capital of japan",
    "compare kotlin and java for android development",
    "give me three healthy dinner ideas",
    "how does photosynthesis work",
    "who wrote crime and punishment",
    "plan a two day trip to istanbul",
    "why do we dream",
    "summarize the plot of dune",
    "what is the speed of light",
    "give me tips to sleep better",
    "how do i make cold brew coffee",
    "explain inflation in simple terms",
    "what is the best way to learn arabic",
    "can you proofread this sentence",
    "tell me a fun fact about space",
    "what should i cook with chicken and rice",
    "how many planets are in the solar system",
    "why is the ocean salty",
]

PREFIXES = ["", "", "", "", "please ", "can you ", "could you ", "hey ", "thalamus "]
SUFFIXES = ["", "", "", "", " please", " now", " for me"]


def wrap(text: str, rng: random.Random) -> str:
    p = rng.choice(PREFIXES)
    s = rng.choice(SUFFIXES)
    return f"{p}{text}{s}".strip()


def build_examples(rng: random.Random) -> list[dict]:
    items: list[dict] = []

    def add(intent: str, text: str):
        items.append({"intent": intent, "text": text})

    # Seed examples first
    if SEED_PATH.exists():
        for line in SEED_PATH.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line:
                items.append(json.loads(line))

    # OPEN_APP
    open_templates = [
        "open [{a}](APP_NAME)",
        "launch [{a}](APP_NAME)",
        "start [{a}](APP_NAME)",
        "switch to [{a}](APP_NAME)",
        "pull up [{a}](APP_NAME)",
        "open app [{a}](APP_NAME)",
        "run [{a}](APP_NAME)",
        "go to [{a}](APP_NAME)",
    ]
    for _ in range(90):
        t = rng.choice(open_templates).format(a=rng.choice(APPS))
        add("OPEN_APP", wrap(t, rng))

    # CALL
    call_templates = [
        "call [{c}](CONTACT)",
        "dial [{c}](CONTACT)",
        "ring [{c}](CONTACT)",
        "phone [{c}](CONTACT)",
        "make a call to [{c}](CONTACT)",
        "give [{c}](CONTACT) a call",
        "get [{c}](CONTACT) on the phone",
    ]
    for _ in range(90):
        t = rng.choice(call_templates).format(c=rng.choice(CONTACTS))
        add("CALL", wrap(t, rng))

    # WHATSAPP
    wa_templates = [
        "whatsapp [{c}](CONTACT) saying [{m}](MESSAGE)",
        "whatsapp to [{c}](CONTACT) saying [{m}](MESSAGE)",
        "send a whatsapp message to [{c}](CONTACT) that [{m}](MESSAGE)",
        "send whatsapp to [{c}](CONTACT) [{m}](MESSAGE)",
        "message [{c}](CONTACT) on whatsapp [{m}](MESSAGE)",
        "tell [{c}](CONTACT) on whatsapp [{m}](MESSAGE)",
        "msg [{c}](CONTACT) on whatsapp saying [{m}](MESSAGE)",
        "text [{c}](CONTACT) on whatsapp [{m}](MESSAGE)",
    ]
    for _ in range(110):
        t = rng.choice(wa_templates).format(c=rng.choice(CONTACTS), m=rng.choice(MESSAGES))
        add("WHATSAPP", wrap(t, rng))

    # TORCH_ON / TORCH_OFF
    torch_on = [
        "turn on the flashlight", "flashlight on", "torch on", "switch torch on",
        "turn the torch on", "enable flashlight", "light on", "i need light turn on torch",
        "put on the flashlight", "turn on light",
    ]
    torch_off = [
        "turn off the flashlight", "flashlight off", "torch off", "switch torch off",
        "turn the torch off", "disable flashlight", "kill the flashlight",
        "switch off the light", "put out the flashlight", "turn off light",
    ]
    for _ in range(60):
        add("TORCH_ON", wrap(rng.choice(torch_on), rng))
        add("TORCH_OFF", wrap(rng.choice(torch_off), rng))

    # PLAY_MEDIA
    media_templates = [
        "play [{q}](MEDIA_QUERY)",
        "put on [{q}](MEDIA_QUERY)",
        "listen to [{q}](MEDIA_QUERY)",
        "stream [{q}](MEDIA_QUERY)",
        "play [music](MEDIA_TYPE) [{q}](MEDIA_QUERY)",
        "play [video](MEDIA_TYPE) [{q}](MEDIA_QUERY)",
        "play [song](MEDIA_TYPE) [{q}](MEDIA_QUERY)",
        "play some [{q}](MEDIA_QUERY)",
        "start playing [{q}](MEDIA_QUERY)",
    ]
    for _ in range(100):
        t = rng.choice(media_templates).format(q=rng.choice(MEDIA_QUERIES))
        add("PLAY_MEDIA", wrap(t, rng))

    # DEFINE
    define_templates = [
        "define [{w}](WORD)",
        "what does [{w}](WORD) mean",
        "meaning of [{w}](WORD)",
        "dictionary definition of [{w}](WORD)",
        "definition for [{w}](WORD)",
        "explain the word [{w}](WORD)",
        "what is the meaning of [{w}](WORD)",
    ]
    for _ in range(80):
        t = rng.choice(define_templates).format(w=rng.choice(WORDS))
        add("DEFINE", wrap(t, rng))

    # SYNONYMS
    syn_templates = [
        "synonyms of [{w}](WORD)",
        "synonyms for [{w}](WORD)",
        "what are synonyms of [{w}](WORD)",
        "other words for [{w}](WORD)",
        "similar words to [{w}](WORD)",
        "give me synonyms for [{w}](WORD)",
        "another word for [{w}](WORD)",
    ]
    for _ in range(80):
        t = rng.choice(syn_templates).format(w=rng.choice(WORDS))
        add("SYNONYMS", wrap(t, rng))

    # TRANSLATE
    tr_with_lang = [
        "translate [{p}](TEXT_TO_TRANSLATE) to [{l}](TARGET_LANG)",
        "translate [{p}](TEXT_TO_TRANSLATE) into [{l}](TARGET_LANG)",
        "how do you say [{p}](TEXT_TO_TRANSLATE) in [{l}](TARGET_LANG)",
        "what is [{p}](TEXT_TO_TRANSLATE) in [{l}](TARGET_LANG)",
        "convert [{p}](TEXT_TO_TRANSLATE) to [{l}](TARGET_LANG)",
    ]
    tr_no_lang = [
        "translate [{p}](TEXT_TO_TRANSLATE)",
        "what does [{p}](TEXT_TO_TRANSLATE) translate to",
    ]
    for _ in range(100):
        if rng.random() < 0.8:
            t = rng.choice(tr_with_lang).format(p=rng.choice(TRANSLATE_PHRASES), l=rng.choice(LANGUAGES))
        else:
            t = rng.choice(tr_no_lang).format(p=rng.choice(TRANSLATE_PHRASES))
        add("TRANSLATE", wrap(t, rng))

    # SUNRISE / SUNSET
    sunrise_t = [
        "sunrise", "sunrise time", "what time is sunrise", "when is sunrise",
        "when does the sun rise today", "time of sunrise today", "tell me sunrise time",
        "when is the sun rise", "what time does sun rise", "sun rise time",
        "when is sunrise tomorrow", "fajr sunrise time",
    ]
    sunset_t = [
        "sunset", "sunset time", "what time is sunset", "when is sunset",
        "when does the sun set today", "time of sunset today", "tell me sunset time",
        "when is the sun set", "what time does sun set", "sun set time",
        "when is sunset tomorrow", "maghrib sunset time",
    ]
    for _ in range(90):
        add("SUNRISE", wrap(rng.choice(sunrise_t), rng))
        add("SUNSET", wrap(rng.choice(sunset_t), rng))

    # NEWS_BRIEFING
    news_t = [
        "news briefing", "play news briefing", "give me the latest news",
        "what is in the news today", "start my morning briefing",
        "read the news", "today's headlines", "play miqu news", "news update",
        "brief me on the news", "tell me today's news", "daily news",
    ]
    for _ in range(90):
        add("NEWS_BRIEFING", wrap(rng.choice(news_t), rng))

    # VOICE_ON / VOICE_OFF
    voice_on_t = [
        "voice on", "turn on voice", "turn on voice output", "enable voice",
        "start speaking replies", "speak responses", "unmute voice", "read replies aloud",
        "turn voice on", "switch voice on", "talk to me", "enable speech",
    ]
    voice_off_t = [
        "voice off", "turn off voice", "turn off voice output", "disable voice",
        "mute voice responses", "stop talking", "quiet mode", "silent replies",
        "turn voice off", "switch voice off", "mute speech", "text only mode",
    ]
    for _ in range(90):
        add("VOICE_ON", wrap(rng.choice(voice_on_t), rng))
        add("VOICE_OFF", wrap(rng.choice(voice_off_t), rng))

    # CAR_MODE_ON / CAR_MODE_OFF
    car_on_t = [
        "car mode on", "enable car mode", "turn on car mode", "driving mode on",
        "start car mode", "i am driving turn on car mode", "switch to driving mode",
        "turn car mode on", "activate car mode", "enter car mode", "enable driving mode",
    ]
    car_off_t = [
        "car mode off", "disable car mode", "turn off car mode", "driving mode off",
        "exit driving mode", "stop car mode", "done driving turn off car mode",
        "turn car mode off", "deactivate car mode", "exit car mode", "disable driving mode",
    ]
    for _ in range(90):
        add("CAR_MODE_ON", wrap(rng.choice(car_on_t), rng))
        add("CAR_MODE_OFF", wrap(rng.choice(car_off_t), rng))

    # CLEAR_CHAT
    clear_t = [
        "clear", "clear chat", "reset conversation", "start fresh",
        "wipe chat history", "delete messages here", "clear screen", "new chat",
        "clear history", "reset chat", "forget this conversation", "empty chat",
    ]
    for _ in range(90):
        add("CLEAR_CHAT", wrap(rng.choice(clear_t), rng))

    # TERMUX
    termux_templates = [
        "termux {cmd}",
        "run termux {cmd}",
        "execute in termux {cmd}",
        "run in termux {cmd}",
        "termux run {cmd}",
    ]
    for _ in range(90):
        t = rng.choice(termux_templates).format(cmd=rng.choice(TERMUX_CMDS))
        add("TERMUX", t)

    # OLLAMA
    ollama_templates = [
        "dolphin {p}",
        "ask dolphin {p}",
        "ask dolphin to {p}",
        "local ai {p}",
        "use dolphin to {p}",
        "hey dolphin {p}",
        "tell dolphin {p}",
    ]
    for _ in range(140):
        t = rng.choice(ollama_templates).format(p=rng.choice(OLLAMA_PROMPTS))
        add("OLLAMA", t)

    # CLOUD_AI (open-ended questions + ask/ai prefixed)
    ai_prefixes = ["", "", "", "ask ", "ai ", "ask ai ", "hey ai "]
    for _ in range(130):
        t = rng.choice(ai_prefixes) + rng.choice(CLOUD_AI_PROMPTS)
        add("CLOUD_AI", t.strip())

    # Deduplicate while preserving order
    seen = set()
    unique: list[dict] = []
    for row in items:
        key = (row["intent"], row["text"].lower())
        if key not in seen:
            seen.add(key)
            unique.append(row)
    rng.shuffle(unique)
    return unique


def validate(rows: list[dict], schema: dict) -> None:
    intents = set(schema["intents"])
    bio = set(schema["bio_labels"])
    pat = re.compile(r"\[([^\]]+)\]\(([A-Z0-9_]+)\)")
    for i, row in enumerate(rows, 1):
        assert row["intent"] in intents, f"Row {i}: unknown intent {row['intent']}"
        for _, slot in pat.findall(row["text"]):
            assert f"B-{slot}" in bio and f"I-{slot}" in bio, f"Row {i}: unknown slot {slot}"


def main():
    parser = argparse.ArgumentParser(description="Generate Thalamus intent+slot dataset")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    rng = random.Random(args.seed)
    schema = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
    rows = build_examples(rng)
    validate(rows, schema)

    args.out.parent.mkdir(parents=True, exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as f:
        for row in rows:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")

    counts: dict[str, int] = {}
    for row in rows:
        counts[row["intent"]] = counts.get(row["intent"], 0) + 1
    print(f"Wrote {len(rows)} unique validated examples -> {args.out}")
    for intent in schema["intents"]:
        print(f"  {intent:15s}: {counts.get(intent, 0)}")


if __name__ == "__main__":
    main()
