package com.anis.android.watch.playlist;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Local playlist storage backed by SharedPreferences JSON (mirrors HistoryManager).
 * Always keeps a built-in "Watch Later" playlist.
 */
public class PlaylistManager {

    public static final String WATCH_LATER_ID = "watch_later";
    public static final String WATCH_LATER_NAME = "Watch Later";

    private static final String PREF_NAME = "watch_playlists_prefs";
    private static final String KEY_PLAYLISTS = "playlists_json";

    private final SharedPreferences prefs;

    public PlaylistManager(@NonNull Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        ensureDefaultPlaylist();
    }

    private synchronized void ensureDefaultPlaylist() {
        JSONArray array = readRaw();
        boolean hasWatchLater = false;
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj != null && WATCH_LATER_ID.equals(obj.optString("id"))) {
                hasWatchLater = true;
                break;
            }
        }
        if (!hasWatchLater) {
            try {
                JSONObject wl = new JSONObject();
                wl.put("id", WATCH_LATER_ID);
                wl.put("name", WATCH_LATER_NAME);
                wl.put("isSystem", true);
                wl.put("createdAt", System.currentTimeMillis());
                wl.put("items", new JSONArray());
                JSONArray next = new JSONArray();
                next.put(wl);
                for (int i = 0; i < array.length(); i++) {
                    next.put(array.opt(i));
                }
                writeRaw(next);
            } catch (JSONException ignored) {
            }
        }
    }

    @NonNull
    public synchronized List<Playlist> getPlaylists() {
        JSONArray array = readRaw();
        List<Playlist> result = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj == null) continue;
            result.add(parsePlaylist(obj));
        }
        return result;
    }

    @Nullable
    public synchronized Playlist getPlaylist(@NonNull String playlistId) {
        JSONArray array = readRaw();
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj != null && playlistId.equals(obj.optString("id"))) {
                return parsePlaylist(obj);
            }
        }
        return null;
    }

    @Nullable
    public synchronized Playlist createPlaylist(@NonNull String name) {
        String trimmed = name.trim();
        if (trimmed.isEmpty()) return null;
        try {
            JSONArray array = readRaw();
            JSONObject obj = new JSONObject();
            String id = "pl_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            obj.put("id", id);
            obj.put("name", trimmed);
            obj.put("isSystem", false);
            obj.put("createdAt", System.currentTimeMillis());
            obj.put("items", new JSONArray());
            array.put(obj);
            writeRaw(array);
            return parsePlaylist(obj);
        } catch (JSONException e) {
            return null;
        }
    }

    public synchronized boolean renamePlaylist(@NonNull String playlistId, @NonNull String newName) {
        if (WATCH_LATER_ID.equals(playlistId)) return false;
        String trimmed = newName.trim();
        if (trimmed.isEmpty()) return false;
        try {
            JSONArray array = readRaw();
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj != null && playlistId.equals(obj.optString("id"))) {
                    obj.put("name", trimmed);
                    writeRaw(array);
                    return true;
                }
            }
        } catch (JSONException ignored) {
        }
        return false;
    }

    public synchronized boolean deletePlaylist(@NonNull String playlistId) {
        if (WATCH_LATER_ID.equals(playlistId)) return false;
        JSONArray array = readRaw();
        JSONArray next = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj == null) continue;
            if (playlistId.equals(obj.optString("id"))) {
                removed = true;
                continue;
            }
            next.put(obj);
        }
        if (removed) {
            writeRaw(next);
        }
        return removed;
    }

    public synchronized boolean containsVideo(@NonNull String playlistId, @Nullable String videoId) {
        if (TextUtils.isEmpty(videoId)) return false;
        Playlist p = getPlaylist(playlistId);
        if (p == null) return false;
        for (PlaylistItem item : p.items) {
            if (videoId.equals(item.videoId)) return true;
        }
        return false;
    }

    public synchronized boolean isInAnyPlaylist(@Nullable String videoId) {
        if (TextUtils.isEmpty(videoId)) return false;
        JSONArray array = readRaw();
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj == null) continue;
            JSONArray items = obj.optJSONArray("items");
            if (items == null) continue;
            for (int j = 0; j < items.length(); j++) {
                JSONObject item = items.optJSONObject(j);
                if (item != null && videoId.equals(item.optString("videoId"))) {
                    return true;
                }
            }
        }
        return false;
    }

    public synchronized void addItem(@NonNull String playlistId, @NonNull PlaylistItem newItem) {
        if (TextUtils.isEmpty(newItem.videoId)) return;
        try {
            JSONArray array = readRaw();
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null || !playlistId.equals(obj.optString("id"))) continue;
                JSONArray items = obj.optJSONArray("items");
                if (items == null) items = new JSONArray();

                // Deduplicate, moving latest addition to the top.
                JSONArray nextItems = new JSONArray();
                newItem.addedAt = System.currentTimeMillis();
                nextItems.put(newItem.toJson());
                for (int j = 0; j < items.length(); j++) {
                    JSONObject existing = items.optJSONObject(j);
                    if (existing == null) continue;
                    if (newItem.videoId.equals(existing.optString("videoId"))) continue;
                    nextItems.put(existing);
                }
                obj.put("items", nextItems);
                writeRaw(array);
                return;
            }
        } catch (JSONException ignored) {
        }
    }

    public synchronized void removeItem(@NonNull String playlistId, @NonNull String videoId) {
        if (TextUtils.isEmpty(videoId)) return;
        try {
            JSONArray array = readRaw();
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null || !playlistId.equals(obj.optString("id"))) continue;
                JSONArray items = obj.optJSONArray("items");
                if (items == null) return;
                JSONArray nextItems = new JSONArray();
                boolean changed = false;
                for (int j = 0; j < items.length(); j++) {
                    JSONObject existing = items.optJSONObject(j);
                    if (existing == null) continue;
                    if (videoId.equals(existing.optString("videoId"))) {
                        changed = true;
                        continue;
                    }
                    nextItems.put(existing);
                }
                if (changed) {
                    obj.put("items", nextItems);
                    writeRaw(array);
                }
                return;
            }
        } catch (JSONException ignored) {
        }
    }

    private Playlist parsePlaylist(@NonNull JSONObject obj) {
        Playlist p = new Playlist();
        p.id = obj.optString("id", "");
        p.name = obj.optString("name", "Playlist");
        p.isSystem = obj.optBoolean("isSystem", false);
        p.createdAt = obj.optLong("createdAt", 0L);
        JSONArray items = obj.optJSONArray("items");
        if (items != null) {
            for (int j = 0; j < items.length(); j++) {
                JSONObject itemObj = items.optJSONObject(j);
                if (itemObj != null) {
                    p.items.add(PlaylistItem.fromJson(itemObj));
                }
            }
        }
        return p;
    }

    private JSONArray readRaw() {
        try {
            return new JSONArray(prefs.getString(KEY_PLAYLISTS, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private void writeRaw(@NonNull JSONArray array) {
        prefs.edit().putString(KEY_PLAYLISTS, array.toString()).apply();
    }
}
