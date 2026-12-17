package com.anis.android.watch.scrappers.singlevideobyid;

import android.content.Context;
import android.util.LruCache;

import org.json.JSONObject;

public class SingeVideoDetailsScrapperMain {
    private static final int CACHE_MAX_ENTRIES = 80;
    private static final LruCache<String, JSONObject> DETAILS_CACHE = new LruCache<>(CACHE_MAX_ENTRIES);

    private final OnSingleScrapCompleteListener listener;

    public SingeVideoDetailsScrapperMain(OnSingleScrapCompleteListener listener) {
        this.listener = listener;
    }

    public interface OnSingleScrapCompleteListener {
        void onScrapSuccess(JSONObject result);
        void onScrapError(Exception e);
    }

    public void StartScrapping(Context context, JSONObject innerTubeContext, String apikey, String videoId) {
        String cacheKey = buildCacheKey("FULL", videoId);
        if (deliverFromCache(cacheKey)) {
            return;
        }
        HttpPostSingleVideo.fetchVideoDetails(context, apikey, videoId, innerTubeContext,
                buildDetailsCallback(cacheKey, videoId));
    }

    /**
     * Fetches single-video metadata via {@code youtubei/v1/next} only (no {@code v1/player} calls).
     */
    public void StartNextOnly(Context context, JSONObject innerTubeContext, String apikey, String videoId) {
        String fullKey = buildCacheKey("FULL", videoId);
        if (deliverFromCache(fullKey)) {
            return;
        }
        String nextKey = buildCacheKey("NEXT", videoId);
        if (deliverFromCache(nextKey)) {
            return;
        }
        HttpPostSingleVideo.fetchVideoDetailsNextOnly(context, apikey, videoId, innerTubeContext,
                buildDetailsCallback(nextKey, videoId));
    }

    private String buildCacheKey(String prefix, String videoId) {
        return (videoId != null && !videoId.isEmpty()) ? prefix + ":" + videoId : null;
    }

    private boolean deliverFromCache(String cacheKey) {
        if (cacheKey == null) return false;
        JSONObject cached = DETAILS_CACHE.get(cacheKey);
        if (cached != null) {
            if (listener != null) listener.onScrapSuccess(cached);
            return true;
        }
        return false;
    }

    private HttpPostSingleVideo.SingleVideoDetailsCallback buildDetailsCallback(String cacheKey, String videoId) {
        return new HttpPostSingleVideo.SingleVideoDetailsCallback() {
            @Override
            public void onSuccess(JSONObject videoDetails) {
                JSONObject result = ParserSingleVideo.extractDetails(videoDetails);
                if (cacheKey != null && result.length() > 0 && !result.optString("title", "").isEmpty()) {
                    DETAILS_CACHE.put(cacheKey, result);
                }
                if (listener != null) listener.onScrapSuccess(result);
            }

            @Override
            public void onError(Exception error) {
                if (listener != null) listener.onScrapError(error);
            }
        };
    }
}
