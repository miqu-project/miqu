package com.miqu.android.gallery.vault;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public class VaultManager {

    private static final String VAULT_FOLDER = ".miqu_vault";

    private static File getVaultDir(Context context) {
        // Private internal storage so vaulted files are hidden from file managers and MTP
        File dir = new File(context.getFilesDir(), VAULT_FOLDER);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File copyToVault(Context context, Uri uri, String name) throws Exception {
        File vaultDir = getVaultDir(context);
        String safeName = (name != null && !name.trim().isEmpty())
                ? new File(name).getName().replaceAll("[^a-zA-Z0-9._-]", "_")
                : "vault_media";
        File dest = new File(vaultDir, System.currentTimeMillis() + "_" + safeName);

        try (
                InputStream in = context.getContentResolver().openInputStream(uri);
                OutputStream out = new FileOutputStream(dest)
        ) {
            if (in == null) throw new IllegalStateException("Cannot open input stream for " + uri);
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) {
                out.write(buf, 0, len);
            }
            out.flush();
        } catch (Exception e) {
            if (dest.exists()) dest.delete();
            throw e;
        }
        return dest;
    }

    public static Uri restoreToMediaStore(Context context, VaultItem item) throws Exception {
        File src = new File(item.vaultPath);
        if (!src.exists()) throw new IllegalStateException("Vault file missing: " + item.vaultPath);

        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        String displayName = (item.displayName != null && !item.displayName.isEmpty())
                ? item.displayName
                : src.getName();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    item.isVideo ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        }

        Uri collection = item.isVideo
                ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;

        Uri destUri = resolver.insert(collection, values);
        if (destUri == null) throw new IllegalStateException("Failed to create MediaStore entry");

        try (
                InputStream in = new FileInputStream(src);
                OutputStream out = resolver.openOutputStream(destUri)
        ) {
            if (out == null) throw new IllegalStateException("Cannot open output stream for " + destUri);
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) {
                out.write(buf, 0, len);
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(destUri, done, null, null);
        }
        return destUri;
    }

    public static void deleteVaultFile(String path) {
        if (path == null) return;
        File file = new File(path);
        if (file.exists()) file.delete();
    }
}
