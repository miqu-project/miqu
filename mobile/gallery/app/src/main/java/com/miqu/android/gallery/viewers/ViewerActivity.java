package com.miqu.android.gallery.viewers;

import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.transition.ChangeBounds;
import android.transition.ChangeClipBounds;
import android.transition.ChangeImageTransform;
import android.transition.ChangeTransform;
import android.transition.TransitionSet;
import android.transition.TransitionValues;
import android.util.Log;
import android.util.Pair;
import android.util.TypedValue;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.app.ActivityOptionsCompat;
import androidx.core.app.SharedElementCallback;
import androidx.core.content.FileProvider;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.widget.ViewPager2;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.db.UserAlbumsDatabase;
import com.miqu.android.gallery.main.library.UserAlbumDialogs;
import com.miqu.android.gallery.db.FavoritesDatabase;
import com.miqu.android.gallery.editors.image.EditImageActivity;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.medialoader.MediaLoader;
import com.miqu.android.gallery.utils.ImageSetAs;
import com.miqu.android.gallery.utils.MediaConfirmDialogs;
import com.miqu.android.gallery.utils.MediaPrintUtils;
import com.miqu.android.gallery.utils.MediaShareUtils;
import com.miqu.android.gallery.utils.MediaTransferManager;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.miqu.android.gallery.utils.SlideshowManager;
import com.miqu.android.gallery.utils.ViewerDateUtils;
import com.miqu.android.gallery.vault.VaultDatabase;
import com.miqu.android.gallery.vault.VaultItem;
import com.miqu.android.gallery.vault.VaultManager;
import com.miqu.android.gallery.utils.WallpaperIntentResolver;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textview.MaterialTextView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ViewerActivity extends AppCompatActivity implements ViewerInteractionListener {

    private ViewPager2 viewPager;
    private View appBar;
    private View bottomBar;
    private LinearLayout trashOptions;
    private MaterialTextView trashExpiry;
    private MaterialToolbar toolbar;

    private final ArrayList<GalleryMediaItem> mediaList = new ArrayList<>();
    private MediaPagerAdapter pagerAdapter;
    private ExecutorService executorService;
    private WindowInsetsControllerCompat insetsController;
    private final String TAG = "ViewerActivity";
    private boolean isFullscreen = false;
    private String albumId;

    private ActivityResultLauncher<IntentSenderRequest> trashLauncher;
    private ActivityResultLauncher<IntentSenderRequest> favoriteLauncher;
    private ActivityResultLauncher<IntentSenderRequest> writePermissionLauncher;
    private ActivityResultLauncher<IntentSenderRequest> deleteLauncher;
    private enum PendingAction { NONE, TRASH, PERMANENT_DELETE }
    private PendingAction pendingAction = PendingAction.NONE;
    private Uri pendingLegacyUri = null;
    private String pendingLegacyDisplayName = null;
    private VaultItem pendingVaultItem = null;
    private long pendingRestoreMediaId = -1L;
    private boolean isMovingToVault = false;
    private int returnPosition;
    private WeakReference<View> sharedViewRef;
    private View main;
    private SlideshowManager slideshowManager;

    private boolean currentItemIsFavorite = false;
    private boolean isRestoringFromVault = false;

    private Uri getUriForSkeleton(GalleryMediaItem item) {
        return item.getUri();
    }

    private Uri getShareableUri(GalleryMediaItem item) {
        Uri uri = getUriForSkeleton(item);
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
            try {
                return FileProvider.getUriForFile(
                        this,
                        getPackageName() + ".fileprovider",
                        new java.io.File(uri.getPath())
                );
            } catch (Exception e) {
                Log.w(TAG, "FileProvider failed for " + uri, e);
            }
        }
        return uri;
    }

    private String getDisplayNameJIT(Uri uri) {
        String name = "media_" + System.currentTimeMillis();
        try (Cursor c = getContentResolver().query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String fetched = c.getString(0);
                if (fetched != null) name = fetched;
            }
        } catch (Exception ignored) {}
        return name;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        albumId = intent.getStringExtra("album_id");
        long clickedId = intent.getLongExtra("clicked_id", -1);
        Log.d(TAG, "onNewIntent: albumId=" + albumId + ", clickedId=" + clickedId);
        if (clickedId != -1) {
            loadAlbumMedia();
            updateUiForPage(viewPager.getCurrentItem());
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setupSharedElementTransitions();
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_viewer);
        Log.d(TAG, "onCreate: Postponing Transition");

        supportPostponeEnterTransition();
        executorService = Executors.newSingleThreadExecutor();

        main = findViewById(R.id.main);
        albumId = getIntent().getStringExtra("album_id");
        Log.d(TAG, "onCreate: Album Id: " + albumId);
        viewPager = findViewById(R.id.view_pager);
        pagerAdapter = new MediaPagerAdapter(this, mediaList, albumId);
        viewPager.setAdapter(pagerAdapter);
        Log.d(TAG, "onCreate: ViewPager Adapter set");
        loadAlbumMedia();

        slideshowManager = new SlideshowManager(viewPager, isPlaying -> {
            if (isPlaying) {
                setFullscreen(true,true);
                setDarkMode(true);
                Toast.makeText(this, "Slideshow started. Tap to stop.", Toast.LENGTH_SHORT).show();
            } else {
                setFullscreen(false,true);
                setDarkMode(false);
            }
        });

        writePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && pendingLegacyUri != null) {
                        if (pendingAction == PendingAction.PERMANENT_DELETE) {
                            permanentlyDeleteOriginal(pendingLegacyUri);
                        } else if (pendingAction == PendingAction.TRASH) {
                            moveToCustomTrash(pendingLegacyUri, pendingLegacyDisplayName);
                        }
                    } else if (pendingVaultItem != null) {
                        rollbackPendingVaultMove();
                    }
                    pendingAction = PendingAction.NONE;
                    pendingLegacyUri = null;
                    pendingLegacyDisplayName = null;
                }
        );

        trashLauncher = registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK) {
                        if (pendingRestoreMediaId != -1L) {
                            long restoredId = pendingRestoreMediaId;
                            if (executorService != null) {
                                executorService.execute(() ->
                                        com.miqu.android.gallery.db.RestoredDatabase.getInstance(ViewerActivity.this).recordRestored(restoredId));
                            }
                            Toast.makeText(this, "Restored • View in Restored album", Toast.LENGTH_SHORT).show();
                        }
                        removeCurrentItemFromViewer();
                    }
                    pendingRestoreMediaId = -1L;
                }
        );

        deleteLauncher = registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK) {
                        if (pendingVaultItem != null) {
                            finalizePendingVaultMove();
                        } else {
                            removeCurrentItemFromViewer();
                        }
                    } else if (pendingVaultItem != null) {
                        rollbackPendingVaultMove();
                    }
                }
        );

        favoriteLauncher = registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK) {
                        currentItemIsFavorite = !currentItemIsFavorite;
                        invalidateOptionsMenu();
                    }
                }
        );

        toolbar = findViewById(R.id.toolbar);
        toolbar.setOverflowIcon(AppCompatResources.getDrawable(this,R.drawable.ic_three_dot_menu));
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        appBar = findViewById(R.id.app_bar);
        bottomBar = findViewById(R.id.bottom_bar);
        trashOptions = findViewById(R.id.trash_options);
        trashExpiry = findViewById(R.id.trash_expiry_tv);

        int scrimFadePx = (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 14, getResources().getDisplayMetrics());

        ViewCompat.setOnApplyWindowInsetsListener(appBar, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(0, systemBars.top, 0, scrimFadePx);
            return insets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(bottomBar, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(0, scrimFadePx, 0, systemBars.bottom);
            return insets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(trashOptions, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(0, scrimFadePx, 0, systemBars.bottom);
            return insets;
        });

        applyViewerBarScrims(appBar, bottomBar, trashOptions);

        insetsController = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        insetsController.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);

        viewPager.setOffscreenPageLimit(1);
        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageScrollStateChanged(int state) {
                super.onPageScrollStateChanged(state);
                if (state == ViewPager2.SCROLL_STATE_DRAGGING && slideshowManager != null && slideshowManager.isPlaying()) {
                    Log.d(TAG, "onPageScrollStateChanged: User dragged while slideshow active. Stopping slideshow.");
                    slideshowManager.stop();
                }
            }

            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);
                Log.d(TAG, "onPageSelected: Position selected -> " + position);
                updateUiForPage(position);
            }
        });

        setupBottomBar();
        updateUiForPage(viewPager.getCurrentItem());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                Log.d(TAG, "handleOnBackPressed: Triggered");
                if (slideshowManager != null && slideshowManager.isPlaying()) {
                    slideshowManager.stop();
                    return;
                }

                exitFullScreen(true);
                if (viewPager.getScrollState() == ViewPager2.SCROLL_STATE_IDLE) {
                    performTransitionExit();
                } else {
                    Log.d(TAG, "handleOnBackPressed: ViewPager is scrolling. Waiting for idle state to exit.");
                    viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
                        @Override
                        public void onPageScrollStateChanged(int state) {
                            if (state == ViewPager2.SCROLL_STATE_IDLE) {
                                viewPager.unregisterOnPageChangeCallback(this);
                                returnPosition = viewPager.getCurrentItem();
                                performTransitionExit();
                            }
                        }
                    });
                }
            }
        });

        setEnterSharedElementCallback(new SharedElementCallback() {
            @Override
            public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
                Log.d(TAG, "onMapSharedElements: Mapping shared elements for returnPosition " + returnPosition);
                View sharedView = null;
                if (pagerAdapter != null && returnPosition >= 0 && returnPosition < mediaList.size()) {
                    long itemId = pagerAdapter.getItemId(returnPosition);
                    androidx.fragment.app.Fragment f = getSupportFragmentManager().findFragmentByTag("f" + itemId);
                    if (f instanceof PhotoViewerFragment) {
                        sharedView = ((PhotoViewerFragment) f).getSharedElementView();
                    } else if (f instanceof VideoViewerFragment) {
                        sharedView = ((VideoViewerFragment) f).getSharedElementView();
                    }
                }
                if (sharedView == null && sharedViewRef != null) {
                    sharedView = sharedViewRef.get();
                }

                if (sharedView == null) {
                    Log.d(TAG, "onMapSharedElements: Shared view is null! Fragment view might not be ready or reference cleared.");
                    return;
                }
                names.clear();
                sharedElements.clear();
                names.add("media_" + returnPosition);
                sharedElements.put("media_" + returnPosition, sharedView);
                Log.d(TAG, "onMapSharedElements: Successfully mapped shared element for media_" + returnPosition);

                if (sharedViewRef != null) {
                    sharedViewRef.clear();
                    sharedViewRef = null;
                }
            }
        });
    }

    private void updateUiForPage(int position) {
        if (position < 0 || position >= mediaList.size()) return;

        returnPosition = position;
        GalleryMediaItem item = mediaList.get(position);

        Pair<String, String> dateInfo = ViewerDateUtils.getTitleAndSubtitle(item.getBestDateMillis() / 1000L);
        toolbar.post(() -> {
            if (getSupportActionBar() != null) {
                getSupportActionBar().setTitle(dateInfo.first);
                getSupportActionBar().setSubtitle(dateInfo.second);
            }
        });

        if ("trash".equals(albumId)) {
            bottomBar.setVisibility(View.GONE);
            trashOptions.setVisibility(View.VISIBLE);
            trashExpiry.setVisibility(View.VISIBLE);
            fetchAndDisplayTrashExpiryJIT(item);
        } else {
            bottomBar.setVisibility(View.VISIBLE);
            trashOptions.setVisibility(View.GONE);
            trashExpiry.setVisibility(View.GONE);
        }

        checkFavoriteStatusJIT(item);
        setFullscreen(isFullscreen, true);
    }

    private void performTransitionExit() {
        Log.d(TAG, "performTransitionExit: Exiting back to grid with RETURN_POSITION=" + returnPosition);
        Intent data = new Intent();
        data.putExtra("RETURN_POSITION", returnPosition);
        setResult(RESULT_OK, data);
        supportFinishAfterTransition();
    }

    private void checkFavoriteStatusJIT(GalleryMediaItem item) {
        executorService.execute(() -> {
            boolean isFav = false;
            Uri uri = getUriForSkeleton(item);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try (Cursor c = getContentResolver().query(uri, new String[]{MediaStore.MediaColumns.IS_FAVORITE}, null, null, null)) {
                    if (c != null && c.moveToFirst()) isFav = c.getInt(0) == 1;
                } catch (Exception ignored) {}
            } else {
                isFav = FavoritesDatabase.getInstance(getApplicationContext()).isFavorite(item.id);
            }

            final boolean finalFav = isFav;
            runOnUiThread(() -> {
                currentItemIsFavorite = finalFav;
                invalidateOptionsMenu();
            });
        });
    }

    private void fetchAndDisplayTrashExpiryJIT(GalleryMediaItem item) {
        final long targetId = item.id;
        executorService.execute(() -> {
            long expiryTime = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Uri uri = MediaStore.Files.getContentUri("external");
                android.os.Bundle args = new android.os.Bundle();
                args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
                args.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                        MediaStore.Files.FileColumns._ID + "=?");
                args.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                        new String[]{String.valueOf(targetId)});
                try (Cursor c = getContentResolver().query(
                        uri,
                        new String[]{MediaStore.MediaColumns.DATE_EXPIRES},
                        args,
                        null)) {
                    if (c != null && c.moveToFirst() && !c.isNull(0)) {
                        expiryTime = c.getLong(0);
                    }
                } catch (Exception ignored) {}
            } else {
                expiryTime = (item.dateMillis / 1000L) + (30L * 24 * 60 * 60);
            }

            final long finalExpiry = expiryTime;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || mediaList.isEmpty()) return;
                int currentPos = viewPager.getCurrentItem();
                if (currentPos < 0 || currentPos >= mediaList.size() || mediaList.get(currentPos).id != targetId) {
                    return;
                }
                if (finalExpiry > 0) {
                    String text = ViewerDateUtils.expiryText(finalExpiry);
                    trashExpiry.setText(text.isEmpty() ? "In Trash" : text);
                } else {
                    trashExpiry.setText("In Trash");
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        Log.d(TAG, "onDestroy: Cleaning up ViewerActivity");
        super.onDestroy();
        if (slideshowManager != null) slideshowManager.stop();
        if (executorService != null) {
            executorService.shutdownNow();
            executorService = null;
        }
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        if (mediaList.isEmpty()) return super.onPrepareOptionsMenu(menu);

        boolean isTrashed = "trash".equals(albumId);
        boolean isVault = "vault".equals(albumId);
        boolean isUserAlbum = UserAlbumsDatabase.isUserAlbumId(albumId);
        MenuItem favoriteItem = menu.findItem(R.id.action_favourite);

        if (favoriteItem != null) {
            if (currentItemIsFavorite) {
                favoriteItem.setIcon(R.drawable.ic_favorite_fill);
                favoriteItem.setTitle("Remove from favorites");
            } else {
                favoriteItem.setIcon(R.drawable.ic_favorite_outline);
                favoriteItem.setTitle("Add to favorites");
            }
        }

        for (int i = 0; i < menu.size(); i++) {
            MenuItem mi = menu.getItem(i);
            int itemId = mi.getItemId();
            if (isTrashed) {
                mi.setVisible(false);
            } else if (isVault) {
                boolean hideInVault = itemId == R.id.action_favourite
                        || itemId == R.id.add_to_album
                        || itemId == R.id.remove_from_album
                        || itemId == R.id.move_to_folder
                        || itemId == R.id.copy_to_folder;
                mi.setVisible(!hideInVault);
            } else if (itemId == R.id.remove_from_album) {
                mi.setVisible(isUserAlbum);
            } else {
                mi.setVisible(true);
            }
        }

        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_viewer_activity, menu);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            menu.setGroupDividerEnabled(true);
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        if (mediaList.isEmpty()) return true;
        GalleryMediaItem current = mediaList.get(viewPager.getCurrentItem());
        Uri currentUri = getUriForSkeleton(current);

        int id = item.getItemId();
        if (id == R.id.action_favourite) {
            addOrRemoveFromFavorite();
        } else if (id == R.id.action_delete_from_device) {
            if ("vault".equals(albumId)) {
                confirmDeleteVaultItem(current);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                MediaConfirmDialogs.confirmPermanentDelete(this, 1, () -> {
                    PendingIntent req = MediaStore.createDeleteRequest(getContentResolver(), List.of(currentUri));
                    deleteLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
                });
            } else {
                permanentlyDeleteOriginal(currentUri);
            }
        } else if (id == R.id.print) {
            if (current.isVideo) {
                Toast.makeText(this, "Cannot print a video", Toast.LENGTH_SHORT).show();
            } else {
                Uri shareableUri = getShareableUri(current);
                executorService.execute(() -> {
                    String displayName = getDisplayNameJIT(shareableUri);
                    runOnUiThread(() -> MediaPrintUtils.printImage(this, shareableUri, displayName));
                });
            }
        } else if (id == R.id.add_to_album) {
            UserAlbumDialogs.showPickAlbumDialog(this, executorService, (targetAlbumId, targetName) ->
                    executorService.execute(() -> {
                        UserAlbumsDatabase.getInstance(this).addMedia(targetAlbumId, List.of(current.id));
                        SharedMediaPool.notifyMediaChanged();
                        runOnUiThread(() ->
                                Toast.makeText(this, "Added to " + targetName, Toast.LENGTH_SHORT).show());
                    }));
        } else if (id == R.id.remove_from_album) {
            removeCurrentItemFromUserAlbum(current);
        } else if (id == R.id.move_to_folder) {
            startMediaTransfer(current, true);
        } else if (id == R.id.copy_to_folder) {
            startMediaTransfer(current, false);
        } else if (id == R.id.slide_show) {
            if (slideshowManager != null) slideshowManager.start();
        } else if (id == R.id.set_wallpaper) {
            if (current.isVideo) Toast.makeText(this, "Cannot set wallpaper a video", Toast.LENGTH_SHORT).show();
            else WallpaperIntentResolver.resolve(ViewerActivity.this, getShareableUri(current));
        } else if (id == R.id.set_avatar) {
            if (current.isVideo) Toast.makeText(this, "Cannot set avatar a video", Toast.LENGTH_SHORT).show();
            else ImageSetAs.setAs(ViewerActivity.this, getShareableUri(current));
        } else {
            return super.onOptionsItemSelected(item);
        }
        return true;
    }

    private void startMediaTransfer(GalleryMediaItem item, boolean isMove) {
        MediaTransferManager transferManager = new MediaTransferManager(this, executorService);
        List<GalleryMediaItem> itemsToTransfer = new ArrayList<>();
        itemsToTransfer.add(item);
        transferManager.startTransfer(itemsToTransfer, isMove, new MediaTransferManager.TransferCallback() {
            @Override
            public void onTransferComplete() {}

            @Override
            public void onTransferFailed(String error) {
                if (isFinishing() || isDestroyed()) return;
                String msg = (error != null && !error.trim().isEmpty()) ? error : "Transfer failed.";
                if (msg.startsWith("Cancelled")) {
                    Toast.makeText(ViewerActivity.this, msg, Toast.LENGTH_SHORT).show();
                } else {
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(ViewerActivity.this)
                            .setTitle("Transfer Failed")
                            .setMessage(msg)
                            .setPositiveButton("OK", null)
                            .show();
                }
            }

            @Override
            public void onRequiresDeletion(List<Uri> urisToDelete) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    MediaConfirmDialogs.confirmDeleteAfterMove(ViewerActivity.this, urisToDelete.size(), () -> {
                        PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), urisToDelete);
                        deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                    });
                } else {
                    for (Uri uri : urisToDelete) permanentlyDeleteOriginal(uri);
                }
            }
        });
    }

    private void setupBottomBar() {
        MaterialButton shareBtn = findViewById(R.id.share_button);
        MaterialButton editBtn = findViewById(R.id.edit_button);
        MaterialButton addToVaultBtn = findViewById(R.id.add_to_vault);
        MaterialButton trashBtn = findViewById(R.id.trash_button);

        shareBtn.setOnClickListener(v -> {
            if (mediaList.isEmpty()) return;
            GalleryMediaItem item = mediaList.get(viewPager.getCurrentItem());
            List<Uri> uris = new ArrayList<>();
            uris.add(getShareableUri(item));
            MediaShareUtils.shareMedia(ViewerActivity.this, uris);
        });

        editBtn.setOnClickListener(v -> onEditClicked());

        if ("vault".equals(albumId)) {
            addToVaultBtn.setText("Restore");
            addToVaultBtn.setIconResource(R.drawable.ic_unvault);
            addToVaultBtn.setOnClickListener(v -> restoreCurrentVaultItem());

            trashBtn.setText("Delete");
            trashBtn.setOnClickListener(v -> {
                if (mediaList.isEmpty()) return;
                confirmDeleteVaultItem(mediaList.get(viewPager.getCurrentItem()));
            });
        } else {
            addToVaultBtn.setOnClickListener(v -> {
                if (mediaList.isEmpty()) return;
                GalleryMediaItem item = mediaList.get(viewPager.getCurrentItem());
                if (UserAlbumsDatabase.isUserAlbumId(albumId)) {
                    UserAlbumDialogs.showVaultFromAlbumDialog(
                            this,
                            1,
                            () -> removeCurrentItemFromUserAlbum(item),
                            () -> addCurrentItemToVault(true)
                    );
                } else {
                    addCurrentItemToVault(false);
                }
            });

            trashBtn.setOnClickListener(v -> {
                if (mediaList.isEmpty()) return;
                GalleryMediaItem item = mediaList.get(viewPager.getCurrentItem());
                Runnable trashAction = () -> trashCurrentItem(item);
                if (UserAlbumsDatabase.isUserAlbumId(albumId)) {
                    UserAlbumDialogs.showTrashFromAlbumDialog(
                            this,
                            1,
                            () -> removeCurrentItemFromUserAlbum(item),
                            trashAction
                    );
                } else {
                    MediaConfirmDialogs.confirmTrash(this, 1, trashAction);
                }
            });
        }
        View restoreBtn = findViewById(R.id.restore_trash_btn);
        View vaultTrashBtn = findViewById(R.id.vault_trash_btn);
        View deletePermBtn = findViewById(R.id.delete_forever_btn);

        if (vaultTrashBtn != null) {
            vaultTrashBtn.setOnClickListener(v -> addCurrentItemToVault(false));
        }

        if (restoreBtn != null) {
            restoreBtn.setOnClickListener(v -> {
                if (mediaList.isEmpty()) return;
                GalleryMediaItem item = mediaList.get(viewPager.getCurrentItem());
                Uri itemUri = getUriForSkeleton(item);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pendingRestoreMediaId = item.id;
                    List<Uri> uris = new ArrayList<>();
                    uris.add(itemUri);
                    PendingIntent untrashRequest = MediaStore.createTrashRequest(getContentResolver(), uris, false);
                    trashLauncher.launch(new IntentSenderRequest.Builder(untrashRequest.getIntentSender()).build());
                } else {
                    // Trigger legacy restore if you have it
                }
            });
        }

        if (deletePermBtn != null) {
            deletePermBtn.setOnClickListener(v -> {
                if (mediaList.isEmpty()) return;
                GalleryMediaItem item = mediaList.get(viewPager.getCurrentItem());
                Uri itemUri = getUriForSkeleton(item);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    MediaConfirmDialogs.confirmPermanentDelete(this, 1, () -> {
                        List<Uri> uris = new ArrayList<>();
                        uris.add(itemUri);
                        PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), uris);
                        deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                    });
                } else {
                    permanentlyDeleteOriginal(itemUri);
                }
            });
        }
    }

    private androidx.appcompat.app.AlertDialog showVaultProgressDialog(String title, String message) {
        android.widget.LinearLayout layout = new android.widget.LinearLayout(this);
        layout.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        layout.setGravity(android.view.Gravity.CENTER_VERTICAL);

        com.google.android.material.progressindicator.CircularProgressIndicator spinner =
                new com.google.android.material.progressindicator.CircularProgressIndicator(this);
        spinner.setIndeterminate(true);

        android.widget.TextView tv = new android.widget.TextView(this);
        tv.setText(message);
        tv.setPadding((int) (16 * getResources().getDisplayMetrics().density), 0, 0, 0);

        layout.addView(spinner);
        layout.addView(tv);

        return new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setView(layout)
                .setCancelable(false)
                .show();
    }

    private void restoreCurrentVaultItem() {
        if (mediaList.isEmpty() || isRestoringFromVault) return;
        int position = viewPager.getCurrentItem();
        if (position < 0 || position >= mediaList.size()) return;
        isRestoringFromVault = true;

        final androidx.appcompat.app.AlertDialog progressDialog =
                showVaultProgressDialog("Restoring from Vault", "Decrypting item...");

        GalleryMediaItem item = mediaList.get(position);
        executorService.execute(() -> {
            try {
                VaultDatabase db = VaultDatabase.getInstance(ViewerActivity.this);
                VaultItem vItem = db.getById(item.id);
                if (vItem == null) {
                    runOnUiThread(() -> {
                        if (progressDialog.isShowing()) progressDialog.dismiss();
                        isRestoringFromVault = false;
                        Toast.makeText(this, "Vault item not found", Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
                VaultManager.restoreToMediaStore(ViewerActivity.this, vItem);
                VaultManager.deleteVaultFile(vItem.vaultPath);
                db.delete(vItem.id);
                runOnUiThread(() -> {
                    if (progressDialog.isShowing()) progressDialog.dismiss();
                    isRestoringFromVault = false;
                    Toast.makeText(this, "Restored from Vault", Toast.LENGTH_SHORT).show();
                    removeCurrentItemFromViewer();
                });
            } catch (Exception e) {
                Log.e(TAG, "Failed to restore from Vault", e);
                runOnUiThread(() -> {
                    if (progressDialog.isShowing()) progressDialog.dismiss();
                    isRestoringFromVault = false;
                    Toast.makeText(this, "Restore failed", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void confirmDeleteVaultItem(GalleryMediaItem item) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Delete from Vault")
                .setMessage("This item will be permanently deleted and cannot be recovered.")
                .setPositiveButton("Delete", (dialog, which) -> deleteVaultItem(item))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void deleteVaultItem(GalleryMediaItem item) {
        executorService.execute(() -> {
            VaultDatabase db = VaultDatabase.getInstance(ViewerActivity.this);
            VaultItem vItem = db.getById(item.id);
            if (vItem != null) {
                VaultManager.deleteVaultFile(vItem.vaultPath);
                db.delete(vItem.id);
            }
            runOnUiThread(() -> {
                Toast.makeText(this, "Deleted from Vault", Toast.LENGTH_SHORT).show();
                removeCurrentItemFromViewer();
            });
        });
    }

    private void onEditClicked() {
        if (mediaList.isEmpty()) return;
        GalleryMediaItem currentItem = mediaList.get(viewPager.getCurrentItem());
        if (currentItem.isVideo) {
            Toast.makeText(this, "Video editing is not supported yet.", Toast.LENGTH_SHORT).show();
            return;
        }

        Uri imageUri = getUriForSkeleton(currentItem);
        Intent editIntent = new Intent(this, EditImageActivity.class);
        editIntent.setData(imageUri);
        editIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        View sharedView = sharedViewRef != null ? sharedViewRef.get() : null;
        if (sharedView == null) {
            int position = viewPager.getCurrentItem();
            String fragmentTag = "f" + pagerAdapter.getItemId(position);
            Log.d(TAG, "onEditClicked: Attempting to find Fragment with tag: " + fragmentTag);
            Fragment fragment = getSupportFragmentManager().findFragmentByTag(fragmentTag);

            if (fragment instanceof PhotoViewerFragment) {
                Log.d(TAG, "onEditClicked: Fragment found, retrieving shared view.");
                sharedView = ((PhotoViewerFragment) fragment).getSharedView();
            } else {
                Log.e(TAG, "onEditClicked: Fragment NOT found or is not PhotoViewerFragment.");
            }
        } else {
            Log.d(TAG, "onEditClicked: using cached sharedViewRef.");
        }

        if (sharedView != null) {
            ActivityOptionsCompat options = ActivityOptionsCompat.makeSceneTransitionAnimation(this, sharedView, "viewer_edit_transition");
            startActivity(editIntent, options.toBundle());
        } else {
            Log.d(TAG, "onEditClicked: Shared view is null, starting activity without scene transition.");
            startActivity(editIntent);
        }
    }

    private void addCurrentItemToVault(boolean alreadyConfirmed) {
        if (mediaList.isEmpty() || isMovingToVault) return;
        int position = viewPager.getCurrentItem();
        if (position < 0 || position >= mediaList.size()) return;
        isMovingToVault = true;

        final androidx.appcompat.app.AlertDialog progressDialog =
                showVaultProgressDialog("Moving to Vault", "Encrypting item...");

        final GalleryMediaItem item = mediaList.get(position);
        final Uri itemUri = getUriForSkeleton(item);

        executorService.execute(() -> {
            try {
                String displayName = getDisplayNameJIT(itemUri);
                File file = VaultManager.copyToVault(getApplicationContext(), itemUri, displayName);

                VaultItem vaultItem = new VaultItem(
                        0,
                        itemUri.toString(),
                        file.getAbsolutePath(),
                        displayName,
                        System.currentTimeMillis(),
                        item.isVideo,
                        item.duration,
                        item.width,
                        item.height
                );

                runOnUiThread(() -> {
                    if (progressDialog.isShowing()) progressDialog.dismiss();
                    pendingVaultItem = vaultItem;
                    deleteOriginalAfterVault(itemUri, alreadyConfirmed);
                });
            } catch (Exception e) {
                Log.e(TAG, "Vault error", e);
                runOnUiThread(() -> {
                    if (progressDialog.isShowing()) progressDialog.dismiss();
                    isMovingToVault = false;
                    Toast.makeText(this, "Vault operation failed", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void finalizePendingVaultMove() {
        final VaultItem itemToInsert = pendingVaultItem;
        pendingVaultItem = null;
        if (itemToInsert == null) {
            isMovingToVault = false;
            return;
        }
        executorService.execute(() -> {
            VaultDatabase.getInstance(this).insert(itemToInsert);
            runOnUiThread(() -> {
                isMovingToVault = false;
                Toast.makeText(this, "Moved to Vault", Toast.LENGTH_SHORT).show();
                removeCurrentItemFromViewer();
            });
        });
    }

    private void rollbackPendingVaultMove() {
        final VaultItem itemToRollback = pendingVaultItem;
        pendingVaultItem = null;
        isMovingToVault = false;
        if (itemToRollback == null) return;
        executorService.execute(() -> VaultManager.deleteVaultFile(itemToRollback.vaultPath));
    }

    private void deleteOriginalAfterVault(Uri uri, boolean alreadyConfirmed) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Runnable launchDeleteRequest = () -> {
                List<Uri> uris = new ArrayList<>();
                uris.add(uri);
                PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), uris);
                deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
            };
            if (alreadyConfirmed) {
                launchDeleteRequest.run();
            } else {
                MediaConfirmDialogs.confirmDeleteAfterVault(
                        this,
                        1,
                        launchDeleteRequest,
                        this::rollbackPendingVaultMove
                );
            }
        } else {
            permanentlyDeleteOriginal(uri);
        }
    }

    private void permanentlyDeleteOriginal(Uri uri) {
        executorService.execute(() -> {
            try {
                int deleted = getContentResolver().delete(uri, null, null);
                if (deleted > 0) {
                    runOnUiThread(() -> {
                        if (pendingVaultItem != null) {
                            finalizePendingVaultMove();
                        } else {
                            removeCurrentItemFromViewer();
                        }
                    });
                } else if (pendingVaultItem != null) {
                    runOnUiThread(this::rollbackPendingVaultMove);
                }
            } catch (SecurityException e) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e instanceof android.app.RecoverableSecurityException) {
                    try {
                        android.app.RecoverableSecurityException rse = (android.app.RecoverableSecurityException) e;
                        PendingIntent pendingIntent = rse.getUserAction().getActionIntent();
                        pendingAction = PendingAction.PERMANENT_DELETE;
                        pendingLegacyUri = uri;
                        writePermissionLauncher.launch(new IntentSenderRequest.Builder(pendingIntent.getIntentSender()).build());
                        return;
                    } catch (Exception ignored) {}
                }
                if (pendingVaultItem != null) {
                    runOnUiThread(this::rollbackPendingVaultMove);
                }
            } catch (Exception e) {
                if (pendingVaultItem != null) {
                    runOnUiThread(this::rollbackPendingVaultMove);
                }
            }
        });
    }

    private void trashCurrentItem(GalleryMediaItem item) {
        Uri itemUri = getUriForSkeleton(item);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            List<Uri> uris = new ArrayList<>();
            uris.add(itemUri);
            PendingIntent trashRequest = MediaStore.createTrashRequest(getContentResolver(), uris, true);
            trashLauncher.launch(new IntentSenderRequest.Builder(trashRequest.getIntentSender()).build());
        } else {
            executorService.execute(() -> {
                String displayName = getDisplayNameJIT(itemUri);
                moveToCustomTrash(itemUri, displayName);
            });
        }
    }

    private void removeCurrentItemFromUserAlbum(GalleryMediaItem item) {
        long userAlbumId = UserAlbumsDatabase.parseUserAlbumId(albumId);
        if (userAlbumId <= 0) return;
        executorService.execute(() -> {
            UserAlbumsDatabase.getInstance(this).removeMedia(userAlbumId, List.of(item.id));
            SharedMediaPool.notifyMediaChanged();
            runOnUiThread(() -> {
                Toast.makeText(this, "Removed from album", Toast.LENGTH_SHORT).show();
                removeCurrentItemFromViewer();
            });
        });
    }

    private void moveToCustomTrash(Uri uri, String displayName) {
        executorService.execute(() -> {
            File trashedFile = com.miqu.android.gallery.trash.LegacyTrashManager.moveToTrash(getApplicationContext(), uri, displayName);
            if (trashedFile != null) {
                try {
                    int deleted = getContentResolver().delete(uri, null, null);
                    if (deleted > 0) runOnUiThread(this::removeCurrentItemFromViewer);
                } catch (SecurityException e) {
                    trashedFile.delete();
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e instanceof android.app.RecoverableSecurityException) {
                        try {
                            android.app.RecoverableSecurityException rse = (android.app.RecoverableSecurityException) e;
                            PendingIntent pendingIntent = rse.getUserAction().getActionIntent();
                            pendingAction = PendingAction.TRASH;
                            pendingLegacyUri = uri;
                            pendingLegacyDisplayName = displayName;
                            writePermissionLauncher.launch(new IntentSenderRequest.Builder(pendingIntent.getIntentSender()).build());
                        } catch (Exception ex) {}
                    }
                } catch (Exception e) {}
            } else {
                runOnUiThread(() -> Toast.makeText(this, "Failed to move item to trash", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void removeCurrentItemFromViewer() {
        int position = viewPager.getCurrentItem();
        Log.d(TAG, "removeCurrentItemFromViewer: Attempting to remove item at position " + position);
        if (position < 0 || position >= mediaList.size()) return;

        java.util.ArrayList<GalleryMediaItem> pool = SharedMediaPool.getPool(albumId);
        if (position < pool.size()) {
            pool.remove(position);
        }
        mediaList.remove(position);
        SharedMediaPool.notifyMediaChanged();

        pagerAdapter.notifyItemRemoved(position);
        pagerAdapter.notifyItemRangeChanged(position, mediaList.size() - position);
        Log.d(TAG, "removeCurrentItemFromViewer: Item removed. New mediaList size: " + mediaList.size());

        if (mediaList.isEmpty()) {
            Log.d(TAG, "removeCurrentItemFromViewer: List is empty, finishing activity.");
            finish();
            return;
        }

        int newPosition = Math.min(position, mediaList.size() - 1);
        viewPager.post(() -> {
            Log.d(TAG, "removeCurrentItemFromViewer: Setting ViewPager to position " + newPosition);
            viewPager.setCurrentItem(newPosition, false);
        });
    }

//    private void loadAlbumMedia() {
//        mediaList.clear();
//        mediaList.addAll(SharedMediaPool.getPool(albumId));
//        pagerAdapter.notifyDataSetChanged();
//        returnPosition = getIntent().getIntExtra("clicked_position", 0);
//        Log.d(TAG, "loadAlbumMedia: Loaded " + mediaList.size() + " items. Initial position: " + returnPosition);
//
//        viewPager.setCurrentItem(returnPosition, false);
//    }



    private void applyViewerBarScrims(View appBar, View bottomBar, View trashOptions) {
        int bgColor = com.google.android.material.color.MaterialColors.getColor(
                bottomBar, android.R.attr.colorBackground, Color.BLACK);
        int edgeColor = ColorUtils.setAlphaComponent(bgColor, 225);
        int midColor = ColorUtils.setAlphaComponent(bgColor, 175);

        appBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{edgeColor, midColor, Color.TRANSPARENT}
        ));
        bottomBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{edgeColor, midColor, Color.TRANSPARENT}
        ));
        trashOptions.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{edgeColor, midColor, Color.TRANSPARENT}
        ));
    }

    private void loadAlbumMedia() {
        mediaList.clear();
        List<GalleryMediaItem> poolItems = SharedMediaPool.getPool(albumId);
        if (poolItems != null && !poolItems.isEmpty()) {
            mediaList.addAll(poolItems);

        } else {


            List<GalleryMediaItem> recoveredMedia = new MediaLoader().getMediaForAlbum(ViewerActivity.this, albumId);
            SharedMediaPool.getPool(albumId).clear();
            SharedMediaPool.getPool(albumId).addAll(recoveredMedia);
            mediaList.clear();
            mediaList.addAll(recoveredMedia);
        }
        pagerAdapter.notifyDataSetChanged();
        returnPosition = resolveInitialPosition(getIntent());
        Log.d(TAG, "loadAlbumMedia: Loaded " + mediaList.size() + " items. Initial position: " + returnPosition);
        viewPager.setCurrentItem(returnPosition, false);
    }

    private int resolveInitialPosition(Intent intent) {
        if (intent == null || mediaList.isEmpty()) return 0;

        String clickedUriStr = intent.getStringExtra("clicked_uri");
        if (clickedUriStr != null && !clickedUriStr.isEmpty()) {
            for (int i = 0; i < mediaList.size(); i++) {
                Uri itemUri = mediaList.get(i).getUri();
                if (itemUri != null && clickedUriStr.equals(itemUri.toString())) {
                    return i;
                }
            }
        }

        long clickedId = intent.getLongExtra("clicked_id", -1);
        if (clickedId != -1) {
            for (int i = 0; i < mediaList.size(); i++) {
                if (mediaList.get(i).id == clickedId) {
                    return i;
                }
            }
        }

        int pos = intent.getIntExtra("clicked_position", 0);
        return Math.max(0, Math.min(pos, mediaList.size() - 1));
    }


    private void addOrRemoveFromFavorite() {
        if (mediaList.isEmpty()) return;

        int currentPos = viewPager.getCurrentItem();
        GalleryMediaItem currentItem = mediaList.get(currentPos);
        Uri uri = getUriForSkeleton(currentItem);
        boolean makeFavorite = !currentItemIsFavorite;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            List<Uri> uris = new ArrayList<>();
            uris.add(uri);
            try {
                PendingIntent favoriteRequest = MediaStore.createFavoriteRequest(getContentResolver(), uris, makeFavorite);
                favoriteLauncher.launch(new IntentSenderRequest.Builder(favoriteRequest.getIntentSender()).build());
            } catch (Exception e) {}
        } else {
            executorService.execute(() -> {
                if (makeFavorite) {
                    FavoritesDatabase.getInstance(getApplicationContext()).addFavorite(currentItem.id);
                } else {
                    FavoritesDatabase.getInstance(getApplicationContext()).removeFavorite(currentItem.id);
                }
                runOnUiThread(() -> {
                    currentItemIsFavorite = makeFavorite;
                    invalidateOptionsMenu();
                    String toastMsg = makeFavorite ? "Added to favorites" : "Removed from favorites";
                    Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
                });
            });
        }
    }

    private void setDarkMode(boolean dark){
        if(AppCompatDelegate.getDefaultNightMode() != AppCompatDelegate.MODE_NIGHT_NO){
            if(dark) enterDarkMode();
            else exitDarkMode();
        }
    }

    private void setFullscreen(boolean fullscreen, boolean includeStatusBar) {
        if (isFullscreen == fullscreen) return;
        if (!fullscreen && slideshowManager != null && slideshowManager.isPlaying()) {
            slideshowManager.stop();
            return;
        }

        isFullscreen = fullscreen;
        if (fullscreen) enterFullScreen(includeStatusBar);
        else exitFullScreen(includeStatusBar);
    }

    private void enterDarkMode(){
        main.setBackgroundColor(getColor(android.R.color.black));
        getWindow().setStatusBarColor(getColor(android.R.color.black));
        getWindow().setNavigationBarColor(getColor(android.R.color.black));
        if (insetsController != null) {
            insetsController.setAppearanceLightStatusBars(false);
            insetsController.setAppearanceLightNavigationBars(false);
        }
    }

    private void exitDarkMode(){
        if(AppCompatDelegate.getDefaultNightMode() != AppCompatDelegate.MODE_NIGHT_NO){
            TypedValue typedValue = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.colorBackground, typedValue, true);
            int color = typedValue.data;
            main.setBackgroundColor(color);
            getWindow().setStatusBarColor(color);
            getWindow().setNavigationBarColor(color);
            if (insetsController != null) {
                boolean isNight = (getResources().getConfiguration().uiMode
                        & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
                insetsController.setAppearanceLightStatusBars(!isNight);
                insetsController.setAppearanceLightNavigationBars(!isNight);
            }
        }
    }

    private void exitFullScreen(boolean includeStatusBar) {
        if (appBar != null) appBar.setVisibility(View.VISIBLE);
        toolbar.setVisibility(View.VISIBLE);
        if ("trash".equals(albumId)) {
            bottomBar.setVisibility(View.GONE);
            trashOptions.setVisibility(View.VISIBLE);
            trashExpiry.setVisibility(View.VISIBLE);
        } else {
            bottomBar.setVisibility(View.VISIBLE);
            trashOptions.setVisibility(View.GONE);
            trashExpiry.setVisibility(View.GONE);
        }
        if(includeStatusBar) insetsController.show(WindowInsetsCompat.Type.systemBars());
    }

    private void enterFullScreen(boolean includeStatusBar) {
        if (appBar != null) appBar.setVisibility(View.GONE);
        toolbar.setVisibility(View.GONE);
        bottomBar.setVisibility(View.GONE);
        trashOptions.setVisibility(View.GONE);
        if(includeStatusBar) insetsController.hide(WindowInsetsCompat.Type.systemBars());
    }

    @Override
    public void onRequireViewPagerSwipeDisable(boolean required) {
        if(required && viewPager.isUserInputEnabled()) viewPager.setUserInputEnabled(false);
        else if(!required && !viewPager.isUserInputEnabled()) viewPager.setUserInputEnabled(true);
    }

    @Override
    public void onRequestFullScreen(boolean fullscreen, boolean includeStatusBar) {
        setFullscreen(fullscreen,includeStatusBar);
    }

    @Override
    public void onRequestShowStatusBar(boolean showStatusBar) {
        if(showStatusBar) insetsController.show(WindowInsetsCompat.Type.systemBars());
        else insetsController.hide(WindowInsetsCompat.Type.systemBars());
    }

    @Override
    public void onRequestDarkMode(boolean dark) {
        setDarkMode(dark);
    }

    @Override
    public void onShareSharedView(View sharedViewFromFragment) {
        Log.d(TAG, "onShareSharedView: Received view to share from fragment.");
        sharedViewRef = new WeakReference<>(sharedViewFromFragment);
    }

    @Override
    public void onTransparencyRequested(float alpha) {
        float safeAlpha = Math.max(0f, Math.min(1f, alpha));
        float aggressiveAlpha = (float) Math.pow(safeAlpha, 3);

        toolbar.setAlpha(aggressiveAlpha);
        if (bottomBar.getVisibility() == View.VISIBLE) bottomBar.setAlpha(aggressiveAlpha);
        if (trashOptions.getVisibility() == View.VISIBLE) trashOptions.setAlpha(aggressiveAlpha);

        int alphaInt = (int) (aggressiveAlpha * 255);
        TypedValue typedValue = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.colorBackground, typedValue, true);
        int themeColor = typedValue.data;

        int r = Color.red(themeColor);
        int g = Color.green(themeColor);
        int b = Color.blue(themeColor);

        main.setBackgroundColor(Color.argb(alphaInt, r, g, b));
    }

    private void setupSharedElementTransitions() {
        getWindow().setSharedElementEnterTransition(buildSharedElementTransition(true));
        getWindow().setSharedElementReturnTransition(buildSharedElementTransition(false));
        getWindow().setTransitionBackgroundFadeDuration(100L);
    }

    private TransitionSet buildSharedElementTransition(boolean entering) {
        TransitionSet set = new TransitionSet();
        set.addTransition(new ChangeBounds());
        set.addTransition(new ChangeTransform());
        set.addTransition(new ChangeClipBounds());
        set.addTransition(new CenterCropChangeImageTransform(entering));
        set.setDuration(entering ? 175L : 120L);
        set.setInterpolator(new androidx.interpolator.view.animation.FastOutSlowInInterpolator());
        return set;
    }

    /**
     * Grid thumbnails in 4/5-column mode are pre-cropped 1:1 bitmaps by Glide.
     * Standard ChangeImageTransform reads the 1:1 thumbnail matrix and squishes the
     * full-aspect-ratio viewer drawable into/out of the square cell. Computing the
     * centerCrop matrix from the viewer's full drawable keeps the transition un-squished.
     */
    private static class CenterCropChangeImageTransform extends ChangeImageTransform {
        private static final String PROPNAME_MATRIX = "android:changeImageTransform:matrix";
        private static final String PROPNAME_BOUNDS = "android:changeImageTransform:bounds";
        private final boolean entering;

        CenterCropChangeImageTransform(boolean entering) {
            this.entering = entering;
        }

        @Override
        public android.animation.Animator createAnimator(
                ViewGroup sceneRoot,
                TransitionValues startValues,
                TransitionValues endValues) {
            if (startValues != null && endValues != null) {
                TransitionValues viewerValues = entering ? endValues : startValues;
                TransitionValues gridValues = entering ? startValues : endValues;
                if (viewerValues.view instanceof ImageView) {
                    Drawable drawable = ((ImageView) viewerValues.view).getDrawable();
                    Rect gridBounds = (Rect) gridValues.values.get(PROPNAME_BOUNDS);
                    if (drawable != null && gridBounds != null) {
                        Matrix centerCrop = computeCenterCropMatrix(drawable, gridBounds);
                        if (centerCrop != null) {
                            gridValues.values.put(PROPNAME_MATRIX, centerCrop);
                        }
                    }
                }
            }
            return super.createAnimator(sceneRoot, startValues, endValues);
        }

        private static Matrix computeCenterCropMatrix(Drawable drawable, Rect bounds) {
            int dWidth = drawable.getIntrinsicWidth();
            int dHeight = drawable.getIntrinsicHeight();
            int vWidth = bounds.width();
            int vHeight = bounds.height();
            if (dWidth <= 0 || dHeight <= 0 || vWidth <= 0 || vHeight <= 0) {
                return null;
            }
            float scale = Math.max((float) vWidth / dWidth, (float) vHeight / dHeight);
            float dx = (vWidth - dWidth * scale) * 0.5f;
            float dy = (vHeight - dHeight * scale) * 0.5f;
            Matrix matrix = new Matrix();
            matrix.setScale(scale, scale);
            matrix.postTranslate(dx, dy);
            return matrix;
        }
    }
}