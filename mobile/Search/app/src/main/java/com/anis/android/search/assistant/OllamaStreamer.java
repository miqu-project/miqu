package com.anis.android.search.assistant;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class OllamaStreamer {

    private static final String OLLAMA_URL = "http://127.0.0.1:11434/api/generate";
    private static final String TAG = "OllamaStreamer";

    // Callback interface to handle real-time updates
    public interface OllamaCallback {
        void onChunkReceived(String chunk);
        void onError(String error);
        void onDone();
    }

    // Fetch a streaming response from Ollama
    public static void streamResponse(String model, String prompt, OllamaCallback callback) {
        new Thread(() -> {
            HttpURLConnection connection = null;
            BufferedReader reader = null;

            try {
                URL url = new URL(OLLAMA_URL);
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setDoOutput(true);

                // Create JSON request
                JSONObject jsonBody = new JSONObject();
                jsonBody.put("model", model);
                jsonBody.put("prompt", prompt);
                jsonBody.put("stream", true);

                // Send POST
                OutputStream os = connection.getOutputStream();
                os.write(jsonBody.toString().getBytes(StandardCharsets.UTF_8));
                os.flush();

                // Read raw stream
                InputStreamReader isr = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8);
                StringBuilder buffer = new StringBuilder();
                int ch;
                while ((ch = isr.read()) != -1) {
                    char c = (char) ch;
                    buffer.append(c);

                    if (c == '\n') { // Newline means maybe a complete JSON object
                        String line = buffer.toString().trim();
                        buffer.setLength(0); // clear buffer

                        if (!line.isEmpty()) {
                            try {
                                JSONObject jsonObject = new JSONObject(line);

                                if (jsonObject.has("response")) {
                                    String response = jsonObject.getString("response");
                                    callback.onChunkReceived(response);
                                }

                                if (jsonObject.has("done") && jsonObject.getBoolean("done")) {
                                    callback.onDone();
                                    break; // If done=true, stop reading
                                }
                            } catch (JSONException e) {
                                Log.e(TAG, "Failed to parse JSON: " + e.getMessage());
                                callback.onError("Failed to parse server response.");
                            }
                        }
                    }
                }

            } catch (IOException e) {
                Log.e(TAG, "Error: " + e.getMessage());
                callback.onError(e.getMessage());
            } catch (JSONException e) {
                callback.onError("Failed to build request JSON.");
            } finally {
                if (connection != null) connection.disconnect();
                try {
                    if (reader != null) reader.close();
                } catch (IOException e) {
                    Log.e(TAG, "Error closing stream: " + e.getMessage());
                }
            }
        }).start();
    }

}