package com.anis.android.watch.playlist;

import org.json.JSONException;
import org.json.JSONObject;

public class PlaylistItem {
    public String videoId = "";
    public String title = "";
    public String thumbnailUrl = "";
    public String channelName = "";
    public String channelThumb = "";
    public String duration = "";
    public String views = "";
    public boolean isReel = false;
    public long addedAt = 0L;

    public PlaylistItem() {}

    public PlaylistItem(String videoId, String title, String thumbnailUrl,
                        String channelName, String channelThumb,
                        String duration, String views) {
        this(videoId, title, thumbnailUrl, channelName, channelThumb, duration, views, false);
    }

    public PlaylistItem(String videoId, String title, String thumbnailUrl,
                        String channelName, String channelThumb,
                        String duration, String views, boolean isReel) {
        this.videoId = videoId != null ? videoId : "";
        this.title = title != null ? title : "";
        this.thumbnailUrl = thumbnailUrl != null ? thumbnailUrl : "";
        this.channelName = channelName != null ? channelName : "";
        this.channelThumb = channelThumb != null ? channelThumb : "";
        this.duration = duration != null ? duration : "";
        this.views = views != null ? views : "";
        this.isReel = isReel;
        this.addedAt = System.currentTimeMillis();
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("videoId", videoId);
        obj.put("title", title);
        obj.put("thumbnailUrl", thumbnailUrl);
        obj.put("channelName", channelName);
        obj.put("channelThumb", channelThumb);
        obj.put("duration", duration);
        obj.put("views", views);
        obj.put("isReel", isReel);
        obj.put("addedAt", addedAt);
        return obj;
    }

    public static PlaylistItem fromJson(JSONObject obj) {
        PlaylistItem item = new PlaylistItem();
        if (obj == null) return item;
        item.videoId = obj.optString("videoId", "");
        item.title = obj.optString("title", "");
        item.thumbnailUrl = obj.optString("thumbnailUrl", "");
        item.channelName = obj.optString("channelName", "");
        item.channelThumb = obj.optString("channelThumb", "");
        item.duration = obj.optString("duration", "");
        item.views = obj.optString("views", "");
        item.isReel = obj.optBoolean("isReel", false);
        item.addedAt = obj.optLong("addedAt", 0L);
        return item;
    }
}
