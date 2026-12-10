package com.anis.android.watch.scrappers.commonUtils;

import android.content.Context;

import com.android.volley.DefaultRetryPolicy;
import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.toolbox.Volley;

import java.util.HashMap;
import java.util.Map;

/**
 * Shared Volley RequestQueue and default request configuration for YouTube scrapers.
 */
public final class ScrapperHttpClient {

    private static final int TIMEOUT_MS = 15_000;
    private static final int MAX_RETRIES = 1;
    private static volatile RequestQueue requestQueue;

    public static final String MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private ScrapperHttpClient() {}

    public static RequestQueue getQueue(Context context) {
        if (requestQueue == null) {
            synchronized (ScrapperHttpClient.class) {
                if (requestQueue == null) {
                    requestQueue = Volley.newRequestQueue(context.getApplicationContext());
                }
            }
        }
        return requestQueue;
    }

    public static <T> Request<T> applyDefaults(Request<T> request) {
        request.setRetryPolicy(new DefaultRetryPolicy(
                TIMEOUT_MS,
                MAX_RETRIES,
                DefaultRetryPolicy.DEFAULT_BACKOFF_MULT
        ));
        request.setShouldCache(false);
        return request;
    }

    public static Map<String, String> defaultHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", MOBILE_USER_AGENT);
        headers.put("Accept-Language", "en-US,en;q=0.9");
        return headers;
    }
}
