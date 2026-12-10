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
        if (videoId != null && !videoId.isEmpty()) {
            JSONObject cached = DETAILS_CACHE.get(videoId);
            if (cached != null) {
                if (listener != null) listener.onScrapSuccess(cached);
                return;
            }
        }

        HttpPostSingleVideo.fetchVideoDetails(context, apikey, videoId, innerTubeContext, new HttpPostSingleVideo.SingleVideoDetailsCallback() {
            @Override
            public void onSuccess(JSONObject videoDetails) {
                JSONObject result = ParserSingleVideo.extractDetails(videoDetails);
                if (videoId != null && !videoId.isEmpty() && result.length() > 0 && !result.optString("title", "").isEmpty()) {
                    DETAILS_CACHE.put(videoId, result);
                }
                if (listener != null) listener.onScrapSuccess(result);
            }

            @Override
            public void onError(Exception error) {
                if (listener != null) listener.onScrapError(error);
            }
        });
    }
}
