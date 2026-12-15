package com.miqu.youcar;

import android.content.Context;
import android.content.SharedPreferences;

public final class YouCarPrefs {
    private static final String PREFS_NAME = "youcar_prefs";

    private static final String KEY_START_MODE = "start_mode";
    private static final String KEY_HOME_URL = "home_url";
    private static final String KEY_DESKTOP_MODE = "desktop_mode";
    private static final String KEY_FLOATING_NAV = "floating_nav";
    private static final String KEY_BOOKMARKS = "bookmarks_json";
    private static final String KEY_ROOT_STEPS = "root_steps_json";

    private static final String DEFAULT_BOOKMARKS = "["
            + "{\"title\":\"YouTube\",\"url\":\"https://m.youtube.com\",\"sub\":\"Videos & Live\",\"accent\":\"#EF4444\",\"icon\":\"YT\"},"
            + "{\"title\":\"YouTube Music\",\"url\":\"https://music.youtube.com\",\"sub\":\"Music & Radio\",\"accent\":\"#F97316\",\"icon\":\"YM\"},"
            + "{\"title\":\"Google\",\"url\":\"https://www.google.com\",\"sub\":\"Web Search\",\"accent\":\"#38BDF8\",\"icon\":\"G\"},"
            + "{\"title\":\"Wikipedia\",\"url\":\"https://en.m.wikipedia.org\",\"sub\":\"Encyclopedia\",\"accent\":\"#A78BFA\",\"icon\":\"W\"}"
            + "]";

    private final SharedPreferences prefs;

    public YouCarPrefs(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public String getStartMode() {
        return prefs.getString(KEY_START_MODE, "dashboard");
    }

    public void setStartMode(String mode) {
        prefs.edit().putString(KEY_START_MODE, "direct".equals(mode) ? "direct" : "dashboard").apply();
    }

    public String getHomeUrl() {
        return prefs.getString(KEY_HOME_URL, "https://m.youtube.com");
    }

    public void setHomeUrl(String url) {
        if (url != null && !url.trim().isEmpty()) {
            prefs.edit().putString(KEY_HOME_URL, normalizeUrl(url.trim())).apply();
        }
    }

    public boolean isDesktopMode() {
        return prefs.getBoolean(KEY_DESKTOP_MODE, false);
    }

    public void setDesktopMode(boolean enabled) {
        prefs.edit().putBoolean(KEY_DESKTOP_MODE, enabled).apply();
    }

    public boolean isFloatingNav() {
        return prefs.getBoolean(KEY_FLOATING_NAV, true);
    }

    public void setFloatingNav(boolean enabled) {
        prefs.edit().putBoolean(KEY_FLOATING_NAV, enabled).apply();
    }

    public String getBookmarksJson() {
        return prefs.getString(KEY_BOOKMARKS, DEFAULT_BOOKMARKS);
    }

    public void setBookmarksJson(String json) {
        if (json != null && json.trim().startsWith("[")) {
            prefs.edit().putString(KEY_BOOKMARKS, json).apply();
        }
    }

    public String getRootStepsJson() {
        return prefs.getString(KEY_ROOT_STEPS, "[]");
    }

    public void setRootStepsJson(String json) {
        if (json != null && json.trim().startsWith("[")) {
            prefs.edit().putString(KEY_ROOT_STEPS, json).apply();
        }
    }

    public static String normalizeUrl(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("file://")) {
            return trimmed;
        }
        if (trimmed.contains(".") && !trimmed.contains(" ")) {
            return "https://" + trimmed;
        }
        return "https://www.google.com/search?q=" + android.net.Uri.encode(trimmed);
    }
}
