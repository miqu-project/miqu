package com.miqu.android.gallery.galleryview;


public class GalleryListItem {
    public static final int TYPE_MEDIA = 0;
    public static final int TYPE_MONTH = 2;
    public static final int TYPE_DATE = 3;

    public static final int TOTAL_SPANS = 60;

    public int type;
    public String title;
    public GalleryMediaItem media;

    public int spanSize = 1;
    public int targetWidth = 0;      // PRE-CALCULATED WIDTH
    public int targetHeight = 0;

    public boolean hideCheckButton = false;

    public int mediaIndex = -1;

    private GalleryListItem(int type, String title, GalleryMediaItem media) {
        this.type = type;
        this.title = title;
        this.media = media;
    }

    // UPDATED FACTORY METHOD with targetWidth
    public static GalleryListItem media(GalleryMediaItem item, int span, int width, int height, int mediaIndex) {
        GalleryListItem listItem = new GalleryListItem(TYPE_MEDIA, null, item);
        listItem.spanSize = span;
        listItem.targetWidth = width;
        listItem.targetHeight = height;
        listItem.mediaIndex = mediaIndex;
        return listItem;
    }

    public static GalleryListItem header(int type, String text) {
        GalleryListItem item = new GalleryListItem(type, text, null);
        item.spanSize = TOTAL_SPANS;
        return item;
    }

    public boolean isMedia() {
        return type == TYPE_MEDIA;
    }
}