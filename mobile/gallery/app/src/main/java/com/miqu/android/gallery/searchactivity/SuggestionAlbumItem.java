package com.miqu.android.gallery.searchactivity;


import android.net.Uri;

public class SuggestionAlbumItem {

    public final String albumId;
    public final String albumName;
    public final int itemCount;
    public final Uri coverUri;

    public SuggestionAlbumItem(
            String albumId,
            String albumName,
            int itemCount,
            Uri coverUri
    ) {
        this.albumId = albumId;
        this.albumName = albumName;
        this.itemCount = itemCount;
        this.coverUri = coverUri;
    }
}