package com.miqu.android.thalamus.assistant;

import android.util.Log;

import androidx.annotation.Nullable;

import com.miqu.android.thalamus.HttpClientProvider;
import com.miqu.android.thalamus.ThalamusContract;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class OllamaStreamer {

    private static final String TAG = "OllamaStreamer";

    public interface OllamaCallback {
        void onChunkReceived(String chunk);
        void onError(String error);
        void onDone();
    }

    public static Call streamResponse(String model, String prompt, OllamaCallback callback) {
        return streamResponse(ThalamusContract.DEFAULT_OLLAMA_URL, model, prompt, callback);
    }

    public static Call streamResponse(
            @Nullable String endpointUrl,
            String model,
            String prompt,
            OllamaCallback callback) {
        String resolvedUrl = (endpointUrl != null && !endpointUrl.trim().isEmpty())
                ? endpointUrl.trim()
                : ThalamusContract.DEFAULT_OLLAMA_URL;
        String resolvedModel = (model != null && !model.trim().isEmpty())
                ? model.trim()
                : ThalamusContract.DEFAULT_OLLAMA_MODEL;

        JSONObject jsonBody = new JSONObject();
        try {
            jsonBody.put("model", resolvedModel);
            jsonBody.put("prompt", prompt);
            jsonBody.put("stream", true);
        } catch (JSONException e) {
            Log.e(TAG, "Error: " + e.getMessage());
            callback.onError("Failed to build Ollama request: " + e.getMessage());
            return null;
        }

        RequestBody body = RequestBody.create(
                MediaType.get("application/json; charset=utf-8"),
                jsonBody.toString()
        );
        Request request = new Request.Builder()
                .url(resolvedUrl)
                .post(body)
                .build();
        Call call = HttpClientProvider.getLocalClient().newCall(request);

        new Thread(() -> {
            try (Response response = call.execute();
                 ResponseBody responseBody = response.body()) {
                if (call.isCanceled()) {
                    return;
                }
                if (!response.isSuccessful() || responseBody == null) {
                    callback.onError("Error: HTTP " + response.code());
                    return;
                }
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(responseBody.byteStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (!call.isCanceled() && (line = reader.readLine()) != null) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty()) {
                            continue;
                        }
                        try {
                            JSONObject jsonObject = new JSONObject(trimmed);
                            if (jsonObject.has("response") && !call.isCanceled()) {
                                callback.onChunkReceived(jsonObject.getString("response"));
                            }
                            if (jsonObject.has("done") && jsonObject.getBoolean("done")) {
                                if (!call.isCanceled()) {
                                    callback.onDone();
                                }
                                break;
                            }
                        } catch (JSONException e) {
                            if (!call.isCanceled()) {
                                Log.e(TAG, "Failed to parse JSON: " + e.getMessage());
                                callback.onError("Failed to parse server response.");
                            }
                        }
                    }
                }
            } catch (IOException e) {
                if (call.isCanceled()) {
                    return;
                }
                Log.e(TAG, "Error: " + e.getMessage());
                callback.onError("Failed to connect to Ollama: " + e.getMessage());
            }
        }).start();
        return call;
    }
}
