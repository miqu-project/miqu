package com.miqu.android.gallery.galleryview;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.Priority;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.util.List;

/**
 * Pre-decodes upcoming grid thumbnails ahead of the viewport using the exact same Glide
 * cache key as {@link GalleryViewAdapter} so fast flings in 4/5-column grids stay smooth.
 */
public final class GridPreloadHelper {

    private static final int PRELOAD_AHEAD = 25;

    private GridPreloadHelper() {}

    public static void attach(@NonNull RecyclerView recyclerView, @NonNull GalleryViewAdapter adapter) {
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            private int lastPreloadStart = -1;
            private int lastPreloadEnd = -1;
            private boolean lastDirectionDown = true;

            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy == 0 || GridFastScroller.isFastScrolling(rv)) return;
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (!(lm instanceof GridLayoutManager)) return;

                GridLayoutManager glm = (GridLayoutManager) lm;
                List<GalleryListItem> items = adapter.getItemList();
                if (items.isEmpty()) return;

                boolean scrollingDown = dy > 0;
                int start;
                int end;
                if (scrollingDown) {
                    int lastVisible = glm.findLastVisibleItemPosition();
                    if (lastVisible == RecyclerView.NO_POSITION) return;
                    start = lastVisible + 1;
                    end = Math.min(items.size(), start + PRELOAD_AHEAD);
                } else {
                    int firstVisible = glm.findFirstVisibleItemPosition();
                    if (firstVisible == RecyclerView.NO_POSITION) return;
                    end = firstVisible;
                    start = Math.max(0, end - PRELOAD_AHEAD);
                }

                if (start >= end) return;
                if (scrollingDown == lastDirectionDown && start == lastPreloadStart && end == lastPreloadEnd) {
                    return;
                }

                // Only preload the newly entered slice to avoid re-submitting duplicate Glide requests every frame.
                int preloadStart = start;
                int preloadEnd = end;
                if (scrollingDown == lastDirectionDown && lastPreloadStart != -1 && lastPreloadEnd != -1) {
                    if (scrollingDown && start >= lastPreloadStart && start < lastPreloadEnd) {
                        preloadStart = lastPreloadEnd;
                    } else if (!scrollingDown && end <= lastPreloadEnd && end > lastPreloadStart) {
                        preloadEnd = lastPreloadStart;
                    }
                }

                lastDirectionDown = scrollingDown;
                lastPreloadStart = start;
                lastPreloadEnd = end;

                if (preloadStart >= preloadEnd) return;

                RequestManager glide = Glide.with(rv);
                for (int i = preloadStart; i < preloadEnd; i++) {
                    GalleryListItem item = items.get(i);
                    if (!item.isMedia() || item.targetWidth <= 0 || item.targetHeight <= 0) continue;
                    glide.load(item.media.getUri())
                            .override(item.targetWidth, item.targetHeight)
                            .centerCrop()
                            .format(DecodeFormat.PREFER_RGB_565)
                            .priority(Priority.LOW)
                            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                            .preload(item.targetWidth, item.targetHeight);
                }
            }
        });
    }
}
