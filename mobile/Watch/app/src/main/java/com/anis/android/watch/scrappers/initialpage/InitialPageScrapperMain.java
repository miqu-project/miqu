package com.anis.android.watch.scrappers.initialpage;

import android.content.Context;

import com.anis.android.watch.log.SaveUtil;
import com.anis.android.watch.scrappers.commonUtils.JsonUtils;
import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import org.json.JSONArray;
import org.json.JSONObject;

public class InitialPageScrapperMain {

    private final OnScrapCompleteListener listener;

    public InitialPageScrapperMain(OnScrapCompleteListener listener) {
        this.listener = listener;
    }

    public interface OnScrapCompleteListener {
        void onScrapSuccess(JSONObject result);
        void onScrapError(Exception e);
    }

    public void startScraping(Context context, String searchUrl) {
        HttpGet.fetch(context, searchUrl, new HttpGet.Callback() {
            @Override
            public void onSuccess(String html) {
                try {
                    String decodedJson = GetInitialData.extractInitialData(html);
                    JSONObject ytInitialJson = JsonUtils.parseJsonSafely(decodedJson);
                    JSONObject ytcfgParameters = YtcfgExtractor.extractAndDecodeYtCfg(html);
                    ScrapperHttpClient.updateSessionMetadata(ytcfgParameters);
                    SaveUtil.saveToStorage(context,ytcfgParameters.toString(),"ytcfg_parameters.json");

                    if (ytInitialJson == null) {
                        throw new IllegalStateException("Failed to extract ytInitialData JSON from response");
                    }

                    Parser.ParsedFeed parsedFeed = Parser.parseFeed(ytInitialJson);
                    JSONObject continuation = Parser.extractContinuation(ytInitialJson);

                    JSONObject result = new JSONObject();
                    result.put("status", "success");
                    result.put("feed_items", parsedFeed.feedItems);
                    result.put("video_count", parsedFeed.videos.length());
                    result.put("videos", parsedFeed.videos);
                    result.put("reels_count", parsedFeed.reels.length());
                    result.put("reels", parsedFeed.reels);
                    result.put("ytcfg", ytcfgParameters);

                    if (continuation.has("continuation")) {
                        result.put("continuation", continuation.optString("continuation"));
                        result.put("clickTrackingParams", continuation.optString("clickTrackingParams"));
                    }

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
