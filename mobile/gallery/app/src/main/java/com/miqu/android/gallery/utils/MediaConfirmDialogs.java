package com.miqu.android.gallery.utils;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Environment;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * When {@code MANAGE_EXTERNAL_STORAGE} is granted on Android 11+,
 * {@code MediaStore.createDeleteRequest} and {@code MediaStore.createTrashRequest}
 * silently auto-approve with {@code RESULT_OK} without showing the system dialog.
 * These helpers ensure destructive operations always show an explicit in-app
 * confirmation dialog whenever the system will skip its own prompt.
 */
public final class MediaConfirmDialogs {

    private MediaConfirmDialogs() {}

    public static boolean skipsSystemConfirmation() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && Environment.isExternalStorageManager();
    }

    public static void confirmIfSystemSkips(@NonNull Context context,
                                              @NonNull String title,
                                              @NonNull String message,
                                              @NonNull String positiveLabel,
                                              @NonNull Runnable onConfirm,
                                              @Nullable Runnable onCancel) {
        if (!skipsSystemConfirmation()) {
            onConfirm.run();
            return;
        }
        if (context instanceof Activity) {
            Activity activity = (Activity) context;
            if (activity.isFinishing() || activity.isDestroyed()) {
                if (onCancel != null) onCancel.run();
                return;
            }
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("Cancel", (d, w) -> {
                    if (onCancel != null) onCancel.run();
                })
                .setOnCancelListener(d -> {
                    if (onCancel != null) onCancel.run();
                })
                .setPositiveButton(positiveLabel, (d, w) -> onConfirm.run())
                .show();
    }

    public static void confirmTrash(@NonNull Context context,
                                    int count,
                                    @NonNull Runnable onConfirm) {
        String noun = count == 1 ? "item" : "items";
        confirmIfSystemSkips(
                context,
                "Move to Trash?",
                "Move " + count + " " + noun + " to Trash?",
                "Move to Trash",
                onConfirm,
                null
        );
    }

    public static void confirmPermanentDelete(@NonNull Context context,
                                              int count,
                                              @NonNull Runnable onConfirm) {
        String noun = count == 1 ? "item" : "items";
        confirmIfSystemSkips(
                context,
                "Delete permanently?",
                "Permanently delete " + count + " " + noun + " from your device? This cannot be undone.",
                "Delete",
                onConfirm,
                null
        );
    }

    public static void confirmDeleteAfterMove(@NonNull Context context,
                                              int count,
                                              @NonNull Runnable onConfirm) {
        String noun = count == 1 ? "original file" : "original files";
        confirmIfSystemSkips(
                context,
                "Delete original after move?",
                "Copied to the destination folder. Delete " + count + " " + noun
                        + " from the source folder? Tapping Cancel keeps both copies.",
                "Delete original",
                onConfirm,
                null
        );
    }

    public static void confirmDeleteAfterVault(@NonNull Context context,
                                               int count,
                                               @NonNull Runnable onConfirm,
                                               @Nullable Runnable onCancel) {
        String noun = count == 1 ? "item" : "items";
        confirmIfSystemSkips(
                context,
                "Remove original from device?",
                "Encrypted and saved to Vault. Delete the original " + count + " " + noun
                        + " from your device?",
                "Delete original",
                onConfirm,
                onCancel
        );
    }
}
