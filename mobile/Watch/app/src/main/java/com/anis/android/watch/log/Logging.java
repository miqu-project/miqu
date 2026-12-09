package com.anis.android.watch.log;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

public class Logging {

    private static final String PREF_NAME = "AppLogs";
    private static SharedPreferences logPreference;

    public static void init(Context context) {
        if (logPreference == null) {
            logPreference = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        }
    }


    public static synchronized void logCouplet(String tag, String message) {
        Log.d(tag, message);
        if (logPreference != null) {
            String existing = logPreference.getString("LogHistory", "");
            String updated = existing + tag + ": " + message + "\n";
            logPreference.edit().putString("LogHistory", updated).apply();
        }
    }
    public static String getLogHistory() {
        if (logPreference != null) {
            return logPreference.getString("LogHistory", "No logs available.");
        }
        return "No logs available.";
    }

    public static void clearLogs() {
        if (logPreference != null) {
            logPreference.edit().clear().apply();
            Log.d("AppLogs", "All logs cleared.");
        }
    }
}
