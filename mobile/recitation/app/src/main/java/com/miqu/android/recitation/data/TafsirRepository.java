package com.miqu.android.recitation.data;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TafsirRepository {

    public static class TafsirBook {
        public final String fileName;
        public final String displayName;
        public final String author;
        public final String language;

        public TafsirBook(String fileName, String displayName, String author, String language) {
            this.fileName = fileName;
            this.displayName = displayName;
            this.author = author;
            this.language = language;
        }
    }

    public static final List<TafsirBook> AVAILABLE_TAFSIRS = Arrays.asList(
            new TafsirBook("tafsir_en_ibne_katheer.md", "Ibn Kathir (English)", "Hafiz Ibn Kathir", "English"),
            new TafsirBook("tafsir_ben_ibne_katheer.md", "তাফসীর ইবনে কাসীর (বাংলা)", "হাফিজ ইবনে কাসীর", "Bengali"),
            new TafsirBook("tafsir_ur_ibne_katheer.md", "تفسیر ابن کثیر (اردو)", "حافظ ابن کثیر", "Urdu"),
            new TafsirBook("tafsir_en_maarif_ul_quran.md", "Ma'arif-ul-Quran (English)", "Mufti Muhammad Shafi", "English"),
            new TafsirBook("tafsir_indo_jalalayn_tanzil.md", "Tafsir Jalalayn (Indonesian)", "Jalal ad-Din al-Mahalli & as-Suyuti", "Indonesian"),
            new TafsirBook("tafsir_as_mokhtasar_islamhouse.md", "Al-Mukhtasar (অসমীয়া)", "Markaz Tafsir", "Assamese")
    );

    private final Context context;
    private final Map<String, String> cache = new HashMap<>();

    public TafsirRepository(Context context) {
        this.context = context;
    }

    public String getTafsirForVerse(String fileName, int globalVerseId) {
        String cacheKey = fileName + ":" + globalVerseId;
        String cached = cache.get(cacheKey);
        if (cached != null) return cached;

        String targetHeader = "# " + globalVerseId;
        StringBuilder tafsirContent = new StringBuilder();
        boolean foundTarget = false;

        try (InputStream inputStream = context.getAssets().open("tafsir/" + fileName);
             BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.equals(targetHeader)) {
                    foundTarget = true;
                    continue;
                }
                if (foundTarget) {
                    if (trimmed.startsWith("# ") && !trimmed.equals(targetHeader)) {
                        break;
                    }
                    tafsirContent.append(line).append("\n");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            return "Error loading Tafsir: " + e.getLocalizedMessage();
        }

        String result = foundTarget
                ? tafsirContent.toString().trim()
                : "No tafsir commentary found for this Ayah in the selected book.";

        if (cache.size() > 50) cache.clear();
        cache.put(cacheKey, result);
        return result;
    }
}
