package com.miqu.android.gallery.galleryview;

import android.os.Handler;
import android.os.Looper;
import android.util.LongSparseArray;
import android.view.View;
import android.view.animation.PathInterpolator;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Resolves a compact Google Photos-style dynamic date label (e.g. "Today", "Yesterday",
 * "Mon, 14 Dec", "14 Dec 2024") as the user scrolls a {@link RecyclerView} backed by
 * {@link GalleryViewAdapter}, and notifies a floating pill controller when to show or hide.
 */
public final class FloatingDatePillHelper {

    public interface Callback {
        void onDateChanged(@NonNull String label);
        void onVisibilityChanged(boolean visible);
    }

    public interface ModeProvider {
        boolean isMonthMode();
    }

    private static final long HIDE_DELAY_MS = 1400L;

    private final RecyclerView recyclerView;
    private final GalleryViewAdapter adapter;
    private final ModeProvider modeProvider;
    private final Callback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final SimpleDateFormat sameYearFmt = new SimpleDateFormat("EEE, d MMM", Locale.getDefault());
    private final SimpleDateFormat otherYearFmt = new SimpleDateFormat("d MMM yyyy", Locale.getDefault());
    private final SimpleDateFormat monthSameYearFmt = new SimpleDateFormat("MMMM", Locale.getDefault());
    private final SimpleDateFormat monthOtherYearFmt = new SimpleDateFormat("MMM yyyy", Locale.getDefault());
    private final Calendar workCal = Calendar.getInstance();
    private final Date workDate = new Date();
    private final LongSparseArray<String> dayCache = new LongSparseArray<>();
    private final LongSparseArray<String> monthCache = new LongSparseArray<>();

    private int currentYear;
    private int todayDayOfYear;
    private int yesterdayYear;
    private int yesterdayDayOfYear;
    private long lastCalendarRefreshMs = 0L;

    private int lastFirstPos = -1;
    private String lastLabel = "";
    private boolean lastIsMonthMode = false;
    private boolean isShowing = false;

    private final Runnable hideRunnable;

    public static void animatePill(@NonNull View container, boolean visible) {
        float offsetPx = 16 * container.getResources().getDisplayMetrics().density;
        container.animate().cancel();
        if (visible) {
            if (container.getVisibility() != View.VISIBLE) {
                container.setTranslationY(-offsetPx);
                container.setAlpha(0f);
                container.setVisibility(View.VISIBLE);
            }
            container.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(180)
                    .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                    .start();
        } else {
            container.animate()
                    .translationY(-offsetPx)
                    .alpha(0f)
                    .setDuration(150)
                    .setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f))
                    .withEndAction(() -> {
                        container.setVisibility(View.GONE);
                        container.setTranslationY(0f);
                        container.setAlpha(1f);
                    })
                    .start();
        }
    }

    public static void attach(@NonNull RecyclerView recyclerView,
                              @NonNull GalleryViewAdapter adapter,
                              ModeProvider modeProvider,
                              @NonNull Callback callback) {
        new FloatingDatePillHelper(recyclerView, adapter, modeProvider, callback).install();
    }

    private FloatingDatePillHelper(@NonNull RecyclerView recyclerView,
                                   @NonNull GalleryViewAdapter adapter,
                                   ModeProvider modeProvider,
                                   @NonNull Callback callback) {
        this.recyclerView = recyclerView;
        this.adapter = adapter;
        this.modeProvider = modeProvider;
        this.callback = callback;
        this.hideRunnable = () -> {
            if (isShowing) {
                isShowing = false;
                this.callback.onVisibilityChanged(false);
            }
        };
        refreshTodayBounds();
    }

    private void refreshTodayBounds() {
        long now = System.currentTimeMillis();
        if (now - lastCalendarRefreshMs < 60_000L) return;
        lastCalendarRefreshMs = now;
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        currentYear = cal.get(Calendar.YEAR);
        todayDayOfYear = cal.get(Calendar.DAY_OF_YEAR);
        cal.add(Calendar.DAY_OF_YEAR, -1);
        yesterdayYear = cal.get(Calendar.YEAR);
        yesterdayDayOfYear = cal.get(Calendar.DAY_OF_YEAR);
        dayCache.clear();
        monthCache.clear();
    }

    private void install() {
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    scheduleHide();
                } else {
                    handler.removeCallbacks(hideRunnable);
                }
            }

            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy == 0) return;
                if (GridFastScroller.isFastScrolling(rv)) {
                    handler.removeCallbacks(hideRunnable);
                    if (isShowing) {
                        isShowing = false;
                        callback.onVisibilityChanged(false);
                    }
                    return;
                }
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (lm instanceof GridLayoutManager) {
                    GridLayoutManager glm = (GridLayoutManager) lm;
                    int firstVisible = glm.findFirstVisibleItemPosition();
                    if (firstVisible == RecyclerView.NO_POSITION) return;
                    if (firstVisible == 0) {
                        android.view.View firstChild = glm.findViewByPosition(0);
                        if (firstChild == null || firstChild.getTop() >= rv.getPaddingTop() - 8) {
                            handler.removeCallbacks(hideRunnable);
                            if (isShowing) {
                                isShowing = false;
                                callback.onVisibilityChanged(false);
                            }
                            return;
                        }
                    }
                }

                String label = resolveTopLabel();
                if (label.isEmpty()) return;
                if (!label.equals(lastLabel)) {
                    lastLabel = label;
                    callback.onDateChanged(label);
                }
                handler.removeCallbacks(hideRunnable);
                if (!isShowing) {
                    isShowing = true;
                    callback.onVisibilityChanged(true);
                }
            }
        });
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideRunnable);
        if (isShowing) {
            handler.postDelayed(hideRunnable, HIDE_DELAY_MS);
        }
    }

    private String resolveTopLabel() {
        List<GalleryListItem> items = adapter.getItemList();
        if (items.isEmpty()) return "";
        RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
        if (!(lm instanceof GridLayoutManager)) return "";
        int pos = ((GridLayoutManager) lm).findFirstVisibleItemPosition();
        if (pos == RecyclerView.NO_POSITION || pos < 0 || pos >= items.size()) return "";

        boolean monthMode = modeProvider != null && modeProvider.isMonthMode();
        if (monthMode != lastIsMonthMode) {
            lastIsMonthMode = monthMode;
            lastFirstPos = -1;
            lastLabel = "";
        }
        if (pos == lastFirstPos && !lastLabel.isEmpty()) return lastLabel;
        lastFirstPos = pos;

        for (int i = pos; i < items.size() && i < pos + 12; i++) {
            GalleryListItem item = items.get(i);
            if (item.isMedia() && item.media != null) {
                long ms = item.media.getBestDateMillis();
                if (ms > 0) return monthMode ? formatMonthCached(ms) : formatDateCached(ms);
            } else if (item.title != null && !item.title.isEmpty()) {
                return item.title;
            }
        }
        return lastLabel;
    }

    private String formatMonthCached(long millis) {
        refreshTodayBounds();
        workCal.setTimeInMillis(millis);
        int year = workCal.get(Calendar.YEAR);
        int month = workCal.get(Calendar.MONTH);
        long localMonthKey = year * 100L + month;
        String cached = monthCache.get(localMonthKey);
        if (cached != null) return cached;

        workDate.setTime(millis);
        String formatted = (year == currentYear)
                ? monthSameYearFmt.format(workDate)
                : monthOtherYearFmt.format(workDate);

        if (monthCache.size() > 128) monthCache.clear();
        monthCache.put(localMonthKey, formatted);
        return formatted;
    }

    private String formatDateCached(long millis) {
        refreshTodayBounds();
        workCal.setTimeInMillis(millis);
        int year = workCal.get(Calendar.YEAR);
        int dayOfYear = workCal.get(Calendar.DAY_OF_YEAR);
        long localDayKey = year * 1000L + dayOfYear;
        String cached = dayCache.get(localDayKey);
        if (cached != null) return cached;

        String formatted;
        if (year == currentYear && dayOfYear == todayDayOfYear) {
            formatted = "Today";
        } else if (year == yesterdayYear && dayOfYear == yesterdayDayOfYear) {
            formatted = "Yesterday";
        } else if (year == currentYear) {
            workDate.setTime(millis);
            formatted = sameYearFmt.format(workDate);
        } else {
            workDate.setTime(millis);
            formatted = otherYearFmt.format(workDate);
        }

        if (dayCache.size() > 512) dayCache.clear();
        dayCache.put(localDayKey, formatted);
        return formatted;
    }
}
