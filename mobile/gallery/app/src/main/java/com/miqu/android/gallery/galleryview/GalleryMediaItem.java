package com.miqu.android.gallery.galleryview;

import android.content.ContentUris;
import android.net.Uri;
import android.provider.MediaStore;

public class GalleryMediaItem {
    public final long id;
    public final long dateMillis;
    public final int width;
    public final int height;
    public final boolean isVideo;
    public final long duration;
    public final String customUri;

    public GalleryMediaItem(long id, long dateMillis, int width, int height, boolean isVideo, long duration) {
        this(id, dateMillis, width, height, isVideo, duration, null);
    }

    public GalleryMediaItem(long id, long dateMillis, int width, int height, boolean isVideo, long duration, String customUri) {
        this.id = id;
        this.dateMillis = dateMillis;
        this.width = width;
        this.height = height;
        this.isVideo = isVideo;
        this.duration = duration;
        this.customUri = customUri;
    }

    public Uri getUri() {
        if (customUri != null) {
            return Uri.parse(customUri);
        }
        Uri baseUri = isVideo
                ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        return ContentUris.withAppendedId(baseUri, id);
    }

    public float getAspectRatio() {
        if (height == 0 || width == 0) return 1.0f;
        return (float) width / height;
    }

    public long getBestDateMillis() {
        return dateMillis;
    }
}
