package com.miqu.android.recitation.model;

public class FavoriteVerse {
    public final int surahNumber;
    public final String surahName;
    public final int verseNumber;
    public final String arabic;
    public final String translation;
    public final String note;
    public final long timestamp;

    public FavoriteVerse(
            int surahNumber,
            String surahName,
            int verseNumber,
            String arabic,
            String translation,
            String note,
            long timestamp) {
        this.surahNumber = surahNumber;
        this.surahName = surahName;
        this.verseNumber = verseNumber;
        this.arabic = arabic;
        this.translation = translation;
        this.note = note != null ? note : "";
        this.timestamp = timestamp;
    }

    public String getKey() {
        return surahNumber + ":" + verseNumber;
    }

    public boolean hasNote() {
        return note != null && !note.trim().isEmpty();
    }
}
