package com.anis.android.watch.scrappers.nextpage;

import android.content.Context;

import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.toolbox.JsonObjectRequest;
import com.android.volley.toolbox.Volley;

import org.json.JSONException;
import org.json.JSONObject;

public class HttpPost {

    public interface Callback {
        void onSuccess(JSONObject responseJson);
        void onError(Exception e);
    }

    public static void fetchResponse(Context context, JSONObject innerTubeContext, String apiKey, String continuationToken, Callback callback) {

        try {
            String nextPageUrl = "https://m.youtube.com/youtubei/v1/search?key=" + apiKey;
            JSONObject requestBody = new JSONObject();
            try {
                requestBody.put("context", innerTubeContext);
                requestBody.put("continuation", continuationToken);
            } catch (JSONException e) {

                return;
            }
            RequestQueue queue = Volley.newRequestQueue(context);
            JsonObjectRequest jsonRequest = new JsonObjectRequest(
                    Request.Method.POST,
                    nextPageUrl,
                    requestBody,
                    callback::onSuccess,
                    callback::onError
            );

            queue.add(jsonRequest);

        } catch (Exception e) {
            callback.onError(e);
        }
    }
}
