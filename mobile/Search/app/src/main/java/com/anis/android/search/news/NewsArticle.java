package com.anis.android.search.news;

public class NewsArticle {
    private String title;
    private String link;
    private String description;
    private String imageUrl;  // New field for image URL

    public NewsArticle(String title, String link, String description, String imageUrl) {
        this.title = title;
        this.link = link;
        this.description = description;
        this.imageUrl = imageUrl;  // Initialize the new field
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
}
