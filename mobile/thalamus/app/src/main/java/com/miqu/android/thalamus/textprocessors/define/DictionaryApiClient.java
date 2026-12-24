package com.miqu.android.thalamus.textprocessors.define;

import android.net.Uri;

import androidx.annotation.NonNull;

import com.miqu.android.thalamus.core.HttpClientProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Fetches English word definitions with connection pooling, timeouts, and an in-memory cache.
 */
public class DictionaryApiClient {

    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    private Call activeCall;

    public static int getCacheSize() {
        return CACHE.size();
    }

    public static void clearCache() {
        CACHE.clear();
    }

    public void fetchFullData(String text, DictionaryApiCallback callback) {
        fetchFullData(text, true, true, true, callback);
    }

    public void fetchSynonyms(String text, DictionaryApiCallback callback) {
        String word = text != null ? text.trim() : "";
        if (word.isEmpty()) {
            callback.onFailure("Please enter a word to look up synonyms for.");
            return;
        }
        String cacheKey = "syn|" + word.toLowerCase();
        enqueueEntryLookup(word, cacheKey, DictionaryApiClient::formatSynonyms,
                "No synonyms found for \"" + word + "\".", callback);
    }

    public void fetchFullData(
            String text,
            boolean showPhonetics,
            boolean showExamples,
            boolean showSynonyms,
            DictionaryApiCallback callback) {
        String word = text != null ? text.trim() : "";
        if (word.isEmpty()) {
            callback.onFailure("Please enter a word to define.");
            return;
        }

        String cacheKey = word.toLowerCase() + "|" + showPhonetics + "|" + showExamples + "|" + showSynonyms;
        enqueueEntryLookup(word, cacheKey,
                body -> formatDefinitions(body, showPhonetics, showExamples, showSynonyms),
                "No definition found for \"" + word + "\".", callback);
    }

    private interface ResponseFormatter {
        String format(String responseBody) throws Exception;
    }

    private void enqueueEntryLookup(
            String word,
            String cacheKey,
            ResponseFormatter formatter,
            String emptyMessage,
            DictionaryApiCallback callback) {
        String cached = CACHE.get(cacheKey);
        if (cached != null) {
            callback.onSuccess(cached);
            return;
        }

        if (activeCall != null) {
            activeCall.cancel();
        }

        String url = "https://api.dictionaryapi.dev/api/v2/entries/en/" + Uri.encode(word);
        Request request = new Request.Builder()
                .url(url)
                .get()
                .build();

        activeCall = HttpClientProvider.getClient().newCall(request);
        activeCall.enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                if (call.isCanceled()) {
                    return;
                }
                callback.onFailure("Could not reach dictionary service. Check your internet connection.");
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                if (call.isCanceled()) {
                    response.close();
                    return;
                }
                try (ResponseBody body = response.body()) {
                    if (response.code() == 404) {
                        callback.onFailure("No definition found for \"" + word + "\".");
                        return;
                    }
                    if (!response.isSuccessful() || body == null) {
                        callback.onFailure("Lookup failed (HTTP " + response.code() + "). Please try again.");
                        return;
                    }
                    String formatted = formatter.format(body.string());
                    if (formatted.isEmpty()) {
                        callback.onFailure(emptyMessage);
                    } else {
                        CACHE.put(cacheKey, formatted);
                        callback.onSuccess(formatted);
                    }
                } catch (Exception e) {
                    callback.onFailure("Could not parse dictionary response.");
                }
            }
        });
    }

    public void cancel() {
        if (activeCall != null) {
            activeCall.cancel();
            activeCall = null;
        }
    }

    private static String formatDefinitions(
            String responseBody,
            boolean showPhonetics,
            boolean showExamples,
            boolean showSynonyms) throws Exception {
        JSONArray jsonArray = new JSONArray(responseBody);
        if (jsonArray.length() == 0) {
            return "";
        }
        JSONObject firstEntry = jsonArray.getJSONObject(0);
        StringBuilder output = new StringBuilder();

        if (showPhonetics) {
            String phonetic = firstEntry.optString("phonetic", "");
            if (!phonetic.isEmpty()) {
                output.append(phonetic).append("\n\n");
            }
        }

        JSONArray meanings = firstEntry.optJSONArray("meanings");
        if (meanings == null) {
            return output.toString().trim();
        }

        for (int i = 0; i < meanings.length(); i++) {
            JSONObject meaning = meanings.getJSONObject(i);
            String partOfSpeech = meaning.optString("partOfSpeech", "");
            if (!partOfSpeech.isEmpty()) {
                output.append(partOfSpeech.toUpperCase()).append("\n");
            }

            JSONArray definitions = meaning.optJSONArray("definitions");
            if (definitions != null) {
                for (int j = 0; j < definitions.length(); j++) {
                    JSONObject def = definitions.getJSONObject(j);
                    output.append(j + 1).append(". ")
                            .append(def.optString("definition", "")).append("\n");
                    if (showExamples) {
                        String example = def.optString("example", "");
                        if (!example.isEmpty()) {
                            output.append("   \"").append(example).append("\"\n");
                        }
                    }
                }
            }

            if (showSynonyms) {
                JSONArray synonyms = meaning.optJSONArray("synonyms");
                if (synonyms != null && synonyms.length() > 0) {
                    output.append("Synonyms: ");
                    int limit = Math.min(synonyms.length(), 6);
                    for (int k = 0; k < limit; k++) {
                        output.append(synonyms.getString(k));
                        if (k < limit - 1) {
                            output.append(", ");
                        }
                    }
                    output.append("\n");
                }
            }
            output.append("\n");
        }
        return output.toString().trim();
    }

    private static String formatSynonyms(String responseBody) throws Exception {
        JSONArray jsonArray = new JSONArray(responseBody);
        if (jsonArray.length() == 0) {
            return "";
        }
        JSONObject firstEntry = jsonArray.getJSONObject(0);
        JSONArray meanings = firstEntry.optJSONArray("meanings");
        if (meanings == null) {
            return "";
        }
        StringBuilder output = new StringBuilder();
        for (int i = 0; i < meanings.length(); i++) {
            JSONObject meaning = meanings.getJSONObject(i);
            JSONArray synonyms = meaning.optJSONArray("synonyms");
            if (synonyms == null || synonyms.length() == 0) {
                continue;
            }
            for (int k = 0; k < synonyms.length(); k++) {
                String syn = synonyms.optString(k, "").trim();
                if (!syn.isEmpty()) {
                    if (output.length() > 0) {
                        output.append(", ");
                    }
                    output.append(syn);
                }
            }
        }
        return output.toString().trim();
    }

    public interface DictionaryApiCallback {
        void onSuccess(String result);
        void onFailure(String errorMessage);
    }
}
