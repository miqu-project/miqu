package com.anis.android.watch.home.homeutils;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.home.model.FeedItem;
import com.anis.android.watch.home.model.MediaItem;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * In-memory and disk-backed (getCacheDir) cache for the home feed.
 * Persists across cold starts until the user pulls to refresh or clears cache/data
 * from Android Settings.
 */
public final class HomeFeedCache {

    private static final String TAG = "HomeFeedCache";
    private static final String CACHE_FILE_NAME = "home_feed_cache.json";
    private static final String TEMP_FILE_NAME = "home_feed_cache.json.tmp";
    private static final int CACHE_VERSION = 1;
    private static final int MAX_RECENT_SEEDS = 5;
    private static final int MAX_CACHED_ITEMS = 60;

    private static final ExecutorService DISK_EXECUTOR = Executors.newSingleThreadExecutor();

    private static boolean diskLoaded;
    private static List<FeedItem> cachedFeedItems;
    private static String cachedContinuationToken;
    private static boolean cachedHasMorePage;
    private static JSONObject cachedInnerTubeContext;
    private static String cachedInnerTubeApiKey;
    private static long cachedSavedAtMs;
    private static final Deque<String> recentSeedQueries = new ArrayDeque<>();

    private HomeFeedCache() {
    }

    public static synchronized void recordSeedQuery(@Nullable String seedQuery) {
        if (seedQuery == null) return;
        String trimmed = seedQuery.trim();
        if (trimmed.isEmpty()) return;
        recentSeedQueries.removeFirstOccurrence(trimmed);
        recentSeedQueries.addLast(trimmed);
        while (recentSeedQueries.size() > MAX_RECENT_SEEDS) {
            recentSeedQueries.removeFirst();
        }
    }

    @NonNull
    public static synchronized List<String> getRecentSeedQueries() {
        return new ArrayList<>(recentSeedQueries);
    }

    public static synchronized boolean hasCachedFeed() {
        return cachedFeedItems != null && !cachedFeedItems.isEmpty();
    }

    public static synchronized long getSavedAtMs() {
        return cachedSavedAtMs;
    }

    public static synchronized void loadFromDisk(@NonNull Context context) {
        if (diskLoaded || hasCachedFeed()) {
            diskLoaded = true;
            return;
        }
        diskLoaded = true;
        File cacheFile = new File(context.getCacheDir(), CACHE_FILE_NAME);
        if (!cacheFile.exists() || !cacheFile.isFile()) {
            return;
        }
        try {
            String raw = readFile(cacheFile);
            if (raw.isEmpty()) return;
            JSONObject root = new JSONObject(raw);
            if (root.optInt("version", 0) != CACHE_VERSION) {
                return;
            }
            JSONArray itemsArray = root.optJSONArray("items");
            List<FeedItem> parsedItems = deserializeFeedItems(itemsArray);
            if (parsedItems.isEmpty()) {
                return;
            }
            cachedFeedItems = parsedItems;
            cachedContinuationToken = root.optString("continuationToken", "");
            cachedHasMorePage = root.optBoolean("hasMorePage", false) && !cachedContinuationToken.isEmpty();
            cachedSavedAtMs = root.optLong("savedAtMs", 0L);

            String ctxStr = root.optString("innerTubeContext", "");
            if (!ctxStr.isEmpty()) {
                cachedInnerTubeContext = new JSONObject(ctxStr);
            }
            String apiKey = root.optString("innerTubeApiKey", "");
            if (!apiKey.isEmpty()) {
                cachedInnerTubeApiKey = apiKey;
            }

            JSONArray seedsArray = root.optJSONArray("recentSeedQueries");
            if (seedsArray != null) {
                recentSeedQueries.clear();
                for (int i = 0; i < seedsArray.length(); i++) {
                    String seed = seedsArray.optString(i, "").trim();
                    if (!seed.isEmpty()) {
                        recentSeedQueries.addLast(seed);
                        while (recentSeedQueries.size() > MAX_RECENT_SEEDS) {
                            recentSeedQueries.removeFirst();
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to load home feed cache from disk", e);
        }
    }

    public static void save(@NonNull Context context,
                            @NonNull List<FeedItem> feedItems,
                            @Nullable String continuationToken,
                            boolean hasMorePage,
                            @Nullable JSONObject innerTubeContext,
                            @Nullable String innerTubeApiKey) {
        if (feedItems.isEmpty()) return;

        final Context appContext = context.getApplicationContext();
        final List<FeedItem> cappedItems;
        final String tokenCopy;
        final boolean hasMoreCopy;
        final JSONObject ctxCopy;
        final String apiKeyCopy;
        final long savedAtCopy;
        final List<String> seedsCopy;

        synchronized (HomeFeedCache.class) {
            int count = Math.min(feedItems.size(), MAX_CACHED_ITEMS);
            cappedItems = new ArrayList<>(feedItems.subList(0, count));
            tokenCopy = continuationToken != null ? continuationToken : "";
            hasMoreCopy = hasMorePage && !tokenCopy.isEmpty();
            ctxCopy = innerTubeContext;
            apiKeyCopy = innerTubeApiKey;
            savedAtCopy = System.currentTimeMillis();
            seedsCopy = new ArrayList<>(recentSeedQueries);

            cachedFeedItems = cappedItems;
            cachedContinuationToken = tokenCopy;
            cachedHasMorePage = hasMoreCopy;
            cachedInnerTubeContext = ctxCopy;
            cachedInnerTubeApiKey = apiKeyCopy;
            cachedSavedAtMs = savedAtCopy;
            diskLoaded = true;
        }

        DISK_EXECUTOR.execute(() -> writeSnapshotToDisk(
                appContext,
                cappedItems,
                tokenCopy,
                hasMoreCopy,
                ctxCopy,
                apiKeyCopy,
                savedAtCopy,
                seedsCopy
        ));
    }

    public static synchronized void saveInnerTubeCredentials(@Nullable JSONObject innerTubeContext,
                                                             @Nullable String innerTubeApiKey) {
        if (innerTubeContext != null) {
            cachedInnerTubeContext = innerTubeContext;
        }
        if (innerTubeApiKey != null && !innerTubeApiKey.trim().isEmpty()) {
            cachedInnerTubeApiKey = innerTubeApiKey;
        }
    }

    @Nullable
    public static synchronized List<FeedItem> getFeedItems() {
        return cachedFeedItems != null ? new ArrayList<>(cachedFeedItems) : null;
    }

    @Nullable
    public static synchronized String getContinuationToken() {
        return cachedContinuationToken;
    }

    public static synchronized boolean hasMorePage() {
        return cachedHasMorePage;
    }

    @Nullable
    public static synchronized JSONObject getInnerTubeContext() {
        return cachedInnerTubeContext;
    }

    @Nullable
    public static synchronized String getInnerTubeApiKey() {
        return cachedInnerTubeApiKey;
    }

    private static void writeSnapshotToDisk(@NonNull Context appContext,
                                            @NonNull List<FeedItem> items,
                                            @NonNull String continuationToken,
                                            boolean hasMorePage,
                                            @Nullable JSONObject innerTubeContext,
                                            @Nullable String innerTubeApiKey,
                                            long savedAtMs,
                                            @NonNull List<String> recentSeeds) {
        File cacheDir = appContext.getCacheDir();
        File targetFile = new File(cacheDir, CACHE_FILE_NAME);
        File tempFile = new File(cacheDir, TEMP_FILE_NAME);
        try {
            JSONObject root = new JSONObject();
            root.put("version", CACHE_VERSION);
            root.put("savedAtMs", savedAtMs);
            root.put("continuationToken", continuationToken);
            root.put("hasMorePage", hasMorePage);
            if (innerTubeContext != null) {
                root.put("innerTubeContext", innerTubeContext.toString());
            }
            if (innerTubeApiKey != null && !innerTubeApiKey.isEmpty()) {
                root.put("innerTubeApiKey", innerTubeApiKey);
            }
            JSONArray seedsArray = new JSONArray();
            for (String seed : recentSeeds) {
                seedsArray.put(seed);
            }
            root.put("recentSeedQueries", seedsArray);
            root.put("items", serializeFeedItems(items));

            byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                fos.write(bytes);
                fos.flush();
            }
            if (!tempFile.renameTo(targetFile)) {
                if (targetFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    targetFile.delete();
                }
                if (!tempFile.renameTo(targetFile)) {
                    try (FileOutputStream fos = new FileOutputStream(targetFile)) {
                        fos.write(bytes);
                        fos.flush();
                    }
                    //noinspection ResultOfMethodCallIgnored
                    tempFile.delete();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to write home feed cache to disk", e);
            if (tempFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
        }
    }

    @NonNull
    private static JSONArray serializeFeedItems(@NonNull List<FeedItem> items) throws Exception {
        JSONArray array = new JSONArray();
        for (FeedItem item : items) {
            if (item instanceof FeedItem.VideoCard) {
                MediaItem video = ((FeedItem.VideoCard) item).video;
                if (video == null) continue;
                JSONObject obj = new JSONObject();
                obj.put("type", "video");
                obj.put("video", serializeMediaItem(video));
                array.put(obj);
            } else if (item instanceof FeedItem.ReelsShelf) {
                List<MediaItem> reels = ((FeedItem.ReelsShelf) item).reels;
                if (reels == null || reels.isEmpty()) continue;
                JSONObject obj = new JSONObject();
                obj.put("type", "reels");
                JSONArray reelsArray = new JSONArray();
                for (MediaItem reel : reels) {
                    if (reel == null) continue;
                    reelsArray.put(serializeMediaItem(reel));
                }
                if (reelsArray.length() == 0) continue;
                obj.put("reels", reelsArray);
                array.put(obj);
            }
        }
        return array;
    }

    @NonNull
    private static JSONObject serializeMediaItem(@NonNull MediaItem item) throws Exception {
        JSONObject obj = new JSONObject();
        putIfNotNull(obj, "id", item.id);
        putIfNotNull(obj, "title", item.title);
        putIfNotNull(obj, "thumbnailUrl", item.thumbnailUrl);
        putIfNotNull(obj, "channelName", item.channelName);
        putIfNotNull(obj, "duration", item.duration);
        putIfNotNull(obj, "views", item.views);
        putIfNotNull(obj, "publishedTime", item.publishedTime);
        obj.put("isReel", item.isReel);
        putIfNotNull(obj, "channelThumbnail", item.channelThumbnail);
        return obj;
    }

    private static void putIfNotNull(@NonNull JSONObject obj, @NonNull String key, @Nullable String value) throws Exception {
        if (value != null) {
            obj.put(key, value);
        }
    }

    @NonNull
    private static List<FeedItem> deserializeFeedItems(@Nullable JSONArray array) {
        List<FeedItem> result = new ArrayList<>();
        if (array == null) return result;
        int count = Math.min(array.length(), MAX_CACHED_ITEMS);
        for (int i = 0; i < count; i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj == null) continue;
            String type = obj.optString("type", "");
            if ("video".equals(type)) {
                JSONObject videoObj = obj.optJSONObject("video");
                if (videoObj == null) continue;
                MediaItem video = deserializeMediaItem(videoObj);
                if (video != null) {
                    result.add(new FeedItem.VideoCard(video));
                }
            } else if ("reels".equals(type)) {
                JSONArray reelsArray = obj.optJSONArray("reels");
                if (reelsArray == null || reelsArray.length() == 0) continue;
                List<MediaItem> reels = new ArrayList<>();
                for (int j = 0; j < reelsArray.length(); j++) {
                    JSONObject reelObj = reelsArray.optJSONObject(j);
                    if (reelObj == null) continue;
                    MediaItem reel = deserializeMediaItem(reelObj);
                    if (reel != null) {
                        reels.add(reel);
                    }
                }
                if (!reels.isEmpty()) {
                    result.add(new FeedItem.ReelsShelf(reels));
                }
            }
        }
        return result;
    }

    @Nullable
    private static MediaItem deserializeMediaItem(@NonNull JSONObject obj) {
        String id = obj.optString("id", "");
        if (id.isEmpty()) return null;
        MediaItem item = new MediaItem();
        item.id = id;
        item.title = optNullableString(obj, "title");
        item.thumbnailUrl = optNullableString(obj, "thumbnailUrl");
        item.channelName = optNullableString(obj, "channelName");
        item.duration = optNullableString(obj, "duration");
        item.views = optNullableString(obj, "views");
        item.publishedTime = optNullableString(obj, "publishedTime");
        item.isReel = obj.optBoolean("isReel", false);
        item.channelThumbnail = optNullableString(obj, "channelThumbnail");
        return item;
    }

    @Nullable
    private static String optNullableString(@NonNull JSONObject obj, @NonNull String key) {
        if (!obj.has(key) || obj.isNull(key)) return null;
        return obj.optString(key, null);
    }

    @NonNull
    private static String readFile(@NonNull File file) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            char[] buffer = new char[4096];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                sb.append(buffer, 0, read);
            }
        }
        return sb.toString();
    }
}
