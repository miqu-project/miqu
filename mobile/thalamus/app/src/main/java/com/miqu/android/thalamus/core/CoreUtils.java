package com.miqu.android.thalamus.core;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Small shared Android helpers used across multiple Thalamus features.
 */
public final class CoreUtils {

    private CoreUtils() {
    }

    public static void copyToClipboard(
            @NonNull Context context,
            @NonNull String label,
            @Nullable String text,
            boolean showToast) {
        if (text == null) {
            return;
        }
        ClipboardManager clipboard =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
            if (showToast) {
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show();
            }
        }
    }

    public static void shareText(
            @NonNull Context context,
            @Nullable String text,
            @NonNull String chooserTitle) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        Intent shareIntent = new Intent(Intent.ACTION_SEND);
        shareIntent.setType("text/plain");
        shareIntent.putExtra(Intent.EXTRA_TEXT, text);
        context.startActivity(Intent.createChooser(shareIntent, chooserTitle));
    }

    @Nullable
    public static Cursor queryWithLimit(
            @NonNull Context context,
            @NonNull Uri uri,
            @NonNull String[] projection,
            @Nullable String selection,
            @Nullable String[] selectionArgs,
            @Nullable String sortOrder,
            int limit) {
        ContentResolver resolver = context.getContentResolver();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && limit > 0) {
            Bundle queryArgs = new Bundle();
            if (selection != null) {
                queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
            }
            if (selectionArgs != null) {
                queryArgs.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs);
            }
            if (sortOrder != null) {
                queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder);
            }
            queryArgs.putInt(ContentResolver.QUERY_ARG_LIMIT, limit);
            return resolver.query(uri, projection, queryArgs, null);
        }
        return resolver.query(uri, projection, selection, selectionArgs, sortOrder);
    }
}
