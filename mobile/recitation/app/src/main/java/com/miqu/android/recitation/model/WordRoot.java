package com.miqu.android.recitation.model;

public class WordRoot {
    public final int surah;
    public final int verse;
    public final String surahVerse;
    public final String arabic;
    public final String english;
    public final String root;
    public final int position;

    public WordRoot(int surah, int verse, String surahVerse, String arabic, String english, String root, int position) {
        this.surah = surah;
        this.verse = verse;
        this.surahVerse = surahVerse;
        this.arabic = arabic;
        this.english = english;
        this.root = root;
        this.position = position;
    }
}
