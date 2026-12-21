package com.anis.android.watch.reelviewer;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.AppCompatSeekBar;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.preference.PreferenceManager;

import com.anis.android.watch.R;
import com.anis.android.watch.nativeplayer.NativeExoPlayerController;
import com.anis.android.watch.nativeplayer.NerdyPlayerDialogs;
import com.anis.android.watch.nativeplayer.PlayerStats;
import com.anis.android.watch.nativeplayer.PlayerStreamFetcher;
import com.anis.android.watch.nativeplayer.StreamFormat;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import android.view.GestureDetector;
import android.view.MotionEvent;

import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class ReelFragment extends Fragment {

    private static final String ARG_VIDEO_ID = "video_id";
    private static final String ARG_TITLE = "title";
    private static final String ARG_CHANNEL = "channel";
    private static final String ARG_VIEWS = "views";
    private static final String ARG_THUMB = "thumbnail_url";
    private static final String ARG_CHANNEL_THUMB = "channel_thumb";
    private static final String ARG_DURATION = "duration";
    private static final String ARG_USE_EXO = "use_exo";
    private static final String ARG_API_KEY = "api_key";
    private static final String ARG_CONTEXT_JSON = "context_json";

    private String videoId;
    private String shortTitle = "";
    private String shortChannel = "";
    private String shortViews = "";
    private String shortThumbnailUrl = "";
    private String shortChannelThumb = "";
    private String shortDuration = "";
    private boolean useExoPlayer;
    private String apiKey;
    private JSONObject innerTubeContext;

    private ReelWebView webView;
    private boolean isPlayerReady = false;
    private boolean isVisibleToUser = false;
    private double lastPosition = 0;

    private PlayerView exoPlayerView;
    private View reelNativeOverlay;
    private ProgressBar loadingSpinner;
    private ImageView playPauseOverlay;
    private AppCompatImageButton reelBackBtn;
    private AppCompatImageButton reelMuteBtn;
    private AppCompatImageButton reelSettingsBtn;
    private AppCompatImageButton reelBookmarkBtn;
    private AppCompatImageButton reelIframeBookmarkBtn;
    private AppCompatImageButton reelShareBtn;
    private AppCompatImageButton reelSpeedBtn;
    private TextView reelChannelText;
    private TextView reelTitleText;
    private TextView reelMetaText;
    private TextView reelSpeedLabel;
    private TextView reelStatsOverlay;
    private TextView reelGestureBadge;
    private AppCompatSeekBar reelSeekBar;

    private NativeExoPlayerController nativeController;
    private boolean isNativeLoaded = false;
    private boolean isNativeFetching = false;
    private boolean isSeeking = false;
    private boolean isTitleExpanded = false;
    private boolean isStatsOverlayVisible = false;
    private int shortResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
    private float speedBeforeHold = 1.0f;
    private long currentDurationMs = 0L;

    private static String cachedHTML = null;
    private WebViewPool webViewPool;

    public static ReelFragment newInstance(String videoId) {
        return newInstance(videoId, "", "", "", "", "", "", false, null, null);
    }

    public static ReelFragment newInstance(
            String videoId,
            String title,
            String channelName,
            String views,
            String thumbnailUrl,
            String channelThumb,
            String duration,
            boolean useExoPlayer,
            @Nullable String apiKey,
            @Nullable String innerTubeContextJson
    ) {
        ReelFragment fragment = new ReelFragment();
        Bundle args = new Bundle();
        args.putString(ARG_VIDEO_ID, videoId);
        args.putString(ARG_TITLE, title != null ? title : "");
        args.putString(ARG_CHANNEL, channelName != null ? channelName : "");
        args.putString(ARG_VIEWS, views != null ? views : "");
        args.putString(ARG_THUMB, thumbnailUrl != null ? thumbnailUrl : "");
        args.putString(ARG_CHANNEL_THUMB, channelThumb != null ? channelThumb : "");
        args.putString(ARG_DURATION, duration != null ? duration : "");
        args.putBoolean(ARG_USE_EXO, useExoPlayer);
        args.putString(ARG_API_KEY, apiKey);
        args.putString(ARG_CONTEXT_JSON, innerTubeContextJson);
        fragment.setArguments(args);
        return fragment;
    }

    public void setWebViewPool(WebViewPool pool) {
        this.webViewPool = pool;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            videoId = getArguments().getString(ARG_VIDEO_ID);
            shortTitle = getArguments().getString(ARG_TITLE, "");
            shortChannel = getArguments().getString(ARG_CHANNEL, "");
            shortViews = getArguments().getString(ARG_VIEWS, "");
            shortThumbnailUrl = getArguments().getString(ARG_THUMB, "");
            shortChannelThumb = getArguments().getString(ARG_CHANNEL_THUMB, "");
            shortDuration = getArguments().getString(ARG_DURATION, "");
            useExoPlayer = getArguments().getBoolean(ARG_USE_EXO, false);
            apiKey = getArguments().getString(ARG_API_KEY);
            String ctxStr = getArguments().getString(ARG_CONTEXT_JSON);
            if (ctxStr != null && !ctxStr.isEmpty()) {
                try {
                    innerTubeContext = new JSONObject(ctxStr);
                } catch (Exception ignored) {
                    innerTubeContext = null;
                }
            }
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_reel, container, false);
        exoPlayerView = view.findViewById(R.id.reelExoPlayerView);
        reelNativeOverlay = view.findViewById(R.id.reelNativeOverlay);
        loadingSpinner = view.findViewById(R.id.loadingSpinner);
        playPauseOverlay = view.findViewById(R.id.reelPlayPauseOverlay);
        reelBackBtn = view.findViewById(R.id.reelBackBtn);
        reelMuteBtn = view.findViewById(R.id.reelMuteBtn);
        reelSettingsBtn = view.findViewById(R.id.reelSettingsBtn);
        reelBookmarkBtn = view.findViewById(R.id.reelBookmarkBtn);
        reelIframeBookmarkBtn = view.findViewById(R.id.reelIframeBookmarkBtn);
        reelShareBtn = view.findViewById(R.id.reelShareBtn);
        reelSpeedBtn = view.findViewById(R.id.reelSpeedBtn);
        reelChannelText = view.findViewById(R.id.reelChannelText);
        reelTitleText = view.findViewById(R.id.reelTitleText);
        reelMetaText = view.findViewById(R.id.reelMetaText);
        reelSpeedLabel = view.findViewById(R.id.reelSpeedLabel);
        reelStatsOverlay = view.findViewById(R.id.reelStatsOverlay);
        reelGestureBadge = view.findViewById(R.id.reelGestureBadge);
        reelSeekBar = view.findViewById(R.id.reelSeekBar);

        if (useExoPlayer) {
            if (reelIframeBookmarkBtn != null) {
                reelIframeBookmarkBtn.setVisibility(View.GONE);
            }
            bindBookmarkButton(reelBookmarkBtn);
            setupExoPlayer(view);
        } else {
            if (reelIframeBookmarkBtn != null) {
                reelIframeBookmarkBtn.setVisibility(View.VISIBLE);
                bindBookmarkButton(reelIframeBookmarkBtn);
            }
            webView = (webViewPool != null) ? webViewPool.acquire() : new ReelWebView(requireContext());
            if (webView.getParent() instanceof ViewGroup) {
                ((ViewGroup) webView.getParent()).removeView(webView);
            }
            ((ViewGroup) view.findViewById(R.id.webViewContainer)).addView(webView, 0);
            setupWebView();
        }
        return view;
    }

    @OptIn(markerClass = UnstableApi.class)
    private void setupExoPlayer(View root) {
        exoPlayerView.setVisibility(View.VISIBLE);
        exoPlayerView.setResizeMode(shortResizeMode);
        reelNativeOverlay.setVisibility(View.VISIBLE);
        loadingSpinner.setVisibility(View.VISIBLE);

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
        isStatsOverlayVisible = prefs.getBoolean(NativeExoPlayerController.PREF_NATIVE_STATS_ENABLED, false);
        if (reelStatsOverlay != null) {
            reelStatsOverlay.setVisibility(isStatsOverlayVisible ? View.VISIBLE : View.GONE);
        }

        View topBar = root.findViewById(R.id.reelTopBar);
        View bottomBar = root.findViewById(R.id.reelBottomBar);
        topBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x99000000, Color.TRANSPARENT}
        ));
        bottomBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xCC000000, 0x66000000, Color.TRANSPARENT}
        ));

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            int padTop = Math.max(dpToPx(12), sysBars.top + dpToPx(8));
            int padBottom = Math.max(dpToPx(12), sysBars.bottom + dpToPx(8));
            topBar.setPadding(topBar.getPaddingLeft(), padTop, topBar.getPaddingRight(), topBar.getPaddingBottom());
            bottomBar.setPadding(bottomBar.getPaddingLeft(), bottomBar.getPaddingTop(), bottomBar.getPaddingRight(), padBottom);
            return insets;
        });

        updateMetadataTexts();

        reelBackBtn.setOnClickListener(v -> {
            if (isAdded()) requireActivity().finish();
        });

        reelTitleText.setOnClickListener(v -> {
            isTitleExpanded = !isTitleExpanded;
            reelTitleText.setMaxLines(isTitleExpanded ? 6 : 2);
        });

        nativeController = new NativeExoPlayerController(
                requireContext(),
                prefs,
                new NativeExoPlayerController.NativePlayerListener() {
                    @Override
                    public void onStateChanged(boolean isPlaying, boolean isBuffering, boolean isEnded) {
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> {
                            if (loadingSpinner != null) {
                                loadingSpinner.setVisibility(isBuffering ? View.VISIBLE : View.GONE);
                            }
                            if (playPauseOverlay != null) {
                                playPauseOverlay.setVisibility(isPlaying || isBuffering ? View.GONE : View.VISIBLE);
                            }
                        });
                    }

                    @Override
                    public void onProgress(long positionMs, long durationMs, int bufferedPercent) {
                        if (!isAdded() || isSeeking) return;
                        currentDurationMs = durationMs;
                        if (durationMs <= 0) return;
                        int progress = (int) ((positionMs * 1000L) / durationMs);
                        requireActivity().runOnUiThread(() -> {
                            if (reelSeekBar != null && !isSeeking) {
                                reelSeekBar.setProgress(progress);
                                reelSeekBar.setSecondaryProgress(bufferedPercent * 10);
                            }
                        });
                    }

                    @Override
                    public void onActiveFormatsChanged(StreamFormat videoFormat, StreamFormat audioFormat) {
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> updateMetadataTexts());
                    }

                    @Override
                    public void onPlayerError(String message) {
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> {
                            if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
                            Toast.makeText(requireContext(), "Short error: " + message, Toast.LENGTH_SHORT).show();
                        });
                    }
                }
        );
        nativeController.setAllowAudioOnly(false);
        nativeController.setMediaSessionEnabled(false);
        nativeController.setRepeatOne(true);
        nativeController.setMediaMetadata(shortTitle, shortChannel, null);
        nativeController.setReactiveRefreshHandler((vid, resumePosMs, playWhenReady) -> {
            if (!isAdded()) return;
            PlayerStreamFetcher.refreshStreamsReactively(
                    requireContext(), apiKey, innerTubeContext, vid,
                    new PlayerStreamFetcher.StreamFetchCallback() {
                        @Override
                        public void onSuccess(PlayerStreamFetcher.StreamFetchResult result) {
                            if (!isAdded()) return;
                            requireActivity().runOnUiThread(() -> {
                                if (nativeController != null) {
                                    nativeController.loadStream(result, resumePosMs, playWhenReady);
                                }
                            });
                        }

                        @Override
                        public void onError(Exception error) {
                            if (!isAdded()) return;
                            requireActivity().runOnUiThread(() -> Toast.makeText(
                                    requireContext(),
                                    "Short expired and failed to refresh",
                                    Toast.LENGTH_SHORT
                            ).show());
                        }
                    }
            );
        });
        nativeController.setExtrasListener(new NativeExoPlayerController.ExtrasListener() {
            @Override
            public void onStatsUpdated(@NonNull PlayerStats stats) {
                if (!isAdded() || !isStatsOverlayVisible || reelStatsOverlay == null) return;
                requireActivity().runOnUiThread(() -> {
                    if (reelStatsOverlay != null && isStatsOverlayVisible) {
                        reelStatsOverlay.setText(stats.formatOverlayText());
                    }
                });
            }
        });
        nativeController.attachPlayerView(exoPlayerView);

        final boolean[] isHold2xActive = {false};
        GestureDetector shortGestureDetector = new GestureDetector(
                requireContext(),
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(@NonNull MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                        if (nativeController == null) return false;
                        if (nativeController.isPlaying()) {
                            nativeController.pause();
                        } else {
                            nativeController.play();
                        }
                        return true;
                    }

                    @Override
                    public void onLongPress(@NonNull MotionEvent e) {
                        if (nativeController == null) return;
                        isHold2xActive[0] = true;
                        speedBeforeHold = nativeController.getPlaybackSpeed();
                        nativeController.setPlaybackSpeed(2.0f);
                        if (exoPlayerView.getParent() != null) {
                            exoPlayerView.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        if (reelGestureBadge != null) {
                            reelGestureBadge.setText("2.0x ▶▶");
                            reelGestureBadge.setVisibility(View.VISIBLE);
                        }
                    }
                }
        );
        exoPlayerView.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && isHold2xActive[0]) {
                isHold2xActive[0] = false;
                if (nativeController != null) {
                    nativeController.setPlaybackSpeed(speedBeforeHold);
                }
                if (reelGestureBadge != null) {
                    reelGestureBadge.setVisibility(View.GONE);
                }
                return true;
            }
            return shortGestureDetector.onTouchEvent(event);
        });

        reelMuteBtn.setOnClickListener(v -> {
            if (nativeController == null) return;
            boolean nextMuted = !nativeController.isMuted();
            nativeController.setMuted(nextMuted);
            reelMuteBtn.setImageResource(nextMuted ? R.drawable.ic_speaker_muted : R.drawable.ic_speaker);
        });

        reelSettingsBtn.setOnClickListener(v -> showShortSettingsDialog());
        reelSpeedBtn.setOnClickListener(v -> showShortSpeedPicker());
        reelShareBtn.setOnClickListener(v -> shareShort());

        reelSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                // Handled on stop tracking
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                isSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                isSeeking = false;
                if (nativeController != null && currentDurationMs > 0) {
                    long targetMs = (seekBar.getProgress() * currentDurationMs) / 1000L;
                    nativeController.seekTo(targetMs);
                }
            }
        });

        if (isVisibleToUser || isResumed()) {
            ensureNativeStreamLoaded();
        } else if (loadingSpinner != null) {
            loadingSpinner.setVisibility(View.GONE);
        }
    }

    private void ensureNativeStreamLoaded() {
        if (!useExoPlayer || !isAdded() || nativeController == null || isNativeLoaded || isNativeFetching) {
            return;
        }
        isNativeFetching = true;
        if (loadingSpinner != null) {
            loadingSpinner.setVisibility(View.VISIBLE);
        }
        PlayerStreamFetcher.fetchStreams(
                requireContext(),
                apiKey,
                innerTubeContext,
                videoId,
                new PlayerStreamFetcher.StreamFetchCallback() {
                    @Override
                    public void onSuccess(PlayerStreamFetcher.StreamFetchResult result) {
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> {
                            isNativeFetching = false;
                            if (nativeController == null) return;
                            if (result.videoDetails != null) {
                                String t = result.videoDetails.optString("title", "");
                                String ch = result.videoDetails.optString("ownerChannelName", "");
                                if (!t.isEmpty()) shortTitle = t;
                                if (!ch.isEmpty()) shortChannel = ch;
                            }
                            nativeController.setMediaMetadata(shortTitle, shortChannel, null);
                            isNativeLoaded = true;
                            nativeController.loadStream(result);
                            updateMetadataTexts();
                            if (!isVisibleToUser) {
                                nativeController.pause();
                            }
                        });
                    }

                    @Override
                    public void onError(Exception error) {
                        if (!isAdded()) return;
                        requireActivity().runOnUiThread(() -> {
                            isNativeFetching = false;
                            if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
                            String msg = error != null && error.getMessage() != null
                                    ? error.getMessage()
                                    : "Failed to load Short";
                            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show();
                        });
                    }
                }
        );
    }

    private void updateMetadataTexts() {
        if (reelChannelText != null) {
            if (shortChannel != null && !shortChannel.isEmpty()) {
                reelChannelText.setText(shortChannel.startsWith("@") ? shortChannel : "@" + shortChannel);
                reelChannelText.setVisibility(View.VISIBLE);
            } else {
                reelChannelText.setVisibility(View.GONE);
            }
        }
        if (reelTitleText != null) {
            reelTitleText.setText(shortTitle != null && !shortTitle.isEmpty() ? shortTitle : "YouTube Short");
        }
        if (reelMetaText != null) {
            StringBuilder meta = new StringBuilder();
            if (shortViews != null && !shortViews.isEmpty()) {
                meta.append(shortViews);
            }
            if (nativeController != null) {
                String quality = nativeController.getActiveQualitySummary();
                if (quality != null && !quality.isEmpty()) {
                    if (meta.length() > 0) meta.append(" • ");
                    meta.append(quality);
                }
            }
            reelMetaText.setText(meta.toString());
            reelMetaText.setVisibility(meta.length() > 0 ? View.VISIBLE : View.GONE);
        }
    }

    private void shareShort() {
        if (videoId == null || videoId.isEmpty() || !isAdded()) return;
        String url = "https://www.youtube.com/shorts/" + videoId;
        Intent shareIntent = new Intent(Intent.ACTION_SEND);
        shareIntent.setType("text/plain");
        shareIntent.putExtra(Intent.EXTRA_SUBJECT, shortTitle);
        shareIntent.putExtra(Intent.EXTRA_TEXT, (shortTitle != null && !shortTitle.isEmpty() ? shortTitle + "\n" : "") + url);
        startActivity(Intent.createChooser(shareIntent, "Share Short"));
    }

    private void showShortSpeedPicker() {
        if (nativeController == null || !isAdded()) return;
        NerdyPlayerDialogs.showSpeedPicker(requireContext(), nativeController, createShortDialogCallbacks());
    }

    @OptIn(markerClass = UnstableApi.class)
    private void showShortSettingsDialog() {
        if (nativeController == null || !isAdded()) return;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
        NerdyPlayerDialogs.showSettingsMenu(requireContext(), nativeController, prefs, createShortDialogCallbacks());
    }

    @OptIn(markerClass = UnstableApi.class)
    private NerdyPlayerDialogs.HostCallbacks createShortDialogCallbacks() {
        return new NerdyPlayerDialogs.HostCallbacks() {
            @Override
            public void onSpeedSelected(float speed) {
                if (reelSpeedLabel != null) {
                    reelSpeedLabel.setText(speed + "x");
                }
            }

            @Override
            public void onStatsVisibilityToggled(boolean enabled) {
                isStatsOverlayVisible = enabled;
                if (reelStatsOverlay != null) {
                    reelStatsOverlay.setVisibility(enabled ? View.VISIBLE : View.GONE);
                    if (enabled && nativeController != null) {
                        reelStatsOverlay.setText(nativeController.buildStatsSnapshot(0).formatOverlayText());
                    }
                }
            }

            @Override
            public Runnable getToggleResizeAction() {
                return () -> {
                    shortResizeMode = (shortResizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT)
                            ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            : AspectRatioFrameLayout.RESIZE_MODE_FIT;
                    if (exoPlayerView != null) {
                        exoPlayerView.setResizeMode(shortResizeMode);
                    }
                };
            }

            @Override
            public String getResizeLabel() {
                return shortResizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        ? "Aspect Ratio: Zoom to Fill"
                        : "Aspect Ratio: Fit Screen";
            }

            @Override
            public boolean isStatsOverlayEnabled() {
                return isStatsOverlayVisible;
            }

            @Override
            public boolean includeLongFormExtras() {
                return false;
            }
        };
    }

    private void bindBookmarkButton(@Nullable AppCompatImageButton button) {
        if (button == null || videoId == null || videoId.isEmpty()) return;
        Runnable syncIcon = () -> {
            if (!isAdded()) return;
            boolean saved = new com.anis.android.watch.playlist.PlaylistManager(requireContext())
                    .isInAnyPlaylist(videoId);
            button.setImageResource(
                    saved ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_border);
        };
        syncIcon.run();
        button.setOnClickListener(v -> {
            if (!isAdded()) return;
            com.anis.android.watch.playlist.PlaylistItem plItem = new com.anis.android.watch.playlist.PlaylistItem(
                    videoId,
                    shortTitle,
                    shortThumbnailUrl,
                    shortChannel,
                    shortChannelThumb,
                    shortDuration,
                    shortViews,
                    true
            );
            com.anis.android.watch.home.homeutils.BookmarkActionsHelper.show(
                    requireContext(), plItem, syncIcon);
        });
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private void setupWebView() {
        webView.addJavascriptInterface(new ReelBridgeInterface(new ReelWebViewListener() {
            @Override
            public void onReady() {
                isPlayerReady = true;
                if (webView == null) return;
                if (isVisibleToUser) {
                    webView.playVideo();
                } else {
                    webView.cueVideo(videoId, lastPosition);
                }
            }

            @Override
            public void onError(int errorCode) {
                // Handle errors
            }
        }), "YouTubePlayerBridge");

        String baseUrl = "https://" + requireContext().getPackageName();
        boolean goodCitizen = com.anis.android.watch.pipes.PipeRegistry
                .getPipe(PreferenceManager.getDefaultSharedPreferences(requireContext()))
                .getMode() == com.anis.android.watch.pipes.PipeMode.GOOD_CITIZEN;
        StringBuilder vars = new StringBuilder();
        vars.append("{")
                .append("'autoplay': ").append(isVisibleToUser ? 1 : 0).append(",")
                .append("'controls': 1,")
                .append("'rel': 0,")
                .append("'iv_load_policy': 3,")
                .append("'loop': 0,")
                .append("'disablekb': 1,")
                .append("'fs': 0,")
                .append("'cc_load_policy': 0,")
                .append("'playsinline': 1,")
                .append("'enablejsapi': 1");
        if (goodCitizen) {
            vars.append(",'origin': '").append(baseUrl).append("'");
        }
        vars.append("}");
        String html = loadHTMLFromRawOnce()
                .replace("<<injectedPlayerVars>>", vars.toString())
                .replace("<<injectedVideoId>>", "'" + videoId + "'");

        webView.loadDataWithBaseURL(
                baseUrl,
                html,
                "text/html",
                "utf-8",
                null
        );
    }

    private String loadHTMLFromRawOnce() {
        if (cachedHTML != null) return cachedHTML;

        try (InputStream is = getResources().openRawResource(R.raw.reel_player);
             java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = is.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            cachedHTML = baos.toString(StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            e.printStackTrace();
            cachedHTML = "";
        }

        return cachedHTML;
    }

    @Override
    public void onResume() {
        super.onResume();
        setVisibleToUser(true);
    }

    @Override
    public void onPause() {
        setVisibleToUser(false);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        if (nativeController != null) {
            nativeController.release();
            nativeController = null;
            isNativeLoaded = false;
            isNativeFetching = false;
        }
        if (webView != null) {
            if (webViewPool != null) {
                webViewPool.release(webView);
            } else {
                if (webView.getParent() instanceof ViewGroup) {
                    ((ViewGroup) webView.getParent()).removeView(webView);
                }
                webView.destroy();
            }
            webView = null;
        }
        super.onDestroyView();
    }

    public void setVisibleToUser(boolean visible) {
        isVisibleToUser = visible;
        if (useExoPlayer) {
            if (visible && !isNativeLoaded && !isNativeFetching) {
                ensureNativeStreamLoaded();
            } else if (nativeController != null && isNativeLoaded) {
                if (visible) {
                    nativeController.play();
                } else {
                    nativeController.pause();
                }
            }
            return;
        }
        if (isPlayerReady && webView != null) {
            if (visible) webView.playVideo();
            else {
                webView.pauseVideo();
            }
        }
    }
}
