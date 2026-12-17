package com.anis.android.watch.pipes;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.home.model.MediaItem;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

/**
 * Pure helper utilities for converting feed items into partial video detail payloads
 * and merging lazy/stream-fetched metadata without losing existing fields.
 */
public final class PipeMetadataHelper {

    private PipeMetadataHelper() {}

    /**
     * Builds a lightweight details payload from already-scraped feed/search {@link MediaItem}.
     * Used to render player UI immediately with zero additional API requests.
     */
    @NonNull
    public static JSONObject fromMediaItem(@Nullable String videoId, @Nullable MediaItem item) {
        JSONObject details = new JSONObject();
        String resolvedId = (item != null && !isBlank(item.id)) ? item.id.trim() : safeTrim(videoId);
        putIfNotEmpty(details, "videoId", resolvedId);
        if (!resolvedId.isEmpty()) {
            putIfNotEmpty(details, "canonicalUrl", "https://www.youtube.com/watch?v=" + resolvedId);
        }
        if (item == null) {
            return details;
        }
        putIfNotEmpty(details, "title", item.title);
        putIfNotEmpty(details, "ownerChannelName", item.channelName);
        putIfNotEmpty(details, "thumbnailUrl", item.thumbnailUrl);
        putIfNotEmpty(details, "viewCount", normalizeViewCountText(item.views));
        putIfNotEmpty(details, "publishDate", item.publishedTime);
        putIfNotEmpty(details, "displayDuration", item.duration);
        return details;
    }

    /**
     * Merges {@code primary} (e.g. v1/next or v1/player details) with {@code fallback}
     * (e.g. MediaItem fields), keeping non-empty values from {@code primary} and filling
     * any missing strings from {@code fallback}.
     */
    @NonNull
    public static JSONObject mergePreferringPrimary(
            @Nullable JSONObject primary,
            @Nullable JSONObject fallback
    ) {
        JSONObject merged = new JSONObject();
        copyAll(fallback, merged);
        copyNonEmptyOverrides(primary, merged);
        return merged;
    }

    /**
     * Returns true when {@code details} includes a positive or formatted non-zero like count.
     */
    public static boolean hasUsableLikes(@Nullable JSONObject details) {
        if (details == null) return false;
        String raw = safeTrim(details.optString("likeCount", ""));
        if (raw.isEmpty() || "0".equals(raw)) {
            return false;
        }
        try {
            return Long.parseLong(raw) > 0L;
        } catch (NumberFormatException ignored) {
            // Formatted count like "12K" or "1.4M" returned by v1/next
            return !"like".equalsIgnoreCase(raw);
        }
    }

    @NonNull
    public static String normalizeViewCountText(@Nullable String rawViews) {
        String trimmed = safeTrim(rawViews);
        if (trimmed.isEmpty()) return "";
        return trimmed.replaceAll("(?i)\\s*views?$", "").trim();
    }

    private static void copyAll(@Nullable JSONObject src, @NonNull JSONObject dst) {
        if (src == null) return;
        Iterator<String> keys = src.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object val = src.opt(key);
            if (val != null && val != JSONObject.NULL) {
                try {
                    dst.put(key, val);
                } catch (JSONException ignored) {
                }
            }
        }
    }

    private static void copyNonEmptyOverrides(@Nullable JSONObject src, @NonNull JSONObject dst) {
        if (src == null) return;
        Iterator<String> keys = src.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object val = src.opt(key);
            if (val == null || val == JSONObject.NULL) continue;
            if (val instanceof String) {
                String str = ((String) val).trim();
                if (str.isEmpty() && dst.has(key) && !isBlank(dst.optString(key, ""))) {
                    continue;
                }
                try {
                    dst.put(key, str);
                } catch (JSONException ignored) {
                }
            } else {
                try {
                    dst.put(key, val);
                } catch (JSONException ignored) {
                }
            }
        }
    }

    private static void putIfNotEmpty(@NonNull JSONObject target, @NonNull String key, @Nullable String value) {
        String trimmed = safeTrim(value);
        if (!trimmed.isEmpty()) {
            try {
                target.put(key, trimmed);
            } catch (JSONException ignored) {
            }
        }
    }

    @NonNull
    private static String safeTrim(@Nullable String value) {
        return value != null ? value.trim() : "";
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.trim().isEmpty();
    }
}
