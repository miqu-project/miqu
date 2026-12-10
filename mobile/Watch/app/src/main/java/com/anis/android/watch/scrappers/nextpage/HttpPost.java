package com.anis.android.watch.scrappers.nextpage;

import android.content.Context;

import com.android.volley.Request;
import com.android.volley.toolbox.JsonObjectRequest;
import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import org.json.JSONObject;

import java.util.Map;

public class HttpPost {

    public interface Callback {
        void onSuccess(JSONObject responseJson);
        void onError(Exception e);
    }

    public static void fetchResponse(
            Context context,
            JSONObject innerTubeContext,
            String apiKey,
            String continuationToken,
            Callback callback
    ) {
        if (context == null || innerTubeContext == null
                || apiKey == null || apiKey.isEmpty()
                || continuationToken == null || continuationToken.isEmpty()) {
            if (callback != null) {
                callback.onError(new IllegalArgumentException("Missing required InnerTube continuation parameters"));
            }
            return;
        }

        try {
            String nextPageUrl = "https://m.youtube.com/youtubei/v1/search?key=" + apiKey;
            JSONObject requestBody = new JSONObject();
            requestBody.put("context", innerTubeContext);
            requestBody.put("continuation", continuationToken);

            JsonObjectRequest jsonRequest = new JsonObjectRequest(
                    Request.Method.POST,
                    nextPageUrl,
                    requestBody,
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

            ScrapperHttpClient.applyDefaults(jsonRequest);
            ScrapperHttpClient.getQueue(context).add(jsonRequest);
        } catch (Exception e) {
            if (callback != null) callback.onError(e);
        }
    }
}
