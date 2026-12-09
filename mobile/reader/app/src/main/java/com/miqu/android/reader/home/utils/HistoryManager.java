package com.miqu.android.reader.home.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import com.miqu.android.reader.home.dataclass.HistoryItem;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

public class HistoryManager {
    private static final String PREF_NAME = "pdf_reader_history";
    private static final String KEY_HISTORY = "opened_files";

    public static void saveFileToHistory(Context context, HistoryItem historyItem) {
        List<HistoryItem> currentHistory = getHistory(context);
        for (int i = 0; i < currentHistory.size(); i++) {
            if (currentHistory.get(i).getFileUri().equals(historyItem.getFileUri())) {
                currentHistory.remove(i);
                break;
            }
        }
        historyItem.setLastOpenedTime(System.currentTimeMillis());
        currentHistory.add(0, historyItem);
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_HISTORY, new Gson().toJson(currentHistory)).apply();
    }

    public static List<HistoryItem> getHistory(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String json = prefs.getString(KEY_HISTORY, null);
        if (json != null) {
            Type type = new TypeToken<List<HistoryItem>>() {}.getType();
            return new Gson().fromJson(json, type);
        }
        return new ArrayList<>();
    }


    public static void clearHistory(Context context) {
        // 1. Delete all files in the external "caches" subdirectory
        File cacheDir = new File(context.getExternalFilesDir(null), "caches");

        if (cacheDir.exists() && cacheDir.isDirectory()) {
            for (File file : cacheDir.listFiles()) {
                if (file != null && file.isFile()) {
                    boolean deleted = file.delete();
                    if (!deleted) {
                        Log.w("HistoryManager", "Failed to delete file: " + file.getAbsolutePath());
                    }
                }
            }
        }

        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        prefs.edit().remove(KEY_HISTORY).apply();
    }


    public static void removeItem(Context context, HistoryItem itemToRemove) {
        List<HistoryItem> currentHistory = getHistory(context);

        for (int i = 0; i < currentHistory.size(); i++) {
            if (currentHistory.get(i).getFileUri().equals(itemToRemove.getFileUri())) {
                try {
                    Uri uri = Uri.parse(itemToRemove.getFileUri());

                    if ("file".equals(uri.getScheme()) || uri.getPath() != null) {
                        File file = new File(uri.getPath());

                        File cachesDir = new File(context.getExternalFilesDir(null), "caches");
                        if (file.getAbsolutePath().startsWith(cachesDir.getAbsolutePath())) {
                            if (file.exists()) {
                                boolean deleted = file.delete();
                                if (!deleted) {
                                    Log.w("HistoryManager", "Failed to delete file: " + file.getAbsolutePath());
                                }
                            }
                        } else {
                            Log.w("HistoryManager", "File not in caches directory, not deleting: " + file.getAbsolutePath());
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    Log.e("HistoryManager", "Error deleting file: " + e.getMessage());
                }

                currentHistory.remove(i);
                break;
            }
        }

        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_HISTORY, new Gson().toJson(currentHistory)).apply();
    }


}
