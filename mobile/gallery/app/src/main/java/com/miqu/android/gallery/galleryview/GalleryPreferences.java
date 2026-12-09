package com.miqu.android.gallery.galleryview;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

public class GalleryPreferences {

    public static final int MODE_SMART = SmartLayoutEngine.MODE_SMART;
    public static final int MODE_MEDIUM = 3;
    public static final int MODE_COMPACT = 5;
    public static final int DEFAULT_COLUMN_COUNT = MODE_MEDIUM;
    public static final int[] COLUMN_MODES = { MODE_SMART, MODE_MEDIUM, MODE_COMPACT };

    private static final String KEY_COLUMN_COUNT = "gallery_column_count";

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
            int parsed = Integer.parseInt(value);
            if (parsed == MODE_SMART || parsed == MODE_MEDIUM || parsed == MODE_COMPACT) {
                return parsed;
            }
            return DEFAULT_COLUMN_COUNT;
        } catch (Exception e) {
            return DEFAULT_COLUMN_COUNT; // safety fallback
        }
    }
}