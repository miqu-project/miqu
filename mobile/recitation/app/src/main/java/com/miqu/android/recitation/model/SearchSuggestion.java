package com.miqu.android.recitation.model;

public abstract class SearchSuggestion {

    public static class SurahItem extends SearchSuggestion {
        public final Surah surah;

        public SurahItem(Surah surah) {
            this.surah = surah;
        }
    }

    public static class AyahJumpItem extends SearchSuggestion {
        public final int surahId;
        public final String surahName;
        public final int ayahNumber;
        public final int totalVerses;

        public AyahJumpItem(int surahId, String surahName, int ayahNumber, int totalVerses) {
            this.surahId = surahId;
            this.surahName = surahName;
            this.ayahNumber = ayahNumber;
            this.totalVerses = totalVerses;
        }
    }

    public static class VerseTextItem extends SearchSuggestion {
        public final Verse verse;
        public final String surahName;
        public final String matchedSnippet;
        public final String translationMarker;
        public final String translationKey;

        public VerseTextItem(
                Verse verse,
                String surahName,
                String matchedSnippet,
                String translationMarker,
                String translationKey) {
            this.verse = verse;
            this.surahName = surahName;
            this.matchedSnippet = matchedSnippet;
            this.translationMarker = translationMarker;
            this.translationKey = translationKey;
        }
    }

    public static class RootItem extends SearchSuggestion {
        public final RootEntry rootEntry;

        public RootItem(RootEntry rootEntry) {
            this.rootEntry = rootEntry;
        }
    }
}
