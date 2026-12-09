package com.miqu.android.gallery.galleryview;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Toast;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.view.ActionMode;
import androidx.core.app.ActivityOptionsCompat;
import androidx.core.app.SharedElementCallback;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.medialoader.MediaLoader;
import com.miqu.android.gallery.utils.MediaShareUtils;
import com.miqu.android.gallery.utils.MediaTransferManager;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.miqu.android.gallery.viewers.ViewerActivity;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class GalleryActivity extends AppCompatActivity {

    private static final int TOTAL_SPANS = 60;
    private static final int MIN_COLUMNS = 3;
    private static final int MAX_COLUMNS = 5;
    private static final int DEFAULT_COLUMNS = 4;
    private static final int ZOOM_ANIM_DURATION = 200;
    private static final float LAUNCH_THRESHOLD = 1.1f;

    private ImageView zoomOverlayInitial;
    private ImageView zoomOverlayTarget;
    private GalleryPreferences galleryPreferences;
    private ExecutorService executorService;
    private GalleryViewAdapter adapter;
    private RecyclerView recyclerView;
    private GridLayoutManager layoutManager;
    private boolean isTransitioning = false;
    private ActionMode actionMode;

    private String albumId, albumName;
    private int currentColumns = DEFAULT_COLUMNS;
    private int clickedMediaIndex = -1;
    private long pinchedId = -1;

    private ImageView focalPunchView;
    private float focalInitialX, focalInitialY;
    private float lastPinchAngle = Float.NaN;

    private float cumulativeScale = 1.0f;
    private float rawCumulativeScale = 1.0f;
    private float pinchFocusX, pinchFocusY;
    private boolean isScaling = false;
    private boolean isAnimatingZoom = false;
    private int initialColumns;
    private int lockedTargetColumns = -1;
    private boolean isCapturingTarget = false;
    private boolean hasCapturedTarget = false;

    private Bitmap bitmapInitial;
    private Bitmap bitmapTarget;

    private List<GalleryMediaItem> cachedMedia = new ArrayList<>();
    private final Map<Integer, List<GalleryListItem>> layoutCache = new HashMap<>();

    private ActivityResultLauncher<IntentSenderRequest> deleteLauncher;
    private ActivityResultLauncher<IntentSenderRequest> trashLauncher;
    private ActivityResultLauncher<IntentSenderRequest> writePermissionLauncher;

    private enum PendingBatchAction { NONE, TRASH, PERMANENT_DELETE }
    private PendingBatchAction pendingBatchAction = PendingBatchAction.NONE;

    private final java.util.Queue<GalleryMediaItem> legacyOperationQueue = new java.util.LinkedList<>();
    private final List<Uri> successfullyProcessedUris = new ArrayList<>();
    private GalleryMediaItem currentLegacyItem = null;
    private File currentTrashedBackupFile = null;
    private List<Uri> pendingDeleteUris = new ArrayList<>();
    private java.util.concurrent.Future<?> currentLoadTask;

    // --- SKELETON URI BUILDER HELPER ---
    private Uri getUriForSkeleton(GalleryMediaItem item) {
        return item.getUri();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_gallery);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0);
            findViewById(R.id.recyclerGallery).setPadding(0, 0, 0, systemBars.bottom);
            return insets;
        });

        albumId = getIntent().getStringExtra("album_id");
        albumName = getIntent().getStringExtra("album_name");
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(albumName);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        executorService = Executors.newSingleThreadExecutor();

        deleteLauncher = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
            if (result.getResultCode() == RESULT_OK) {
                removeSelectedItemsFromUI(pendingDeleteUris);
                if (actionMode != null) actionMode.finish();
            }
            pendingDeleteUris.clear();
        });

        trashLauncher = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
            if (result.getResultCode() == RESULT_OK) {
                removeSelectedItemsFromUI(pendingDeleteUris);
                if (actionMode != null) actionMode.finish();
            }
            pendingDeleteUris.clear();
        });

        writePermissionLauncher = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
            if (result.getResultCode() == RESULT_OK && currentLegacyItem != null) {
                executorService.execute(() -> {
                    if (pendingBatchAction == PendingBatchAction.TRASH) executeSingleLegacyTrash(currentLegacyItem);
                    else if (pendingBatchAction == PendingBatchAction.PERMANENT_DELETE) executeSingleLegacyDelete(currentLegacyItem);
                });
            } else {
                if (pendingBatchAction == PendingBatchAction.TRASH && currentTrashedBackupFile != null) {
                    currentTrashedBackupFile.delete();
                }
                currentLegacyItem = null;
                currentTrashedBackupFile = null;
                processNextLegacyItem();
            }
        });

        recyclerView = findViewById(R.id.recyclerGallery);
        zoomOverlayInitial = findViewById(R.id.zoomOverlayInitial);
        zoomOverlayTarget = findViewById(R.id.zoomOverlayTarget);

        recyclerView.setItemAnimator(null);
        recyclerView.setHasFixedSize(true); // Since your SmartLayoutEngine pre-calculates sizes
        recyclerView.setItemViewCacheSize(20); // Keep 20 items in memory ready to go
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

        galleryPreferences = new GalleryPreferences(this);
        currentColumns = galleryPreferences.getColumnCount();
        layoutManager = new GridLayoutManager(this, TOTAL_SPANS);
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

        adapter = new GalleryViewAdapter(this, new ArrayList<>(),
                (item, adapterPos, mediaIdx, imageView, transName) -> {
                    if (isTransitioning) return;
                    isTransitioning = true;
                    this.clickedMediaIndex = mediaIdx;

                    Intent intent = new Intent(this, ViewerActivity.class);
                    intent.putExtra("clicked_position", mediaIdx);
                    intent.putExtra("clicked_id", item.id); // PRIMITIVE ID FIX
                    intent.putExtra("album_id", albumId);

                    startActivity(intent, ActivityOptionsCompat.makeSceneTransitionAnimation(this, imageView, transName).toBundle());
                    recyclerView.postDelayed(() -> isTransitioning = false, 1000);
                },
                selectedCount -> {
                    if (selectedCount > 0) {
                        if (actionMode == null) actionMode = startSupportActionMode(actionModeCallback);
                        actionMode.setTitle(selectedCount + " Selected");
                    } else if (selectedCount == 0 && actionMode != null) {
                        actionMode.finish();
                    }
                }
        );

        recyclerView.setAdapter(adapter);
        setupPinchToZoom();

        LinearProgressIndicator progressBar = findViewById(R.id.progressBar);
        TextView emptyText = findViewById(R.id.emptyText);

        setExitSharedElementCallback(new SharedElementCallback() {
            @Override
            public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
                if (clickedMediaIndex != -1) {
                    String transitionName = "media_" + clickedMediaIndex;
                    if (focalPunchView != null) {
                        names.clear();
                        names.add(transitionName);
                        sharedElements.clear();
                        sharedElements.put(transitionName, focalPunchView);
                    } else {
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

        loadMedia(progressBar, emptyText);
    }


    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        // Inflate the menu resource
        getMenuInflater().inflate(R.menu.menu_gallery_activity, menu);

        MenuItem actionSelect = menu.findItem(R.id.action_select);
        MenuItem actionDeleteFolder = menu.findItem(R.id.action_delete_folder);
        MenuItem actionRenameFolder = menu.findItem(R.id.action_rename_folder);

        MenuItem actionEmptyTrash = menu.findItem(R.id.action_empty_trash);

        // Adjust visibility based on whether we are in the "trash" album



        if ("trash".equals(albumId)) {
            actionEmptyTrash.setVisible(true);
            actionDeleteFolder.setVisible(false);
            actionRenameFolder.setVisible(false);
        } else if ("videos".equals(albumId) || "favorites".equals(albumId) || "vault".equals(albumId)) {
            /// for all special albums as they are not true folders
            actionEmptyTrash.setVisible(false);
            actionDeleteFolder.setVisible(false);
            actionRenameFolder.setVisible(false);
        } else {
            actionEmptyTrash.setVisible(false);
            actionDeleteFolder.setVisible(true);
            actionRenameFolder.setVisible(true);
        }

        // Hide specific actions if the album is currently empty
        if (cachedMedia == null || cachedMedia.isEmpty()) {
            actionSelect.setVisible(false);
            actionEmptyTrash.setVisible(false);
        }

        return true;
    }
    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();

        if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        else if (id == R.id.action_select) {
            if (adapter != null && !adapter.isSelectionMode) {
                // This will show the checkboxes and trigger your selectionListener
                adapter.enterSelectionMode(null);

                // Manually start the action mode if your listener ignores 0 selections
                if (actionMode == null) {
                    actionMode = startSupportActionMode(actionModeCallback);
                    actionMode.setTitle("Select items");
                }
            }
            return true;
        }
        else if (id == R.id.action_delete_folder) {
            // TODO
            return true;
        }
        else if (id == R.id.action_rename_folder) {
            // TODO
            return true;
        }

        else if (id == R.id.action_empty_trash) {
            // Grab all media in the trash and permanently delete them
            if (cachedMedia != null && !cachedMedia.isEmpty()) {
                List<Uri> allTrashUris = new ArrayList<>();
                for (GalleryMediaItem media : cachedMedia) {
                    allTrashUris.add(getUriForSkeleton(media));
                }

                pendingDeleteUris = new ArrayList<>(allTrashUris);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), allTrashUris);
                    deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    permanentlyDeleteOriginals(allTrashUris);
                }
            }
            return true;
        }

        return super.onOptionsItemSelected(item);
    }
    private void loadMedia(LinearProgressIndicator pb, TextView emptyText) {
        pb.setVisibility(View.VISIBLE);
        if (currentLoadTask != null) currentLoadTask.cancel(true);
        currentLoadTask = executorService.submit(() -> {
            cachedMedia = new MediaLoader().getMediaForAlbum(this, albumId);

            // CHANGED: Use the keyed pool
            ArrayList<GalleryMediaItem> myPool = SharedMediaPool.getPool(albumId);
            myPool.clear();
            myPool.addAll(cachedMedia);

            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            boolean showHeaders = !"trash".equals(albumId);
            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh,showHeaders);

            layoutCache.clear();
            layoutCache.put(currentColumns, activeLayout);

            runOnUiThread(() -> {
                pb.setVisibility(View.GONE);
                adapter.updateList(activeLayout);
                emptyText.setVisibility(cachedMedia.isEmpty() ? View.VISIBLE : View.GONE);
                // Tell Android to redraw the menu now that we have our data!
                invalidateOptionsMenu();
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
                    Intent intent = new Intent(GalleryActivity.this, ViewerActivity.class);
                    intent.putExtra("clicked_position", clickedMediaIndex);
                    String transitionName = "media_" + clickedMediaIndex;
                    intent.putExtra("clicked_id", pinchedId); // PRIMITIVE ID FIX
                    intent.putExtra("album_id", albumId);

                    startActivity(intent, ActivityOptionsCompat.makeSceneTransitionAnimation(GalleryActivity.this, focalPunchView, transitionName).toBundle());

                    focalPunchView.postDelayed(() -> {
                        if (focalPunchView != null) {
                            ViewGroup root = (ViewGroup) focalPunchView.getParent();
                            if (root != null) root.removeView(focalPunchView);
                            focalPunchView = null;
                        }
                        isTransitioning = false;
                    }, 500);
                } else {
                    focalPunchView.animate().translationX(0).translationY(0).scaleX(1.0f).scaleY(1.0f)
                            .rotation(0f).alpha(0f).setDuration(250)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator())
                            .withEndAction(() -> {
                                if (focalPunchView != null) {
                                    ViewGroup root = (ViewGroup) focalPunchView.getParent();
                                    if (root != null) root.removeView(focalPunchView);
                                    focalPunchView = null;
                                }
                            }).start();
                }
                return;
            }

            if (zoomOverlayInitial.getVisibility() != View.VISIBLE) return;

            isAnimatingZoom = true;
            boolean scaleDirectionMatchesTarget = lockedTargetColumns == -1
                    || (lockedTargetColumns < initialColumns && cumulativeScale >= 1.0f)
                    || (lockedTargetColumns > initialColumns && cumulativeScale <= 1.0f);

            boolean committed = Math.abs(1.0f - cumulativeScale) > 0.04f
                    && currentColumns != initialColumns && scaleDirectionMatchesTarget;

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

        ScaleGestureDetector detector = new ScaleGestureDetector(this,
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
                                            pinchedId = item.media.id; // PRIMITIVE ID FIX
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
                        float exactVisualTargetScale = (targetCols > 0 && targetCols != initialColumns) ? (float) initialColumns / targetCols : 1.0f;
                        float targetScaleDiff = Math.abs(1.0f - exactVisualTargetScale);
                        float linearProgress = (targetScaleDiff > 0) ? Math.min(1.0f, diff / targetScaleDiff) : 0f;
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

                    if (focalPunchView != null) focalPunchView.setRotation(focalPunchView.getRotation() + deltaAngle);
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
                    if (centerPos + offset < adapter.getItemList().size()) mediaIdx = adapter.getItemList().get(centerPos + offset).mediaIndex;
                    if (mediaIdx == -1 && centerPos - offset >= 0) mediaIdx = adapter.getItemList().get(centerPos - offset).mediaIndex;
                    offset++;
                }
            }
        }

        currentColumns = newColumns;
        galleryPreferences.saveColumnCount(currentColumns);

        // OPTIMIZATION: JIT Layout Computation!
        List<GalleryListItem> newData = layoutCache.get(newColumns);
        if (newData == null) {
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            boolean showHeaders = !"trash".equals(albumId);
            newData = SmartLayoutEngine.process(cachedMedia, newColumns, sw, sh,showHeaders);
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
                            if (recyclerView.isComputingLayout() || recyclerView.hasPendingAdapterUpdates() || recyclerView.getChildCount() == 0) return true;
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
            canvas.drawColor(com.google.android.material.color.MaterialColors.getColor(recyclerView, android.R.attr.colorBackground));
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
            canvas.drawColor(com.google.android.material.color.MaterialColors.getColor(recyclerView, android.R.attr.colorBackground));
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

    @Override
    public void onActivityReenter(int resultCode, Intent data) {
        super.onActivityReenter(resultCode, data);
        if (data == null) return;
        supportPostponeEnterTransition();

        // CHANGED: Use the keyed pool
        ArrayList<GalleryMediaItem> myPool = SharedMediaPool.getPool(albumId);

        if (!cachedMedia.isEmpty() && myPool.size() < cachedMedia.size()) {
            cachedMedia.clear();
            cachedMedia.addAll(myPool); // Pull from the specific pool

            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            boolean showHeaders = !"trash".equals(albumId);
            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, showHeaders);
            layoutCache.clear();
            layoutCache.put(currentColumns, activeLayout);

            if (adapter != null) {
                adapter.updateListFast(activeLayout);
            }
        }

        clickedMediaIndex = data.getIntExtra("RETURN_POSITION", -1);
        int adapterPos = adapter.getAdapterPositionForMediaIndex(clickedMediaIndex);
        if (adapterPos != -1) {
            recyclerView.scrollToPosition(adapterPos);
            recyclerView.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    recyclerView.getViewTreeObserver().removeOnPreDrawListener(this);
                    supportStartPostponedEnterTransition();
                    return true;
                }
            });
        }
    }


    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (executorService != null) executorService.shutdownNow();
        if (bitmapInitial != null && !bitmapInitial.isRecycled()) bitmapInitial.recycle();
        if (bitmapTarget != null && !bitmapTarget.isRecycled()) bitmapTarget.recycle();

        // CHANGED: Clear RAM when this gallery is closed
        SharedMediaPool.clearPool(albumId);
    }

    private final ActionMode.Callback actionModeCallback = new ActionMode.Callback() {
        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            // 1. Inflate the correct menu based on the album type
            if ("trash".equals(albumId) || "vault".equals(albumId)) {
                getMenuInflater().inflate(R.menu.menu_gallery_activity_action_mode_trash, menu);
            } else {
                getMenuInflater().inflate(R.menu.menu_gallery_activity_action_mode, menu);
            }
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

            // 1. Handle actions that DON'T require items to be selected first
            if (itemId == R.id.action_select_all) {
                adapter.selectAll();
                return true;
            }

            // 2. Guard clause: Abort all other actions if nothing is selected
            if (adapter.getSelectedItems().isEmpty()) {
                return true;
            }


            List<Uri> selectedUris = new ArrayList<>(adapter.getSelectedItems());
            List<GalleryMediaItem> itemsToTransfer = new ArrayList<>();

            // Map selected URIs back to GalleryMediaItem objects using your helper
            for (GalleryMediaItem media : cachedMedia) {
                if (selectedUris.contains(getUriForSkeleton(media))) {
                    itemsToTransfer.add(media);
                }
            }
            // ==========================================
            // TRASH / VAULT ALBUM ACTIONS
            // ==========================================
            if (itemId == R.id.action_restore) {
                if ("vault".equals(albumId)) {
                    executorService.execute(() -> {
                        com.miqu.android.gallery.vault.VaultDatabase db = com.miqu.android.gallery.vault.VaultDatabase.getInstance(GalleryActivity.this);
                        List<Uri> restored = new ArrayList<>();
                        for (GalleryMediaItem media : itemsToTransfer) {
                            com.miqu.android.gallery.vault.VaultItem vItem = db.getById(media.id);
                            if (vItem != null) {
                                try {
                                    com.miqu.android.gallery.vault.VaultManager.restoreToMediaStore(GalleryActivity.this, vItem);
                                    com.miqu.android.gallery.vault.VaultManager.deleteVaultFile(vItem.vaultPath);
                                    db.delete(vItem.id);
                                    restored.add(getUriForSkeleton(media));
                                } catch (Exception ignored) {}
                            }
                        }
                        runOnUiThread(() -> {
                            removeSelectedItemsFromUI(restored);
                            mode.finish();
                            Toast.makeText(GalleryActivity.this, "Restored " + restored.size() + " item(s) from Vault", Toast.LENGTH_SHORT).show();
                        });
                    });
                    return true;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    // Setting the trash flag to 'false' restores the item!
                    PendingIntent untrashRequest = MediaStore.createTrashRequest(getContentResolver(), selectedUris, false);
                    trashLauncher.launch(new IntentSenderRequest.Builder(untrashRequest.getIntentSender()).build());
                } else {
                    // Trigger legacy restore logic if applicable
                    // legacyBatchRestore(itemsToTransfer);
                }
                return true;

            } else if (itemId == R.id.action_delete_permanently) {
                if ("vault".equals(albumId)) {
                    executorService.execute(() -> {
                        com.miqu.android.gallery.vault.VaultDatabase db = com.miqu.android.gallery.vault.VaultDatabase.getInstance(GalleryActivity.this);
                        List<Uri> deleted = new ArrayList<>();
                        for (GalleryMediaItem media : itemsToTransfer) {
                            com.miqu.android.gallery.vault.VaultItem vItem = db.getById(media.id);
                            if (vItem != null) {
                                com.miqu.android.gallery.vault.VaultManager.deleteVaultFile(vItem.vaultPath);
                                db.delete(vItem.id);
                                deleted.add(getUriForSkeleton(media));
                            }
                        }
                        runOnUiThread(() -> {
                            removeSelectedItemsFromUI(deleted);
                            mode.finish();
                            Toast.makeText(GalleryActivity.this, "Deleted " + deleted.size() + " item(s) from Vault", Toast.LENGTH_SHORT).show();
                        });
                    });
                    return true;
                }
                pendingDeleteUris = new ArrayList<>(selectedUris);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), selectedUris);
                    deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    permanentlyDeleteOriginals(selectedUris);
                }
                return true;
            }

            // ==========================================
            // STANDARD ALBUM ACTIONS
            // ==========================================
            else if (itemId == R.id.action_share) {
                MediaShareUtils.shareMedia(GalleryActivity.this, selectedUris);
                mode.finish();
                return true;

            } else if (itemId == R.id.action_copy_to_folder) {
                startMediaTransfer(itemsToTransfer, false);
                return true;

            } else if (itemId == R.id.action_move_to_folder) {
                startMediaTransfer(itemsToTransfer, true);
                return true;

            } else if (itemId == R.id.action_delete_from_device) {
                pendingDeleteUris = new ArrayList<>(selectedUris);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), selectedUris);
                    deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    permanentlyDeleteOriginals(selectedUris);
                }
                return true;

            } else if (itemId == R.id.action_trash) {
                pendingDeleteUris = new ArrayList<>(selectedUris);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent trashRequest = MediaStore.createTrashRequest(getContentResolver(), selectedUris, true);
                    trashLauncher.launch(new IntentSenderRequest.Builder(trashRequest.getIntentSender()).build());
                } else {
                    legacyBatchTrash(itemsToTransfer);
                }
                return true;
            } else if (itemId == R.id.action_select_all) {
                if (adapter != null) {
                    adapter.selectAll();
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
    private void startMediaTransfer(List<GalleryMediaItem> items, boolean isMove) {
        MediaTransferManager transferManager = new MediaTransferManager(this, executorService);
        transferManager.startTransfer(items, isMove, new MediaTransferManager.TransferCallback() {
            @Override
            public void onTransferComplete() {
                if (actionMode != null) actionMode.finish();
            }
            @Override
            public void onTransferFailed(String error) {}
            @Override
            public void onRequiresDeletion(List<Uri> urisToDelete) {
                pendingDeleteUris = new ArrayList<>(urisToDelete);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PendingIntent deleteRequest = MediaStore.createDeleteRequest(getContentResolver(), urisToDelete);
                    deleteLauncher.launch(new IntentSenderRequest.Builder(deleteRequest.getIntentSender()).build());
                } else {
                    permanentlyDeleteOriginals(urisToDelete);
                }
            }
        });
    }

    private void legacyBatchTrash(List<GalleryMediaItem> itemsToTrash) {
        pendingBatchAction = PendingBatchAction.TRASH;
        legacyOperationQueue.clear();
        legacyOperationQueue.addAll(itemsToTrash);
        successfullyProcessedUris.clear();
        processNextLegacyItem();
    }

    private void permanentlyDeleteOriginals(List<Uri> uris) {
        List<GalleryMediaItem> itemsToDelete = new ArrayList<>();
        // MAP BACK TO SKELETON USING HELPER
        for (GalleryMediaItem media : cachedMedia) {
            if (uris.contains(getUriForSkeleton(media))) itemsToDelete.add(media);
        }

        pendingBatchAction = PendingBatchAction.PERMANENT_DELETE;
        legacyOperationQueue.clear();
        legacyOperationQueue.addAll(itemsToDelete);
        successfullyProcessedUris.clear();
        processNextLegacyItem();
    }

    private void processNextLegacyItem() {
        if (legacyOperationQueue.isEmpty()) {
            runOnUiThread(() -> {
                removeSelectedItemsFromUI(successfullyProcessedUris);
                if (actionMode != null) actionMode.finish();
                pendingBatchAction = PendingBatchAction.NONE;
                currentLegacyItem = null;
                currentTrashedBackupFile = null;
            });
            return;
        }

        currentLegacyItem = legacyOperationQueue.poll();
        currentTrashedBackupFile = null;

        executorService.execute(() -> {
            if (pendingBatchAction == PendingBatchAction.TRASH) executeSingleLegacyTrash(currentLegacyItem);
            else if (pendingBatchAction == PendingBatchAction.PERMANENT_DELETE) executeSingleLegacyDelete(currentLegacyItem);
        });
    }

    private void executeSingleLegacyDelete(GalleryMediaItem item) {
        try {
            Uri uriToDelete = getUriForSkeleton(item);
            int deleted = getContentResolver().delete(uriToDelete, null, null);
            if (deleted > 0) successfullyProcessedUris.add(uriToDelete);
            processNextLegacyItem();
        } catch (SecurityException e) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e instanceof android.app.RecoverableSecurityException) {
                try {
                    android.app.RecoverableSecurityException rse = (android.app.RecoverableSecurityException) e;
                    PendingIntent pendingIntent = rse.getUserAction().getActionIntent();
                    runOnUiThread(() -> writePermissionLauncher.launch(new IntentSenderRequest.Builder(pendingIntent.getIntentSender()).build()));
                } catch (Exception ex) {
                    processNextLegacyItem();
                }
            } else {
                processNextLegacyItem();
            }
        }
    }

    private void executeSingleLegacyTrash(GalleryMediaItem item) {
        Uri uriToTrash = getUriForSkeleton(item);

        // JIT Lookup for the display name needed by LegacyTrashManager
        String displayName = "trashed_" + System.currentTimeMillis();
        String[] proj = { MediaStore.MediaColumns.DISPLAY_NAME };
        try (Cursor c = getContentResolver().query(uriToTrash, proj, null, null, null)) {
            if (c != null && c.moveToFirst()) displayName = c.getString(0);
        } catch (Exception ignored) {}

        currentTrashedBackupFile = com.miqu.android.gallery.trash.LegacyTrashManager.moveToTrash(
                getApplicationContext(), uriToTrash, displayName);

        if (currentTrashedBackupFile != null) {
            try {
                int deleted = getContentResolver().delete(uriToTrash, null, null);
                if (deleted > 0) successfullyProcessedUris.add(uriToTrash);
                processNextLegacyItem();
            } catch (SecurityException e) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e instanceof android.app.RecoverableSecurityException) {
                    try {
                        android.app.RecoverableSecurityException rse = (android.app.RecoverableSecurityException) e;
                        PendingIntent pendingIntent = rse.getUserAction().getActionIntent();
                        runOnUiThread(() -> writePermissionLauncher.launch(new IntentSenderRequest.Builder(pendingIntent.getIntentSender()).build()));
                    } catch (Exception ex) {
                        currentTrashedBackupFile.delete();
                        processNextLegacyItem();
                    }
                } else {
                    currentTrashedBackupFile.delete();
                    processNextLegacyItem();
                }
            }
        } else {
            processNextLegacyItem();
        }
    }

    private void removeSelectedItemsFromUI(List<Uri> urisToRemove) {
        if (urisToRemove == null || urisToRemove.isEmpty()) return;

        // FIXED: Filter out the skeleton items by comparing generated URIs
        cachedMedia.removeIf(item -> urisToRemove.contains(getUriForSkeleton(item)));

        // OPTIMIZATION: Background recalculation ONLY for the active column!
        executorService.execute(() -> {
            boolean showHeaders = !"trash".equals(albumId);
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;

//            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh);
            List<GalleryListItem> activeLayout = SmartLayoutEngine.process(cachedMedia, currentColumns, sw, sh, showHeaders);
            runOnUiThread(() -> {
                layoutCache.clear();
                layoutCache.put(currentColumns, activeLayout);
                adapter.updateList(activeLayout);

                if (cachedMedia.isEmpty()) {
                    findViewById(R.id.emptyText).setVisibility(View.VISIBLE);
                }
            });
        });
    }

    private void prepareFocalPunch(View child, float focusX, float focusY) {
        try {
            ImageView originalImage = child.findViewById(R.id.imageView);
            if (originalImage == null || originalImage.getDrawable() == null) return;

            focalPunchView = new ImageView(this);
            focalPunchView.setImageDrawable(originalImage.getDrawable());
            focalPunchView.setScaleType(originalImage.getScaleType());

            int[] loc = new int[2];
            child.getLocationOnScreen(loc);
            focalInitialX = focusX;
            focalInitialY = focusY;

            ViewGroup root = (ViewGroup) getWindow().getDecorView();
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(child.getWidth(), child.getHeight());
            params.leftMargin = loc[0];
            params.topMargin = loc[1];
            focalPunchView.setElevation(100f);
            root.addView(focalPunchView, params);
        } catch (Exception ignored) {}
    }
}