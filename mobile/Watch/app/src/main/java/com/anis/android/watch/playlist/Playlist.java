package com.anis.android.watch.playlist;

import java.util.ArrayList;
import java.util.List;

public class Playlist {
    public String id = "";
    public String name = "";
    public boolean isSystem = false;
    public long createdAt = 0L;
    public List<PlaylistItem> items = new ArrayList<>();

    public String getCoverThumbnail() {
        for (PlaylistItem item : items) {
            if (item != null && item.thumbnailUrl != null && !item.thumbnailUrl.isEmpty()) {
                return item.thumbnailUrl;
            }
        }
        return "";
    }
}
