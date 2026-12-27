package com.miqu.android.recitation.ui.more;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.color.MaterialColors;

import java.util.Collections;
import java.util.List;

/**
 * Transparent overlay layered over the 15 Quran line ImageViews.
 * Maps tap coordinates to normalized [line, xLeftFrac, xRightFrac] verse segments,
 * highlights all segments belonging to the tapped verse, and notifies the listener.
 */
public class VerseHighlightView extends View {

    public static class LineRect {
        public final int line; // 1-based (1..15)
        public final float leftFrac;
        public final float rightFrac;

        public LineRect(int line, float leftFrac, float rightFrac) {
            this.line = line;
            this.leftFrac = leftFrac;
            this.rightFrac = rightFrac;
        }
    }

    public static class VerseSegment {
        public final int surah;
        public final int ayah;
        public final List<LineRect> rects;

        public VerseSegment(int surah, int ayah, List<LineRect> rects) {
            this.surah = surah;
            this.ayah = ayah;
            this.rects = rects;
        }
    }

    public interface OnVerseSelectedListener {
        void onVerseSelected(@Nullable VerseSegment verse);
    }

    private List<VerseSegment> segments = Collections.emptyList();
    private @Nullable VerseSegment selectedVerse = null;
    private int startRowIndex = 0;
    private int lineCount = 15;
    private @Nullable OnVerseSelectedListener listener;

    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF drawRect = new RectF();
    private final float cornerRadiusPx;
    private final GestureDetector gestureDetector;

    public VerseHighlightView(Context context) {
        this(context, null);
    }

    public VerseHighlightView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public VerseHighlightView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        float density = context.getResources().getDisplayMetrics().density;
        cornerRadiusPx = 4f * density;

        int primary = MaterialColors.getColor(
                context, androidx.appcompat.R.attr.colorPrimary, 0xFF2E7D32);
        highlightPaint.setStyle(Paint.Style.FILL);
        highlightPaint.setColor((primary & 0x00FFFFFF) | 0x38000000);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(1.5f * density);
        strokePaint.setColor((primary & 0x00FFFFFF) | 0x88000000);

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(@NonNull MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(@NonNull MotionEvent e) {
                handleTap(e.getX(), e.getY());
                return true;
            }
        });
    }

    public void setOnVerseSelectedListener(@Nullable OnVerseSelectedListener listener) {
        this.listener = listener;
    }

    public void setPageData(List<VerseSegment> segments, int startRowIndex, int lineCount) {
        this.segments = segments != null ? segments : Collections.emptyList();
        this.startRowIndex = startRowIndex;
        this.lineCount = lineCount;
        this.selectedVerse = null;
        invalidate();
    }

    public void clearSelection() {
        if (selectedVerse != null) {
            selectedVerse = null;
            invalidate();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return gestureDetector.onTouchEvent(event) || super.onTouchEvent(event);
    }

    private void handleTap(float x, float y) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || segments.isEmpty()) return;

        float rowHeight = h / 15f;
        int tappedRow = (int) (y / rowHeight); // 0..14
        int logicalLine = (tappedRow - startRowIndex) + 1; // 1-based within active lines
        if (logicalLine < 1 || logicalLine > lineCount) {
            selectedVerse = null;
            invalidate();
            if (listener != null) listener.onVerseSelected(null);
            return;
        }

        float xFrac = Math.max(0f, Math.min(1f, x / w));
        VerseSegment hit = null;
        for (VerseSegment seg : segments) {
            for (LineRect r : seg.rects) {
                if (r.line == logicalLine && xFrac >= r.leftFrac && xFrac <= r.rightFrac) {
                    hit = seg;
                    break;
                }
            }
            if (hit != null) break;
        }

        // Toggle off if tapping the already-selected verse
        if (hit != null && selectedVerse != null
                && hit.surah == selectedVerse.surah && hit.ayah == selectedVerse.ayah) {
            selectedVerse = null;
        } else {
            selectedVerse = hit;
        }
        invalidate();
        if (listener != null) listener.onVerseSelected(selectedVerse);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (selectedVerse == null) return;

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float rowHeight = h / 15f;
        for (LineRect r : selectedVerse.rects) {
            int rowIdx = startRowIndex + (r.line - 1);
            if (rowIdx < 0 || rowIdx >= 15) continue;

            drawRect.set(
                    r.leftFrac * w,
                    rowIdx * rowHeight,
                    r.rightFrac * w,
                    (rowIdx + 1) * rowHeight
            );
            canvas.drawRoundRect(drawRect, cornerRadiusPx, cornerRadiusPx, highlightPaint);
            canvas.drawRoundRect(drawRect, cornerRadiusPx, cornerRadiusPx, strokePaint);
        }
    }
}
