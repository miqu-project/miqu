package com.anis.android.watch.scrappers.nextpage;

import android.content.Context;

import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import org.json.JSONObject;

import okhttp3.Request;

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

            Request request = ScrapperHttpClient.buildInnerTubePostRequest(context, nextPageUrl, requestBody);
            ScrapperHttpClient.enqueueJsonDedup(context, "SEARCH:" + continuationToken, request, new ScrapperHttpClient.JsonCallback() {
                @Override
                public void onSuccess(JSONObject json) {
                    if (callback != null) callback.onSuccess(json);
                }

                @Override
                public void onError(Exception e) {
                    if (callback != null) callback.onError(e);
                }
            });
        } catch (Exception e) {
            if (callback != null) callback.onError(e);
        }
    }
}
