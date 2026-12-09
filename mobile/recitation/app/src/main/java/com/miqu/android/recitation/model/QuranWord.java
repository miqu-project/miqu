package com.miqu.android.recitation.model;

public class QuranWord {
    public final String arabic;
    public final String english;
    public final String root;
    public final int count;

    public QuranWord(String arabic, String english, String root, int count) {
        this.arabic = arabic;
        this.english = english;
        this.root = root;
        this.count = count;
    }
}
