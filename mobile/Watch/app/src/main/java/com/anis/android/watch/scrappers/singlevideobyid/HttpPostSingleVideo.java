package com.anis.android.watch.scrappers.singlevideobyid;

import android.content.Context;

import com.android.volley.Request;
import com.android.volley.toolbox.JsonObjectRequest;
import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import org.json.JSONObject;

import java.util.Map;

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

        String url = "https://www.youtube.com/youtubei/v1/player?key=" + apiKey;
        try {
            JSONObject postData = new JSONObject();
            postData.put("context", innertubeContext);
            postData.put("videoId", videoId);

            JsonObjectRequest jsonObjectRequest = new JsonObjectRequest(
                    Request.Method.POST,
                    url,
                    postData,
                    response -> {
                        if (callback != null) callback.onSuccess(response);
                    },
                    error -> {
                        if (callback != null) callback.onError(error);
                    }
            ) {
                @Override
                public Map<String, String> getHeaders() {
                    return ScrapperHttpClient.defaultHeaders();
                }
            };

            ScrapperHttpClient.applyDefaults(jsonObjectRequest);
            ScrapperHttpClient.getQueue(context).add(jsonObjectRequest);
        } catch (Exception e) {
            if (callback != null) callback.onError(e);
        }
    }
}
