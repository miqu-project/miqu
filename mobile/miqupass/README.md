# MiquPass (Android)

Offline-first password vault and system Autofill provider (`com.miqu.android.miqupass`), built with Java + XML Views (Material 3).

## Security

- **Zero network permissions** and backups disabled
- **At-rest encryption**: passwords encrypted with `AndroidKeyStore` AES-256-GCM (`enc:v1:`) with transparent migration of legacy plaintext rows
- **Non-destructive DB upgrades**: preserves credentials across schema updates
- **`FLAG_SECURE`** enabled on all vault screens (`MainActivity`, `PasswordActivity`, `NewPasswordActivity`)

## Build

```bash
./gradlew assembleDebug
```
