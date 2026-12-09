package com.miqu.android.gallery.trash;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class LegacyTrashManager {

    public static File getTrashFolder(Context context) {
        // Creates a hidden folder in the app's external files directory
        File trashDir = new File(context.getExternalFilesDir(null), ".trash");
        if (!trashDir.exists()) {
            trashDir.mkdirs();
            try {
                // The crucial .nomedia file so MediaScanner ignores it
                new File(trashDir, ".nomedia").createNewFile();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        return trashDir;
    }

    public static File moveToTrash(Context context, Uri sourceUri, String displayName) {
        File trashFolder = getTrashFolder(context);

        // Append timestamp to prevent name collisions and track when it was trashed
        String fileName = System.currentTimeMillis() + "_" + displayName;
        File destFile = new File(trashFolder, fileName);

        try (InputStream in = context.getContentResolver().openInputStream(sourceUri);
             OutputStream out = new FileOutputStream(destFile)) {

            if (in == null) return null;

            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return destFile;

        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
}