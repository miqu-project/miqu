package com.miqu.android.recitation.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.miqu.android.recitation.model.FavoriteVerse;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class FavoritesRepository {

    private static final String PREFS_NAME = "recitation_favorites";
    private static final String KEY_FAVORITES_JSON = "favorites_json";

    private final SharedPreferences prefs;

    public FavoritesRepository(Context context) {
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public List<FavoriteVerse> getAllFavorites() {
        List<FavoriteVerse> list = new ArrayList<>();
        String raw = prefs.getString(KEY_FAVORITES_JSON, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                list.add(new FavoriteVerse(
                        obj.optInt("surahNumber", 1),
                        obj.optString("surahName", ""),
                        obj.optInt("verseNumber", 1),
                        obj.optString("arabic", ""),
                        obj.optString("translation", ""),
                        obj.optString("note", ""),
                        obj.optLong("timestamp", 0L)
                ));
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    public boolean isFavorite(int surahNumber, int verseNumber) {
        return getFavorite(surahNumber, verseNumber) != null;
    }

    public FavoriteVerse getFavorite(int surahNumber, int verseNumber) {
        for (FavoriteVerse fav : getAllFavorites()) {
            if (fav.surahNumber == surahNumber && fav.verseNumber == verseNumber) {
                return fav;
            }
        }
        return null;
    }

    public void saveFavorite(FavoriteVerse item) {
        List<FavoriteVerse> current = getAllFavorites();
        List<FavoriteVerse> updated = new ArrayList<>();
        updated.add(item);
        for (FavoriteVerse fav : current) {
            if (!(fav.surahNumber == item.surahNumber && fav.verseNumber == item.verseNumber)) {
                updated.add(fav);
            }
        }
        persist(updated);
    }

    public void removeFavorite(int surahNumber, int verseNumber) {
        List<FavoriteVerse> current = getAllFavorites();
        List<FavoriteVerse> updated = new ArrayList<>();
        for (FavoriteVerse fav : current) {
            if (!(fav.surahNumber == surahNumber && fav.verseNumber == verseNumber)) {
                updated.add(fav);
            }
        }
        persist(updated);
    }

    private void persist(List<FavoriteVerse> items) {
        JSONArray array = new JSONArray();
        for (FavoriteVerse fav : items) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("surahNumber", fav.surahNumber);
                obj.put("surahName", fav.surahName);
                obj.put("verseNumber", fav.verseNumber);
                obj.put("arabic", fav.arabic);
                obj.put("translation", fav.translation);
                obj.put("note", fav.note);
                obj.put("timestamp", fav.timestamp);
                array.put(obj);
            } catch (JSONException ignored) {
            }
        }
        prefs.edit().putString(KEY_FAVORITES_JSON, array.toString()).apply();
    }
}
