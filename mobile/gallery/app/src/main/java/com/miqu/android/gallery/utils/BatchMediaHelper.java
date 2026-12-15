package com.miqu.android.gallery.utils;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.gallery.db.FavoritesDatabase;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.vault.VaultDatabase;
import com.miqu.android.gallery.vault.VaultItem;
import com.miqu.android.gallery.vault.VaultManager;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * Shared batch action helpers for multi-select operations across gallery screens.
 */
public final class BatchMediaHelper {

    private static final String TAG = "BatchMediaHelper";

    private BatchMediaHelper() {}

    public static final class BatchProgressDialog {
        public final AlertDialog dialog;
        public final LinearProgressIndicator progressBar;
        public final TextView statusText;

        BatchProgressDialog(AlertDialog dialog,
                            LinearProgressIndicator progressBar,
                            TextView statusText) {
            this.dialog = dialog;
            this.progressBar = progressBar;
            this.statusText = statusText;
        }
    }

    public interface VaultPreparedCallback {
        void onPrepared(List<VaultItem> copiedVaultItems, List<Uri> urisToDelete);
    }

    /**
     * Resolves selected item URIs back to their {@link GalleryMediaItem} instances.
     */
    public static List<GalleryMediaItem> resolveSelectedMedia(
            List<Uri> selectedUris,
            List<GalleryMediaItem> cachedMedia
    ) {
        List<GalleryMediaItem> result = new ArrayList<>();
        if (selectedUris == null || selectedUris.isEmpty() || cachedMedia == null) {
            return result;
        }
        Set<Uri> selectedSet = new HashSet<>(selectedUris);
        for (GalleryMediaItem media : cachedMedia) {
            if (selectedSet.contains(media.getUri())) {
                result.add(media);
            }
        }
        return result;
    }

    /**
     * Shows a determinate progress dialog for batch media operations.
     */
    public static BatchProgressDialog showBatchProgressDialog(
            Activity activity,
            String title,
            String initialText,
            int total
    ) {
        LinearLayout dialogLayout = new LinearLayout(activity);
        dialogLayout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * activity.getResources().getDisplayMetrics().density);
        dialogLayout.setPadding(pad, pad, pad, pad);

        LinearProgressIndicator progressBar = new LinearProgressIndicator(activity);
        progressBar.setIndeterminate(false);
        progressBar.setMax(total);
        progressBar.setProgress(0);

        TextView statusText = new TextView(activity);
        statusText.setPadding(0, (int) (12 * activity.getResources().getDisplayMetrics().density), 0, 0);
        statusText.setText(initialText);

        dialogLayout.addView(progressBar);
        dialogLayout.addView(statusText);

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(title)
                .setView(dialogLayout)
                .setCancelable(false)
                .show();
        return new BatchProgressDialog(dialog, progressBar, statusText);
    }

    /**
     * Encrypts and copies the given media items into Vault storage off the main thread.
     */
    public static void prepareVaultBatch(
            Activity activity,
            ExecutorService executorService,
            List<GalleryMediaItem> itemsToTransfer,
            VaultPreparedCallback callback
    ) {
        if (itemsToTransfer == null || itemsToTransfer.isEmpty()) return;
        final List<GalleryMediaItem> snapshot = new ArrayList<>(itemsToTransfer);
        final int total = snapshot.size();
        final BatchProgressDialog progress = showBatchProgressDialog(
                activity, "Moving to Vault", "Encrypting 0 of " + total + "...", total);
        final Context appContext = activity.getApplicationContext();

        executorService.execute(() -> {
            List<VaultItem> copiedVaultItems = new ArrayList<>();
            List<Uri> urisToDelete = new ArrayList<>();
            int index = 0;
            for (GalleryMediaItem media : snapshot) {
                index++;
                final int current = index;
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        progress.progressBar.setProgress(current - 1);
                        progress.statusText.setText("Encrypting " + current + " of " + total + "...");
                    }
                });
                Uri itemUri = media.getUri();
                String displayName = queryDisplayName(appContext.getContentResolver(), media.id, itemUri, media.isVideo);
                try {
                    File vaultFile = VaultManager.copyToVault(appContext, itemUri, displayName);
                    copiedVaultItems.add(new VaultItem(
                            0,
                            itemUri.toString(),
                            vaultFile.getAbsolutePath(),
                            displayName,
                            System.currentTimeMillis(),
                            media.isVideo,
                            media.duration,
                            media.width,
                            media.height
                    ));
                    urisToDelete.add(itemUri);
                } catch (Exception e) {
                    Log.e(TAG, "Vault copy failed for " + itemUri, e);
                }
            }

            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed() && progress.dialog.isShowing()) {
                    progress.dialog.dismiss();
                }
                if (copiedVaultItems.isEmpty()) {
                    Toast.makeText(activity, "Failed to move items to Vault", Toast.LENGTH_SHORT).show();
                    return;
                }
                callback.onPrepared(copiedVaultItems, urisToDelete);
            });
        });
    }

    /**
     * Persists prepared {@link VaultItem} records into {@link VaultDatabase} on a worker thread.
     */
    public static void commitVaultItems(
            Activity activity,
            ExecutorService executorService,
            List<VaultItem> itemsToInsert
    ) {
        if (itemsToInsert == null || itemsToInsert.isEmpty()) return;
        final List<VaultItem> snapshot = new ArrayList<>(itemsToInsert);
        final Context appContext = activity.getApplicationContext();
        executorService.execute(() -> {
            VaultDatabase db = VaultDatabase.getInstance(appContext);
            for (VaultItem vItem : snapshot) {
                db.insert(vItem);
            }
            activity.runOnUiThread(() -> Toast.makeText(
                    activity,
                    "Moved " + snapshot.size() + " item(s) to Vault",
                    Toast.LENGTH_SHORT
            ).show());
        });
    }

    /**
     * Deletes encrypted vault files for cancelled batch Vault operations.
     */
    public static void rollbackVaultItems(
            ExecutorService executorService,
            List<VaultItem> itemsToRollback
    ) {
        if (itemsToRollback == null || itemsToRollback.isEmpty()) return;
        final List<VaultItem> snapshot = new ArrayList<>(itemsToRollback);
        executorService.execute(() -> {
            for (VaultItem vItem : snapshot) {
                VaultManager.deleteVaultFile(vItem.vaultPath);
            }
        });
    }

    /**
     * Applies a batch favorite or unfavorite update to the selected items.
     */
    public static void applyBatchFavorites(
            Activity activity,
            ExecutorService executorService,
            List<GalleryMediaItem> items,
            List<Uri> uris,
            boolean makeFavorite,
            ActivityResultLauncher<IntentSenderRequest> favoriteLauncher,
            Runnable onLegacyComplete
    ) {
        if (uris == null || uris.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                PendingIntent favoriteRequest = MediaStore.createFavoriteRequest(
                        activity.getContentResolver(), uris, makeFavorite);
                favoriteLauncher.launch(new IntentSenderRequest.Builder(favoriteRequest.getIntentSender()).build());
            } catch (Exception e) {
                Log.e(TAG, "Favorite request failed", e);
                Toast.makeText(activity, "Unable to update favorites", Toast.LENGTH_SHORT).show();
            }
        } else {
            final Context appContext = activity.getApplicationContext();
            final List<GalleryMediaItem> snapshot = new ArrayList<>(items);
            executorService.execute(() -> {
                FavoritesDatabase db = FavoritesDatabase.getInstance(appContext);
                for (GalleryMediaItem item : snapshot) {
                    if (makeFavorite) {
                        db.addFavorite(item.id);
                    } else {
                        db.removeFavorite(item.id);
                    }
                }
                activity.runOnUiThread(() -> {
                    Toast.makeText(
                            activity,
                            makeFavorite ? "Added to favorites" : "Removed from favorites",
                            Toast.LENGTH_SHORT
                    ).show();
                    if (onLegacyComplete != null) {
                        onLegacyComplete.run();
                    }
                });
            });
        }
    }

    private static String queryDisplayName(
            ContentResolver resolver,
            long mediaId,
            Uri uri,
            boolean isVideo
    ) {
        String fallbackExt = isVideo ? ".mp4" : ".jpg";
        String name = "vault_" + System.currentTimeMillis() + fallbackExt;
        String[] proj = {MediaStore.MediaColumns.DISPLAY_NAME};
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bundle args = new Bundle();
            args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
            args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, MediaStore.Files.FileColumns._ID + "=?");
            args.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, new String[]{String.valueOf(mediaId)});
            try (Cursor c = resolver.query(MediaStore.Files.getContentUri("external"), proj, args, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) {
                    return c.getString(0);
                }
            } catch (Exception ignored) {}
        } else {
            try (Cursor c = resolver.query(uri, proj, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) {
                    return c.getString(0);
                }
            } catch (Exception ignored) {}
        }
        return name;
    }
}
