package com.anis.android.watch.nativeplayer;

import android.app.Activity;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

import androidx.annotation.NonNull;

/**
 * Clean gesture handler for the left/right player zones:
 * - Single tap: toggle player controls (or show unlock pill if locked)
 * - Double tap: seek -10s / +10s
 * - Long press: temporary 2.0x speed hold until finger release
 */
public final class PlayerStageTouchHelper {

    public interface Host {
        boolean isControlsLocked();
        void onShowUnlockPill();
        void onToggleControls();
        void onSeekSeconds(int deltaSeconds);
        void onTempSpeedHoldStart();
        void onTempSpeedHoldEnd();
        void onShowGestureBadge(@NonNull String text);
        void onHideGestureBadge();
    }

    private PlayerStageTouchHelper() {}

    public static void attach(
            @NonNull Activity activity,
            @NonNull View zoneView,
            boolean isLeftZone,
            @NonNull Host host
    ) {
        final boolean[] isLongPressSpeedActive = {false};

        GestureDetector detector = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(@NonNull MotionEvent e) {
                return true;
            }

            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                if (host.isControlsLocked()) {
                    host.onShowUnlockPill();
                    return true;
                }
                host.onSeekSeconds(isLeftZone ? -10 : 10);
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                if (host.isControlsLocked()) {
                    host.onShowUnlockPill();
                    return true;
                }
                host.onToggleControls();
                return true;
            }

            @Override
            public void onLongPress(@NonNull MotionEvent e) {
                if (host.isControlsLocked()) {
                    return;
                }
                isLongPressSpeedActive[0] = true;
                ViewParent parent = zoneView.getParent();
                if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
                host.onTempSpeedHoldStart();
                host.onShowGestureBadge("2.0x ▶▶");
            }
        });

        zoneView.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
                    && isLongPressSpeedActive[0]) {
                isLongPressSpeedActive[0] = false;
                host.onTempSpeedHoldEnd();
                host.onHideGestureBadge();
            }
            return detector.onTouchEvent(event);
        });
    }
}
