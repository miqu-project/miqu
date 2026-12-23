package com.miqu.android.gallery.searchactivity;

import android.net.Uri;

public class SuggestionMediaItem {

    public static final int TYPE_IMAGE = 1;
    public static final int TYPE_VIDEO = 2;

    public final int type;

    public final String mediaId;
    public final Uri mediaUri;

    public final String fileName;

    public final String albumId;
    public final String albumName;
    public final long dateAddedSec;
    public final long durationMs;

    public SuggestionMediaItem(
            int type,
            String mediaId,
            Uri mediaUri,
            String fileName,
            String albumId,
            String albumName
    ) {
        this(type, mediaId, mediaUri, fileName, albumId, albumName, 0L, 0L);
    }

    public SuggestionMediaItem(
            int type,
            String mediaId,
            Uri mediaUri,
            String fileName,
            String albumId,
            String albumName,
            long dateAddedSec,
            long durationMs
    ) {
        this.type = type;
        this.mediaId = mediaId;
        this.mediaUri = mediaUri;
        this.fileName = fileName;
        this.albumId = albumId;
        this.albumName = albumName;
        this.dateAddedSec = dateAddedSec;
        this.durationMs = durationMs;
    }
}