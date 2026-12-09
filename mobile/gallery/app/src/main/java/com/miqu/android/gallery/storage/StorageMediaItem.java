package com.miqu.android.gallery.storage;

import android.net.Uri;

import com.miqu.android.gallery.galleryview.GalleryMediaItem;

/**
 * Immutable representation of a MediaStore image or video inspected by Storage Manager.
 */
public class StorageMediaItem {
    public final long id;
    public final Uri uri;
    public final String displayName;
    public final String mimeType;
    public final boolean isVideo;
    public final long sizeBytes;
    public final long dateModifiedSeconds;
    public final long dateTakenMillis;
    public final int width;
    public final int height;
    public final long durationMillis;
    public final String bucketName;
    public final String relativePath;
    public final String ownerPackage;
    public final String ownerAppLabel;

    public StorageMediaItem(
            long id,
            Uri uri,
            String displayName,
            String mimeType,
            boolean isVideo,
            long sizeBytes,
            long dateModifiedSeconds,
            long dateTakenMillis,
            int width,
            int height,
            long durationMillis,
            String bucketName,
            String relativePath,
            String ownerPackage,
            String ownerAppLabel) {
        this.id = id;
        this.uri = uri;
        this.displayName = displayName != null ? displayName : "";
        this.mimeType = mimeType != null ? mimeType : "";
        this.isVideo = isVideo;
        this.sizeBytes = Math.max(0L, sizeBytes);
        this.dateModifiedSeconds = dateModifiedSeconds;
        this.dateTakenMillis = dateTakenMillis;
        this.width = width;
        this.height = height;
        this.durationMillis = Math.max(0L, durationMillis);
        this.bucketName = bucketName != null ? bucketName : "";
        this.relativePath = relativePath != null ? relativePath : "";
        this.ownerPackage = ownerPackage;
        this.ownerAppLabel = ownerAppLabel;
    }

    public long getBestDateMillis() {
        return dateTakenMillis > 0 ? dateTakenMillis : dateModifiedSeconds * 1000L;
    }

    public GalleryMediaItem toGalleryMediaItem() {
        return new GalleryMediaItem(
                id,
                getBestDateMillis(),
                width,
                height,
                isVideo,
                durationMillis,
                uri.toString()
        );
    }
}
