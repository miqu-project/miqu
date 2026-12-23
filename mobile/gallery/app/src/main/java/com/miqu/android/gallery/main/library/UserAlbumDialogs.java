package com.miqu.android.gallery.main.library;

import android.content.Context;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.gallery.db.UserAlbumsDatabase;
import com.miqu.android.gallery.utils.SharedMediaPool;

import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * Shared Material dialogs for creating, renaming, deleting, and picking user albums.
 */
public final class UserAlbumDialogs {

    public interface OnAlbumCreatedListener {
        void onCreated(long albumId, @NonNull String name);
    }

    public interface OnAlbumRenamedListener {
        void onRenamed(@NonNull String newName);
    }

    public interface OnAlbumSelectedListener {
        void onSelected(long albumId, @NonNull String name);
    }

    private UserAlbumDialogs() {}

    private static EditText createNameInput(@NonNull Context context, @Nullable String initialText) {
        EditText input = new EditText(context);
        input.setHint("Album name");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setSingleLine(true);
        if (initialText != null) {
            input.setText(initialText);
            input.setSelection(initialText.length());
        }
        return input;
    }

    private static FrameLayout wrapInput(@NonNull Context context, @NonNull EditText input) {
        FrameLayout container = new FrameLayout(context);
        int padH = (int) (24 * context.getResources().getDisplayMetrics().density);
        int padT = (int) (8 * context.getResources().getDisplayMetrics().density);
        container.setPadding(padH, padT, padH, 0);
        container.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return container;
    }

    public static void showCreateDialog(@NonNull Context context,
                                        @Nullable OnAlbumCreatedListener listener) {
        EditText input = createNameInput(context, null);
        new MaterialAlertDialogBuilder(context)
                .setTitle("New album")
                .setView(wrapInput(context, input))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(context, "Please enter an album name", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    long id = UserAlbumsDatabase.getInstance(context).createAlbum(name);
                    if (id > 0) {
                        SharedMediaPool.notifyMediaChanged();
                        if (listener != null) listener.onCreated(id, name);
                    }
                })
                .show();
    }

    public static void showRenameDialog(@NonNull Context context,
                                        long albumId,
                                        @NonNull String currentName,
                                        @Nullable OnAlbumRenamedListener listener) {
        EditText input = createNameInput(context, currentName);
        new MaterialAlertDialogBuilder(context)
                .setTitle("Rename album")
                .setView(wrapInput(context, input))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Rename", (dialog, which) -> {
                    String newName = input.getText().toString().trim();
                    if (newName.isEmpty()) {
                        Toast.makeText(context, "Please enter an album name", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (UserAlbumsDatabase.getInstance(context).renameAlbum(albumId, newName)) {
                        SharedMediaPool.notifyMediaChanged();
                        if (listener != null) listener.onRenamed(newName);
                    }
                })
                .show();
    }

    public static void showDeleteDialog(@NonNull Context context,
                                        long albumId,
                                        @NonNull String albumName,
                                        @Nullable Runnable onDeleted) {
        new MaterialAlertDialogBuilder(context)
                .setTitle("Delete \"" + albumName + "\"?")
                .setMessage("This only removes the album from Your Albums. Your photos and videos stay safe on your device.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    if (UserAlbumsDatabase.getInstance(context).deleteAlbum(albumId)) {
                        SharedMediaPool.notifyMediaChanged();
                        if (onDeleted != null) onDeleted.run();
                    }
                })
                .show();
    }

    public static void showAlbumActionsDialog(@NonNull Context context,
                                              long albumId,
                                              @NonNull String albumName,
                                              @Nullable Runnable onChanged) {
        String[] options = new String[]{"Rename album", "Delete album"};
        new MaterialAlertDialogBuilder(context)
                .setTitle(albumName)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        showRenameDialog(context, albumId, albumName, newName -> {
                            if (onChanged != null) onChanged.run();
                        });
                    } else if (which == 1) {
                        showDeleteDialog(context, albumId, albumName, onChanged);
                    }
                })
                .show();
    }

    public static void showPickAlbumDialog(@NonNull Context context,
                                           @NonNull ExecutorService executorService,
                                           @NonNull OnAlbumSelectedListener listener) {
        executorService.execute(() -> {
            List<UserAlbumsDatabase.UserAlbumRecord> albums =
                    UserAlbumsDatabase.getInstance(context).getAllAlbums();

            if (context instanceof android.app.Activity) {
                android.app.Activity activity = (android.app.Activity) context;
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    showPickAlbumDialogUi(context, albums, listener);
                });
            }
        });
    }

    private static void showPickAlbumDialogUi(@NonNull Context context,
                                              @NonNull List<UserAlbumsDatabase.UserAlbumRecord> albums,
                                              @NonNull OnAlbumSelectedListener listener) {
        String[] labels = new String[albums.size() + 1];
        labels[0] = "+ New album";
        for (int i = 0; i < albums.size(); i++) {
            labels[i + 1] = albums.get(i).name;
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle("Add to album")
                .setItems(labels, (dialog, which) -> {
                    if (which == 0) {
                        showCreateDialog(context, listener::onSelected);
                    } else {
                        UserAlbumsDatabase.UserAlbumRecord selected = albums.get(which - 1);
                        listener.onSelected(selected.id, selected.name);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    public static void showTrashFromAlbumDialog(@NonNull Context context,
                                                int itemCount,
                                                @NonNull Runnable onRemoveFromAlbum,
                                                @NonNull Runnable onTrashOriginal) {
        String target = itemCount == 1 ? "this item" : "these " + itemCount + " items";
        String pronoun = itemCount == 1 ? "it" : "them";
        String message = "This will move " + target + " to Trash from the original device folder. "
                + "Would you rather remove " + pronoun + " from this album and keep the original"
                + (itemCount == 1 ? " file" : " files") + " where " + (itemCount == 1 ? "it is" : "they are") + "?";

        new MaterialAlertDialogBuilder(context)
                .setTitle("Trash original" + (itemCount == 1 ? " item?" : " items?"))
                .setMessage(message)
                .setPositiveButton("Trash original", (dialog, which) -> onTrashOriginal.run())
                .setNeutralButton("Remove from album", (dialog, which) -> onRemoveFromAlbum.run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    public static void showVaultFromAlbumDialog(@NonNull Context context,
                                                int itemCount,
                                                @NonNull Runnable onRemoveFromAlbum,
                                                @NonNull Runnable onMoveToVault) {
        String target = itemCount == 1 ? "this item" : "these " + itemCount + " items";
        String pronoun = itemCount == 1 ? "it" : "them";
        String message = "This will move " + target + " to Vault and remove " + pronoun
                + " from the original device folder. Would you rather remove " + pronoun
                + " from this album and keep the original"
                + (itemCount == 1 ? " file" : " files") + " where " + (itemCount == 1 ? "it is" : "they are") + "?";

        new MaterialAlertDialogBuilder(context)
                .setTitle("Move to Vault?")
                .setMessage(message)
                .setPositiveButton("Move to Vault", (dialog, which) -> onMoveToVault.run())
                .setNeutralButton("Remove from album", (dialog, which) -> onRemoveFromAlbum.run())
                .setNegativeButton("Cancel", null)
                .show();
    }
}
