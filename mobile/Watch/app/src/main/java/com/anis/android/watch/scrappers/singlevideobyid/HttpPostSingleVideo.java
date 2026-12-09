package com.anis.android.watch.scrappers.singlevideobyid;

import android.content.Context;

import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.toolbox.JsonObjectRequest;
import com.android.volley.toolbox.Volley;

import org.json.JSONException;
import org.json.JSONObject;

public class HttpPostSingleVideo {

    public interface SingleVideoDetailsCallback {
        void onSuccess(JSONObject videoDetails);
        void onError(Exception error);
    }


    public static void fetchVideoDetails(Context context, String apiKey, String videoId, JSONObject innertubeContext, SingleVideoDetailsCallback callback) {
        String url = "https://www.youtube.com/youtubei/v1/player?key=" + apiKey;
        RequestQueue requestQueue = Volley.newRequestQueue(context);
        try {
            // Build POST body
            JSONObject postData = new JSONObject();
            postData.put("context", innertubeContext);
            postData.put("videoId", videoId);

            JsonObjectRequest jsonObjectRequest = new JsonObjectRequest(
                    Request.Method.POST,
                    url,
                    postData,
                    callback::onSuccess,
                    callback::onError
            );

            requestQueue.add(jsonObjectRequest);

        } catch (JSONException e) {
            callback.onError(e);
        }
    }
}
