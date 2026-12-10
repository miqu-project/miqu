package com.anis.android.watch.scrappers.initialpage;

import android.content.Context;

import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import okhttp3.Request;

/**
 * Fetches raw HTML asynchronously using OkHttp.
 */
public class HttpGet {

    public interface Callback {
        void onSuccess(String html);
        void onError(Exception e);
    }

    public static void fetch(Context context, String url, Callback callback) {
        if (context == null || url == null || url.isEmpty()) {
            if (callback != null) callback.onError(new IllegalArgumentException("Invalid context or URL"));
            return;
        }
        try {
            Request request = ScrapperHttpClient.buildGetRequest(context, url);
            ScrapperHttpClient.enqueueStringDedup(context, "GET:" + url, request, new ScrapperHttpClient.StringCallback() {
                @Override
                public void onSuccess(String body) {
                    if (callback != null) callback.onSuccess(body);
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
