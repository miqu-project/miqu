package com.miqu.android.gallery.galleryview;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

public class GalleryPreferences {

    public static final int MODE_COMFORTABLE = SmartLayoutEngine.MODE_COMFORTABLE;
    public static final int MODE_DAY = 3;
    public static final int MODE_MONTH = 5;
    public static final int DEFAULT_COLUMN_COUNT = MODE_DAY;
    public static final int[] COLUMN_MODES = { MODE_COMFORTABLE, MODE_DAY, MODE_MONTH };
    public static final boolean DEFAULT_SHOW_DATE_HEADERS = true;

    private static final String KEY_COLUMN_COUNT = "gallery_column_count";
    private static final String KEY_SHOW_DATE_HEADERS = "pref_show_date_headers";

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
            if (parsed == MODE_COMFORTABLE || parsed == MODE_DAY || parsed == MODE_MONTH) {
                return parsed;
            }
            return DEFAULT_COLUMN_COUNT;
        } catch (Exception e) {
            return DEFAULT_COLUMN_COUNT; // safety fallback
        }
    }

    public boolean shouldShowDateHeaders() {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(KEY_SHOW_DATE_HEADERS, DEFAULT_SHOW_DATE_HEADERS);
    }

    public void setShowDateHeaders(boolean show) {
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit()
                .putBoolean(KEY_SHOW_DATE_HEADERS, show)
                .apply();
    }
}