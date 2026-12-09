package com.miqu.android.recitation.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;

public final class DatabaseAssetManager {
    private static final String TAG = "DatabaseAssetManager";
    private static final String PREF_DB_VERSION = "installed_db_version";
    private static final int CURRENT_DB_VERSION = 5;

    private static final List<String> DATABASES = Arrays.asList("quran.db", "roots.db");

    private DatabaseAssetManager() {}

    public static synchronized void ensureDatabases(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("db_asset_mgr", Context.MODE_PRIVATE);
        int installedVersion = prefs.getInt(PREF_DB_VERSION, 0);

        File dbDir = context.getDatabasePath("quran.db").getParentFile();
        if (dbDir == null) {
            dbDir = new File(context.getFilesDir(), "../databases");
        }
        if (!dbDir.exists()) {
            dbDir.mkdirs();
        }

        File legacyDb = new File(dbDir, "indopak-nastaleeq.db");
        if (legacyDb.exists()) {
            try {
                legacyDb.delete();
                Log.d(TAG, "Purged legacy indopak-nastaleeq.db");
            } catch (Exception ignored) {
            }
        }

        boolean missingDb = false;
        for (String dbName : DATABASES) {
            if (!new File(dbDir, dbName).exists()) {
                missingDb = true;
                break;
            }
        }
        boolean needsCopy = installedVersion < CURRENT_DB_VERSION || missingDb;

        if (needsCopy) {
            for (String dbName : DATABASES) {
                File destFile = new File(dbDir, dbName);
                try {
                    copyAssetDatabase(context, "databases/" + dbName, destFile);
                    Log.d(TAG, "Copied asset database: " + dbName + " -> " + destFile.getAbsolutePath());
                } catch (Exception e) {
                    Log.e(TAG, "Failed to copy database " + dbName, e);
                }
            }
            prefs.edit().putInt(PREF_DB_VERSION, CURRENT_DB_VERSION).apply();
        }
    }

    private static void copyAssetDatabase(Context context, String assetPath, File destFile) throws Exception {
        File tempFile = new File(destFile.getParentFile(), destFile.getName() + ".tmp");
        try (InputStream input = context.getAssets().open(assetPath);
             FileOutputStream output = new FileOutputStream(tempFile)) {
            byte[] buffer = new byte[64 * 1024];
            int bytesRead;
            while ((bytesRead = input.read(buffer)) != -1) {
                output.write(buffer, 0, bytesRead);
            }
            output.flush();
        }
        if (destFile.exists()) {
            destFile.delete();
        }
        if (!tempFile.renameTo(destFile)) {
            try (FileInputStream in = new FileInputStream(tempFile);
                 FileOutputStream out = new FileOutputStream(destFile)) {
                byte[] buf = new byte[64 * 1024];
                int len;
                while ((len = in.read(buf)) != -1) {
                    out.write(buf, 0, len);
                }
            }
            tempFile.delete();
        }
    }
}
