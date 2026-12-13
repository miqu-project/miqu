package com.miqu.android.search.main;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

/**
 * Queries Android's system MediaStore index directly for device file suggestions.
 */
public class MediaStoreFileSearch {

    private static final String TAG = "MediaStoreFileSearch";
    public static final String COLUMN_NAME = MediaStore.Files.FileColumns.DISPLAY_NAME;
    public static final String COLUMN_PATH = MediaStore.Files.FileColumns.DATA;
    private static final String[] EXCLUDED_SUFFIXES = new String[]{"%.tmp", "%.enc"};

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public MediaStoreFileSearch(@NonNull Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) {
            return true;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
                    || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
                    || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    public void startIndexing() {
        startIndexing(null);
    }

    public void startIndexing(@Nullable Runnable onComplete) {
        if (onComplete != null) {
            mainHandler.post(onComplete);
        }
    }

    public int getFileCount() {
        if (!hasStoragePermission()) {
            return 0;
        }
        Uri filesUri = MediaStore.Files.getContentUri("external");
        String selection = MediaStore.Files.FileColumns.MIME_TYPE + " IS NOT NULL";
        try (Cursor cursor = context.getContentResolver().query(
                filesUri,
                new String[]{MediaStore.Files.FileColumns._ID},
                selection,
                null,
                null)) {
            return cursor != null ? cursor.getCount() : 0;
        } catch (Exception e) {
            Log.e(TAG, "Error getting MediaStore file count", e);
            return 0;
        }
    }

    @Nullable
    public Cursor getSuggestions(@Nullable String query) {
        return getSuggestions(query, 0);
    }

    @Nullable
    public Cursor getSuggestions(@Nullable String query, int limit) {
        if (query == null || query.trim().isEmpty() || !hasStoragePermission()) {
            return null;
        }
        String pattern = query.trim();
        if (!pattern.startsWith("%")) {
            pattern = "%" + pattern;
        }
        if (!pattern.endsWith("%")) {
            pattern = pattern + "%";
        }
        Uri filesUri = MediaStore.Files.getContentUri("external");
        String[] projection = new String[]{COLUMN_NAME, COLUMN_PATH};
        StringBuilder selection = new StringBuilder(COLUMN_NAME)
                .append(" LIKE ? AND ")
                .append(MediaStore.Files.FileColumns.MIME_TYPE)
                .append(" IS NOT NULL");
        String[] selectionArgs = new String[1 + EXCLUDED_SUFFIXES.length];
        selectionArgs[0] = pattern;
        for (int i = 0; i < EXCLUDED_SUFFIXES.length; i++) {
            selection.append(" AND ").append(COLUMN_NAME).append(" NOT LIKE ?");
            selectionArgs[i + 1] = EXCLUDED_SUFFIXES[i];
        }
        String sortOrder = MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC";
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && limit > 0) {
                Bundle queryArgs = new Bundle();
                queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection.toString());
                queryArgs.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs);
                queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder);
                queryArgs.putInt(ContentResolver.QUERY_ARG_LIMIT, limit);
                return context.getContentResolver().query(filesUri, projection, queryArgs, null);
            }
            return context.getContentResolver().query(
                    filesUri,
                    projection,
                    selection.toString(),
                    selectionArgs,
                    sortOrder
            );
        } catch (Exception e) {
            Log.e(TAG, "Error querying MediaStore files", e);
            return null;
        }
    }

    public void close() {
        mainHandler.removeCallbacksAndMessages(null);
    }
}
