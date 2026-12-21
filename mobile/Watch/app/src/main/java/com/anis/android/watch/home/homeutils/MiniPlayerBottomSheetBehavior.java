package com.anis.android.watch.home.homeutils;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.coordinatorlayout.widget.CoordinatorLayout;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

/**
 * BottomSheetBehavior that passes touches outside the floating mini-player target through
 * to the feed when collapsed, leaves collapsed 2D drag/tap handling to MiniPlayerTouchHelper,
 * and distinguishes portrait swipe-up (enter landscape), portrait swipe-down (collapse to
 * mini-player), and landscape swipe-down (rotate back to portrait player).
 */
public class MiniPlayerBottomSheetBehavior<V extends View> extends BottomSheetBehavior<V> {

    public interface OnSwipeUpListener {
        void onSwipeUp();
    }

    public interface OnSwipeDownLandscapeListener {
        void onSwipeDownInLandscape();
    }

    public interface OnPinchZoomListener {
        void onPinchZoom(boolean zoomToFill);
    }

    private View touchTargetView;
    private View fullscreenSwipeTargetView;
    private OnSwipeUpListener onSwipeUpListener;
    private OnSwipeDownLandscapeListener onSwipeDownLandscapeListener;
    private OnPinchZoomListener onPinchZoomListener;
    private GestureDetector verticalSwipeDetector;
    private ScaleGestureDetector pinchDetector;
    private boolean swipeUpEnabled = true;
    private boolean swipeDownLandscapeEnabled = true;
    private boolean pinchEnabled = true;
    private boolean landscapeFullscreenMode = false;
    private boolean passThroughExpandedTarget = false;
    private boolean gestureStartedInExpandedTarget = false;
    private boolean gestureStartedInPinchTarget = false;
    private boolean handledVerticalSwipe = false;
    private boolean interceptingPortraitSwipeUp = false;
    private boolean interceptingLandscapeSwipeDown = false;
    private boolean interceptingPinch = false;
    private boolean pinchUsedInGesture = false;
    private boolean pinchTriggered = false;
    private float cumulativePinchScale = 1f;
    private float downX = 0f;
    private float downY = 0f;
    private float portraitInterceptPx = 42f;
    private float portraitSwipeThresholdPx = 84f;
    private float landscapeInterceptPx = 64f;
    private float landscapeFlingThresholdPx = 126f;
    private float landscapeDragThresholdPx = 168f;
    private float flingVelocityThresholdPx = 260f;
    private final Rect hitRect = new Rect();
    private final int[] targetLoc = new int[2];
    private final int[] parentLoc = new int[2];

    public MiniPlayerBottomSheetBehavior() {
        super();
    }

    public MiniPlayerBottomSheetBehavior(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        initSwipeDetector(context);
    }

    private void initSwipeDetector(@NonNull Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        float touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        portraitInterceptPx = Math.max(touchSlop * 1.5f, 24f * density);
        portraitSwipeThresholdPx = 48f * density;
        landscapeInterceptPx = Math.max(touchSlop * 2.5f, 36f * density);
        landscapeFlingThresholdPx = 72f * density;
        landscapeDragThresholdPx = 96f * density;
        flingVelocityThresholdPx = 140f * density;

        verticalSwipeDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(@Nullable MotionEvent e1, @NonNull MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || !gestureStartedInExpandedTarget || handledVerticalSwipe) {
                    return false;
                }
                float diffX = e2.getX() - e1.getX();
                float diffY = e2.getY() - e1.getY();
                if (!landscapeFullscreenMode
                        && swipeUpEnabled
                        && onSwipeUpListener != null
                        && diffY < -portraitSwipeThresholdPx
                        && -velocityY > flingVelocityThresholdPx
                        && Math.abs(diffY) > Math.abs(diffX) * 1.25f) {
                    handledVerticalSwipe = true;
                    onSwipeUpListener.onSwipeUp();
                    return true;
                }
                if (landscapeFullscreenMode
                        && swipeDownLandscapeEnabled
                        && onSwipeDownLandscapeListener != null
                        && diffY > landscapeFlingThresholdPx
                        && velocityY > flingVelocityThresholdPx
                        && Math.abs(diffY) > Math.abs(diffX) * 1.5f) {
                    handledVerticalSwipe = true;
                    onSwipeDownLandscapeListener.onSwipeDownInLandscape();
                    return true;
                }
                return false;
            }
        });

        pinchDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                cumulativePinchScale = 1f;
                pinchTriggered = false;
                return true;
            }

            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                if (pinchTriggered || !pinchEnabled || !landscapeFullscreenMode || onPinchZoomListener == null) {
                    return true;
                }
                cumulativePinchScale *= detector.getScaleFactor();
                if (cumulativePinchScale >= 1.12f) {
                    pinchTriggered = true;
                    onPinchZoomListener.onPinchZoom(true);
                } else if (cumulativePinchScale <= 0.88f) {
                    pinchTriggered = true;
                    onPinchZoomListener.onPinchZoom(false);
                }
                return true;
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

    public void setSwipeDownLandscapeEnabled(boolean swipeDownLandscapeEnabled) {
        this.swipeDownLandscapeEnabled = swipeDownLandscapeEnabled;
    }

    public void setPinchEnabled(boolean pinchEnabled) {
        this.pinchEnabled = pinchEnabled;
    }

    public void setLandscapeFullscreenMode(boolean landscapeFullscreenMode) {
        this.landscapeFullscreenMode = landscapeFullscreenMode;
    }

    public void setPassThroughExpandedTarget(boolean passThroughExpandedTarget) {
        this.passThroughExpandedTarget = passThroughExpandedTarget;
    }

    public void setOnSwipeUpListener(@Nullable OnSwipeUpListener onSwipeUpListener) {
        this.onSwipeUpListener = onSwipeUpListener;
    }

    public void setOnSwipeDownLandscapeListener(@Nullable OnSwipeDownLandscapeListener onSwipeDownLandscapeListener) {
        this.onSwipeDownLandscapeListener = onSwipeDownLandscapeListener;
    }

    public void setOnPinchZoomListener(@Nullable OnPinchZoomListener onPinchZoomListener) {
        this.onPinchZoomListener = onPinchZoomListener;
    }

    private void resetGestureState(@NonNull CoordinatorLayout parent, @NonNull MotionEvent event) {
        boolean isExpanded = getState() == STATE_EXPANDED;
        gestureStartedInExpandedTarget = isExpanded
                && isEventInsideTargetForGesture(parent, fullscreenSwipeTargetView, event, true);
        gestureStartedInPinchTarget = isExpanded
                && isEventInsideTargetForGesture(parent, fullscreenSwipeTargetView, event, false);
        handledVerticalSwipe = false;
        interceptingPortraitSwipeUp = false;
        interceptingLandscapeSwipeDown = false;
        interceptingPinch = false;
        pinchUsedInGesture = false;
        pinchTriggered = false;
        cumulativePinchScale = 1f;
        downX = event.getX();
        downY = event.getY();
    }

    @Override
    public boolean onInterceptTouchEvent(@NonNull CoordinatorLayout parent, @NonNull V child, @NonNull MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            resetGestureState(parent, event);
        }
        if (getState() == STATE_COLLAPSED) {
            // Collapsed mini-player is freely draggable in 2D and tapped to expand via MiniPlayerTouchHelper.
            return false;
        }
        if (passThroughExpandedTarget && gestureStartedInExpandedTarget) {
            // Let the WebView/iframe own all touches inside the player stage (scrolling popups, native controls).
            return false;
        }
        if (shouldTrackPinch()) {
            pinchDetector.onTouchEvent(event);
            if (event.getPointerCount() >= 2) {
                pinchUsedInGesture = true;
                interceptingPinch = true;
                interceptingLandscapeSwipeDown = false;
                return true;
            }
        }
        if (shouldForwardToVerticalDetector() && verticalSwipeDetector.onTouchEvent(event)) {
            return true;
        }
        if (!landscapeFullscreenMode) {
            if (gestureStartedInExpandedTarget
                    && swipeUpEnabled
                    && !handledVerticalSwipe
                    && !pinchUsedInGesture
                    && action == MotionEvent.ACTION_MOVE) {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (-dy > portraitInterceptPx && -dy > Math.abs(dx) * 1.3f) {
                    interceptingPortraitSwipeUp = true;
                    return true;
                }
            }
            return super.onInterceptTouchEvent(parent, child, event);
        }

        if (gestureStartedInExpandedTarget
                && swipeDownLandscapeEnabled
                && !handledVerticalSwipe
                && !pinchUsedInGesture
                && action == MotionEvent.ACTION_MOVE) {
            float dx = event.getX() - downX;
            float dy = event.getY() - downY;
            if (dy > landscapeInterceptPx && dy > Math.abs(dx) * 1.6f) {
                interceptingLandscapeSwipeDown = true;
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(@NonNull CoordinatorLayout parent, @NonNull V child, @NonNull MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            resetGestureState(parent, event);
        }
        if (getState() == STATE_COLLAPSED) {
            return false;
        }
        if (passThroughExpandedTarget && gestureStartedInExpandedTarget) {
            return false;
        }
        if (shouldTrackPinch()) {
            pinchDetector.onTouchEvent(event);
            if (event.getPointerCount() >= 2) {
                pinchUsedInGesture = true;
                interceptingPinch = true;
                interceptingLandscapeSwipeDown = false;
            }
            if (interceptingPinch) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    interceptingPinch = false;
                }
                return true;
            }
        }
        if (shouldForwardToVerticalDetector() && verticalSwipeDetector.onTouchEvent(event)) {
            return true;
        }
        if (interceptingPortraitSwipeUp) {
            if (!handledVerticalSwipe
                    && swipeUpEnabled
                    && onSwipeUpListener != null
                    && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (-dy > portraitSwipeThresholdPx && -dy > Math.abs(dx) * 1.25f) {
                    handledVerticalSwipe = true;
                    onSwipeUpListener.onSwipeUp();
                }
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                interceptingPortraitSwipeUp = false;
            }
            return true;
        }
        if (landscapeFullscreenMode) {
            if ((interceptingLandscapeSwipeDown || gestureStartedInExpandedTarget)
                    && swipeDownLandscapeEnabled
                    && !handledVerticalSwipe
                    && !pinchUsedInGesture
                    && onSwipeDownLandscapeListener != null
                    && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (dy > landscapeDragThresholdPx && dy > Math.abs(dx) * 1.5f) {
                    handledVerticalSwipe = true;
                    onSwipeDownLandscapeListener.onSwipeDownInLandscape();
                }
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                interceptingLandscapeSwipeDown = false;
            }
            return true;
        }
        return super.onTouchEvent(parent, child, event);
    }

    private boolean shouldTrackPinch() {
        return pinchDetector != null
                && gestureStartedInPinchTarget
                && landscapeFullscreenMode
                && pinchEnabled
                && onPinchZoomListener != null;
    }

    private boolean shouldForwardToVerticalDetector() {
        return verticalSwipeDetector != null
                && gestureStartedInExpandedTarget
                && !handledVerticalSwipe
                && !pinchUsedInGesture
                && (landscapeFullscreenMode ? swipeDownLandscapeEnabled : swipeUpEnabled);
    }

    private boolean isEventInsideTargetForGesture(
            @NonNull CoordinatorLayout parent,
            @Nullable View target,
            @NonNull MotionEvent event,
            boolean cropLandscapeBottomStrip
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
        if (cropLandscapeBottomStrip && landscapeFullscreenMode) {
            // Keep bottom scrubber/controls strip safe from accidental swipe-down exits.
            height = Math.round(height * 0.84f);
        }
        hitRect.set(left, top, left + width, top + height);
        return hitRect.contains((int) event.getX(), (int) event.getY());
    }
}
