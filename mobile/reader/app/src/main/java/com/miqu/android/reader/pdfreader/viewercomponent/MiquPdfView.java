package com.miqu.android.reader.pdfreader.viewercomponent;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.reader.pdf.MiquPdfDocument;
import com.miqu.android.reader.pdfreader.dataclass.Matches;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Custom PDF viewport backed directly by the shared C++20 miqupdf core (PDFium).
 * Supports continuous vertical scroll, single-page horizontal swipe with snap,
 * pinch/double-tap zoom, fling scrolling, async LRU page caching, clickable links,
 * search highlight overlays, long-press word selection, night mode, and an
 * interactive page scroll handle thumb.
 */
public class MiquPdfView extends View {

    public interface OnLinkClickListener {
        void onLinkClick(MiquPdfDocument.Link link);
    }

    public interface OnTapListener {
        void onSingleTap();
    }

    public interface OnPageChangedListener {
        void onPageChanged(int pageIndex, int totalPages);
    }

    public interface OnScrollHandleClickListener {
        void onScrollHandleClick();
    }

    public interface OnTextSelectedListener {
        void onTextSelected(MiquPdfDocument.Selection selection);
    }

    private static final float MIN_ZOOM = 1.0f;
    private static final float MAX_ZOOM = 5.0f;
    private static final float DOUBLE_TAP_ZOOM = 2.2f;
    private static final float PAGE_SPACING_DP = 10f;
    private static final float SCROLL_HANDLE_WIDTH_DP = 56f;
    private static final float SCROLL_HANDLE_HEIGHT_DP = 32f;
    private static final int MAX_RENDER_DIM = 2400;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService renderExecutor = Executors.newSingleThreadExecutor();
    private final OverScroller scroller;
    private final GestureDetector gestureDetector;
    private final ScaleGestureDetector scaleDetector;

    private final Paint paperPaint = new Paint();
    private final Paint borderPaint = new Paint();
    private final Paint shadowPaint = new Paint();
    private final Paint highlightPaint = new Paint();
    private final Paint currentHighlightPaint = new Paint();
    private final Paint currentHighlightBorderPaint = new Paint();
    private final Paint selectionPaint = new Paint();
    private final Paint handleBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF handleRect = new RectF();
    private final RectF tempRect = new RectF();

    private final float density;
    private final float pageSpacingPx;

    private MiquPdfDocument document;
    private float[] pageSizes = new float[0];
    private int pageCount = 0;
    private long docGeneration = 0L;

    // Layout arrays
    private float[] pageX = new float[0];
    private float[] pageY = new float[0];
    private float[] pageW = new float[0];
    private float[] pageH = new float[0];
    private float totalContentW = 0f;
    private float totalContentH = 0f;
    private int layoutViewW = -1;
    private int layoutViewH = -1;
    private float layoutZoom = -1f;
    private boolean layoutSinglePage = false;

    private int currentPage = 0;
    private boolean singlePageMode = false;
    private boolean nightMode = false;
    private float zoom = 1.0f;
    private float scrollX = 0f;
    private float scrollY = 0f;
    private boolean draggingHandle = false;
    private boolean handleDragMoved = false;
    private float handleTouchDownY = 0f;
    private boolean isScaling = false;

    // Bounded LRU bitmap cache (~25% heap, capped at 48MB)
    private final LruCache<String, Bitmap> bitmapCache;
    private final Set<String> inFlightKeys = Collections.synchronizedSet(new HashSet<>());
    private final Map<Integer, MiquPdfDocument.Link[]> linksCache = new HashMap<>();

    // Search & selection state
    private volatile List<Matches> searchMatches = Collections.emptyList();
    private volatile int activeMatchIndex = -1;
    private MiquPdfDocument.Selection activeSelection = null;

    // Listeners
    private OnLinkClickListener onLinkClickListener;
    private OnTapListener onTapListener;
    private OnPageChangedListener onPageChangedListener;
    private OnScrollHandleClickListener onScrollHandleClickListener;
    private OnTextSelectedListener onTextSelectedListener;

    public MiquPdfView(Context context) {
        this(context, null);
    }

    public MiquPdfView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public MiquPdfView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        pageSpacingPx = PAGE_SPACING_DP * density;
        scroller = new OverScroller(context);

        long maxMemoryKb = Runtime.getRuntime().maxMemory() / 1024L;
        int cacheSizeKb = (int) Math.min(48L * 1024L, Math.max(8L * 1024L, maxMemoryKb / 4L));
        bitmapCache = new LruCache<String, Bitmap>(cacheSizeKb) {
            @Override
            protected int sizeOf(@NonNull String key, @NonNull Bitmap value) {
                return value.getAllocationByteCount() / 1024;
            }
        };

        initPaints();
        gestureDetector = new GestureDetector(context, new GestureListener());
        scaleDetector = new ScaleGestureDetector(context, new ScaleListener());
    }

    private void initPaints() {
        paperPaint.setStyle(Paint.Style.FILL);
        paperPaint.setColor(Color.WHITE);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(1f);
        borderPaint.setColor(Color.argb(60, 0, 0, 0));

        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(Color.argb(38, 0, 0, 0));

        highlightPaint.setColor(Color.argb(95, 255, 235, 59));
        highlightPaint.setStyle(Paint.Style.FILL);
        highlightPaint.setAntiAlias(true);

        currentHighlightPaint.setColor(Color.argb(140, 255, 152, 0));
        currentHighlightPaint.setStyle(Paint.Style.FILL);
        currentHighlightPaint.setAntiAlias(true);

        currentHighlightBorderPaint.setColor(Color.rgb(230, 81, 0));
        currentHighlightBorderPaint.setStyle(Paint.Style.STROKE);
        currentHighlightBorderPaint.setStrokeWidth(2.5f);
        currentHighlightBorderPaint.setAntiAlias(true);

        selectionPaint.setColor(Color.argb(80, 33, 150, 243));
        selectionPaint.setStyle(Paint.Style.FILL);
        selectionPaint.setAntiAlias(true);

        handleBgPaint.setColor(Color.argb(210, 40, 40, 44));
        handleTextPaint.setColor(Color.WHITE);
        handleTextPaint.setTextSize(12f * density);
        handleTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setDocument(@Nullable MiquPdfDocument doc, @NonNull float[] sizes) {
        docGeneration++;
        scroller.forceFinished(true);
        bitmapCache.evictAll();
        inFlightKeys.clear();
        linksCache.clear();
        activeSelection = null;

        this.document = doc;
        this.pageSizes = sizes;
        this.pageCount = sizes.length / 2;
        this.pageX = new float[pageCount];
        this.pageY = new float[pageCount];
        this.pageW = new float[pageCount];
        this.pageH = new float[pageCount];
        this.currentPage = 0;
        this.zoom = 1.0f;
        this.scrollX = 0f;
        this.scrollY = 0f;
        this.layoutViewW = -1;

        notifyPageChanged();
        invalidate();
    }

    public void clearDocument() {
        setDocument(null, new float[0]);
    }

    public int getPageCount() {
        return pageCount;
    }

    public int getCurrentPage() {
        return currentPage;
    }

    public void setSinglePageMode(boolean single) {
        if (this.singlePageMode == single) return;
        this.singlePageMode = single;
        this.layoutViewW = -1;
        this.scrollX = 0f;
        this.scrollY = 0f;
        scroller.forceFinished(true);
        ensureLayout();
        if (pageCount > 0 && currentPage < pageCount) {
            if (singlePageMode) {
                scrollX = Math.max(0f, pageX[currentPage] - Math.max(0f, (getWidth() - pageW[currentPage]) * 0.5f));
                scrollY = 0f;
            } else {
                scrollX = 0f;
                scrollY = Math.max(0f, pageY[currentPage] - pageSpacingPx);
            }
            clampScroll();
        }
        invalidate();
    }

    public boolean isSinglePageMode() {
        return singlePageMode;
    }

    public void setNightMode(boolean night) {
        if (this.nightMode == night) return;
        this.nightMode = night;
        paperPaint.setColor(night ? Color.rgb(22, 22, 26) : Color.WHITE);
        invalidate();
    }

    public boolean isNightMode() {
        return nightMode;
    }

    public void setSearchMatches(@NonNull List<Matches> matches, int activeIndex) {
        this.searchMatches = matches;
        this.activeMatchIndex = activeIndex;
        invalidate();
    }

    public void setActiveMatchIndex(int activeIndex) {
        this.activeMatchIndex = activeIndex;
        invalidate();
    }

    public void clearSearchMatches() {
        this.searchMatches = Collections.emptyList();
        this.activeMatchIndex = -1;
        invalidate();
    }

    public void clearSelection() {
        if (activeSelection != null) {
            activeSelection = null;
            invalidate();
        }
    }

    public void jumpTo(int pageIndex) {
        if (pageCount <= 0) return;
        int target = Math.max(0, Math.min(pageIndex, pageCount - 1));
        scroller.forceFinished(true);
        currentPage = target;
        ensureLayout();
        if (singlePageMode) {
            scrollX = Math.max(0f, target * getWidth());
            scrollY = 0f;
        } else {
            scrollY = Math.max(0f, pageY[target] - pageSpacingPx);
        }
        clampScroll();
        notifyPageChanged();
        invalidate();
    }

    public void scrollToMatch(@NonNull Matches match) {
        if (pageCount <= 0 || match.page < 0 || match.page >= pageCount) return;
        scroller.forceFinished(true);
        ensureLayout();
        if (currentPage != match.page) {
            currentPage = match.page;
            notifyPageChanged();
        }
        if (match.textRects.isEmpty()) {
            jumpTo(match.page);
            return;
        }
        RectF r = match.textRects.get(0);
        float ow = match.originalPageWidth > 0 ? match.originalPageWidth : 1f;
        float oh = match.originalPageHeight > 0 ? match.originalPageHeight : 1f;
        float cx = pageX[match.page] + ((r.left + r.right) * 0.5f / ow) * pageW[match.page];
        float cy = pageY[match.page] + ((r.top + r.bottom) * 0.5f / oh) * pageH[match.page];
        scrollX = cx - getWidth() * 0.5f;
        scrollY = cy - getHeight() * 0.45f;
        clampScroll();
        invalidate();
    }

    public void setOnLinkClickListener(OnLinkClickListener l) {
        this.onLinkClickListener = l;
    }

    public void setOnTapListener(OnTapListener l) {
        this.onTapListener = l;
    }

    public void setOnPageChangedListener(OnPageChangedListener l) {
        this.onPageChangedListener = l;
    }

    public void setOnScrollHandleClickListener(OnScrollHandleClickListener l) {
        this.onScrollHandleClickListener = l;
    }

    public void setOnTextSelectedListener(OnTextSelectedListener l) {
        this.onTextSelectedListener = l;
    }

    public void shutdown() {
        docGeneration++;
        renderExecutor.shutdownNow();
        bitmapCache.evictAll();
        inFlightKeys.clear();
    }

    private void notifyPageChanged() {
        if (onPageChangedListener != null) {
            onPageChangedListener.onPageChanged(currentPage, pageCount);
        }
    }

    private void ensureLayout() {
        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0 || pageCount == 0) return;
        if (layoutViewW == vw && layoutViewH == vh &&
                Math.abs(layoutZoom - zoom) < 1e-4f && layoutSinglePage == singlePageMode) {
            return;
        }
        layoutViewW = vw;
        layoutViewH = vh;
        layoutZoom = zoom;
        layoutSinglePage = singlePageMode;

        if (singlePageMode) {
            float x = 0f;
            float maxH = vh;
            for (int i = 0; i < pageCount; i++) {
                float pw = Math.max(1f, pageSizes[i * 2]);
                float ph = Math.max(1f, pageSizes[i * 2 + 1]);
                float fitScale = Math.min((vw - pageSpacingPx * 2f) / pw, (vh - pageSpacingPx * 2f) / ph);
                float scale = Math.max(0.05f, fitScale * zoom);
                float w = pw * scale;
                float h = ph * scale;
                float slotW = Math.max(vw, w + pageSpacingPx * 2f);
                pageX[i] = x + (slotW - w) * 0.5f;
                pageY[i] = Math.max(pageSpacingPx, (vh - h) * 0.5f);
                pageW[i] = w;
                pageH[i] = h;
                x += slotW;
                maxH = Math.max(maxH, h + pageSpacingPx * 2f);
            }
            totalContentW = x;
            totalContentH = maxH;
        } else {
            float y = pageSpacingPx;
            float maxW = vw;
            float fitW = Math.max(100f, vw - pageSpacingPx * 2f);
            for (int i = 0; i < pageCount; i++) {
                float pw = Math.max(1f, pageSizes[i * 2]);
                float ph = Math.max(1f, pageSizes[i * 2 + 1]);
                float scale = (fitW / pw) * zoom;
                float w = pw * scale;
                float h = ph * scale;
                float x = Math.max(pageSpacingPx, (Math.max(vw, w + pageSpacingPx * 2f) - w) * 0.5f);
                pageX[i] = x;
                pageY[i] = y;
                pageW[i] = w;
                pageH[i] = h;
                y += h + pageSpacingPx;
                maxW = Math.max(maxW, w + pageSpacingPx * 2f);
            }
            totalContentW = maxW;
            totalContentH = y;
        }
    }

    private void clampScroll() {
        float maxX = Math.max(0f, totalContentW - getWidth());
        float maxY = Math.max(0f, totalContentH - getHeight());
        scrollX = Math.max(0f, Math.min(scrollX, maxX));
        scrollY = Math.max(0f, Math.min(scrollY, maxY));
    }

    private void updateCurrentPageFromScroll() {
        if (pageCount == 0) return;
        int best = currentPage;
        if (singlePageMode) {
            float centerX = scrollX + getWidth() * 0.5f;
            float minDist = Float.MAX_VALUE;
            for (int i = 0; i < pageCount; i++) {
                float pcx = pageX[i] + pageW[i] * 0.5f;
                float d = Math.abs(pcx - centerX);
                if (d < minDist) {
                    minDist = d;
                    best = i;
                }
            }
        } else {
            float centerY = scrollY + getHeight() * 0.45f;
            for (int i = 0; i < pageCount; i++) {
                if (pageY[i] <= centerY && centerY <= pageY[i] + pageH[i] + pageSpacingPx) {
                    best = i;
                    break;
                }
                if (pageY[i] > centerY) {
                    best = Math.max(0, i - 1);
                    break;
                }
                best = i;
            }
        }
        if (best != currentPage) {
            currentPage = best;
            notifyPageChanged();
        }
    }

    private String makeCacheKey(int page, int w, int h, boolean night) {
        return docGeneration + ":" + page + ":" + w + ":" + h + ":" + (night ? 1 : 0);
    }

    @Nullable
    private Bitmap findCachedOrFallback(int page, int targetW, int targetH) {
        Bitmap exact = bitmapCache.get(makeCacheKey(page, targetW, targetH, nightMode));
        if (exact != null && !exact.isRecycled()) return exact;

        String prefix = docGeneration + ":" + page + ":";
        String suffix = ":" + (nightMode ? 1 : 0);
        for (Map.Entry<String, Bitmap> entry : bitmapCache.snapshot().entrySet()) {
            String k = entry.getKey();
            if (k.startsWith(prefix) && k.endsWith(suffix)) {
                Bitmap b = entry.getValue();
                if (b != null && !b.isRecycled()) return b;
            }
        }
        return null;
    }

    private void requestRender(int page, int targetW, int targetH) {
        MiquPdfDocument doc = this.document;
        if (doc == null || targetW <= 0 || targetH <= 0) return;

        int rw = targetW;
        int rh = targetH;
        if (rw > MAX_RENDER_DIM || rh > MAX_RENDER_DIM) {
            float s = Math.min((float) MAX_RENDER_DIM / rw, (float) MAX_RENDER_DIM / rh);
            rw = Math.max(1, Math.round(rw * s));
            rh = Math.max(1, Math.round(rh * s));
        }

        final String key = makeCacheKey(page, rw, rh, nightMode);
        if (bitmapCache.get(key) != null || !inFlightKeys.add(key)) {
            return;
        }

        final long gen = docGeneration;
        final boolean night = nightMode;
        final int finalW = rw;
        final int finalH = rh;

        renderExecutor.execute(() -> {
            if (gen != docGeneration || doc.isClosed()) {
                inFlightKeys.remove(key);
                return;
            }
            Bitmap bmp = null;
            boolean ok = false;
            try {
                bmp = Bitmap.createBitmap(finalW, finalH, Bitmap.Config.ARGB_8888);
                ok = doc.renderPage(page, finalW, finalH, 0, 0, bmp, night);
            } catch (OutOfMemoryError | RuntimeException ignored) {
                ok = false;
            }

            if (ok && bmp != null && gen == docGeneration) {
                bitmapCache.put(key, bmp);
                mainHandler.post(this::invalidate);
            } else if (bmp != null) {
                bmp.recycle();
            }
            inFlightKeys.remove(key);
        });
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (document == null || pageCount == 0) return;

        ensureLayout();
        clampScroll();

        int vw = getWidth();
        int vh = getHeight();
        List<Matches> matchesSnapshot = searchMatches;
        int activeIdx = activeMatchIndex;

        for (int i = 0; i < pageCount; i++) {
            float sx = pageX[i] - scrollX;
            float sy = pageY[i] - scrollY;
            float w = pageW[i];
            float h = pageH[i];

            if (sx + w < -60f || sx > vw + 60f || sy + h < -60f || sy > vh + 60f) {
                continue;
            }

            canvas.drawRect(sx + 2f, sy + 3f, sx + w + 2f, sy + h + 3f, shadowPaint);
            canvas.drawRect(sx, sy, sx + w, sy + h, paperPaint);

            int tw = Math.max(1, Math.round(w));
            int th = Math.max(1, Math.round(h));
            Bitmap bmp = findCachedOrFallback(i, tw, th);
            if (bmp == null || bmp.getWidth() != Math.min(tw, MAX_RENDER_DIM)) {
                requestRender(i, tw, th);
            }
            if (bmp != null && !bmp.isRecycled()) {
                tempRect.set(sx, sy, sx + w, sy + h);
                canvas.drawBitmap(bmp, null, tempRect, null);
            }

            canvas.drawRect(sx, sy, sx + w, sy + h, borderPaint);

            // Long-press word selection overlay
            if (activeSelection != null && activeSelection.pageIndex == i) {
                for (RectF r : activeSelection.rects) {
                    tempRect.set(sx + r.left * w, sy + r.top * h, sx + r.right * w, sy + r.bottom * h);
                    float rad = Math.max(2f, Math.min(tempRect.height() * 0.15f, 6f));
                    canvas.drawRoundRect(tempRect, rad, rad, selectionPaint);
                }
            }

            // Search highlight overlay (yellow all, orange + border active)
            for (int m = 0; m < matchesSnapshot.size(); m++) {
                Matches match = matchesSnapshot.get(m);
                if (match.page != i) continue;
                float ow = match.originalPageWidth > 0 ? match.originalPageWidth : 1f;
                float oh = match.originalPageHeight > 0 ? match.originalPageHeight : 1f;
                float scaleX = w / ow;
                float scaleY = h / oh;
                for (RectF r : match.textRects) {
                    tempRect.set(
                            sx + r.left * scaleX,
                            sy + r.top * scaleY,
                            sx + r.right * scaleX,
                            sy + r.bottom * scaleY);
                    float rad = Math.max(2f, Math.min(tempRect.height() * 0.15f, 6f));
                    if (m == activeIdx) {
                        canvas.drawRoundRect(tempRect, rad, rad, currentHighlightPaint);
                        canvas.drawRoundRect(tempRect, rad, rad, currentHighlightBorderPaint);
                    } else {
                        canvas.drawRoundRect(tempRect, rad, rad, highlightPaint);
                    }
                }
            }
        }

        drawScrollHandle(canvas, vw, vh);
    }

    private void drawScrollHandle(Canvas canvas, int vw, int vh) {
        if (pageCount <= 0) return;
        float hw = SCROLL_HANDLE_WIDTH_DP * density;
        float hh = SCROLL_HANDLE_HEIGHT_DP * density;
        float maxScroll = singlePageMode ? Math.max(1f, totalContentW - vw) : Math.max(1f, totalContentH - vh);
        float progress = singlePageMode ? (scrollX / maxScroll) : (scrollY / maxScroll);
        progress = Math.max(0f, Math.min(1f, progress));
        float top = 8f * density + progress * Math.max(0f, vh - hh - 16f * density);
        float left = vw - hw;
        handleRect.set(left, top, vw, top + hh);

        float r = hh * 0.5f;
        canvas.drawRoundRect(handleRect.left, handleRect.top, handleRect.right + r, handleRect.bottom, r, r, handleBgPaint);
        String label = (currentPage + 1) + "/" + pageCount;
        Paint.FontMetrics fm = handleTextPaint.getFontMetrics();
        float ty = handleRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(label, handleRect.centerX() + 2f * density, ty, handleTextPaint);
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollX = scroller.getCurrX();
            scrollY = scroller.getCurrY();
            clampScroll();
            updateCurrentPageFromScroll();
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (document == null || pageCount == 0) return super.onTouchEvent(event);

        // Scroll handle drag/tap interception
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && handleRect.contains(event.getX(), event.getY())) {
            draggingHandle = true;
            handleDragMoved = false;
            handleTouchDownY = event.getY();
            scroller.forceFinished(true);
            return true;
        }
        if (draggingHandle) {
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                if (Math.abs(event.getY() - handleTouchDownY) > 6f * density) {
                    handleDragMoved = true;
                }
                if (handleDragMoved) {
                    float hh = SCROLL_HANDLE_HEIGHT_DP * density;
                    float usable = Math.max(1f, getHeight() - hh - 16f * density);
                    float ratio = Math.max(0f, Math.min(1f, (event.getY() - hh * 0.5f - 8f * density) / usable));
                    if (singlePageMode) {
                        scrollX = ratio * Math.max(0f, totalContentW - getWidth());
                    } else {
                        scrollY = ratio * Math.max(0f, totalContentH - getHeight());
                    }
                    clampScroll();
                    updateCurrentPageFromScroll();
                    invalidate();
                }
                return true;
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                draggingHandle = false;
                if (!handleDragMoved && onScrollHandleClickListener != null) {
                    onScrollHandleClickListener.onScrollHandleClick();
                }
                performClick();
                return true;
            }
        }

        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);

        if (event.getActionMasked() == MotionEvent.ACTION_UP && singlePageMode && zoom <= 1.01f && !isScaling) {
            snapToNearestPage();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void snapToNearestPage() {
        updateCurrentPageFromScroll();
        float targetX = Math.max(0f, pageX[currentPage] - Math.max(0f, (getWidth() - pageW[currentPage]) * 0.5f));
        targetX = Math.min(targetX, Math.max(0f, totalContentW - getWidth()));
        scroller.startScroll(Math.round(scrollX), Math.round(scrollY),
                Math.round(targetX - scrollX), 0, 220);
        postInvalidateOnAnimation();
    }

    private int hitTestPage(float viewX, float viewY, float[] outNorm) {
        for (int i = 0; i < pageCount; i++) {
            float sx = pageX[i] - scrollX;
            float sy = pageY[i] - scrollY;
            if (viewX >= sx && viewX <= sx + pageW[i] && viewY >= sy && viewY <= sy + pageH[i]) {
                outNorm[0] = Math.max(0f, Math.min(1f, (viewX - sx) / Math.max(1f, pageW[i])));
                outNorm[1] = Math.max(0f, Math.min(1f, (viewY - sy) / Math.max(1f, pageH[i])));
                return i;
            }
        }
        return -1;
    }

    private void applyZoomAt(float targetZoom, float focusX, float focusY) {
        float clamped = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, targetZoom));
        if (Math.abs(clamped - zoom) < 1e-4f) return;

        float ratio = clamped / zoom;
        float contentX = scrollX + focusX;
        float contentY = scrollY + focusY;

        zoom = clamped;
        layoutViewW = -1;
        ensureLayout();

        scrollX = contentX * ratio - focusX;
        scrollY = contentY * ratio - focusY;
        clampScroll();
        updateCurrentPageFromScroll();
        invalidate();
    }

    private final class ScaleListener extends ScaleGestureDetector.SimpleOnScaleGestureListener {
        @Override
        public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
            isScaling = true;
            scroller.forceFinished(true);
            return true;
        }

        @Override
        public boolean onScale(@NonNull ScaleGestureDetector detector) {
            applyZoomAt(zoom * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
            return true;
        }

        @Override
        public void onScaleEnd(@NonNull ScaleGestureDetector detector) {
            isScaling = false;
        }
    }

    private final class GestureListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(@NonNull MotionEvent e) {
            scroller.forceFinished(true);
            return true;
        }

        @Override
        public boolean onScroll(@Nullable MotionEvent e1, @NonNull MotionEvent e2, float distanceX, float distanceY) {
            if (isScaling) return false;
            scrollX += distanceX;
            scrollY += distanceY;
            clampScroll();
            updateCurrentPageFromScroll();
            invalidate();
            return true;
        }

        @Override
        public boolean onFling(@Nullable MotionEvent e1, @NonNull MotionEvent e2, float velocityX, float velocityY) {
            if (isScaling) return false;
            if (singlePageMode && zoom <= 1.01f) {
                if (Math.abs(velocityX) > 400f) {
                    int target = velocityX < 0 ? currentPage + 1 : currentPage - 1;
                    jumpTo(target);
                    return true;
                }
                return false;
            }
            int maxX = Math.max(0, Math.round(totalContentW - getWidth()));
            int maxY = Math.max(0, Math.round(totalContentH - getHeight()));
            scroller.fling(Math.round(scrollX), Math.round(scrollY),
                    Math.round(-velocityX), Math.round(-velocityY),
                    0, maxX, 0, maxY);
            postInvalidateOnAnimation();
            return true;
        }

        @Override
        public boolean onDoubleTap(@NonNull MotionEvent e) {
            float target = zoom > 1.2f ? 1.0f : DOUBLE_TAP_ZOOM;
            applyZoomAt(target, e.getX(), e.getY());
            return true;
        }

        @Override
        public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
            if (activeSelection != null) {
                activeSelection = null;
                invalidate();
                return true;
            }
            float[] norm = new float[2];
            int page = hitTestPage(e.getX(), e.getY(), norm);
            if (page >= 0 && document != null && onLinkClickListener != null) {
                MiquPdfDocument.Link[] links = linksCache.get(page);
                if (links == null) {
                    links = document.getPageLinks(page);
                    linksCache.put(page, links);
                }
                for (MiquPdfDocument.Link link : links) {
                    if (link.rect != null && link.rect.contains(norm[0], norm[1])) {
                        onLinkClickListener.onLinkClick(link);
                        return true;
                    }
                }
            }
            if (onTapListener != null) {
                onTapListener.onSingleTap();
            }
            return true;
        }

        @Override
        public void onLongPress(@NonNull MotionEvent e) {
            if (document == null) return;
            float[] norm = new float[2];
            int page = hitTestPage(e.getX(), e.getY(), norm);
            if (page < 0) return;

            final long gen = docGeneration;
            final MiquPdfDocument doc = document;
            final double nx = norm[0];
            final double ny = norm[1];

            renderExecutor.execute(() -> {
                if (gen != docGeneration || doc.isClosed()) return;
                MiquPdfDocument.Selection sel = doc.selectWordAt(page, nx, ny);
                if (sel != null && !sel.text.isEmpty() && gen == docGeneration) {
                    mainHandler.post(() -> {
                        activeSelection = sel;
                        invalidate();
                        if (onTextSelectedListener != null) {
                            onTextSelectedListener.onTextSelected(sel);
                        }
                    });
                }
            });
        }
    }
}
