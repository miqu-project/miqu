package com.miqu.android.thalamus.assistant.vision;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Displays a full-resolution bitmap aspect-fitted to the view and lets the user
 * draw a freehand region, mapping the selection back to full-resolution coordinates.
 */
public class DrawingView extends View {

    private static final float MIN_SELECTION_DP = 14f;
    private static final float CROP_PADDING_FRACTION = 0.015f;

    private Paint strokePaint;
    private Paint boxPaint;
    private Path path;
    private Bitmap sourceBitmap;
    private final RectF displayRect = new RectF();
    private OnDrawingFinishedListener drawingFinishedListener;
    @Nullable
    private OnHintListener hintListener;

    private float minX = Float.MAX_VALUE;
    private float maxX = Float.MIN_VALUE;
    private float minY = Float.MAX_VALUE;
    private float maxY = Float.MIN_VALUE;
    private boolean isDragging = false;

    public interface OnDrawingFinishedListener {
        void onDrawingFinished(Bitmap extractedBitmap, @Nullable RectF normalizedCropRect);
    }

    public interface OnHintListener {
        void onHint(@NonNull String message);
    }

    public void setOnHintListener(@Nullable OnHintListener listener) {
        this.hintListener = listener;
    }

    public DrawingView(Context context, Bitmap bitmap, OnDrawingFinishedListener listener) {
        super(context);
        this.sourceBitmap = bitmap;
        this.drawingFinishedListener = listener;
        init();
    }

    public DrawingView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        float density = getResources().getDisplayMetrics().density;

        strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        strokePaint.setColor(Color.parseColor("#8AB4F8"));
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(4f * density);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boxPaint.setColor(Color.argb(140, 255, 255, 255));
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(1.5f * density);

        path = new Path();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeDisplayRect(w, h);
    }

    private void computeDisplayRect(int viewWidth, int viewHeight) {
        if (sourceBitmap == null || viewWidth <= 0 || viewHeight <= 0) {
            displayRect.setEmpty();
            return;
        }
        float bmpW = sourceBitmap.getWidth();
        float bmpH = sourceBitmap.getHeight();
        float scale = Math.min(viewWidth / bmpW, viewHeight / bmpH);
        float drawW = bmpW * scale;
        float drawH = bmpH * scale;
        float left = (viewWidth - drawW) / 2f;
        float top = (viewHeight - drawH) / 2f;
        displayRect.set(left, top, left + drawW, top + drawH);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (sourceBitmap != null && !sourceBitmap.isRecycled()) {
            if (displayRect.isEmpty()) {
                computeDisplayRect(getWidth(), getHeight());
            }
            canvas.drawBitmap(sourceBitmap, null, displayRect, null);
        }
        if (isDragging && maxX > minX && maxY > minY) {
            canvas.drawRect(minX, minY, maxX, maxY, boxPaint);
        }
        canvas.drawPath(path, strokePaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (sourceBitmap == null || displayRect.isEmpty()) {
            return false;
        }
        float x = clamp(event.getX(), displayRect.left, displayRect.right);
        float y = clamp(event.getY(), displayRect.top, displayRect.bottom);

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                resetBounds();
                path.reset();
                path.moveTo(x, y);
                updateBounds(x, y);
                isDragging = true;
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                path.lineTo(x, y);
                updateBounds(x, y);
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                path.lineTo(x, y);
                updateBounds(x, y);
                isDragging = false;

                float minPx = MIN_SELECTION_DP * getResources().getDisplayMetrics().density;
                if ((maxX - minX) < minPx && (maxY - minY) < minPx) {
                    path.reset();
                    resetBounds();
                    invalidate();
                    if (hintListener != null) {
                        hintListener.onHint("Drag around the area to select, or tap Full Image.");
                    }
                    return true;
                }

                RectF normalizedCropRect = computeNormalizedCropRect();
                Bitmap extractedBitmap = getDrawingAreaBitmap();
                path.reset();
                resetBounds();
                invalidate();

                if (extractedBitmap != null && drawingFinishedListener != null) {
                    drawingFinishedListener.onDrawingFinished(extractedBitmap, normalizedCropRect);
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    private void updateBounds(float x, float y) {
        minX = Math.min(minX, x);
        maxX = Math.max(maxX, x);
        minY = Math.min(minY, y);
        maxY = Math.max(maxY, y);
    }

    @Nullable
    private RectF computeNormalizedCropRect() {
        if (sourceBitmap == null || sourceBitmap.isRecycled() || displayRect.isEmpty()) {
            return null;
        }
        if (maxX <= minX || maxY <= minY) {
            return null;
        }
        float bmpW = sourceBitmap.getWidth();
        float bmpH = sourceBitmap.getHeight();
        if (bmpW <= 0f || bmpH <= 0f) {
            return null;
        }
        float scaleX = bmpW / displayRect.width();
        float scaleY = bmpH / displayRect.height();

        int rawLeft = Math.round((minX - displayRect.left) * scaleX);
        int rawTop = Math.round((minY - displayRect.top) * scaleY);
        int rawRight = Math.round((maxX - displayRect.left) * scaleX);
        int rawBottom = Math.round((maxY - displayRect.top) * scaleY);

        int padX = Math.round((rawRight - rawLeft) * CROP_PADDING_FRACTION);
        int padY = Math.round((rawBottom - rawTop) * CROP_PADDING_FRACTION);

        float left = Math.max(0, rawLeft - padX) / bmpW;
        float top = Math.max(0, rawTop - padY) / bmpH;
        float right = Math.min(bmpW, rawRight + padX) / bmpW;
        float bottom = Math.min(bmpH, rawBottom + padY) / bmpH;
        if (right <= left || bottom <= top) {
            return null;
        }
        return new RectF(left, top, right, bottom);
    }

    @Nullable
    public Bitmap getDrawingAreaBitmap() {
        if (sourceBitmap == null || sourceBitmap.isRecycled() || displayRect.isEmpty()) {
            return null;
        }
        if (maxX <= minX || maxY <= minY) {
            return null;
        }

        float scaleX = sourceBitmap.getWidth() / displayRect.width();
        float scaleY = sourceBitmap.getHeight() / displayRect.height();

        int rawLeft = Math.round((minX - displayRect.left) * scaleX);
        int rawTop = Math.round((minY - displayRect.top) * scaleY);
        int rawRight = Math.round((maxX - displayRect.left) * scaleX);
        int rawBottom = Math.round((maxY - displayRect.top) * scaleY);

        int padX = Math.round((rawRight - rawLeft) * CROP_PADDING_FRACTION);
        int padY = Math.round((rawBottom - rawTop) * CROP_PADDING_FRACTION);

        int left = Math.max(0, rawLeft - padX);
        int top = Math.max(0, rawTop - padY);
        int right = Math.min(sourceBitmap.getWidth(), rawRight + padX);
        int bottom = Math.min(sourceBitmap.getHeight(), rawBottom + padY);

        int width = right - left;
        int height = bottom - top;
        if (width <= 0 || height <= 0) {
            return null;
        }

        return Bitmap.createBitmap(sourceBitmap, left, top, width, height);
    }

    @Nullable
    public Bitmap extractFullBitmap() {
        if (sourceBitmap == null || sourceBitmap.isRecycled()) {
            return null;
        }
        Bitmap.Config config = sourceBitmap.getConfig() != null
                ? sourceBitmap.getConfig()
                : Bitmap.Config.ARGB_8888;
        return sourceBitmap.copy(config, false);
    }

    public void resetBounds() {
        minX = Float.MAX_VALUE;
        maxX = Float.MIN_VALUE;
        minY = Float.MAX_VALUE;
        maxY = Float.MIN_VALUE;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
