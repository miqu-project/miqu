package com.anis.android.watch.offline;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;

public class OfflineItem {
    public static final String STATUS_QUEUED = "QUEUED";
    public static final String STATUS_FETCHING = "FETCHING";
    public static final String STATUS_DOWNLOADING = "DOWNLOADING";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    public String videoId = "";
    public String title = "";
    public String channelName = "";
    public String duration = "";
    public String thumbnailUrl = "";
    public String localThumbnailPath = "";

    public String qualityLabel = ""; // e.g. "720p", "1080p", "Audio only"
    public boolean isAudioOnly = false;
    public String preferredQuality = "720p"; // requested quality key

    public String videoFilePath = "";
    public String audioFilePath = "";
    public String videoMime = "";
    public String audioMime = "";
    public String videoContainer = "";
    public String audioContainer = "";

    public long totalBytes = 0L;
    public long downloadedBytes = 0L;
    public String status = STATUS_QUEUED;
    public String errorMessage = "";
    public long createdAt = 0L;

    public boolean isPlayableOffline() {
        if (!STATUS_COMPLETED.equals(status)) return false;
        boolean hasVideo = !videoFilePath.isEmpty() && new File(videoFilePath).exists();
        boolean hasAudio = !audioFilePath.isEmpty() && new File(audioFilePath).exists();
        return isAudioOnly ? hasAudio : (hasVideo || hasAudio);
    }

    public boolean hasVideoFile() {
        return !videoFilePath.isEmpty() && new File(videoFilePath).exists();
    }

    public boolean hasAudioFile() {
        return !audioFilePath.isEmpty() && new File(audioFilePath).exists();
    }

    public int getProgressPercent() {
        if (STATUS_COMPLETED.equals(status)) return 100;
        if (totalBytes <= 0) return 0;
        return (int) Math.max(0, Math.min(100, (downloadedBytes * 100L) / totalBytes));
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("videoId", videoId);
        obj.put("title", title);
        obj.put("channelName", channelName);
        obj.put("duration", duration);
        obj.put("thumbnailUrl", thumbnailUrl);
        obj.put("localThumbnailPath", localThumbnailPath);
        obj.put("qualityLabel", qualityLabel);
        obj.put("isAudioOnly", isAudioOnly);
        obj.put("preferredQuality", preferredQuality);
        obj.put("videoFilePath", videoFilePath);
        obj.put("audioFilePath", audioFilePath);
        obj.put("videoMime", videoMime);
        obj.put("audioMime", audioMime);
        obj.put("videoContainer", videoContainer);
        obj.put("audioContainer", audioContainer);
        obj.put("totalBytes", totalBytes);
        obj.put("downloadedBytes", downloadedBytes);
        obj.put("status", status);
        obj.put("errorMessage", errorMessage);
        obj.put("createdAt", createdAt);
        return obj;
    }

    public static OfflineItem fromJson(JSONObject obj) {
        OfflineItem item = new OfflineItem();
        if (obj == null) return item;
        item.videoId = obj.optString("videoId", "");
        item.title = obj.optString("title", "");
        item.channelName = obj.optString("channelName", "");
        item.duration = obj.optString("duration", "");
        item.thumbnailUrl = obj.optString("thumbnailUrl", "");
        item.localThumbnailPath = obj.optString("localThumbnailPath", "");
        item.qualityLabel = obj.optString("qualityLabel", "");
        item.isAudioOnly = obj.optBoolean("isAudioOnly", false);
        item.preferredQuality = obj.optString("preferredQuality", "720p");
        item.videoFilePath = obj.optString("videoFilePath", "");
        item.audioFilePath = obj.optString("audioFilePath", "");
        item.videoMime = obj.optString("videoMime", "");
        item.audioMime = obj.optString("audioMime", "");
        item.videoContainer = obj.optString("videoContainer", "");
        item.audioContainer = obj.optString("audioContainer", "");
        item.totalBytes = obj.optLong("totalBytes", 0L);
        item.downloadedBytes = obj.optLong("downloadedBytes", 0L);
        item.status = obj.optString("status", STATUS_FAILED);
        item.errorMessage = obj.optString("errorMessage", "");
        item.createdAt = obj.optLong("createdAt", 0L);
        return item;
    }
}
