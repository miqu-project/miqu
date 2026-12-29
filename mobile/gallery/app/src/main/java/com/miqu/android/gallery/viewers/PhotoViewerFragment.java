package com.miqu.android.gallery.viewers;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.graphics.PointF;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.format.Formatter;
import android.util.Log;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.core.view.ViewCompat;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.Fragment;

import com.alexvasilkov.gestures.GestureController;
import com.alexvasilkov.gestures.State;
import com.alexvasilkov.gestures.views.GestureImageView;
import com.google.android.material.chip.Chip;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.utils.OCRCheck;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.miqu.android.services.client.MiquServicesClient;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.davemorrissey.labs.subscaleview.ImageSource;
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PhotoViewerFragment extends Fragment {

    private static final String ARG_POSITION = "currentPosition";
    private static final String ARG_ALBUM_ID = "albumId"; // NEW: Argument key for album isolation
    private static final float SWIPE_COMMIT_THRESHOLD = 100f;
    private static final int SSV_LARGE_IMAGE_THRESHOLD = 4096;
    private static final int MAX_SCROLL_THRESHOLD = 75;

    // Interfaces
    private ViewerInteractionListener interactionListener;
    // Data
    private Uri currentUri;
    private int currentPosition;
    private boolean isTrashed;
    private GalleryMediaItem currentMediaItem;

    // States
    private boolean isZoomed = false;
    private boolean isFullscreen = false;
    private boolean isDarkMode = false;
    private boolean userInteracting = false;
    private int dynamicScrollThreshold = 30;

    // Gesture State Tracking
    private boolean isVerticalDragActive = false;
    private boolean isExitDanceActive = false;
    private boolean isZoomInActive = false;

    // Views
    private GestureImageView photoView;
    private SubsamplingScaleImageView subsamplingView;
    private AppCompatImageButton extraBackBtn;
    private NestedScrollView scrollContainer;
    private FrameLayout imageContainer;
    private View bottomDetailsPanel;

    // Threading
    private ExecutorService ssvExecutor;
    private boolean ssvLoaded = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    // OCR & TTS via Miqu Services
    private MiquServicesClient.OcrConnection ocrConn;
    private MiquServicesClient.VoiceConnection voiceConn;
    private volatile String activeOcrRequestId;
    private String extractedOcrText = "";
    private boolean isOcrRunning = false;
    private boolean isOcrSpeaking = false;
    private String pendingSpeakText;

    // -------------------------------------------------------------------------
    // Initialization & Lifecycle
    // -------------------------------------------------------------------------

    // FIXED: Now requires both position and albumId to maintain data integrity
    public static PhotoViewerFragment newInstance(int position, String albumId) {
        PhotoViewerFragment fragment = new PhotoViewerFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_POSITION, position);
        args.putString(ARG_ALBUM_ID, albumId);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ssvExecutor = Executors.newSingleThreadExecutor();
    }

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);

        if (context instanceof ViewerInteractionListener) interactionListener = (ViewerInteractionListener) context;
    }

    @Override
    public void onDetach() {
        super.onDetach();
        interactionListener = null;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_photo_viewer, container, false);
        parseArguments();
        bindViews(view);
        setupUI(view);
        setupGlide();
        setupPhotoViewGestures();
        setupBottomSheetDetails();
        setupScrollBehavior();
        setupBackPressHandler();
        return view;
    }

    public View getSharedElementView() {
        return photoView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (photoView != null && interactionListener != null) {
            interactionListener.onShareSharedView(photoView);
        }
    }


    @Override
    public void onDestroyView() {
        if (activeOcrRequestId != null && ocrConn != null) {
            ocrConn.cancel(activeOcrRequestId);
            activeOcrRequestId = null;
        }
        if (ocrConn != null) {
            ocrConn.close();
            ocrConn = null;
        }
        if (voiceConn != null) {
            voiceConn.stopSpeaking();
            voiceConn.close();
            voiceConn = null;
        }
        pendingSpeakText = null;
        isOcrSpeaking = false;
        isOcrRunning = false;
        if (ssvExecutor != null) {
            ssvExecutor.shutdownNow();
            ssvExecutor = null;
        }
        uiHandler.removeCallbacksAndMessages(null);
        cleanUpViews();
        super.onDestroyView();
    }

    // -------------------------------------------------------------------------
    // Modular Setup Methods
    // -------------------------------------------------------------------------

    private void parseArguments() {
        if (getArguments() != null) {
            currentPosition = requireArguments().getInt(ARG_POSITION);
            String albumId = requireArguments().getString(ARG_ALBUM_ID); // Extract the key

            // FIXED: Safely grab the skeleton from the isolated shared pool
            java.util.List<GalleryMediaItem> currentPool = SharedMediaPool.getPool(albumId);
            if (currentPosition >= 0 && currentPosition < currentPool.size()) {
                currentMediaItem = currentPool.get(currentPosition);
            } else {
                return; // Guard against crashes if list was cleared
            }

            // Rebuild the URI (supports customUri for Vault/legacy trash as well as MediaStore)
            currentUri = currentMediaItem.getUri();

            // Trashed state comes directly from the album ID argument
            isTrashed = "trash".equals(albumId);
            Log.d("PhotoFragment","Arguments parsed");
            Log.d("PhotoFragment","Current Media Item: " + currentMediaItem);
        }
    }

    private void bindViews(View view) {
        photoView = view.findViewById(R.id.photoView);
        subsamplingView = view.findViewById(R.id.subsamplingView);
        scrollContainer = view.findViewById(R.id.scroll_container);
        imageContainer = view.findViewById(R.id.image_container);
        bottomDetailsPanel = view.findViewById(R.id.bottom_details_panel);
        extraBackBtn = view.findViewById(R.id.extra_back_button);

        ViewCompat.setTransitionName(photoView, "media_" + currentPosition);
        extraBackBtn.setOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());
    }

    private void setupUI(View view) {
        view.post(() -> {
            if (isAdded() && imageContainer != null && bottomDetailsPanel != null) {
                int screenHeight = view.getHeight();
                ViewGroup.LayoutParams imgParams = imageContainer.getLayoutParams();
                imgParams.height = screenHeight;
                imageContainer.setLayoutParams(imgParams);

                ViewGroup.LayoutParams panelParams = bottomDetailsPanel.getLayoutParams();
                panelParams.height = (int) (screenHeight * 0.70f);
                bottomDetailsPanel.setLayoutParams(panelParams);
            }
        });
    }

    private void setupBackPressHandler() {
        requireActivity().getOnBackPressedDispatcher().addCallback(
                getViewLifecycleOwner(), new OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {
                        // 1. Handle Scrolling first
                        if (scrollContainer.getScrollY() > 0) {
                            scrollContainer.smoothScrollTo(0, 0);
                            return;
                        }

                        // 2. Ensure we are not in Subsampling mode for the transition
                        if (subsamplingView != null && subsamplingView.getVisibility() == View.VISIBLE) {
                            subsamplingView.setVisibility(View.GONE);
                            photoView.setVisibility(View.VISIBLE);
                            photoView.setAlpha(1f);
                        }

                        setEnabled(false);

                        // 5. Trigger Activity exit
                        requireActivity().getOnBackPressedDispatcher().onBackPressed();
                    }
                });
    }

    private void setupGlide() {
        if (currentUri == null) return;
        Glide.with(this)
                .load(currentUri)
                .fitCenter()
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .error(R.drawable.ic_image_broken)
                .listener(new RequestListener<Drawable>() {
                    @Override
                    public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Drawable> target, boolean isFirstResource) {
                        requireActivity().supportStartPostponedEnterTransition();
                        return false;
                    }

                    @Override
                    public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                        requireActivity().supportStartPostponedEnterTransition();
                        if (resource != null) {
                            alignPanelToTrueBottom(resource);
                            checkIfSSVNeeded(currentUri);
                        }
                        return false;
                    }
                }).into(photoView);
    }

    // -------------------------------------------------------------------------
    // Main Gesture & Zoom Logic
    // -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private void setupPhotoViewGestures() {
        photoView.getController().getSettings()
                .setMaxZoom(10f).setMinZoom(0.1f)
                .setDoubleTapEnabled(true)
                .setDoubleTapZoom(2f).setPanEnabled(true)
                .setZoomEnabled(true).setOverscrollDistance(0f, 0f);

        photoView.getController().addOnStateChangeListener(new GestureController.OnStateChangeListener() {
            @Override
            public void onStateChanged(State state) {
                if (photoView == null || getView() == null) return;
                handlePinchStateChanges(state.getZoom());
            }
            @Override
            public void onStateReset(State oldState, State newState) {}
        });

        final float[] initialX = {0f};
        final float[] initialY = {0f};
        final boolean[] directionDetermined = {false};

        photoView.setOnTouchListener((view, event) -> {
            if (scrollContainer.getScrollY() > 0) return false;

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    userInteracting = true;
                    initialX[0] = event.getRawX();
                    initialY[0] = event.getRawY();
                    directionDetermined[0] = false;

                    isExitDanceActive = false;
                    isZoomInActive = false;
                    isVerticalDragActive = false;

                    photoView.setTranslationY(0f);
                    photoView.setScaleX(1f);
                    photoView.setScaleY(1f);

                    photoView.getController().getSettings().setZoomEnabled(true);
                    photoView.getController().getSettings().setMinZoom(0.1f);
                    view.getParent().requestDisallowInterceptTouchEvent(true);
                    break;

                case MotionEvent.ACTION_MOVE:
                    if (isZoomed || event.getPointerCount() > 1 || isExitDanceActive) {
                        view.getParent().requestDisallowInterceptTouchEvent(true);
                        break;
                    }

                    float dx = event.getRawX() - initialX[0];
                    float dy = event.getRawY() - initialY[0];

                    if (!directionDetermined[0] && (Math.abs(dx) > 20 || Math.abs(dy) > 20)) {
                        directionDetermined[0] = true;
                        if (Math.abs(dx) > Math.abs(dy)) {
                            view.getParent().requestDisallowInterceptTouchEvent(false);
                        } else if (dy < 0) {
                            view.getParent().requestDisallowInterceptTouchEvent(false);
                        } else {
                            view.getParent().requestDisallowInterceptTouchEvent(true);
                            isVerticalDragActive = true;
                            if (interactionListener != null) {
                                interactionListener.onRequireViewPagerSwipeDisable(true);
                            }
                        }
                    }

                    if (isVerticalDragActive) {
                        photoView.setTranslationX(dx * 0.5f);
                        photoView.setTranslationY(dy);
                        float cappedDy = Math.min(Math.abs(dy), SWIPE_COMMIT_THRESHOLD * 2f);
                        float dragScale = 1f - ((cappedDy / (SWIPE_COMMIT_THRESHOLD * 2f)) * 0.20f);
                        photoView.setScaleX(dragScale);
                        photoView.setScaleY(dragScale);

                        float alpha = 1f - Math.min(1f, Math.abs(dy) / SWIPE_COMMIT_THRESHOLD);
                        if (interactionListener != null) {
                            interactionListener.onTransparencyRequested(alpha);
                        }
                        return true;
                    }
                    break;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    return handleGestureUp(event);
            }
            return false;
        });

        photoView.getController().setOnGesturesListener(new GestureController.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(@NonNull MotionEvent event) {
                if (scrollContainer.getScrollY() > 0) {
                    requireActivity().getOnBackPressedDispatcher().onBackPressed();
                } else {
                    toggleFullScreen();
                    toggleDarkMode();
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(@NonNull MotionEvent event) {
                float currentZoom = photoView.getController().getState().getZoom();

                if (currentZoom < 1.05f) {
                    isZoomed = true;
                    isFullscreen = true;
                    isDarkMode = true;
                    photoView.getController().getSettings().setMinZoom(1.0f);

                    if (interactionListener != null) {
                        interactionListener.onRequireViewPagerSwipeDisable(true);
                        interactionListener.onTransparencyRequested(1f);
                        interactionListener.onRequestDarkMode(true);
                        interactionListener.onRequestFullScreen(true, true);
                    }

                    if (ssvLoaded) {
                        float targetZoom = photoView.getController().getSettings().getDoubleTapZoom();
                        uiHandler.postDelayed(() -> {
                            if (isAdded() && isZoomed) {
                                transitionToSSV(targetZoom);
                            }
                        }, 350);
                    }
                } else {
                    isZoomed = false;
                    if (interactionListener != null) {
                        interactionListener.onRequireViewPagerSwipeDisable(false);
                        interactionListener.onRequestDarkMode(false);
                        interactionListener.onRequestFullScreen(false, true);
                    }
                }
                return false;
            }
        });
    }

    private void handlePinchStateChanges(float currentZoom) {
        if (!userInteracting || isVerticalDragActive) return;

        if (!isExitDanceActive && !isZoomInActive) {
            if (currentZoom < 0.95f) {
                isExitDanceActive = true;
                photoView.getController().getSettings().setRotationEnabled(true);
                photoView.getController().getSettings().disableBounds();
                if (interactionListener != null) {
                    interactionListener.onRequireViewPagerSwipeDisable(true);
                    interactionListener.onRequestFullScreen(false,true);
                }

            } else if (currentZoom > 1.05f) {
                isZoomInActive = true;
                isZoomed = true;
                isFullscreen = true;
                isDarkMode = true;
                photoView.getController().getSettings().setMinZoom(1.0f);
                photoView.getController().getSettings().setOverzoomFactor(1f);

                if (interactionListener != null) {
                    interactionListener.onRequireViewPagerSwipeDisable(true);
                    interactionListener.onTransparencyRequested(1f);
                    interactionListener.onRequestDarkMode(true);
                    interactionListener.onRequestFullScreen(true,true);
                }
            }
        }

        if (isExitDanceActive) {
            if (currentZoom < 1.0f) {
                float alpha = Math.max(0.2f, currentZoom);
                if (interactionListener != null) interactionListener.onTransparencyRequested(alpha);
                isZoomed = false;
            } else {
                if (interactionListener != null) interactionListener.onTransparencyRequested(1f);
                isZoomed = true;
            }
        }
    }

    private boolean handleGestureUp(MotionEvent event) {
        userInteracting = false;
        photoView.getController().getSettings().setZoomEnabled(true);

        if (isVerticalDragActive) {
            isVerticalDragActive = false;
            if (Math.abs(photoView.getTranslationY()) >= SWIPE_COMMIT_THRESHOLD) {
                triggerExit();
            } else {
                cancelVerticalDrag();
            }
            return true;
        }

        float currentZoom = photoView.getController().getState().getZoom();

        if (isExitDanceActive) {
            if (currentZoom < 0.90f) {
                triggerExit();
            } else {
                resetToDefaultState();
            }
            isExitDanceActive = false;
            return true;
        }

        if (isZoomInActive) {
            if (currentZoom <= 1.05f) {
                isZoomed = false;
                isZoomInActive = false;
                isFullscreen = true;
                isDarkMode = true;
                photoView.getController().resetState();
                if(interactionListener!=null) {
                    interactionListener.onRequireViewPagerSwipeDisable(false);
                }
            } else if (ssvLoaded) {
                transitionToSSV(currentZoom);
                isZoomInActive = false;
            } else {
                isZoomInActive = false;
            }
            return true;
        }

        return false;
    }

    private void cancelVerticalDrag() {
        photoView.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(200)
                .withEndAction(() -> {
                    if (interactionListener != null) interactionListener.onRequireViewPagerSwipeDisable(false);
                }).start();

        if (interactionListener != null) interactionListener.onTransparencyRequested(1f);
    }

    private void resetToDefaultState() {
        isExitDanceActive = false;
        isZoomInActive = false;
        isZoomed = false;

        photoView.getController().getSettings().setMinZoom(1.0f);
        photoView.getController().getSettings().setRotationEnabled(false);
        photoView.getController().getSettings().enableBounds();
        photoView.getController().getSettings().setOverzoomFactor(2f);
        photoView.getController().resetState();

        if(interactionListener!=null){
            interactionListener.onTransparencyRequested(1f);
            interactionListener.onRequireViewPagerSwipeDisable(false);
            interactionListener.onRequestDarkMode(false);
            interactionListener.onRequestFullScreen(false, true);
        }
    }

    // -------------------------------------------------------------------------
    // SSV Logic
    // -------------------------------------------------------------------------

    private void transitionToSSV(float currentZoom) {
        State state = photoView.getController().getState();
        float imgW = photoView.getController().getSettings().getImageW();
        float imgH = photoView.getController().getSettings().getImageH();
        float viewW = photoView.getWidth();
        float viewH = photoView.getHeight();

        float fitScale = Math.min(viewW / imgW, viewH / imgH);
        float totalScale = fitScale * currentZoom;

        float imgTopLeftX = state.getX();
        float imgTopLeftY = state.getY();
        float screenCenterX = viewW / 2f;
        float screenCenterY = viewH / 2f - photoView.getTranslationY();

        float percentX = Math.max(0f, Math.min(1f, ((screenCenterX - imgTopLeftX) / totalScale) / imgW));
        float percentY = Math.max(0f, Math.min(1f, ((screenCenterY - imgTopLeftY) / totalScale) / imgH));

        float ssvW = subsamplingView.getSWidth();
        float ssvH = subsamplingView.getSHeight();
        float ssvScale = currentZoom * (imgW / ssvW);

        subsamplingView.post(() -> {
            subsamplingView.setScaleAndCenter(ssvScale, new PointF(percentX * ssvW, percentY * ssvH));
            photoView.setVisibility(View.INVISIBLE);
            subsamplingView.setAlpha(1f);
            subsamplingView.setVisibility(View.VISIBLE);
        });
    }

    private void checkIfSSVNeeded(Uri uri) {
        if (com.miqu.android.gallery.vault.VaultManager.isVaultUri(uri)) return;
        if (ssvExecutor == null || ssvExecutor.isShutdown()) return;

        Context safeContext = getContext();
        if (safeContext == null) return;

        ssvExecutor.execute(() -> {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            int ssvOrientation = SubsamplingScaleImageView.ORIENTATION_0;

            try (InputStream is = safeContext.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(is, null, options);

                if (options.outWidth > SSV_LARGE_IMAGE_THRESHOLD
                        || options.outHeight > SSV_LARGE_IMAGE_THRESHOLD) {

                    try (InputStream exifStream = safeContext.getContentResolver().openInputStream(uri)) {
                        if (exifStream != null) {
                            androidx.exifinterface.media.ExifInterface exif = new androidx.exifinterface.media.ExifInterface(exifStream);
                            int orientation = exif.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL);

                            switch (orientation) {
                                case androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90:
                                    ssvOrientation = SubsamplingScaleImageView.ORIENTATION_90;
                                    break;
                                case androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180:
                                    ssvOrientation = SubsamplingScaleImageView.ORIENTATION_180;
                                    break;
                                case androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270:
                                    ssvOrientation = SubsamplingScaleImageView.ORIENTATION_270;
                                    break;
                            }
                        }
                    }

                    final int finalOrientation = ssvOrientation;
                    uiHandler.postDelayed(() -> {
                        if (!isAdded() || subsamplingView == null) return;
                        setupSubsamplingListeners();
                        loadSubsampling(uri, finalOrientation);
                    }, 350);
                }
            } catch (Exception ignored) {}
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupSubsamplingListeners() {
        subsamplingView.setOnTouchListener((v, event) -> {
            if (isZoomed) v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });

        subsamplingView.setOnClickListener(v -> {
            if (scrollContainer.getScrollY() > 0) {
                requireActivity().getOnBackPressedDispatcher().onBackPressed();
            } else {
                toggleFullScreen();
                toggleDarkMode();
            }
        });
        subsamplingView.setOnStateChangedListener(new SubsamplingScaleImageView.OnStateChangedListener() {
            @Override
            public void onScaleChanged(float newScale, int origin) {
                if (subsamplingView == null || getView() == null) return;

                if (newScale <= subsamplingView.getMinScale() + 0.01f) {
                    subsamplingView.setVisibility(View.INVISIBLE);
                    photoView.getController().getSettings().setMinZoom(1.0f);
                    photoView.getController().resetState();
                    photoView.setVisibility(View.VISIBLE);
                    subsamplingView.setScaleAndCenter(subsamplingView.getMinScale(), new PointF(0,0));

                    if (interactionListener != null){
                        interactionListener.onRequestFullScreen(false,true);
                        interactionListener.onRequestDarkMode(false);
                    }
                }

                boolean isNowZoomed = newScale > subsamplingView.getMinScale() + 0.01f;
                if (isNowZoomed == isZoomed) return;

                isZoomed = isNowZoomed;
                if (interactionListener != null) interactionListener.onRequireViewPagerSwipeDisable(isZoomed);
                if (isZoomed) {
                    if (interactionListener != null) {
                        interactionListener.onRequestDarkMode(true);
                        interactionListener.onRequestFullScreen(true,true);
                    }
                }
            }
            @Override
            public void onCenterChanged(PointF newCenter, int origin) {}
        });

        subsamplingView.setOnImageEventListener(new SubsamplingScaleImageView.DefaultOnImageEventListener() {
            @Override
            public void onImageLoaded() {
                ssvLoaded = true;
                subsamplingView.setMinScale(subsamplingView.getMinScale());
                subsamplingView.setVisibility(View.INVISIBLE);
                subsamplingView.setAlpha(1f);
            }
        });
    }

    private void loadSubsampling(Uri uri, int precalculatedOrientation) {
        subsamplingView.setOrientation(precalculatedOrientation);
        subsamplingView.setImage(ImageSource.uri(uri));
        subsamplingView.setMinimumScaleType(SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE);
        subsamplingView.setAlpha(0f);
        subsamplingView.setVisibility(View.VISIBLE);
    }

    // -------------------------------------------------------------------------
    // Bottom Sheet & Scrolling Logic
    // -------------------------------------------------------------------------

    private void setupBottomSheetDetails() {
        if (currentMediaItem == null || currentUri == null) return;

        TextView titleView = bottomDetailsPanel.findViewById(R.id.title_view);
        TextView dateTakenShort = bottomDetailsPanel.findViewById(R.id.date_taken);
        TextView timeTakenShort = bottomDetailsPanel.findViewById(R.id.time_taken);

        LinearLayout ocrHeader = bottomDetailsPanel.findViewById(R.id.ocr_header);
        View ocrExpandableContainer = bottomDetailsPanel.findViewById(R.id.ocr_expandable_container);
        TextView ocrStatusHint = bottomDetailsPanel.findViewById(R.id.ocr_status_hint);
        View ocrProgress = bottomDetailsPanel.findViewById(R.id.ocr_progress);
        TextView ocrResultText = bottomDetailsPanel.findViewById(R.id.ocr_result_text);
        View ocrActionsScroll = bottomDetailsPanel.findViewById(R.id.ocr_actions_scroll);
        Chip chipCopy = bottomDetailsPanel.findViewById(R.id.chip_copy);
        Chip chipRead = bottomDetailsPanel.findViewById(R.id.chip_read);
        Chip chipTranslate = bottomDetailsPanel.findViewById(R.id.chip_translate);

        TextView dimensionsText = bottomDetailsPanel.findViewById(R.id.dimensions_text);
        TextView resolutionText = bottomDetailsPanel.findViewById(R.id.resolution_text);
        TextView sizeText = bottomDetailsPanel.findViewById(R.id.size_text);
        TextView pathText = bottomDetailsPanel.findViewById(R.id.path_text);

        OCRCheck ocrCheck = new OCRCheck();
        boolean isOcrAvailable = ocrCheck.isServiceInstalled(requireContext());

        if (!isOcrAvailable) {
            ocrHeader.setVisibility(View.GONE);
            ocrExpandableContainer.setVisibility(View.GONE);
        } else {
            ocrHeader.setVisibility(View.VISIBLE);
            ocrExpandableContainer.setVisibility(View.GONE);
            ocrStatusHint.setText("Tap to extract text");
            ocrStatusHint.setOnClickListener(null);
            ocrStatusHint.setClickable(false);
            ocrProgress.setVisibility(View.GONE);
            ocrActionsScroll.setVisibility(View.GONE);
            extractedOcrText = "";

            ocrHeader.setOnClickListener(v -> {
                if (isOcrRunning) return;
                if (!extractedOcrText.isEmpty()) {
                    ocrExpandableContainer.setVisibility(
                            ocrExpandableContainer.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                    return;
                }
                runGalleryOcr(ocrStatusHint, ocrProgress, ocrExpandableContainer, ocrResultText, ocrActionsScroll);
            });

            chipCopy.setOnClickListener(v -> {
                if (extractedOcrText.isEmpty()) return;
                Context ctx = getContext();
                if (ctx == null) return;
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("Image text", extractedOcrText));
                    Toast.makeText(ctx, "Text copied", Toast.LENGTH_SHORT).show();
                }
            });

            chipRead.setOnClickListener(v -> toggleReadOcrText(chipRead));

            chipTranslate.setOnClickListener(v -> {
                if (extractedOcrText.isEmpty()) return;
                launchTranslateForText(extractedOcrText);
            });
        }

        java.text.SimpleDateFormat sdfDate = new java.text.SimpleDateFormat("MMMM dd, yyyy", java.util.Locale.getDefault());
        java.text.SimpleDateFormat sdfTime = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault());

        long bestMillis = currentMediaItem.getBestDateMillis();
        float megapixels = (currentMediaItem.width * currentMediaItem.height) / 1_000_000f;

        dateTakenShort.setText(sdfDate.format(new java.util.Date(bestMillis)));
        timeTakenShort.setText(sdfTime.format(new java.util.Date(bestMillis)));
        dimensionsText.setText(String.format(java.util.Locale.US, "%dx%d", currentMediaItem.width, currentMediaItem.height));
        resolutionText.setText(String.format(java.util.Locale.US, "%.1fMP", megapixels));

        // FIXED: JIT Fetching for File Size, Title, and Physical Path
        if (ssvExecutor != null && !ssvExecutor.isShutdown()) {
            ssvExecutor.execute(() -> {
                String dName = "Unknown Photo";
                String dPath = "Unknown Path";
                String dSize = "Unknown Size";

                if ("file".equals(currentUri.getScheme()) && currentUri.getPath() != null) {
                    java.io.File file = new java.io.File(currentUri.getPath());
                    dName = file.getName();
                    com.miqu.android.gallery.vault.VaultItem vItem =
                            com.miqu.android.gallery.vault.VaultDatabase.getInstance(requireContext()).getById(currentMediaItem.id);
                    if (vItem != null && vItem.displayName != null && !vItem.displayName.isEmpty()) {
                        dName = vItem.displayName;
                    }
                    dPath = file.getAbsolutePath();
                    if (file.exists()) {
                        dSize = Formatter.formatShortFileSize(requireContext(), file.length());
                    }
                } else {
                    try (Cursor cursor = requireContext().getContentResolver().query(
                            currentUri,
                            new String[]{MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE},
                            null, null, null)) {
                        if (cursor != null && cursor.moveToFirst()) {
                            String name = cursor.getString(0);
                            if (name != null) dName = name;

                            String path = cursor.getString(1);
                            if (path != null) dPath = path;

                            long bytes = cursor.getLong(2);
                            if (bytes > 0) dSize = Formatter.formatShortFileSize(requireContext(), bytes);
                        }
                    } catch (Exception ignored) {}
                }

                final String finalName = dName;
                final String finalPath = dPath;
                final String finalSize = dSize;

                uiHandler.post(() -> {
                    if (isAdded()) {
                        titleView.setText(finalName);
                        pathText.setText(finalPath);
                        sizeText.setText(finalSize);
                    }
                });
            });
        }
    }

    private void alignPanelToTrueBottom(Drawable resource) {
        if (getView() == null || imageContainer == null || bottomDetailsPanel == null) return;
        int screenHeight = getView().getHeight();
        int screenWidth = getView().getWidth();
        float imgWidth = resource.getIntrinsicWidth();
        float imgHeight = resource.getIntrinsicHeight();

        if (imgWidth > 0 && imgHeight > 0 && screenWidth > 0 && screenHeight > 0) {
            float scale = Math.min((float) screenWidth / imgWidth, (float) screenHeight / imgHeight);
            float renderedHeight = imgHeight * scale;
            int overlapPx = (int) (20 * getResources().getDisplayMetrics().density);

            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) bottomDetailsPanel.getLayoutParams();

            if (renderedHeight < screenHeight) {
                int emptyBottomSpace = (int) ((screenHeight - renderedHeight) / 2f);
                params.topMargin = -(emptyBottomSpace + overlapPx);
                dynamicScrollThreshold = Math.min(50 + emptyBottomSpace, MAX_SCROLL_THRESHOLD);
            } else {
                params.topMargin = -overlapPx;
                dynamicScrollThreshold = 50;
            }
            bottomDetailsPanel.setLayoutParams(params);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupScrollBehavior() {
        GestureDetector gestureDetector = new GestureDetector(requireContext(), new GestureDetector.SimpleOnGestureListener() {
            private static final int SWIPE_VELOCITY_THRESHOLD = 1000;
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (isZoomed) return false;
                int maxScroll = scrollContainer.getChildAt(0).getHeight() - scrollContainer.getHeight();
                if (velocityY < -SWIPE_VELOCITY_THRESHOLD) {
                    scrollContainer.post(() -> scrollContainer.smoothScrollTo(0, maxScroll));
                    return true;
                } else if (velocityY > SWIPE_VELOCITY_THRESHOLD) {
                    scrollContainer.post(() -> scrollContainer.smoothScrollTo(0, 0));
                    return true;
                }
                return false;
            }
        });

        scrollContainer.setOnTouchListener((v, event) -> {
            if (isZoomed) return true;

            boolean isFling = gestureDetector.onTouchEvent(event);
            if (!isFling && (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL)) {
                int scrollY = scrollContainer.getScrollY();
                int maxScroll = scrollContainer.getChildAt(0).getHeight() - scrollContainer.getHeight();
                if (scrollY > 0 && scrollY < maxScroll) {
                    scrollContainer.post(() -> scrollContainer.smoothScrollTo(0, scrollY > dynamicScrollThreshold ? maxScroll : 0));
                }
            }
            return false;
        });

        scrollContainer.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener) (v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (isZoomed && scrollY > 0) {
                scrollContainer.scrollTo(0, 0);
                return;
            }

            boolean isAtTop = scrollY == 0;
            photoView.getController().getSettings().setZoomEnabled(isAtTop);
            photoView.getController().getSettings().setPanEnabled(isAtTop);
            if (subsamplingView != null) {
                subsamplingView.setZoomEnabled(isAtTop);
                subsamplingView.setPanEnabled(isAtTop);
            }

            if(interactionListener!=null){
                if (scrollY > dynamicScrollThreshold) {
                    interactionListener.onRequireViewPagerSwipeDisable(true);
                } else if (scrollY == 0 && !isZoomed ) {
                    interactionListener.onRequireViewPagerSwipeDisable(false);
                }
            }
            handleBottomPanelVisibility(scrollY);
        });
    }

    private void handleBottomPanelVisibility(int scrollY) {
        if (scrollY > dynamicScrollThreshold) {
            if (bottomDetailsPanel.getVisibility() != View.VISIBLE) {
                bottomDetailsPanel.setVisibility(View.VISIBLE);
                bottomDetailsPanel.setAlpha(1f);
                if (interactionListener != null){
                    interactionListener.onRequestFullScreen(true,false);
                    interactionListener.onRequestShowStatusBar(true);
                }

            }
            if (extraBackBtn.getVisibility() != View.VISIBLE) {
                extraBackBtn.setVisibility(View.VISIBLE);
                extraBackBtn.setAlpha(1f);
            }
        } else {
            if (bottomDetailsPanel.getVisibility() == View.VISIBLE) {
                bottomDetailsPanel.setVisibility(View.INVISIBLE);
                bottomDetailsPanel.setAlpha(0f);
                if (interactionListener != null) interactionListener.onRequestFullScreen(false,true);

            }
            if (extraBackBtn.getVisibility() == View.VISIBLE) {
                extraBackBtn.setVisibility(View.INVISIBLE);
                extraBackBtn.setAlpha(0f);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Utilities & Cleanup
    // -------------------------------------------------------------------------

    private void triggerExit() {
        if (subsamplingView.getVisibility() == View.VISIBLE) {
            float scaleFactor = (subsamplingView.getScale() * 0.5f) / subsamplingView.getMinScale();
            photoView.setScaleY(scaleFactor);
            photoView.setScaleX(scaleFactor);
            subsamplingView.setVisibility(View.GONE);
            photoView.setVisibility(View.VISIBLE);
        }
        if (interactionListener != null) interactionListener.onShareSharedView(photoView);
        requireActivity().getOnBackPressedDispatcher().onBackPressed();
    }

    private void toggleFullScreen() {
        isFullscreen = !isFullscreen;
        if (interactionListener != null) interactionListener.onRequestFullScreen(isFullscreen,true);
    }

    private void toggleDarkMode() {
        isDarkMode = !isDarkMode;
        if (interactionListener != null) interactionListener.onRequestDarkMode(isDarkMode);
    }

    private void runGalleryOcr(
            TextView statusHint,
            View progress,
            View container,
            TextView resultText,
            View actionsScroll) {
        Context ctx = getContext();
        if (ctx == null || currentUri == null || ssvExecutor == null || ssvExecutor.isShutdown()) {
            return;
        }
        if (ocrConn == null) {
            ocrConn = new MiquServicesClient.OcrConnection(ctx);
        }
        final Uri targetUri = currentUri;
        final String reqId = "gallery-" + System.currentTimeMillis();
        activeOcrRequestId = reqId;
        isOcrRunning = true;
        statusHint.setText("Extracting text…");
        progress.setVisibility(View.VISIBLE);

        ssvExecutor.execute(() -> {
            String errorMsg = null;
            String text = "";
            boolean dataMissing = false;
            try {
                if (!ocrConn.isReady(5_000L)) {
                    dataMissing = true;
                    errorMsg = "Download OCR language data in Miqu Services first.";
                } else {
                    text = ocrConn.recognizeUri(reqId, targetUri, "eng", 15_000L).trim();
                }
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : "OCR failed";
                if (msg.contains(MiquServicesClient.OCR_ERR_DATA_MISSING)) {
                    dataMissing = true;
                    errorMsg = "Download OCR language data in Miqu Services first.";
                } else {
                    errorMsg = msg;
                }
            }

            final String fText = text;
            final String fError = errorMsg;
            final boolean fMissing = dataMissing;
            uiHandler.post(() -> {
                isOcrRunning = false;
                if (!isAdded() || bottomDetailsPanel == null) return;
                progress.setVisibility(View.GONE);
                if (!reqId.equals(activeOcrRequestId)) return;
                activeOcrRequestId = null;

                if (fError != null) {
                    statusHint.setText(fMissing ? "Set up OCR in Miqu Services" : "Extraction failed");
                    resultText.setText(fError);
                    actionsScroll.setVisibility(View.GONE);
                    container.setVisibility(View.VISIBLE);
                    if (fMissing) {
                        statusHint.setOnClickListener(v -> MiquServicesClient.openServicesApp(requireContext()));
                    }
                    return;
                }
                if (fText.isEmpty()) {
                    statusHint.setText("No text found");
                    resultText.setText("No readable text detected in this image.");
                    actionsScroll.setVisibility(View.GONE);
                    container.setVisibility(View.VISIBLE);
                    return;
                }
                extractedOcrText = fText;
                statusHint.setText("Tap to show / hide");
                resultText.setText(fText);
                actionsScroll.setVisibility(View.VISIBLE);
                container.setVisibility(View.VISIBLE);
            });
        });
    }

    private void toggleReadOcrText(Chip chipRead) {
        if (extractedOcrText.isEmpty()) return;
        Context ctx = getContext();
        if (ctx == null) return;

        if (isOcrSpeaking && voiceConn != null) {
            voiceConn.stopSpeaking();
            isOcrSpeaking = false;
            pendingSpeakText = null;
            chipRead.setText("Read aloud");
            return;
        }

        if (voiceConn == null) {
            voiceConn = new MiquServicesClient.VoiceConnection(ctx, new MiquServicesClient.VoiceListener() {
                @Override
                public void onConnected() {
                    if (pendingSpeakText != null && voiceConn != null) {
                        String text = pendingSpeakText;
                        pendingSpeakText = null;
                        voiceConn.speak("gallery-ocr", text, "en", true);
                    }
                }

                @Override
                public void onSpeakStart(String requestId) {
                    isOcrSpeaking = true;
                    if (isAdded()) chipRead.setText("Stop");
                }

                @Override
                public void onSpeakDone(String requestId) {
                    isOcrSpeaking = false;
                    if (isAdded()) chipRead.setText("Read aloud");
                }

                @Override
                public void onSpeakError(String requestId, String message) {
                    isOcrSpeaking = false;
                    pendingSpeakText = null;
                    if (isAdded()) {
                        chipRead.setText("Read aloud");
                        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
                    }
                }

                @Override
                public void onServiceMissing() {
                    isOcrSpeaking = false;
                    pendingSpeakText = null;
                    if (isAdded()) {
                        chipRead.setText("Read aloud");
                        MiquServicesClient.toastInstallRequired(requireContext());
                    }
                }
            });
        }

        isOcrSpeaking = true;
        chipRead.setText("Stop");
        if (voiceConn.isConnected()) {
            voiceConn.speak("gallery-ocr", extractedOcrText, "en", true);
        } else {
            pendingSpeakText = extractedOcrText;
            voiceConn.bind();
        }
    }

    private void launchTranslateForText(String text) {
        Context ctx = getContext();
        if (ctx == null) return;
        Intent intent = new Intent(Intent.ACTION_PROCESS_TEXT);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_PROCESS_TEXT, text);
        intent.putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true);

        Intent targeted = new Intent(intent);
        targeted.setClassName(
                "com.miqu.android.thalamus",
                "com.miqu.android.thalamus.textprocessors.translate.Translate");
        try {
            if (targeted.resolveActivity(ctx.getPackageManager()) != null) {
                startActivity(targeted);
                return;
            }
            startActivity(Intent.createChooser(intent, "Translate text"));
        } catch (Exception e) {
            Toast.makeText(ctx, "No translation app available", Toast.LENGTH_SHORT).show();
        }
    }

    private void cleanUpViews() {
        if (photoView != null) {
            Glide.with(this).clear(photoView);
            photoView.getController().removeOnStateChangeListener(null);
            photoView.setOnClickListener(null);
            photoView.setOnTouchListener(null);
            photoView = null;
        }
        if (subsamplingView != null) {
            subsamplingView.setOnImageEventListener(null);
            subsamplingView.setOnStateChangedListener(null);
            subsamplingView.setOnTouchListener(null);
            subsamplingView = null;
        }
        bottomDetailsPanel = null;
    }

    public View getSharedView() {
        return photoView;
    }
}