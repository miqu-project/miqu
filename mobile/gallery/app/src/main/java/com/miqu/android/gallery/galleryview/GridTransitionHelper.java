package com.miqu.android.gallery.galleryview;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.utils.SharedMediaPool;

import java.util.List;
import java.util.Map;

/**
 * Shared element transition helper used by both {@link com.miqu.android.gallery.main.recents.RecentsFragment}
 * and {@link GalleryActivity} so grid-to-viewer entry, exit mapping, and re-enter scroll synchronization
 * behave identically.
 */
public final class GridTransitionHelper {

    private GridTransitionHelper() {}

    /**
     * Maps the exiting/returning shared element to either an active pinch overlay view
     * or the current {@link RecyclerView} item view for {@code clickedMediaIndex}.
     */
    public static void mapExitSharedElements(
            int clickedMediaIndex,
            @Nullable View focalPunchView,
            @Nullable GalleryViewAdapter adapter,
            @Nullable RecyclerView recyclerView,
            @NonNull List<String> names,
            @NonNull Map<String, View> sharedElements) {
        if (clickedMediaIndex == -1) return;

        String transitionName = "media_" + clickedMediaIndex;
        if (focalPunchView != null && focalPunchView.isAttachedToWindow()) {
            names.clear();
            names.add(transitionName);
            sharedElements.clear();
            sharedElements.put(transitionName, focalPunchView);
            return;
        }

        if (adapter == null || recyclerView == null) return;
        int adapterPos = adapter.getAdapterPositionForMediaIndex(clickedMediaIndex);
        if (adapterPos == -1) return;

        RecyclerView.ViewHolder holder = recyclerView.findViewHolderForAdapterPosition(adapterPos);
        if (holder instanceof GalleryViewAdapter.MediaViewHolder) {
            View sharedView = ((GalleryViewAdapter.MediaViewHolder) holder).imageView;
            names.clear();
            names.add(transitionName);
            sharedElements.clear();
            sharedElements.put(transitionName, sharedView);
        }
    }

    /**
     * Synchronizes the grid with any deletions from the viewer, scrolls to the returned media index,
     * and resumes the postponed shared element transition once the target view is laid out.
     */
    public static void handleReenter(
            @NonNull AppCompatActivity activity,
            int returnPosition,
            @NonNull String albumId,
            @NonNull List<GalleryMediaItem> cachedMedia,
            int currentColumns,
            boolean showHeaders,
            @NonNull Map<Integer, List<GalleryListItem>> layoutCache,
            @Nullable GalleryViewAdapter adapter,
            @Nullable RecyclerView recyclerView,
            @Nullable Runnable clearFocalPunch) {
        if (returnPosition == -1 || adapter == null || recyclerView == null) return;

        if (clearFocalPunch != null) clearFocalPunch.run();

        List<GalleryMediaItem> pool = SharedMediaPool.getPool(albumId);
        boolean listChanged = false;
        if (!cachedMedia.isEmpty() && pool.size() < cachedMedia.size()) {
            cachedMedia.clear();
            cachedMedia.addAll(pool);

            int sw = activity.getResources().getDisplayMetrics().widthPixels;
            int sh = activity.getResources().getDisplayMetrics().heightPixels;
            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(
                    cachedMedia, currentColumns, sw, sh, showHeaders);
            layoutCache.clear();
            layoutCache.put(currentColumns, activeLayout);
            adapter.updateListFast(activeLayout);
            listChanged = true;
        }

        int adapterPos = adapter.getAdapterPositionForMediaIndex(returnPosition);
        if (adapterPos == -1) return;

        if (!listChanged && isItemFullyVisible(recyclerView, adapterPos)) {
            return;
        }

        activity.supportPostponeEnterTransition();
        recyclerView.stopScroll();

        RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
        if (lm instanceof GridLayoutManager) {
            int visibleHeight = recyclerView.getHeight() - recyclerView.getPaddingTop() - recyclerView.getPaddingBottom();
            int offset = visibleHeight > 0 ? visibleHeight / 3 : 0;
            ((GridLayoutManager) lm).scrollToPositionWithOffset(adapterPos, offset);
        } else {
            recyclerView.scrollToPosition(adapterPos);
        }

        recyclerView.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                recyclerView.getViewTreeObserver().removeOnPreDrawListener(this);
                activity.supportStartPostponedEnterTransition();
                return true;
            }
        });
        recyclerView.invalidate();
    }

    private static boolean isItemFullyVisible(@NonNull RecyclerView recyclerView, int adapterPos) {
        RecyclerView.ViewHolder vh = recyclerView.findViewHolderForAdapterPosition(adapterPos);
        if (vh == null) return false;
        View itemView = vh.itemView;
        return itemView.getTop() >= 0 && itemView.getBottom() <= recyclerView.getHeight();
    }

    /**
     * Detaches a temporary pinch-zoom overlay view from its parent if still attached.
     */
    @Nullable
    public static View detachOverlayView(@Nullable View overlayView) {
        if (overlayView != null) {
            ViewGroup root = (ViewGroup) overlayView.getParent();
            if (root != null) root.removeView(overlayView);
        }
        return null;
    }
}
