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
    private static final int MAX_SEARCH_HISTORY = 100;
    private static final int MAX_WATCH_HISTORY = 200;

    private final SharedPreferences sharedPreferences;

    public HistoryManager(Context context) {
        this.sharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    // ---------------------------
    // 🔍 SEARCH HISTORY
    // ---------------------------

    /**
     * Saves a search query with timestamp, deduplicating case-insensitively and capping size.
     */
    public void saveSearchHistory(String searchQuery) {
        if (searchQuery == null || searchQuery.trim().isEmpty()) return;
        String trimmedQuery = searchQuery.trim();

        try {
            String json = sharedPreferences.getString(KEY_SEARCH_HISTORY, "[]");
            JSONArray historyArray = new JSONArray(json);

            // Create a new entry
            JSONObject newEntry = new JSONObject();
            newEntry.put("query", trimmedQuery);
            newEntry.put("timestamp", System.currentTimeMillis());

            // Add new entry at beginning (most recent first), skipping duplicates
            JSONArray newArray = new JSONArray();
            newArray.put(newEntry);
            for (int i = 0; i < historyArray.length() && newArray.length() < MAX_SEARCH_HISTORY; i++) {
                JSONObject existing = historyArray.optJSONObject(i);
                if (existing == null) continue;
                String existingQuery = existing.optString("query", "").trim();
                if (existingQuery.equalsIgnoreCase(trimmedQuery)) continue;
                newArray.put(existing);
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
     * Saves a watched video entry with all metadata, preserving existing non-empty fields
     * when re-watching the same videoId.
     */
    public void saveWatchHistory(String videoId, String title, String thumbnailUrl,
                                 String channelName, String channelThumb, String duration, String views) {
        saveWatchHistory(videoId, title, thumbnailUrl, channelName, channelThumb, duration, views, false);
    }

    public void saveWatchHistory(String videoId, String title, String thumbnailUrl,
                                 String channelName, String channelThumb, String duration, String views,
                                 boolean isReel) {
        if (videoId == null || videoId.trim().isEmpty()) return;

        try {
            String json = sharedPreferences.getString(KEY_WATCH_HISTORY, "[]");
            JSONArray historyArray = new JSONArray(json);

            JSONObject existingMatch = null;
            for (int i = 0; i < historyArray.length(); i++) {
                JSONObject existing = historyArray.optJSONObject(i);
                if (existing != null && videoId.equals(existing.optString("videoId", ""))) {
                    existingMatch = existing;
                    break;
                }
            }

            JSONObject newEntry = new JSONObject();
            newEntry.put("videoId", videoId);
            newEntry.put("title", pickNonEmpty(title, existingMatch, "title"));
            newEntry.put("thumbnailUrl", pickNonEmpty(thumbnailUrl, existingMatch, "thumbnailUrl"));
            newEntry.put("channelName", pickNonEmpty(channelName, existingMatch, "channelName"));
            newEntry.put("channelThumb", pickNonEmpty(channelThumb, existingMatch, "channelThumb"));
            newEntry.put("duration", pickNonEmpty(duration, existingMatch, "duration"));
            newEntry.put("views", pickNonEmpty(views, existingMatch, "views"));
            boolean resolvedIsReel = isReel || (existingMatch != null && existingMatch.optBoolean("isReel", false));
            newEntry.put("isReel", resolvedIsReel);
            newEntry.put("timestamp", System.currentTimeMillis());

            // Add new entry first, moving re-watched videos to the top and capping size
            JSONArray newArray = new JSONArray();
            newArray.put(newEntry);
            for (int i = 0; i < historyArray.length() && newArray.length() < MAX_WATCH_HISTORY; i++) {
                JSONObject existing = historyArray.optJSONObject(i);
                if (existing == null) continue;
                if (videoId.equals(existing.optString("videoId", ""))) continue;
                newArray.put(existing);
            }

            sharedPreferences.edit().putString(KEY_WATCH_HISTORY, newArray.toString()).apply();

        } catch (JSONException e) {
            e.printStackTrace();
        }
    }

    /**
     * Bumps an already-saved video to the top of watch history with a fresh timestamp,
     * preserving all stored metadata. Creates a minimal entry if not yet present.
     */
    public void touchWatchHistory(String videoId) {
        saveWatchHistory(videoId, null, null, null, null, null, null);
    }

    private static String pickNonEmpty(String candidate, JSONObject fallback, String key) {
        if (candidate != null && !candidate.trim().isEmpty()) {
            return candidate;
        }
        if (fallback != null) {
            return fallback.optString(key, "");
        }
        return "";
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
