package com.miqu.android.gallery.utils;

import android.os.Handler;
import android.os.Looper;
import androidx.viewpager2.widget.ViewPager2;

public class SlideshowManager {

    private static final int DEFAULT_INTERVAL_MS = 3000; // 3 seconds per slide
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isPlaying = false;

    private final ViewPager2 viewPager;
    private final SlideshowListener listener;

    public interface SlideshowListener {
        void onSlideshowStateChanged(boolean isPlaying);
    }

    public SlideshowManager(ViewPager2 viewPager, SlideshowListener listener) {
        this.viewPager = viewPager;
        this.listener = listener;
    }

    private final Runnable slideshowRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isPlaying || viewPager == null || viewPager.getAdapter() == null) return;

            int currentPos = viewPager.getCurrentItem();
            int itemCount = viewPager.getAdapter().getItemCount();

            if (currentPos < itemCount - 1) {
                // Advance to the next slide smoothly
                viewPager.setCurrentItem(currentPos + 1, true);
                handler.postDelayed(this, DEFAULT_INTERVAL_MS);
            } else {
                // Reached the end, stop the slideshow
                stop();
            }
        }
    };

    public void start() {
        if (viewPager == null || viewPager.getAdapter() == null || viewPager.getAdapter().getItemCount() == 0) {
            return;
        }
        if (isPlaying) return; // Prevent multiple triggers

        isPlaying = true;
        if (listener != null) {
            listener.onSlideshowStateChanged(true);
        }

        handler.postDelayed(slideshowRunnable, DEFAULT_INTERVAL_MS);
    }

    public void stop() {
        if (!isPlaying) return;

        isPlaying = false;
        handler.removeCallbacks(slideshowRunnable);

        if (listener != null) {
            listener.onSlideshowStateChanged(false);
        }
    }

    public boolean isPlaying() {
        return isPlaying;
    }
}