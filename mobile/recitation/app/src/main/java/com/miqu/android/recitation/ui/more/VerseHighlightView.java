package com.miqu.android.recitation.ui.more;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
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
 * Transparent overlay layered over the Quran page / line ImageViews.
 * Maps tap coordinates to verse segments, highlights the tapped verse and/or
 * the currently reciting playback verse, and notifies the listener.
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
        public final List<float[]> polygons; // each float[] = [x0, y0, x1, y1, ...] normalized [0..1]

        public VerseSegment(int surah, int ayah, List<LineRect> rects) {
            this.surah = surah;
            this.ayah = ayah;
            this.rects = rects;
            this.polygons = Collections.emptyList();
        }

        public VerseSegment(int surah, int ayah, List<LineRect> rects, List<float[]> polygons) {
            this.surah = surah;
            this.ayah = ayah;
            this.rects = rects != null ? rects : Collections.emptyList();
            this.polygons = polygons != null ? polygons : Collections.emptyList();
        }
    }

    public interface OnVerseSelectedListener {
        void onVerseSelected(@Nullable VerseSegment verse);
    }

    private List<VerseSegment> segments = Collections.emptyList();
    private @Nullable VerseSegment selectedVerse = null;
    private @Nullable VerseSegment playbackVerse = null;
    private int playbackTargetSurah = -1;
    private int playbackTargetAyah = -1;
    private int startRowIndex = 0;
    private int lineCount = 15;
    private @Nullable OnVerseSelectedListener listener;

    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playbackFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playbackStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF drawRect = new RectF();
    private final Path drawPath = new Path();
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

        int tertiary = MaterialColors.getColor(
                context, com.google.android.material.R.attr.colorTertiary, primary);
        playbackFillPaint.setStyle(Paint.Style.FILL);
        playbackFillPaint.setColor((tertiary & 0x00FFFFFF) | 0x2E000000);

        playbackStrokePaint.setStyle(Paint.Style.STROKE);
        playbackStrokePaint.setStrokeWidth(1.25f * density);
        playbackStrokePaint.setColor((tertiary & 0x00FFFFFF) | 0x77000000);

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
        this.playbackVerse = findSegment(playbackTargetSurah, playbackTargetAyah);
        invalidate();
    }

    public void setPlaybackVerse(int surah, int ayah) {
        if (playbackTargetSurah == surah && playbackTargetAyah == ayah) {
            return;
        }
        playbackTargetSurah = surah;
        playbackTargetAyah = ayah;
        VerseSegment matched = findSegment(surah, ayah);
        if (playbackVerse != matched) {
            playbackVerse = matched;
            invalidate();
        }
    }

    public void clearSelection() {
        if (selectedVerse != null) {
            selectedVerse = null;
            invalidate();
        }
    }

    private @Nullable VerseSegment findSegment(int surah, int ayah) {
        if (surah <= 0 || ayah <= 0 || segments.isEmpty()) return null;
        for (VerseSegment seg : segments) {
            if (seg.surah == surah && seg.ayah == ayah) {
                return seg;
            }
        }
        return null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return gestureDetector.onTouchEvent(event) || super.onTouchEvent(event);
    }

    private void handleTap(float x, float y) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || segments.isEmpty()) return;

        float xFrac = Math.max(0f, Math.min(1f, x / w));
        float yFrac = Math.max(0f, Math.min(1f, y / h));
        float rowHeight = h / 15f;
        int tappedRow = (int) (y / rowHeight); // 0..14
        int logicalLine = (tappedRow - startRowIndex) + 1; // 1-based within active lines

        VerseSegment hit = null;
        for (VerseSegment seg : segments) {
            if (!seg.polygons.isEmpty()) {
                for (float[] poly : seg.polygons) {
                    if (pointInPolygon(xFrac, yFrac, poly)) {
                        hit = seg;
                        break;
                    }
                }
            } else if (logicalLine >= 1 && logicalLine <= lineCount) {
                for (LineRect r : seg.rects) {
                    if (r.line == logicalLine && xFrac >= r.leftFrac && xFrac <= r.rightFrac) {
                        hit = seg;
                        break;
                    }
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
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (playbackVerse != null && (selectedVerse == null
                || selectedVerse.surah != playbackVerse.surah
                || selectedVerse.ayah != playbackVerse.ayah)) {
            drawSegment(canvas, playbackVerse, playbackFillPaint, playbackStrokePaint, w, h);
        }

        if (selectedVerse != null) {
            drawSegment(canvas, selectedVerse, highlightPaint, strokePaint, w, h);
        }
    }

    private void drawSegment(
            @NonNull Canvas canvas,
            @NonNull VerseSegment segment,
            @NonNull Paint fillPaint,
            @NonNull Paint outlinePaint,
            int w,
            int h) {
        if (!segment.polygons.isEmpty()) {
            for (float[] poly : segment.polygons) {
                if (poly.length < 6) continue;
                drawPath.reset();
                drawPath.moveTo(poly[0] * w, poly[1] * h);
                for (int i = 2; i < poly.length; i += 2) {
                    drawPath.lineTo(poly[i] * w, poly[i + 1] * h);
                }
                drawPath.close();
                canvas.drawPath(drawPath, fillPaint);
                canvas.drawPath(drawPath, outlinePaint);
            }
            return;
        }

        float rowHeight = h / 15f;
        for (LineRect r : segment.rects) {
            int rowIdx = startRowIndex + (r.line - 1);
            if (rowIdx < 0 || rowIdx >= 15) continue;

            drawRect.set(
                    r.leftFrac * w,
                    rowIdx * rowHeight,
                    r.rightFrac * w,
                    (rowIdx + 1) * rowHeight
            );
            canvas.drawRoundRect(drawRect, cornerRadiusPx, cornerRadiusPx, fillPaint);
            canvas.drawRoundRect(drawRect, cornerRadiusPx, cornerRadiusPx, outlinePaint);
        }
    }

    private static boolean pointInPolygon(float x, float y, float[] poly) {
        int n = poly.length / 2;
        if (n < 3) return false;
        boolean inside = false;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float xi = poly[i * 2];
            float yi = poly[i * 2 + 1];
            float xj = poly[j * 2];
            float yj = poly[j * 2 + 1];
            boolean intersect = ((yi > y) != (yj > y))
                    && (x < (xj - xi) * (y - yi) / (yj - yi + 1e-6f) + xi);
            if (intersect) inside = !inside;
        }
        return inside;
    }
}
