package com.miqu.android.thalamus.websearch;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.miqu.android.thalamus.HttpClientProvider;
import com.miqu.android.thalamus.ThalamusContract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Fetches Google Custom Search results for inline chat replies and builds browser fallback URLs.
 */
public final class GoogleCustomSearchClient {

    private static final String TAG = "GoogleCustomSearch";
    public static final int RESULTS_PER_PAGE = 10;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    public static final class ResultItem {
        public final String title;
        public final String displayLink;
        public final String snippet;
        public final String link;

        ResultItem(String title, String displayLink, String snippet, String link) {
            this.title = title;
            this.displayLink = displayLink;
            this.snippet = snippet;
            this.link = link;
        }
    }

    public interface SearchCallback {
        void onSuccess(@NonNull String formattedText, int nextStartIndex, boolean hasMore);
        void onError(@NonNull String errorMessage);
    }

    private GoogleCustomSearchClient() {
    }

    public static boolean isConfigured(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String apiKey = prefs.getString(ThalamusContract.KEY_API_KEY, null);
        String engineId = prefs.getString(ThalamusContract.KEY_ENGINE_KEY, null);
        return !isBlank(apiKey) && !isBlank(engineId);
    }

    @Nullable
    public static String buildBrowserSearchUrl(@NonNull Context context, @NonNull String query) {
        String trimmed = query.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String encodedQuery = Uri.encode(trimmed);
        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        boolean useCustomUrl = prefs.getBoolean(ThalamusContract.KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false);
        if (useCustomUrl) {
            String template = prefs.getString(ThalamusContract.KEY_CUSTOM_URL_TEMPLATE, null);
            if (!isBlank(template)) {
                return template.trim().replace("%query", encodedQuery);
            }
            return null;
        }
        String savedWebEngine = prefs.getString(ThalamusContract.KEY_SELECTED_SEARCH_ENGINE_BROWSER, "duck");
        if ("google".equals(savedWebEngine)) {
            return "https://www.google.com/search?q=" + encodedQuery;
        }
        return "https://duckduckgo.com/?hps=1&q=" + encodedQuery;
    }

    @Nullable
    public static Call fetchPage(
            @NonNull Context context,
            @NonNull String query,
            int startIndex,
            @NonNull SearchCallback callback) {
        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String apiKey = prefs.getString(ThalamusContract.KEY_API_KEY, null);
        String engineId = prefs.getString(ThalamusContract.KEY_ENGINE_KEY, null);
        if (isBlank(apiKey) || isBlank(engineId)) {
            MAIN_HANDLER.post(() -> callback.onError(
                    "Google Search API key or Search Engine ID is missing."));
            return null;
        }

        String url = "https://www.googleapis.com/customsearch/v1"
                + "?key=" + Uri.encode(apiKey.trim())
                + "&cx=" + Uri.encode(engineId.trim())
                + "&q=" + Uri.encode(query.trim())
                + "&start=" + Math.max(1, startIndex);

        Request request = new Request.Builder().url(url).build();
        Call call = HttpClientProvider.getClient().newCall(request);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call c, @NonNull IOException e) {
                if (c.isCanceled()) {
                    return;
                }
                Log.e(TAG, "Search request failed", e);
                MAIN_HANDLER.post(() -> callback.onError(
                        "Search failed. Check your connection and try again."));
            }

            @Override
            public void onResponse(@NonNull Call c, @NonNull Response response) {
                if (c.isCanceled()) {
                    return;
                }
                try (ResponseBody body = response.body()) {
                    if (!response.isSuccessful() || body == null) {
                        int code = response.code();
                        Log.e(TAG, "Search HTTP error: " + code);
                        MAIN_HANDLER.post(() -> callback.onError(
                                "Search failed (HTTP " + code + "). Check API key and Search Engine ID."));
                        return;
                    }
                    String json = body.string();
                    ParsedPage page = parseResponse(json, startIndex);
                    if (page.items.isEmpty()) {
                        MAIN_HANDLER.post(() -> callback.onSuccess(
                                startIndex <= 1 ? "No search results found for \"" + query.trim() + "\"." : "",
                                0,
                                false));
                        return;
                    }
                    String formatted = formatItems(page.items, startIndex);
                    MAIN_HANDLER.post(() -> callback.onSuccess(
                            formatted, page.nextStartIndex, page.hasMore));
                } catch (Exception e) {
                    Log.e(TAG, "Error parsing search response", e);
                    MAIN_HANDLER.post(() -> callback.onError("Could not parse search results."));
                }
            }
        });
        return call;
    }

    private static ParsedPage parseResponse(@NonNull String jsonResponse, int currentStart) {
        List<ResultItem> items = new ArrayList<>();
        boolean hasMore = false;
        int nextStart = 0;

        JsonObject root = JsonParser.parseString(jsonResponse).getAsJsonObject();
        JsonArray itemsArray = root.has("items") && root.get("items").isJsonArray()
                ? root.getAsJsonArray("items")
                : null;
        if (itemsArray != null) {
            for (JsonElement element : itemsArray) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject obj = element.getAsJsonObject();
                String title = getString(obj, "title");
                String displayLink = getString(obj, "displayLink");
                String snippet = getString(obj, "snippet");
                String link = getString(obj, "link");
                if (!TextUtils.isEmpty(title) || !TextUtils.isEmpty(link)) {
                    items.add(new ResultItem(title, displayLink, snippet, link));
                }
            }
        }

        if (root.has("queries") && root.get("queries").isJsonObject()) {
            JsonObject queries = root.getAsJsonObject("queries");
            if (queries.has("nextPage") && queries.get("nextPage").isJsonArray()) {
                JsonArray nextArr = queries.getAsJsonArray("nextPage");
                if (nextArr.size() > 0 && nextArr.get(0).isJsonObject()) {
                    JsonObject nextObj = nextArr.get(0).getAsJsonObject();
                    if (nextObj.has("startIndex")) {
                        nextStart = nextObj.get("startIndex").getAsInt();
                        hasMore = nextStart > currentStart && nextStart <= 91;
                    }
                }
            }
        }
        return new ParsedPage(items, hasMore ? nextStart : 0, hasMore);
    }

    private static String formatItems(@NonNull List<ResultItem> items, int startIndex) {
        StringBuilder sb = new StringBuilder();
        int number = Math.max(1, startIndex);
        for (int i = 0; i < items.size(); i++) {
            ResultItem item = items.get(i);
            if (i > 0) {
                sb.append("\n\n");
            }
            sb.append(number++).append(". ");
            if (!TextUtils.isEmpty(item.title)) {
                sb.append(item.title.trim());
            } else {
                sb.append(item.displayLink);
            }
            if (!TextUtils.isEmpty(item.snippet)) {
                sb.append("\n").append(item.snippet.replace('\n', ' ').trim());
            }
            if (!TextUtils.isEmpty(item.link)) {
                sb.append("\n").append(item.link.trim());
            }
        }
        return sb.toString();
    }

    private static String getString(@NonNull JsonObject obj, @NonNull String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        return obj.get(key).getAsString();
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.trim().isEmpty();
    }

    private static final class ParsedPage {
        final List<ResultItem> items;
        final int nextStartIndex;
        final boolean hasMore;

        ParsedPage(List<ResultItem> items, int nextStartIndex, boolean hasMore) {
            this.items = items;
            this.nextStartIndex = nextStartIndex;
            this.hasMore = hasMore;
        }
    }
}
