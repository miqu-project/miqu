package com.anis.android.watch.home.homeutils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.home.model.FeedItem;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Process-scoped in-memory cache for the home feed.
 * Survives Activity finish/recreate while the app process stays alive, and is cleared
 * automatically when the app is force-closed or killed by the system.
 */
public final class HomeFeedCache {

    private static List<FeedItem> cachedFeedItems;
    private static String cachedContinuationToken;
    private static boolean cachedHasMorePage;
    private static JSONObject cachedInnerTubeContext;
    private static String cachedInnerTubeApiKey;

    private HomeFeedCache() {
    }

    public static synchronized boolean hasCachedFeed() {
        return cachedFeedItems != null && !cachedFeedItems.isEmpty();
    }

    public static synchronized void save(@NonNull List<FeedItem> feedItems,
                                         @Nullable String continuationToken,
                                         boolean hasMorePage,
                                         @Nullable JSONObject innerTubeContext,
                                         @Nullable String innerTubeApiKey) {
        if (feedItems.isEmpty()) return;
        cachedFeedItems = new ArrayList<>(feedItems);
        cachedContinuationToken = continuationToken;
        cachedHasMorePage = hasMorePage;
        cachedInnerTubeContext = innerTubeContext;
        cachedInnerTubeApiKey = innerTubeApiKey;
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
}
