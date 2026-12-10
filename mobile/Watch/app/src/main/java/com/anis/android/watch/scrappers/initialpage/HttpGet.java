package com.anis.android.watch.scrappers.initialpage;

import android.content.Context;

import com.android.volley.Request;
import com.android.volley.toolbox.StringRequest;
import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import java.util.Map;

/**
 * Fetches raw HTML asynchronously using Volley.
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
            StringRequest request = new StringRequest(
                    Request.Method.GET,
                    url,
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

            ScrapperHttpClient.applyDefaults(request);
            ScrapperHttpClient.getQueue(context).add(request);
        } catch (Exception e) {
            if (callback != null) callback.onError(e);
        }
    }
}
