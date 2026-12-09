package com.anis.android.watch.log;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Utility class for saving and reading data in /Android/data/<package>/files/cache/
 */
public class SaveUtil {

    private static final String TAG = "SaveUtil";

    /**
     * Saves text data to /Android/data/<package>/files/cache/
     *
     * @param context  valid Android context
     * @param data     text to save
     * @param fileName file name, e.g. "response.json"
     */
    public static void saveToStorage(Context context, String data, String fileName) {
        if (data == null || data.isEmpty()) {
            Log.d(TAG, "Nothing to save");
            return;
        }

        try {
            // Path: /storage/emulated/0/Android/data/<package>/files/cache/
            File cacheDir = new File(context.getExternalFilesDir(null), "cache");
            if (!cacheDir.exists() && !cacheDir.mkdirs()) {
                Log.e(TAG, "Failed to create directory: " + cacheDir.getAbsolutePath());
                return;
            }

            File file = new File(cacheDir, fileName);

            try (FileOutputStream fos = new FileOutputStream(file, false)) {
                fos.write(data.getBytes(StandardCharsets.UTF_8));
                fos.flush();
                Log.d(TAG, "✅ Saved to: " + file.getAbsolutePath());
            }
        } catch (IOException e) {
            Log.e(TAG, "❌ Failed saving: " + e.getMessage());
        }
    }

    /**
     * Reads a file from /Android/data/<package>/files/cache/ and returns its content as a String.
     *
     * @param context  valid Android context
     * @param fileName the file name to read (e.g. "response.json")
     * @return file contents as String, or null if not found / error
     */
    public static String readFromStorage(Context context, String fileName) {
        if (context == null || fileName == null || fileName.isEmpty()) {
            Log.e(TAG, "❌ Invalid arguments: context or fileName is null/empty.");
            return null;
        }

        File cacheDir = new File(context.getExternalFilesDir(null), "cache");
        File file = new File(cacheDir, fileName);

        if (!file.exists()) {
            Log.w(TAG, "⚠️ File not found: " + file.getAbsolutePath());
            return null;
        }

        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] data = new byte[(int) file.length()];
            int bytesRead = fis.read(data);

            if (bytesRead > 0) {
                String content = new String(data, 0, bytesRead, StandardCharsets.UTF_8);
                Log.d(TAG, "📄 Read " + bytesRead + " bytes from: " + file.getAbsolutePath());
                return content;
            } else {
                Log.w(TAG, "⚠️ File is empty: " + file.getAbsolutePath());
                return null;
            }

        } catch (IOException e) {
            Log.e(TAG, "❌ Error reading file: " + e.getMessage());
            return null;
        }
    }
}
