package com.miqu.android.gallery.vault;

public class VaultItem {

    public long id;
    public String originalUri;
    public String vaultPath;
    public String displayName;
    public long dateAdded;
    public boolean isVideo;
    public long duration;

    // NEW: Skeleton BONES (Dimensions)
    // Storing these prevents the app from needing to open
    // physical files during a gallery scroll.
    public int width;
    public int height;

    public VaultItem(long id, String originalUri, String vaultPath,
                     String displayName, long dateAdded,
                     boolean isVideo, long duration,
                     int width, int height) {

        this.id = id;
        this.originalUri = originalUri;
        this.vaultPath = vaultPath;
        this.displayName = displayName;
        this.dateAdded = dateAdded;
        this.isVideo = isVideo;
        this.duration = duration;
        this.width = width;
        this.height = height;
    }
}