package com.anis.android.search.lens;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

public class DrawingView extends View {
    private Paint paint;
    private Path path;
    private Bitmap bitmap;
    private Canvas canvas;


    public interface OnDrawingFinishedListener {
        void onDrawingFinished(Bitmap extractedBitmap);
    }

    private OnDrawingFinishedListener drawingFinishedListener;

    // Variables to store min and max coordinates
    private float minX = Float.MAX_VALUE;
    private float maxX = Float.MIN_VALUE;
    private float minY = Float.MAX_VALUE;
    private float maxY = Float.MIN_VALUE;

    public DrawingView(Context context, Bitmap bitmap, OnDrawingFinishedListener listener) {
        super(context);
        this.bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true); // Ensure the bitmap is mutable
        this.drawingFinishedListener = listener;
        init();
    }

    public DrawingView(Context context, AttributeSet attrs) {
        super(context);
        init();
    }

    private void init() {
        paint = new Paint();
        paint.setColor(Color.MAGENTA); // Set your desired pen color
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(20); // Set the stroke width
        path = new Path();
        if (bitmap != null) {
            this.bitmap = scaleImageToFitWidth(bitmap, getContext().getResources().getDisplayMetrics().widthPixels);
        }
        canvas = new Canvas(bitmap);
    }
    private Bitmap scaleImageToFitWidth(Bitmap original, int targetWidth) {
        if (original == null) {
            return null;
        }

        float aspectRatio = (float) original.getHeight() / original.getWidth();
        int targetHeight = (int) (targetWidth * aspectRatio);

        return Bitmap.createScaledBitmap(original, targetWidth, targetHeight, false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap != null) {
            canvas.drawBitmap(bitmap, 0, 0, null);
        }
        canvas.drawPath(path, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                path.moveTo(x, y);
                updateBounds(x, y);
                return true;
            case MotionEvent.ACTION_MOVE:
                path.lineTo(x, y);
                updateBounds(x, y);
                break;
            case MotionEvent.ACTION_UP:
                path.lineTo(x, y);

                // Remove this line to prevent the path from being drawn on the bitmap
                // canvas.drawPath(path, paint);

                // Extract the bitmap without the path being drawn
                Bitmap extractedBitmap = getDrawingAreaBitmap();

                // Clear the path (but don't clear the canvas bitmap)
                path.reset();

                // Notify the listener with the extracted bitmap (without drawing)
                if (drawingFinishedListener != null) {
                    drawingFinishedListener.onDrawingFinished(extractedBitmap);
                }
                break;
        }

        invalidate(); // Refresh the view
        return true;
    }


    private void updateBounds(float x, float y) {
        minX = Math.min(minX, x);
        maxX = Math.max(maxX, x);
        minY = Math.min(minY, y);
        maxY = Math.max(maxY, y);
    }

    public Bitmap getDrawingAreaBitmap() {
        int width = (int) (maxX - minX);
        int height = (int) (maxY - minY);

        // Ensure the width and height are not zero (avoid errors)
        if (width <= 0 || height <= 0) {
            return null; // Or return the original bitmap if desired
        }

        Bitmap extractedBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas tempCanvas = new Canvas(extractedBitmap);

        // Draw the specified area onto the new bitmap from the original bitmap
        tempCanvas.drawBitmap(bitmap, -minX, -minY, null);

        // Also draw the current path (temporary drawing, only for extraction)
        tempCanvas.drawPath(path, paint);

        return extractedBitmap;
    }

    // Optionally, reset the bounds if you want to allow drawing again
    public void resetBounds() {
        minX = Float.MAX_VALUE;
        maxX = Float.MIN_VALUE;
        minY = Float.MAX_VALUE;
        maxY = Float.MIN_VALUE;
    }
}
