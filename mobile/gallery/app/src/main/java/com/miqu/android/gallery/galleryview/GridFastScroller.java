package com.miqu.android.gallery.galleryview;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.LongSparseArray;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.android.material.color.MaterialColors;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;

/**
 * Lightweight Google Photos-style fast-scroller with an interactive right-edge thumb
 * and floating date pill, attached directly to a {@link RecyclerView} inside a {@link FrameLayout}.
 */
public class GridFastScroller extends View {

    private static final long HIDE_DELAY_MS = 1200L;
    private static final float TRACK_TOP_FRACTION = 0.18f;
    private static final float TRACK_BOTTOM_FRACTION = 0.84f;
    private static final WeakHashMap<RecyclerView, GridFastScroller> ATTACHED_SCROLLERS = new WeakHashMap<>();

    private final SimpleDateFormat monthYearFmt = new SimpleDateFormat("MMM yyyy", Locale.getDefault());
    private final Calendar labelCal = Calendar.getInstance();
    private final Date labelDate = new Date();
    private final LongSparseArray<String> monthYearCache = new LongSparseArray<>();
    private int lastResolvedPos = -1;
    private String lastResolvedLabel = "";
    private float cachedLabelWidth = 0f;
    private final float cachedTextHeight;
    private final float cachedTextCenterOffset;

    private final RecyclerView recyclerView;
    private final GalleryViewAdapter adapter;

    private final Paint thumbShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbActivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF thumbRect = new RectF();
    private final RectF thumbShadowRect = new RectF();
    private final RectF bubbleRect = new RectF();
    private final RectF bubbleShadowRect = new RectF();
    private final Path chevronPath = new Path();
    private final int iconIdleColor;
    private final int iconActiveColor;

    private final float density;
    private final float thumbWidth;
    private final float thumbHeight;
    private final float thumbMarginEnd;
    private final float touchTargetPadding;
    private final float touchSlop;
    private final float bubblePaddingH;
    private final float bubblePaddingV;
    private final float bubbleMarginEnd;

    private float thumbTop = 0f;
    private float currentAlpha = 0f;
    private float downY = 0f;
    private boolean hasMovedPastSlop = false;
    private boolean isDragging = false;
    private boolean glidePaused = false;
    private String currentLabel = "";

    private final Runnable hideRunnable = () -> animateAlpha(0f);

    public static void attach(@NonNull RecyclerView recyclerView, @NonNull GalleryViewAdapter adapter) {
        ViewParent parent = recyclerView.getParent();
        if (!(parent instanceof ViewGroup)) return;

        recyclerView.setVerticalScrollBarEnabled(false);
        GridFastScroller scroller = new GridFastScroller(recyclerView.getContext(), recyclerView, adapter);
        ATTACHED_SCROLLERS.put(recyclerView, scroller);
        ((ViewGroup) parent).addView(scroller, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public static boolean isFastScrolling(@NonNull RecyclerView recyclerView) {
        GridFastScroller scroller = ATTACHED_SCROLLERS.get(recyclerView);
        return scroller != null && scroller.isDragging;
    }

    private GridFastScroller(Context context, RecyclerView recyclerView, GalleryViewAdapter adapter) {
        super(context);
        this.recyclerView = recyclerView;
        this.adapter = adapter;
        this.density = context.getResources().getDisplayMetrics().density;

        this.thumbWidth = 38f * density;
        this.thumbHeight = 48f * density;
        this.thumbMarginEnd = 6f * density;
        this.touchTargetPadding = 6f * density;
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.bubblePaddingH = 14f * density;
        this.bubblePaddingV = 8f * density;
        this.bubbleMarginEnd = 14f * density;

        int surfaceColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHighest, 0xFF333333);
        int primaryColor = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0xFF6750A4);
        int onPrimaryColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, 0xFFFFFFFF);
        int primaryContainerColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFEADDFF);
        int onPrimaryContainerColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF21005D);
        int onSurfaceColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFFFFFFFF);

        this.iconIdleColor = onPrimaryContainerColor;
        this.iconActiveColor = onPrimaryColor;

        thumbShadowPaint.setColor(0x2E000000);
        thumbPaint.setColor(primaryContainerColor);
        thumbActivePaint.setColor(primaryColor);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeWidth(1.9f * density);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);

        bubbleShadowPaint.setColor(0x28000000);
        bubblePaint.setColor(surfaceColor);
        setAlpha(0f);

        textPaint.setColor(onSurfaceColor);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f,
                context.getResources().getDisplayMetrics()));
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        this.cachedTextHeight = fm.descent - fm.ascent;
        this.cachedTextCenterOffset = (fm.ascent + fm.descent) * 0.5f;

        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (isDragging || dy == 0) return;
                updateThumbFromScroll();
                showTemporarily();
            }
        });
    }

    private void showTemporarily() {
        removeCallbacks(hideRunnable);
        if (currentAlpha < 1f) {
            animateAlpha(1f);
        }
        postDelayed(hideRunnable, HIDE_DELAY_MS);
    }

    private void animateAlpha(float target) {
        currentAlpha = target;
        animate().alpha(target).setDuration(180).start();
    }

    private float getTrackTop() {
        int topPad = Math.max(getPaddingTop(), recyclerView.getPaddingTop());
        int bottomPad = Math.max(getPaddingBottom(), recyclerView.getPaddingBottom());
        float usableHeight = Math.max(0f, getHeight() - topPad - bottomPad);
        return topPad + usableHeight * TRACK_TOP_FRACTION;
    }

    private float getTrackBottom() {
        int topPad = Math.max(getPaddingTop(), recyclerView.getPaddingTop());
        int bottomPad = Math.max(getPaddingBottom(), recyclerView.getPaddingBottom());
        float usableHeight = Math.max(0f, getHeight() - topPad - bottomPad);
        return topPad + usableHeight * TRACK_BOTTOM_FRACTION;
    }

    private float getTrackRange() {
        return Math.max(1f, getTrackBottom() - getTrackTop() - thumbHeight);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(hideRunnable);
        if (glidePaused) {
            glidePaused = false;
            try {
                Glide.with(recyclerView).resumeRequests();
            } catch (IllegalArgumentException ignored) {}
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (h > 0 && !isDragging) {
            thumbTop = getTrackTop();
            updateThumbFromScroll();
        }
    }

    private void updateThumbFromScroll() {
        int range = recyclerView.computeVerticalScrollRange();
        int extent = recyclerView.computeVerticalScrollExtent();
        int offset = recyclerView.computeVerticalScrollOffset();
        int scrollable = range - extent;
        float trackTop = getTrackTop();
        if (scrollable <= 0 || getTrackBottom() - trackTop <= thumbHeight) {
            thumbTop = trackTop;
            return;
        }

        float fraction = Math.max(0f, Math.min(1f, (float) offset / scrollable));
        float newThumbTop = trackTop + fraction * getTrackRange();
        if (Math.abs(newThumbTop - thumbTop) >= 0.5f) {
            thumbTop = newThumbTop;
            invalidate();
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if ((currentAlpha <= 0.05f || getAlpha() < 0.25f) && !isDragging) return false;
        int itemCount = adapter.getItemCount();
        if (itemCount == 0 || getHeight() <= thumbHeight) return false;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float hitLeft = getWidth() - thumbMarginEnd - thumbWidth - touchTargetPadding;
                float hitTop = thumbTop - touchTargetPadding;
                float hitBottom = thumbTop + thumbHeight + touchTargetPadding;
                if (event.getX() >= hitLeft
                        && event.getY() >= hitTop
                        && event.getY() <= hitBottom) {
                    isDragging = true;
                    downY = event.getY();
                    hasMovedPastSlop = false;
                    removeCallbacks(hideRunnable);
                    animateAlpha(1f);
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                return false;
            }

            case MotionEvent.ACTION_MOVE:
                if (!isDragging) return false;
                if (!hasMovedPastSlop) {
                    if (Math.abs(event.getY() - downY) < touchSlop) {
                        return true;
                    }
                    hasMovedPastSlop = true;
                    if (!glidePaused) {
                        glidePaused = true;
                        Glide.with(recyclerView).pauseRequests();
                    }
                }
                scrollToTouchY(event.getY());
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!isDragging) return false;
                isDragging = false;
                hasMovedPastSlop = false;
                if (glidePaused) {
                    glidePaused = false;
                    Glide.with(recyclerView).resumeRequests();
                }
                getParent().requestDisallowInterceptTouchEvent(false);
                invalidate();
                postDelayed(hideRunnable, HIDE_DELAY_MS);
                return true;
        }
        return false;
    }

    private void scrollToTouchY(float y) {
        float trackTop = getTrackTop();
        float track = getTrackRange();
        float clampedTop = Math.max(trackTop, Math.min(trackTop + track, y - thumbHeight * 0.5f));
        thumbTop = clampedTop;
        float fraction = (clampedTop - trackTop) / track;

        List<GalleryListItem> items = adapter.getItemList();
        if (!items.isEmpty()) {
            int targetPos = Math.max(0, Math.min(items.size() - 1, Math.round(fraction * (items.size() - 1))));
            RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
            if (lm instanceof GridLayoutManager) {
                ((GridLayoutManager) lm).scrollToPositionWithOffset(targetPos, 0);
            } else {
                recyclerView.scrollToPosition(targetPos);
            }
            String newLabel = resolveDateLabel(items, targetPos);
            if (!newLabel.equals(currentLabel)) {
                boolean hadDifferentNonEmpty = !newLabel.isEmpty();
                currentLabel = newLabel;
                cachedLabelWidth = newLabel.isEmpty() ? 0f : textPaint.measureText(newLabel);
                if (hadDifferentNonEmpty) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
            }
        }
        invalidate();
    }

    private String resolveDateLabel(List<GalleryListItem> items, int pos) {
        if (pos == lastResolvedPos) {
            return lastResolvedLabel;
        }
        String label = "";
        GalleryListItem item = items.get(pos);
        if (item.isMedia() && item.media != null) {
            label = formatMonthYearCached(item.media.getBestDateMillis());
        } else if (item.title != null && !item.title.isEmpty()) {
            label = item.title;
        } else {
            for (int i = pos + 1; i < items.size(); i++) {
                GalleryListItem next = items.get(i);
                if (next.isMedia() && next.media != null) {
                    label = formatMonthYearCached(next.media.getBestDateMillis());
                    break;
                }
            }
        }
        lastResolvedPos = pos;
        lastResolvedLabel = label;
        return label;
    }

    private String formatMonthYearCached(long millis) {
        labelCal.setTimeInMillis(millis);
        long monthKey = labelCal.get(Calendar.YEAR) * 100L + labelCal.get(Calendar.MONTH);
        String cached = monthYearCache.get(monthKey);
        if (cached != null) return cached;
        labelDate.setTime(millis);
        String formatted = monthYearFmt.format(labelDate);
        if (monthYearCache.size() > 128) {
            monthYearCache.clear();
        }
        monthYearCache.put(monthKey, formatted);
        return formatted;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() == 0 || getHeight() == 0) return;

        float width = isDragging ? thumbWidth + 4f * density : thumbWidth;
        float right = getWidth() - thumbMarginEnd;
        float left = right - width;
        thumbRect.set(left, thumbTop, right, thumbTop + thumbHeight);
        float radius = width * 0.5f;

        thumbShadowRect.set(thumbRect.left, thumbRect.top + 2f * density, thumbRect.right, thumbRect.bottom + 2f * density);
        canvas.drawRoundRect(thumbShadowRect, radius, radius, thumbShadowPaint);
        canvas.drawRoundRect(thumbRect, radius, radius, isDragging ? thumbActivePaint : thumbPaint);

        // Draw crisp up/down chevrons inside the holdable pill handle
        float cx = thumbRect.centerX();
        float cy = thumbRect.centerY();
        float halfSpan = 4.2f * density;
        float chevronOffset = 4.5f * density;
        float chevronDepth = 3.2f * density;

        chevronPath.reset();
        // Up chevron
        chevronPath.moveTo(cx - halfSpan, cy - chevronOffset + chevronDepth * 0.5f);
        chevronPath.lineTo(cx, cy - chevronOffset - chevronDepth * 0.5f);
        chevronPath.lineTo(cx + halfSpan, cy - chevronOffset + chevronDepth * 0.5f);
        // Down chevron
        chevronPath.moveTo(cx - halfSpan, cy + chevronOffset - chevronDepth * 0.5f);
        chevronPath.lineTo(cx, cy + chevronOffset + chevronDepth * 0.5f);
        chevronPath.lineTo(cx + halfSpan, cy + chevronOffset - chevronDepth * 0.5f);

        iconPaint.setColor(isDragging ? iconActiveColor : iconIdleColor);
        canvas.drawPath(chevronPath, iconPaint);

        if (isDragging && !currentLabel.isEmpty()) {
            float bWidth = cachedLabelWidth + bubblePaddingH * 2f;
            float bHeight = cachedTextHeight + bubblePaddingV * 2f;

            float bRight = left - bubbleMarginEnd;
            float bCenterY = thumbRect.centerY();
            float bTop = Math.max(getTrackTop(),
                    Math.min(getTrackBottom() - bHeight, bCenterY - bHeight * 0.5f));
            bubbleRect.set(bRight - bWidth, bTop, bRight, bTop + bHeight);

            float bRadius = bHeight * 0.5f;
            bubbleShadowRect.set(bubbleRect.left, bubbleRect.top + 2f * density, bubbleRect.right, bubbleRect.bottom + 2f * density);
            canvas.drawRoundRect(bubbleShadowRect, bRadius, bRadius, bubbleShadowPaint);
            canvas.drawRoundRect(bubbleRect, bRadius, bRadius, bubblePaint);

            float textY = bubbleRect.centerY() - cachedTextCenterOffset;
            canvas.drawText(currentLabel, bubbleRect.left + bubblePaddingH, textY, textPaint);
        }
    }
}
