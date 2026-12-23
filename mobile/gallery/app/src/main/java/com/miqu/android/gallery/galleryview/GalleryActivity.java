package com.miqu.android.gallery.galleryview;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.SharedElementCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.db.PlacesDatabase;
import com.miqu.android.gallery.db.UserAlbumsDatabase;
import com.miqu.android.gallery.main.library.UserAlbumDialogs;
import com.miqu.android.gallery.utils.BatchSelectionController;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class GalleryActivity extends AppCompatActivity {

    private GalleryPreferences galleryPreferences;
    private ExecutorService executorService;
    private GalleryGridController gridController;
    private BatchSelectionController batchController;
    private RecyclerView recyclerView;
    private boolean isSelectionMode = false;
    private MaterialToolbar toolbar;
    private OnBackPressedCallback selectionBackCallback;

    private String albumId, albumName;
    private LinearProgressIndicator progressBar;
    private TextView emptyText;

    private boolean shouldShowDateHeaders() {
        if ("trash".equals(albumId) || "restored".equals(albumId)) {
            return false;
        }
        return galleryPreferences != null
                ? galleryPreferences.shouldShowDateHeaders()
                : GalleryPreferences.DEFAULT_SHOW_DATE_HEADERS;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_gallery);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0);
            findViewById(R.id.recyclerGallery).setPadding(0, 0, 0, systemBars.bottom);
            return insets;
        });

        albumId = getIntent().getStringExtra("album_id");
        if (albumId == null) albumId = "";
        albumName = getIntent().getStringExtra("album_name");
        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(albumName);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        selectionBackCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                finishSelectionMode();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, selectionBackCallback);

        executorService = Executors.newSingleThreadExecutor();
        batchController = new BatchSelectionController(this, executorService, new BatchSelectionController.Host() {
            @Nullable @Override public Activity getActivity() { return GalleryActivity.this; }
            @NonNull @Override public String getAlbumId() { return albumId != null ? albumId : ""; }
            @NonNull @Override public List<GalleryMediaItem> getCachedMedia() {
                return gridController != null ? gridController.getCachedMedia() : Collections.emptyList();
            }
            @Nullable @Override public GalleryViewAdapter getAdapter() {
                return gridController != null ? gridController.getAdapter() : null;
            }
            @Nullable @Override public View getSnackbarAnchor() { return recyclerView; }
            @Override public void removeItems(@NonNull List<Uri> uris) {
                if (gridController != null) gridController.removeItemsFromUI(uris);
            }
            @Override public void finishSelection() { finishSelectionMode(); }
            @Override public boolean isAlive() { return !isFinishing() && !isDestroyed(); }
        });

        recyclerView = findViewById(R.id.recyclerGallery);
        ImageView zoomOverlayInitial = findViewById(R.id.zoomOverlayInitial);
        progressBar = findViewById(R.id.progressBar);
        emptyText = findViewById(R.id.emptyText);
        galleryPreferences = new GalleryPreferences(this);

        gridController = new GalleryGridController(
                this,
                recyclerView,
                zoomOverlayInitial,
                albumId,
                executorService,
                new GalleryGridController.Host() {
                    @Override
                    public boolean shouldShowDateHeaders() {
                        return GalleryActivity.this.shouldShowDateHeaders();
                    }

                    @Override
                    public boolean isSelectionActive() {
                        return isSelectionMode;
                    }

                    @Override
                    public boolean isBusy() {
                        return batchController != null && batchController.isBusy();
                    }

                    @Override
                    public boolean isResumedForObserver() {
                        return getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED);
                    }

                    @Override
                    public void onSelectionChanged(int selectedCount) {
                        if (selectedCount > 0) {
                            if (!isSelectionMode) {
                                startSelectionMode(selectedCount + " Selected");
                            } else if (getSupportActionBar() != null) {
                                getSupportActionBar().setTitle(selectedCount + " Selected");
                            }
                        } else if (isSelectionMode) {
                            finishSelectionMode();
                        }
                    }

                    @Override
                    public void onMediaLoaded(boolean isEmpty) {
                        emptyText.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
                        invalidateOptionsMenu();
                    }

                    @Override
                    public void onMediaRemoved(boolean isEmpty) {
                        if (isEmpty) emptyText.setVisibility(View.VISIBLE);
                    }
                });

        View datePillContainer = findViewById(R.id.floating_date_pill_container);
        TextView datePillText = findViewById(R.id.floating_date_pill_text);
        if (datePillContainer != null && datePillText != null) {
            gridController.attachDatePill(new FloatingDatePillHelper.Callback() {
                private boolean pillVisible = false;

                @Override
                public void onDateChanged(@NonNull String label) {
                    datePillText.setText(label);
                }

                @Override
                public void onVisibilityChanged(boolean visible) {
                    if (pillVisible == visible) return;
                    pillVisible = visible;
                    FloatingDatePillHelper.animatePill(datePillContainer, visible);
                }
            });
        }

        setExitSharedElementCallback(new SharedElementCallback() {
            @Override
            public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
                gridController.mapExitSharedElements(names, sharedElements);
            }
        });

        gridController.registerMediaStoreObserver();
        gridController.loadMedia(progressBar);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (isSelectionMode) {
            if ("trash".equals(albumId) || "vault".equals(albumId)) {
                getMenuInflater().inflate(R.menu.menu_gallery_activity_action_mode_trash, menu);
                MenuItem moveToVaultItem = menu.findItem(R.id.action_move_to_vault);
                if (moveToVaultItem != null) {
                    moveToVaultItem.setVisible(!"vault".equals(albumId));
                }
            } else {
                getMenuInflater().inflate(R.menu.menu_gallery_activity_action_mode, menu);
                MenuItem favItem = menu.findItem(R.id.action_favourite);
                if (favItem != null) {
                    favItem.setTitle("favorites".equals(albumId) ? "Remove from favorites" : "Add to favorites");
                }
                MenuItem removeFromAlbumItem = menu.findItem(R.id.action_remove_from_album);
                if (removeFromAlbumItem != null) {
                    removeFromAlbumItem.setVisible(UserAlbumsDatabase.isUserAlbumId(albumId));
                }
            }
            return true;
        }
        getMenuInflater().inflate(R.menu.menu_gallery_activity, menu);

        MenuItem actionSelect = menu.findItem(R.id.action_select);
        MenuItem actionDeleteFolder = menu.findItem(R.id.action_delete_folder);
        MenuItem actionRenameFolder = menu.findItem(R.id.action_rename_folder);
        MenuItem actionEmptyTrash = menu.findItem(R.id.action_empty_trash);
        MenuItem actionClearRestored = menu.findItem(R.id.action_clear_restored);

        if ("trash".equals(albumId)) {
            actionEmptyTrash.setVisible(true);
            actionClearRestored.setVisible(false);
            actionDeleteFolder.setVisible(false);
            actionRenameFolder.setVisible(false);
        } else if ("videos".equals(albumId) || "favorites".equals(albumId) || "vault".equals(albumId)
                || "restored".equals(albumId) || PlacesDatabase.isPlaceAlbumId(albumId)) {
            actionEmptyTrash.setVisible(false);
            actionClearRestored.setVisible("restored".equals(albumId));
            actionDeleteFolder.setVisible(false);
            actionRenameFolder.setVisible(false);
        } else if (UserAlbumsDatabase.isUserAlbumId(albumId)) {
            actionEmptyTrash.setVisible(false);
            actionClearRestored.setVisible(false);
            actionDeleteFolder.setTitle("Delete album");
            actionRenameFolder.setTitle("Rename album");
            actionDeleteFolder.setVisible(true);
            actionRenameFolder.setVisible(true);
        } else {
            actionEmptyTrash.setVisible(false);
            actionClearRestored.setVisible(false);
            actionDeleteFolder.setVisible(true);
            actionRenameFolder.setVisible(true);
        }

        if (gridController == null || gridController.getCachedMedia().isEmpty()) {
            actionSelect.setVisible(false);
            actionEmptyTrash.setVisible(false);
            actionClearRestored.setVisible(false);
        }

        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();

        if (id == android.R.id.home) {
            if (isSelectionMode) finishSelectionMode();
            else getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        if (isSelectionMode) {
            return batchController != null && batchController.handleMenuItem(item);
        } else if (id == R.id.action_select) {
            GalleryViewAdapter adapter = gridController.getAdapter();
            if (!adapter.isSelectionMode) {
                adapter.enterSelectionMode(null);
                if (!isSelectionMode) startSelectionMode("Select items");
            }
            return true;
        } else if (id == R.id.action_rename_folder) {
            if (UserAlbumsDatabase.isUserAlbumId(albumId)) {
                long userAlbumId = UserAlbumsDatabase.parseUserAlbumId(albumId);
                if (userAlbumId > 0) {
                    String currentName = albumName != null ? albumName : "";
                    UserAlbumDialogs.showRenameDialog(this, userAlbumId, currentName, newName -> {
                        albumName = newName;
                        if (getSupportActionBar() != null) {
                            getSupportActionBar().setTitle(newName);
                        }
                    });
                }
            }
            return true;
        } else if (id == R.id.action_delete_folder) {
            if (UserAlbumsDatabase.isUserAlbumId(albumId)) {
                long userAlbumId = UserAlbumsDatabase.parseUserAlbumId(albumId);
                if (userAlbumId > 0) {
                    String currentName = albumName != null ? albumName : "Album";
                    UserAlbumDialogs.showDeleteDialog(this, userAlbumId, currentName, this::finish);
                }
            }
            return true;
        } else if (id == R.id.action_empty_trash) {
            if (batchController != null) batchController.emptyTrash();
            return true;
        } else if (id == R.id.action_clear_restored) {
            if (batchController != null) {
                batchController.clearRestored(() -> {
                    gridController.clearAll();
                    emptyText.setVisibility(View.VISIBLE);
                    invalidateOptionsMenu();
                });
            }
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onActivityReenter(int resultCode, Intent data) {
        super.onActivityReenter(resultCode, data);
        if (data == null || gridController == null) return;
        gridController.handleReenter(data.getIntExtra("RETURN_POSITION", -1));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (gridController != null) gridController.onResume(progressBar);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (gridController != null) gridController.onStop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (gridController != null) {
            gridController.release(true);
            gridController = null;
        }
        if (executorService != null) executorService.shutdownNow();
    }

    private void startSelectionMode(String title) {
        isSelectionMode = true;
        selectionBackCallback.setEnabled(true);
        if (getSupportActionBar() != null) getSupportActionBar().setTitle(title);
        toolbar.setNavigationIcon(R.drawable.ic_close);
        invalidateOptionsMenu();
    }

    private void finishSelectionMode() {
        if (!isSelectionMode) return;
        isSelectionMode = false;
        selectionBackCallback.setEnabled(false);
        if (gridController != null) gridController.getAdapter().exitSelectionMode();
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(albumName);
            getSupportActionBar().setDisplayHomeAsUpEnabled(false);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        invalidateOptionsMenu();
    }
}
