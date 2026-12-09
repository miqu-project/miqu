package com.miqu.android.gallery.utils;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.main.foldersfragment.Album;
import com.miqu.android.gallery.main.foldersfragment.AlbumLoader;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;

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
                folderNames.add(album.name);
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

    private void executeTransferEngine(List<GalleryMediaItem> items, String targetBucketId, String targetFolderName, boolean isMove, TransferCallback callback) {
        executorService.execute(() -> {
            try {
                ContentResolver resolver = activity.getContentResolver();
                List<Uri> successfullyCopiedUris = new ArrayList<>();
                boolean hasErrors = false;

                // --- 1. FIND THE EXACT PATH OF THE TARGET ALBUM ---
                String exactRelativePath = null;
                String exactAbsolutePath = null;

                Uri queryUri = MediaStore.Files.getContentUri("external");
                String[] pathProjection = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ?
                        new String[]{MediaStore.MediaColumns.RELATIVE_PATH} :
                        new String[]{MediaStore.MediaColumns.DATA};

                try (Cursor cursor = resolver.query(queryUri, pathProjection,
                        MediaStore.Images.Media.BUCKET_ID + "=?", new String[]{targetBucketId}, null)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            exactRelativePath = cursor.getString(0);
                        } else {
                            exactAbsolutePath = new File(cursor.getString(0)).getParent();
                        }
                    }
                }

                // --- 2. PROCESS EACH ITEM ---
                for (GalleryMediaItem item : items) {
                    try {
                        // FIXED: Rebuild URI and fetch Display Name JIT
                        Uri itemUri = getUriForSkeleton(item);
                        String realDisplayName = getDisplayNameJIT(resolver, itemUri);

                        String currentRelativePath = exactRelativePath;
                        String currentAbsolutePath = exactAbsolutePath;

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && currentRelativePath == null) {
                            currentRelativePath = (item.isVideo ? android.os.Environment.DIRECTORY_MOVIES : android.os.Environment.DIRECTORY_PICTURES) + "/" + targetFolderName + "/";
                        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && currentAbsolutePath == null) {
                            currentAbsolutePath = new File(android.os.Environment.getExternalStoragePublicDirectory(
                                    item.isVideo ? android.os.Environment.DIRECTORY_MOVIES : android.os.Environment.DIRECTORY_PICTURES), targetFolderName).getAbsolutePath();
                        }

                        ContentValues values = new ContentValues();
                        String prefix = isMove ? "MOVED_" : "COPY_";
                        String newFileName = prefix + System.currentTimeMillis() + "_" + realDisplayName;
                        values.put(MediaStore.MediaColumns.DISPLAY_NAME, newFileName);

                        String mimeType = resolver.getType(itemUri);
                        if (mimeType == null) mimeType = item.isVideo ? "video/mp4" : "image/jpeg";
                        values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);

                        Uri collectionUri;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            values.put(MediaStore.MediaColumns.RELATIVE_PATH, currentRelativePath);
                            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                            collectionUri = item.isVideo ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                                    : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                        } else {
                            File destDir = new File(currentAbsolutePath);
                            if (!destDir.exists()) destDir.mkdirs();
                            File destFile = new File(destDir, newFileName);
                            values.put(MediaStore.MediaColumns.DATA, destFile.getAbsolutePath());
                            collectionUri = item.isVideo ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                        }

                        Uri newUri = resolver.insert(collectionUri, values);
                        if (newUri == null) throw new IOException("Failed to create MediaStore record for " + realDisplayName);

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
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            values.clear();
                            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                            resolver.update(newUri, values, null, null);
                        } else {
                            android.media.MediaScannerConnection.scanFile(activity,
                                    new String[]{values.getAsString(MediaStore.MediaColumns.DATA)}, null, null);
                        }

                        // Success! Mark this URI as successfully copied.
                        successfullyCopiedUris.add(itemUri);

                    } catch (Exception e) {
                        Log.e(TAG, "Failed to copy/move file", e);
                        hasErrors = true;
                    }
                }

                // --- 3. REPORT BACK TO MAIN THREAD ---
                final boolean finalHasErrors = hasErrors;
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;

                    if (successfullyCopiedUris.isEmpty()) {
                        callback.onTransferFailed("Failed to process items.");
                        return;
                    }

                    if (finalHasErrors) {
                        Toast.makeText(activity, "Completed with some errors", Toast.LENGTH_SHORT).show();
                    } else {
                        String actionText = isMove ? "Moved to " : "Copied to ";
                        Toast.makeText(activity, actionText + targetFolderName, Toast.LENGTH_SHORT).show();
                    }

                    if (isMove) {
                        // Pass the exact rebuilt URIs back to the activity for deletion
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