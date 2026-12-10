package com.miqu.android.search.assistant;

import android.util.Log;

import com.miqu.android.search.HttpClientProvider;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class OllamaStreamer {

    private static final String OLLAMA_URL = "http://127.0.0.1:11434/api/generate";
    private static final String TAG = "OllamaStreamer";

    public interface OllamaCallback {
        void onChunkReceived(String chunk);
        void onError(String error);
        void onDone();
    }

    public static void streamResponse(String model, String prompt, OllamaCallback callback) {
        new Thread(() -> {
            try {
                JSONObject jsonBody = new JSONObject();
                jsonBody.put("model", model);
                jsonBody.put("prompt", prompt);
                jsonBody.put("stream", true);

                RequestBody body = RequestBody.create(
                        MediaType.get("application/json; charset=utf-8"),
                        jsonBody.toString()
                );
                Request request = new Request.Builder()
                        .url(OLLAMA_URL)
                        .post(body)
                        .build();

                try (Response response = HttpClientProvider.getLocalClient().newCall(request).execute();
                     ResponseBody responseBody = response.body()) {
                    if (!response.isSuccessful() || responseBody == null) {
                        callback.onError("Error: HTTP " + response.code());
                        return;
                    }
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(responseBody.byteStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            String trimmed = line.trim();
                            if (trimmed.isEmpty()) {
                                continue;
                            }
                            try {
                                JSONObject jsonObject = new JSONObject(trimmed);
                                if (jsonObject.has("response")) {
                                    callback.onChunkReceived(jsonObject.getString("response"));
                                }
                                if (jsonObject.has("done") && jsonObject.getBoolean("done")) {
                                    callback.onDone();
                                    break;
                                }
                            } catch (JSONException e) {
                                Log.e(TAG, "Failed to parse JSON: " + e.getMessage());
                                callback.onError("Failed to parse server response.");
                            }
                        }
                    }
                }
            } catch (IOException | JSONException e) {
                Log.e(TAG, "Error: " + e.getMessage());
                callback.onError("Failed to connect to Ollama: " + e.getMessage());
            }
        }).start();
    }
}
