package com.miqu.android.thalamus.search;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.thalamus.ThalamusContract;

/**
 * Builds browser search URLs for web searches (Google, DuckDuckGo, or a custom URL template).
 */
public final class BrowserSearchUrlBuilder {

    private BrowserSearchUrlBuilder() {
    }

    @Nullable
    public static String build(@NonNull Context context, @NonNull String query) {
        String trimmed = query.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String encodedQuery = Uri.encode(trimmed);
        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(ThalamusContract.KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false)) {
            String template = prefs.getString(ThalamusContract.KEY_CUSTOM_URL_TEMPLATE, null);
            if (template != null && !template.trim().isEmpty()) {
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
}
