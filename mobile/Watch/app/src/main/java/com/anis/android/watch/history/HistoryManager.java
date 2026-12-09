package com.anis.android.watch.history;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class HistoryManager {

    private static final String PREF_NAME = "youtube_history_prefs";
    private static final String KEY_SEARCH_HISTORY = "search_history";
    private static final String KEY_WATCH_HISTORY = "watch_history";

    private final SharedPreferences sharedPreferences;

    public HistoryManager(Context context) {
        this.sharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    // ---------------------------
    // 🔍 SEARCH HISTORY
    // ---------------------------

    /**
     * Saves a search query (no timestamp).
     */
    public void saveSearchHistory(String searchQuery) {
        if (searchQuery == null || searchQuery.trim().isEmpty()) return;

        try {
            String json = sharedPreferences.getString(KEY_SEARCH_HISTORY, "[]");
            JSONArray historyArray = new JSONArray(json);

            // Create a new entry
            JSONObject newEntry = new JSONObject();
            newEntry.put("query", searchQuery);

            // Add new entry at beginning (most recent first)
            JSONArray newArray = new JSONArray();
            newArray.put(newEntry);
            for (int i = 0; i < historyArray.length(); i++) {
                newArray.put(historyArray.get(i));
            }

            sharedPreferences.edit().putString(KEY_SEARCH_HISTORY, newArray.toString()).apply();
        } catch (JSONException e) {
            e.printStackTrace();
        }
    }

    public JSONArray getSearchHistory() {
        try {
            return new JSONArray(sharedPreferences.getString(KEY_SEARCH_HISTORY, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    // ---------------------------
    // ▶️ WATCH HISTORY
    // ---------------------------

    /**
     * Saves a watched video entry with all metadata.
     */
    public void saveWatchHistory(String videoId, String title, String thumbnailUrl,
                                 String channelName, String channelThumb, String duration,String views) {
        if (videoId == null || videoId.trim().isEmpty()) return;

        try {
            String json = sharedPreferences.getString(KEY_WATCH_HISTORY, "[]");
            JSONArray historyArray = new JSONArray(json);

            JSONObject newEntry = new JSONObject();
            newEntry.put("videoId", videoId);
            newEntry.put("title", title);
            newEntry.put("thumbnailUrl", thumbnailUrl);
            newEntry.put("channelName", channelName);
            newEntry.put("channelThumb", channelThumb);
            newEntry.put("duration", duration);
            newEntry.put("views",views);
            newEntry.put("timestamp", System.currentTimeMillis());

            // Add new entry first
            JSONArray newArray = new JSONArray();
            newArray.put(newEntry);
            for (int i = 0; i < historyArray.length(); i++) {
                newArray.put(historyArray.get(i));
            }

            sharedPreferences.edit().putString(KEY_WATCH_HISTORY, newArray.toString()).apply();

        } catch (JSONException e) {
            e.printStackTrace();
        }
    }

    public JSONArray getWatchHistory() {
        try {
            return new JSONArray(sharedPreferences.getString(KEY_WATCH_HISTORY, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    // ---------------------------
    // 🧹 CLEAR
    // ---------------------------

    public void clearAll() {
        sharedPreferences.edit()
                .remove(KEY_SEARCH_HISTORY)
                .remove(KEY_WATCH_HISTORY)
                .apply();
    }
}
