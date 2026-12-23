package com.miqu.android.gallery.main.recents;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityOptionsCompat;
import androidx.core.app.SharedElementCallback;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.main.mainactivity.MainActivity;
import com.miqu.android.gallery.galleryview.GalleryListItem;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.galleryview.GalleryPreferences;
import com.miqu.android.gallery.galleryview.GridFastScroller;
import com.miqu.android.gallery.galleryview.GridPinchZoomHelper;
import com.miqu.android.gallery.galleryview.GridPreloadHelper;
import com.miqu.android.gallery.galleryview.GridTransitionHelper;
import com.miqu.android.gallery.galleryview.GalleryViewAdapter;
import com.miqu.android.gallery.galleryview.SelectionModeListener;
import com.miqu.android.gallery.galleryview.SmartLayoutEngine;
import com.miqu.android.gallery.medialoader.MediaLoader;
import com.miqu.android.gallery.utils.BatchMediaHelper;
import com.miqu.android.gallery.utils.MediaShareUtils;
import com.miqu.android.gallery.utils.MediaTransferManager;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.miqu.android.gallery.vault.VaultItem;
import com.miqu.android.gallery.viewers.ViewerActivity;
import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class RecentsFragment extends Fragment {

    private static final int TOTAL_SPANS = 60;
    private static final int MIN_COLUMNS = GalleryPreferences.MODE_COMFORTABLE;
    private static final int MAX_COLUMNS = GalleryPreferences.MODE_MONTH;
    private static final int DEFAULT_COLUMNS = GalleryPreferences.DEFAULT_COLUMN_COUNT;
    private static final String ALBUM_ID = "recents"; // Pool key for the Recents tab

    // Components
    private ImageView zoomOverlayInitial;
    private GridPinchZoomHelper pinchZoomHelper;
    private GalleryPreferences galleryPreferences;
    private ExecutorService executorService;
    private GalleryViewAdapter adapter;
    private RecyclerView recyclerView;
    private GridLayoutManager layoutManager;
    private boolean isTransitioning = false;

    // State Variables
    private int currentColumns = DEFAULT_COLUMNS;
    private boolean lastShowHeaders = GalleryPreferences.DEFAULT_SHOW_DATE_HEADERS;
    private int clickedMediaIndex = -1;
    private long lastLoadedVersion = -1;
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private android.database.ContentObserver mediaStoreObserver;

    // Data Caches
    private List<GalleryMediaItem> cachedMedia = new ArrayList<>();
    private final Map<Integer, List<GalleryListItem>> layoutCache = new java.util.concurrent.ConcurrentHashMap<>();
    private java.util.concurrent.Future<?> currentLoadTask;
    private final Runnable debouncedReloadRunnable = () -> {
        if (!isSelectionActive()) reloadMedia();
    };
    private List<Uri> pendingActionUris = new ArrayList<>();
    private final List<VaultItem> pendingVaultItems = new ArrayList<>();

    private final ActivityResultLauncher<IntentSenderRequest> mediaActionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK) {
                    if (!pendingVaultItems.isEmpty() && isAdded()) {
                        List<VaultItem> itemsToInsert = new ArrayList<>(pendingVaultItems);
                        pendingVaultItems.clear();
                        BatchMediaHelper.commitVaultItems(requireActivity(), executorService, itemsToInsert);
                    }
                    if (!pendingActionUris.isEmpty()) {
                        removeItemsFromUI(new ArrayList<>(pendingActionUris));
                        finishSelection();
                        SharedMediaPool.notifyMediaChanged();
                    }
                } else if (!pendingVaultItems.isEmpty()) {
                    List<VaultItem> itemsToRollback = new ArrayList<>(pendingVaultItems);
                    pendingVaultItems.clear();
                    BatchMediaHelper.rollbackVaultItems(executorService, itemsToRollback);
                }
                pendingActionUris.clear();
            });

    private final ActivityResultLauncher<IntentSenderRequest> favoriteLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && isAdded()) {
                    finishSelection();
                    SharedMediaPool.notifyMediaChanged();
                    Toast.makeText(requireContext(), "Added to favorites", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_recents, container, false);

        galleryPreferences = new GalleryPreferences(requireContext());
        currentColumns = galleryPreferences.getColumnCount();
        lastShowHeaders = shouldShowDateHeaders();

        recyclerView = view.findViewById(R.id.recycler_view_recents);
        zoomOverlayInitial = view.findViewById(R.id.zoomOverlayInitial);

        recyclerView.setItemAnimator(null);
        recyclerView.setHasFixedSize(true);
        recyclerView.setItemViewCacheSize(20);

        RecyclerView.RecycledViewPool pool = new RecyclerView.RecycledViewPool();
        pool.setMaxRecycledViews(GalleryListItem.TYPE_MEDIA, 80);
        pool.setMaxRecycledViews(GalleryListItem.TYPE_DATE, 20);
        pool.setMaxRecycledViews(GalleryListItem.TYPE_MONTH, 10);
        recyclerView.setRecycledViewPool(pool);

        layoutManager = new GridLayoutManager(requireContext(), TOTAL_SPANS);
        GridLayoutManager.SpanSizeLookup spanLookup = new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                if (adapter != null && position < adapter.getItemList().size()) {
                    return adapter.getItemList().get(position).spanSize;
                }
                return 1;
            }
        };
        spanLookup.setSpanIndexCacheEnabled(true);
        spanLookup.setSpanGroupIndexCacheEnabled(true);
        layoutManager.setSpanSizeLookup(spanLookup);
        recyclerView.setLayoutManager(layoutManager);

        adapter = new GalleryViewAdapter(requireContext(), new ArrayList<>(),
                (item, adapterPos, mediaIdx, imageView, transName) -> {
                    if (isTransitioning) return;
                    isTransitioning = true;
                    this.clickedMediaIndex = mediaIdx;

                    Intent intent = new Intent(requireContext(), ViewerActivity.class);
                    intent.putExtra("clicked_position", mediaIdx);
                    intent.putExtra("clicked_id", item.id);
                    intent.putExtra("album_id", ALBUM_ID);

                    startActivity(intent, ActivityOptionsCompat.makeSceneTransitionAnimation(requireActivity(), imageView, transName).toBundle());
                    recyclerView.postDelayed(() -> isTransitioning = false, 1000);
                },
                new SelectionModeListener() {
                    @Override
                    public void onSelectionChanged(int selectedCount) {
                        if (selectedCount > 0) {
                            if (!isSelectionActive() && getActivity() instanceof MainActivity) {
                                ((MainActivity) getActivity()).startSelectionMode(
                                        selectedCount + " Selected", selectionToolbarCallbacks);
                            } else if (getActivity() instanceof MainActivity) {
                                ((MainActivity) getActivity()).updateSelectionTitle(selectedCount + " Selected");
                            }
                        } else {
                            finishSelection();
                        }
                    }
                });

        recyclerView.setAdapter(adapter);
        GridPreloadHelper.attach(recyclerView, adapter);
        GridFastScroller.attach(recyclerView, adapter);
        com.miqu.android.gallery.galleryview.FloatingDatePillHelper.attach(
                recyclerView,
                adapter,
                () -> currentColumns >= GalleryPreferences.MODE_MONTH,
                new com.miqu.android.gallery.galleryview.FloatingDatePillHelper.Callback() {
                    @Override
                    public void onDateChanged(@NonNull String label) {
                        if (getActivity() instanceof MainActivity) {
                            ((MainActivity) getActivity()).updateFloatingDatePill(label);
                        }
                    }

                    @Override
                    public void onVisibilityChanged(boolean visible) {
                        if (getActivity() instanceof MainActivity) {
                            ((MainActivity) getActivity()).setFloatingDatePillVisible(visible);
                        }
                    }
                });

        setupOptionsMenu();
        setupSharedElementCallback();
        setupPinchToZoom();

        View progressBar = view.findViewById(R.id.progressBar);
        final int appBarHeightPx = getResources().getDimensionPixelSize(R.dimen.main_app_bar_height);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            androidx.core.graphics.Insets statusBars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.statusBars());
            int topOffset = statusBars.top + appBarHeightPx;
            recyclerView.setPadding(
                    recyclerView.getPaddingLeft(),
                    topOffset,
                    recyclerView.getPaddingRight(),
                    recyclerView.getPaddingBottom()
            );
            if (progressBar != null && progressBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) progressBar.getLayoutParams();
                lp.topMargin = topOffset;
                progressBar.setLayoutParams(lp);
            }
            return insets;
        });

        executorService = Executors.newSingleThreadExecutor();
        registerMediaStoreObserver();
        loadMedia(view.findViewById(R.id.progressBar));

        return view;
    }

    private void setupSharedElementCallback() {
        requireActivity().setExitSharedElementCallback(new SharedElementCallback() {
            @Override
            public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
                if (!isAdded() || getView() == null) return;
                GridTransitionHelper.mapExitSharedElements(
                        clickedMediaIndex,
                        pinchZoomHelper != null ? pinchZoomHelper.getFocalPunchView() : null,
                        adapter, recyclerView, names, sharedElements);
            }
        });
    }

    private void loadMedia(ProgressBar pb) {
        lastLoadedVersion = SharedMediaPool.getMediaVersion();
        if (pb != null) pb.setVisibility(View.VISIBLE);
        if (currentLoadTask != null) currentLoadTask.cancel(true);
        final List<GalleryListItem> oldSnapshot = adapter != null
                ? new ArrayList<>(adapter.getItemList())
                : java.util.Collections.emptyList();
        currentLoadTask = executorService.submit(() -> {
            cachedMedia = new MediaLoader().getMediaForAlbum(requireContext(), ALBUM_ID);

            // ==========================================
            // FIX: Using the Keyed SharedMediaPool
            // ==========================================
            List<GalleryMediaItem> albumPool = SharedMediaPool.getPool(ALBUM_ID);
            albumPool.clear();
            albumPool.addAll(cachedMedia);

            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            boolean showHeaders = shouldShowDateHeaders();
            lastShowHeaders = showHeaders;

            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, showHeaders);
            layoutCache.clear();
            layoutCache.put(currentColumns, activeLayout);

            final androidx.recyclerview.widget.DiffUtil.DiffResult diffResult = oldSnapshot.isEmpty()
                    ? null
                    : androidx.recyclerview.widget.DiffUtil.calculateDiff(
                            new com.miqu.android.gallery.galleryview.GalleryDiffCallback(oldSnapshot, activeLayout));

            if (isAdded()) requireActivity().runOnUiThread(() -> {
                if (pb != null) pb.setVisibility(View.GONE);
                if (diffResult != null) {
                    adapter.applyDiffResult(activeLayout, diffResult);
                } else {
                    adapter.updateList(activeLayout);
                }
                if (isAdded()) requireActivity().invalidateMenu();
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
                requireActivity(), recyclerView, layoutManager, adapter, zoomOverlayInitial,
                galleryPreferences, new GridPinchZoomHelper.Host() {
                    @Override public int getCurrentColumns() { return currentColumns; }
                    @Override public void setCurrentColumns(int columns) {
                        currentColumns = columns;
                    }
                    @Override public boolean shouldShowHeaders() { return shouldShowDateHeaders(); }
                    @Override public List<GalleryMediaItem> getCachedMedia() { return cachedMedia; }
                    @Override public Map<Integer, List<GalleryListItem>> getLayoutCache() { return layoutCache; }
                    @Override public void onFocalPunchLaunch(int mediaIndex, long mediaId, @NonNull ImageView focalPunchView) {
                        if (isTransitioning) return;
                        isTransitioning = true;
                        clickedMediaIndex = mediaIndex;
                        Intent intent = new Intent(requireContext(), ViewerActivity.class);
                        intent.putExtra("clicked_position", mediaIndex);
                        intent.putExtra("clicked_id", mediaId);
                        intent.putExtra("album_id", ALBUM_ID);
                        startActivity(intent, ActivityOptionsCompat.makeSceneTransitionAnimation(
                                requireActivity(), focalPunchView, "media_" + mediaIndex).toBundle());
                        recyclerView.postDelayed(() -> isTransitioning = false, 500);
                    }
                }, MIN_COLUMNS, MAX_COLUMNS);
        pinchZoomHelper.attach();
    }

    public int getColumnCount() {
        return currentColumns;
    }

    public void setColumnCount(int newColumns) {
        if (currentColumns == newColumns || adapter == null) return;

        int anchorMediaIndex = -1;
        if (layoutManager != null) {
            int firstVisible = layoutManager.findFirstVisibleItemPosition();
            List<GalleryListItem> items = adapter.getItemList();
            if (firstVisible >= 0 && firstVisible < items.size()) {
                for (int i = firstVisible; i < items.size(); i++) {
                    GalleryListItem item = items.get(i);
                    if (item.isMedia() && item.mediaIndex >= 0) {
                        anchorMediaIndex = item.mediaIndex;
                        break;
                    }
                }
            }
        }

        currentColumns = newColumns;
        if (galleryPreferences != null) {
            galleryPreferences.saveColumnCount(newColumns);
        }
        if (cachedMedia != null && !cachedMedia.isEmpty()) {
            List<GalleryListItem> activeLayout = layoutCache.get(currentColumns);
            if (activeLayout == null) {
                int sw = getResources().getDisplayMetrics().widthPixels;
                int sh = getResources().getDisplayMetrics().heightPixels;
                activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, shouldShowDateHeaders());
                layoutCache.put(currentColumns, activeLayout);
            }
            adapter.updateListFast(activeLayout);
            if (anchorMediaIndex >= 0 && layoutManager != null) {
                int newPos = adapter.getAdapterPositionForMediaIndex(anchorMediaIndex);
                if (newPos != -1) {
                    layoutManager.scrollToPositionWithOffset(newPos, 0);
                }
            }
        }
    }

    public int getCurrentPosition() {
        return clickedMediaIndex;
    }

    @Nullable
    public View getSharedView() {
        if (adapter == null || clickedMediaIndex == -1) return null;
        int pos = adapter.getAdapterPositionForMediaIndex(clickedMediaIndex);
        if (pos != -1) {
            RecyclerView.ViewHolder h = recyclerView.findViewHolderForAdapterPosition(pos);
            if (h instanceof GalleryViewAdapter.MediaViewHolder) return ((GalleryViewAdapter.MediaViewHolder) h).imageView;
        }
        return null;
    }

    public void handleReenter(int mediaIdx) {
        if (!isAdded() || !(getActivity() instanceof AppCompatActivity)) return;
        this.clickedMediaIndex = mediaIdx;
        GridTransitionHelper.handleReenter(
                (AppCompatActivity) requireActivity(),
                mediaIdx,
                ALBUM_ID,
                cachedMedia,
                currentColumns,
                shouldShowDateHeaders(),
                layoutCache,
                adapter,
                recyclerView,
                () -> { if (pinchZoomHelper != null) pinchZoomHelper.clearFocalPunch(); }
        );
    }

    private boolean shouldShowDateHeaders() {
        return galleryPreferences != null
                ? galleryPreferences.shouldShowDateHeaders()
                : GalleryPreferences.DEFAULT_SHOW_DATE_HEADERS;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!isSelectionActive() && SharedMediaPool.getMediaVersion() != lastLoadedVersion) {
            reloadMedia();
        }
        if (galleryPreferences != null) {
            int preferredColumns = galleryPreferences.getColumnCount();
            boolean showHeaders = shouldShowDateHeaders();
            boolean columnsChanged = preferredColumns != currentColumns;
            boolean headersChanged = showHeaders != lastShowHeaders;
            if (columnsChanged || headersChanged) {
                currentColumns = preferredColumns;
                lastShowHeaders = showHeaders;
                if (headersChanged) {
                    layoutCache.clear();
                }
                if (adapter != null && !cachedMedia.isEmpty()) {
                    List<GalleryListItem> activeLayout = layoutCache.get(currentColumns);
                    if (activeLayout == null) {
                        int sw = getResources().getDisplayMetrics().widthPixels;
                        int sh = getResources().getDisplayMetrics().heightPixels;
                        activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, showHeaders);
                        layoutCache.put(currentColumns, activeLayout);
                    }
                    adapter.updateListFast(activeLayout);
                    if (headersChanged && executorService != null && !executorService.isShutdown()) {
                        int sw = getResources().getDisplayMetrics().widthPixels;
                        int sh = getResources().getDisplayMetrics().heightPixels;
                        executorService.execute(() -> {
                            for (int cols : GalleryPreferences.COLUMN_MODES) {
                                if (!layoutCache.containsKey(cols)) {
                                    layoutCache.put(cols, SmartLayoutEngine.process(cachedMedia, cols, sw, sh, showHeaders));
                                }
                            }
                        });
                    }
                }
            }
        }
    }

    @Override
    public void onStop() {
        super.onStop();
        if (pinchZoomHelper != null) pinchZoomHelper.clearFocalPunch();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        mainHandler.removeCallbacks(debouncedReloadRunnable);
        if (mediaStoreObserver != null && getContext() != null) {
            getContext().getContentResolver().unregisterContentObserver(mediaStoreObserver);
            mediaStoreObserver = null;
        }
        if (getActivity() != null) {
            getActivity().setExitSharedElementCallback((SharedElementCallback) null);
        }
        if (executorService != null) {
            executorService.shutdownNow();
        }
        if (pinchZoomHelper != null) {
            pinchZoomHelper.release();
        }
    }

    // ==========================================
    // FIX: Memory management for the keyed pool
    // ==========================================
    private void registerMediaStoreObserver() {
        if (mediaStoreObserver != null || getContext() == null) return;
        mediaStoreObserver = new android.database.ContentObserver(mainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                SharedMediaPool.notifyMediaChanged();
                if (isResumed()) {
                    mainHandler.removeCallbacks(debouncedReloadRunnable);
                    mainHandler.postDelayed(debouncedReloadRunnable, 350);
                }
            }
        };
        android.content.ContentResolver cr = requireContext().getContentResolver();
        cr.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
        cr.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
    }

    public void reloadMedia() {
        View root = getView();
        if (root != null) {
            loadMedia(root.findViewById(R.id.progressBar));
        }
    }

    private void setupOptionsMenu() {
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menuInflater.inflate(R.menu.menu_all_fragment, menu);
            }

            @Override
            public void onPrepareMenu(@NonNull Menu menu) {
                MenuItem selectItem = menu.findItem(R.id.action_select);
                if (selectItem != null) {
                    selectItem.setVisible(!isHidden() && isVisible() && cachedMedia != null && !cachedMedia.isEmpty());
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
                if (menuItem.getItemId() == R.id.action_select && adapter != null) {
                    adapter.enterSelectionMode(null);
                    if (!isSelectionActive() && getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).startSelectionMode("0 Selected", selectionToolbarCallbacks);
                    }
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (isAdded()) {
            requireActivity().invalidateMenu();
        }
    }

    private void removeItemsFromUI(List<Uri> urisToRemove) {
        if (urisToRemove == null || urisToRemove.isEmpty() || adapter == null) return;
        cachedMedia.removeIf(item -> urisToRemove.contains(item.getUri()));
        executorService.execute(() -> {
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, shouldShowDateHeaders());
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                layoutCache.clear();
                layoutCache.put(currentColumns, activeLayout);
                adapter.updateList(activeLayout);
                SharedMediaPool.getPool(ALBUM_ID).clear();
                SharedMediaPool.getPool(ALBUM_ID).addAll(cachedMedia);
                if (isAdded()) requireActivity().invalidateMenu();
            });
        });
    }

    private boolean isSelectionActive() {
        return getActivity() instanceof MainActivity && ((MainActivity) getActivity()).isSelectionModeActive();
    }

    private void finishSelection() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).finishSelectionMode();
        }
    }

    private void deleteOriginalsLegacy(List<Uri> urisToDelete) {
        executorService.execute(() -> {
            List<Uri> deleted = new ArrayList<>();
            for (Uri uri : urisToDelete) {
                try {
                    if (requireContext().getContentResolver().delete(uri, null, null) > 0) {
                        deleted.add(uri);
                    }
                } catch (Exception ignored) {}
            }
            if (isAdded()) {
                requireActivity().runOnUiThread(() -> {
                    removeItemsFromUI(deleted);
                    finishSelection();
                    SharedMediaPool.notifyMediaChanged();
                });
            }
        });
    }

    private void startMediaTransfer(List<GalleryMediaItem> items, boolean isMove) {
        if (!isAdded()) return;
        MediaTransferManager transferManager = new MediaTransferManager(requireActivity(), executorService);
        transferManager.startTransfer(items, isMove, new MediaTransferManager.TransferCallback() {
            @Override
            public void onTransferComplete() {
                finishSelection();
                SharedMediaPool.notifyMediaChanged();
            }

            @Override
            public void onTransferFailed(String error) {}

            @Override
            public void onRequiresDeletion(List<Uri> urisToDelete) {
                if (!isAdded()) return;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pendingActionUris = new ArrayList<>(urisToDelete);
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(
                            requireContext().getContentResolver(), urisToDelete);
                    mediaActionLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    deleteOriginalsLegacy(urisToDelete);
                }
            }
        });
    }

    private final MainActivity.SelectionToolbarCallbacks selectionToolbarCallbacks =
            new MainActivity.SelectionToolbarCallbacks() {
                @Override
                public void onConfigureMenu(Menu menu) {
                    // All batch actions in menu_gallery_activity_action_mode are supported in Recents.
                }

                @Override
                public boolean onMenuItemClicked(MenuItem item) {
                    if (adapter == null) return false;
                    int itemId = item.getItemId();
                    if (itemId == R.id.action_select_all) {
                        adapter.selectAll();
                        return true;
                    }
                    if (adapter.getSelectedItems().isEmpty()) return true;

                    List<Uri> selectedUris = new ArrayList<>(adapter.getSelectedItems());
                    List<GalleryMediaItem> selectedItems = BatchMediaHelper.resolveSelectedMedia(selectedUris, cachedMedia);
                    if (itemId == R.id.action_share) {
                        MediaShareUtils.shareMedia(requireContext(), selectedUris);
                        finishSelection();
                        return true;
                    } else if (itemId == R.id.action_favourite) {
                        BatchMediaHelper.applyBatchFavorites(
                                requireActivity(),
                                executorService,
                                selectedItems,
                                selectedUris,
                                true,
                                favoriteLauncher,
                                () -> {
                                    finishSelection();
                                    SharedMediaPool.notifyMediaChanged();
                                }
                        );
                        return true;
                    } else if (itemId == R.id.action_move_to_vault) {
                        BatchMediaHelper.prepareVaultBatch(
                                requireActivity(),
                                executorService,
                                selectedItems,
                                (copiedVaultItems, urisToDelete) -> {
                                    if (!isAdded()) return;
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        pendingVaultItems.clear();
                                        pendingVaultItems.addAll(copiedVaultItems);
                                        pendingActionUris = new ArrayList<>(urisToDelete);
                                        PendingIntent deleteRequest = MediaStore.createDeleteRequest(
                                                requireContext().getContentResolver(), urisToDelete);
                                        mediaActionLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                                    } else {
                                        BatchMediaHelper.commitVaultItems(requireActivity(), executorService, copiedVaultItems);
                                        deleteOriginalsLegacy(urisToDelete);
                                    }
                                }
                        );
                        return true;
                    } else if (itemId == R.id.action_copy_to_folder) {
                        startMediaTransfer(selectedItems, false);
                        return true;
                    } else if (itemId == R.id.action_move_to_folder) {
                        startMediaTransfer(selectedItems, true);
                        return true;
                    } else if (itemId == R.id.action_trash) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            pendingActionUris = selectedUris;
                            PendingIntent req = MediaStore.createTrashRequest(requireContext().getContentResolver(), selectedUris, true);
                            mediaActionLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
                        } else {
                            Toast.makeText(requireContext(), "Open an album to move items to trash on this Android version", Toast.LENGTH_SHORT).show();
                        }
                        return true;
                    } else if (itemId == R.id.action_delete_from_device) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            pendingActionUris = selectedUris;
                            PendingIntent req = MediaStore.createDeleteRequest(requireContext().getContentResolver(), selectedUris);
                            mediaActionLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
                        } else {
                            deleteOriginalsLegacy(selectedUris);
                        }
                        return true;
                    }
                    return false;
                }

                @Override
                public void onSelectionClosed() {
                    if (adapter != null) adapter.exitSelectionMode();
                }
            };

    @Override
    public void onDestroy() {
        super.onDestroy();
        // Drop the pool from memory when the fragment is destroyed
        SharedMediaPool.clearPool(ALBUM_ID);
    }

}