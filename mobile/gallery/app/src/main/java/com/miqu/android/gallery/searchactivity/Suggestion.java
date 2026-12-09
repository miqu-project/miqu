package com.miqu.android.gallery.searchactivity;


import android.net.Uri;

public class Suggestion {

    public static final int TYPE_ALBUM = 0;
    public static final int TYPE_IMAGE = 1;
    public static final int TYPE_VIDEO = 2;

    public final int type;
    public final String title;
    public final String subtitle;
    public final Uri thumbnailUri;
    public final String id;


    public Suggestion(
            int type,
            String id,
            String title,
            String subtitle,
            Uri thumbnailUri
    ) {
        this.type = type;
        this.id = id;
        this.title = title;
        this.subtitle = subtitle;
        this.thumbnailUri = thumbnailUri;
    }
}
