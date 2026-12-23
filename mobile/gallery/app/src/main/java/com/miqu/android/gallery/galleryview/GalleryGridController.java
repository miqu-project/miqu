package com.miqu.android.gallery.galleryview;

import android.content.ContentResolver;
import android.content.Intent;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityOptionsCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.medialoader.MediaLoader;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.miqu.android.gallery.viewers.ViewerActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * Shared media grid controller used by both {@code RecentsFragment} and {@link GalleryActivity}.
 * Centralizes RecyclerView/pool setup, adapter wiring, pinch-to-zoom, DiffUtil loading,
 * background layout pre-warming, MediaStore observation, shared-element transitions, and
 * column/header preference sync.
 */
public final class GalleryGridController {

    private static final int TOTAL_SPANS = 60;
    private static final int MIN_COLUMNS = GalleryPreferences.MODE_COMFORTABLE;
    private static final int MAX_COLUMNS = GalleryPreferences.MODE_MONTH;

    public interface Host {
        boolean shouldShowDateHeaders();
        boolean isSelectionActive();
        default boolean isBusy() { return false; }
        boolean isResumedForObserver();
        void onSelectionChanged(int selectedCount);
        void onMediaLoaded(boolean isEmpty);
        void onMediaRemoved(boolean isEmpty);
    }

    private final AppCompatActivity activity;
    private final RecyclerView recyclerView;
    private final ImageView zoomOverlayInitial;
    private final String albumId;
    private final ExecutorService executorService;
    private final Host host;

    private final GalleryPreferences galleryPreferences;
    private final GridLayoutManager layoutManager;
    private final GalleryViewAdapter adapter;
    private final GridPinchZoomHelper pinchZoomHelper;

    private int currentColumns;
    private boolean lastShowHeaders;
    private int clickedMediaIndex = -1;
    private long lastLoadedVersion = -1;
    private boolean isTransitioning = false;
    private boolean isReleased = false;
    private final Runnable clearTransitioningRunnable = () -> isTransitioning = false;

    private volatile List<GalleryMediaItem> cachedMedia = new ArrayList<>();
    private final Map<Integer, List<GalleryListItem>> layoutCache = new ConcurrentHashMap<>();
    private Future<?> currentLoadTask;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ContentObserver mediaStoreObserver;
    private Runnable debouncedReloadRunnable;
    @Nullable private View lastProgressBar;

    public GalleryGridController(@NonNull AppCompatActivity activity,
                                 @NonNull RecyclerView recyclerView,
                                 @Nullable ImageView zoomOverlayInitial,
                                 @NonNull String albumId,
                                 @NonNull ExecutorService executorService,
                                 @NonNull Host host) {
        this.activity = activity;
        this.recyclerView = recyclerView;
        this.zoomOverlayInitial = zoomOverlayInitial;
        this.albumId = albumId;
        this.executorService = executorService;
        this.host = host;

        this.galleryPreferences = new GalleryPreferences(activity);
        this.currentColumns = galleryPreferences.getColumnCount();
        this.lastShowHeaders = host.shouldShowDateHeaders();

        recyclerView.setItemAnimator(null);
        recyclerView.setHasFixedSize(true);
        recyclerView.setItemViewCacheSize(20);

        RecyclerView.RecycledViewPool pool = new RecyclerView.RecycledViewPool();
        pool.setMaxRecycledViews(GalleryListItem.TYPE_MEDIA, 80);
        pool.setMaxRecycledViews(GalleryListItem.TYPE_DATE, 20);
        pool.setMaxRecycledViews(GalleryListItem.TYPE_MONTH, 10);
        recyclerView.setRecycledViewPool(pool);

        this.layoutManager = new GridLayoutManager(activity, TOTAL_SPANS);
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

        this.adapter = new GalleryViewAdapter(activity, new ArrayList<>(),
                (item, adapterPos, mediaIdx, imageView, transName) -> {
                    if (isTransitioning) return;
                    isTransitioning = true;
                    clickedMediaIndex = mediaIdx;

                    Intent intent = new Intent(activity, ViewerActivity.class);
                    intent.putExtra("clicked_position", mediaIdx);
                    intent.putExtra("clicked_id", item.id);
                    intent.putExtra("album_id", albumId);

                    activity.startActivity(intent, ActivityOptionsCompat
                            .makeSceneTransitionAnimation(activity, imageView, transName)
                            .toBundle());
                    recyclerView.removeCallbacks(clearTransitioningRunnable);
                    recyclerView.postDelayed(clearTransitioningRunnable, 1000);
                },
                host::onSelectionChanged);

        recyclerView.setAdapter(adapter);
        GridPreloadHelper.attach(recyclerView, adapter);
        GridFastScroller.attach(recyclerView, adapter);

        this.pinchZoomHelper = new GridPinchZoomHelper(
                activity, recyclerView, layoutManager, adapter, zoomOverlayInitial,
                galleryPreferences, new GridPinchZoomHelper.Host() {
                    @Override public int getCurrentColumns() { return currentColumns; }
                    @Override public void setCurrentColumns(int columns) { currentColumns = columns; }
                    @Override public boolean shouldShowHeaders() { return host.shouldShowDateHeaders(); }
                    @Override public List<GalleryMediaItem> getCachedMedia() { return cachedMedia; }
                    @Override public Map<Integer, List<GalleryListItem>> getLayoutCache() { return layoutCache; }
                    @Override public void onFocalPunchLaunch(int mediaIndex, long mediaId, @NonNull ImageView focalPunchView) {
                        if (isTransitioning) return;
                        isTransitioning = true;
                        clickedMediaIndex = mediaIndex;
                        Intent intent = new Intent(activity, ViewerActivity.class);
                        intent.putExtra("clicked_position", mediaIndex);
                        intent.putExtra("clicked_id", mediaId);
                        intent.putExtra("album_id", albumId);
                        activity.startActivity(intent, ActivityOptionsCompat
                                .makeSceneTransitionAnimation(activity, focalPunchView, "media_" + mediaIndex)
                                .toBundle());
                        recyclerView.removeCallbacks(clearTransitioningRunnable);
                        recyclerView.postDelayed(clearTransitioningRunnable, 500);
                    }
                }, MIN_COLUMNS, MAX_COLUMNS);
        this.pinchZoomHelper.attach();
    }

    @NonNull public GalleryViewAdapter getAdapter() { return adapter; }
    @NonNull public GridLayoutManager getLayoutManager() { return layoutManager; }
    @NonNull public List<GalleryMediaItem> getCachedMedia() { return cachedMedia; }
    @NonNull public Map<Integer, List<GalleryListItem>> getLayoutCache() { return layoutCache; }
    public int getCurrentColumns() { return currentColumns; }
    public int getClickedMediaIndex() { return clickedMediaIndex; }

    public void attachDatePill(@NonNull FloatingDatePillHelper.Callback callback) {
        FloatingDatePillHelper.attach(
                recyclerView,
                adapter,
                () -> currentColumns >= GalleryPreferences.MODE_MONTH,
                callback);
    }

    public void setColumnCount(int newColumns) {
        if (currentColumns == newColumns) return;

        int anchorMediaIndex = -1;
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

        currentColumns = newColumns;
        galleryPreferences.saveColumnCount(newColumns);

        if (cachedMedia != null && !cachedMedia.isEmpty()) {
            List<GalleryListItem> activeLayout = layoutCache.get(currentColumns);
            if (activeLayout == null) {
                int sw = activity.getResources().getDisplayMetrics().widthPixels;
                int sh = activity.getResources().getDisplayMetrics().heightPixels;
                activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, host.shouldShowDateHeaders());
                layoutCache.put(currentColumns, activeLayout);
            }
            adapter.updateListFast(activeLayout);
            if (anchorMediaIndex >= 0) {
                int newPos = adapter.getAdapterPositionForMediaIndex(anchorMediaIndex);
                if (newPos != -1) {
                    layoutManager.scrollToPositionWithOffset(newPos, 0);
                }
            }
        }
    }

    public void loadMedia(@Nullable View progressBar) {
        if (isReleased) return;
        this.lastProgressBar = progressBar;
        lastLoadedVersion = SharedMediaPool.getMediaVersion();
        if (progressBar != null) progressBar.setVisibility(View.VISIBLE);
        if (currentLoadTask != null) currentLoadTask.cancel(true);
        final List<GalleryListItem> oldSnapshot = new ArrayList<>(adapter.getItemList());
        currentLoadTask = executorService.submit(() -> {
            final List<GalleryMediaItem> loaded = new MediaLoader().getMediaForAlbum(activity, albumId);

            int sw = activity.getResources().getDisplayMetrics().widthPixels;
            int sh = activity.getResources().getDisplayMetrics().heightPixels;
            boolean showHeaders = host.shouldShowDateHeaders();
            lastShowHeaders = showHeaders;

            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(loaded, currentColumns, sw, sh, showHeaders);

            final DiffUtil.DiffResult diffResult = oldSnapshot.isEmpty()
                    ? null
                    : DiffUtil.calculateDiff(new GalleryDiffCallback(oldSnapshot, activeLayout));

            if (!isReleased) {
                activity.runOnUiThread(() -> {
                    if (isReleased) return;
                    cachedMedia = new ArrayList<>(loaded);
                    ArrayList<GalleryMediaItem> albumPool = SharedMediaPool.getPool(albumId);
                    albumPool.clear();
                    albumPool.addAll(loaded);
                    layoutCache.clear();
                    layoutCache.put(currentColumns, activeLayout);
                    if (progressBar != null) progressBar.setVisibility(View.GONE);
                    if (diffResult != null) {
                        adapter.applyDiffResult(activeLayout, diffResult);
                    } else {
                        adapter.updateList(activeLayout);
                    }
                    host.onMediaLoaded(loaded.isEmpty());
                });
            }

            // Pre-warm remaining column layouts in background so first pinch-zoom is instant
            for (int cols : GalleryPreferences.COLUMN_MODES) {
                if (Thread.currentThread().isInterrupted() || isReleased) break;
                if (!layoutCache.containsKey(cols)) {
                    layoutCache.put(cols, SmartLayoutEngine.process(loaded, cols, sw, sh, showHeaders));
                }
            }
        });
    }

    public void reloadMedia(@Nullable View progressBar) {
        if (host.isSelectionActive() || host.isBusy()) return;
        loadMedia(progressBar != null ? progressBar : lastProgressBar);
    }

    public void onResume(@Nullable View progressBar) {
        if (isReleased) return;
        isTransitioning = false;
        recyclerView.removeCallbacks(clearTransitioningRunnable);
        if (!host.isSelectionActive() && !host.isBusy()
                && SharedMediaPool.getMediaVersion() != lastLoadedVersion) {
            reloadMedia(progressBar);
        }
        int preferredColumns = galleryPreferences.getColumnCount();
        boolean showHeaders = host.shouldShowDateHeaders();
        boolean columnsChanged = preferredColumns != currentColumns;
        boolean headersChanged = showHeaders != lastShowHeaders;
        if (columnsChanged || headersChanged) {
            currentColumns = preferredColumns;
            lastShowHeaders = showHeaders;
            if (headersChanged) {
                layoutCache.clear();
            }
            if (!cachedMedia.isEmpty()) {
                List<GalleryListItem> activeLayout = layoutCache.get(currentColumns);
                if (activeLayout == null) {
                    int sw = activity.getResources().getDisplayMetrics().widthPixels;
                    int sh = activity.getResources().getDisplayMetrics().heightPixels;
                    activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, showHeaders);
                    layoutCache.put(currentColumns, activeLayout);
                }
                adapter.updateListFast(activeLayout);
                if (headersChanged && !executorService.isShutdown()) {
                    int sw = activity.getResources().getDisplayMetrics().widthPixels;
                    int sh = activity.getResources().getDisplayMetrics().heightPixels;
                    executorService.execute(() -> {
                        for (int cols : GalleryPreferences.COLUMN_MODES) {
                            if (isReleased) break;
                            if (!layoutCache.containsKey(cols)) {
                                layoutCache.put(cols, SmartLayoutEngine.process(cachedMedia, cols, sw, sh, showHeaders));
                            }
                        }
                    });
                }
            }
        }
    }

    public void removeItemsFromUI(@Nullable List<Uri> urisToRemove) {
        if (isReleased || urisToRemove == null || urisToRemove.isEmpty()) return;
        if (currentLoadTask != null) currentLoadTask.cancel(true);
        cachedMedia.removeIf(item -> urisToRemove.contains(item.getUri()));
        final List<GalleryMediaItem> snapshot = new ArrayList<>(cachedMedia);
        ArrayList<GalleryMediaItem> pool = SharedMediaPool.getPool(albumId);
        pool.clear();
        pool.addAll(snapshot);

        executorService.execute(() -> {
            if (isReleased) return;
            boolean showHeaders = host.shouldShowDateHeaders();
            int sw = activity.getResources().getDisplayMetrics().widthPixels;
            int sh = activity.getResources().getDisplayMetrics().heightPixels;
            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(snapshot, currentColumns, sw, sh, showHeaders);
            activity.runOnUiThread(() -> {
                if (isReleased) return;
                layoutCache.clear();
                layoutCache.put(currentColumns, activeLayout);
                adapter.updateList(activeLayout);
                host.onMediaRemoved(cachedMedia.isEmpty());
            });
        });
    }

    public void clearAll() {
        cachedMedia.clear();
        layoutCache.clear();
        SharedMediaPool.getPool(albumId).clear();
        adapter.updateList(Collections.emptyList());
    }

    public void handleReenter(int mediaIdx) {
        isTransitioning = false;
        recyclerView.removeCallbacks(clearTransitioningRunnable);
        this.clickedMediaIndex = mediaIdx;
        GridTransitionHelper.handleReenter(
                activity,
                mediaIdx,
                albumId,
                cachedMedia,
                currentColumns,
                host.shouldShowDateHeaders(),
                layoutCache,
                adapter,
                recyclerView,
                pinchZoomHelper::clearFocalPunch);
    }

    public void mapExitSharedElements(List<String> names, Map<String, View> sharedElements) {
        GridTransitionHelper.mapExitSharedElements(
                clickedMediaIndex,
                pinchZoomHelper.getFocalPunchView(),
                adapter,
                recyclerView,
                names,
                sharedElements);
    }

    @Nullable
    public View getSharedView() {
        if (clickedMediaIndex == -1) return null;
        int pos = adapter.getAdapterPositionForMediaIndex(clickedMediaIndex);
        if (pos != -1) {
            RecyclerView.ViewHolder h = recyclerView.findViewHolderForAdapterPosition(pos);
            if (h instanceof GalleryViewAdapter.MediaViewHolder) {
                return ((GalleryViewAdapter.MediaViewHolder) h).imageView;
            }
        }
        return null;
    }

    public void registerMediaStoreObserver() {
        if (mediaStoreObserver != null) return;
        debouncedReloadRunnable = () -> reloadMedia(lastProgressBar);
        mediaStoreObserver = new ContentObserver(mainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                SharedMediaPool.notifyMediaChanged();
                if (host.isResumedForObserver()) {
                    mainHandler.removeCallbacks(debouncedReloadRunnable);
                    mainHandler.postDelayed(debouncedReloadRunnable, 350);
                }
            }
        };
        ContentResolver cr = activity.getContentResolver();
        cr.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
        cr.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
    }

    public void onStop() {
        pinchZoomHelper.clearFocalPunch();
    }

    public void release(boolean clearPool) {
        isReleased = true;
        if (debouncedReloadRunnable != null) {
            mainHandler.removeCallbacks(debouncedReloadRunnable);
        }
        if (currentLoadTask != null) {
            currentLoadTask.cancel(true);
        }
        if (mediaStoreObserver != null) {
            activity.getContentResolver().unregisterContentObserver(mediaStoreObserver);
            mediaStoreObserver = null;
        }
        pinchZoomHelper.release();
        if (clearPool) {
            SharedMediaPool.clearPool(albumId);
        }
    }
}
