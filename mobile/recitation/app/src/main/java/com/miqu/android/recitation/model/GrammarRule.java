package com.miqu.android.recitation.model;

public class GrammarRule {
    public final String tag;
    public final String title;
    public final String arabicName;
    public final String description;
    public final String example;

    public GrammarRule(String tag, String title, String arabicName, String description, String example) {
        this.tag = tag;
        this.title = title;
        this.arabicName = arabicName;
        this.description = description;
        this.example = example;
    }
}
