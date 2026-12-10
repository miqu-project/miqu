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
        if (context == null || innertubeContext == null
                || apiKey == null || apiKey.isEmpty()
                || videoId == null || videoId.isEmpty()) {
            if (callback != null) {
                callback.onError(new IllegalArgumentException("Missing required InnerTube player parameters"));
            }
            return;
        }

        String playerUrl = "https://m.youtube.com/youtubei/v1/player?key=" + apiKey;
        try {
            JSONObject postData = new JSONObject();
            postData.put("context", innertubeContext);
            postData.put("videoId", videoId);

            Request request = ScrapperHttpClient.buildInnerTubePostRequest(context, playerUrl, postData);
            ScrapperHttpClient.enqueueJsonDedup(context, "PLAYER:" + videoId, request, new ScrapperHttpClient.JsonCallback() {
                @Override
                public void onSuccess(JSONObject json) {
                    if (hasUsablePlayerMetadata(json)) {
                        if (callback != null) callback.onSuccess(json);
                    } else {
                        fetchFromNextFallback(context, apiKey, videoId, innertubeContext, callback);
                    }
                }

                @Override
                public void onError(Exception error) {
                    fetchFromNextFallback(context, apiKey, videoId, innertubeContext, callback);
                }
            });
        } catch (Exception e) {
            if (callback != null) callback.onError(e);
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

    private static void fetchFromNextFallback(
            Context context,
            String apiKey,
            String videoId,
            JSONObject innertubeContext,
            SingleVideoDetailsCallback callback
    ) {
        String nextUrl = "https://m.youtube.com/youtubei/v1/next?key=" + apiKey;
        try {
            JSONObject postData = new JSONObject();
            postData.put("context", innertubeContext);
            postData.put("videoId", videoId);

            Request request = ScrapperHttpClient.buildInnerTubePostRequest(context, nextUrl, postData);
            ScrapperHttpClient.enqueueJsonDedup(context, "NEXT:" + videoId, request, new ScrapperHttpClient.JsonCallback() {
                @Override
                public void onSuccess(JSONObject json) {
                    if (callback != null) callback.onSuccess(json);
                }

                @Override
                public void onError(Exception error) {
                    if (callback != null) callback.onError(error);
                }
            });
        } catch (Exception e) {
            if (callback != null) callback.onError(e);
        }
    }
}
