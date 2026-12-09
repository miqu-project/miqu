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

            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy == 0 || GridFastScroller.isFastScrolling(rv)) return;
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (!(lm instanceof GridLayoutManager)) return;

                GridLayoutManager glm = (GridLayoutManager) lm;
                List<GalleryListItem> items = adapter.getItemList();
                if (items.isEmpty()) return;

                int start;
                int end;
                if (dy > 0) {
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

                if (start == lastPreloadStart && end == lastPreloadEnd) return;
                lastPreloadStart = start;
                lastPreloadEnd = end;

                RequestManager glide = Glide.with(rv);
                for (int i = start; i < end; i++) {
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
