package com.miqu.android.gallery.galleryview;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Toast;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityOptionsCompat;
import androidx.core.app.SharedElementCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.medialoader.MediaLoader;
import com.miqu.android.gallery.utils.MediaShareUtils;
import com.miqu.android.gallery.utils.MediaTransferManager;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.miqu.android.gallery.viewers.ViewerActivity;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class GalleryActivity extends AppCompatActivity {

    private static final int TOTAL_SPANS = 60;
    private static final int MIN_COLUMNS = GalleryPreferences.MODE_SMART;
    private static final int MAX_COLUMNS = GalleryPreferences.MODE_COMPACT;
    private static final int DEFAULT_COLUMNS = GalleryPreferences.DEFAULT_COLUMN_COUNT;

    private ImageView zoomOverlayInitial;
    private GridPinchZoomHelper pinchZoomHelper;
    private GalleryPreferences galleryPreferences;
    private ExecutorService executorService;
    private GalleryViewAdapter adapter;
    private RecyclerView recyclerView;
    private GridLayoutManager layoutManager;
    private boolean isTransitioning = false;
    private boolean isSelectionMode = false;
    private MaterialToolbar toolbar;
    private OnBackPressedCallback selectionBackCallback;

    private String albumId, albumName;
    private int currentColumns = DEFAULT_COLUMNS;
    private int clickedMediaIndex = -1;
    private long lastLoadedVersion = -1;
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable debouncedReloadRunnable = this::reloadMedia;
    private android.database.ContentObserver mediaStoreObserver;
    private LinearProgressIndicator progressBar;
    private TextView emptyText;

    private List<GalleryMediaItem> cachedMedia = new ArrayList<>();
    private final Map<Integer, List<GalleryListItem>> layoutCache = new java.util.concurrent.ConcurrentHashMap<>();

    private ActivityResultLauncher<IntentSenderRequest> deleteLauncher;
    private ActivityResultLauncher<IntentSenderRequest> trashLauncher;
    private ActivityResultLauncher<IntentSenderRequest> writePermissionLauncher;

    private enum PendingBatchAction { NONE, TRASH, PERMANENT_DELETE }
    private PendingBatchAction pendingBatchAction = PendingBatchAction.NONE;

    private final java.util.Queue<GalleryMediaItem> legacyOperationQueue = new java.util.LinkedList<>();
    private final List<Uri> successfullyProcessedUris = new ArrayList<>();
    private GalleryMediaItem currentLegacyItem = null;
    private File currentTrashedBackupFile = null;
    private List<Uri> pendingDeleteUris = new ArrayList<>();
    private boolean pendingRestore = false;
    private final List<Long> pendingRestoreIds = new ArrayList<>();
    private final List<com.miqu.android.gallery.vault.VaultItem> pendingVaultItems = new ArrayList<>();
    private java.util.concurrent.Future<?> currentLoadTask;

    // --- SKELETON URI BUILDER HELPER ---
    private boolean shouldShowDateHeaders() {
        return !"trash".equals(albumId) && !"restored".equals(albumId);
    }

    private Uri getUriForSkeleton(GalleryMediaItem item) {
        return item.getUri();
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

        deleteLauncher = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
            if (result.getResultCode() == RESULT_OK) {
                if (!pendingVaultItems.isEmpty()) {
                    List<com.miqu.android.gallery.vault.VaultItem> itemsToInsert = new ArrayList<>(pendingVaultItems);
                    pendingVaultItems.clear();
                    executorService.execute(() -> {
                        com.miqu.android.gallery.vault.VaultDatabase db =
                                com.miqu.android.gallery.vault.VaultDatabase.getInstance(GalleryActivity.this);
                        for (com.miqu.android.gallery.vault.VaultItem vItem : itemsToInsert) {
                            db.insert(vItem);
                        }
                        runOnUiThread(() -> Toast.makeText(
                                GalleryActivity.this,
                                "Moved " + itemsToInsert.size() + " item(s) to Vault",
                                Toast.LENGTH_SHORT
                        ).show());
                    });
                }
                removeSelectedItemsFromUI(pendingDeleteUris);
                finishSelectionMode();
                SharedMediaPool.notifyMediaChanged();
            } else if (!pendingVaultItems.isEmpty()) {
                List<com.miqu.android.gallery.vault.VaultItem> itemsToRollback = new ArrayList<>(pendingVaultItems);
                pendingVaultItems.clear();
                executorService.execute(() -> {
                    for (com.miqu.android.gallery.vault.VaultItem vItem : itemsToRollback) {
                        com.miqu.android.gallery.vault.VaultManager.deleteVaultFile(vItem.vaultPath);
                    }
                });
            }
            pendingDeleteUris.clear();
        });

        trashLauncher = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
            if (result.getResultCode() == RESULT_OK) {
                removeSelectedItemsFromUI(pendingDeleteUris);
                finishSelectionMode();
                SharedMediaPool.notifyMediaChanged();
                if (pendingRestore && !pendingRestoreIds.isEmpty()) {
                    List<Long> idsToRecord = new ArrayList<>(pendingRestoreIds);
                    executorService.execute(() ->
                            com.miqu.android.gallery.db.RestoredDatabase.getInstance(GalleryActivity.this).recordRestored(idsToRecord));
                    com.google.android.material.snackbar.Snackbar
                            .make(recyclerView, "Restored " + idsToRecord.size() + " item(s)", com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                            .setAction("View", v -> {
                                Intent intent = new Intent(GalleryActivity.this, GalleryActivity.class);
                                intent.putExtra("album_id", "restored");
                                intent.putExtra("album_name", "Restored");
                                startActivity(intent);
                            })
                            .show();
                }
            }
            pendingDeleteUris.clear();
            pendingRestore = false;
            pendingRestoreIds.clear();
        });

        writePermissionLauncher = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
            if (result.getResultCode() == RESULT_OK && currentLegacyItem != null) {
                executorService.execute(() -> {
                    if (pendingBatchAction == PendingBatchAction.TRASH) executeSingleLegacyTrash(currentLegacyItem);
                    else if (pendingBatchAction == PendingBatchAction.PERMANENT_DELETE) executeSingleLegacyDelete(currentLegacyItem);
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

        recyclerView = findViewById(R.id.recyclerGallery);
        zoomOverlayInitial = findViewById(R.id.zoomOverlayInitial);

        recyclerView.setItemAnimator(null);
        recyclerView.setHasFixedSize(true); // Since your SmartLayoutEngine pre-calculates sizes
        recyclerView.setItemViewCacheSize(20); // Keep 20 items in memory ready to go

        RecyclerView.RecycledViewPool pool = new RecyclerView.RecycledViewPool();
        pool.setMaxRecycledViews(GalleryListItem.TYPE_MEDIA, 50);
        pool.setMaxRecycledViews(GalleryListItem.TYPE_DATE, 20);
        pool.setMaxRecycledViews(GalleryListItem.TYPE_MONTH, 10);
        recyclerView.setRecycledViewPool(pool);

        galleryPreferences = new GalleryPreferences(this);
        currentColumns = galleryPreferences.getColumnCount();
        layoutManager = new GridLayoutManager(this, TOTAL_SPANS);
        layoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                if (adapter != null && position < adapter.getItemList().size()) {
                    return adapter.getItemList().get(position).spanSize;
                }
                return 1;
            }
        });

        recyclerView.setLayoutManager(layoutManager);

        adapter = new GalleryViewAdapter(this, new ArrayList<>(),
                (item, adapterPos, mediaIdx, imageView, transName) -> {
                    if (isTransitioning) return;
                    isTransitioning = true;
                    this.clickedMediaIndex = mediaIdx;

                    Intent intent = new Intent(this, ViewerActivity.class);
                    intent.putExtra("clicked_position", mediaIdx);
                    intent.putExtra("clicked_id", item.id); // PRIMITIVE ID FIX
                    intent.putExtra("album_id", albumId);

                    startActivity(intent, ActivityOptionsCompat.makeSceneTransitionAnimation(this, imageView, transName).toBundle());
                    recyclerView.postDelayed(() -> isTransitioning = false, 1000);
                },
                selectedCount -> {
                    if (selectedCount > 0) {
                        if (!isSelectionMode) {
                            startSelectionMode(selectedCount + " Selected");
                        } else if (getSupportActionBar() != null) {
                            getSupportActionBar().setTitle(selectedCount + " Selected");
                        }
                    } else if (selectedCount == 0 && isSelectionMode) {
                        finishSelectionMode();
                    }
                }
        );

        recyclerView.setAdapter(adapter);
        GridPreloadHelper.attach(recyclerView, adapter);
        GridFastScroller.attach(recyclerView, adapter);
        setupPinchToZoom();

        progressBar = findViewById(R.id.progressBar);
        emptyText = findViewById(R.id.emptyText);

        setExitSharedElementCallback(new SharedElementCallback() {
            @Override
            public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
                GridTransitionHelper.mapExitSharedElements(
                        clickedMediaIndex,
                        pinchZoomHelper != null ? pinchZoomHelper.getFocalPunchView() : null,
                        adapter, recyclerView, names, sharedElements);
            }
        });

        registerMediaStoreObserver();
        loadMedia(progressBar, emptyText);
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
            }
            return true;
        }
        // Inflate the menu resource
        getMenuInflater().inflate(R.menu.menu_gallery_activity, menu);

        MenuItem actionSelect = menu.findItem(R.id.action_select);
        MenuItem actionDeleteFolder = menu.findItem(R.id.action_delete_folder);
        MenuItem actionRenameFolder = menu.findItem(R.id.action_rename_folder);

        MenuItem actionEmptyTrash = menu.findItem(R.id.action_empty_trash);
        MenuItem actionClearRestored = menu.findItem(R.id.action_clear_restored);

        // Adjust visibility based on whether we are in the "trash" album
        if ("trash".equals(albumId)) {
            actionEmptyTrash.setVisible(true);
            actionClearRestored.setVisible(false);
            actionDeleteFolder.setVisible(false);
            actionRenameFolder.setVisible(false);
        } else if ("videos".equals(albumId) || "favorites".equals(albumId) || "vault".equals(albumId) || "restored".equals(albumId)) {
            /// for all special albums as they are not true folders
            actionEmptyTrash.setVisible(false);
            actionClearRestored.setVisible("restored".equals(albumId));
            actionDeleteFolder.setVisible(false);
            actionRenameFolder.setVisible(false);
        } else {
            actionEmptyTrash.setVisible(false);
            actionClearRestored.setVisible(false);
            actionDeleteFolder.setVisible(true);
            actionRenameFolder.setVisible(true);
        }

        // Hide specific actions if the album is currently empty
        if (cachedMedia == null || cachedMedia.isEmpty()) {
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
            if (isSelectionMode) {
                finishSelectionMode();
            } else {
                getOnBackPressedDispatcher().onBackPressed();
            }
            return true;
        }
        if (isSelectionMode) {
            return handleSelectionMenuItem(item);
        }
        else if (id == R.id.action_select) {
            if (adapter != null && !adapter.isSelectionMode) {
                // This will show the checkboxes and trigger your selectionListener
                adapter.enterSelectionMode(null);

                if (!isSelectionMode) {
                    startSelectionMode("Select items");
                }
            }
            return true;
        }
        else if (id == R.id.action_delete_folder) {
            // TODO
            return true;
        }
        else if (id == R.id.action_rename_folder) {
            // TODO
            return true;
        }

        else if (id == R.id.action_empty_trash) {
            // Grab all media in the trash and permanently delete them
            if (cachedMedia != null && !cachedMedia.isEmpty()) {
                List<Uri> allTrashUris = new ArrayList<>();
                for (GalleryMediaItem media : cachedMedia) {
                    allTrashUris.add(getUriForSkeleton(media));
                }

                pendingDeleteUris = new ArrayList<>(allTrashUris);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), allTrashUris);
                    deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    permanentlyDeleteOriginals(allTrashUris);
                }
            }
            return true;
        }
        else if (id == R.id.action_clear_restored) {
            executorService.execute(() -> {
                com.miqu.android.gallery.db.RestoredDatabase.getInstance(GalleryActivity.this).clearAll();
                runOnUiThread(() -> {
                    cachedMedia.clear();
                    layoutCache.clear();
                    SharedMediaPool.getPool(albumId).clear();
                    adapter.updateList(new ArrayList<>());
                    emptyText.setVisibility(View.VISIBLE);
                    invalidateOptionsMenu();
                });
            });
            return true;
        }

        return super.onOptionsItemSelected(item);
    }
    private void registerMediaStoreObserver() {
        if (mediaStoreObserver != null) return;
        mediaStoreObserver = new android.database.ContentObserver(mainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                SharedMediaPool.notifyMediaChanged();
                if (getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    mainHandler.removeCallbacks(debouncedReloadRunnable);
                    mainHandler.postDelayed(debouncedReloadRunnable, 350);
                }
            }
        };
        getContentResolver().registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
        getContentResolver().registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
    }

    private void reloadMedia() {
        if (isSelectionMode || pendingBatchAction != PendingBatchAction.NONE) return;
        if (progressBar != null && emptyText != null) {
            loadMedia(progressBar, emptyText);
        }
    }

    private void loadMedia(LinearProgressIndicator pb, TextView emptyText) {
        lastLoadedVersion = SharedMediaPool.getMediaVersion();
        pb.setVisibility(View.VISIBLE);
        if (currentLoadTask != null) currentLoadTask.cancel(true);
        final List<GalleryListItem> oldSnapshot = adapter != null
                ? new ArrayList<>(adapter.getItemList())
                : java.util.Collections.emptyList();
        currentLoadTask = executorService.submit(() -> {
            cachedMedia = new MediaLoader().getMediaForAlbum(this, albumId);

            // CHANGED: Use the keyed pool
            ArrayList<GalleryMediaItem> myPool = SharedMediaPool.getPool(albumId);
            myPool.clear();
            myPool.addAll(cachedMedia);

            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            boolean showHeaders = shouldShowDateHeaders();
            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh,showHeaders);

            layoutCache.clear();
            layoutCache.put(currentColumns, activeLayout);

            final androidx.recyclerview.widget.DiffUtil.DiffResult diffResult = oldSnapshot.isEmpty()
                    ? null
                    : androidx.recyclerview.widget.DiffUtil.calculateDiff(
                            new GalleryDiffCallback(oldSnapshot, activeLayout));

            runOnUiThread(() -> {
                pb.setVisibility(View.GONE);
                if (diffResult != null) {
                    adapter.applyDiffResult(activeLayout, diffResult);
                } else {
                    adapter.updateList(activeLayout);
                }
                emptyText.setVisibility(cachedMedia.isEmpty() ? View.VISIBLE : View.GONE);
                // Tell Android to redraw the menu now that we have our data!
                invalidateOptionsMenu();
            });

            // Pre-warm remaining column layouts in background so first pinch-zoom is instant
            for (int cols : GalleryPreferences.COLUMN_MODES) {
                if (Thread.currentThread().isInterrupted()) break;
                if (!layoutCache.containsKey(cols)) {
                    layoutCache.put(cols, SmartLayoutEngine.process(cachedMedia, cols, sw, sh, showHeaders));
                }
            }
        });
    }

    private void setupPinchToZoom() {
        pinchZoomHelper = new GridPinchZoomHelper(
                this, recyclerView, layoutManager, adapter, zoomOverlayInitial,
                galleryPreferences, new GridPinchZoomHelper.Host() {
                    @Override public int getCurrentColumns() { return currentColumns; }
                    @Override public void setCurrentColumns(int columns) { currentColumns = columns; }
                    @Override public boolean shouldShowHeaders() { return shouldShowDateHeaders(); }
                    @Override public List<GalleryMediaItem> getCachedMedia() { return cachedMedia; }
                    @Override public Map<Integer, List<GalleryListItem>> getLayoutCache() { return layoutCache; }
                    @Override public void onFocalPunchLaunch(int mediaIndex, long mediaId, @NonNull ImageView focalPunchView) {
                        if (isTransitioning) return;
                        isTransitioning = true;
                        clickedMediaIndex = mediaIndex;
                        Intent intent = new Intent(GalleryActivity.this, ViewerActivity.class);
                        intent.putExtra("clicked_position", mediaIndex);
                        intent.putExtra("clicked_id", mediaId);
                        intent.putExtra("album_id", albumId);
                        startActivity(intent, ActivityOptionsCompat.makeSceneTransitionAnimation(
                                GalleryActivity.this, focalPunchView, "media_" + mediaIndex).toBundle());
                        recyclerView.postDelayed(() -> isTransitioning = false, 500);
                    }
                }, MIN_COLUMNS, MAX_COLUMNS);
        pinchZoomHelper.attach();
    }

    @Override
    public void onActivityReenter(int resultCode, Intent data) {
        super.onActivityReenter(resultCode, data);
        if (data == null) return;
        clickedMediaIndex = data.getIntExtra("RETURN_POSITION", -1);
        boolean showHeaders = shouldShowDateHeaders();
        GridTransitionHelper.handleReenter(
                this,
                clickedMediaIndex,
                albumId,
                cachedMedia,
                currentColumns,
                showHeaders,
                layoutCache,
                adapter,
                recyclerView,
                () -> { if (pinchZoomHelper != null) pinchZoomHelper.clearFocalPunch(); }
        );
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (SharedMediaPool.getMediaVersion() != lastLoadedVersion) {
            reloadMedia();
        }
        if (galleryPreferences != null) {
            int preferredColumns = galleryPreferences.getColumnCount();
            if (preferredColumns != currentColumns) {
                currentColumns = preferredColumns;
                if (adapter != null && !cachedMedia.isEmpty()) {
                    boolean showHeaders = shouldShowDateHeaders();
                    List<GalleryListItem> activeLayout = layoutCache.get(currentColumns);
                    if (activeLayout == null) {
                        int sw = getResources().getDisplayMetrics().widthPixels;
                        int sh = getResources().getDisplayMetrics().heightPixels;
                        activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, showHeaders);
                        layoutCache.put(currentColumns, activeLayout);
                    }
                    adapter.updateListFast(activeLayout);
                }
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (pinchZoomHelper != null) pinchZoomHelper.clearFocalPunch();
    }


    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(debouncedReloadRunnable);
        if (mediaStoreObserver != null) {
            getContentResolver().unregisterContentObserver(mediaStoreObserver);
            mediaStoreObserver = null;
        }
        if (executorService != null) executorService.shutdownNow();
        if (pinchZoomHelper != null) pinchZoomHelper.release();

        // CHANGED: Clear RAM when this gallery is closed
        SharedMediaPool.clearPool(albumId);
    }

    private void startSelectionMode(String title) {
        isSelectionMode = true;
        selectionBackCallback.setEnabled(true);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(title);
        }
        toolbar.setNavigationIcon(R.drawable.ic_close);
        invalidateOptionsMenu();
    }

    private void finishSelectionMode() {
        if (!isSelectionMode) return;
        isSelectionMode = false;
        selectionBackCallback.setEnabled(false);
        if (adapter != null) adapter.exitSelectionMode();
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(albumName);
            getSupportActionBar().setDisplayHomeAsUpEnabled(false);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        invalidateOptionsMenu();
    }

    private boolean handleSelectionMenuItem(MenuItem item) {
            if (adapter == null) return false;

            int itemId = item.getItemId();

            // 1. Handle actions that DON'T require items to be selected first
            if (itemId == R.id.action_select_all) {
                adapter.selectAll();
                return true;
            }

            // 2. Guard clause: Abort all other actions if nothing is selected
            if (adapter.getSelectedItems().isEmpty()) {
                return true;
            }


            List<Uri> selectedUris = new ArrayList<>(adapter.getSelectedItems());
            List<GalleryMediaItem> itemsToTransfer = new ArrayList<>();

            // Map selected URIs back to GalleryMediaItem objects using your helper
            for (GalleryMediaItem media : cachedMedia) {
                if (selectedUris.contains(getUriForSkeleton(media))) {
                    itemsToTransfer.add(media);
                }
            }
            // ==========================================
            // TRASH / VAULT ALBUM ACTIONS
            // ==========================================
            if (itemId == R.id.action_restore) {
                if ("vault".equals(albumId)) {
                    restoreSelectedVaultItems(itemsToTransfer);
                    return true;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    // Setting the trash flag to 'false' restores the item!
                    pendingDeleteUris = new ArrayList<>(selectedUris);
                    pendingRestore = true;
                    pendingRestoreIds.clear();
                    for (GalleryMediaItem media : itemsToTransfer) {
                        pendingRestoreIds.add(media.id);
                    }
                    PendingIntent untrashRequest = MediaStore.createTrashRequest(getContentResolver(), selectedUris, false);
                    trashLauncher.launch(new IntentSenderRequest.Builder(untrashRequest.getIntentSender()).build());
                } else {
                    // Trigger legacy restore logic if applicable
                    // legacyBatchRestore(itemsToTransfer);
                }
                return true;

            } else if (itemId == R.id.action_move_to_vault) {
                moveSelectedItemsToVault(itemsToTransfer);
                return true;

            } else if (itemId == R.id.action_delete_permanently) {
                if ("vault".equals(albumId)) {
                    executorService.execute(() -> {
                        com.miqu.android.gallery.vault.VaultDatabase db = com.miqu.android.gallery.vault.VaultDatabase.getInstance(GalleryActivity.this);
                        List<Uri> deleted = new ArrayList<>();
                        for (GalleryMediaItem media : itemsToTransfer) {
                            com.miqu.android.gallery.vault.VaultItem vItem = db.getById(media.id);
                            if (vItem != null) {
                                com.miqu.android.gallery.vault.VaultManager.deleteVaultFile(vItem.vaultPath);
                                db.delete(vItem.id);
                                deleted.add(getUriForSkeleton(media));
                            }
                        }
                        runOnUiThread(() -> {
                            removeSelectedItemsFromUI(deleted);
                            finishSelectionMode();
                            Toast.makeText(GalleryActivity.this, "Deleted " + deleted.size() + " item(s) from Vault", Toast.LENGTH_SHORT).show();
                        });
                    });
                    return true;
                }
                pendingDeleteUris = new ArrayList<>(selectedUris);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), selectedUris);
                    deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    permanentlyDeleteOriginals(selectedUris);
                }
                return true;
            }

            // ==========================================
            // STANDARD ALBUM ACTIONS
            // ==========================================
            else if (itemId == R.id.action_share) {
                MediaShareUtils.shareMedia(GalleryActivity.this, selectedUris);
                finishSelectionMode();
                return true;

            } else if (itemId == R.id.action_copy_to_folder) {
                startMediaTransfer(itemsToTransfer, false);
                return true;

            } else if (itemId == R.id.action_move_to_folder) {
                startMediaTransfer(itemsToTransfer, true);
                return true;

            } else if (itemId == R.id.action_delete_from_device) {
                pendingDeleteUris = new ArrayList<>(selectedUris);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), selectedUris);
                    deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    permanentlyDeleteOriginals(selectedUris);
                }
                return true;

            } else if (itemId == R.id.action_trash) {
                pendingDeleteUris = new ArrayList<>(selectedUris);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent trashRequest = MediaStore.createTrashRequest(getContentResolver(), selectedUris, true);
                    trashLauncher.launch(new IntentSenderRequest.Builder(trashRequest.getIntentSender()).build());
                } else {
                    legacyBatchTrash(itemsToTransfer);
                }
                return true;
            } else if (itemId == R.id.action_select_all) {
                if (adapter != null) {
                    adapter.selectAll();
                }
                return true;
            }

            return false;
    }

    private static final class BatchProgressDialog {
        final androidx.appcompat.app.AlertDialog dialog;
        final com.google.android.material.progressindicator.LinearProgressIndicator progressBar;
        final android.widget.TextView statusText;

        BatchProgressDialog(androidx.appcompat.app.AlertDialog dialog,
                            com.google.android.material.progressindicator.LinearProgressIndicator progressBar,
                            android.widget.TextView statusText) {
            this.dialog = dialog;
            this.progressBar = progressBar;
            this.statusText = statusText;
        }
    }

    private BatchProgressDialog showBatchProgressDialog(String title, String initialText, int total) {
        android.widget.LinearLayout dialogLayout = new android.widget.LinearLayout(this);
        dialogLayout.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        dialogLayout.setPadding(pad, pad, pad, pad);

        com.google.android.material.progressindicator.LinearProgressIndicator progressBar =
                new com.google.android.material.progressindicator.LinearProgressIndicator(this);
        progressBar.setIndeterminate(false);
        progressBar.setMax(total);
        progressBar.setProgress(0);

        android.widget.TextView statusText = new android.widget.TextView(this);
        statusText.setPadding(0, (int) (12 * getResources().getDisplayMetrics().density), 0, 0);
        statusText.setText(initialText);

        dialogLayout.addView(progressBar);
        dialogLayout.addView(statusText);

        androidx.appcompat.app.AlertDialog dialog =
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                        .setTitle(title)
                        .setView(dialogLayout)
                        .setCancelable(false)
                        .show();
        return new BatchProgressDialog(dialog, progressBar, statusText);
    }

    private void restoreSelectedVaultItems(List<GalleryMediaItem> itemsToTransfer) {
        if (itemsToTransfer == null || itemsToTransfer.isEmpty()) return;
        final List<GalleryMediaItem> snapshot = new ArrayList<>(itemsToTransfer);
        final int total = snapshot.size();
        final BatchProgressDialog progress = showBatchProgressDialog(
                "Restoring from Vault", "Restoring 0 of " + total + "...", total);

        executorService.execute(() -> {
            com.miqu.android.gallery.vault.VaultDatabase db =
                    com.miqu.android.gallery.vault.VaultDatabase.getInstance(GalleryActivity.this);
            List<Uri> restored = new ArrayList<>();
            int index = 0;
            for (GalleryMediaItem media : snapshot) {
                index++;
                final int current = index;
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        progress.progressBar.setProgress(current - 1);
                        progress.statusText.setText("Restoring " + current + " of " + total + "...");
                    }
                });
                com.miqu.android.gallery.vault.VaultItem vItem = db.getById(media.id);
                if (vItem != null) {
                    try {
                        com.miqu.android.gallery.vault.VaultManager.restoreToMediaStore(GalleryActivity.this, vItem);
                        com.miqu.android.gallery.vault.VaultManager.deleteVaultFile(vItem.vaultPath);
                        db.delete(vItem.id);
                        restored.add(getUriForSkeleton(media));
                    } catch (Exception e) {
                        android.util.Log.e("GalleryActivity", "Vault restore failed for id=" + media.id, e);
                    }
                }
            }
            runOnUiThread(() -> {
                if (progress.dialog.isShowing()) {
                    progress.dialog.dismiss();
                }
                removeSelectedItemsFromUI(restored);
                finishSelectionMode();
                SharedMediaPool.notifyMediaChanged();
                Toast.makeText(GalleryActivity.this, "Restored " + restored.size() + " item(s) from Vault", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void moveSelectedItemsToVault(List<GalleryMediaItem> itemsToTransfer) {
        if (itemsToTransfer == null || itemsToTransfer.isEmpty()) return;
        final List<GalleryMediaItem> snapshot = new ArrayList<>(itemsToTransfer);
        final int total = snapshot.size();
        final BatchProgressDialog progress = showBatchProgressDialog(
                "Moving to Vault", "Encrypting 0 of " + total + "...", total);

        executorService.execute(() -> {
            List<com.miqu.android.gallery.vault.VaultItem> copiedVaultItems = new ArrayList<>();
            List<Uri> urisToDelete = new ArrayList<>();
            int index = 0;
            for (GalleryMediaItem media : snapshot) {
                index++;
                final int current = index;
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        progress.progressBar.setProgress(current - 1);
                        progress.statusText.setText("Encrypting " + current + " of " + total + "...");
                    }
                });
                Uri itemUri = getUriForSkeleton(media);
                String displayName = queryDisplayName(media.id, itemUri, media.isVideo);
                try {
                    File vaultFile = com.miqu.android.gallery.vault.VaultManager.copyToVault(
                            getApplicationContext(), itemUri, displayName);
                    copiedVaultItems.add(new com.miqu.android.gallery.vault.VaultItem(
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
                    android.util.Log.e("GalleryActivity", "Vault copy failed for " + itemUri, e);
                }
            }

            runOnUiThread(() -> {
                if (progress.dialog.isShowing()) {
                    progress.dialog.dismiss();
                }
                if (copiedVaultItems.isEmpty()) {
                    Toast.makeText(GalleryActivity.this, "Failed to move items to Vault", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pendingVaultItems.clear();
                    pendingVaultItems.addAll(copiedVaultItems);
                    pendingDeleteUris = new ArrayList<>(urisToDelete);
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), urisToDelete);
                    deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    executorService.execute(() -> {
                        com.miqu.android.gallery.vault.VaultDatabase db =
                                com.miqu.android.gallery.vault.VaultDatabase.getInstance(GalleryActivity.this);
                        for (com.miqu.android.gallery.vault.VaultItem vItem : copiedVaultItems) {
                            db.insert(vItem);
                        }
                        runOnUiThread(() -> {
                            permanentlyDeleteOriginals(urisToDelete);
                            Toast.makeText(GalleryActivity.this, "Moved " + copiedVaultItems.size() + " item(s) to Vault", Toast.LENGTH_SHORT).show();
                        });
                    });
                }
            });
        });
    }

    private String queryDisplayName(long mediaId, Uri uri, boolean isVideo) {
        String fallbackExt = isVideo ? ".mp4" : ".jpg";
        String name = "vault_" + System.currentTimeMillis() + fallbackExt;
        String[] proj = {MediaStore.MediaColumns.DISPLAY_NAME};
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.os.Bundle args = new android.os.Bundle();
            args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
            args.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                    MediaStore.Files.FileColumns._ID + "=?");
            args.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                    new String[]{String.valueOf(mediaId)});
            try (Cursor c = getContentResolver().query(
                    MediaStore.Files.getContentUri("external"), proj, args, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) {
                    return c.getString(0);
                }
            } catch (Exception ignored) {}
        } else {
            try (Cursor c = getContentResolver().query(uri, proj, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) {
                    return c.getString(0);
                }
            } catch (Exception ignored) {}
        }
        return name;
    }

    private void startMediaTransfer(List<GalleryMediaItem> items, boolean isMove) {
        MediaTransferManager transferManager = new MediaTransferManager(this, executorService);
        transferManager.startTransfer(items, isMove, new MediaTransferManager.TransferCallback() {
            @Override
            public void onTransferComplete() {
                finishSelectionMode();
            }
            @Override
            public void onTransferFailed(String error) {}
            @Override
            public void onRequiresDeletion(List<Uri> urisToDelete) {
                pendingDeleteUris = new ArrayList<>(urisToDelete);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), urisToDelete);
                    deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    permanentlyDeleteOriginals(urisToDelete);
                }
            }
        });
    }

    private void legacyBatchTrash(List<GalleryMediaItem> itemsToTrash) {
        pendingBatchAction = PendingBatchAction.TRASH;
        legacyOperationQueue.clear();
        legacyOperationQueue.addAll(itemsToTrash);
        successfullyProcessedUris.clear();
        processNextLegacyItem();
    }

    private void permanentlyDeleteOriginals(List<Uri> uris) {
        List<GalleryMediaItem> itemsToDelete = new ArrayList<>();
        // MAP BACK TO SKELETON USING HELPER
        for (GalleryMediaItem media : cachedMedia) {
            if (uris.contains(getUriForSkeleton(media))) itemsToDelete.add(media);
        }

        pendingBatchAction = PendingBatchAction.PERMANENT_DELETE;
        legacyOperationQueue.clear();
        legacyOperationQueue.addAll(itemsToDelete);
        successfullyProcessedUris.clear();
        processNextLegacyItem();
    }

    private void processNextLegacyItem() {
        if (legacyOperationQueue.isEmpty()) {
            runOnUiThread(() -> {
                removeSelectedItemsFromUI(successfullyProcessedUris);
                finishSelectionMode();
                pendingBatchAction = PendingBatchAction.NONE;
                currentLegacyItem = null;
                currentTrashedBackupFile = null;
            });
            return;
        }

        currentLegacyItem = legacyOperationQueue.poll();
        currentTrashedBackupFile = null;

        executorService.execute(() -> {
            if (pendingBatchAction == PendingBatchAction.TRASH) executeSingleLegacyTrash(currentLegacyItem);
            else if (pendingBatchAction == PendingBatchAction.PERMANENT_DELETE) executeSingleLegacyDelete(currentLegacyItem);
        });
    }

    private void executeSingleLegacyDelete(GalleryMediaItem item) {
        try {
            Uri uriToDelete = getUriForSkeleton(item);
            int deleted = getContentResolver().delete(uriToDelete, null, null);
            if (deleted > 0) successfullyProcessedUris.add(uriToDelete);
            processNextLegacyItem();
        } catch (SecurityException e) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e instanceof android.app.RecoverableSecurityException) {
                try {
                    android.app.RecoverableSecurityException rse = (android.app.RecoverableSecurityException) e;
                    PendingIntent pendingIntent = rse.getUserAction().getActionIntent();
                    runOnUiThread(() -> writePermissionLauncher.launch(new IntentSenderRequest.Builder(pendingIntent.getIntentSender()).build()));
                } catch (Exception ex) {
                    processNextLegacyItem();
                }
            } else {
                processNextLegacyItem();
            }
        }
    }

    private void executeSingleLegacyTrash(GalleryMediaItem item) {
        Uri uriToTrash = getUriForSkeleton(item);

        // JIT Lookup for the display name needed by LegacyTrashManager
        String displayName = "trashed_" + System.currentTimeMillis();
        String[] proj = { MediaStore.MediaColumns.DISPLAY_NAME };
        try (Cursor c = getContentResolver().query(uriToTrash, proj, null, null, null)) {
            if (c != null && c.moveToFirst()) displayName = c.getString(0);
        } catch (Exception ignored) {}

        currentTrashedBackupFile = com.miqu.android.gallery.trash.LegacyTrashManager.moveToTrash(
                getApplicationContext(), uriToTrash, displayName);

        if (currentTrashedBackupFile != null) {
            try {
                int deleted = getContentResolver().delete(uriToTrash, null, null);
                if (deleted > 0) successfullyProcessedUris.add(uriToTrash);
                processNextLegacyItem();
            } catch (SecurityException e) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e instanceof android.app.RecoverableSecurityException) {
                    try {
                        android.app.RecoverableSecurityException rse = (android.app.RecoverableSecurityException) e;
                        PendingIntent pendingIntent = rse.getUserAction().getActionIntent();
                        runOnUiThread(() -> writePermissionLauncher.launch(new IntentSenderRequest.Builder(pendingIntent.getIntentSender()).build()));
                    } catch (Exception ex) {
                        currentTrashedBackupFile.delete();
                        processNextLegacyItem();
                    }
                } else {
                    currentTrashedBackupFile.delete();
                    processNextLegacyItem();
                }
            }
        } else {
            processNextLegacyItem();
        }
    }

    private void removeSelectedItemsFromUI(List<Uri> urisToRemove) {
        if (urisToRemove == null || urisToRemove.isEmpty()) return;

        // FIXED: Filter out the skeleton items by comparing generated URIs
        cachedMedia.removeIf(item -> urisToRemove.contains(getUriForSkeleton(item)));
        ArrayList<GalleryMediaItem> pool = SharedMediaPool.getPool(albumId);
        pool.clear();
        pool.addAll(cachedMedia);

        // OPTIMIZATION: Background recalculation ONLY for the active column!
        executorService.execute(() -> {
            boolean showHeaders = shouldShowDateHeaders();
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;

//            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh);
            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, showHeaders);
            runOnUiThread(() -> {
                layoutCache.clear();
                layoutCache.put(currentColumns, activeLayout);
                adapter.updateList(activeLayout);

                if (cachedMedia.isEmpty()) {
                    findViewById(R.id.emptyText).setVisibility(View.VISIBLE);
                }
            });
        });
    }
}