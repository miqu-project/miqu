package com.miqu.android.gallery.utils;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.main.library.Album;
import com.miqu.android.gallery.main.library.AlbumLoader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

public class MediaTransferManager {

    private static final String TAG = "MediaTransferManager";
    private final Activity activity;
    private final ExecutorService executorService;

    // The communication contract back to the Activity
    public interface TransferCallback {
        void onTransferComplete();
        void onTransferFailed(String error);
        void onRequiresDeletion(List<Uri> urisToDelete);
    }

    public MediaTransferManager(Activity activity, ExecutorService executorService) {
        this.activity = activity;
        this.executorService = executorService;
    }

    // --- SKELETON URI BUILDER HELPER ---
    private Uri getUriForSkeleton(GalleryMediaItem item) {
        return item.getUri();
    }

    // --- JIT DISPLAY NAME FETCHER ---
    private String getDisplayNameJIT(ContentResolver resolver, Uri uri) {
        String name = "media_" + System.currentTimeMillis();
        try (Cursor c = resolver.query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String fetched = c.getString(0);
                if (fetched != null) name = fetched;
            }
        } catch (Exception ignored) {}
        return name;
    }

    /**
     * Entry point. Call this from your menu click.
     */
    public void startTransfer(List<GalleryMediaItem> itemsToTransfer, boolean isMove, TransferCallback callback) {
        if (itemsToTransfer == null || itemsToTransfer.isEmpty()) {
            callback.onTransferFailed("No items selected");
            return;
        }
        showAlbumPicker(itemsToTransfer, isMove, callback);
    }

    private void showAlbumPicker(List<GalleryMediaItem> items, boolean isMove, TransferCallback callback) {
        BottomSheetDialog bottomSheetDialog = new BottomSheetDialog(activity);

        ListView listView = new ListView(activity);
        listView.setPadding(32, 32, 32, 32);

        TextView titleView = new TextView(activity);
        titleView.setText(isMove ? "Move to..." : "Copy to...");
        titleView.setTextSize(18f);
        titleView.setPadding(32, 32, 32, 16);
        listView.addHeaderView(titleView, null, false);

        bottomSheetDialog.setContentView(listView);
        bottomSheetDialog.show();

        executorService.execute(() -> {
            List<Album> regularAlbums = new AlbumLoader().getRegularAlbums(activity);

            List<String> folderNames = new ArrayList<>();
            List<String> folderIds = new ArrayList<>();

            for (Album album : regularAlbums) {
                if (album == null || album.id == null) continue;
                String safeName = (album.name != null && !album.name.trim().isEmpty())
                        ? album.name
                        : "Unknown folder";
                folderNames.add(safeName);
                folderIds.add(album.id);
            }

            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;

                ArrayAdapter<String> adapter = new ArrayAdapter<>(
                        activity,
                        android.R.layout.simple_list_item_1,
                        folderNames
                );
                listView.setAdapter(adapter);

                listView.setOnItemClickListener((parent, view, position, id) -> {
                    int actualPosition = position - listView.getHeaderViewsCount();
                    if (actualPosition >= 0) {
                        String selectedFolderName = folderNames.get(actualPosition);
                        String selectedFolderId = folderIds.get(actualPosition);
                        bottomSheetDialog.dismiss();

                        // Pass the list to the engine
                        executeTransferEngine(items, selectedFolderId, selectedFolderName, isMove, callback);
                    }
                });
            });
        });
    }

    private static String extractPrimaryDirectory(String relativePath) {
        if (relativePath == null) return null;
        String trimmed = relativePath.trim();
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.isEmpty()) return null;
        int slashIndex = trimmed.indexOf('/');
        return slashIndex >= 0 ? trimmed.substring(0, slashIndex) : trimmed;
    }

    private static boolean isAllowedMediaStoreDirectory(String relativePath, boolean isVideo) {
        String primary = extractPrimaryDirectory(relativePath);
        if (primary == null) return false;
        String lower = primary.toLowerCase(Locale.ROOT);
        if ("dcim".equals(lower)) return true;
        if (isVideo) {
            return "movies".equals(lower);
        } else {
            return "pictures".equals(lower);
        }
    }

    private static boolean hasAllFilesAccess() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager();
    }

    private void showAllFilesAccessDialog(String targetFolderName, TransferCallback callback) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new MaterialAlertDialogBuilder(activity)
                .setTitle("All Files Access Required")
                .setMessage(
                        "Moving or copying items to \"" + targetFolderName + "\" requires All Files Access because Android restricts direct writes to folders outside DCIM, Pictures, and Movies.\n\n"
                                + "Granting this permission allows Gallery to read and manage files across your shared storage. Only enable it if you trust this app.\n\n"
                                + "After enabling \"Allow access to manage all files\" in Settings, return and try again."
                )
                .setPositiveButton("Open Settings", (dialog, which) -> openAllFilesAccessSettings())
                .setNegativeButton("Cancel", (dialog, which) ->
                        callback.onTransferFailed("Cancelled: All Files Access is required to write to \"" + targetFolderName + "\"."))
                .show();
    }

    private void openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                activity.startActivity(fallback);
            } catch (Exception ex) {
                Log.e(TAG, "Unable to open All Files Access settings", ex);
                Toast.makeText(activity, "Could not open All Files Access settings", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void copyDirectlyToFile(Uri sourceUri, String targetDirPath, String newFileName) throws IOException {
        File destDir = new File(targetDirPath);
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw new IOException("Could not create folder: " + destDir.getAbsolutePath());
        }
        File destFile = new File(destDir, newFileName);
        ContentResolver resolver = activity.getContentResolver();
        try (InputStream is = resolver.openInputStream(sourceUri);
             OutputStream os = new FileOutputStream(destFile)) {
            if (is == null) throw new IOException("Failed to open source stream.");
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = is.read(buffer)) != -1) {
                os.write(buffer, 0, bytesRead);
            }
            os.flush();
        } catch (IOException e) {
            if (destFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                destFile.delete();
            }
            throw e;
        }

        // Wait briefly for MediaStore scan so the new file appears immediately
        CountDownLatch latch = new CountDownLatch(1);
        MediaScannerConnection.scanFile(
                activity.getApplicationContext(),
                new String[]{destFile.getAbsolutePath()},
                null,
                (path, uri) -> latch.countDown()
        );
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void executeTransferEngine(List<GalleryMediaItem> items, String targetBucketId, String targetFolderName, boolean isMove, TransferCallback callback) {
        executorService.execute(() -> {
            try {
                ContentResolver resolver = activity.getContentResolver();
                List<Uri> successfullyCopiedUris = new ArrayList<>();
                boolean hasErrors = false;
                String lastErrorMessage = null;

                // --- 1. FIND THE EXACT PATH OF THE TARGET ALBUM ---
                String exactRelativePath = null;
                String exactAbsolutePath = null;

                Uri queryUri = MediaStore.Files.getContentUri("external");
                String[] pathProjection = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? new String[]{MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATA}
                        : new String[]{MediaStore.MediaColumns.DATA};

                try (Cursor cursor = resolver.query(queryUri, pathProjection,
                        MediaStore.Images.Media.BUCKET_ID + "=?", new String[]{targetBucketId}, null)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            exactRelativePath = cursor.getString(0);
                            String sampleData = cursor.getString(1);
                            if (sampleData != null && !sampleData.isEmpty()) {
                                File parent = new File(sampleData).getParentFile();
                                if (parent != null) {
                                    exactAbsolutePath = parent.getAbsolutePath();
                                }
                            }
                        } else {
                            String sampleData = cursor.getString(0);
                            if (sampleData != null && !sampleData.isEmpty()) {
                                File parent = new File(sampleData).getParentFile();
                                if (parent != null) {
                                    exactAbsolutePath = parent.getAbsolutePath();
                                }
                            }
                        }
                    }
                }

                // --- 1b. CHECK IF ANY ITEM REQUIRES ALL FILES ACCESS (Android 11+) ---
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && exactRelativePath != null) {
                    boolean needsDirectFileAccess = false;
                    for (GalleryMediaItem item : items) {
                        if (!isAllowedMediaStoreDirectory(exactRelativePath, item.isVideo)) {
                            needsDirectFileAccess = true;
                            break;
                        }
                    }
                    if (needsDirectFileAccess && !hasAllFilesAccess()) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            activity.runOnUiThread(() -> showAllFilesAccessDialog(targetFolderName, callback));
                        } else {
                            String msg = "Android 10 restricts moving or copying to \"" + targetFolderName
                                    + "\". Choose a folder inside DCIM, Pictures, or Movies.";
                            activity.runOnUiThread(() -> {
                                if (!activity.isFinishing() && !activity.isDestroyed()) {
                                    callback.onTransferFailed(msg);
                                }
                            });
                        }
                        return;
                    }
                }

                // --- 2. PROCESS EACH ITEM ---
                for (GalleryMediaItem item : items) {
                    Uri newUri = null;
                    try {
                        Uri itemUri = getUriForSkeleton(item);
                        String realDisplayName = getDisplayNameJIT(resolver, itemUri);

                        String currentRelativePath = exactRelativePath;
                        String currentAbsolutePath = exactAbsolutePath;

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && currentRelativePath == null) {
                            currentRelativePath = (item.isVideo ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/" + targetFolderName + "/";
                        }
                        if (currentAbsolutePath == null) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && currentRelativePath != null) {
                                currentAbsolutePath = new File(Environment.getExternalStorageDirectory(), currentRelativePath).getAbsolutePath();
                            } else {
                                currentAbsolutePath = new File(Environment.getExternalStoragePublicDirectory(
                                        item.isVideo ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES), targetFolderName).getAbsolutePath();
                            }
                        }

                        String prefix = isMove ? "MOVED_" : "COPY_";
                        String newFileName = prefix + System.currentTimeMillis() + "_" + realDisplayName;

                        boolean useDirectFile = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                                || (!isAllowedMediaStoreDirectory(currentRelativePath, item.isVideo) && hasAllFilesAccess());

                        if (useDirectFile) {
                            copyDirectlyToFile(itemUri, currentAbsolutePath, newFileName);
                            successfullyCopiedUris.add(itemUri);
                            continue;
                        }

                        ContentValues values = new ContentValues();
                        values.put(MediaStore.MediaColumns.DISPLAY_NAME, newFileName);

                        String mimeType = resolver.getType(itemUri);
                        if (mimeType == null) mimeType = item.isVideo ? "video/mp4" : "image/jpeg";
                        values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);

                        values.put(MediaStore.MediaColumns.RELATIVE_PATH, currentRelativePath);
                        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                        Uri collectionUri = item.isVideo
                                ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                                : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);

                        try {
                            newUri = resolver.insert(collectionUri, values);
                        } catch (IllegalArgumentException iae) {
                            if (hasAllFilesAccess()) {
                                Log.w(TAG, "MediaStore rejected path; falling back to direct file write", iae);
                                copyDirectlyToFile(itemUri, currentAbsolutePath, newFileName);
                                successfullyCopiedUris.add(itemUri);
                                continue;
                            }
                            throw iae;
                        }
                        if (newUri == null) {
                            throw new IOException("Failed to create MediaStore record for " + realDisplayName);
                        }

                        // Stream Copy using the rebuilt URI
                        try (InputStream is = resolver.openInputStream(itemUri);
                             OutputStream os = resolver.openOutputStream(newUri)) {
                            if (is == null || os == null) throw new IOException("Failed to open streams.");
                            byte[] buffer = new byte[8192];
                            int bytesRead;
                            while ((bytesRead = is.read(buffer)) != -1) {
                                os.write(buffer, 0, bytesRead);
                            }
                        }

                        // Finalize
                        values.clear();
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                        resolver.update(newUri, values, null, null);

                        successfullyCopiedUris.add(itemUri);

                    } catch (Exception e) {
                        Log.e(TAG, "Failed to copy/move file", e);
                        if (newUri != null) {
                            try {
                                resolver.delete(newUri, null, null);
                            } catch (Exception ignored) {}
                        }
                        hasErrors = true;
                        lastErrorMessage = e.getMessage() != null && !e.getMessage().trim().isEmpty()
                                ? e.getMessage()
                                : e.getClass().getSimpleName();
                    }
                }

                // --- 3. REPORT BACK TO MAIN THREAD ---
                final boolean finalHasErrors = hasErrors;
                final String finalErrorMessage = lastErrorMessage;
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;

                    if (successfullyCopiedUris.isEmpty()) {
                        String msg = finalErrorMessage != null
                                ? "Failed to save to \"" + targetFolderName + "\": " + finalErrorMessage
                                : "Failed to process items.";
                        callback.onTransferFailed(msg);
                        return;
                    }

                    if (finalHasErrors) {
                        Toast.makeText(activity,
                                "Completed with some errors" + (finalErrorMessage != null ? ": " + finalErrorMessage : ""),
                                Toast.LENGTH_LONG).show();
                    } else {
                        String actionText = isMove ? "Moved to " : "Copied to ";
                        Toast.makeText(activity, actionText + targetFolderName, Toast.LENGTH_SHORT).show();
                    }

                    if (isMove) {
                        callback.onRequiresDeletion(successfullyCopiedUris);
                    } else {
                        callback.onTransferComplete();
                    }
                });

            } catch (Exception e) {
                Log.e(TAG, "Transfer engine crashed", e);
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        callback.onTransferFailed("Operation failed: " + e.getMessage());
                    }
                });
            }
        });
    }
}