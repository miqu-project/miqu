package com.anis.android.search.websearch;

public class SearchResultItem {
    private final String title;
    private final String displayLink;
    private final String snippet;
    private final String link;
    private final String thumbnail;

    public SearchResultItem(String title, String displayLink, String snippet, String link, String thumbnail) {
        this.title = title;
        this.displayLink = displayLink;
        this.snippet = snippet;
        this.link = link;
        this.thumbnail = thumbnail;
    }

    public String getTitle() { return title; }
    public String getDisplayLink() { return displayLink; }
    public String getSnippet() { return snippet; }
    public String getLink() { return link; }
    public String getThumbnail() { return thumbnail; }
}
