package com.anis.android.search.textprocessors.define;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

public class DictionaryApiClient {

    // Method to make the HTTP call and fetch the full definition data
    public void fetchFullData(String text, DictionaryApiCallback callback) {
        // Build the URL dynamically using the given text
        String url = "https://api.dictionaryapi.dev/api/v2/entries/en/" + text;

        // Create OkHttpClient instance
        OkHttpClient client = new OkHttpClient();

        // Create the request
        Request request = new Request.Builder()
                .url(url)
                .build();

        // Execute the request asynchronously
        client.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(okhttp3.Call call, java.io.IOException e) {
                // Handle failure (e.g., network error)
                callback.onFailure("Network Error: " + e.getMessage());
            }

            @Override
            public void onResponse(okhttp3.Call call, Response response) throws java.io.IOException {
                // Check if the response is successful
                if (response.isSuccessful()) {
                    try {
                        // Parse the response body (JSON format)
                        String responseBody = response.body().string();

                        // Parse the JSON response
                        JSONArray jsonArray = new JSONArray(responseBody);

                        // Extract the first entry from the array (assuming there's at least one result)
                        JSONObject firstEntry = jsonArray.getJSONObject(0);

                        // Initialize a StringBuilder to construct the final output
                        StringBuilder output = new StringBuilder();

                        // Add word
                        String word = firstEntry.getString("word");
                        output.append("Word: ").append(word).append("\n\n");

                        // Add meanings and examples
                        JSONArray meanings = firstEntry.getJSONArray("meanings");
                        for (int i = 0; i < meanings.length(); i++) {
                            JSONObject meaning = meanings.getJSONObject(i);
                            String partOfSpeech = meaning.getString("partOfSpeech");
                            output.append("Part of Speech: ").append(partOfSpeech).append("\n");

                            // Add definitions
                            JSONArray definitions = meaning.getJSONArray("definitions");
                            for (int j = 0; j < definitions.length(); j++) {
                                JSONObject definition = definitions.getJSONObject(j);
                                output.append("- Definition: ").append(definition.getString("definition")).append("\n");

                                // Add examples if available
                                if (definition.has("example")) {
                                    output.append("  Example: ").append(definition.getString("example")).append("\n");
                                }
                            }
                            output.append("\n");

                            // Add synonyms if available
                            if (meaning.has("synonyms")) {
                                JSONArray synonyms = meaning.getJSONArray("synonyms");
                                if (synonyms.length() > 0) {
                                    output.append("  Synonyms: ");
                                    for (int k = 0; k < synonyms.length(); k++) {
                                        output.append(synonyms.getString(k));
                                        if (k < synonyms.length() - 1) {
                                            output.append(", ");
                                        }
                                    }
                                    output.append("\n");
                                }
                            }
                        }

                        // Return the constructed output to the callback
                        callback.onSuccess(output.toString());

                    } catch (Exception e) {
                        // Handle any JSON parsing error
                        callback.onFailure("Error parsing the response: " + e.getMessage());
                    }
                } else {
                    // Handle response error
                    callback.onFailure("Request failed with status code: " + response.code());
                }
            }
        });
    }

    public interface DictionaryApiCallback {
        void onSuccess(String result);
        void onFailure(String errorMessage);
    }
}
