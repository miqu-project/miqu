package com.anis.android.watch.home.homeutils;

import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;

/**
 * Touch handler for the floating compact 16:9 mini-player.
 * Supports crisp single-tap anywhere (outside overlay action buttons) to expand,
 * and free 2D drag + gentle bounded coast anywhere across the screen.
 */
public final class MiniPlayerTouchHelper {

    public interface Host {
        boolean isCollapsed();
        void onExpand();
        void computeDragBounds(@NonNull RectF outBounds);
        void onFloatingTranslationChanged(float tx, float ty);
    }

    private MiniPlayerTouchHelper() {}

    public static void attach(
            @NonNull View miniPlayerOverlay,
            @NonNull View dragTargetView,
            @NonNull Host host
    ) {
        final int touchSlop = ViewConfiguration.get(miniPlayerOverlay.getContext()).getScaledTouchSlop();
        final RectF dragBounds = new RectF();

        final float[] downX = {0f};
        final float[] downY = {0f};
        final float[] startTx = {0f};
        final float[] startTy = {0f};
        final boolean[] isDragging = {false};
        final VelocityTracker[] tracker = {null};

        miniPlayerOverlay.setOnTouchListener((v, event) -> {
            if (!host.isCollapsed()) {
                recycleTracker(tracker);
                isDragging[0] = false;
                return false;
            }

            int action = event.getActionMasked();
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    dragTargetView.animate().cancel();
                    downX[0] = event.getRawX();
                    downY[0] = event.getRawY();
                    startTx[0] = dragTargetView.getTranslationX();
                    startTy[0] = dragTargetView.getTranslationY();
                    isDragging[0] = false;
                    host.computeDragBounds(dragBounds);
                    recycleTracker(tracker);
                    tracker[0] = VelocityTracker.obtain();
                    tracker[0].addMovement(event);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (tracker[0] != null) {
                        tracker[0].addMovement(event);
                    }
                    float dx = event.getRawX() - downX[0];
                    float dy = event.getRawY() - downY[0];

                    if (!isDragging[0]) {
                        if ((dx * dx + dy * dy) > (touchSlop * touchSlop)) {
                            isDragging[0] = true;
                            ViewParent parent = v.getParent();
                            if (parent != null) {
                                parent.requestDisallowInterceptTouchEvent(true);
                            }
                        } else {
                            return true;
                        }
                    }

                    float nextTx = clamp(startTx[0] + dx, dragBounds.left, dragBounds.right);
                    float nextTy = clamp(startTy[0] + dy, dragBounds.top, dragBounds.bottom);
                    dragTargetView.setTranslationX(nextTx);
                    dragTargetView.setTranslationY(nextTy);
                    host.onFloatingTranslationChanged(nextTx, nextTy);
                    return true;

                case MotionEvent.ACTION_UP:
                    float vx = 0f;
                    float vy = 0f;
                    if (tracker[0] != null) {
                        tracker[0].addMovement(event);
                        tracker[0].computeCurrentVelocity(1000);
                        vx = tracker[0].getXVelocity();
                        vy = tracker[0].getYVelocity();
                    }
                    recycleTracker(tracker);

                    if (isDragging[0]) {
                        isDragging[0] = false;
                        host.computeDragBounds(dragBounds);
                        float coastTx = clamp(
                                dragTargetView.getTranslationX() + vx * 0.08f,
                                dragBounds.left,
                                dragBounds.right
                        );
                        float coastTy = clamp(
                                dragTargetView.getTranslationY() + vy * 0.08f,
                                dragBounds.top,
                                dragBounds.bottom
                        );
                        host.onFloatingTranslationChanged(coastTx, coastTy);
                        float distSq = sq(coastTx - dragTargetView.getTranslationX())
                                + sq(coastTy - dragTargetView.getTranslationY());
                        if (distSq > 4f) {
                            dragTargetView.animate()
                                    .translationX(coastTx)
                                    .translationY(coastTy)
                                    .setDuration(140L)
                                    .setInterpolator(new DecelerateInterpolator())
                                    .start();
                        } else {
                            dragTargetView.setTranslationX(coastTx);
                            dragTargetView.setTranslationY(coastTy);
                        }
                        return true;
                    }

                    host.onExpand();
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    recycleTracker(tracker);
                    if (isDragging[0]) {
                        isDragging[0] = false;
                        host.onFloatingTranslationChanged(
                                dragTargetView.getTranslationX(),
                                dragTargetView.getTranslationY()
                        );
                    }
                    return false;
            }
            return false;
        });
    }

    private static float clamp(float value, float min, float max) {
        if (min > max) return min;
        return Math.max(min, Math.min(max, value));
    }

    private static float sq(float v) {
        return v * v;
    }

    private static void recycleTracker(VelocityTracker[] holder) {
        if (holder[0] != null) {
            holder[0].recycle();
            holder[0] = null;
        }
    }
}
