package com.anis.android.watch.scrappers.nextpage;

import android.content.Context;

import com.anis.android.watch.scrappers.initialpage.Parser;

import org.json.JSONArray;
import org.json.JSONObject;

public class NextPageScrapperMain {

    private final OnScrapCompleteListener listener;

    public NextPageScrapperMain(OnScrapCompleteListener listener) {
        this.listener = listener;
    }

    public interface OnScrapCompleteListener {
        void onScrapSuccess(JSONObject result);
        void onScrapError(Exception e);
    }

    public void StartScrapping(Context AppContext, JSONObject innertubeContext, String innertubeApiKey, String continuationToken) {
        HttpPost.fetchResponse(AppContext, innertubeContext, innertubeApiKey, continuationToken, new HttpPost.Callback() {
            @Override
            public void onSuccess(JSONObject responseJson) {
                try {
                    ParserForNextPage.ParsedFeed parsedFeed = ParserForNextPage.parseFeed(responseJson);
                    JSONObject continuationData = ParserForNextPage.extractContinuationFromResponse(responseJson);

                    JSONObject result = new JSONObject();
                    result.put("status", "success");
                    result.put("feed_items", parsedFeed.feedItems);
                    result.put("video_count", parsedFeed.videos.length());
                    result.put("videos", parsedFeed.videos);
                    result.put("reels", parsedFeed.reels);
                    result.put("reels_count", parsedFeed.reels.length());
                    result.put("continuation", continuationData.optString("continuation", ""));
                    result.put("clickTrackingParams", continuationData.optString("clickTrackingParams", ""));
                    if (listener != null) listener.onScrapSuccess(result);

                } catch (Exception e) {
                    if (listener != null) listener.onScrapError(e);
                }

            }

            @Override
            public void onError(Exception e) {
                if (listener != null) listener.onScrapError(e);

            }
        });


    }

}
