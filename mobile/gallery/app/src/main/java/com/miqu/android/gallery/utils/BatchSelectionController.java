package com.miqu.android.gallery.utils;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.view.MenuItem;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultCaller;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.snackbar.Snackbar;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.db.RestoredDatabase;
import com.miqu.android.gallery.db.UserAlbumsDatabase;
import com.miqu.android.gallery.galleryview.GalleryActivity;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.galleryview.GalleryViewAdapter;
import com.miqu.android.gallery.main.library.UserAlbumDialogs;
import com.miqu.android.gallery.trash.LegacyTrashManager;
import com.miqu.android.gallery.vault.VaultDatabase;
import com.miqu.android.gallery.vault.VaultItem;
import com.miqu.android.gallery.vault.VaultManager;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ExecutorService;

/**
 * Centralizes all gallery media operations (batch selection actions, vault commit/restore/delete,
 * favorites, copy/move transfers, trash/restore, legacy pre-R permission queues, empty trash,
 * and clear restored) for both {@code RecentsFragment} and {@link GalleryActivity}.
 */
public final class BatchSelectionController {

    public interface Host {
        @Nullable Activity getActivity();
        @NonNull String getAlbumId();
        @NonNull List<GalleryMediaItem> getCachedMedia();
        @Nullable GalleryViewAdapter getAdapter();
        @Nullable View getSnackbarAnchor();
        void removeItems(@NonNull List<Uri> uris);
        void finishSelection();
        boolean isAlive();
    }

    private enum PendingBatchAction { NONE, TRASH, PERMANENT_DELETE }

    private final Host host;
    private final ExecutorService executorService;

    private final ActivityResultLauncher<IntentSenderRequest> deleteLauncher;
    private final ActivityResultLauncher<IntentSenderRequest> trashLauncher;
    private final ActivityResultLauncher<IntentSenderRequest> favoriteLauncher;
    private final ActivityResultLauncher<IntentSenderRequest> writePermissionLauncher;

    private PendingBatchAction pendingBatchAction = PendingBatchAction.NONE;
    private final Queue<GalleryMediaItem> legacyQueue = new LinkedList<>();
    private final List<Uri> legacyProcessedUris = new ArrayList<>();
    private GalleryMediaItem currentLegacyItem = null;
    private File currentTrashedBackupFile = null;

    private List<Uri> pendingDeleteUris = new ArrayList<>();
    private List<Uri> pendingFavoriteUris = new ArrayList<>();
    private boolean pendingFavoriteMake = true;
    private boolean pendingRestore = false;
    private final List<Long> pendingRestoreIds = new ArrayList<>();
    private final List<VaultItem> pendingVaultItems = new ArrayList<>();

    public BatchSelectionController(@NonNull ActivityResultCaller caller,
                                    @NonNull ExecutorService executorService,
                                    @NonNull Host host) {
        this.executorService = executorService;
        this.host = host;

        this.deleteLauncher = caller.registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                    Activity activity = host.getActivity();
                    if (result.getResultCode() == Activity.RESULT_OK && activity != null) {
                        if (!pendingVaultItems.isEmpty()) {
                            List<VaultItem> itemsToInsert = new ArrayList<>(pendingVaultItems);
                            pendingVaultItems.clear();
                            BatchMediaHelper.commitVaultItems(activity, executorService, itemsToInsert);
                        }
                        if (!pendingDeleteUris.isEmpty()) {
                            host.removeItems(new ArrayList<>(pendingDeleteUris));
                            host.finishSelection();
                            SharedMediaPool.notifyMediaChanged();
                        }
                    } else if (!pendingVaultItems.isEmpty()) {
                        List<VaultItem> itemsToRollback = new ArrayList<>(pendingVaultItems);
                        pendingVaultItems.clear();
                        BatchMediaHelper.rollbackVaultItems(executorService, itemsToRollback);
                    }
                    pendingDeleteUris.clear();
                });

        this.favoriteLauncher = caller.registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                    Activity activity = host.getActivity();
                    if (result.getResultCode() == Activity.RESULT_OK && activity != null) {
                        if (!pendingFavoriteMake && "favorites".equals(host.getAlbumId()) && !pendingFavoriteUris.isEmpty()) {
                            host.removeItems(new ArrayList<>(pendingFavoriteUris));
                        }
                        host.finishSelection();
                        SharedMediaPool.notifyMediaChanged();
                        Toast.makeText(
                                activity,
                                pendingFavoriteMake ? "Added to favorites" : "Removed from favorites",
                                Toast.LENGTH_SHORT
                        ).show();
                    }
                    pendingFavoriteUris.clear();
                });

        this.trashLauncher = caller.registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                    Activity activity = host.getActivity();
                    if (result.getResultCode() == Activity.RESULT_OK && activity != null) {
                        host.removeItems(new ArrayList<>(pendingDeleteUris));
                        host.finishSelection();
                        SharedMediaPool.notifyMediaChanged();
                        if (pendingRestore && !pendingRestoreIds.isEmpty()) {
                            List<Long> idsToRecord = new ArrayList<>(pendingRestoreIds);
                            executorService.execute(() ->
                                    RestoredDatabase.getInstance(activity).recordRestored(idsToRecord));
                            View anchor = host.getSnackbarAnchor();
                            if (anchor != null) {
                                Snackbar.make(anchor, "Restored " + idsToRecord.size() + " item(s)", Snackbar.LENGTH_LONG)
                                        .setAction("View", v -> {
                                            Intent intent = new Intent(activity, GalleryActivity.class);
                                            intent.putExtra("album_id", "restored");
                                            intent.putExtra("album_name", "Restored");
                                            activity.startActivity(intent);
                                        })
                                        .show();
                            }
                        }
                    }
                    pendingDeleteUris.clear();
                    pendingRestore = false;
                    pendingRestoreIds.clear();
                });

        this.writePermissionLauncher = caller.registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && currentLegacyItem != null) {
                        executorService.execute(() -> {
                            if (pendingBatchAction == PendingBatchAction.TRASH) {
                                executeSingleLegacyTrash(currentLegacyItem);
                            } else if (pendingBatchAction == PendingBatchAction.PERMANENT_DELETE) {
                                executeSingleLegacyDelete(currentLegacyItem);
                            }
                        });
                    } else {
                        if (pendingBatchAction == PendingBatchAction.TRASH && currentTrashedBackupFile != null) {
                            currentTrashedBackupFile.delete();
                        }
                        currentLegacyItem = null;
                        currentTrashedBackupFile = null;
                        processNextLegacyItem();
                    }
                });
    }

    public boolean isBusy() {
        return pendingBatchAction != PendingBatchAction.NONE;
    }

    public boolean handleMenuItem(@NonNull MenuItem item) {
        GalleryViewAdapter adapter = host.getAdapter();
        Activity activity = host.getActivity();
        if (adapter == null || activity == null) return false;

        int itemId = item.getItemId();
        if (itemId == R.id.action_select_all) {
            adapter.selectAll();
            return true;
        }
        if (adapter.getSelectedItems().isEmpty()) return true;

        List<Uri> selectedUris = new ArrayList<>(adapter.getSelectedItems());
        List<GalleryMediaItem> selectedItems =
                BatchMediaHelper.resolveSelectedMedia(selectedUris, host.getCachedMedia());
        String albumId = host.getAlbumId();

        if (itemId == R.id.action_restore) {
            if ("vault".equals(albumId)) {
                restoreVaultItems(activity, selectedItems);
                return true;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pendingDeleteUris = new ArrayList<>(selectedUris);
                pendingRestore = true;
                pendingRestoreIds.clear();
                for (GalleryMediaItem media : selectedItems) {
                    pendingRestoreIds.add(media.id);
                }
                PendingIntent req = MediaStore.createTrashRequest(activity.getContentResolver(), selectedUris, false);
                trashLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
            }
            return true;
        } else if (itemId == R.id.action_move_to_vault) {
            if (UserAlbumsDatabase.isUserAlbumId(albumId)) {
                UserAlbumDialogs.showVaultFromAlbumDialog(
                        activity,
                        selectedItems.size(),
                        () -> removeSelectedFromUserAlbum(activity, albumId, selectedItems, selectedUris),
                        () -> moveToVault(activity, selectedItems, true)
                );
            } else {
                moveToVault(activity, selectedItems, false);
            }
            return true;
        } else if (itemId == R.id.action_delete_permanently) {
            if ("vault".equals(albumId)) {
                deleteVaultItems(activity, selectedItems);
                return true;
            }
            MediaConfirmDialogs.confirmPermanentDelete(activity, selectedUris.size(),
                    () -> launchDelete(activity, selectedUris));
            return true;
        } else if (itemId == R.id.action_share) {
            MediaShareUtils.shareMedia(activity, selectedUris);
            host.finishSelection();
            return true;
        } else if (itemId == R.id.action_favourite) {
            boolean makeFavorite = !"favorites".equals(albumId);
            pendingFavoriteMake = makeFavorite;
            pendingFavoriteUris = new ArrayList<>(selectedUris);
            BatchMediaHelper.applyBatchFavorites(
                    activity,
                    executorService,
                    selectedItems,
                    selectedUris,
                    makeFavorite,
                    favoriteLauncher,
                    () -> {
                        if (!makeFavorite && "favorites".equals(albumId)) {
                            host.removeItems(selectedUris);
                        }
                        host.finishSelection();
                        SharedMediaPool.notifyMediaChanged();
                    });
            return true;
        } else if (itemId == R.id.action_add_to_album) {
            List<Long> mediaIds = new ArrayList<>(selectedItems.size());
            for (GalleryMediaItem media : selectedItems) {
                mediaIds.add(media.id);
            }
            UserAlbumDialogs.showPickAlbumDialog(activity, executorService, (targetAlbumId, targetName) ->
                    executorService.execute(() -> {
                        UserAlbumsDatabase.getInstance(activity).addMedia(targetAlbumId, mediaIds);
                        SharedMediaPool.notifyMediaChanged();
                        if (host.isAlive()) {
                            activity.runOnUiThread(() -> {
                                host.finishSelection();
                                Toast.makeText(activity,
                                        "Added " + mediaIds.size() + " item(s) to " + targetName,
                                        Toast.LENGTH_SHORT).show();
                            });
                        }
                    }));
            return true;
        } else if (itemId == R.id.action_remove_from_album) {
            removeSelectedFromUserAlbum(activity, albumId, selectedItems, selectedUris);
            return true;
        } else if (itemId == R.id.action_copy_to_folder) {
            startMediaTransfer(activity, selectedItems, false);
            return true;
        } else if (itemId == R.id.action_move_to_folder) {
            startMediaTransfer(activity, selectedItems, true);
            return true;
        } else if (itemId == R.id.action_trash) {
            Runnable trashAction = () -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pendingDeleteUris = new ArrayList<>(selectedUris);
                    PendingIntent req = MediaStore.createTrashRequest(activity.getContentResolver(), selectedUris, true);
                    trashLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
                } else {
                    legacyBatchTrash(selectedItems);
                }
            };
            if (UserAlbumsDatabase.isUserAlbumId(albumId)) {
                UserAlbumDialogs.showTrashFromAlbumDialog(
                        activity,
                        selectedItems.size(),
                        () -> removeSelectedFromUserAlbum(activity, albumId, selectedItems, selectedUris),
                        trashAction
                );
            } else {
                MediaConfirmDialogs.confirmTrash(activity, selectedUris.size(), trashAction);
            }
            return true;
        } else if (itemId == R.id.action_delete_from_device) {
            MediaConfirmDialogs.confirmPermanentDelete(activity, selectedUris.size(),
                    () -> launchDelete(activity, selectedUris));
            return true;
        }

        return false;
    }

    private void removeSelectedFromUserAlbum(@NonNull Activity activity,
                                             @NonNull String albumId,
                                             @NonNull List<GalleryMediaItem> selectedItems,
                                             @NonNull List<Uri> selectedUris) {
        long userAlbumId = UserAlbumsDatabase.parseUserAlbumId(albumId);
        if (userAlbumId <= 0) return;
        List<Long> mediaIds = new ArrayList<>(selectedItems.size());
        for (GalleryMediaItem media : selectedItems) {
            mediaIds.add(media.id);
        }
        executorService.execute(() -> {
            UserAlbumsDatabase.getInstance(activity).removeMedia(userAlbumId, mediaIds);
            SharedMediaPool.notifyMediaChanged();
            if (host.isAlive()) {
                activity.runOnUiThread(() -> {
                    host.removeItems(selectedUris);
                    host.finishSelection();
                    Toast.makeText(activity,
                            "Removed " + mediaIds.size() + " item(s) from album",
                            Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    public void emptyTrash() {
        Activity activity = host.getActivity();
        List<GalleryMediaItem> mediaList = host.getCachedMedia();
        if (activity == null || mediaList.isEmpty()) return;
        List<Uri> allTrashUris = new ArrayList<>(mediaList.size());
        for (GalleryMediaItem media : mediaList) {
            allTrashUris.add(media.getUri());
        }
        MediaConfirmDialogs.confirmPermanentDelete(activity, allTrashUris.size(),
                () -> launchDelete(activity, allTrashUris));
    }

    public void clearRestored(@NonNull Runnable onCleared) {
        Activity activity = host.getActivity();
        if (activity == null) return;
        executorService.execute(() -> {
            RestoredDatabase.getInstance(activity).clearAll();
            if (host.isAlive()) {
                activity.runOnUiThread(onCleared);
            }
        });
    }

    private void launchDelete(@NonNull Activity activity, @NonNull List<Uri> uris) {
        pendingDeleteUris = new ArrayList<>(uris);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            PendingIntent req = MediaStore.createDeleteRequest(activity.getContentResolver(), uris);
            deleteLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
        } else {
            permanentlyDeleteOriginals(uris);
        }
    }

    private void moveToVault(@NonNull Activity activity,
                             @NonNull List<GalleryMediaItem> items,
                             boolean alreadyConfirmed) {
        BatchMediaHelper.prepareVaultBatch(
                activity,
                executorService,
                items,
                (copiedVaultItems, urisToDelete) -> {
                    if (!host.isAlive()) return;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Runnable launchDeleteRequest = () -> {
                            pendingVaultItems.clear();
                            pendingVaultItems.addAll(copiedVaultItems);
                            pendingDeleteUris = new ArrayList<>(urisToDelete);
                            PendingIntent req = MediaStore.createDeleteRequest(activity.getContentResolver(), urisToDelete);
                            deleteLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
                        };
                        if (alreadyConfirmed) {
                            launchDeleteRequest.run();
                        } else {
                            MediaConfirmDialogs.confirmDeleteAfterVault(
                                    activity,
                                    urisToDelete.size(),
                                    launchDeleteRequest,
                                    () -> BatchMediaHelper.rollbackVaultItems(executorService, copiedVaultItems)
                            );
                        }
                    } else {
                        BatchMediaHelper.commitVaultItems(activity, executorService, copiedVaultItems);
                        permanentlyDeleteOriginals(urisToDelete);
                    }
                });
    }

    private void deleteVaultItems(@NonNull Activity activity, @NonNull List<GalleryMediaItem> items) {
        executorService.execute(() -> {
            VaultDatabase db = VaultDatabase.getInstance(activity);
            List<Uri> deleted = new ArrayList<>();
            for (GalleryMediaItem media : items) {
                VaultItem vItem = db.getById(media.id);
                if (vItem != null) {
                    VaultManager.deleteVaultFile(vItem.vaultPath);
                    db.delete(vItem.id);
                    deleted.add(media.getUri());
                }
            }
            if (host.isAlive()) {
                activity.runOnUiThread(() -> {
                    host.removeItems(deleted);
                    host.finishSelection();
                    Toast.makeText(activity, "Deleted " + deleted.size() + " item(s) from Vault", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void restoreVaultItems(@NonNull Activity activity, @NonNull List<GalleryMediaItem> items) {
        if (items.isEmpty()) return;
        final List<GalleryMediaItem> snapshot = new ArrayList<>(items);
        final int total = snapshot.size();
        final BatchMediaHelper.BatchProgressDialog progress =
                BatchMediaHelper.showBatchProgressDialog(
                        activity, "Restoring from Vault", "Restoring 0 of " + total + "...", total);

        executorService.execute(() -> {
            VaultDatabase db = VaultDatabase.getInstance(activity);
            List<Uri> restored = new ArrayList<>();
            int index = 0;
            for (GalleryMediaItem media : snapshot) {
                index++;
                final int current = index;
                activity.runOnUiThread(() -> {
                    if (host.isAlive()) {
                        progress.progressBar.setProgress(current - 1);
                        progress.statusText.setText("Restoring " + current + " of " + total + "...");
                    }
                });
                VaultItem vItem = db.getById(media.id);
                if (vItem != null) {
                    try {
                        VaultManager.restoreToMediaStore(activity, vItem);
                        VaultManager.deleteVaultFile(vItem.vaultPath);
                        db.delete(vItem.id);
                        restored.add(media.getUri());
                    } catch (Exception e) {
                        android.util.Log.e("BatchSelection", "Vault restore failed for id=" + media.id, e);
                    }
                }
            }
            if (host.isAlive()) {
                activity.runOnUiThread(() -> {
                    if (progress.dialog.isShowing()) {
                        progress.dialog.dismiss();
                    }
                    host.removeItems(restored);
                    host.finishSelection();
                    SharedMediaPool.notifyMediaChanged();
                    Toast.makeText(activity, "Restored " + restored.size() + " item(s) from Vault", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void startMediaTransfer(@NonNull Activity activity, @NonNull List<GalleryMediaItem> items, boolean isMove) {
        MediaTransferManager transferManager = new MediaTransferManager(activity, executorService);
        transferManager.startTransfer(items, isMove, new MediaTransferManager.TransferCallback() {
            @Override
            public void onTransferComplete() {
                host.finishSelection();
                SharedMediaPool.notifyMediaChanged();
            }

            @Override
            public void onTransferFailed(String error) {
                if (!host.isAlive()) return;
                Activity current = host.getActivity();
                if (current == null || current.isFinishing() || current.isDestroyed()) return;
                String msg = (error != null && !error.trim().isEmpty()) ? error : "Transfer failed.";
                if (msg.startsWith("Cancelled")) {
                    Toast.makeText(current, msg, Toast.LENGTH_SHORT).show();
                } else {
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(current)
                            .setTitle("Transfer Failed")
                            .setMessage(msg)
                            .setPositiveButton("OK", null)
                            .show();
                }
            }

            @Override
            public void onRequiresDeletion(List<Uri> urisToDelete) {
                if (!host.isAlive()) return;
                Activity current = host.getActivity();
                if (current != null) {
                    MediaConfirmDialogs.confirmDeleteAfterMove(current, urisToDelete.size(),
                            () -> launchDelete(current, urisToDelete));
                }
            }
        });
    }

    private void legacyBatchTrash(@NonNull List<GalleryMediaItem> items) {
        pendingBatchAction = PendingBatchAction.TRASH;
        legacyQueue.clear();
        legacyQueue.addAll(items);
        legacyProcessedUris.clear();
        processNextLegacyItem();
    }

    private void permanentlyDeleteOriginals(@NonNull List<Uri> uris) {
        List<GalleryMediaItem> itemsToDelete = new ArrayList<>();
        for (GalleryMediaItem media : host.getCachedMedia()) {
            if (uris.contains(media.getUri())) itemsToDelete.add(media);
        }
        pendingBatchAction = PendingBatchAction.PERMANENT_DELETE;
        legacyQueue.clear();
        legacyQueue.addAll(itemsToDelete);
        legacyProcessedUris.clear();
        processNextLegacyItem();
    }

    private void processNextLegacyItem() {
        Activity activity = host.getActivity();
        if (legacyQueue.isEmpty() || activity == null) {
            if (activity != null && host.isAlive()) {
                activity.runOnUiThread(() -> {
                    host.removeItems(new ArrayList<>(legacyProcessedUris));
                    host.finishSelection();
                    SharedMediaPool.notifyMediaChanged();
                    pendingBatchAction = PendingBatchAction.NONE;
                    currentLegacyItem = null;
                    currentTrashedBackupFile = null;
                });
            } else {
                pendingBatchAction = PendingBatchAction.NONE;
                currentLegacyItem = null;
                currentTrashedBackupFile = null;
            }
            return;
        }
        currentLegacyItem = legacyQueue.poll();
        currentTrashedBackupFile = null;
        executorService.execute(() -> {
            if (pendingBatchAction == PendingBatchAction.TRASH) {
                executeSingleLegacyTrash(currentLegacyItem);
            } else if (pendingBatchAction == PendingBatchAction.PERMANENT_DELETE) {
                executeSingleLegacyDelete(currentLegacyItem);
            }
        });
    }

    private void executeSingleLegacyDelete(@NonNull GalleryMediaItem item) {
        Activity activity = host.getActivity();
        if (activity == null) {
            processNextLegacyItem();
            return;
        }
        try {
            Uri uri = item.getUri();
            if (activity.getContentResolver().delete(uri, null, null) > 0) {
                legacyProcessedUris.add(uri);
            }
            processNextLegacyItem();
        } catch (SecurityException e) {
            handleLegacySecurityException(activity, e, false);
        }
    }

    private void executeSingleLegacyTrash(@NonNull GalleryMediaItem item) {
        Activity activity = host.getActivity();
        if (activity == null) {
            processNextLegacyItem();
            return;
        }
        Uri uri = item.getUri();
        String displayName = "trashed_" + System.currentTimeMillis();
        String[] proj = { MediaStore.MediaColumns.DISPLAY_NAME };
        try (Cursor c = activity.getContentResolver().query(uri, proj, null, null, null)) {
            if (c != null && c.moveToFirst()) displayName = c.getString(0);
        } catch (Exception ignored) {}

        currentTrashedBackupFile = LegacyTrashManager.moveToTrash(
                activity.getApplicationContext(), uri, displayName);
        if (currentTrashedBackupFile == null) {
            processNextLegacyItem();
            return;
        }
        try {
            if (activity.getContentResolver().delete(uri, null, null) > 0) {
                legacyProcessedUris.add(uri);
            }
            processNextLegacyItem();
        } catch (SecurityException e) {
            handleLegacySecurityException(activity, e, true);
        }
    }

    private void handleLegacySecurityException(@NonNull Activity activity,
                                               @NonNull SecurityException e,
                                               boolean deleteBackupOnFailure) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e instanceof android.app.RecoverableSecurityException) {
            try {
                android.app.RecoverableSecurityException rse = (android.app.RecoverableSecurityException) e;
                PendingIntent intent = rse.getUserAction().getActionIntent();
                activity.runOnUiThread(() -> writePermissionLauncher.launch(
                        new IntentSenderRequest.Builder(intent.getIntentSender()).build()));
                return;
            } catch (Exception ignored) {}
        }
        if (deleteBackupOnFailure && currentTrashedBackupFile != null) {
            currentTrashedBackupFile.delete();
        }
        processNextLegacyItem();
    }
}
