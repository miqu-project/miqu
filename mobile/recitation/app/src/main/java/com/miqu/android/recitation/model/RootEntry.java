package com.miqu.android.recitation.model;

public class RootEntry {
    public final String root;
    public final String definition;
    public int occurrencesCount;

    public RootEntry(String root, String definition, int occurrencesCount) {
        this.root = root;
        this.definition = definition;
        this.occurrencesCount = occurrencesCount;
    }
}
