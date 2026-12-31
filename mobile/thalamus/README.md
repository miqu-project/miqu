# Thalamus (Android)

Deterministic command router and multi-provider streaming AI assistant overlay (`com.miqu.android.thalamus`), built with Java + XML Views (Material 3).

## Features

- Fast local exact/prefix command routing (`InputCommandRouter`): `clear chat`, `sunrise`, `sunset`, `voice on/off`, `ocr`, `search`, `define`, `synonyms`, `translate`, `play`, `call`, `whatsapp`, `open`, `termux-*`
- Consumes shared offline OCR from [`services`](../services/) over signature-protected AIDL
- Multi-provider streaming chat fallback with OkHttp + Gson + jsoup
- Lean dependencies (unused Retrofit, Glide, CameraX, Volley removed), real ProGuard keep rules, and API keys excluded from cloud backups

Desktop counterpart: [`apps/miquthalamus`](../../apps/miquthalamus/).

## Build

```bash
./gradlew assembleDebug
```
