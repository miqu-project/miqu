# Mobile Applications (Miqu Ecosystem)

> **Modular Android companion applications built with Java, XML Views, and Material 3.**

All active apps inside `mobile/` are standalone Gradle projects using **Java + XML Views** (no Kotlin/Compose runtime overhead), dynamic Material 3 theming, and strict plug-and-play boundaries. Shared runtime capabilities (offline Tesseract OCR, ONNX inference, LAN sync, and immutable contract constants in `MiquContracts`) live in [`services/`](services/) without coupling domain apps together.

Website & Documentation: [**miqu-project.github.io**](https://miqu-project.github.io)

---

## Active Android Applications (10)

| Application | Directory | `applicationId` | Description |
| :--- | :--- | :--- | :--- |
| **Services** | [`services/`](services/) | `com.miqu.android.services` | Signature-protected AIDL runtime hub: offline Tesseract OCR, ONNX Runtime host, LAN sync transport, and pure `MiquContracts` constants. |
| **Thalamus** | [`thalamus/`](thalamus/) | `com.miqu.android.thalamus` | Deterministic command router & multi-provider streaming AI assistant overlay (consumes `services` for OCR). |
| **Gallery** | [`gallery/`](gallery/) | `com.miqu.android.gallery` | Photo & video browser, editor, encrypted private vault, trash, and playback. |
| **MiquSync** | [`miqusync/`](miqusync/) | `com.miqu.android.miqusync` | Local-network peer discovery & mTLS file/clipboard sync interoperable with desktop `miqusyncd` (ports 53318/53319/53320). |
| **MiquPass** | [`miqupass/`](miqupass/) | `com.miqu.android.miqupass` | Offline password vault & system autofill provider (`AndroidKeyStore` AES-256-GCM encrypted SQLite, `FLAG_SECURE`, zero network permissions). |
| **Watch** | [`Watch/`](Watch/) | `com.anis.android.watch` | Media player and headless playback service (application ID intentionally preserved). |
| **Reader** | [`reader/`](reader/) | `com.miqu.android.reader` | Offline document & e-book reader. |
| **Recitation** | [`recitation/`](recitation/) | `com.miqu.android.recitation` | Distraction-free Quran study companion with word-by-word morphology, audio recitations, and semantic search. |
| **News** | [`news/`](news/) | `com.miqu.android.news` | Lightweight RSS/news reader and foreground briefing service. |
| **Doctor** | [`doctor/`](doctor/) | `com.miqu.android.doctor` | Offline clinical utility, obstetrics/rabies PEP calculators, and local medical notes (databases excluded from cloud backup). |

### Supporting Pipelines & Prototypes

| Directory | Role |
| :--- | :--- |
| [`ml/`](ml/) | Offline model training, quantization, and export pipelines. |
| [`quran_word_to_word_musahf/`](quran_word_to_word_musahf/) | Corpus processing and word-by-word Mushaf dataset pipeline. |
| [`aa_webview_test/`](aa_webview_test/) | Sandboxed WebView prototype (origin-gated JS bridge, disabled file/content access). |

---

## Building

Each app is an independent Gradle project targeting **Android API 37** (`compileSdk` / `targetSdk 37`):

```bash
cd mobile/<app>
./gradlew assembleDebug
```

Debug APKs are emitted at `mobile/<app>/app/build/outputs/apk/debug/app-debug.apk`.
