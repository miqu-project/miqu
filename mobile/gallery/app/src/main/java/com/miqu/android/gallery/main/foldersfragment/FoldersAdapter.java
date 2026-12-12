package com.miqu.android.gallery.main.foldersfragment;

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

import com.miqu.android.gallery.galleryview.GalleryActivity;
import com.miqu.android.gallery.R;

import com.miqu.android.gallery.vault.VaultSetupActivity;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.List;
import java.util.concurrent.Executor;

public class FoldersAdapter extends RecyclerView.Adapter<FoldersAdapter.ViewHolder> {
    private static final String PREFS_NAME = "vault_prefs";
    private static final String KEY_USE_SYSTEM_AUTH = "use_system_biometric_authentication";
    private static final String KEY_VAULT_PIN = "vault_pin";
    private static final String KEY_PIN_SETUP = "pin_setup";
    private final List<Album> albums;
    private final Context context;

    public FoldersAdapter(Context context, List<Album> albums) {
        this.context = context;
        this.albums = albums;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_album, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Album album = albums.get(position);


        if (album.isSpecial) {
          holder.specialItem.setVisibility(View.VISIBLE);
          holder.albumItem.setVisibility(View.GONE);
          holder.specialTitle.setText(album.name);

          //we can custom give subtitle and icon
            switch (album.id) {
                case "videos":
                    holder.specialIcon.setImageResource(R.drawable.ic_video);
                    holder.specialSubtitle.setText("All video files");
                    break;

                case "all":
                    holder.specialIcon.setImageResource(R.drawable.ic_gallery);
                    holder.specialSubtitle.setText("All media files");
                    break;

                case "images":
                    holder.specialIcon.setImageResource(R.drawable.ic_photo);
                    holder.specialSubtitle.setText("All image files");
                    break;

                case "trash":
                    holder.specialIcon.setImageResource(R.drawable.ic_delete);
                    holder.specialSubtitle.setText("Recently deleted");
                    break;
                case "restored":
                    holder.specialIcon.setImageResource(R.drawable.ic_restore);
                    holder.specialSubtitle.setText("Recently restored");
                    break;
                case "favorites":
                    holder.specialIcon.setImageResource(R.drawable.ic_favorite);
                    holder.specialSubtitle.setText("Starred items");
                    break;
                case "vault":
                    holder.specialIcon.setImageResource(R.drawable.ic_image_broken);
                    holder.specialSubtitle.setText("Hidden files");
                    break;

                default:
                    holder.specialIcon.setImageResource(R.drawable.ic_folder);
                    holder.specialSubtitle.setText("Media folder");
                    break;
            }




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





        holder.itemView.setOnClickListener(v -> {

            if("vault".equals(album.id)){
                handleVaultEntry();
            } else {
                openGallery(album.name,album.id);
            }





        });
    }

    private void handleVaultEntry() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        boolean useSystemAuth = prefs.getBoolean(KEY_USE_SYSTEM_AUTH, false);
        boolean pinSetup = prefs.getBoolean(KEY_PIN_SETUP, false);

        // CASE 1: biometric enabled
        if (useSystemAuth) {
            showBiometricPrompt();
            return;
        }

        // CASE 2: PIN exists
        if (pinSetup) {
            showPinPrompt();
            return;
        }

        // CASE 3: nothing configured
        launchVaultSetup();
    }
    private void launchVaultSetup() {

        Intent intent = new Intent(context, VaultSetupActivity.class);
        context.startActivity(intent);
    }
    private void showBiometricPrompt() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean pinSetup = prefs.getBoolean(KEY_PIN_SETUP, false);

        Executor executor = ContextCompat.getMainExecutor(context);

        BiometricPrompt biometricPrompt =
                new BiometricPrompt((FragmentActivity) context, executor,
                        new BiometricPrompt.AuthenticationCallback() {

                            @Override
                            public void onAuthenticationSucceeded(
                                    @NonNull BiometricPrompt.AuthenticationResult result) {

                                openVaultNow();
                            }

                            @Override
                            public void onAuthenticationError(
                                    int errorCode,
                                    @NonNull CharSequence errString) {

                                if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON && pinSetup) {
                                    showPinPrompt();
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

    private void showPinPrompt() {

        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean pinSetup = prefs.getBoolean(KEY_PIN_SETUP, false);
        String savedPin = prefs.getString(KEY_VAULT_PIN, null);
        if (!pinSetup || savedPin == null || savedPin.isEmpty()) {
            launchVaultSetup();
            return;
        }

        BottomSheetDialog dialog = new BottomSheetDialog(context);

        View view = LayoutInflater.from(context)
                .inflate(R.layout.dialog_vault_pin, null);

        dialog.setContentView(view);

        EditText pinInput = view.findViewById(R.id.pin_input);
        pinInput.requestFocus();
        View unlockBtn = view.findViewById(R.id.btn_unlock);
        View forgotBtn = view.findViewById(R.id.btn_forgot);

        unlockBtn.setOnClickListener(v -> {

            String enteredPin = pinInput.getText().toString();

            if (savedPin.equals(enteredPin)) {
                dialog.dismiss();
                openVaultNow();
            } else {
                pinInput.setError("Incorrect PIN");
            }

        });


        forgotBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                context.startActivity(new Intent(context,VaultSetupActivity.class));
                dialog.dismiss();

            }
        });

        dialog.show();
    }

    private void openGallery(String name, String id) {
        Intent intent = new Intent(context, GalleryActivity.class);
        intent.putExtra("album_id", id);
        intent.putExtra("album_name", name);
        context.startActivity(intent);
    }
    private void openVaultNow() {
        Intent intent = new Intent(context, GalleryActivity.class);
        intent.putExtra("album_id", "vault");
        intent.putExtra("album_name", "Vault");
        context.startActivity(intent);
    }



    @Override
    public int getItemCount() {
        return albums.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        ImageView albumImage;
        TextView albumName;
        TextView itemCount;
        LinearLayout albumItem,specialItem;
        TextView specialTitle,specialSubtitle;
        ImageView specialIcon;




        public ViewHolder(@NonNull View itemView) {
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

    public void updateAlbums(List<Album> newAlbums) {
        albums.clear();
        albums.addAll(newAlbums);
        notifyDataSetChanged();
    }
}