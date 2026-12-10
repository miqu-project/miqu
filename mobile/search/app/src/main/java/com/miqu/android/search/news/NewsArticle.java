package com.miqu.android.search.news;

public class NewsArticle {
    private final String title;
    private final String link;
    private final String description;
    private final String imageUrl;
    private final String source;

    public NewsArticle(String title, String link, String description, String imageUrl) {
        this(title, link, description, imageUrl, "News");
    }

    public NewsArticle(String title, String link, String description, String imageUrl, String source) {
        this.title = title;
        this.link = link;
        this.description = description;
        this.imageUrl = imageUrl;
        this.source = source;
    }

    public String getTitle() {
        return title;
    }

    public String getLink() {
        return link;
    }

    public String getDescription() {
        return description;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public String getSource() {
        return source;
    }
}
