package com.miqu.android.recitation.model;

import java.util.Locale;

public class Verse {
    public final int id;
    public final int surahNumber;
    public final int verseNumber;
    public final String arabic;
    public final String english;
    public final String englishY;
    public final String indonesian;
    public final String urdu;
    public final String assamese;
    public final String bengali;

    public Verse(
            int id,
            int surahNumber,
            int verseNumber,
            String arabic,
            String english,
            String englishY,
            String indonesian,
            String urdu,
            String assamese,
            String bengali) {
        this.id = id;
        this.surahNumber = surahNumber;
        this.verseNumber = verseNumber;
        this.arabic = arabic;
        this.english = english;
        this.englishY = englishY;
        this.indonesian = indonesian;
        this.urdu = urdu;
        this.assamese = assamese;
        this.bengali = bengali;
    }

    public String getTranslation(String languageKey) {
        String key = languageKey == null ? "" : languageKey.toLowerCase(Locale.ROOT);
        switch (key) {
            case "bengali":
            case "bn":
                return bengali.isEmpty() ? english : bengali;
            case "urdu":
            case "ur":
                return urdu.isEmpty() ? english : urdu;
            case "indonesian":
            case "id":
                return indonesian.isEmpty() ? english : indonesian;
            case "assamese":
            case "as":
                return assamese.isEmpty() ? english : assamese;
            case "english_y":
            case "yusufali":
                return englishY.isEmpty() ? english : englishY;
            default:
                return english;
        }
    }
}
