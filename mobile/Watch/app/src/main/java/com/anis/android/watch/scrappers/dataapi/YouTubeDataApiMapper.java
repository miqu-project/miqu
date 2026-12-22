package com.anis.android.watch.scrappers.dataapi;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure JSON mapping and formatting helpers for official YouTube Data API v3 responses.
 * Kept free of Android framework dependencies so it can be unit-tested directly.
 */
public final class YouTubeDataApiMapper {

    private static final Pattern ISO_DURATION_PATTERN =
            Pattern.compile("^P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?$");

    private YouTubeDataApiMapper() {
    }

    /**
     * Collects unique video IDs from a {@code search.list} response in order.
     */
    @NonNull
    public static String collectSearchVideoIds(@Nullable JSONObject searchJson) {
        if (searchJson == null) return "";
        JSONArray items = searchJson.optJSONArray("items");
        if (items == null) return "";
        StringBuilder sb = new StringBuilder();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            JSONObject idObj = item.optJSONObject("id");
            String videoId = idObj != null ? idObj.optString("videoId", "").trim() : "";
            if (videoId.isEmpty() || !seen.add(videoId)) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(videoId);
        }
        return sb.toString();
    }

    /**
     * Collects unique channel IDs from a {@code search.list} or {@code videos.list} response.
     */
    @NonNull
    public static String collectChannelIds(@Nullable JSONObject listJson) {
        if (listJson == null) return "";
        JSONArray items = listJson.optJSONArray("items");
        if (items == null) return "";
        StringBuilder sb = new StringBuilder();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            JSONObject snippet = item.optJSONObject("snippet");
            if (snippet == null) continue;
            String channelId = snippet.optString("channelId", "").trim();
            if (channelId.isEmpty() || !seen.add(channelId)) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(channelId);
        }
        return sb.toString();
    }

    /**
     * Maps a {@code search.list} response (optionally enriched with {@code videos.list} and
     * {@code channels.list} payloads) into the feed payload expected by {@code MainActivity}.
     */
    @NonNull
    public static JSONObject mapSearchResponse(
            @NonNull JSONObject searchJson,
            @Nullable JSONObject videosJson,
            @Nullable JSONObject channelsJson,
            long nowMs
    ) throws JSONException {
        Map<String, JSONObject> videoById = indexById(videosJson);
        Map<String, String> channelThumbById = extractChannelThumbnails(channelsJson);

        JSONArray feedItems = new JSONArray();
        JSONArray videos = new JSONArray();
        JSONArray items = searchJson.optJSONArray("items");

        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                JSONObject idObj = item.optJSONObject("id");
                String videoId = idObj != null ? idObj.optString("videoId", "").trim() : "";
                if (videoId.isEmpty()) continue;

                JSONObject snippet = item.optJSONObject("snippet");
                JSONObject extra = videoById.get(videoId);
                JSONObject mapped = buildFeedVideoObject(videoId, snippet, extra, channelThumbById, nowMs);

                videos.put(mapped);
                JSONObject entry = new JSONObject();
                entry.put("type", "video");
                entry.put("data", mapped);
                feedItems.put(entry);
            }
        }

        JSONObject result = new JSONObject();
        result.put("status", "success");
        result.put("feed_items", feedItems);
        result.put("videos", videos);
        result.put("video_count", videos.length());
        result.put("reels", new JSONArray());
        result.put("reels_count", 0);
        result.put("continuation", searchJson.optString("nextPageToken", "").trim());
        result.put("source", "data_api_v3");
        return result;
    }

    /**
     * Maps a {@code videos.list?chart=mostPopular} response (optionally enriched with
     * {@code channels.list}) into the feed payload expected by {@code MainActivity}.
     */
    @NonNull
    public static JSONObject mapPopularVideosResponse(
            @NonNull JSONObject videosJson,
            @Nullable JSONObject channelsJson,
            long nowMs
    ) throws JSONException {
        Map<String, String> channelThumbById = extractChannelThumbnails(channelsJson);

        JSONArray feedItems = new JSONArray();
        JSONArray videos = new JSONArray();
        JSONArray items = videosJson.optJSONArray("items");

        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String videoId = item.optString("id", "").trim();
                if (videoId.isEmpty()) continue;

                JSONObject snippet = item.optJSONObject("snippet");
                JSONObject mapped = buildFeedVideoObject(videoId, snippet, item, channelThumbById, nowMs);

                videos.put(mapped);
                JSONObject entry = new JSONObject();
                entry.put("type", "video");
                entry.put("data", mapped);
                feedItems.put(entry);
            }
        }

        JSONObject result = new JSONObject();
        result.put("status", "success");
        result.put("feed_items", feedItems);
        result.put("videos", videos);
        result.put("video_count", videos.length());
        result.put("reels", new JSONArray());
        result.put("reels_count", 0);
        result.put("continuation", videosJson.optString("nextPageToken", "").trim());
        result.put("source", "data_api_v3_popular");
        return result;
    }

    /**
     * Maps a single {@code videos.list?part=snippet,contentDetails,statistics} response
     * into the details payload consumed by {@code PipeHost} and {@code DescriptionUtils}.
     */
    @NonNull
    public static JSONObject mapSingleVideoDetails(
            @NonNull JSONObject videosJson,
            @NonNull String fallbackVideoId
    ) throws JSONException {
        JSONArray items = videosJson.optJSONArray("items");
        if (items == null || items.length() == 0) {
            throw new IllegalStateException("Video not found in YouTube Data API response");
        }
        JSONObject item = items.getJSONObject(0);
        String videoId = item.optString("id", fallbackVideoId).trim();
        if (videoId.isEmpty()) {
            videoId = fallbackVideoId;
        }

        JSONObject snippet = item.optJSONObject("snippet");
        JSONObject contentDetails = item.optJSONObject("contentDetails");
        JSONObject statistics = item.optJSONObject("statistics");

        JSONObject details = new JSONObject();
        details.put("videoId", videoId);
        details.put("canonicalUrl", "https://www.youtube.com/watch?v=" + videoId);

        if (snippet != null) {
            putIfNotEmpty(details, "title", snippet.optString("title", ""));
            putIfNotEmpty(details, "description", snippet.optString("description", ""));
            putIfNotEmpty(details, "ownerChannelName", snippet.optString("channelTitle", ""));
            String channelId = snippet.optString("channelId", "").trim();
            if (!channelId.isEmpty()) {
                details.put("channelId", channelId);
                details.put("ownerProfileUrl", "https://www.youtube.com/channel/" + channelId);
            }
            String publishedAt = snippet.optString("publishedAt", "").trim();
            if (!publishedAt.isEmpty()) {
                details.put("publishDate", formatDateOnly(publishedAt));
            }
            String thumb = extractBestThumbnail(snippet.optJSONObject("thumbnails"));
            if (!thumb.isEmpty()) {
                details.put("thumbnailUrl", thumb);
            }
            JSONArray tags = snippet.optJSONArray("tags");
            if (tags != null && tags.length() > 0) {
                StringBuilder kw = new StringBuilder();
                for (int i = 0; i < tags.length(); i++) {
                    String tag = tags.optString(i, "").trim();
                    if (tag.isEmpty()) continue;
                    if (kw.length() > 0) kw.append(',');
                    kw.append(tag);
                }
                if (kw.length() > 0) {
                    details.put("keywords", kw.toString());
                }
            }
            putIfNotEmpty(details, "category", snippet.optString("categoryId", ""));
        }

        if (contentDetails != null) {
            String isoDuration = contentDetails.optString("duration", "").trim();
            long seconds = parseIsoDurationSeconds(isoDuration);
            if (seconds > 0L) {
                details.put("lengthSeconds", String.valueOf(seconds));
                details.put("displayDuration", formatSeconds(seconds));
            }
        }

        if (statistics != null) {
            long views = parseLongSafely(statistics.optString("viewCount", ""));
            if (views >= 0L) {
                details.put("viewCount", String.valueOf(views));
            }
            String rawLikes = statistics.optString("likeCount", "").trim();
            if (!rawLikes.isEmpty()) {
                details.put("likeCount", rawLikes);
            }
        }

        return details;
    }

    /**
     * Parses a YouTube Data API v3 error response body into a readable user-facing message.
     */
    @NonNull
    public static String extractErrorMessage(int statusCode, @Nullable String responseBody) {
        if (responseBody != null && !responseBody.trim().isEmpty()) {
            try {
                JSONObject root = new JSONObject(responseBody);
                JSONObject err = root.optJSONObject("error");
                if (err != null) {
                    JSONArray errors = err.optJSONArray("errors");
                    String reason = "";
                    if (errors != null && errors.length() > 0) {
                        JSONObject first = errors.optJSONObject(0);
                        if (first != null) {
                            reason = first.optString("reason", "").trim();
                        }
                    }
                    if ("quotaExceeded".equals(reason) || "dailyLimitExceeded".equals(reason)) {
                        return "YouTube Data API daily quota exceeded for your key.";
                    }
                    if ("keyInvalid".equals(reason)) {
                        return "Invalid YouTube Data API v3 key. Check it in Settings.";
                    }
                    if ("accessNotConfigured".equals(reason)) {
                        return "Enable YouTube Data API v3 for your Google Cloud key.";
                    }
                    String message = err.optString("message", "").trim();
                    if (!message.isEmpty()) {
                        return message;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return "YouTube Data API error (HTTP " + statusCode + ")";
    }

    @NonNull
    public static String formatIsoDuration(@Nullable String isoDuration) {
        long seconds = parseIsoDurationSeconds(isoDuration);
        if (seconds <= 0L) return "";
        return formatSeconds(seconds);
    }

    public static long parseIsoDurationSeconds(@Nullable String isoDuration) {
        if (isoDuration == null) return 0L;
        String trimmed = isoDuration.trim();
        if (trimmed.isEmpty()) return 0L;
        Matcher m = ISO_DURATION_PATTERN.matcher(trimmed);
        if (!m.matches()) return 0L;
        long days = parseGroup(m.group(1));
        long hours = parseGroup(m.group(2));
        long minutes = parseGroup(m.group(3));
        long seconds = parseGroup(m.group(4));
        return days * 86_400L + hours * 3_600L + minutes * 60L + seconds;
    }

    @NonNull
    public static String formatSeconds(long totalSeconds) {
        if (totalSeconds <= 0L) return "";
        long hours = totalSeconds / 3_600L;
        long minutes = (totalSeconds % 3_600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }

    @NonNull
    public static String formatCompactCount(long count) {
        if (count < 0L) return "";
        if (count >= 1_000_000_000L) {
            return formatScaled(count / 1_000_000_000.0, "B");
        }
        if (count >= 1_000_000L) {
            return formatScaled(count / 1_000_000.0, "M");
        }
        if (count >= 1_000L) {
            return formatScaled(count / 1_000.0, "K");
        }
        return String.valueOf(count);
    }

    @NonNull
    public static String formatRelativeTime(@Nullable String isoPublishedAt, long nowMs) {
        if (isoPublishedAt == null || isoPublishedAt.trim().isEmpty()) return "";
        try {
            long publishedMs = Instant.parse(isoPublishedAt.trim()).toEpochMilli();
            long diffSec = Math.max(0L, (nowMs - publishedMs) / 1_000L);
            if (diffSec < 60L) return "just now";
            long minutes = diffSec / 60L;
            if (minutes < 60L) return minutes + (minutes == 1 ? " minute ago" : " minutes ago");
            long hours = minutes / 60L;
            if (hours < 24L) return hours + (hours == 1 ? " hour ago" : " hours ago");
            long days = hours / 24L;
            if (days < 7L) return days + (days == 1 ? " day ago" : " days ago");
            long weeks = days / 7L;
            if (days < 30L) return weeks + (weeks == 1 ? " week ago" : " weeks ago");
            long months = days / 30L;
            if (days < 365L) return months + (months == 1 ? " month ago" : " months ago");
            long years = days / 365L;
            return years + (years == 1 ? " year ago" : " years ago");
        } catch (Exception ignored) {
            return formatDateOnly(isoPublishedAt);
        }
    }

    @NonNull
    private static JSONObject buildFeedVideoObject(
            @NonNull String videoId,
            @Nullable JSONObject snippet,
            @Nullable JSONObject videoDetails,
            @NonNull Map<String, String> channelThumbById,
            long nowMs
    ) throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("videoId", videoId);

        String title = "";
        String channel = "";
        String channelId = "";
        String thumbnail = "";
        String publishedTime = "";

        if (snippet != null) {
            title = snippet.optString("title", "").trim();
            channel = snippet.optString("channelTitle", "").trim();
            channelId = snippet.optString("channelId", "").trim();
            thumbnail = extractBestThumbnail(snippet.optJSONObject("thumbnails"));
            publishedTime = formatRelativeTime(snippet.optString("publishedAt", ""), nowMs);
        }

        String duration = "";
        String views = "";
        if (videoDetails != null) {
            JSONObject contentDetails = videoDetails.optJSONObject("contentDetails");
            if (contentDetails != null) {
                duration = formatIsoDuration(contentDetails.optString("duration", ""));
            }
            JSONObject statistics = videoDetails.optJSONObject("statistics");
            if (statistics != null) {
                long viewCount = parseLongSafely(statistics.optString("viewCount", ""));
                if (viewCount >= 0L) {
                    views = formatCompactCount(viewCount) + " views";
                }
            }
        }

        String channelThumb = channelThumbById.getOrDefault(channelId, "");

        obj.put("title", title);
        obj.put("thumbnail", thumbnail);
        obj.put("channel", channel);
        obj.put("duration", duration);
        obj.put("views", views);
        obj.put("publishedTime", publishedTime);
        obj.put("channelThumbnail", channelThumb);
        return obj;
    }

    @NonNull
    private static Map<String, JSONObject> indexById(@Nullable JSONObject listJson) {
        Map<String, JSONObject> map = new HashMap<>();
        if (listJson == null) return map;
        JSONArray items = listJson.optJSONArray("items");
        if (items == null) return map;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "").trim();
            if (!id.isEmpty()) {
                map.put(id, item);
            }
        }
        return map;
    }

    @NonNull
    private static Map<String, String> extractChannelThumbnails(@Nullable JSONObject channelsJson) {
        Map<String, String> map = new HashMap<>();
        if (channelsJson == null) return map;
        JSONArray items = channelsJson.optJSONArray("items");
        if (items == null) return map;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", "").trim();
            JSONObject snippet = item.optJSONObject("snippet");
            if (id.isEmpty() || snippet == null) continue;
            String thumb = extractBestThumbnail(snippet.optJSONObject("thumbnails"));
            if (!thumb.isEmpty()) {
                map.put(id, thumb);
            }
        }
        return map;
    }

    @NonNull
    private static String extractBestThumbnail(@Nullable JSONObject thumbnails) {
        if (thumbnails == null) return "";
        String[] order = {"high", "medium", "standard", "default", "maxres"};
        for (String key : order) {
            JSONObject t = thumbnails.optJSONObject(key);
            if (t != null) {
                String url = t.optString("url", "").trim();
                if (!url.isEmpty()) return url;
            }
        }
        return "";
    }

    @NonNull
    private static String formatScaled(double value, @NonNull String suffix) {
        if (value >= 10.0) {
            return String.format(Locale.US, "%.0f%s", value, suffix);
        }
        String formatted = String.format(Locale.US, "%.1f", value);
        if (formatted.endsWith(".0")) {
            formatted = formatted.substring(0, formatted.length() - 2);
        }
        return formatted + suffix;
    }

    @NonNull
    private static String formatDateOnly(@Nullable String iso) {
        if (iso == null) return "";
        String trimmed = iso.trim();
        if (trimmed.length() >= 10 && trimmed.charAt(4) == '-' && trimmed.charAt(7) == '-') {
            return trimmed.substring(0, 10);
        }
        return trimmed;
    }

    private static long parseGroup(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return 0L;
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static long parseLongSafely(@Nullable String raw) {
        if (raw == null) return -1L;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return -1L;
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static void putIfNotEmpty(@NonNull JSONObject target, @NonNull String key, @Nullable String value) throws JSONException {
        if (value == null) return;
        String trimmed = value.trim();
        if (!trimmed.isEmpty()) {
            target.put(key, trimmed);
        }
    }
}
