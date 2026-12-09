package com.miqu.android.recitation.model;

public class Surah {
    public final int id;
    public final String name;
    public final String transliteration;
    public final String type;
    public final int totalVerses;
    public final String english;
    public final String bengali;
    public final String urdu;
    public final String indonesian;

    public Surah(
            int id,
            String name,
            String transliteration,
            String type,
            int totalVerses,
            String english,
            String bengali,
            String urdu,
            String indonesian) {
        this.id = id;
        this.name = name;
        this.transliteration = transliteration;
        this.type = type;
        this.totalVerses = totalVerses;
        this.english = english;
        this.bengali = bengali;
        this.urdu = urdu;
        this.indonesian = indonesian;
    }
}
