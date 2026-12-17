package com.anis.android.watch.scrappers.singlevideobyid;

import android.content.Context;

import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import org.json.JSONObject;

import okhttp3.Request;

public class HttpPostSingleVideo {

    public interface SingleVideoDetailsCallback {
        void onSuccess(JSONObject videoDetails);
        void onError(Exception error);
    }

    public static void fetchVideoDetails(
            Context context,
            String apiKey,
            String videoId,
            JSONObject innertubeContext,
            SingleVideoDetailsCallback callback
    ) {
        if (!hasValidParams(context, apiKey, videoId, innertubeContext, callback)) {
            return;
        }

        String playerUrl = "https://m.youtube.com/youtubei/v1/player?key=" + apiKey;
        enqueueInnerTubePost(context, playerUrl, "PLAYER:", videoId, innertubeContext, new ScrapperHttpClient.JsonCallback() {
            @Override
            public void onSuccess(JSONObject json) {
                if (hasUsablePlayerMetadata(json)) {
                    if (callback != null) callback.onSuccess(json);
                } else {
                    fetchVideoDetailsNextOnly(context, apiKey, videoId, innertubeContext, callback);
                }
            }

            @Override
            public void onError(Exception error) {
                fetchVideoDetailsNextOnly(context, apiKey, videoId, innertubeContext, callback);
            }
        }, callback);
    }

    /**
     * Fetches lightweight watch-next metadata solely via {@code youtubei/v1/next},
     * never touching {@code youtubei/v1/player}.
     */
    public static void fetchVideoDetailsNextOnly(
            Context context,
            String apiKey,
            String videoId,
            JSONObject innertubeContext,
            SingleVideoDetailsCallback callback
    ) {
        if (!hasValidParams(context, apiKey, videoId, innertubeContext, callback)) {
            return;
        }

        String nextUrl = "https://m.youtube.com/youtubei/v1/next?key=" + apiKey;
        enqueueInnerTubePost(context, nextUrl, "NEXT:", videoId, innertubeContext, new ScrapperHttpClient.JsonCallback() {
            @Override
            public void onSuccess(JSONObject json) {
                if (callback != null) callback.onSuccess(json);
            }

            @Override
            public void onError(Exception error) {
                if (callback != null) callback.onError(error);
            }
        }, callback);
    }

    private static boolean hasValidParams(
            Context context,
            String apiKey,
            String videoId,
            JSONObject innertubeContext,
            SingleVideoDetailsCallback callback
    ) {
        if (context == null || innertubeContext == null
                || apiKey == null || apiKey.isEmpty()
                || videoId == null || videoId.isEmpty()) {
            if (callback != null) {
                callback.onError(new IllegalArgumentException("Missing required InnerTube parameters"));
            }
            return false;
        }
        return true;
    }

    private static void enqueueInnerTubePost(
            Context context,
            String url,
            String dedupPrefix,
            String videoId,
            JSONObject innertubeContext,
            ScrapperHttpClient.JsonCallback jsonCallback,
            SingleVideoDetailsCallback errorFallback
    ) {
        try {
            JSONObject postData = new JSONObject();
            postData.put("context", innertubeContext);
            postData.put("videoId", videoId);

            Request request = ScrapperHttpClient.buildInnerTubePostRequest(context, url, postData);
            ScrapperHttpClient.enqueueJsonDedup(context, dedupPrefix + videoId, request, jsonCallback);
        } catch (Exception e) {
            if (errorFallback != null) errorFallback.onError(e);
        }
    }

    private static boolean hasUsablePlayerMetadata(JSONObject json) {
        if (json == null) return false;
        if (json.has("videoDetails") || json.has("microformat")) {
            return true;
        }
        JSONObject playability = json.optJSONObject("playabilityStatus");
        if (playability != null) {
            String status = playability.optString("status", "");
            if ("LOGIN_REQUIRED".equalsIgnoreCase(status) || "ERROR".equalsIgnoreCase(status)) {
                return false;
            }
        }
        return false;
    }
}
