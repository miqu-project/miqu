package com.miqu.android.reader.pdfreader.viewercomponent;

import android.content.Context;
import android.view.MotionEvent;

import com.github.barteksc.pdfviewer.scroll.DefaultScrollHandle;

public class CustomScrollHandle extends DefaultScrollHandle {
    private static final int CLICK_DRAG_TOLERANCE = 5; // Adjust this value as needed
    private float startX, startY;
    private Context context;
    private final OnScrollHandleClickListener clickListener;

    public CustomScrollHandle(Context context, OnScrollHandleClickListener clickListener) {
        super(context);
        this.context = context;
        this.clickListener = clickListener;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                startX = event.getX();
                startY = event.getY();
                break;
            case MotionEvent.ACTION_UP:
                float endX = event.getX();
                float endY = event.getY();
                float deltaX = Math.abs(endX - startX);
                float deltaY = Math.abs(endY - startY);

                // Check if the movement is within the tolerance for a click
                if (deltaX < CLICK_DRAG_TOLERANCE && deltaY < CLICK_DRAG_TOLERANCE) {
                    if (clickListener != null) {
                        clickListener.onScrollHandleClick();
                    }
                }
                performClick();
                break;
            default:
                break;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        // Ensure the click is performed correctly
        return super.performClick();
    }

    public interface OnScrollHandleClickListener {
        void onScrollHandleClick();
    }
}
