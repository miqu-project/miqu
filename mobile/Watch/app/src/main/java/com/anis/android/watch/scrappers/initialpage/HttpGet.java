package com.anis.android.watch.scrappers.initialpage;

import android.content.Context;

import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.toolbox.StringRequest;
import com.android.volley.toolbox.Volley;

/**
 * Fetches raw HTML asynchronously using Volley.
 */
public class HttpGet {

    public interface Callback {
        void onSuccess(String html);
        void onError(Exception e);
    }

    public static void fetch(Context context, String url, Callback callback) {
        try {
            RequestQueue queue = Volley.newRequestQueue(context);

            StringRequest request = new StringRequest(
                    Request.Method.GET,
                    url,
                    callback::onSuccess,
                    callback::onError
            );

            queue.add(request);
        } catch (Exception e) {
            callback.onError(e);
        }
    }
}
