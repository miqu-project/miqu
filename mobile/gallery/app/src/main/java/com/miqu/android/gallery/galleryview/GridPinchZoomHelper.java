package com.miqu.android.gallery.galleryview;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.miqu.android.gallery.R;

import java.util.List;
import java.util.Map;

/**
 * Coordinates Google Photos-style pinch-to-zoom grid density transitions (single frozen initial
 * snapshot on top + live {@link RecyclerView} scaling/fading underneath) as well as the focal-punch
 * zoom-to-viewer gesture when pinching past {@code minColumns}.
 */
public class GridPinchZoomHelper {

    public interface Host {
        int getCurrentColumns();
        void setCurrentColumns(int columns);
        boolean shouldShowHeaders();
        List<GalleryMediaItem> getCachedMedia();
        Map<Integer, List<GalleryListItem>> getLayoutCache();
        void onFocalPunchLaunch(int mediaIndex, long mediaId, @NonNull ImageView focalPunchView);
    }

    private static final int ZOOM_ANIM_DURATION = 200;
    private static final float LAUNCH_THRESHOLD = 1.1f;

    private final Activity activity;
    private final RecyclerView recyclerView;
    private final GridLayoutManager layoutManager;
    private final GalleryViewAdapter adapter;
    private final ImageView zoomOverlayInitial;
    private final GalleryPreferences preferences;
    private final Host host;
    private final int minColumns;
    private final int maxColumns;

    private Bitmap bitmapInitial;
    private boolean active = false;
    private int initialColumns;
    private int lockedTargetColumns = -1;
    private int focalMediaIdx = -1;
    private float pinchFocusX;
    private float pinchFocusY;

    // Gesture & focal punch state
    private ImageView focalPunchView;
    private float focalInitialX, focalInitialY;
    private float lastPinchAngle = Float.NaN;
    private float cumulativeScale = 1.0f;
    private float rawCumulativeScale = 1.0f;
    private boolean isScaling = false;
    private boolean isAnimatingZoom = false;
    private int pinchedMediaIndex = -1;
    private long pinchedMediaId = -1;

    public GridPinchZoomHelper(
            @NonNull Activity activity,
            @NonNull RecyclerView recyclerView,
            @NonNull GridLayoutManager layoutManager,
            @NonNull GalleryViewAdapter adapter,
            @NonNull ImageView zoomOverlayInitial,
            @NonNull GalleryPreferences preferences,
            @NonNull Host host,
            int minColumns,
            int maxColumns) {
        this.activity = activity;
        this.recyclerView = recyclerView;
        this.layoutManager = layoutManager;
        this.adapter = adapter;
        this.zoomOverlayInitial = zoomOverlayInitial;
        this.preferences = preferences;
        this.host = host;
        this.minColumns = minColumns;
        this.maxColumns = maxColumns;
    }

    @Nullable
    public ImageView getFocalPunchView() {
        return focalPunchView;
    }

    public void clearFocalPunch() {
        focalPunchView = (ImageView) GridTransitionHelper.detachOverlayView(focalPunchView);
    }

    @SuppressLint("ClickableViewAccessibility")
    public void attach() {
        Runnable finishPinchGesture = () -> {
            if (!isScaling) return;
            isScaling = false;
            recyclerView.suppressLayout(false);
            recyclerView.requestDisallowInterceptTouchEvent(false);

            if (focalPunchView != null) {
                if (focalPunchView.getScaleX() >= LAUNCH_THRESHOLD && pinchedMediaIndex != -1) {
                    focalPunchView.animate().rotation(0f).setDuration(ZOOM_ANIM_DURATION).start();
                    ImageView launchedView = focalPunchView;
                    host.onFocalPunchLaunch(pinchedMediaIndex, pinchedMediaId, launchedView);
                    launchedView.postDelayed(this::clearFocalPunch, 500);
                } else {
                    focalPunchView.animate()
                            .translationX(0).translationY(0)
                            .scaleX(1.0f).scaleY(1.0f)
                            .rotation(0f).alpha(0f)
                            .setDuration(250)
                            .setInterpolator(new DecelerateInterpolator())
                            .withEndAction(this::clearFocalPunch)
                            .start();
                }
                return;
            }

            if (!active) return;
            isAnimatingZoom = true;
            finish(cumulativeScale, () -> isAnimatingZoom = false);
        };

        ScaleGestureDetector detector = new ScaleGestureDetector(activity,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(@NonNull ScaleGestureDetector d) {
                        if (isScaling) return true;
                        cumulativeScale = 1.0f;
                        rawCumulativeScale = 1.0f;
                        initialColumns = host.getCurrentColumns();
                        isScaling = true;

                        long now = SystemClock.uptimeMillis();
                        MotionEvent cancelEvent = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0.0f, 0.0f, 0);
                        recyclerView.onTouchEvent(cancelEvent);
                        cancelEvent.recycle();

                        if (initialColumns > minColumns) {
                            begin(d.getFocusX(), d.getFocusY(), initialColumns);
                        }
                        return true;
                    }

                    @Override
                    public boolean onScale(@NonNull ScaleGestureDetector d) {
                        float rawScaleFactor = d.getScaleFactor();
                        rawCumulativeScale *= rawScaleFactor;
                        float dampenedScaleFactor = 1.0f + ((rawScaleFactor - 1.0f) * 0.35f);
                        cumulativeScale *= dampenedScaleFactor;

                        if (focalPunchView != null || (initialColumns <= minColumns && rawCumulativeScale > 1.0f)) {
                            if (active) cleanup();
                            float focusX = d.getFocusX();
                            float focusY = d.getFocusY();

                            if (focalPunchView == null) {
                                View child = recyclerView.findChildViewUnder(focusX, focusY);
                                if (child != null) {
                                    int adapterPos = recyclerView.getChildAdapterPosition(child);
                                    if (adapterPos != -1) {
                                        GalleryListItem item = adapter.getItemList().get(adapterPos);
                                        if (item.isMedia()) {
                                            pinchedMediaIndex = item.mediaIndex;
                                            pinchedMediaId = item.media.id;
                                            prepareFocalPunch(child, focusX, focusY);
                                            recyclerView.suppressLayout(true);
                                            recyclerView.requestDisallowInterceptTouchEvent(true);
                                        }
                                    }
                                }
                            }

                            if (focalPunchView != null) {
                                focalPunchView.setTranslationX(focusX - focalInitialX);
                                focalPunchView.setTranslationY(focusY - focalInitialY);
                                focalPunchView.setScaleX(rawCumulativeScale);
                                focalPunchView.setScaleY(rawCumulativeScale);
                            }
                            cumulativeScale = 1.0f;
                            return true;
                        }

                        if (!active && Math.abs(1.0f - cumulativeScale) > 0.005f) {
                            begin(d.getFocusX(), d.getFocusY(), initialColumns);
                        }
                        if (active) {
                            recyclerView.requestDisallowInterceptTouchEvent(true);
                            onScaleStep(cumulativeScale);
                        }
                        return true;
                    }
                });

        recyclerView.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            int activePointers = event.getPointerCount();
            if (action == MotionEvent.ACTION_POINTER_UP) activePointers--;
            else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) activePointers = 0;

            if (isAnimatingZoom) return true;

            if (event.getPointerCount() >= 2) {
                float dx = event.getX(1) - event.getX(0);
                float dy = event.getY(1) - event.getY(0);
                float currentAngle = (float) Math.toDegrees(Math.atan2(dy, dx));

                if (Float.isNaN(lastPinchAngle) || action == MotionEvent.ACTION_POINTER_DOWN) {
                    lastPinchAngle = currentAngle;
                } else {
                    float deltaAngle = currentAngle - lastPinchAngle;
                    if (deltaAngle > 180f) deltaAngle -= 360f;
                    else if (deltaAngle < -180f) deltaAngle += 360f;

                    if (focalPunchView != null) {
                        focalPunchView.setRotation(focalPunchView.getRotation() + deltaAngle);
                    }
                    lastPinchAngle = currentAngle;
                }
            } else {
                lastPinchAngle = Float.NaN;
            }

            detector.onTouchEvent(event);
            boolean wasScaling = isScaling;
            if (isScaling && activePointers < 2) finishPinchGesture.run();
            return event.getPointerCount() > 1 || isScaling || wasScaling;
        });
    }

    private void prepareFocalPunch(View child, float focusX, float focusY) {
        try {
            ImageView originalImage = child.findViewById(R.id.imageView);
            if (originalImage == null || originalImage.getDrawable() == null) return;

            focalPunchView = new ImageView(activity);
            focalPunchView.setImageDrawable(originalImage.getDrawable());
            focalPunchView.setScaleType(originalImage.getScaleType());

            int[] loc = new int[2];
            child.getLocationOnScreen(loc);
            focalInitialX = focusX;
            focalInitialY = focusY;

            ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(child.getWidth(), child.getHeight());
            params.leftMargin = loc[0];
            params.topMargin = loc[1];
            focalPunchView.setElevation(100f);
            root.addView(focalPunchView, params);
        } catch (Exception ignored) {}
    }

    private void begin(float focusX, float focusY, int currentColumns) {
        if (active) return;
        active = true;
        initialColumns = currentColumns;
        lockedTargetColumns = -1;
        pinchFocusX = focusX;
        pinchFocusY = focusY;
        focalMediaIdx = findMediaIndexNear(focusX, focusY);

        captureInitialSnapshot();

        recyclerView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        recyclerView.setPivotX(focusX);
        recyclerView.setPivotY(focusY);
        recyclerView.setScaleX(1.0f);
        recyclerView.setScaleY(1.0f);
        recyclerView.setAlpha(0.0f);
    }

    private void onScaleStep(float scale) {
        if (!active) return;

        boolean isOutOfBoundsOut = initialColumns >= maxColumns && scale < 1.0f;
        int targetCols = initialColumns;
        if (!isOutOfBoundsOut) {
            if (scale > 1.005f) {
                targetCols = stepColumns(initialColumns, -1);
            } else if (scale < 0.995f) {
                targetCols = stepColumns(initialColumns, 1);
            }
        }

        if (targetCols != host.getCurrentColumns()) {
            lockedTargetColumns = targetCols;
            recyclerView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            switchColumnsAnchored(targetCols);
        }

        zoomOverlayInitial.setScaleX(scale);
        zoomOverlayInitial.setScaleY(scale);

        if (targetCols != initialColumns) {
            float exactVisualTargetScale = (float) initialColumns / targetCols;
            float targetScaleDiff = Math.abs(1.0f - exactVisualTargetScale);
            float diff = Math.abs(1.0f - scale);
            float linearProgress = targetScaleDiff > 0f ? Math.min(1.0f, diff / targetScaleDiff) : 0f;
            float progress = linearProgress * linearProgress * (3f - 2f * linearProgress);

            zoomOverlayInitial.setAlpha(1.0f - progress);

            float targetStartScale = (float) targetCols / initialColumns;
            float currentTargetScale = targetStartScale + (1.0f - targetStartScale) * progress;
            recyclerView.setAlpha(progress);
            recyclerView.setScaleX(currentTargetScale);
            recyclerView.setScaleY(currentTargetScale);
        } else {
            zoomOverlayInitial.setAlpha(1.0f);
            recyclerView.setAlpha(0.0f);
        }
    }

    private void finish(float scale, @NonNull Runnable onAnimationEnd) {
        if (!active) {
            onAnimationEnd.run();
            return;
        }

        int currentCols = host.getCurrentColumns();
        boolean scaleDirectionMatchesTarget = lockedTargetColumns == -1
                || (lockedTargetColumns < initialColumns && scale >= 1.0f)
                || (lockedTargetColumns > initialColumns && scale <= 1.0f);

        boolean committed = Math.abs(1.0f - scale) > 0.04f
                && currentCols != initialColumns
                && scaleDirectionMatchesTarget;

        if (!committed) {
            if (currentCols != initialColumns) {
                switchColumnsAnchored(initialColumns);
            }
            zoomOverlayInitial.animate()
                    .alpha(1.0f)
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(ZOOM_ANIM_DURATION)
                    .start();
            recyclerView.animate()
                    .alpha(0.0f)
                    .setDuration(ZOOM_ANIM_DURATION)
                    .withEndAction(() -> {
                        cleanup();
                        onAnimationEnd.run();
                    })
                    .start();
        } else {
            zoomOverlayInitial.animate()
                    .alpha(0.0f)
                    .setDuration(ZOOM_ANIM_DURATION)
                    .start();
            recyclerView.animate()
                    .alpha(1.0f)
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(ZOOM_ANIM_DURATION)
                    .withEndAction(() -> {
                        cleanup();
                        onAnimationEnd.run();
                    })
                    .start();
        }
    }

    private void cleanup() {
        active = false;
        lockedTargetColumns = -1;
        focalMediaIdx = -1;
        zoomOverlayInitial.animate().cancel();
        recyclerView.animate().cancel();
        zoomOverlayInitial.setVisibility(View.GONE);
        zoomOverlayInitial.setLayerType(View.LAYER_TYPE_NONE, null);
        recyclerView.setAlpha(1.0f);
        recyclerView.setScaleX(1.0f);
        recyclerView.setScaleY(1.0f);
        recyclerView.setLayerType(View.LAYER_TYPE_NONE, null);
        recyclerView.requestDisallowInterceptTouchEvent(false);
    }

    public void release() {
        clearFocalPunch();
        if (bitmapInitial != null && !bitmapInitial.isRecycled()) {
            bitmapInitial.recycle();
        }
        bitmapInitial = null;
    }

    private int stepColumns(int current, int delta) {
        int[] modes = GalleryPreferences.COLUMN_MODES;
        int idx = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == current) {
                idx = i;
                break;
            }
        }
        int nextIdx = Math.max(0, Math.min(modes.length - 1, idx + delta));
        return modes[nextIdx];
    }

    private void switchColumnsAnchored(int newColumns) {
        host.setCurrentColumns(newColumns);
        preferences.saveColumnCount(newColumns);

        Map<Integer, List<GalleryListItem>> cache = host.getLayoutCache();
        List<GalleryListItem> newData = cache.get(newColumns);
        if (newData == null) {
            int sw = activity.getResources().getDisplayMetrics().widthPixels;
            int sh = activity.getResources().getDisplayMetrics().heightPixels;
            newData = SmartLayoutEngine.process(
                    host.getCachedMedia(), newColumns, sw, sh, host.shouldShowHeaders());
            cache.put(newColumns, newData);
        }

        if (newData != null) {
            adapter.updateListFast(newData);
            if (focalMediaIdx != -1) {
                int newAdapterPos = adapter.getAdapterPositionForMediaIndex(focalMediaIdx);
                if (newAdapterPos != -1 && newAdapterPos < newData.size()) {
                    int itemH = newData.get(newAdapterPos).targetHeight;
                    int offset = Math.round(pinchFocusY - (itemH > 0 ? itemH * 0.5f : recyclerView.getHeight() / 3f));
                    layoutManager.scrollToPositionWithOffset(newAdapterPos, offset);
                }
            }
        }
    }

    private int findMediaIndexNear(float x, float y) {
        View target = recyclerView.findChildViewUnder(x, y);
        if (target == null) {
            target = recyclerView.findChildViewUnder(recyclerView.getWidth() * 0.5f, recyclerView.getHeight() * 0.5f);
        }
        if (target == null) return -1;

        int pos = recyclerView.getChildAdapterPosition(target);
        List<GalleryListItem> items = adapter.getItemList();
        if (pos == RecyclerView.NO_POSITION || pos >= items.size()) return -1;

        int mediaIdx = items.get(pos).mediaIndex;
        int offset = 1;
        while (mediaIdx == -1 && (pos + offset < items.size() || pos - offset >= 0)) {
            if (pos + offset < items.size()) {
                mediaIdx = items.get(pos + offset).mediaIndex;
            }
            if (mediaIdx == -1 && pos - offset >= 0) {
                mediaIdx = items.get(pos - offset).mediaIndex;
            }
            offset++;
        }
        return mediaIdx;
    }

    private void captureInitialSnapshot() {
        try {
            int w = recyclerView.getWidth();
            int h = recyclerView.getHeight();
            if (w <= 0 || h <= 0) {
                zoomOverlayInitial.setVisibility(View.GONE);
                return;
            }
            if (bitmapInitial == null || bitmapInitial.getWidth() != w || bitmapInitial.getHeight() != h) {
                if (bitmapInitial != null && !bitmapInitial.isRecycled()) {
                    bitmapInitial.recycle();
                }
                bitmapInitial = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            }
            Canvas canvas = new Canvas(bitmapInitial);
            canvas.drawColor(MaterialColors.getColor(recyclerView, android.R.attr.colorBackground));
            recyclerView.draw(canvas);

            zoomOverlayInitial.setImageBitmap(bitmapInitial);
            zoomOverlayInitial.setAlpha(1.0f);
            zoomOverlayInitial.setScaleX(1.0f);
            zoomOverlayInitial.setScaleY(1.0f);
            zoomOverlayInitial.setPivotX(pinchFocusX);
            zoomOverlayInitial.setPivotY(pinchFocusY);
            zoomOverlayInitial.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            zoomOverlayInitial.setVisibility(View.VISIBLE);
        } catch (Exception e) {
            zoomOverlayInitial.setVisibility(View.GONE);
        }
    }
}
