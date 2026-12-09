package com.miqu.android.gallery.main.all;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.view.ActionMode;
import androidx.core.app.ActivityOptionsCompat;
import androidx.core.app.SharedElementCallback;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.galleryview.GalleryListItem;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.galleryview.GalleryPreferences;
import com.miqu.android.gallery.galleryview.GalleryViewAdapter;
import com.miqu.android.gallery.galleryview.SelectionModeListener;
import com.miqu.android.gallery.galleryview.SmartLayoutEngine;
import com.miqu.android.gallery.medialoader.MediaLoader;
import com.miqu.android.gallery.utils.MediaShareUtils;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.miqu.android.gallery.viewers.ViewerActivity;
import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AllFragment extends Fragment {

    private static final int TOTAL_SPANS = 60;
    private static final int MIN_COLUMNS = 3;
    private static final int MAX_COLUMNS = 5;
    private static final int DEFAULT_COLUMNS = 4;
    private static final int ZOOM_ANIM_DURATION = 200;
    private static final float LAUNCH_THRESHOLD = 1.1f;
    private static final String ALBUM_ID = "all"; // Use a constant for the pool key

    // Components
    private ImageView zoomOverlayInitial;
    private ImageView zoomOverlayTarget;
    private GalleryPreferences galleryPreferences;
    private ExecutorService executorService;
    private GalleryViewAdapter adapter;
    private RecyclerView recyclerView;
    private GridLayoutManager layoutManager;
    private boolean isTransitioning = false;

    // State Variables
    private int currentColumns = DEFAULT_COLUMNS;
    private int clickedMediaIndex = -1;
    private long pinchedId = -1;

    // Focal Punch State
    private ImageView focalPunchView;
    private float focalInitialX, focalInitialY;
    private float lastPinchAngle = Float.NaN;

    // Zoom State
    private float cumulativeScale = 1.0f;
    private float rawCumulativeScale = 1.0f;
    private float pinchFocusX, pinchFocusY;
    private boolean isScaling = false;
    private boolean isAnimatingZoom = false;
    private int initialColumns;
    private int lockedTargetColumns = -1;
    private boolean isCapturingTarget = false;
    private boolean hasCapturedTarget = false;

    // Memory Optimization: Reusable Bitmaps
    private Bitmap bitmapInitial;
    private Bitmap bitmapTarget;

    // Data Caches
    private List<GalleryMediaItem> cachedMedia = new ArrayList<>();
    private final Map<Integer, List<GalleryListItem>> layoutCache = new HashMap<>();
    private java.util.concurrent.Future<?> currentLoadTask;
    private ActionMode actionMode;
    private List<Uri> pendingActionUris = new ArrayList<>();

    private final ActivityResultLauncher<IntentSenderRequest> mediaActionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && !pendingActionUris.isEmpty()) {
                    removeItemsFromUI(new ArrayList<>(pendingActionUris));
                    if (actionMode != null) actionMode.finish();
                }
                pendingActionUris.clear();
            });

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_all, container, false);

        galleryPreferences = new GalleryPreferences(requireContext());
        currentColumns = galleryPreferences.getColumnCount();

        recyclerView = view.findViewById(R.id.recycler_view_all);
        zoomOverlayInitial = view.findViewById(R.id.zoomOverlayInitial);
        zoomOverlayTarget = view.findViewById(R.id.zoomOverlayTarget);

        recyclerView.setItemAnimator(null);
        recyclerView.setHasFixedSize(true);
        recyclerView.setItemViewCacheSize(20);
        recyclerView.setDrawingCacheEnabled(true);
        recyclerView.setDrawingCacheQuality(View.DRAWING_CACHE_QUALITY_HIGH);


        RecyclerView.RecycledViewPool pool = new RecyclerView.RecycledViewPool();
        pool.setMaxRecycledViews(GalleryListItem.TYPE_MEDIA, 50);
        recyclerView.setRecycledViewPool(pool);

        recyclerView.post(() -> {
            int w = recyclerView.getWidth();
            int h = recyclerView.getHeight();
            if (w > 0 && h > 0) {
                bitmapInitial = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                bitmapTarget = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            }
        });

        layoutManager = new GridLayoutManager(requireContext(), TOTAL_SPANS);
        layoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                if (adapter != null && position < adapter.getItemList().size()) {
                    return adapter.getItemList().get(position).spanSize;
                }
                return 1;
            }
        });
        recyclerView.setLayoutManager(layoutManager);

        adapter = new GalleryViewAdapter(requireContext(), new ArrayList<>(),
                (item, adapterPos, mediaIdx, imageView, transName) -> {
                    if (isTransitioning) return;
                    isTransitioning = true;
                    this.clickedMediaIndex = mediaIdx;

                    Intent intent = new Intent(requireContext(), ViewerActivity.class);
                    intent.putExtra("clicked_position", mediaIdx);
                    intent.putExtra("clicked_id", item.id);
                    intent.putExtra("album_id", ALBUM_ID);

                    startActivity(intent, ActivityOptionsCompat.makeSceneTransitionAnimation(requireActivity(), imageView, transName).toBundle());
                    recyclerView.postDelayed(() -> isTransitioning = false, 1000);
                },
                new SelectionModeListener() {
                    @Override
                    public void onSelectionChanged(int selectedCount) {
                        if (selectedCount > 0) {
                            if (actionMode == null && getActivity() instanceof AppCompatActivity) {
                                actionMode = ((AppCompatActivity) getActivity()).startSupportActionMode(actionModeCallback);
                            }
                            if (actionMode != null) {
                                actionMode.setTitle(selectedCount + " Selected");
                            }
                        } else if (actionMode != null) {
                            actionMode.finish();
                        }
                    }
                });

        recyclerView.setAdapter(adapter);

        setupOptionsMenu();
        setupSharedElementCallback();
        setupPinchToZoom();

        executorService = Executors.newSingleThreadExecutor();
        loadMedia(view.findViewById(R.id.progressBar));

        return view;
    }

    private void setupSharedElementCallback() {
        requireActivity().setExitSharedElementCallback(new SharedElementCallback() {
            @Override
            public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
                if (clickedMediaIndex != -1) {
                    String transitionName = "media_" + clickedMediaIndex;
                    if (focalPunchView != null) {
                        names.clear();
                        names.add(transitionName);
                        sharedElements.clear();
                        sharedElements.put(transitionName, focalPunchView);
                    } else if (adapter != null) {
                        int adapterPos = adapter.getAdapterPositionForMediaIndex(clickedMediaIndex);
                        if (adapterPos != -1) {
                            RecyclerView.ViewHolder holder = recyclerView.findViewHolderForAdapterPosition(adapterPos);
                            if (holder instanceof GalleryViewAdapter.MediaViewHolder) {
                                View sharedView = ((GalleryViewAdapter.MediaViewHolder) holder).imageView;
                                names.clear();
                                names.add(transitionName);
                                sharedElements.clear();
                                sharedElements.put(transitionName, sharedView);
                            }
                        }
                    }
                }
            }
        });
    }

    private void loadMedia(ProgressBar pb) {
        if (pb != null) pb.setVisibility(View.VISIBLE);
        if (currentLoadTask != null) currentLoadTask.cancel(true);
        currentLoadTask = executorService.submit(() -> {
            cachedMedia = new MediaLoader().getMediaForAlbum(requireContext(), ALBUM_ID);

            // ==========================================
            // FIX: Using the Keyed SharedMediaPool
            // ==========================================
            List<GalleryMediaItem> albumPool = SharedMediaPool.getPool(ALBUM_ID);
            albumPool.clear();
            albumPool.addAll(cachedMedia);

            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;

            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh);
            layoutCache.clear();
            layoutCache.put(currentColumns, activeLayout);

            if (isAdded()) requireActivity().runOnUiThread(() -> {
                if (pb != null) pb.setVisibility(View.GONE);
                adapter.updateList(activeLayout);
            });
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupPinchToZoom() {
        Runnable finishPinchGesture = () -> {
            if (!isScaling) return;
            isScaling = false;

            recyclerView.suppressLayout(false);
            recyclerView.requestDisallowInterceptTouchEvent(false);
            if (focalPunchView != null) {
                if (focalPunchView.getScaleX() >= LAUNCH_THRESHOLD && clickedMediaIndex != -1) {
                    if (isTransitioning) return;
                    isTransitioning = true;

                    focalPunchView.animate().rotation(0f).setDuration(200).start();
                    Intent intent = new Intent(requireContext(), ViewerActivity.class);
                    intent.putExtra("clicked_position", clickedMediaIndex);
                    String transitionName = "media_" + clickedMediaIndex;
                    intent.putExtra("clicked_id", pinchedId);
                    intent.putExtra("album_id", ALBUM_ID);
                    startActivity(intent, ActivityOptionsCompat.makeSceneTransitionAnimation(
                            requireActivity(), focalPunchView, transitionName).toBundle());

                    focalPunchView.postDelayed(() -> {
                        if (focalPunchView != null) {
                            ViewGroup root = (ViewGroup) focalPunchView.getParent();
                            if (root != null) root.removeView(focalPunchView);
                            focalPunchView = null;
                        }
                        isTransitioning = false;
                    }, 500);
                } else {
                    focalPunchView.animate()
                            .translationX(0)
                            .translationY(0)
                            .scaleX(1.0f)
                            .scaleY(1.0f)
                            .rotation(0f)
                            .alpha(0f)
                            .setDuration(250)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator())
                            .withEndAction(() -> {
                                if (focalPunchView != null) {
                                    ViewGroup root = (ViewGroup) focalPunchView.getParent();
                                    if (root != null) root.removeView(focalPunchView);
                                    focalPunchView = null;
                                }
                            })
                            .start();
                }
                return;
            }

            if (zoomOverlayInitial.getVisibility() != View.VISIBLE) return;

            isAnimatingZoom = true;

            boolean scaleDirectionMatchesTarget = lockedTargetColumns == -1
                    || (lockedTargetColumns < initialColumns && cumulativeScale >= 1.0f)
                    || (lockedTargetColumns > initialColumns && cumulativeScale <= 1.0f);

            boolean committed = Math.abs(1.0f - cumulativeScale) > 0.04f
                    && currentColumns != initialColumns
                    && scaleDirectionMatchesTarget;

            if (!committed) {
                if (currentColumns != initialColumns) performSnap(initialColumns);
                zoomOverlayInitial.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(ZOOM_ANIM_DURATION).start();
                if (hasCapturedTarget) zoomOverlayTarget.animate().alpha(0f).setDuration(ZOOM_ANIM_DURATION).start();
                recyclerView.postDelayed(this::cleanupZoomState, ZOOM_ANIM_DURATION);
            } else {
                zoomOverlayInitial.animate().alpha(0f).setDuration(ZOOM_ANIM_DURATION).start();
                zoomOverlayTarget.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(ZOOM_ANIM_DURATION).start();
                recyclerView.postDelayed(this::cleanupZoomState, ZOOM_ANIM_DURATION);
            }
        };

        ScaleGestureDetector detector = new ScaleGestureDetector(requireContext(),
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(@NonNull ScaleGestureDetector d) {
                        if (isScaling) return true;

                        cumulativeScale = 1.0f;
                        rawCumulativeScale = 1.0f;
                        initialColumns = currentColumns;
                        lockedTargetColumns = -1;
                        isScaling = true;
                        isCapturingTarget = false;
                        hasCapturedTarget = false;

                        pinchFocusX = d.getFocusX();
                        pinchFocusY = d.getFocusY();

                        long now = android.os.SystemClock.uptimeMillis();
                        MotionEvent cancelEvent = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0.0f, 0.0f, 0);
                        recyclerView.onTouchEvent(cancelEvent);
                        cancelEvent.recycle();

                        captureInitial();

                        return true;
                    }

                    @Override
                    public boolean onScale(@NonNull ScaleGestureDetector d) {
                        float rawScaleFactor = d.getScaleFactor();

                        rawCumulativeScale *= rawScaleFactor;
                        float dampenedScaleFactor = 1.0f + ((rawScaleFactor - 1.0f) * 0.35f);
                        cumulativeScale *= dampenedScaleFactor;

                        if (focalPunchView != null || (initialColumns <= MIN_COLUMNS && rawCumulativeScale > 1.0f)) {
                            float focusX = d.getFocusX();
                            float focusY = d.getFocusY();

                            if (focalPunchView == null) {
                                View child = recyclerView.findChildViewUnder(focusX, focusY);
                                if (child != null) {
                                    int adapterPos = recyclerView.getChildAdapterPosition(child);
                                    if (adapterPos != -1 && adapter != null) {
                                        GalleryListItem item = adapter.getItemList().get(adapterPos);
                                        if (item.isMedia()) {
                                            clickedMediaIndex = item.mediaIndex;
                                            pinchedId = item.media.id;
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

                        boolean isOutOfBoundsOut = initialColumns >= MAX_COLUMNS && cumulativeScale < 1.0f;

                        if (!hasCapturedTarget && !isCapturingTarget && Math.abs(1.0f - cumulativeScale) > 0.005f) {
                            if (!isOutOfBoundsOut) {
                                recyclerView.requestDisallowInterceptTouchEvent(true);
                                if (zoomOverlayInitial.getVisibility() != View.VISIBLE) {
                                    zoomOverlayInitial.setVisibility(View.VISIBLE);
                                    recyclerView.setAlpha(0.0f);
                                }
                            } else {
                                if (zoomOverlayInitial.getVisibility() != View.VISIBLE) {
                                    zoomOverlayInitial.setVisibility(View.VISIBLE);
                                    recyclerView.setAlpha(0.0f);
                                }
                            }
                        }

                        int targetCols;
                        if (hasCapturedTarget || isCapturingTarget) {
                            targetCols = lockedTargetColumns;
                        } else {
                            targetCols = initialColumns;
                            if (!isOutOfBoundsOut) {
                                if (cumulativeScale > 1.005f) targetCols = initialColumns - 1;
                                else if (cumulativeScale < 0.995f) targetCols = initialColumns + 1;
                                if (currentColumns != targetCols) {
                                    isCapturingTarget = true;
                                    lockedTargetColumns = targetCols;
                                    performSnapAndCaptureTarget(targetCols);
                                }
                            }
                        }

                        float diff = Math.abs(1.0f - cumulativeScale);
                        float exactVisualTargetScale = (targetCols > 0 && targetCols != initialColumns)
                                ? (float) initialColumns / targetCols
                                : 1.0f;
                        float targetScaleDiff = Math.abs(1.0f - exactVisualTargetScale);

                        float linearProgress = (targetScaleDiff > 0)
                                ? Math.min(1.0f, diff / targetScaleDiff)
                                : 0f;
                        float progress = linearProgress * linearProgress * linearProgress;

                        if (!hasCapturedTarget && zoomOverlayInitial.getVisibility() == View.VISIBLE) {
                            zoomOverlayInitial.setScaleX(cumulativeScale);
                            zoomOverlayInitial.setScaleY(cumulativeScale);
                        } else if (hasCapturedTarget) {
                            zoomOverlayInitial.setAlpha(1.0f - progress);
                            zoomOverlayTarget.setAlpha(progress);

                            float targetStartScale = (float) targetCols / initialColumns;
                            float currentTargetScale = targetStartScale + (1.0f - targetStartScale) * progress;

                            zoomOverlayInitial.setScaleX(cumulativeScale);
                            zoomOverlayInitial.setScaleY(cumulativeScale);

                            zoomOverlayTarget.setScaleX(currentTargetScale);
                            zoomOverlayTarget.setScaleY(currentTargetScale);
                        }
                        return true;
                    }

                    @Override
                    public void onScaleEnd(@NonNull ScaleGestureDetector d) {}
                });

        recyclerView.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            int activePointers = event.getPointerCount();

            if (action == MotionEvent.ACTION_POINTER_UP) {
                activePointers--;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                activePointers = 0;
            }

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

            if (isScaling && activePointers < 2) {
                finishPinchGesture.run();
            }

            return event.getPointerCount() > 1 || isScaling || wasScaling;
        });
    }

    private void cleanupZoomState() {
        lockedTargetColumns = -1;
        zoomOverlayInitial.setVisibility(View.GONE);
        zoomOverlayTarget.setVisibility(View.GONE);
        zoomOverlayInitial.setLayerType(View.LAYER_TYPE_NONE, null);
        zoomOverlayTarget.setLayerType(View.LAYER_TYPE_NONE, null);
        recyclerView.setAlpha(1.0f);
        isScaling = false;
        isAnimatingZoom = false;
        recyclerView.requestDisallowInterceptTouchEvent(false);
    }

    private void performSnap(int newCols) {
        if (newCols == currentColumns) return;
        changeSpanWithPositionRestore(newCols, null);
    }

    private void performSnapAndCaptureTarget(int newCols) {
        changeSpanWithPositionRestore(newCols, () -> {
            captureTarget();
            isCapturingTarget = false;
            hasCapturedTarget = true;
        });
    }

    private void changeSpanWithPositionRestore(int newColumns, Runnable onLayoutReady) {
        int centerX = recyclerView.getWidth() / 2;
        int centerY = recyclerView.getHeight() / 2;
        View centerView = recyclerView.findChildViewUnder(centerX, centerY);

        int mediaIdx = -1;
        if (centerView != null) {
            int centerPos = recyclerView.getChildAdapterPosition(centerView);
            if (adapter != null && centerPos != -1 && centerPos < adapter.getItemList().size()) {
                mediaIdx = adapter.getItemList().get(centerPos).mediaIndex;
                int offset = 1;
                while (mediaIdx == -1 && (centerPos + offset < adapter.getItemList().size() || centerPos - offset >= 0)) {
                    if (centerPos + offset < adapter.getItemList().size()) {
                        mediaIdx = adapter.getItemList().get(centerPos + offset).mediaIndex;
                    }
                    if (mediaIdx == -1 && centerPos - offset >= 0) {
                        mediaIdx = adapter.getItemList().get(centerPos - offset).mediaIndex;
                    }
                    offset++;
                }
            }
        }

        currentColumns = newColumns;
        galleryPreferences.saveColumnCount(currentColumns);

        List<GalleryListItem> newData = layoutCache.get(newColumns);
        if (newData == null) {
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            newData = SmartLayoutEngine.process(cachedMedia, newColumns, sw, sh);
            layoutCache.put(newColumns, newData);
        }

        if (newData != null) {
            adapter.updateListFast(newData);

            final int finalMediaIdx = mediaIdx;
            recyclerView.post(() -> {
                int newAdapterPos = adapter.getAdapterPositionForMediaIndex(finalMediaIdx);
                if (newAdapterPos != -1) {
                    int offset = recyclerView.getHeight() / 3;
                    layoutManager.scrollToPositionWithOffset(newAdapterPos, offset);
                }

                if (onLayoutReady != null) {
                    final boolean[] consumed = {false};

                    recyclerView.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                        @Override
                        public boolean onPreDraw() {
                            if (recyclerView.isComputingLayout() || recyclerView.hasPendingAdapterUpdates() || recyclerView.getChildCount() == 0) {
                                return true;
                            }

                            recyclerView.getViewTreeObserver().removeOnPreDrawListener(this);

                            if (!consumed[0]) {
                                consumed[0] = true;
                                recyclerView.postDelayed(onLayoutReady::run, 50);
                            }
                            return true;
                        }
                    });
                }
            });
        }
    }

    private void captureInitial() {
        try {
            if (bitmapInitial == null || bitmapInitial.getWidth() != recyclerView.getWidth() || bitmapInitial.getHeight() != recyclerView.getHeight()) {
                if (bitmapInitial != null) bitmapInitial.recycle();
                bitmapInitial = Bitmap.createBitmap(recyclerView.getWidth(), recyclerView.getHeight(), Bitmap.Config.RGB_565);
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
        } catch (Exception e) {
            zoomOverlayInitial.setVisibility(View.GONE);
        }
    }

    private void captureTarget() {
        try {
            if (bitmapTarget == null || bitmapTarget.getWidth() != recyclerView.getWidth() || bitmapTarget.getHeight() != recyclerView.getHeight()) {
                if (bitmapTarget != null) bitmapTarget.recycle();
                bitmapTarget = Bitmap.createBitmap(recyclerView.getWidth(), recyclerView.getHeight(), Bitmap.Config.RGB_565);
            }
            Canvas canvas = new Canvas(bitmapTarget);
            canvas.drawColor(MaterialColors.getColor(recyclerView, android.R.attr.colorBackground));
            recyclerView.draw(canvas);

            zoomOverlayTarget.setImageBitmap(bitmapTarget);

            zoomOverlayTarget.setPivotX(pinchFocusX);
            zoomOverlayTarget.setPivotY(pinchFocusY);

            zoomOverlayTarget.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            zoomOverlayTarget.setVisibility(View.VISIBLE);
        } catch (Exception e) {
            zoomOverlayTarget.setVisibility(View.GONE);
        }
    }

    private void prepareFocalPunch(View child, float focusX, float focusY) {
        try {
            ImageView originalImage = child.findViewById(R.id.imageView);
            if (originalImage == null || originalImage.getDrawable() == null) return;

            focalPunchView = new ImageView(requireContext());
            focalPunchView.setImageDrawable(originalImage.getDrawable());
            focalPunchView.setScaleType(originalImage.getScaleType());

            int[] loc = new int[2];
            child.getLocationOnScreen(loc);
            focalInitialX = focusX;
            focalInitialY = focusY;

            ViewGroup root = (ViewGroup) requireActivity().getWindow().getDecorView();
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(child.getWidth(), child.getHeight());
            params.leftMargin = loc[0];
            params.topMargin = loc[1];
            focalPunchView.setElevation(100f);
            root.addView(focalPunchView, params);
        } catch (Exception ignored) {}
    }

    public int getCurrentPosition() {
        return clickedMediaIndex;
    }

    @Nullable
    public View getSharedView() {
        if (adapter == null || clickedMediaIndex == -1) return null;
        int pos = adapter.getAdapterPositionForMediaIndex(clickedMediaIndex);
        if (pos != -1) {
            RecyclerView.ViewHolder h = recyclerView.findViewHolderForAdapterPosition(pos);
            if (h instanceof GalleryViewAdapter.MediaViewHolder) return ((GalleryViewAdapter.MediaViewHolder) h).imageView;
        }
        return null;
    }

    public void handleReenter(int mediaIdx) {
        this.clickedMediaIndex = mediaIdx;
        int pos = adapter.getAdapterPositionForMediaIndex(mediaIdx);
        if (pos != -1) {
            requireActivity().supportPostponeEnterTransition();

            // ==========================================
            // FIX: Checking the Keyed SharedMediaPool
            // ==========================================
            List<GalleryMediaItem> albumPool = SharedMediaPool.getPool(ALBUM_ID);
            if (!cachedMedia.isEmpty() && albumPool.size() < cachedMedia.size()) {
                cachedMedia.clear();
                cachedMedia.addAll(albumPool);

                int sw = getResources().getDisplayMetrics().widthPixels;
                int sh = getResources().getDisplayMetrics().heightPixels;
                List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh);
                layoutCache.clear();
                layoutCache.put(currentColumns, activeLayout);
                if (adapter != null) {
                    adapter.updateListFast(activeLayout);
                }
            }

            recyclerView.scrollToPosition(pos);
            recyclerView.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    recyclerView.getViewTreeObserver().removeOnPreDrawListener(this);
                    recyclerView.post(() -> requireActivity().supportStartPostponedEnterTransition());
                    return true;
                }
            });
        } else {
            requireActivity().supportStartPostponedEnterTransition();
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (executorService != null) {
            executorService.shutdownNow();
        }
        if (bitmapInitial != null && !bitmapInitial.isRecycled()) bitmapInitial.recycle();
        if (bitmapTarget != null && !bitmapTarget.isRecycled()) bitmapTarget.recycle();
    }

    // ==========================================
    // FIX: Memory management for the keyed pool
    // ==========================================
    public void reloadMedia() {
        View root = getView();
        if (root != null) {
            loadMedia(root.findViewById(R.id.progressBar));
        }
    }

    private void setupOptionsMenu() {
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menuInflater.inflate(R.menu.menu_all_fragment, menu);
            }

            @Override
            public void onPrepareMenu(@NonNull Menu menu) {
                MenuItem selectItem = menu.findItem(R.id.action_select);
                if (selectItem != null) {
                    selectItem.setVisible(isVisible() && cachedMedia != null && !cachedMedia.isEmpty());
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
                if (menuItem.getItemId() == R.id.action_select && adapter != null) {
                    adapter.enterSelectionMode(null);
                    if (actionMode == null && getActivity() instanceof AppCompatActivity) {
                        actionMode = ((AppCompatActivity) getActivity()).startSupportActionMode(actionModeCallback);
                        if (actionMode != null) actionMode.setTitle("0 Selected");
                    }
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
    }

    private void removeItemsFromUI(List<Uri> urisToRemove) {
        if (urisToRemove == null || urisToRemove.isEmpty() || adapter == null) return;
        cachedMedia.removeIf(item -> urisToRemove.contains(item.getUri()));
        executorService.execute(() -> {
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh);
            if (!isAdded()) return;
            requireActivity().runOnUiThread(() -> {
                layoutCache.clear();
                layoutCache.put(currentColumns, activeLayout);
                adapter.updateList(activeLayout);
                SharedMediaPool.getPool(ALBUM_ID).clear();
                SharedMediaPool.getPool(ALBUM_ID).addAll(cachedMedia);
            });
        });
    }

    private final ActionMode.Callback actionModeCallback = new ActionMode.Callback() {
        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            mode.getMenuInflater().inflate(R.menu.menu_gallery_activity_action_mode, menu);
            MenuItem copyItem = menu.findItem(R.id.action_copy_to_folder);
            MenuItem moveItem = menu.findItem(R.id.action_move_to_folder);
            if (copyItem != null) copyItem.setVisible(false);
            if (moveItem != null) moveItem.setVisible(false);
            return true;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            return false;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            if (adapter == null) return false;
            int itemId = item.getItemId();
            if (itemId == R.id.action_select_all) {
                adapter.selectAll();
                return true;
            }
            if (adapter.getSelectedItems().isEmpty()) return true;

            List<Uri> selectedUris = new ArrayList<>(adapter.getSelectedItems());
            if (itemId == R.id.action_share) {
                MediaShareUtils.shareMedia(requireContext(), selectedUris);
                mode.finish();
                return true;
            } else if (itemId == R.id.action_trash) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pendingActionUris = selectedUris;
                    PendingIntent req = MediaStore.createTrashRequest(requireContext().getContentResolver(), selectedUris, true);
                    mediaActionLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
                } else {
                    Toast.makeText(requireContext(), "Open an album to move items to trash on this Android version", Toast.LENGTH_SHORT).show();
                }
                return true;
            } else if (itemId == R.id.action_delete_from_device) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    pendingActionUris = selectedUris;
                    PendingIntent req = MediaStore.createDeleteRequest(requireContext().getContentResolver(), selectedUris);
                    mediaActionLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
                } else {
                    executorService.execute(() -> {
                        List<Uri> deleted = new ArrayList<>();
                        for (Uri uri : selectedUris) {
                            try {
                                if (requireContext().getContentResolver().delete(uri, null, null) > 0) {
                                    deleted.add(uri);
                                }
                            } catch (Exception ignored) {}
                        }
                        if (isAdded()) {
                            requireActivity().runOnUiThread(() -> {
                                removeItemsFromUI(deleted);
                                mode.finish();
                            });
                        }
                    });
                }
                return true;
            }
            return false;
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
            actionMode = null;
            if (adapter != null) adapter.exitSelectionMode();
        }
    };

    @Override
    public void onDestroy() {
        super.onDestroy();
        // Drop the pool from memory when the fragment is destroyed
        SharedMediaPool.clearPool(ALBUM_ID);
    }

}