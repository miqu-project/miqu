# Miqu Services (Android)

Shared runtime host for Miqu Android apps (`com.miqu.android.services`), built with Java + XML Views (Material 3).

## Responsibilities

- **Offline OCR Service** (`IMiquOcrService`): signature-protected Tesseract host with proper descriptor rewinding (`Os.lseek`) and idle eviction.
- **ONNX Inference Host** (`IMiquOnnxService`): LRU-cached ONNX Runtime sessions with RAII descriptor closing.
- **LAN Sync Transport** (`IMiquSyncService`): background peer discovery and mTLS transfer helper.
- **Shared Contracts** (`services/client/com/miqu/android/services/MiquContracts.java`): pure package/action/port constants — **zero domain logic** so apps stay plug-and-play.

Cloud backups exclude `sharedpref`, `trusted_peers.json`, and identity key/cert files.

## Build

```bash
./gradlew assembleDebug
```
