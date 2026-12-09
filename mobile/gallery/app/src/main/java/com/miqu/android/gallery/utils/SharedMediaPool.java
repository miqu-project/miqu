package com.miqu.android.gallery.utils;

import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicLong;

public class SharedMediaPool {

    // The dictionary mapping Album IDs to their specific lists
    private static final HashMap<String, ArrayList<GalleryMediaItem>> pools = new HashMap<>();
    private static final AtomicLong mediaVersion = new AtomicLong(1);

    public static long getMediaVersion() {
        return mediaVersion.get();
    }

    public static void notifyMediaChanged() {
        mediaVersion.incrementAndGet();
    }

    // Safely get or create a list for a specific album
    public static ArrayList<GalleryMediaItem> getPool(String albumId) {
        if (albumId == null) albumId = "default";

        if (!pools.containsKey(albumId)) {
            pools.put(albumId, new ArrayList<>());
        }
        return pools.get(albumId);
    }

    // Clean up memory when an album/activity is destroyed
    public static void clearPool(String albumId) {
        if (albumId != null) {
            pools.remove(albumId);
        }
    }
}