package com.miqu.android.gallery.main.library;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.db.UserAlbumsDatabase;
import com.miqu.android.gallery.galleryview.GalleryActivity;
import com.miqu.android.gallery.vault.VaultSetupActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

public class LibraryAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    public static final int TYPE_HEADER = 0;
    public static final int TYPE_SPECIAL = 1;
    public static final int TYPE_FOLDER = 2;
    public static final int TYPE_USER_ALBUM = 3;
    public static final int TYPE_CREATE_ALBUM = 4;
    public static final int TYPE_PLACE = 5;

    public interface OnUserAlbumsChangedListener {
        void onUserAlbumsChanged();
    }

    public interface OnPlaceLongClickListener {
        void onPlaceLongClick(Album placeAlbum);
    }

    private static final String PREFS_NAME = "vault_prefs";
    private static final String KEY_USE_SYSTEM_AUTH = "use_system_biometric_authentication";
    private static final String KEY_VAULT_PIN = "vault_pin";
    private static final String KEY_PIN_SETUP = "pin_setup";

    private static class LibraryItem {
        final int type;
        final String headerTitle;
        final Album album;

        private LibraryItem(int type, String headerTitle, Album album) {
            this.type = type;
            this.headerTitle = headerTitle;
            this.album = album;
        }

        static LibraryItem header(String title) {
            return new LibraryItem(TYPE_HEADER, title, null);
        }

        static LibraryItem special(Album album) {
            return new LibraryItem(TYPE_SPECIAL, null, album);
        }

        static LibraryItem folder(Album album) {
            return new LibraryItem(TYPE_FOLDER, null, album);
        }

        static LibraryItem userAlbum(Album album) {
            return new LibraryItem(TYPE_USER_ALBUM, null, album);
        }

        static LibraryItem createAlbum() {
            return new LibraryItem(TYPE_CREATE_ALBUM, null, null);
        }

        static LibraryItem place(Album album) {
            return new LibraryItem(TYPE_PLACE, null, album);
        }
    }

    private final List<LibraryItem> items = new ArrayList<>();
    private final Context context;
    private OnUserAlbumsChangedListener onUserAlbumsChangedListener;
    private OnPlaceLongClickListener onPlaceLongClickListener;

    public LibraryAdapter(Context context) {
        this.context = context;
    }

    public void setOnUserAlbumsChangedListener(OnUserAlbumsChangedListener listener) {
        this.onUserAlbumsChangedListener = listener;
    }

    public void setOnPlaceLongClickListener(OnPlaceLongClickListener listener) {
        this.onPlaceLongClickListener = listener;
    }

    public boolean isHeader(int position) {
        return position >= 0 && position < items.size() && items.get(position).type == TYPE_HEADER;
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position).type;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(context);
        if (viewType == TYPE_HEADER) {
            View view = inflater.inflate(R.layout.item_library_header, parent, false);
            return new HeaderViewHolder(view);
        }
        if (viewType == TYPE_CREATE_ALBUM) {
            View view = inflater.inflate(R.layout.item_library_create_album, parent, false);
            return new CreateAlbumViewHolder(view);
        }
        View view = inflater.inflate(R.layout.item_album, parent, false);
        return new AlbumViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder rawHolder, int position) {
        LibraryItem item = items.get(position);
        if (item.type == TYPE_HEADER) {
            HeaderViewHolder holder = (HeaderViewHolder) rawHolder;
            holder.title.setText(item.headerTitle);
            return;
        }
        if (item.type == TYPE_CREATE_ALBUM) {
            rawHolder.itemView.setOnClickListener(v ->
                    UserAlbumDialogs.showCreateDialog(context, (id, name) -> {
                        if (onUserAlbumsChangedListener != null) {
                            onUserAlbumsChangedListener.onUserAlbumsChanged();
                        }
                    }));
            return;
        }

        AlbumViewHolder holder = (AlbumViewHolder) rawHolder;
        Album album = item.album;

        if (item.type == TYPE_SPECIAL) {
            LibraryAdapter.bindSpecialRow(holder.itemView, album);
        } else {
            holder.specialItem.setVisibility(View.GONE);
            holder.albumItem.setVisibility(View.VISIBLE);

            holder.albumName.setText(album.name);
            String countText = album.itemCount + " items";
            holder.itemCount.setText(countText);

            if (album.coverUri != null) {
                Glide.with(context)
                        .load(album.coverUri)
                        .centerCrop()
                        .format(DecodeFormat.PREFER_RGB_565)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .skipMemoryCache(false)
                        .dontAnimate()
                        .into(holder.albumImage);
            } else {
                holder.albumImage.setImageResource(R.drawable.ic_gallery);
            }
        }

        holder.itemView.setOnClickListener(v -> openAlbum(context, album));

        if (item.type == TYPE_USER_ALBUM) {
            holder.itemView.setOnLongClickListener(v -> {
                long userAlbumId = UserAlbumsDatabase.parseUserAlbumId(album.id);
                if (userAlbumId > 0) {
                    UserAlbumDialogs.showAlbumActionsDialog(context, userAlbumId, album.name, () -> {
                        if (onUserAlbumsChangedListener != null) {
                            onUserAlbumsChangedListener.onUserAlbumsChanged();
                        }
                    });
                }
                return true;
            });
        } else if (item.type == TYPE_PLACE && onPlaceLongClickListener != null) {
            holder.itemView.setOnLongClickListener(v -> {
                onPlaceLongClickListener.onPlaceLongClick(album);
                return true;
            });
        } else {
            holder.itemView.setOnLongClickListener(null);
        }
    }

    public static void openAlbum(Context context, Album album) {
        if ("vault".equals(album.id)) {
            handleVaultEntry(context);
        } else {
            openGallery(context, album.name, album.id);
        }
    }

    public static int getSpecialIconRes(String albumId) {
        switch (albumId) {
            case "videos":
                return R.drawable.ic_video;
            case "all":
                return R.drawable.ic_gallery;
            case "images":
                return R.drawable.ic_photo;
            case "trash":
                return R.drawable.ic_delete;
            case "restored":
                return R.drawable.ic_restore;
            case "favorites":
                return R.drawable.ic_favorite;
            case "vault":
                return R.drawable.ic_image_broken;
            default:
                return R.drawable.ic_folder;
        }
    }

    public static String getSpecialSubtitle(String albumId) {
        switch (albumId) {
            case "videos":
                return "All video files";
            case "all":
                return "All media files";
            case "images":
                return "All image files";
            case "trash":
                return "Recently deleted";
            case "restored":
                return "Recently restored";
            case "favorites":
                return "Starred items";
            case "vault":
                return "Hidden files";
            default:
                return "Media folder";
        }
    }

    public static void bindSpecialRow(View rowView, Album album) {
        View specialItem = rowView.findViewById(R.id.specialItem);
        View albumItem = rowView.findViewById(R.id.albumItem);
        ImageView specialIcon = rowView.findViewById(R.id.specialIcon);
        TextView specialTitle = rowView.findViewById(R.id.specialTitle);
        TextView specialSubtitle = rowView.findViewById(R.id.specialSubtitle);

        specialItem.setVisibility(View.VISIBLE);
        albumItem.setVisibility(View.GONE);
        specialTitle.setText(album.name);
        specialIcon.setImageResource(getSpecialIconRes(album.id));
        specialSubtitle.setText(getSpecialSubtitle(album.id));
    }

    private static void handleVaultEntry(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        boolean useSystemAuth = prefs.getBoolean(KEY_USE_SYSTEM_AUTH, false);
        boolean pinSetup = prefs.getBoolean(KEY_PIN_SETUP, false);

        if (useSystemAuth) {
            showBiometricPrompt(context);
            return;
        }

        if (pinSetup) {
            showPinPrompt(context);
            return;
        }

        launchVaultSetup(context);
    }

    private static void launchVaultSetup(Context context) {
        Intent intent = new Intent(context, VaultSetupActivity.class);
        context.startActivity(intent);
    }

    private static void showBiometricPrompt(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean pinSetup = prefs.getBoolean(KEY_PIN_SETUP, false);

        Executor executor = ContextCompat.getMainExecutor(context);

        BiometricPrompt biometricPrompt =
                new BiometricPrompt((FragmentActivity) context, executor,
                        new BiometricPrompt.AuthenticationCallback() {

                            @Override
                            public void onAuthenticationSucceeded(
                                    @NonNull BiometricPrompt.AuthenticationResult result) {
                                openVaultNow(context);
                            }

                            @Override
                            public void onAuthenticationError(
                                    int errorCode,
                                    @NonNull CharSequence errString) {
                                if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON && pinSetup) {
                                    showPinPrompt(context);
                                }
                            }
                        });

        BiometricPrompt.PromptInfo promptInfo =
                new BiometricPrompt.PromptInfo.Builder()
                        .setTitle("Unlock Vault")
                        .setSubtitle("Authenticate with fingerprint or face")
                        .setAllowedAuthenticators(
                                BiometricManager.Authenticators.BIOMETRIC_STRONG
                        )
                        .setNegativeButtonText(pinSetup ? "Use PIN" : "Cancel")
                        .build();

        biometricPrompt.authenticate(promptInfo);
    }

    private static void showPinPrompt(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean pinSetup = prefs.getBoolean(KEY_PIN_SETUP, false);
        String savedPin = prefs.getString(KEY_VAULT_PIN, null);
        if (!pinSetup || savedPin == null || savedPin.isEmpty()) {
            launchVaultSetup(context);
            return;
        }

        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.dialog_vault_pin, null);
        dialog.setContentView(view);

        EditText pinInput = view.findViewById(R.id.pin_input);
        pinInput.requestFocus();
        View unlockBtn = view.findViewById(R.id.btn_unlock);
        View forgotBtn = view.findViewById(R.id.btn_forgot);

        unlockBtn.setOnClickListener(v -> {
            String enteredPin = pinInput.getText().toString();
            if (savedPin.equals(enteredPin)) {
                dialog.dismiss();
                openVaultNow(context);
            } else {
                pinInput.setError("Incorrect PIN");
            }
        });

        forgotBtn.setOnClickListener(v -> {
            context.startActivity(new Intent(context, VaultSetupActivity.class));
            dialog.dismiss();
        });

        dialog.show();
    }

    private static void openGallery(Context context, String name, String id) {
        Intent intent = new Intent(context, GalleryActivity.class);
        intent.putExtra("album_id", id);
        intent.putExtra("album_name", name);
        context.startActivity(intent);
    }

    private static void openVaultNow(Context context) {
        Intent intent = new Intent(context, GalleryActivity.class);
        intent.putExtra("album_id", "vault");
        intent.putExtra("album_name", "Vault");
        context.startActivity(intent);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class HeaderViewHolder extends RecyclerView.ViewHolder {
        final TextView title;

        HeaderViewHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.sectionHeaderTitle);
        }
    }

    static class CreateAlbumViewHolder extends RecyclerView.ViewHolder {
        CreateAlbumViewHolder(@NonNull View itemView) {
            super(itemView);
        }
    }

    static class AlbumViewHolder extends RecyclerView.ViewHolder {
        ImageView albumImage;
        TextView albumName;
        TextView itemCount;
        LinearLayout albumItem, specialItem;
        TextView specialTitle, specialSubtitle;
        ImageView specialIcon;

        AlbumViewHolder(@NonNull View itemView) {
            super(itemView);
            albumItem = itemView.findViewById(R.id.albumItem);
            albumImage = itemView.findViewById(R.id.albumImage);
            albumName = itemView.findViewById(R.id.albumName);
            itemCount = itemView.findViewById(R.id.itemCount);

            specialItem = itemView.findViewById(R.id.specialItem);
            specialIcon = itemView.findViewById(R.id.specialIcon);
            specialTitle = itemView.findViewById(R.id.specialTitle);
            specialSubtitle = itemView.findViewById(R.id.specialSubtitle);
        }
    }

    public void updateSections(List<Album> specialAlbums,
                               List<Album> deviceFolders,
                               List<Album> userAlbums) {
        items.clear();
        if (specialAlbums != null && !specialAlbums.isEmpty()) {
            for (Album album : specialAlbums) {
                items.add(LibraryItem.special(album));
            }
        }
        if (deviceFolders != null && !deviceFolders.isEmpty()) {
            items.add(LibraryItem.header("Device Folders"));
            for (Album album : deviceFolders) {
                items.add(LibraryItem.folder(album));
            }
        }
        items.add(LibraryItem.header("Your Albums"));
        if (userAlbums != null && !userAlbums.isEmpty()) {
            for (Album album : userAlbums) {
                items.add(LibraryItem.userAlbum(album));
            }
        }
        items.add(LibraryItem.createAlbum());
        notifyDataSetChanged();
    }

    public void updateFolders(List<Album> deviceFolders) {
        items.clear();
        if (deviceFolders != null) {
            for (Album album : deviceFolders) {
                items.add(LibraryItem.folder(album));
            }
        }
        notifyDataSetChanged();
    }

    public void updateUserAlbums(List<Album> userAlbums) {
        items.clear();
        if (userAlbums != null) {
            for (Album album : userAlbums) {
                items.add(LibraryItem.userAlbum(album));
            }
        }
        items.add(LibraryItem.createAlbum());
        notifyDataSetChanged();
    }

    public void updatePlaces(List<Album> places) {
        items.clear();
        if (places != null) {
            for (Album album : places) {
                items.add(LibraryItem.place(album));
            }
        }
        notifyDataSetChanged();
    }
}
