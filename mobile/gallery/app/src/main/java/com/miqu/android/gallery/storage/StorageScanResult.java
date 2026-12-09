package com.miqu.android.gallery.storage;

import java.util.List;

/**
 * Aggregated result from scanning MediaStore images and videos for storage usage.
 */
public class StorageScanResult {
    public final List<StorageMediaItem> items;
    public final List<AppStorageStat> appStats;
    public final long totalBytes;
    public final long photoBytes;
    public final long videoBytes;
    public final int photoCount;
    public final int videoCount;

    public StorageScanResult(
            List<StorageMediaItem> items,
            List<AppStorageStat> appStats,
            long totalBytes,
            long photoBytes,
            long videoBytes,
            int photoCount,
            int videoCount) {
        this.items = items;
        this.appStats = appStats;
        this.totalBytes = totalBytes;
        this.photoBytes = photoBytes;
        this.videoBytes = videoBytes;
        this.photoCount = photoCount;
        this.videoCount = videoCount;
    }

    public static class AppStorageStat {
        public final String packageKey;
        public final String appLabel;
        public final int itemCount;
        public final long totalBytes;

        public AppStorageStat(String packageKey, String appLabel, int itemCount, long totalBytes) {
            this.packageKey = packageKey;
            this.appLabel = appLabel;
            this.itemCount = itemCount;
            this.totalBytes = totalBytes;
        }
    }
}
