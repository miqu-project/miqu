package com.miqu.android.gallery.galleryview;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

public class GalleryPreferences {

    private static final String KEY_COLUMN_COUNT = "gallery_column_count";
    private static final int DEFAULT_COLUMN_COUNT = 4;

    private final Context context;

    public GalleryPreferences(@NonNull Context context) {
        this.context = context.getApplicationContext();
    }

    public void saveColumnCount(int columns) {
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit()
                .putString(KEY_COLUMN_COUNT, String.valueOf(columns)) // ✅ FIX
                .apply();
    }

    public int getColumnCount() {
        SharedPreferences prefs =
                PreferenceManager.getDefaultSharedPreferences(context);

        String value = prefs.getString(KEY_COLUMN_COUNT,
                String.valueOf(DEFAULT_COLUMN_COUNT)); // ✅ FIX

        try {
            return Integer.parseInt(value);
        } catch (Exception e) {
            return DEFAULT_COLUMN_COUNT; // safety fallback
        }
    }
}