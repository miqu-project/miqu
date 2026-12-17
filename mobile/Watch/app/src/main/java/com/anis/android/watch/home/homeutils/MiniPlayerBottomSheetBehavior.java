package com.anis.android.watch.home.homeutils;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.coordinatorlayout.widget.CoordinatorLayout;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

/**
 * BottomSheetBehavior that passes touches outside the mini player target view
 * through to underlying views when the sheet is collapsed.
 */
public class MiniPlayerBottomSheetBehavior<V extends View> extends BottomSheetBehavior<V> {

    public interface OnSwipeUpListener {
        void onSwipeUp();
    }

    private static final int SWIPE_THRESHOLD = 100;
    private static final int SWIPE_VELOCITY_THRESHOLD = 100;

    private View touchTargetView;
    private View fullscreenSwipeTargetView;
    private OnSwipeUpListener onSwipeUpListener;
    private GestureDetector swipeUpDetector;
    private boolean swipeUpEnabled = true;
    private boolean gestureStartedInFullscreenTarget = false;
    private final Rect hitRect = new Rect();
    private final int[] targetLoc = new int[2];
    private final int[] parentLoc = new int[2];

    public MiniPlayerBottomSheetBehavior() {
        super();
    }

    public MiniPlayerBottomSheetBehavior(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        initSwipeUpDetector(context);
    }

    private void initSwipeUpDetector(@NonNull Context context) {
        swipeUpDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(@Nullable MotionEvent e1, @NonNull MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || getState() != STATE_EXPANDED || onSwipeUpListener == null) {
                    return false;
                }
                float diffX = e2.getX() - e1.getX();
                float diffY = e2.getY() - e1.getY();
                if (Math.abs(diffY) > Math.abs(diffX)
                        && diffY < -SWIPE_THRESHOLD
                        && Math.abs(velocityY) > SWIPE_VELOCITY_THRESHOLD) {
                    onSwipeUpListener.onSwipeUp();
                    return true;
                }
                return false;
            }
        });
    }

    public void setTouchTargetView(@Nullable View touchTargetView) {
        this.touchTargetView = touchTargetView;
    }

    public void setFullscreenSwipeTargetView(@Nullable View fullscreenSwipeTargetView) {
        this.fullscreenSwipeTargetView = fullscreenSwipeTargetView;
    }

    public void setSwipeUpEnabled(boolean swipeUpEnabled) {
        this.swipeUpEnabled = swipeUpEnabled;
    }

    public void setOnSwipeUpListener(@Nullable OnSwipeUpListener onSwipeUpListener) {
        this.onSwipeUpListener = onSwipeUpListener;
    }

    @Override
    public boolean onInterceptTouchEvent(@NonNull CoordinatorLayout parent, @NonNull V child, @NonNull MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            gestureStartedInFullscreenTarget = isEventInsideView(parent, fullscreenSwipeTargetView, event);
        }
        if (getState() == STATE_COLLAPSED && !isEventInsideView(parent, touchTargetView, event)) {
            return false;
        }
        if (shouldForwardToSwipeUpDetector() && swipeUpDetector.onTouchEvent(event)) {
            return true;
        }
        return super.onInterceptTouchEvent(parent, child, event);
    }

    @Override
    public boolean onTouchEvent(@NonNull CoordinatorLayout parent, @NonNull V child, @NonNull MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            gestureStartedInFullscreenTarget = isEventInsideView(parent, fullscreenSwipeTargetView, event);
        }
        if (getState() == STATE_COLLAPSED && !isEventInsideView(parent, touchTargetView, event)) {
            return false;
        }
        if (shouldForwardToSwipeUpDetector() && swipeUpDetector.onTouchEvent(event)) {
            return true;
        }
        return super.onTouchEvent(parent, child, event);
    }

    private boolean shouldForwardToSwipeUpDetector() {
        return getState() == STATE_EXPANDED
                && swipeUpEnabled
                && swipeUpDetector != null
                && gestureStartedInFullscreenTarget;
    }

    private boolean isEventInsideView(
            @NonNull CoordinatorLayout parent,
            @Nullable View target,
            @NonNull MotionEvent event
    ) {
        if (target == null || target.getVisibility() != View.VISIBLE) {
            return target == touchTargetView;
        }
        target.getLocationInWindow(targetLoc);
        parent.getLocationInWindow(parentLoc);
        int left = targetLoc[0] - parentLoc[0];
        int top = targetLoc[1] - parentLoc[1];
        int width = Math.round(target.getWidth() * target.getScaleX());
        int height = Math.round(target.getHeight() * target.getScaleY());
        hitRect.set(left, top, left + width, top + height);
        return hitRect.contains((int) event.getX(), (int) event.getY());
    }
}
