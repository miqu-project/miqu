package com.miqu.android.doctor.data;

public class SearchResultNote {
    public final NoteEntity note;
    public final String notebookName;
    public final String matchSnippet;
    public final boolean matchedInTitle;

    public SearchResultNote(
            NoteEntity note,
            String notebookName,
            String matchSnippet,
            boolean matchedInTitle) {
        this.note = note;
        this.notebookName = notebookName;
        this.matchSnippet = matchSnippet;
        this.matchedInTitle = matchedInTitle;
    }
}
