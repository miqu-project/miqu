# News (Android)

Lightweight RSS/news reader and foreground briefing service (`com.miqu.android.news`), built with Java + XML Views (Material 3).

## Details

- Exposes `NewsBriefingService` (`com.miqu.android.news.ACTION_GET_BRIEFING`) for optional integration with Thalamus
- Lean dependencies (unused Volley removed) and cloud backup exclusions configured (`backup_rules.xml`, `data_extraction_rules.xml`)

## Build

```bash
./gradlew assembleDebug
```
