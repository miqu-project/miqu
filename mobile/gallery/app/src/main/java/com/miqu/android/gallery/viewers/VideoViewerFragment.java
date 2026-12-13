package com.miqu.android.gallery.viewers;

import android.annotation.SuppressLint;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.format.Formatter;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.core.view.ViewCompat;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.Fragment;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

import com.alexvasilkov.gestures.GestureController;
import com.alexvasilkov.gestures.State;
import com.alexvasilkov.gestures.views.GestureFrameLayout;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.loadingindicator.LoadingIndicator;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.slider.Slider;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class VideoViewerFragment extends Fragment {

    // ======================== CONSTANTS ========================
    // FIXED: Removed ARG_MEDIA_ITEM to support the Skeleton Architecture
    private static final String ARG_POSITION = "currentPosition";
    private static final String ARG_ALBUM_ID = "albumId";
    private static final float SWIPE_COMMIT_THRESHOLD = 100f;
    private static final int MAX_SCROLL_THRESHOLD = 75;
    private static final int CONTROLLER_HIDE_TIMEOUT_MS = 3500;
    private static final float ZOOM_TOLERANCE = 0.05f;

    // ======================== LISTENER ========================
    private ViewerInteractionListener interactionListener;

    // ======================== DATA ========================
    private GalleryMediaItem currentMediaItem;
    private Uri currentUri;
    private int currentPosition;
    private int currentWidth;
    private int currentHeight;
    private boolean isTrashed;

    // ======================== UI COMPONENTS ========================
    private FrameLayout playerContainer;
    private AspectRatioTextureView textureView;
    private LoadingIndicator loadingIndicator;
    private MaterialButton playPauseButton;
    private AppCompatImageView imageView;
    private LinearLayout controlsLayout;
    private LinearProgressIndicator wavyProgressIndicator;
    private GestureFrameLayout gestureFrameLayout;
    private NestedScrollView scrollContainer;
    private View bottomDetailsPanel;
    private AppCompatImageButton extraBackBtn;

    // ======================== PLAYER ========================
    private ExoPlayer player;
    private Slider slider;
    private TextView currentTimeText;
    private TextView totalTimeText;
    private TextView resolutionText;
    private MaterialButton muteButton;
    private MaterialButton speedButton;
    private TextView seekFeedbackText;
    private static final float[] SPEED_OPTIONS = {0.5f, 1.0f, 1.5f, 2.0f};
    private static final String[] SPEED_LABELS = {"0.5x", "1x", "1.5x", "2x"};
    private int speedIndex = 1;
    private boolean isMuted = false;
    private boolean isScrubbing = false;

    // ======================== STATE FLAGS ========================
    private boolean userInteracting = false;
    private boolean isControlsVisible = true;
    private boolean isZoomed = false;
    private boolean isExiting = false;
    private boolean hasPreparedForExit = false;
    private boolean wasPlayingBeforeDrag = false;
    private boolean wasPlayingBeforeScroll = false;
    private boolean isEnterTransitionRunning = false;
    private boolean hasCompletedInitialEnter = false;
    private boolean hasRenderedFirstFrame = false;
    private float lastTransparencyAlpha = 1f;
    private OnBackPressedCallback backPressCallback;

    // ======================== GESTURE STATES ========================
    private boolean isVerticalDragActive = false;
    private boolean isExitDanceActive = false;
    private boolean isZoomInActive = false;

    // ======================== SCROLL ========================
    private int dynamicScrollThreshold = 30;

    // ======================== HANDLERS ========================
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable hideControlsRunnable;
    private ExecutorService metadataExecutor; // Added for JIT loading

    // ======================== PROGRESS UPDATER ========================
    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            if (player == null || !isAdded() || slider == null) return;
            if (!isScrubbing && !slider.isPressed()) {
                long duration = getEffectiveDurationMs();
                if (duration > 0 && Math.abs(slider.getValueTo() - duration) > 1f) {
                    updateDuration();
                }
                long pos = player.getCurrentPosition();
                float max = slider.getValueTo();
                slider.setValue(Math.max(0f, Math.min(max, (float) pos)));
                currentTimeText.setText(formatTime(pos));
                updateWavyProgress(pos, duration, true);
            }
            uiHandler.postDelayed(this, 100);
        }
    };

    // ======================== FACTORY ========================
    // FIXED: Only accepts the position integer now!
    // FIXED: Accepts both position and albumId now
    public static VideoViewerFragment newInstance(int position, String albumId) {
        VideoViewerFragment fragment = new VideoViewerFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_POSITION, position);
        args.putString(ARG_ALBUM_ID, albumId);
        fragment.setArguments(args);
        return fragment;
    }

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        metadataExecutor = Executors.newSingleThreadExecutor();
    }

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        if (context instanceof ViewerInteractionListener) {
            interactionListener = (ViewerInteractionListener) context;
        }
    }

    @Override
    public void onDetach() {
        super.onDetach();
        interactionListener = null;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_video_viewer, container, false);
        extractArguments();
        if (savedInstanceState == null && !hasCompletedInitialEnter && getActivity() != null) {
            int clickedPos = getActivity().getIntent().getIntExtra("clicked_position", -1);
            isEnterTransitionRunning = (clickedPos == currentPosition);
        }
        bindViews(view);
        setupUI(view);
        setupGlide();
        setupBottomPanelDetails();
        setupScrollBehavior();
        setupBackPressHandler();
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        isExiting = false;
        hasPreparedForExit = false;
        wasPlayingBeforeDrag = false;
        hasRenderedFirstFrame = false;
        lastTransparencyAlpha = 1f;
        if (imageView != null && textureView != null) {
            imageView.setVisibility(View.VISIBLE);
            imageView.setAlpha(1f);
            imageView.setZ(1f);
            textureView.setZ(0f);
        }
        if (backPressCallback != null) {
            backPressCallback.setEnabled(true);
        }
        shareSharedViewForTransition();
        initializePlayer();
        if (player != null) {
            player.setPlayWhenReady(true);
            resetControlsHideTimeout();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (backPressCallback != null) {
            backPressCallback.setEnabled(false);
        }
        if (!isExiting && !hasPreparedForExit && imageView != null && textureView != null) {
            captureCurrentFrameIntoImageView();
            imageView.setVisibility(View.VISIBLE);
            imageView.setAlpha(1f);
            imageView.setZ(1f);
            textureView.setZ(0f);
        }
        cleanupPlayer();
    }

    @Override
    public void onDestroyView() {
        if (metadataExecutor != null) {
            metadataExecutor.shutdownNow();
            metadataExecutor = null;
        }
        uiHandler.removeCallbacksAndMessages(null);
        super.onDestroyView();
    }

    // -------------------------------------------------------------------------
    // Modular Setup Methods
    // -------------------------------------------------------------------------

    private void extractArguments() {
        if (getArguments() != null) {
            currentPosition = requireArguments().getInt(ARG_POSITION);
            String albumId = requireArguments().getString(ARG_ALBUM_ID); // Extract the key

            // FIXED: Grab the ultra-light skeleton directly from the isolated Shared Pool
            java.util.List<GalleryMediaItem> currentPool = SharedMediaPool.getPool(albumId);

            if (currentPosition >= 0 && currentPosition < currentPool.size()) {
                currentMediaItem = currentPool.get(currentPosition);
            } else {
                return; // Guard against crashes
            }

            currentWidth = currentMediaItem.width;
            currentHeight = currentMediaItem.height;

            // Rebuild the URI (supports customUri for Vault/legacy trash as well as MediaStore)
            currentUri = currentMediaItem.getUri();

            // FIXED: Trashed state comes directly from the album ID argument
            isTrashed = "trash".equals(albumId);
        }
    }

    private void bindViews(View view) {
        imageView = view.findViewById(R.id.image_view);
        imageView.setZ(1f); // Thumbnail visible on top initially

        playerContainer = view.findViewById(R.id.player_container);
        textureView = view.findViewById(R.id.textureView);
        textureView.setZ(0f);
        textureView.setVideoSize(currentWidth, currentHeight);

        loadingIndicator = view.findViewById(R.id.loadingIndicator);
        playPauseButton = view.findViewById(R.id.playPauseButton);
        muteButton = view.findViewById(R.id.muteButton);
        speedButton = view.findViewById(R.id.speedButton);
        seekFeedbackText = view.findViewById(R.id.seekFeedbackText);
        slider = view.findViewById(R.id.slider);
        currentTimeText = view.findViewById(R.id.currentTimeText);
        totalTimeText = view.findViewById(R.id.totalTimeText);
        controlsLayout = view.findViewById(R.id.controlsLayout);
        wavyProgressIndicator = view.findViewById(R.id.wavyProgressIndicator);
        controlsLayout.setVisibility(View.GONE);
        controlsLayout.setAlpha(0f);
        playPauseButton.setVisibility(View.GONE);
        playPauseButton.setAlpha(0f);
        if (wavyProgressIndicator != null) {
            wavyProgressIndicator.setVisibility(View.GONE);
            wavyProgressIndicator.setAlpha(0f);
        }
        isControlsVisible = false;
        gestureFrameLayout = view.findViewById(R.id.video_surface_frame);
        scrollContainer = view.findViewById(R.id.scroll_container);
        bottomDetailsPanel = view.findViewById(R.id.bottom_details_panel);
        extraBackBtn = view.findViewById(R.id.extra_back_button);

        ViewCompat.setTransitionName(imageView, "media_" + currentPosition);
        extraBackBtn.setOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());

        setupControls();
        setupGestureListeners();
    }

    public View getSharedElementView() {
        return imageView;
    }

    private void setupUI(View view) {
        view.post(() -> {
            if (!isAdded() || playerContainer == null || bottomDetailsPanel == null) return;
            int screenHeight = view.getHeight();

            ViewGroup.LayoutParams containerParams = playerContainer.getLayoutParams();
            containerParams.height = screenHeight;
            playerContainer.setLayoutParams(containerParams);

            ViewGroup.LayoutParams panelParams = bottomDetailsPanel.getLayoutParams();
            panelParams.height = (int) (screenHeight * 0.70f);
            bottomDetailsPanel.setLayoutParams(panelParams);
        });
    }

    private void setupBackPressHandler() {
        backPressCallback = new OnBackPressedCallback(isResumed()) {
            @Override
            public void handleOnBackPressed() {
                // 1. Handle Scrolling first
                if (scrollContainer != null && scrollContainer.getScrollY() > 0) {
                    scrollContainer.smoothScrollTo(0, 0);
                    return;
                }

                // 2. Capture current video frame & hide controls for seamless return transition
                prepareForExit();
                if (gestureFrameLayout != null && imageView != null
                        && (isZoomed || gestureFrameLayout.getController().getState().getZoom() != 1f)) {
                    applyTransformToImageView(gestureFrameLayout.getController().getState());
                }
                isExiting = true;
                if (interactionListener != null) {
                    interactionListener.onShareSharedView(imageView);
                }

                setEnabled(false);

                // 5. Trigger Activity exit
                requireActivity().getOnBackPressedDispatcher().onBackPressed();
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), backPressCallback);
    }

    private void setupGlide() {
        if (currentUri == null) {
            awaitEnterTransitionCompletion();
            return;
        }
        Glide.with(this)
                .load(currentUri)
                .fitCenter()
                .listener(new RequestListener<Drawable>() {
                    @Override
                    public boolean onLoadFailed(@Nullable GlideException e, Object model,
                                                Target<Drawable> target, boolean isFirstResource) {
                        if (!isAdded() || getActivity() == null) return false;
                        getActivity().supportStartPostponedEnterTransition();
                        awaitEnterTransitionCompletion();
                        return false;
                    }

                    @Override
                    public boolean onResourceReady(Drawable resource, Object model,
                                                   Target<Drawable> target, DataSource dataSource,
                                                   boolean isFirstResource) {
                        if (imageView == null) return false;
                        imageView.post(() -> {
                            if (!isAdded() || getActivity() == null) return;
                            getActivity().supportStartPostponedEnterTransition();
                            awaitEnterTransitionCompletion();
                            if (resource != null) alignPanelToTrueBottom(resource);
                        });
                        return false;
                    }
                })
                .into(imageView);
    }

    private void awaitEnterTransitionCompletion() {
        if (!isEnterTransitionRunning || hasCompletedInitialEnter) {
            isEnterTransitionRunning = false;
            return;
        }
        android.app.Activity activity = getActivity();
        if (activity == null || activity.getWindow() == null) {
            completeEnterTransition();
            return;
        }
        android.transition.Transition enterTransition = activity.getWindow().getSharedElementEnterTransition();
        final Runnable fallbackRunnable = this::completeEnterTransition;
        uiHandler.postDelayed(fallbackRunnable, 260L);
        if (enterTransition != null) {
            enterTransition.addListener(new android.transition.Transition.TransitionListener() {
                @Override
                public void onTransitionStart(android.transition.Transition transition) {}

                @Override
                public void onTransitionEnd(android.transition.Transition transition) {
                    transition.removeListener(this);
                    uiHandler.removeCallbacks(fallbackRunnable);
                    completeEnterTransition();
                }

                @Override
                public void onTransitionCancel(android.transition.Transition transition) {
                    transition.removeListener(this);
                    uiHandler.removeCallbacks(fallbackRunnable);
                    completeEnterTransition();
                }

                @Override
                public void onTransitionPause(android.transition.Transition transition) {}

                @Override
                public void onTransitionResume(android.transition.Transition transition) {}
            });
        }
    }

    private void completeEnterTransition() {
        if (!isEnterTransitionRunning) return;
        isEnterTransitionRunning = false;
        hasCompletedInitialEnter = true;
        if (!isAdded() || isExiting || hasPreparedForExit) return;
        if (hasRenderedFirstFrame) {
            promoteTextureViewAfterFirstFrame();
        } else if (loadingIndicator != null && player != null
                && player.getPlaybackState() == Player.STATE_BUFFERING) {
            loadingIndicator.setVisibility(View.VISIBLE);
        }
    }

    // -------------------------------------------------------------------------
    // Gesture & Zoom Logic
    // -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private void setupGestureListeners() {
        gestureFrameLayout.getController().getSettings()
                .setMaxZoom(10f).setMinZoom(0.1f)
                .setDoubleTapZoom(2f).setPanEnabled(true)
                .setZoomEnabled(true).setOverscrollDistance(0f, 0f);

        gestureFrameLayout.getController().addOnStateChangeListener(new GestureController.OnStateChangeListener() {
            @Override
            public void onStateChanged(State state) {
                if (gestureFrameLayout == null || getView() == null || isExiting) return;
                handlePinchStateChanges(state.getZoom());
            }
            @Override
            public void onStateReset(State oldState, State newState) {}
        });

        final float[] initialX = {0f};
        final float[] initialY = {0f};
        final boolean[] directionDetermined = {false};

        gestureFrameLayout.setOnTouchListener((view, event) -> {
            if (scrollContainer.getScrollY() > 0) return false;

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    userInteracting = true;
                    playerContainer.animate().cancel();
                    initialX[0] = event.getRawX();
                    initialY[0] = event.getRawY();
                    directionDetermined[0] = false;
                    isExitDanceActive = false;
                    isZoomInActive = false;
                    isVerticalDragActive = false;

                    playerContainer.setTranslationY(0f);
                    playerContainer.setScaleX(1f);
                    playerContainer.setScaleY(1f);
                    gestureFrameLayout.getController().getSettings().setZoomEnabled(true);
                    gestureFrameLayout.getController().getSettings().setMinZoom(0.1f);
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
                            prepareForExit();
                            if (interactionListener != null) {
                                interactionListener.onRequireViewPagerSwipeDisable(true);
                            }
                        }
                    }

                    if (isVerticalDragActive) {
                        playerContainer.setTranslationX(dx * 0.5f);
                        playerContainer.setTranslationY(dy);

                        float cappedDy = Math.min(Math.abs(dy), SWIPE_COMMIT_THRESHOLD * 2f);
                        float dragScale = 1f - ((cappedDy / (SWIPE_COMMIT_THRESHOLD * 2f)) * 0.20f);
                        playerContainer.setScaleX(dragScale);
                        playerContainer.setScaleY(dragScale);

                        float alpha = 1f - Math.min(1f, Math.abs(dy) / SWIPE_COMMIT_THRESHOLD);
                        lastTransparencyAlpha = alpha;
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

        gestureFrameLayout.getController().setOnGesturesListener(new GestureController.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(@NonNull MotionEvent event) {
                if (scrollContainer.getScrollY() > 0) {
                    requireActivity().getOnBackPressedDispatcher().onBackPressed();
                } else {
                    toggleControlsVisibility();
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(@NonNull MotionEvent event) {
                if (player == null || playerContainer == null || playerContainer.getWidth() <= 0) return false;
                float x = event.getX();
                float w = playerContainer.getWidth();
                if (x < w * 0.35f) {
                    seekBy(-10_000L, "-10s");
                    return true;
                } else if (x > w * 0.65f) {
                    seekBy(10_000L, "+10s");
                    return true;
                } else {
                    if (player.isPlaying()) pause();
                    else play();
                    showControlsInternal();
                    resetControlsHideTimeout();
                    return true;
                }
            }
        });
    }

    private void handlePinchStateChanges(float currentZoom) {
        if (!userInteracting || isVerticalDragActive) return;

        if (!isExitDanceActive && !isZoomInActive) {
            if (currentZoom < 0.95f) {
                isExitDanceActive = true;
                prepareForExit();
                gestureFrameLayout.getController().getSettings().setRotationEnabled(true);
                gestureFrameLayout.getController().getSettings().disableBounds();
                if (interactionListener != null) {
                    interactionListener.onRequireViewPagerSwipeDisable(true);
                    interactionListener.onRequestFullScreen(false, true);
                }
            } else if (currentZoom > 1.05f) {
                isZoomInActive = true;
                isZoomed = true;
                gestureFrameLayout.getController().getSettings().setMinZoom(1.0f);
                gestureFrameLayout.getController().getSettings().setOverzoomFactor(1f);
                if (interactionListener != null) {
                    interactionListener.onRequireViewPagerSwipeDisable(true);
                    interactionListener.onTransparencyRequested(1f);
                    interactionListener.onRequestDarkMode(true);
                    interactionListener.onRequestFullScreen(true, true);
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
        gestureFrameLayout.getController().getSettings().setZoomEnabled(true);

        if (isVerticalDragActive) {
            isVerticalDragActive = false;
            if (Math.abs(playerContainer.getTranslationY()) >= SWIPE_COMMIT_THRESHOLD) {
                triggerExit();
            } else {
                cancelVerticalDrag();
            }
            return true;
        }

        float currentZoom = gestureFrameLayout.getController().getState().getZoom();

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
                gestureFrameLayout.getController().resetState();
                if (interactionListener != null) {
                    interactionListener.onRequireViewPagerSwipeDisable(false);
                }
            } else {
                isZoomInActive = false;
            }
            return true;
        }

        return false;
    }

    private void cancelVerticalDrag() {
        final float startAlpha = lastTransparencyAlpha;
        playerContainer.animate()
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200)
                .setUpdateListener(animation -> {
                    if (interactionListener != null && !isExiting) {
                        float fraction = animation.getAnimatedFraction();
                        float alpha = startAlpha + (1f - startAlpha) * fraction;
                        lastTransparencyAlpha = alpha;
                        interactionListener.onTransparencyRequested(alpha);
                    }
                })
                .withEndAction(() -> {
                    if (isExiting || isVerticalDragActive || isExitDanceActive || !isAdded()) return;
                    hasPreparedForExit = false;
                    lastTransparencyAlpha = 1f;
                    resetImageViewTransform();
                    if (wasPlayingBeforeDrag && player != null) play();
                    textureView.setVisibility(View.VISIBLE);
                    textureView.setZ(1f);
                    imageView.setZ(0f);
                    if (interactionListener != null) {
                        interactionListener.onTransparencyRequested(1f);
                        interactionListener.onRequireViewPagerSwipeDisable(false);
                    }
                })
                .start();
    }

    private void resetToDefaultState() {
        isExitDanceActive = false;
        isZoomInActive = false;
        isZoomed = false;
        hasPreparedForExit = false;
        lastTransparencyAlpha = 1f;
        resetImageViewTransform();

        if (wasPlayingBeforeDrag && player != null) play();
        textureView.setVisibility(View.VISIBLE);
        textureView.setZ(1f);
        imageView.setZ(0f);

        gestureFrameLayout.getController().getSettings().setMinZoom(1.0f);
        gestureFrameLayout.getController().getSettings().setRotationEnabled(false);
        gestureFrameLayout.getController().getSettings().enableBounds();
        gestureFrameLayout.getController().getSettings().setOverzoomFactor(2f);
        gestureFrameLayout.getController().resetState();

        if (interactionListener != null) {
            interactionListener.onTransparencyRequested(1f);
            interactionListener.onRequireViewPagerSwipeDisable(false);
            interactionListener.onRequestDarkMode(false);
            interactionListener.onRequestFullScreen(false, true);
        }
    }

    // -------------------------------------------------------------------------
    // Exit Handling
    // -------------------------------------------------------------------------

    private void prepareForExit() {
        if (isExiting || hasPreparedForExit) return;
        hasPreparedForExit = true;
        wasPlayingBeforeDrag = player != null && player.isPlaying();
        if (player != null) pause();
        if (controlsLayout != null) {
            controlsLayout.animate().cancel();
            controlsLayout.setVisibility(View.GONE);
        }
        if (playPauseButton != null) {
            playPauseButton.animate().cancel();
            playPauseButton.setVisibility(View.GONE);
        }
        if (loadingIndicator != null) loadingIndicator.setVisibility(View.GONE);
        if (seekFeedbackText != null) seekFeedbackText.setVisibility(View.GONE);
        if (wavyProgressIndicator != null) {
            wavyProgressIndicator.animate().cancel();
            wavyProgressIndicator.setVisibility(View.GONE);
        }
        isControlsVisible = false;

        captureCurrentFrameIntoImageView();
        imageView.setVisibility(View.VISIBLE);
        imageView.setAlpha(1f);
        imageView.setZ(1f);
        textureView.setZ(0f);
        textureView.setVisibility(View.INVISIBLE);
    }

    private void captureCurrentFrameIntoImageView() {
        if (textureView != null && imageView != null
                && textureView.isAvailable()
                && textureView.getWidth() > 0 && textureView.getHeight() > 0) {
            android.graphics.Bitmap frame = textureView.getBitmap();
            if (frame != null) {
                imageView.setImageBitmap(frame);
            }
        }
    }

    private void triggerExit() {
        if (isExiting) return;
        isExiting = true;
        if (player != null) pause();
        if (backPressCallback != null) backPressCallback.setEnabled(false);

        if (gestureFrameLayout != null && imageView != null && isAdded()) {
            final State stateCopy = gestureFrameLayout.getController().getState().copy();

            imageView.post(() -> {
                if (!isAdded()) return;

                if (playerContainer.getTranslationY() != 0 || playerContainer.getTranslationX() != 0) {
                    imageView.setPivotX(imageView.getWidth() / 2f);
                    imageView.setPivotY(imageView.getHeight() / 2f);
                    imageView.setRotation(0f);
                    imageView.setTranslationX(playerContainer.getTranslationX());
                    imageView.setTranslationY(playerContainer.getTranslationY());
                    imageView.setScaleX(playerContainer.getScaleX());
                    imageView.setScaleY(playerContainer.getScaleY());
                    playerContainer.setTranslationX(0f);
                    playerContainer.setTranslationY(0f);
                    playerContainer.setScaleX(1f);
                    playerContainer.setScaleY(1f);
                } else {
                    applyTransformToImageView(stateCopy);
                }

                if (interactionListener != null) {
                    interactionListener.onShareSharedView(imageView);
                }

                requireActivity().getOnBackPressedDispatcher().onBackPressed();
            });
        } else {
            requireActivity().getOnBackPressedDispatcher().onBackPressed();
        }
    }

    private void applyTransformToImageView(State state) {
        if (imageView == null || state == null) return;
        if (gestureFrameLayout != null) {
            gestureFrameLayout.getController().getState().set(0f, 0f, 1f, 0f);
            gestureFrameLayout.getController().updateState();
        }

        imageView.setPivotX(0f);
        imageView.setPivotY(0f);
        imageView.setScaleX(state.getZoom());
        imageView.setScaleY(state.getZoom());
        imageView.setTranslationX(state.getX());
        imageView.setTranslationY(state.getY());
        imageView.setRotation(state.getRotation());
    }

    private void resetImageViewTransform() {
        if (imageView == null) return;
        imageView.setPivotX(imageView.getWidth() / 2f);
        imageView.setPivotY(imageView.getHeight() / 2f);
        imageView.setScaleX(1f);
        imageView.setScaleY(1f);
        imageView.setTranslationX(0f);
        imageView.setTranslationY(0f);
        imageView.setRotation(0f);
    }

    // -------------------------------------------------------------------------
    // Bottom Panel & Scroll Logic
    // -------------------------------------------------------------------------

    private void setupBottomPanelDetails() {
        if (currentMediaItem == null || currentUri == null) return;

        TextView titleView        = bottomDetailsPanel.findViewById(R.id.title_view);
        TextView dateTakenShort   = bottomDetailsPanel.findViewById(R.id.date_taken);
        TextView timeTakenShort   = bottomDetailsPanel.findViewById(R.id.time_taken);
        TextView dimensionsText   = bottomDetailsPanel.findViewById(R.id.dimensions_text);
        resolutionText            = bottomDetailsPanel.findViewById(R.id.resolution_text);
        TextView pathText         = bottomDetailsPanel.findViewById(R.id.path_text);

        LinearLayout ocrHeader = bottomDetailsPanel.findViewById(R.id.ocr_header);
        View ocrContainer      = bottomDetailsPanel.findViewById(R.id.ocr_expandable_container);
        ocrHeader.setVisibility(View.GONE);
        ocrContainer.setVisibility(View.GONE);

        java.text.SimpleDateFormat sdfDate = new java.text.SimpleDateFormat("MMMM dd, yyyy", java.util.Locale.getDefault());
        java.text.SimpleDateFormat sdfTime = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault());
        long bestMillis  = currentMediaItem.getBestDateMillis();

        dateTakenShort.setText(sdfDate.format(new java.util.Date(bestMillis)));
        timeTakenShort.setText(sdfTime.format(new java.util.Date(bestMillis)));
        dimensionsText.setText(String.format(java.util.Locale.US, "%dx%d", currentMediaItem.width, currentMediaItem.height));
        resolutionText.setText("–");

        TextView sizeText         = bottomDetailsPanel.findViewById(R.id.size_text);

        // FIXED: JIT File lookup for File Path, Title, and Size
        if (metadataExecutor != null && !metadataExecutor.isShutdown()) {
            metadataExecutor.execute(() -> {
                String dName = "Unknown Video";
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
                        dSize = android.text.format.Formatter.formatShortFileSize(requireContext(), file.length());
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
                            if (bytes > 0) dSize = android.text.format.Formatter.formatShortFileSize(requireContext(), bytes);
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
                        if (sizeText != null) sizeText.setText(finalSize);
                    }
                });
            });
        }
    }

    private void alignPanelToTrueBottom(Drawable resource) {
        if (getView() == null || playerContainer == null || bottomDetailsPanel == null) return;
        int screenHeight = getView().getHeight();
        int screenWidth  = getView().getWidth();
        float imgWidth   = resource.getIntrinsicWidth();
        float imgHeight  = resource.getIntrinsicHeight();

        if (imgWidth > 0 && imgHeight > 0 && screenWidth > 0 && screenHeight > 0) {
            float scale          = Math.min((float) screenWidth / imgWidth, (float) screenHeight / imgHeight);
            float renderedHeight = imgHeight * scale;
            int overlapPx        = (int) (20 * getResources().getDisplayMetrics().density);

            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) bottomDetailsPanel.getLayoutParams();
            if (renderedHeight < screenHeight) {
                int emptyBottomSpace   = (int) ((screenHeight - renderedHeight) / 2f);
                params.topMargin       = -(emptyBottomSpace + overlapPx);
                dynamicScrollThreshold = Math.min(50 + emptyBottomSpace, MAX_SCROLL_THRESHOLD);
            } else {
                params.topMargin       = -overlapPx;
                dynamicScrollThreshold = 50;
            }
            bottomDetailsPanel.setLayoutParams(params);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupScrollBehavior() {
        GestureDetector gestureDetector = new GestureDetector(requireContext(),
                new GestureDetector.SimpleOnGestureListener() {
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
            if (!isFling && (event.getAction() == MotionEvent.ACTION_UP
                    || event.getAction() == MotionEvent.ACTION_CANCEL)) {
                int scrollY   = scrollContainer.getScrollY();
                int maxScroll = scrollContainer.getChildAt(0).getHeight() - scrollContainer.getHeight();
                if (scrollY > 0 && scrollY < maxScroll) {
                    scrollContainer.post(() -> scrollContainer.smoothScrollTo(
                            0, scrollY > dynamicScrollThreshold ? maxScroll : 0));
                }
            }
            return false;
        });

        scrollContainer.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener)
                (v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
                    if (isZoomed && scrollY > 0) {
                        scrollContainer.scrollTo(0, 0);
                        return;
                    }

                    boolean isAtTop = scrollY == 0;
                    gestureFrameLayout.getController().getSettings().setZoomEnabled(isAtTop);
                    gestureFrameLayout.getController().getSettings().setPanEnabled(isAtTop);

                    if (interactionListener != null) {
                        if (scrollY > dynamicScrollThreshold) {
                            interactionListener.onRequireViewPagerSwipeDisable(true);
                        } else if (scrollY == 0 && !isZoomed) {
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
                wasPlayingBeforeScroll = player != null && player.isPlaying();
                pause();
                if (interactionListener != null) {
                    interactionListener.onRequestFullScreen(true, false);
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
                if (wasPlayingBeforeScroll) play();
                if (interactionListener != null) {
                    interactionListener.onRequestFullScreen(false, true);
                }
            }
            if (extraBackBtn.getVisibility() == View.VISIBLE) {
                extraBackBtn.setVisibility(View.INVISIBLE);
                extraBackBtn.setAlpha(0f);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Player Management
    // -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private void initializePlayer() {
        if (player == null && isAdded()) {
            androidx.media3.extractor.DefaultExtractorsFactory extractorsFactory =
                    new androidx.media3.extractor.DefaultExtractorsFactory()
                            .setConstantBitrateSeekingEnabled(true)
                            .setConstantBitrateSeekingAlwaysEnabled(true);
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory mediaSourceFactory =
                    com.miqu.android.gallery.vault.VaultManager.isVaultUri(currentUri)
                            ? new androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                                    new com.miqu.android.gallery.vault.VaultDataSource.Factory(requireContext()), extractorsFactory)
                            : new androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                                    requireContext(), extractorsFactory);
            player = new ExoPlayer.Builder(requireContext())
                    .setMediaSourceFactory(mediaSourceFactory)
                    .build();
            player.setPlayWhenReady(false);
            player.setRepeatMode(Player.REPEAT_MODE_ONE);
            player.setVideoTextureView(textureView);
            player.setMediaItem(MediaItem.fromUri(currentUri));
            player.prepare();
            player.addListener(createPlayerListener());
        }
    }

    private void promoteTextureViewAfterFirstFrame() {
        if (!isExiting && !hasPreparedForExit && textureView != null && imageView != null) {
            textureView.setVisibility(View.VISIBLE);
            textureView.setZ(1f);
            imageView.setZ(0f);
            showControlsInternal();
            resetControlsHideTimeout();
        }
    }

    private Player.Listener createPlayerListener() {
        return new Player.Listener() {
            @Override
            public void onVideoSizeChanged(@NonNull VideoSize videoSize) {
                if (textureView != null && videoSize.width > 0 && videoSize.height > 0) {
                    int adjustedWidth = Math.round(videoSize.width * videoSize.pixelWidthHeightRatio);
                    textureView.setVideoSize(adjustedWidth, videoSize.height);
                }
            }

            @Override
            public void onRenderedFirstFrame() {
                hasRenderedFirstFrame = true;
                if (!isEnterTransitionRunning) {
                    promoteTextureViewAfterFirstFrame();
                }
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (loadingIndicator != null) {
                    boolean showBuffering = state == Player.STATE_BUFFERING
                            && !isEnterTransitionRunning
                            && !isExiting
                            && !hasPreparedForExit;
                    loadingIndicator.setVisibility(showBuffering ? View.VISIBLE : View.GONE);
                }
                if (state == Player.STATE_READY) {
                    updateDuration();
                    resetControlsHideTimeout();
                    if (resolutionText != null) {
                        resolutionText.setText(formatTime(getEffectiveDurationMs()));
                    }
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (playPauseButton != null) {
                    playPauseButton.setIconResource(
                            isPlaying ? R.drawable.ic_player_pause : R.drawable.ic_player_play);
                    int radiusPx = Math.round((isPlaying ? 22f : 34f)
                            * getResources().getDisplayMetrics().density);
                    playPauseButton.setCornerRadius(radiusPx);
                }
                if (wavyProgressIndicator != null) {
                    if (isPlaying && !isControlsVisible) {
                        if (wavyProgressIndicator.getVisibility() != View.VISIBLE) {
                            wavyProgressIndicator.setAlpha(0f);
                            wavyProgressIndicator.setVisibility(View.VISIBLE);
                        }
                        wavyProgressIndicator.animate().alpha(1f).setDuration(180)
                                .withEndAction(null).start();
                    } else if (!isPlaying) {
                        wavyProgressIndicator.animate().alpha(0f).setDuration(150)
                                .withEndAction(() -> wavyProgressIndicator.setVisibility(View.GONE))
                                .start();
                    }
                }
                if (isPlaying) startProgressUpdates();
                else stopProgressUpdates();
            }
        };
    }

    private void cleanupPlayer() {
        stopProgressUpdates();
        cancelHideControls();
        uiHandler.removeCallbacksAndMessages(null);
        if (player != null) {
            pause();
            player.clearVideoSurface();
            player.stop();
            player.release();
            player = null;
        }
    }

    // -------------------------------------------------------------------------
    // Controls
    // -------------------------------------------------------------------------

    private void setupControls() {
        playPauseButton.setOnClickListener(v -> {
            if (player == null) return;
            if (player.isPlaying()) pause();
            else play();
            resetControlsHideTimeout();
        });

        muteButton.setOnClickListener(v -> {
            if (player == null) return;
            isMuted = !isMuted;
            player.setVolume(isMuted ? 0f : 1f);
            muteButton.setIconResource(isMuted ? R.drawable.ic_volume_off : R.drawable.ic_volume_up);
            resetControlsHideTimeout();
        });

        speedButton.setOnClickListener(v -> {
            if (player == null) return;
            speedIndex = (speedIndex + 1) % SPEED_OPTIONS.length;
            player.setPlaybackSpeed(SPEED_OPTIONS[speedIndex]);
            speedButton.setText(SPEED_LABELS[speedIndex]);
            resetControlsHideTimeout();
        });

        slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {
                isScrubbing = true;
                cancelHideControls();
            }

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                isScrubbing = false;
                if (player != null) player.seekTo((long) slider.getValue());
                resetControlsHideTimeout();
            }
        });

        slider.addOnChangeListener((s, value, fromUser) -> {
            if (fromUser) {
                currentTimeText.setText(formatTime((long) value));
                if (player != null) {
                    player.seekTo((long) value);
                }
            }
        });
    }

    private void seekBy(long deltaMs, String label) {
        if (player == null) return;
        long duration = getEffectiveDurationMs();
        long target = Math.max(0L, player.getCurrentPosition() + deltaMs);
        if (duration > 0) target = Math.min(duration, target);
        player.seekTo(target);
        if (slider != null && duration > 0) {
            slider.setValue(Math.min(slider.getValueTo(), (float) target));
        }
        updateWavyProgress(target, duration, true);
        currentTimeText.setText(formatTime(target));

        if (seekFeedbackText != null) {
            seekFeedbackText.animate().cancel();
            seekFeedbackText.setText(label);
            seekFeedbackText.setAlpha(1f);
            seekFeedbackText.setScaleX(0.92f);
            seekFeedbackText.setScaleY(0.92f);
            seekFeedbackText.setVisibility(View.VISIBLE);
            seekFeedbackText.animate()
                    .scaleX(1f).scaleY(1f).alpha(0f)
                    .setDuration(550)
                    .withEndAction(() -> seekFeedbackText.setVisibility(View.GONE))
                    .start();
        }
    }

    private void toggleControlsVisibility() {
        if (isControlsVisible) hideControlsInternal();
        else {
            showControlsInternal();
            resetControlsHideTimeout();
        }
    }

    private void showControlsInternal() {
        if (controlsLayout == null || player == null) return;
        controlsLayout.animate().cancel();
        playPauseButton.animate().cancel();
        if (wavyProgressIndicator != null) {
            wavyProgressIndicator.animate().cancel();
            wavyProgressIndicator.animate().alpha(0f).setDuration(140)
                    .withEndAction(() -> wavyProgressIndicator.setVisibility(View.GONE)).start();
        }
        if (controlsLayout.getVisibility() != View.VISIBLE) {
            controlsLayout.setAlpha(0f);
            controlsLayout.setVisibility(View.VISIBLE);
        }
        if (playPauseButton.getVisibility() != View.VISIBLE) {
            playPauseButton.setAlpha(0f);
            playPauseButton.setScaleX(0.9f);
            playPauseButton.setScaleY(0.9f);
            playPauseButton.setVisibility(View.VISIBLE);
        }
        controlsLayout.animate().alpha(1f).setDuration(180).withEndAction(null).start();
        playPauseButton.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200)
                .withEndAction(null).start();
        isControlsVisible = true;
        if (interactionListener != null) {
            interactionListener.onRequestFullScreen(false, true);
            interactionListener.onRequestDarkMode(false);
        }
    }

    private void hideControlsInternal() {
        if (controlsLayout == null || player == null) return;
        controlsLayout.animate().cancel();
        playPauseButton.animate().cancel();
        controlsLayout.animate().alpha(0f).setDuration(180)
                .withEndAction(() -> controlsLayout.setVisibility(View.GONE)).start();
        playPauseButton.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(180)
                .withEndAction(() -> playPauseButton.setVisibility(View.GONE)).start();
        if (wavyProgressIndicator != null && player.isPlaying()) {
            wavyProgressIndicator.animate().cancel();
            if (wavyProgressIndicator.getVisibility() != View.VISIBLE) {
                wavyProgressIndicator.setAlpha(0f);
                wavyProgressIndicator.setVisibility(View.VISIBLE);
            }
            wavyProgressIndicator.animate().alpha(1f).setDuration(200).withEndAction(null).start();
        }
        isControlsVisible = false;
        if (interactionListener != null) {
            interactionListener.onRequestFullScreen(true, true);
            interactionListener.onRequestDarkMode(true);
        }
    }

    private void resetControlsHideTimeout() {
        cancelHideControls();
        hideControlsRunnable = this::hideControlsInternal;
        if (player != null) uiHandler.postDelayed(hideControlsRunnable, CONTROLLER_HIDE_TIMEOUT_MS);
    }

    private void cancelHideControls() {
        if (hideControlsRunnable != null) {
            uiHandler.removeCallbacks(hideControlsRunnable);
            hideControlsRunnable = null;
        }
    }

    // -------------------------------------------------------------------------
    // Player Helpers
    // -------------------------------------------------------------------------

    private void play() {
        if (player != null) player.play();
    }

    private void pause() {
        if (player != null) player.pause();
    }

    private long getEffectiveDurationMs() {
        long d = (player != null) ? player.getDuration() : androidx.media3.common.C.TIME_UNSET;
        if (d > 0 && d != androidx.media3.common.C.TIME_UNSET) {
            return d;
        }
        if (currentMediaItem != null && currentMediaItem.duration > 0) {
            return currentMediaItem.duration;
        }
        return 0L;
    }

    private void updateDuration() {
        if (player == null) return;
        long duration = getEffectiveDurationMs();
        if (duration <= 0) {
            return;
        }
        slider.setValueFrom(0f);
        slider.setValueTo(Math.max(1f, (float) duration));
        long pos = Math.max(0L, Math.min(duration, player.getCurrentPosition()));
        slider.setValue((float) pos);
        updateWavyProgress(pos, duration, false);
        totalTimeText.setText(formatTime(duration));
    }

    private void updateWavyProgress(long posMs, long durationMs, boolean animate) {
        if (wavyProgressIndicator == null || durationMs <= 0) return;
        int norm = (int) Math.max(0L, Math.min(1000L, (posMs * 1000L) / durationMs));
        wavyProgressIndicator.setProgress(norm, animate);
    }

    private void startProgressUpdates() {
        uiHandler.removeCallbacks(progressRunnable);
        uiHandler.post(progressRunnable);
    }

    private void stopProgressUpdates() {
        uiHandler.removeCallbacks(progressRunnable);
    }

    private String formatTime(long millis) {
        if (millis <= 0 || millis == androidx.media3.common.C.TIME_UNSET) {
            return "00:00";
        }
        long totalSeconds = millis / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", totalSeconds / 60, totalSeconds % 60);
    }

    // -------------------------------------------------------------------------
    // Shared Element Transition
    // -------------------------------------------------------------------------

    private void shareSharedViewForTransition() {
        if (imageView != null && interactionListener != null) {
            interactionListener.onShareSharedView(imageView);
        }
    }
}