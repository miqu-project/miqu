package com.anis.android.watch.home.activity;

import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.GestureDetector;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;
import android.widget.SeekBar;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.bumptech.glide.Glide;
import android.widget.Toast;


import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.AppCompatSeekBar;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.anis.android.watch.R;
import com.anis.android.watch.history.HistoryActivity;
import com.anis.android.watch.history.HistoryManager;
import com.anis.android.watch.history.WatchHistoryItem;
import com.anis.android.watch.home.adapter.FeedAdapter;
import com.anis.android.watch.home.adapter.SearchSuggestionAdapter;
import com.anis.android.watch.home.homeutils.DescriptionUtils;
import com.anis.android.watch.home.homeutils.FileUtils;
import com.anis.android.watch.home.homeutils.HomeFeedCache;
import com.anis.android.watch.home.homeutils.HomeFeedQueryBuilder;
import com.anis.android.watch.home.homeutils.HomeFeedRanker;
import com.anis.android.watch.home.homeutils.MiniPlayerTouchHelper;


import com.anis.android.watch.home.model.FeedItem;
import com.anis.android.watch.home.model.MediaItem;
import com.anis.android.watch.home.homeutils.SystemUiUtils;
import com.anis.android.watch.log.LogActivity;
import com.anis.android.watch.iframeplayer.CustomWebView;
import com.anis.android.watch.iframeplayer.PlayerBridgeInterface;
import com.anis.android.watch.iframeplayer.PlayerListener;
import com.anis.android.watch.nativeplayer.ChapterItem;
import com.anis.android.watch.nativeplayer.ChapterParser;
import com.anis.android.watch.nativeplayer.NativeExoPlayerController;
import com.anis.android.watch.nativeplayer.NativePlaybackService;
import com.anis.android.watch.nativeplayer.NerdyPlayerDialogs;
import com.anis.android.watch.nativeplayer.PipActionHelper;
import com.anis.android.watch.nativeplayer.PlayerStageTouchHelper;
import com.anis.android.watch.iframeplayer.IframeMediaPlayerAdapter;
import com.anis.android.watch.nativeplayer.PlayerStats;
import com.anis.android.watch.nativeplayer.PlayerStreamFetcher;
import com.anis.android.watch.nativeplayer.StreamFormat;
import com.anis.android.watch.pipes.PipeHost;
import com.anis.android.watch.pipes.PipeMode;
import com.anis.android.watch.pipes.PipePlayRequest;
import com.anis.android.watch.pipes.PipeRegistry;
import com.anis.android.watch.pipes.PlaybackPipe;
import com.anis.android.watch.reelviewer.ReelViewerActivity;

import com.anis.android.watch.scrappers.dataapi.YouTubeDataApiClient;
import com.anis.android.watch.scrappers.initialpage.InitialPageScrapperMain;
import com.anis.android.watch.scrappers.nextpage.NextPageScrapperMain;
import com.anis.android.watch.settings.SettingsActivity;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class MainActivity extends AppCompatActivity {

    private CustomWebView webView;
    private androidx.media3.ui.PlayerView exoPlayerView;
    private android.widget.ProgressBar nativeLoadingIndicator;
    private NativeExoPlayerController nativePlayerController;
    private com.google.android.material.appbar.AppBarLayout appBarLayout;
    private boolean isNativeModeActive = false;
    private IframeMediaPlayerAdapter iframeMediaAdapter;
    private boolean iframeMediaSessionActive = false;
    private boolean isOfflinePlayback = false;
    private String currentOfflineQualityLabel = "";
    private String currentVideoId = "";
    public static final String ACTION_SEARCH_AND_PLAY = "com.anis.android.watch.ACTION_SEARCH_AND_PLAY";
    public static final String EXTRA_QUERY = "query";
    private boolean pendingAutoPlayFirstResult = false;
    private String pendingAutoPlayQuery = null;
    private JSONObject currentVideoDetails;
    private boolean currentVideoDetailsComplete = false;
    private PlaybackPipe activePlaybackPipe;
    private PipePlayRequest activePipeRequest;
    private View bottomNav;
    private ViewGroup floatingNavPill;
    private View floatingSearchButton;
    private View[] navTabs;
    private ImageView[] navIcons;
    private TextView[] navLabels;
    private final int[] navTabIds = new int[]{
            R.id.nav_home,
            R.id.nav_shorts,
            R.id.nav_library,
            R.id.nav_more
    };
    private View shortsEmptyContainer;
    private View libraryContainer;
    private View moreContainer;
    private View searchBarContainer;
    private AppCompatImageButton toolbarBackButton;
    private TextView toolbarTitle;
    private View searchOverlay;
    private AppCompatImageButton searchOverlayBackButton;
    private android.widget.EditText searchOverlayInput;
    private AppCompatImageButton searchOverlayClearButton;
    private AppCompatImageButton searchOverlayMicButton;
    private com.miqu.android.services.client.MiquServicesClient.VoiceConnection watchVoiceConn;
    private boolean isVoiceSearchListening = false;
    private boolean isSearchOverlayOpen = false;
    private androidx.activity.OnBackPressedCallback backCallback;
    private RecyclerView searchSuggestionsRecycler;
    private SearchSuggestionAdapter searchSuggestionAdapter;
    private final List<String> cachedSearchHistoryQueries = new ArrayList<>();
    private final List<WatchHistoryItem> cachedWatchHistoryItems = new ArrayList<>();
    private FrameLayout bottomSheetLayout, webviewContainer;
    private int statusBarTopPx = 0;
    private int navBarBottomPx = 0;
    private int cutoutLeftPx = 0;
    private int cutoutTopPx = 0;
    private int cutoutRightPx = 0;
    private int cutoutBottomPx = 0;
    private View playerActionBar, controlsBottomBar, playerStageContainer;
    private View mainRootView, bottomSheetLl, descSection;
    private Integer cachedThemeBackgroundColor;
    private float currentClipCornerPx = -1f;
    private int currentClipCropX = 0;
    private int currentClipCropY = 0;
    private android.view.ViewOutlineProvider miniPlayerOutlineProvider;
    private BottomSheetBehavior<FrameLayout> bottomSheetBehavior;
    private float floatingMiniOffsetX = 0f;
    private float floatingMiniOffsetY = 0f;
    private android.view.OrientationEventListener orientationResetListener;
    private int pendingOrientationReleaseTarget = Configuration.ORIENTATION_UNDEFINED;
    private long orientationOverrideRequestedAtMs = 0L;
    private long orientationAlignedSinceMs = 0L;

    private RecyclerView videoRecyclerView;
    private RelativeLayout controls;
    private boolean isPlaying = false;
    private  boolean isMute = false;
    private static final int AUTO_HIDE_DELAY_MILLIS = 3000; // 3 seconds
    private static final int UNLOCK_PILL_DELAY_MILLIS = 2500;
    private static final int MINI_PLAYER_WIDTH_DP = 205;
    private static final int MINI_PLAYER_HEIGHT_DP = 115;
    private static final int MINI_PLAYER_MARGIN_END_DP = 12;
    private static final int MINI_PLAYER_BOTTOM_GAP_DP = 10;
    private View miniPlayerCard;
    private AppCompatImageButton miniPlayerPlayPauseBtn, miniPlayerCloseBtn;
    private LinearProgressIndicator miniPlayerProgress;
    private String currentVideoTitle = "";
    private String currentChannelName = "";
    private String currentVideoThumbnailUrl = "";
    private final Handler autoHideHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideControlsRunnable = this::hideControls;
    private final Runnable hideUnlockPillRunnable = this::hideUnlockPill;
    private boolean isPlayerControlsLocked = false;
    private boolean loadedIframeControlsVisible = false;
    private boolean loadedIframeHasOrigin = false;
    private AppCompatImageButton goodCitizenCollapseBtn;
    private View iframeCustomView;
    private android.webkit.WebChromeClient.CustomViewCallback iframeCustomViewCallback;
    private FrameLayout iframeFullscreenContainer;
    private View unlockPill;
    private TextView nativeStatsOverlay, gestureFeedbackPill;
    private View chapterPillCard;
    private TextView chapterPillLabel;
    private List<ChapterItem> activeChapters = java.util.Collections.emptyList();
    private int lastChapterIdx = -1;
    private boolean isStatsOverlayVisible = false;
    private float speedBeforeHold = 1.0f;
    private android.content.BroadcastReceiver pipActionReceiver;
    private boolean keepAudioInBackgroundFromPip = false;
    private boolean restoreVideoAfterPipBackground = false;
    private boolean wasCollapsedBeforePip = false;
    private TextView portraitDeckStatus;
    private com.google.android.material.button.MaterialButton portraitRewindBtn, portraitPlayPauseBtn,
            portraitForwardBtn, portraitSpeedBtn, portraitQualityBtn, portraitMuteBtn,
            portraitFullscreenBtn, portraitLockBtn, portraitPipBtn,
            portraitAudioBtn, portraitCaptionsBtn, portraitStatsBtn;
    private View portraitUtilsRow;
    private AppCompatImageButton settingsBtn, playPauseBtn, closePlayerBtn, muteBtn, captionBtn, lockUiBtn, fullscreenBtn;
    private boolean isLandscapeZoomed = false;
    private View rightControlZone, leftControlZone;
    private long lastBufferUpdate = 0;
    private TextView currentTimeText, totalTimeText;
    private AppCompatSeekBar seekBar;
    private double currentSecond;
    private double totalDuration;
    private  boolean isLoading = false;
    private static final long NEXT_PAGE_COOLDOWN_MS = 1200L;
    private String inFlightFeedQuery = null;
    private long feedRequestGeneration = 0L;
    private String inFlightContinuationToken = null;
    private long lastNextPageRequestMs = 0L;
    private String activeDataApiQuery = "";
    private boolean activeDataApiPopularMode = false;
    private LinearProgressIndicator progressIndicator;


    private String currentQuality = "auto";
    private float currentPlaybackRate = 1.0f;
    private List<String> availableQualities = new ArrayList<>();
    private RecyclerView recyclerView;
    private SwipeRefreshLayout swipeRefreshLayout;
    private static final int FEED_FILTER_ALL = 0;
    private static final int FEED_FILTER_VIDEOS = 1;
    private static final int FEED_FILTER_SHORTS = 2;
    private static final int MAX_REEL_INTENT_ITEMS = 60;

    private View feedFilterContainer;
    private ChipGroup feedFilterChipGroup;
    private TextView homeFeedHint;
    private TextView homeEmptyHint;
    private int activeFeedFilter = FEED_FILTER_ALL;
    private boolean isSyncingFeedFilterChip = false;
    private LinearLayoutManager feedLinearLayoutManager;
    private GridLayoutManager feedShortsGridLayoutManager;

    private FeedAdapter feedAdapter;
    private List<FeedItem> allFeedItems = new ArrayList<>();
    private List<FeedItem> feedItems = new ArrayList<>();

    private String continuationToken;
    private JSONObject innerTubeContext;
    private String innerTubeApiKey;
    private boolean hasMorePage = true;
    private SharedPreferences defaultPreferences;

    private boolean isShowingSearchResults = false;
    private String currentSearchQuery;
    private RecyclerView searchRecyclerView;
    private SwipeRefreshLayout searchSwipeRefreshLayout;
    private FeedAdapter searchFeedAdapter;
    private List<FeedItem> searchFeedItems = new ArrayList<>();
    private String searchContinuationToken;
    private JSONObject searchInnerTubeContext;
    private String searchInnerTubeApiKey;
    private boolean searchHasMorePage = true;
    private boolean isSearchLoading = false;
    private String inFlightSearchQuery = null;
    private long searchRequestGeneration = 0L;
    private String inFlightSearchContinuationToken = null;
    private long lastSearchNextPageRequestMs = 0L;
    private String activeSearchDataApiQuery = "";


    private final ActivityResultLauncher<Intent> historyLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == RESULT_OK) {
                            Intent data = result.getData();
                            if (data != null) {
                                String offlineVideoId = data.getStringExtra("offline_video_id");
                                if (offlineVideoId != null && !offlineVideoId.trim().isEmpty()) {
                                    com.anis.android.watch.offline.OfflineItem offlineItem =
                                            com.anis.android.watch.offline.OfflineManager.getInstance(this)
                                                    .getItem(offlineVideoId);
                                    if (offlineItem != null && offlineItem.isPlayableOffline()) {
                                        playOfflineItem(offlineItem);
                                    }
                                    return;
                                }
                                String videoId = data.getStringExtra("video_id");
                                if (videoId != null && !videoId.trim().isEmpty()) {
                                    MediaItem seed = new MediaItem();
                                    seed.id = videoId;
                                    seed.title = data.getStringExtra("title");
                                    seed.thumbnailUrl = data.getStringExtra("thumbnail_url");
                                    seed.channelName = data.getStringExtra("channel_name");
                                    seed.channelThumbnail = data.getStringExtra("channel_thumb");
                                    seed.duration = data.getStringExtra("duration");
                                    seed.views = data.getStringExtra("views");
                                    seed.isReel = data.getBooleanExtra("is_reel", false);
                                    if (seed.isReel) {
                                        launchQuickWatch(java.util.Collections.singletonList(seed), 0, false);
                                    } else {
                                        playNow(null, null, seed);
                                    }
                                }
                            }
                        }
                    });

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted && isNativeModeActive && nativePlayerController != null && nativePlayerController.isPlaying()) {
                    nativePlayerController.setMediaSessionEnabled(true);
                }
            });

    private void ensureNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return;
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return;
        }
        if (defaultPreferences != null && !defaultPreferences.getBoolean("pref_asked_notifications", false)) {
            defaultPreferences.edit().putBoolean("pref_asked_notifications", true).apply();
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS);
        }
    }


    private int activeNavTabId = R.id.nav_home;
    private final com.anis.android.watch.offline.OfflineManager.Listener libraryOfflineListener = () -> {
        if (activeNavTabId == R.id.nav_library) {
            refreshLibraryOverview();
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        if (savedInstanceState != null) {
            activeNavTabId = savedInstanceState.getInt("active_tab", R.id.nav_home);
            innerTubeApiKey = savedInstanceState.getString("api_key");
            String contextString = savedInstanceState.getString("inner_tube_context");
            if (contextString != null) {
                try {
                    innerTubeContext = new JSONObject(contextString);
                } catch (JSONException e) {
                    e.printStackTrace();
                }
            }
        }
        defaultPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        setupToolbar();
        setupDrawer();
        viewFinding();
        setupPlayer();
        configureBottomSheet(savedInstanceState);
        applyWindowInsets();
        boolean openedFromNotification = consumeNotificationOpenIntent(getIntent());
        restoreActiveBackgroundPlaybackIfAny(openedFromNotification);
        setupBackHandling();
        setupButton();
        setupRecyclerView();
        setupSearchRecyclerView();
        if (savedInstanceState != null || !handleSearchAndPlayIntent(getIntent())) {
            loadHomeFeedIfEnabled();
        }
    }

    private void setupBackHandling() {
        backCallback = new androidx.activity.OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (isSearchOverlayOpen) {
                    hideSearchOverlay();
                    return;
                }
                if (iframeCustomView != null) {
                    exitIframeCustomFullscreen();
                    return;
                }
                if (isBottomSheetExpanded()) {
                    if (isLandscapeMode()) {
                        exitLandscapeFullscreen();
                    } else {
                        bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                    }
                    return;
                }
                if (activeNavTabId != R.id.nav_home) {
                    selectNavTab(R.id.nav_home, true);
                    return;
                }
                if (isShowingSearchResults) {
                    exitSearchResults();
                    return;
                }
                updateBackCallback();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backCallback);
        updateBackCallback();
    }

    private boolean isBottomSheetExpanded() {
        return bottomSheetLayout != null
                && bottomSheetLayout.getVisibility() == View.VISIBLE
                && bottomSheetBehavior != null
                && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED;
    }

    private void updateBackCallback() {
        if (backCallback == null) return;
        backCallback.setEnabled(
                isSearchOverlayOpen
                        || iframeCustomView != null
                        || isBottomSheetExpanded()
                        || activeNavTabId != R.id.nav_home
                        || isShowingSearchResults
        );
    }



    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("active_tab", activeNavTabId);
        outState.putInt("BOTTOM_SHEET_STATE", bottomSheetBehavior.getState());

        // Save API key
        outState.putString("api_key", innerTubeApiKey);

        // Save context as string
        if (innerTubeContext != null) {
            outState.putString("inner_tube_context", innerTubeContext.toString());
        }
    }


    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleSearchAndPlayIntent(intent)) {
            return;
        }
        if (consumeNotificationOpenIntent(intent)) {
            keepAudioInBackgroundFromPip = false;
            restoreActiveBackgroundPlaybackIfAny(true);
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !isInPictureInPictureMode()) {
            restoreFromBackgroundAudioHandoffIfNeeded();
        }
    }

    private boolean consumeNotificationOpenIntent(@Nullable Intent intent) {
        if (intent == null || !NativePlaybackService.ACTION_OPEN_FROM_NOTIFICATION.equals(intent.getAction())) {
            return false;
        }
        intent.setAction(null);
        return true;
    }

    private boolean handleSearchAndPlayIntent(@Nullable Intent intent) {
        if (intent == null || !ACTION_SEARCH_AND_PLAY.equals(intent.getAction())) {
            return false;
        }
        String query = intent.getStringExtra(EXTRA_QUERY);
        if (query == null || query.trim().isEmpty()) {
            query = intent.getStringExtra(android.app.SearchManager.QUERY);
        }
        intent.setAction(null);
        intent.removeExtra(EXTRA_QUERY);
        if (query == null || query.trim().isEmpty()) {
            Toast.makeText(this, "No video title specified.", Toast.LENGTH_SHORT).show();
            return false;
        }
        String trimmedQuery = query.trim();
        pendingAutoPlayFirstResult = true;
        pendingAutoPlayQuery = trimmedQuery;
        Toast.makeText(this, "Searching & playing: " + trimmedQuery, Toast.LENGTH_SHORT).show();
        performSearch(trimmedQuery);
        return true;
    }

    @Override
    protected void onStart() {
        super.onStart();
        updateToolbarPipeMode();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !isInPictureInPictureMode()) {
            restoreFromBackgroundAudioHandoffIfNeeded();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateToolbarPipeMode();
        updateFeedFilterVisibility();
        updateHomeFeedHints();
        if (activeNavTabId == R.id.nav_library) {
            refreshLibraryOverview();
        }
        if (feedAdapter != null) {
            feedAdapter.notifyDataSetChanged();
        }
        if (searchFeedAdapter != null) {
            searchFeedAdapter.notifyDataSetChanged();
        }
        if (webView != null && !keepAudioInBackgroundFromPip) {
            boolean bgAllowed = defaultPreferences.getBoolean("pref_background_playback", true);
            webView.setBackGroundPlayback(bgAllowed);
        }
        if (descSection != null && !isOfflinePlayback && currentVideoId != null && !currentVideoId.isEmpty()) {
            View bm = descSection.findViewById(R.id.bookmark_button);
            if (bm instanceof ImageView) {
                boolean saved = new com.anis.android.watch.playlist.PlaylistManager(this)
                        .isInAnyPlaylist(currentVideoId);
                ((ImageView) bm).setImageResource(
                        saved ? R.drawable.ic_bookmark_filled : R.drawable.ic_bookmark_border);
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        boolean bgAllowed = keepAudioInBackgroundFromPip
                || defaultPreferences.getBoolean("pref_background_playback", true);
        if (!bgAllowed) {
            if (isNativeModeActive && nativePlayerController != null) {
                nativePlayerController.pause();
            } else if (webView != null) {
                webView.pauseVideo();
            }
        }
    }

    @Override
    protected void onDestroy() {
        com.anis.android.watch.offline.OfflineManager.getInstance(this).removeListener(libraryOfflineListener);
        super.onDestroy();
        if (watchVoiceConn != null) {
            watchVoiceConn.stopListening();
            watchVoiceConn.close();
            watchVoiceConn = null;
        }
        unregisterPipActionReceiver();
        stopIframeMediaSession();
        if (nativePlayerController != null) {
            if (NativePlaybackService.shouldPreserveControllerOnDestroy(defaultPreferences)) {
                nativePlayerController.detachUi();
            } else {
                nativePlayerController.release();
                NativePlaybackService.clearMainSessionState();
            }
        }
        if (webView != null) {
            webView.destroy();
        }
        if (autoHideHandler != null) {
            autoHideHandler.removeCallbacks(hideControlsRunnable);
            autoHideHandler.removeCallbacks(hideUnlockPillRunnable);
        }
        if (orientationResetListener != null) {
            orientationResetListener.disable();
        }
    }

    private void enterPictureInPictureSafe() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        if (!getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            return;
        }
        if (bottomSheetLayout == null || bottomSheetLayout.getVisibility() != View.VISIBLE) {
            return;
        }
        keepAudioInBackgroundFromPip = false;
        ensurePipActionReceiverRegistered();
        boolean isCollapsed = bottomSheetBehavior != null
                && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED;
        View sourceHintView = (isCollapsed && miniPlayerCard != null && miniPlayerCard.getVisibility() == View.VISIBLE)
                ? miniPlayerCard
                : webviewContainer;
        enterPictureInPictureMode(PipActionHelper.buildParams(this, isPlaying, sourceHintView));
    }

    private void ensurePipActionReceiverRegistered() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || pipActionReceiver != null) {
            return;
        }
        pipActionReceiver = PipActionHelper.registerReceiver(this, new PipActionHelper.PipCommandListener() {
            @Override
            public void onPipTogglePlayPause() {
                togglePlayPause();
            }

            @Override
            public void onPipListenInBackground() {
                handoffPipToBackgroundAudio();
            }
        });
    }

    private void unregisterPipActionReceiver() {
        if (pipActionReceiver != null) {
            try {
                unregisterReceiver(pipActionReceiver);
            } catch (Exception ignored) {
            }
            pipActionReceiver = null;
        }
    }

    private void handoffPipToBackgroundAudio() {
        keepAudioInBackgroundFromPip = true;
        boolean shouldRestoreVideo = false;
        if (isNativeModeActive && nativePlayerController != null) {
            if (!nativePlayerController.isAudioOnlyMode()) {
                shouldRestoreVideo = true;
                nativePlayerController.setTransientAudioOnlyMode(true);
            }
            if (!nativePlayerController.isPlaying()) {
                nativePlayerController.play();
            }
        } else if (webView != null) {
            webView.setBackGroundPlayback(true);
            webView.playVideo();
            ensureNotificationPermissionOnce();
            startIframeMediaSession();
        }
        restoreVideoAfterPipBackground = shouldRestoreVideo;
        NativePlaybackService.markPipAudioHandoff(shouldRestoreVideo);
        boolean moved = moveTaskToBack(true);
        Log.d("MainActivity", "handoffPipToBackgroundAudio moveTaskToBack=" + moved
                + " isInPip=" + (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode()));
    }

    private void startIframeMediaSession() {
        if (iframeMediaAdapter == null) {
            iframeMediaAdapter = new IframeMediaPlayerAdapter(new IframeMediaPlayerAdapter.Callback() {
                @Override
                public void onPlay() {
                    if (webView != null) webView.playVideo();
                }

                @Override
                public void onPause() {
                    if (webView != null) webView.pauseVideo();
                }

                @Override
                public void onSeekTo(long positionMs) {
                    if (webView != null) {
                        currentSecond = positionMs / 1000.0;
                        webView.seekTo(currentSecond);
                    }
                }

                @Override
                public void onStop() {
                    keepAudioInBackgroundFromPip = false;
                    iframeMediaSessionActive = false;
                    if (webView != null) {
                        webView.pauseVideo();
                        boolean bgAllowed = defaultPreferences.getBoolean("pref_background_playback", true);
                        webView.setBackGroundPlayback(bgAllowed);
                    }
                    NativePlaybackService.detachAndStop(MainActivity.this);
                }
            });
        }
        iframeMediaAdapter.updateMetadata(currentVideoId, currentVideoTitle, currentChannelName, currentVideoThumbnailUrl);
        iframeMediaAdapter.updatePlaybackRate(currentPlaybackRate);
        iframeMediaAdapter.updateProgress((long) (currentSecond * 1000.0), (long) (totalDuration * 1000.0));
        iframeMediaAdapter.updatePlaybackState(true, false, false);
        iframeMediaSessionActive = true;
        NativePlaybackService.attachPlayer(this, iframeMediaAdapter);
    }

    private void stopIframeMediaSession() {
        if (!iframeMediaSessionActive) return;
        iframeMediaSessionActive = false;
        NativePlaybackService.detachAndStop(this);
    }

    private void restoreFromBackgroundAudioHandoffIfNeeded() {
        keepAudioInBackgroundFromPip = false;
        stopIframeMediaSession();
        if (restoreHeadlessIframeIfAny(false)) {
            return;
        }
        boolean shouldOpenMiniPlayer = NativePlaybackService.consumeOpenMiniPlayerOnReturn();
        if (shouldOpenMiniPlayer && bottomSheetLayout != null && bottomSheetBehavior != null) {
            wasCollapsedBeforePip = false;
            resetFloatingMiniPlayerPosition();
            bottomSheetLayout.setVisibility(View.VISIBLE);
            bottomSheetLayout.post(() -> {
                if (bottomSheetBehavior != null) {
                    bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                    applySlideState(0f);
                }
            });
        }
    }

    private void restoreVideoAfterPipIfExpanded() {
        boolean shouldRestore = restoreVideoAfterPipBackground
                || NativePlaybackService.consumeRestoreVideoOnExpand();
        restoreVideoAfterPipBackground = false;
        if (shouldRestore && isNativeModeActive && nativePlayerController != null) {
            nativePlayerController.setTransientAudioOnlyMode(false);
            updatePortraitDeckStatus();
            updateMiniPlayerMetadata();
        }
    }

    private boolean restoreHeadlessIframeIfAny(boolean expandSheet) {
        if (!NativePlaybackService.hasActiveHeadlessIframeSession()) {
            return false;
        }
        NativePlaybackService.HeadlessIframeSnapshot snap =
                NativePlaybackService.consumeHeadlessIframeSession(this);
        if (snap == null || snap.videoId == null || snap.videoId.isEmpty()) {
            return false;
        }
        setPlayerControlsLocked(false);
        isOfflinePlayback = false;
        currentOfflineQualityLabel = "";
        updateOfflineButtonsVisibility(false);
        currentVideoId = snap.videoId;
        currentVideoTitle = snap.title != null ? snap.title : "";
        currentChannelName = snap.channelName != null ? snap.channelName : "";
        currentVideoThumbnailUrl = snap.thumbnailUrl != null ? snap.thumbnailUrl : "";
        currentVideoDetails = snap.videoDetails;
        currentVideoDetailsComplete = false;
        currentSecond = snap.positionSec;
        totalDuration = snap.durationSec;
        keepAudioInBackgroundFromPip = false;
        restoreVideoAfterPipBackground = false;
        NativePlaybackService.clearPipReturnFlags();
        activeChapters = java.util.Collections.emptyList();
        lastChapterIdx = -1;
        if (chapterPillCard != null) {
            chapterPillCard.setVisibility(View.GONE);
        }
        if (miniPlayerProgress != null) {
            int progress = (totalDuration > 0.0)
                    ? (int) Math.min(1000, Math.max(0, (currentSecond / totalDuration) * 1000.0))
                    : 0;
            miniPlayerProgress.setProgressCompat(progress, false);
        }
        updateMiniPlayerMetadata();
        updatePortraitDeckStatus();
        String channelThumb = snap.channelThumbnail != null ? snap.channelThumbnail : "";
        activePlaybackPipe = PipeRegistry.getPipe(defaultPreferences);
        activePipeRequest = new PipePlayRequest(
                MainActivity.this,
                snap.videoId,
                channelThumb,
                snap.mediaItem,
                innerTubeContext,
                innerTubeApiKey
        );
        if (snap.videoDetails != null) {
            View descSection = findViewById(R.id.description_section);
            DescriptionUtils descriptionUtils = new DescriptionUtils(MainActivity.this, getLayoutInflater());
            descriptionUtils.updateSingleDescription(
                    descSection,
                    snap.videoDetails,
                    channelThumb,
                    com.anis.android.watch.pipes.PipeMetadataHelper.hasUsableLikes(snap.videoDetails),
                    v -> {
                        if (activePlaybackPipe != null && activePipeRequest != null) {
                            activePlaybackPipe.onMoreClicked(activePipeRequest, pipeHost);
                        }
                    }
            );
            activeChapters = ChapterParser.parseFromDescription(snap.videoDetails.optString("description", ""));
            if (chapterPillCard != null && chapterPillLabel != null && !activeChapters.isEmpty()) {
                chapterPillCard.setVisibility(View.VISIBLE);
                updateCurrentChapterPill((long) (snap.positionSec * 1000.0));
            }
        }
        showIframeSurface(snap.videoId, snap.positionSec);
        if (!expandSheet && bottomSheetLayout != null && bottomSheetBehavior != null) {
            bottomSheetLayout.post(() -> {
                if (bottomSheetBehavior != null) {
                    bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                    applySlideState(0f);
                }
            });
        }
        return true;
    }

    private void restoreActiveBackgroundPlaybackIfAny(boolean expandSheet) {
        if (restoreHeadlessIframeIfAny(expandSheet)) {
            return;
        }
        if (!NativePlaybackService.hasRecoverableMainSession() || nativePlayerController == null) {
            return;
        }
        NativePlaybackService.SessionSnapshot snap = NativePlaybackService.getSessionSnapshot();
        isNativeModeActive = true;
        currentVideoId = snap.videoId;
        currentVideoTitle = snap.title;
        currentChannelName = snap.channelName;
        currentVideoThumbnailUrl = snap.thumbnailUrl;
        currentVideoDetails = snap.videoDetails;
        currentVideoDetailsComplete = snap.videoDetails != null;
        restoreVideoAfterPipBackground = snap.restoreVideoOnExpand;
        NativePlaybackService.consumeOpenMiniPlayerOnReturn();
        if (expandSheet) {
            restoreVideoAfterPipBackground = false;
            NativePlaybackService.consumeRestoreVideoOnExpand();
            nativePlayerController.setTransientAudioOnlyMode(false);
        }

        if (webView != null) {
            webView.setVisibility(View.GONE);
        }
        if (exoPlayerView != null) {
            exoPlayerView.setVisibility(View.VISIBLE);
            exoPlayerView.setUseController(false);
        }
        if (nativeLoadingIndicator != null) {
            nativeLoadingIndicator.setVisibility(View.GONE);
        }

        long posMs = nativePlayerController.getCurrentPositionMs();
        long durMs = nativePlayerController.getDurationMs();
        currentSecond = posMs / 1000.0;
        totalDuration = durMs / 1000.0;
        if (durMs > 0L) {
            seekBar.setMax(1000);
            int progress = (int) ((currentSecond / totalDuration) * 1000);
            seekBar.setProgress(progress);
            seekBar.setSecondaryProgress(nativePlayerController.getBufferedPercentage() * 10);
            if (miniPlayerProgress != null) {
                miniPlayerProgress.setProgressCompat(progress, false);
            }
            currentTimeText.setText(formatTime(currentSecond));
            totalTimeText.setText(formatTime(totalDuration));
        }
        updatePlayPauseUi(nativePlayerController.isPlaying());
        updateMuteUi(nativePlayerController.isMuted());
        currentPlaybackRate = nativePlayerController.getPlaybackSpeed();
        updateMiniPlayerMetadata();
        updatePortraitDeckStatus();
        updateStatsOverlayVisibility();
        updateCaptionButtonState();
        applyVideoResizeMode();

        if (snap.videoDetails != null) {
            String channelThumb = snap.channelThumbnail != null ? snap.channelThumbnail : "";
            activePlaybackPipe = PipeRegistry.getPipe(com.anis.android.watch.pipes.PipeMode.NERDY_EXOPLAYER);
            activePipeRequest = new PipePlayRequest(
                    MainActivity.this,
                    snap.videoId,
                    channelThumb,
                    null,
                    innerTubeContext,
                    innerTubeApiKey
            );
            View descSection = findViewById(R.id.description_section);
            DescriptionUtils descriptionUtils = new DescriptionUtils(MainActivity.this, getLayoutInflater());
            descriptionUtils.updateSingleDescription(
                    descSection,
                    snap.videoDetails,
                    channelThumb,
                    false,
                    v -> {
                        if (activePlaybackPipe != null && activePipeRequest != null) {
                            activePlaybackPipe.onMoreClicked(activePipeRequest, pipeHost);
                        }
                    }
            );
            activeChapters = ChapterParser.parseFromDescription(snap.videoDetails.optString("description", ""));
            lastChapterIdx = -1;
            if (chapterPillCard != null && chapterPillLabel != null && !activeChapters.isEmpty()) {
                chapterPillCard.setVisibility(View.VISIBLE);
                updateCurrentChapterPill(posMs);
            }
        }

        bottomSheetLayout.setVisibility(View.VISIBLE);
        resetFloatingMiniPlayerPosition();
        final int targetState = expandSheet
                ? BottomSheetBehavior.STATE_EXPANDED
                : BottomSheetBehavior.STATE_COLLAPSED;
        final float targetSlide = expandSheet ? 1f : 0f;
        applySlideState(targetSlide);
        bottomSheetLayout.post(() -> {
            if (bottomSheetBehavior != null) {
                bottomSheetBehavior.setState(targetState);
                applySlideState(targetSlide);
            }
        });
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();

        boolean audioOnlyActive = isNativeModeActive
                && nativePlayerController != null
                && nativePlayerController.isAudioOnlyMode();
        if (bottomSheetLayout != null
                && bottomSheetLayout.getVisibility() == View.VISIBLE
                && bottomSheetBehavior != null
                && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED
                && isPlaying
                && !audioOnlyActive) {
            enterPictureInPictureSafe();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode,
                                              @NonNull Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);

        View descSection = findViewById(R.id.description_section);
        if (isInPictureInPictureMode) {
            wasCollapsedBeforePip = bottomSheetBehavior != null
                    && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED;
            if (getSupportActionBar() != null) getSupportActionBar().hide();
            hideControls();
            hideUnlockPill();
            if (goodCitizenCollapseBtn != null) goodCitizenCollapseBtn.setVisibility(View.GONE);
            if (nativeStatsOverlay != null) nativeStatsOverlay.setVisibility(View.GONE);
            if (gestureFeedbackPill != null) gestureFeedbackPill.setVisibility(View.GONE);
            if (videoRecyclerView != null) videoRecyclerView.setVisibility(View.GONE);
            if (searchSwipeRefreshLayout != null) searchSwipeRefreshLayout.setVisibility(View.GONE);
            if (bottomNav != null) bottomNav.setVisibility(View.GONE);
            if (searchBarContainer != null) searchBarContainer.setVisibility(View.GONE);
            if (miniPlayerCard != null) miniPlayerCard.setVisibility(View.GONE);
            if (descSection != null) descSection.setVisibility(View.GONE);
            if (wasCollapsedBeforePip && bottomSheetBehavior != null) {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
            applyPipViewportLayout();
            if (bottomSheetLayout != null) {
                bottomSheetLayout.post(() -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode()) {
                        applyPipViewportLayout();
                    }
                });
            }
        } else {
            boolean restoreCollapsed = wasCollapsedBeforePip && !keepAudioInBackgroundFromPip;
            wasCollapsedBeforePip = false;
            if (!keepAudioInBackgroundFromPip) {
                stopIframeMediaSession();
            }
            if (getSupportActionBar() != null) getSupportActionBar().show();
            boolean onHomeTab = activeNavTabId == R.id.nav_home;
            if (videoRecyclerView != null) {
                videoRecyclerView.setVisibility(onHomeTab && !isShowingSearchResults ? View.VISIBLE : View.GONE);
            }
            if (swipeRefreshLayout != null) {
                swipeRefreshLayout.setVisibility(onHomeTab && !isShowingSearchResults ? View.VISIBLE : View.GONE);
            }
            if (searchSwipeRefreshLayout != null) {
                searchSwipeRefreshLayout.setVisibility(onHomeTab && isShowingSearchResults ? View.VISIBLE : View.GONE);
            }
            if (bottomNav != null) bottomNav.setVisibility(View.VISIBLE);
            if (searchBarContainer != null) searchBarContainer.setVisibility(View.VISIBLE);
            if (appBarLayout != null) appBarLayout.setExpanded(true, false);
            if (nativeStatsOverlay != null) {
                nativeStatsOverlay.setVisibility(isNativeModeActive && isStatsOverlayVisible ? View.VISIBLE : View.GONE);
            }
            if (restoreCollapsed && bottomSheetBehavior != null) {
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
            }
            if (bottomSheetBehavior != null) {
                adjustWebViewContainerLayout(bottomSheetBehavior.getState());
            }
            applyVideoResizeMode();
            SystemUiUtils.setSystemBarsVisible(
                    this,
                    !isLandscapeMode()
                            || bottomSheetBehavior == null
                            || bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_EXPANDED
                            || bottomSheetLayout == null
                            || bottomSheetLayout.getVisibility() != View.VISIBLE
            );
            applyPlayerControlsSafeInsets();
            updateGoodCitizenCollapseVisibility();
        }
    }

    private void applyPipViewportLayout() {
        applyVideoResizeMode();
        View sheetLl = bottomSheetLl != null ? bottomSheetLl : findViewById(R.id.bottom_sheet_ll);
        if (sheetLl != null) {
            sheetLl.setTranslationY(0f);
        }
        if (bottomSheetLayout != null) {
            bottomSheetLayout.setTranslationX(0f);
            bottomSheetLayout.setTranslationY(0f);
            bottomSheetLayout.setBackgroundColor(android.graphics.Color.BLACK);
        }
        if (webviewContainer != null) {
            ViewGroup.LayoutParams lp = webviewContainer.getLayoutParams();
            if (lp != null && (lp.width != ViewGroup.LayoutParams.MATCH_PARENT
                    || lp.height != ViewGroup.LayoutParams.MATCH_PARENT)) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                webviewContainer.setLayoutParams(lp);
            }
            webviewContainer.setPivotX(0f);
            webviewContainer.setPivotY(0f);
            webviewContainer.setScaleX(1f);
            webviewContainer.setScaleY(1f);
            webviewContainer.setTranslationX(0f);
            webviewContainer.setTranslationY(0f);
            currentClipCornerPx = 0f;
            currentClipCropX = 0;
            currentClipCropY = 0;
            if (webviewContainer.getClipToOutline()) {
                webviewContainer.setClipToOutline(false);
            }
        }
        if (webView != null) {
            webView.setScaleX(1f);
            webView.setScaleY(1f);
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode()) {
            applyPipViewportLayout();
            return;
        }
        boolean isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        int currentState = bottomSheetBehavior != null
                ? bottomSheetBehavior.getState()
                : BottomSheetBehavior.STATE_COLLAPSED;
        boolean sheetVisible = bottomSheetLayout != null && bottomSheetLayout.getVisibility() == View.VISIBLE;
        SystemUiUtils.setSystemBarsVisible(this, !isLandscape || !sheetVisible || currentState != BottomSheetBehavior.STATE_EXPANDED);

        if (bottomSheetBehavior instanceof com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior) {
            ((com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?>) bottomSheetBehavior)
                    .setLandscapeFullscreenMode(isLandscape);
            bottomSheetBehavior.setDraggable(!isPlayerControlsLocked && !isLandscape);
        }
        if (currentState == BottomSheetBehavior.STATE_COLLAPSED) {
            resetFloatingMiniPlayerPosition();
        }

        adjustWebViewContainerLayout(currentState);
        applyVideoResizeMode();
        updateFullscreenButton();
        updateGoodCitizenCollapseVisibility();
        applyPlayerControlsSafeInsets();
        if (bottomSheetLayout != null) {
            bottomSheetLayout.post(() -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode()) {
                    applyPipViewportLayout();
                    return;
                }
                int latestState = bottomSheetBehavior != null
                        ? bottomSheetBehavior.getState()
                        : BottomSheetBehavior.STATE_COLLAPSED;
                boolean latestVisible = bottomSheetLayout != null && bottomSheetLayout.getVisibility() == View.VISIBLE;
                SystemUiUtils.setSystemBarsVisible(this, !isLandscapeMode() || !latestVisible || latestState != BottomSheetBehavior.STATE_EXPANDED);
                View mainView = findViewById(R.id.main);
                if (mainView != null) {
                    androidx.core.view.ViewCompat.requestApplyInsets(mainView);
                }
                if (bottomSheetBehavior != null) {
                    bottomSheetBehavior.setPeekHeight(computeMiniPlayerPeekHeight());
                }
                adjustWebViewContainerLayout(latestState);
                applyVideoResizeMode();
                updateFullscreenButton();
                applyPlayerControlsSafeInsets();
            });
        }
    }



    private void setupToolbar() {
        bottomNav = findViewById(R.id.bottom_nav);
        floatingNavPill = findViewById(R.id.floating_nav_pill);
        floatingSearchButton = findViewById(R.id.floating_search_button);
        navTabs = new View[]{
                findViewById(R.id.nav_tab_home),
                findViewById(R.id.nav_tab_shorts),
                findViewById(R.id.nav_tab_library),
                findViewById(R.id.nav_tab_more)
        };
        navIcons = new ImageView[]{
                findViewById(R.id.nav_icon_home),
                findViewById(R.id.nav_icon_shorts),
                findViewById(R.id.nav_icon_library),
                findViewById(R.id.nav_icon_more)
        };
        navLabels = new TextView[]{
                findViewById(R.id.nav_label_home),
                findViewById(R.id.nav_label_shorts),
                findViewById(R.id.nav_label_library),
                findViewById(R.id.nav_label_more)
        };
        libraryContainer = findViewById(R.id.library_container);
        moreContainer = findViewById(R.id.more_container);
        searchBarContainer = findViewById(R.id.search_bar_container);
        toolbarBackButton = findViewById(R.id.toolbar_back_button);
        toolbarTitle = findViewById(R.id.toolbar_title);
        searchOverlay = findViewById(R.id.search_overlay);
        searchOverlayBackButton = findViewById(R.id.search_overlay_back_button);
        searchOverlayInput = findViewById(R.id.search_overlay_input);
        searchOverlayClearButton = findViewById(R.id.search_overlay_clear_button);
        searchOverlayMicButton = findViewById(R.id.search_overlay_mic_button);
        if (searchOverlayMicButton != null) {
            searchOverlayMicButton.setOnClickListener(v -> toggleWatchVoiceSearch());
        }
        searchSuggestionsRecycler = findViewById(R.id.search_suggestions_recycler);
        setupSearchSuggestions();
        if (toolbarBackButton != null) {
            toolbarBackButton.setOnClickListener(v -> exitSearchResults());
        }
        if (floatingSearchButton != null) {
            floatingSearchButton.setOnClickListener(v -> showSearchOverlay());
        }
        if (searchOverlayBackButton != null) {
            searchOverlayBackButton.setOnClickListener(v -> hideSearchOverlay());
        }
        if (searchOverlayClearButton != null) {
            searchOverlayClearButton.setOnClickListener(v -> {
                if (searchOverlayInput != null) {
                    searchOverlayInput.setText("");
                    searchOverlayInput.requestFocus();
                    showKeyboard(searchOverlayInput);
                }
            });
        }
        if (searchOverlayInput != null) {
            searchOverlayInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {}

                @Override
                public void afterTextChanged(Editable s) {
                    String text = s != null ? s.toString() : "";
                    if (searchOverlayClearButton != null) {
                        searchOverlayClearButton.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                    }
                    filterSearchSuggestions(text);
                }
            });
            searchOverlayInput.setOnEditorActionListener((v, actionId, event) -> {
                String query = searchOverlayInput.getText().toString().trim();
                if (!query.isEmpty()) {
                    performSearch(query);
                }
                return true;
            });
        }
        updateToolbarSearchState();
        updateToolbarPipeMode();
        setupFeedFilterChips();
    }

    private static final int REQ_WATCH_MIC = 4012;

    private void toggleWatchVoiceSearch() {
        if (isVoiceSearchListening) {
            stopWatchVoiceSearch();
            return;
        }
        if (!com.miqu.android.services.client.MiquServicesClient.isInstalled(this)) {
            com.miqu.android.services.client.MiquServicesClient.toastInstallRequired(this);
            return;
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            androidx.core.app.ActivityCompat.requestPermissions(
                    this, new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_WATCH_MIC);
            return;
        }
        if (watchVoiceConn == null) {
            watchVoiceConn = new com.miqu.android.services.client.MiquServicesClient.VoiceConnection(
                    this,
                    new com.miqu.android.services.client.MiquServicesClient.VoiceListener() {
                        @Override
                        public void onConnected() {
                            if (watchVoiceConn != null && isVoiceSearchListening) {
                                watchVoiceConn.startCapturing("watch_search", "");
                            }
                        }

                        @Override
                        public void onServiceMissing() {
                            isVoiceSearchListening = false;
                            if (searchOverlayMicButton != null) searchOverlayMicButton.setAlpha(1.0f);
                            com.miqu.android.services.client.MiquServicesClient.toastInstallRequired(MainActivity.this);
                        }

                        @Override
                        public void onListenReady(String requestId) {
                            if (!"watch_search".equals(requestId)) return;
                            if (searchOverlayInput != null) {
                                searchOverlayInput.setHint("Listening...");
                            }
                        }

                        @Override
                        public void onListenPartial(String requestId, String text) {
                            if (!"watch_search".equals(requestId)) return;
                            if (searchOverlayInput != null && text != null && !text.isEmpty()
                                    && !"Listening...".equals(text) && !"Transcribing...".equals(text)) {
                                searchOverlayInput.setText(text);
                                searchOverlayInput.setSelection(text.length());
                            }
                        }

                        @Override
                        public void onListenFinal(String requestId, String text) {
                            if (!"watch_search".equals(requestId)) return;
                            isVoiceSearchListening = false;
                            if (searchOverlayMicButton != null) searchOverlayMicButton.setAlpha(1.0f);
                            if (searchOverlayInput != null) searchOverlayInput.setHint("Search Watch");
                            String q = text != null ? text.trim().replaceAll("[.?!,;]+$", "").trim() : "";
                            if (!q.isEmpty()) {
                                if (searchOverlayInput != null) {
                                    searchOverlayInput.setText(q);
                                    searchOverlayInput.setSelection(q.length());
                                }
                                performSearch(q);
                            }
                        }

                        @Override
                        public void onListenError(String requestId, String message) {
                            if (!"watch_search".equals(requestId)) return;
                            isVoiceSearchListening = false;
                            if (searchOverlayMicButton != null) searchOverlayMicButton.setAlpha(1.0f);
                            if (searchOverlayInput != null) searchOverlayInput.setHint("Search Watch");
                            if (message != null && !message.isEmpty()) {
                                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
        }
        isVoiceSearchListening = true;
        if (searchOverlayMicButton != null) searchOverlayMicButton.setAlpha(0.55f);
        if (watchVoiceConn.isConnected()) {
            watchVoiceConn.startCapturing("watch_search", "");
        } else {
            watchVoiceConn.bind();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_WATCH_MIC
                && grantResults.length > 0
                && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            toggleWatchVoiceSearch();
        }
    }

    private void stopWatchVoiceSearch() {
        isVoiceSearchListening = false;
        if (searchOverlayMicButton != null) searchOverlayMicButton.setAlpha(1.0f);
        if (watchVoiceConn != null) {
            watchVoiceConn.cancelListening();
        }
    }

    private void setupSearchSuggestions() {
        if (searchSuggestionsRecycler == null) return;
        searchSuggestionAdapter = new SearchSuggestionAdapter(new SearchSuggestionAdapter.OnSuggestionActionListener() {
            @Override
            public void onQueryClick(String query) {
                if (query != null && !query.trim().isEmpty()) {
                    performSearch(query.trim());
                }
            }

            @Override
            public void onQueryInsertClick(String query) {
                if (searchOverlayInput == null || query == null) return;
                searchOverlayInput.setText(query);
                searchOverlayInput.setSelection(query.length());
            }

            @Override
            public void onWatchItemClick(WatchHistoryItem item) {
                if (item == null || item.videoId == null || item.videoId.trim().isEmpty()) return;
                hideSearchOverlay();
                MediaItem seed = new MediaItem();
                seed.id = item.videoId;
                seed.title = item.title;
                seed.thumbnailUrl = item.thumbnailUrl;
                seed.channelName = item.channelName;
                seed.channelThumbnail = item.channelThumb;
                seed.duration = item.duration;
                seed.views = item.views;
                seed.isReel = item.isReel;
                if (seed.isReel) {
                    launchQuickWatch(java.util.Collections.singletonList(seed), 0, false);
                } else {
                    playNow(null, null, seed);
                }
            }
        });
        searchSuggestionsRecycler.setLayoutManager(new LinearLayoutManager(this));
        searchSuggestionsRecycler.setAdapter(searchSuggestionAdapter);
    }

    private void refreshSearchHistoryCache() {
        cachedSearchHistoryQueries.clear();
        cachedWatchHistoryItems.clear();
        HistoryManager historyManager = new HistoryManager(this);

        if (defaultPreferences.getBoolean("pref_search_history", true)) {
            JSONArray searchArr = historyManager.getSearchHistory();
            for (int i = 0; i < searchArr.length(); i++) {
                JSONObject obj = searchArr.optJSONObject(i);
                if (obj == null) continue;
                String q = obj.optString("query", "").trim();
                if (!q.isEmpty()) {
                    cachedSearchHistoryQueries.add(q);
                }
            }
        }

        if (defaultPreferences.getBoolean("pref_watch_history", true)) {
            JSONArray watchArr = historyManager.getWatchHistory();
            for (int i = 0; i < watchArr.length(); i++) {
                JSONObject obj = watchArr.optJSONObject(i);
                if (obj == null) continue;
                String videoId = obj.optString("videoId", "").trim();
                if (videoId.isEmpty()) continue;
                WatchHistoryItem item = new WatchHistoryItem();
                item.videoId = videoId;
                item.title = obj.optString("title", "");
                item.thumbnailUrl = obj.optString("thumbnailUrl", "");
                item.channelName = obj.optString("channelName", "");
                item.channelThumb = obj.optString("channelThumb", "");
                item.duration = obj.optString("duration", "");
                item.views = obj.optString("views", "");
                item.isReel = obj.optBoolean("isReel", false);
                item.timestamp = obj.optLong("timestamp", 0L);
                cachedWatchHistoryItems.add(item);
            }
        }
    }

    private void filterSearchSuggestions(String rawQuery) {
        if (searchSuggestionAdapter == null) return;
        String needle = rawQuery != null ? rawQuery.trim().toLowerCase(java.util.Locale.ROOT) : "";
        List<SearchSuggestionAdapter.SuggestionItem> out = new ArrayList<>();

        if (needle.isEmpty()) {
            int maxRecentSearches = 8;
            int searchCount = Math.min(cachedSearchHistoryQueries.size(), maxRecentSearches);
            if (searchCount > 0) {
                out.add(SearchSuggestionAdapter.SuggestionItem.header("Recent searches"));
                for (int i = 0; i < searchCount; i++) {
                    out.add(SearchSuggestionAdapter.SuggestionItem.query(cachedSearchHistoryQueries.get(i)));
                }
            }

            int maxRecentWatched = 5;
            int watchCount = Math.min(cachedWatchHistoryItems.size(), maxRecentWatched);
            if (watchCount > 0) {
                out.add(SearchSuggestionAdapter.SuggestionItem.header("Recently watched"));
                for (int i = 0; i < watchCount; i++) {
                    out.add(SearchSuggestionAdapter.SuggestionItem.watch(cachedWatchHistoryItems.get(i)));
                }
            }
        } else {
            int maxMatches = 8;
            List<String> prefixQueries = new ArrayList<>();
            List<String> containsQueries = new ArrayList<>();
            for (String q : cachedSearchHistoryQueries) {
                String lower = q.toLowerCase(java.util.Locale.ROOT);
                if (lower.startsWith(needle)) {
                    prefixQueries.add(q);
                } else if (lower.contains(needle)) {
                    containsQueries.add(q);
                }
            }
            List<String> matchedQueries = new ArrayList<>(maxMatches);
            for (String q : prefixQueries) {
                if (matchedQueries.size() >= maxMatches) break;
                matchedQueries.add(q);
            }
            for (String q : containsQueries) {
                if (matchedQueries.size() >= maxMatches) break;
                matchedQueries.add(q);
            }
            if (!matchedQueries.isEmpty()) {
                out.add(SearchSuggestionAdapter.SuggestionItem.header("Search history"));
                for (String q : matchedQueries) {
                    out.add(SearchSuggestionAdapter.SuggestionItem.query(q));
                }
            }

            List<WatchHistoryItem> titlePrefix = new ArrayList<>();
            List<WatchHistoryItem> titleContains = new ArrayList<>();
            List<WatchHistoryItem> channelContains = new ArrayList<>();
            for (WatchHistoryItem item : cachedWatchHistoryItems) {
                String titleLower = item.title != null ? item.title.toLowerCase(java.util.Locale.ROOT) : "";
                String channelLower = item.channelName != null ? item.channelName.toLowerCase(java.util.Locale.ROOT) : "";
                if (titleLower.startsWith(needle)) {
                    titlePrefix.add(item);
                } else if (titleLower.contains(needle)) {
                    titleContains.add(item);
                } else if (channelLower.contains(needle)) {
                    channelContains.add(item);
                }
            }
            List<WatchHistoryItem> matchedWatch = new ArrayList<>(maxMatches);
            for (WatchHistoryItem item : titlePrefix) {
                if (matchedWatch.size() >= maxMatches) break;
                matchedWatch.add(item);
            }
            for (WatchHistoryItem item : titleContains) {
                if (matchedWatch.size() >= maxMatches) break;
                matchedWatch.add(item);
            }
            for (WatchHistoryItem item : channelContains) {
                if (matchedWatch.size() >= maxMatches) break;
                matchedWatch.add(item);
            }
            if (!matchedWatch.isEmpty()) {
                out.add(SearchSuggestionAdapter.SuggestionItem.header("Watch history"));
                for (WatchHistoryItem item : matchedWatch) {
                    out.add(SearchSuggestionAdapter.SuggestionItem.watch(item));
                }
            }
        }

        searchSuggestionAdapter.setItems(out);
    }

    private void setupFeedFilterChips() {
        feedFilterContainer = findViewById(R.id.feed_filter_container);
        feedFilterChipGroup = findViewById(R.id.feed_filter_chip_group);
        if (feedFilterChipGroup != null) {
            feedFilterChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
                if (isSyncingFeedFilterChip || checkedIds == null || checkedIds.isEmpty()) return;
                int checkedId = checkedIds.get(0);
                int nextFilter = FEED_FILTER_ALL;
                if (checkedId == R.id.chip_filter_videos) {
                    nextFilter = FEED_FILTER_VIDEOS;
                } else if (checkedId == R.id.chip_filter_shorts) {
                    nextFilter = FEED_FILTER_SHORTS;
                }
                if (nextFilter != activeFeedFilter) {
                    activeFeedFilter = nextFilter;
                    applyFeedFilter(true);
                }
            });
        }
        updateFeedFilterVisibility();
    }

    private void syncFeedFilterChipSelection() {
        if (feedFilterChipGroup == null) return;
        int targetChipId = R.id.chip_filter_all;
        if (activeFeedFilter == FEED_FILTER_VIDEOS) {
            targetChipId = R.id.chip_filter_videos;
        } else if (activeFeedFilter == FEED_FILTER_SHORTS) {
            targetChipId = R.id.chip_filter_shorts;
        }
        if (feedFilterChipGroup.getCheckedChipId() == targetChipId) return;
        isSyncingFeedFilterChip = true;
        feedFilterChipGroup.check(targetChipId);
        isSyncingFeedFilterChip = false;
    }

    private void updateFeedFilterVisibility() {
        boolean shortsEnabled = !"hidden".equals(defaultPreferences.getString("pref_shorts_mode", "shelf"));
        if (navTabs != null && navTabs.length > 1 && navTabs[1] != null) {
            navTabs[1].setVisibility(shortsEnabled ? View.VISIBLE : View.GONE);
        }
        if (feedFilterContainer == null) return;
        boolean showShorts = activeNavTabId == R.id.nav_shorts;
        boolean showMore = activeNavTabId == R.id.nav_more;
        boolean showLibrary = activeNavTabId == R.id.nav_library;
        if (!shortsEnabled && showShorts) {
            selectNavTab(R.id.nav_home, false);
            return;
        }
        if (!shortsEnabled && activeFeedFilter != FEED_FILTER_ALL) {
            activeFeedFilter = FEED_FILTER_ALL;
            syncFeedFilterChipSelection();
            applyFeedFilter(false);
        }
        feedFilterContainer.setVisibility((!showMore && !showLibrary && !showShorts && !isShowingSearchResults && shortsEnabled) ? View.VISIBLE : View.GONE);
        updateHomeFeedHints();
    }

    private void updateHomeFeedHints() {
        boolean onHome = activeNavTabId == R.id.nav_home;
        boolean homeFeedEnabled = defaultPreferences != null && defaultPreferences.getBoolean("pref_home_feed", true);
        boolean hasItems = !allFeedItems.isEmpty();

        if (homeEmptyHint != null) {
            boolean showEmpty = onHome && !isShowingSearchResults && !hasItems && !isLoading;
            if (!homeFeedEnabled) {
                homeEmptyHint.setText("Home feed is turned off. Search to watch videos.");
            } else {
                homeEmptyHint.setText("Start searching or watching to see homepage feed.");
            }
            homeEmptyHint.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
        }

        if (homeFeedHint != null) {
            long savedAtMs = HomeFeedCache.getSavedAtMs();
            boolean showAge = onHome && !isShowingSearchResults && homeFeedEnabled && hasItems && savedAtMs > 0L;
            if (showAge) {
                homeFeedHint.setText(formatCacheAgeHint(savedAtMs));
                homeFeedHint.setVisibility(View.VISIBLE);
            } else {
                homeFeedHint.setVisibility(View.GONE);
            }
        }
    }

    private String formatCacheAgeHint(long savedAtMs) {
        long diffMs = Math.max(0L, System.currentTimeMillis() - savedAtMs);
        long minutes = diffMs / 60_000L;
        if (minutes < 1) {
            return "Updated just now · Pull to refresh";
        } else if (minutes < 60) {
            return "Updated " + minutes + "m ago · Pull to refresh";
        } else {
            long hours = minutes / 60L;
            if (hours < 24) {
                return "Updated " + hours + "h ago · Pull to refresh";
            } else {
                long days = hours / 24L;
                return "Updated " + days + "d ago · Pull to refresh";
            }
        }
    }

    private List<MediaItem> collectMergedReels(List<FeedItem> source) {
        List<MediaItem> merged = new ArrayList<>();
        if (source == null || source.isEmpty()) return merged;
        java.util.Set<String> seenIds = new java.util.HashSet<>();
        for (FeedItem item : source) {
            if (item instanceof FeedItem.ReelsShelf) {
                FeedItem.ReelsShelf shelf = (FeedItem.ReelsShelf) item;
                if (shelf.reels == null) continue;
                for (MediaItem reel : shelf.reels) {
                    if (reel == null) continue;
                    String id = reel.id;
                    if (id == null || id.isEmpty() || seenIds.add(id)) {
                        merged.add(reel);
                    }
                }
            } else if (item instanceof FeedItem.VideoCard) {
                FeedItem.VideoCard card = (FeedItem.VideoCard) item;
                if (card.video != null && card.video.isReel) {
                    String id = card.video.id;
                    if (id == null || id.isEmpty() || seenIds.add(id)) {
                        merged.add(card.video);
                    }
                }
            }
        }
        return merged;
    }

    private List<FeedItem> filterFeedItems(List<FeedItem> source, int filter) {
        if (source == null || source.isEmpty()) {
            return new ArrayList<>();
        }
        if (filter == FEED_FILTER_ALL) {
            return new ArrayList<>(source);
        }
        List<FeedItem> filtered = new ArrayList<>();
        if (filter == FEED_FILTER_SHORTS) {
            for (MediaItem reel : collectMergedReels(source)) {
                filtered.add(new FeedItem.VideoCard(reel));
            }
            return filtered;
        }
        for (FeedItem item : source) {
            if (filter == FEED_FILTER_VIDEOS && item instanceof FeedItem.VideoCard) {
                FeedItem.VideoCard card = (FeedItem.VideoCard) item;
                if (card.video != null && !card.video.isReel) {
                    filtered.add(card);
                }
            }
        }
        return filtered;
    }

    private void applyFeedFilter(boolean scrollToTop) {
        boolean useShortsGrid = (activeFeedFilter == FEED_FILTER_SHORTS);
        if (recyclerView != null && feedLinearLayoutManager != null && feedShortsGridLayoutManager != null) {
            RecyclerView.LayoutManager targetLm = useShortsGrid
                    ? feedShortsGridLayoutManager
                    : feedLinearLayoutManager;
            if (recyclerView.getLayoutManager() != targetLm) {
                recyclerView.setLayoutManager(targetLm);
            }
            int sidePad = useShortsGrid ? Math.round(6 * getResources().getDisplayMetrics().density) : 0;
            recyclerView.setPadding(
                    sidePad,
                    recyclerView.getPaddingTop(),
                    sidePad,
                    recyclerView.getPaddingBottom());
        }
        if (feedAdapter != null) {
            feedAdapter.setShortsGridMode(useShortsGrid);
        }
        feedItems.clear();
        feedItems.addAll(filterFeedItems(allFeedItems, activeFeedFilter));
        if (feedAdapter != null) {
            feedAdapter.notifyDataSetChanged();
        }
        if (webView != null && !keepAudioInBackgroundFromPip) {
            boolean bgAllowed = defaultPreferences.getBoolean("pref_background_playback", true);
            webView.setBackGroundPlayback(bgAllowed);
        }
        if (scrollToTop && recyclerView != null) {
            recyclerView.scrollToPosition(0);
        }
    }

    private int findReelIndex(List<MediaItem> reels, @Nullable MediaItem target) {
        if (target == null || reels == null) return 0;
        String targetId = target.id;
        for (int i = 0; i < reels.size(); i++) {
            MediaItem candidate = reels.get(i);
            if (candidate == target) return i;
            if (targetId != null && !targetId.isEmpty() && targetId.equals(candidate.id)) {
                return i;
            }
        }
        return 0;
    }

    private boolean isSearchHeaderVisible() {
        return isShowingSearchResults && activeNavTabId == R.id.nav_home;
    }

    private void updateToolbarPipeMode() {
        if (toolbarTitle == null || isSearchHeaderVisible()) return;
        toolbarTitle.setText(PipeRegistry.resolveMode(defaultPreferences).getShortTitle());
    }

    private void updateToolbarSearchState() {
        boolean showSearchHeader = isSearchHeaderVisible();
        if (toolbarBackButton != null) {
            toolbarBackButton.setVisibility(showSearchHeader ? View.VISIBLE : View.GONE);
        }
        if (toolbarTitle != null) {
            if (showSearchHeader) {
                toolbarTitle.setText(currentSearchQuery != null ? currentSearchQuery : "");
                toolbarTitle.setOnClickListener(v -> showSearchOverlay());
            } else {
                toolbarTitle.setText(PipeRegistry.resolveMode(defaultPreferences).getShortTitle());
                toolbarTitle.setOnClickListener(null);
                toolbarTitle.setClickable(false);
            }
        }
    }

    private void showSearchOverlay() {
        if (searchOverlay == null) return;
        isSearchOverlayOpen = true;
        updateBackCallback();
        refreshSearchHistoryCache();
        String currentText = searchOverlayInput != null && searchOverlayInput.getText() != null
                ? searchOverlayInput.getText().toString()
                : "";
        if (searchOverlayClearButton != null) {
            searchOverlayClearButton.setVisibility(currentText.isEmpty() ? View.GONE : View.VISIBLE);
        }
        filterSearchSuggestions(currentText);

        searchOverlay.animate().cancel();
        float startX = searchOverlay.getWidth() > 0
                ? searchOverlay.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        searchOverlay.setTranslationX(startX);
        searchOverlay.setAlpha(0.92f);
        searchOverlay.setVisibility(View.VISIBLE);
        searchOverlay.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(240)
                .setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                .withEndAction(() -> {
                    if (isSearchOverlayOpen && searchOverlayInput != null) {
                        searchOverlayInput.requestFocus();
                        searchOverlayInput.setSelection(searchOverlayInput.getText().length());
                        showKeyboard(searchOverlayInput);
                    }
                })
                .start();
    }

    private void hideSearchOverlay() {
        if (searchOverlay == null || !isSearchOverlayOpen) return;
        isSearchOverlayOpen = false;
        updateBackCallback();
        hideKeyboard();
        searchOverlay.animate().cancel();
        float endX = searchOverlay.getWidth() > 0
                ? searchOverlay.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        searchOverlay.animate()
                .translationX(endX)
                .alpha(0.9f)
                .setDuration(190)
                .setInterpolator(new android.view.animation.PathInterpolator(0.4f, 0f, 1f, 1f))
                .withEndAction(() -> {
                    if (!isSearchOverlayOpen && searchOverlay != null) {
                        searchOverlay.setVisibility(View.GONE);
                        searchOverlay.setTranslationX(0f);
                        searchOverlay.setAlpha(1f);
                    }
                })
                .start();
    }

    private void showKeyboard(View target) {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && target != null) {
            imm.showSoftInput(target, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View focus = getCurrentFocus();
        if (imm != null && focus != null) {
            imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            focus.clearFocus();
        }
    }

    private void setupDrawer() {
        appBarLayout = findViewById(R.id.app_bar);
        View swipeRefresh = findViewById(R.id.swipe_refresh_layout);
        shortsEmptyContainer = findViewById(R.id.shorts_empty_container);
        libraryContainer = findViewById(R.id.library_container);
        moreContainer = findViewById(R.id.more_container);
        setupLibraryHeaders();
        com.anis.android.watch.offline.OfflineManager.getInstance(this).addListener(libraryOfflineListener);
        if (bottomNav != null) {
            bottomNav.post(() -> {
                int h = getBottomNavOccupiedHeight();
                if (videoRecyclerView != null) {
                    videoRecyclerView.setPadding(
                            videoRecyclerView.getPaddingLeft(),
                            videoRecyclerView.getPaddingTop(),
                            videoRecyclerView.getPaddingRight(),
                            h);
                }
                if (searchRecyclerView != null) {
                    searchRecyclerView.setPadding(
                            searchRecyclerView.getPaddingLeft(),
                            searchRecyclerView.getPaddingTop(),
                            searchRecyclerView.getPaddingRight(),
                            h);
                }
                if (shortsEmptyContainer != null) {
                    shortsEmptyContainer.setPadding(
                            shortsEmptyContainer.getPaddingLeft(),
                            shortsEmptyContainer.getPaddingTop(),
                            shortsEmptyContainer.getPaddingRight(),
                            h);
                }
                if (libraryContainer != null) {
                    libraryContainer.setPadding(0, 0, 0, h);
                }
                if (moreContainer != null) {
                    moreContainer.setPadding(0, 0, 0, h);
                }
            });
        }
        if (navTabs != null) {
            for (int i = 0; i < navTabs.length; i++) {
                final int tabId = navTabIds[i];
                if (navTabs[i] != null) {
                    navTabs[i].setOnClickListener(v -> selectNavTab(tabId, true));
                }
            }
        }
        selectNavTab(activeNavTabId, false);

        TextView versionText = findViewById(R.id.drawer_app_version);
        if (versionText != null) {
            try {
                String versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                if (versionName != null && !versionName.isEmpty()) {
                    versionText.setText("Version " + versionName);
                }
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            }
        }

        View drawerLog = findViewById(R.id.drawer_log);
        if (drawerLog != null) {
            drawerLog.setOnClickListener(v -> startActivity(new Intent(this, LogActivity.class)));
        }

        View drawerSettings = findViewById(R.id.drawer_settings);
        if (drawerSettings != null) {
            drawerSettings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        }

        View drawerAbout = findViewById(R.id.drawer_about);
        if (drawerAbout != null) {
            drawerAbout.setOnClickListener(v -> startActivity(new Intent(this, com.anis.android.watch.about.AboutActivity.class)));
        }

        View drawerExit = findViewById(R.id.drawer_exit);
        if (drawerExit != null) {
            drawerExit.setOnClickListener(v -> finishAffinity());
        }
    }

    private void setupLibraryHeaders() {
        View historyHeader = findViewById(R.id.library_header_history);
        if (historyHeader != null) {
            historyHeader.setOnClickListener(v ->
                    historyLauncher.launch(new Intent(this, HistoryActivity.class)));
        }
        View playlistsHeader = findViewById(R.id.library_header_playlists);
        if (playlistsHeader != null) {
            playlistsHeader.setOnClickListener(v -> historyLauncher.launch(
                    new Intent(this, com.anis.android.watch.playlist.PlaylistsActivity.class)));
        }
        View offlineHeader = findViewById(R.id.library_header_offline);
        if (offlineHeader != null) {
            offlineHeader.setOnClickListener(v -> historyLauncher.launch(
                    new Intent(this, com.anis.android.watch.offline.OfflineActivity.class)));
        }
    }

    private void refreshLibraryOverview() {
        if (libraryContainer == null || isFinishing() || isDestroyed()) return;
        android.view.LayoutInflater inflater = android.view.LayoutInflater.from(this);

        // 1. History
        LinearLayout historyList = findViewById(R.id.library_list_history);
        View historyScroll = findViewById(R.id.library_scroll_history);
        View historyEmpty = findViewById(R.id.library_empty_history);
        TextView historyCount = findViewById(R.id.library_count_history);
        if (historyList != null) {
            historyList.removeAllViews();
            org.json.JSONArray watchHistory = new HistoryManager(this).getWatchHistory();
            int total = watchHistory.length();
            if (historyCount != null) {
                historyCount.setText(total > 0 ? String.valueOf(total) : "");
            }
            int limit = Math.min(total, 12);
            if (limit == 0) {
                if (historyScroll != null) historyScroll.setVisibility(View.GONE);
                if (historyEmpty != null) historyEmpty.setVisibility(View.VISIBLE);
            } else {
                if (historyScroll != null) historyScroll.setVisibility(View.VISIBLE);
                if (historyEmpty != null) historyEmpty.setVisibility(View.GONE);
                for (int i = 0; i < limit; i++) {
                    org.json.JSONObject obj = watchHistory.optJSONObject(i);
                    if (obj == null) continue;
                    String videoId = obj.optString("videoId", "");
                    if (videoId.isEmpty()) continue;
                    String rawTitle = obj.optString("title", "");
                    String displayTitle = rawTitle.isEmpty() ? "Video" : rawTitle;
                    String thumb = obj.optString("thumbnailUrl", "");
                    String channel = obj.optString("channelName", "");
                    String channelThumb = obj.optString("channelThumb", "");
                    String duration = obj.optString("duration", "");
                    String views = obj.optString("views", "");
                    boolean isReel = obj.optBoolean("isReel", false);
                    String cardBadge = (isReel && duration.isEmpty()) ? "Short" : duration;

                    View card = inflater.inflate(R.layout.item_library_card, historyList, false);
                    bindLibraryCard(card, thumb, R.drawable.ic_play, cardBadge, displayTitle, channel);
                    card.setOnClickListener(v -> {
                        MediaItem seed = new MediaItem();
                        seed.id = videoId;
                        seed.title = rawTitle;
                        seed.thumbnailUrl = thumb;
                        seed.channelName = channel;
                        seed.channelThumbnail = channelThumb;
                        seed.duration = duration;
                        seed.views = views;
                        seed.isReel = isReel;
                        if (isReel) {
                            launchQuickWatch(java.util.Collections.singletonList(seed), 0, false);
                        } else {
                            playNow(null, null, seed);
                            if (activeNavTabId == R.id.nav_library) {
                                refreshLibraryOverview();
                            }
                        }
                    });
                    historyList.addView(card);
                }
            }
        }

        // 2. Playlists
        LinearLayout playlistsList = findViewById(R.id.library_list_playlists);
        View playlistsScroll = findViewById(R.id.library_scroll_playlists);
        View playlistsEmpty = findViewById(R.id.library_empty_playlists);
        TextView playlistsCount = findViewById(R.id.library_count_playlists);
        if (playlistsList != null) {
            playlistsList.removeAllViews();
            List<com.anis.android.watch.playlist.Playlist> playlists =
                    new com.anis.android.watch.playlist.PlaylistManager(this).getPlaylists();
            int total = playlists.size();
            if (playlistsCount != null) {
                playlistsCount.setText(total > 0 ? String.valueOf(total) : "");
            }
            if (total == 0) {
                if (playlistsScroll != null) playlistsScroll.setVisibility(View.GONE);
                if (playlistsEmpty != null) playlistsEmpty.setVisibility(View.VISIBLE);
            } else {
                if (playlistsScroll != null) playlistsScroll.setVisibility(View.VISIBLE);
                if (playlistsEmpty != null) playlistsEmpty.setVisibility(View.GONE);
                for (com.anis.android.watch.playlist.Playlist pl : playlists) {
                    if (pl == null) continue;
                    int size = pl.items != null ? pl.items.size() : 0;
                    String countLabel = size == 1 ? "1 video" : (size + " videos");
                    View card = inflater.inflate(R.layout.item_library_card, playlistsList, false);
                    bindLibraryCard(card, pl.getCoverThumbnail(), R.drawable.ic_playlist,
                            String.valueOf(size), pl.name, countLabel);
                    card.setOnClickListener(v -> {
                        Intent intent = new Intent(this,
                                com.anis.android.watch.playlist.PlaylistDetailActivity.class);
                        intent.putExtra(com.anis.android.watch.playlist.PlaylistDetailActivity.EXTRA_PLAYLIST_ID, pl.id);
                        historyLauncher.launch(intent);
                    });
                    playlistsList.addView(card);
                }
            }
        }

        // 3. Offline Videos
        LinearLayout offlineList = findViewById(R.id.library_list_offline);
        View offlineScroll = findViewById(R.id.library_scroll_offline);
        View offlineEmpty = findViewById(R.id.library_empty_offline);
        TextView offlineCount = findViewById(R.id.library_count_offline);
        if (offlineList != null) {
            offlineList.removeAllViews();
            List<com.anis.android.watch.offline.OfflineItem> offlineItems =
                    com.anis.android.watch.offline.OfflineManager.getInstance(this).getItems();
            int total = offlineItems.size();
            if (offlineCount != null) {
                offlineCount.setText(total > 0 ? String.valueOf(total) : "");
            }
            int limit = Math.min(total, 12);
            if (limit == 0) {
                if (offlineScroll != null) offlineScroll.setVisibility(View.GONE);
                if (offlineEmpty != null) offlineEmpty.setVisibility(View.VISIBLE);
            } else {
                if (offlineScroll != null) offlineScroll.setVisibility(View.VISIBLE);
                if (offlineEmpty != null) offlineEmpty.setVisibility(View.GONE);
                for (int i = 0; i < limit; i++) {
                    com.anis.android.watch.offline.OfflineItem item = offlineItems.get(i);
                    if (item == null) continue;
                    String thumb = (item.localThumbnailPath != null && !item.localThumbnailPath.isEmpty()
                            && new java.io.File(item.localThumbnailPath).exists())
                            ? item.localThumbnailPath : item.thumbnailUrl;
                    String badge;
                    if (com.anis.android.watch.offline.OfflineItem.STATUS_COMPLETED.equals(item.status)) {
                        badge = (item.qualityLabel != null && !item.qualityLabel.isEmpty())
                                ? item.qualityLabel : (item.isAudioOnly ? "Audio" : "Saved");
                    } else if (com.anis.android.watch.offline.OfflineItem.STATUS_DOWNLOADING.equals(item.status)) {
                        badge = item.getProgressPercent() + "%";
                    } else if (com.anis.android.watch.offline.OfflineItem.STATUS_FAILED.equals(item.status)) {
                        badge = "Failed";
                    } else {
                        badge = "Queued";
                    }
                    View card = inflater.inflate(R.layout.item_library_card, offlineList, false);
                    bindLibraryCard(card, thumb, R.drawable.ic_download, badge, item.title, item.channelName);
                    card.setOnClickListener(v -> {
                        if (item.isPlayableOffline()) {
                            playOfflineItem(item);
                        } else {
                            historyLauncher.launch(new Intent(this,
                                    com.anis.android.watch.offline.OfflineActivity.class));
                        }
                    });
                    offlineList.addView(card);
                }
            }
        }
    }

    private void bindLibraryCard(
            View card,
            String thumb,
            int placeholderIconRes,
            String badge,
            String title,
            String subtitle) {
        ImageView thumbView = card.findViewById(R.id.lib_card_thumb);
        ImageView placeholder = card.findViewById(R.id.lib_card_placeholder);
        TextView badgeView = card.findViewById(R.id.lib_card_badge);
        TextView titleView = card.findViewById(R.id.lib_card_title);
        TextView subtitleView = card.findViewById(R.id.lib_card_subtitle);

        if (thumb != null && !thumb.trim().isEmpty()) {
            placeholder.setVisibility(View.GONE);
            thumbView.setVisibility(View.VISIBLE);
            Glide.with(this).load(thumb).centerCrop().into(thumbView);
        } else {
            thumbView.setImageDrawable(null);
            placeholder.setImageResource(placeholderIconRes);
            placeholder.setVisibility(View.VISIBLE);
        }

        if (badge != null && !badge.trim().isEmpty()) {
            badgeView.setText(badge);
            badgeView.setVisibility(View.VISIBLE);
        } else {
            badgeView.setVisibility(View.GONE);
        }

        titleView.setText(title != null && !title.isEmpty() ? title : "Untitled");
        if (subtitle != null && !subtitle.trim().isEmpty()) {
            subtitleView.setText(subtitle);
            subtitleView.setVisibility(View.VISIBLE);
        } else {
            subtitleView.setVisibility(View.GONE);
        }
    }

    private void updateFeedContainersVisibility() {
        boolean showShorts = activeNavTabId == R.id.nav_shorts;
        boolean showMore = activeNavTabId == R.id.nav_more;
        boolean showLibrary = activeNavTabId == R.id.nav_library;
        boolean onHome = !showShorts && !showMore && !showLibrary;
        if (swipeRefreshLayout != null) {
            swipeRefreshLayout.setVisibility((onHome && !isShowingSearchResults) ? View.VISIBLE : View.GONE);
        }
        if (searchSwipeRefreshLayout != null) {
            searchSwipeRefreshLayout.setVisibility((onHome && isShowingSearchResults) ? View.VISIBLE : View.GONE);
        }
    }

    private void setSearchResultsMode(boolean active, @Nullable String query) {
        isShowingSearchResults = active;
        currentSearchQuery = active ? query : null;
        if (!active && searchOverlayInput != null) {
            searchOverlayInput.setText("");
        }
        updateFeedContainersVisibility();
        updateFeedFilterVisibility();
        updateToolbarSearchState();
        updateHomeFeedHints();
        updateBackCallback();
    }

    private void exitSearchResults() {
        if (!isShowingSearchResults) return;

        searchRequestGeneration++;
        inFlightSearchQuery = null;
        inFlightSearchContinuationToken = null;
        isSearchLoading = false;
        activeSearchDataApiQuery = "";
        pendingAutoPlayFirstResult = false;
        pendingAutoPlayQuery = null;

        if (progressIndicator != null) {
            progressIndicator.setVisibility(View.GONE);
        }
        if (searchSwipeRefreshLayout != null) {
            searchSwipeRefreshLayout.setRefreshing(false);
        }
        setSearchResultsMode(false, null);
    }

    private void loadHomeFeedIfEnabled() {
        if (!defaultPreferences.getBoolean("pref_home_feed", true)) {
            updateHomeFeedHints();
            return;
        }
        HomeFeedCache.loadFromDisk(this);
        if (HomeFeedCache.hasCachedFeed()) {
            List<FeedItem> cachedItems = HomeFeedCache.getFeedItems();
            if (cachedItems != null) {
                allFeedItems.clear();
                allFeedItems.addAll(cachedItems);
                applyFeedFilter(false);
                continuationToken = HomeFeedCache.getContinuationToken();
                hasMorePage = HomeFeedCache.hasMorePage();
                innerTubeContext = HomeFeedCache.getInnerTubeContext();
                innerTubeApiKey = HomeFeedCache.getInnerTubeApiKey();
                recyclerView.setVisibility(View.VISIBLE);
                updateHomeFeedHints();
                return;
            }
        }
        updateHomeFeedHints();
    }

    private boolean isGoodCitizenMode() {
        return PipeRegistry.resolveMode(defaultPreferences) == PipeMode.GOOD_CITIZEN;
    }

    private void refreshHomeFeed(boolean fromSwipeRefresh) {
        if (!defaultPreferences.getBoolean("pref_home_feed", true)) {
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
            updateHomeFeedHints();
            return;
        }
        HistoryManager historyManager = new HistoryManager(this);
        String seedQuery = HomeFeedQueryBuilder.buildSeedQuery(
                historyManager.getSearchHistory(),
                historyManager.getWatchHistory(),
                HomeFeedCache.getRecentSeedQueries(),
                new java.util.Random());
        if (isGoodCitizenMode()) {
            String apiKey = YouTubeDataApiClient.getConfiguredApiKey(this);
            if (apiKey.isEmpty()) {
                if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                if (fromSwipeRefresh) {
                    Toast.makeText(
                            this,
                            "Add a YouTube Data API v3 key in Settings for Good Citizen mode.",
                            Toast.LENGTH_LONG
                    ).show();
                }
                updateHomeFeedHints();
                return;
            }
            if (seedQuery != null && !seedQuery.isEmpty()) {
                HomeFeedCache.recordSeedQuery(seedQuery);
                executeDataApiFeed(apiKey, seedQuery, false, false, fromSwipeRefresh);
            } else {
                // Empty history: use chart=mostPopular (only 1 quota unit)
                executeDataApiFeed(apiKey, "", false, true, fromSwipeRefresh);
            }
            return;
        }
        if (seedQuery != null && !seedQuery.isEmpty()) {
            HomeFeedCache.recordSeedQuery(seedQuery);
            executeFeedQuery(seedQuery, false, fromSwipeRefresh);
        } else {
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
            if (fromSwipeRefresh) {
                Toast.makeText(this, "Start searching or watching to see homepage feed.", Toast.LENGTH_SHORT).show();
            }
            updateHomeFeedHints();
        }
    }

    private void performSearch(String query) {
        if (activeNavTabId != R.id.nav_home) {
            selectNavTab(R.id.nav_home, true);
        }
        if (defaultPreferences.getBoolean("pref_search_history", true)) {
            HistoryManager historyManager = new HistoryManager(MainActivity.this);
            historyManager.saveSearchHistory(query);
        }
        setSearchResultsMode(true, query);
        hideSearchOverlay();
        executeSearchQuery(query, false);
    }

    private void executeSearchQuery(String query, boolean fromSwipeRefresh) {
        if (isGoodCitizenMode()) {
            String apiKey = YouTubeDataApiClient.getConfiguredApiKey(this);
            if (apiKey.isEmpty()) {
                pendingAutoPlayFirstResult = false;
                pendingAutoPlayQuery = null;
                if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
                if (searchSwipeRefreshLayout != null) searchSwipeRefreshLayout.setRefreshing(false);
                Toast.makeText(
                        this,
                        "Add a YouTube Data API v3 key in Settings (or switch pipe) to search.",
                        Toast.LENGTH_LONG
                ).show();
                return;
            }
            executeSearchDataApiQuery(apiKey, query, fromSwipeRefresh);
            return;
        }
        String normalizedQuery = query != null ? query.trim() : "";
        if (!normalizedQuery.isEmpty() && normalizedQuery.equals(inFlightSearchQuery) && !fromSwipeRefresh) {
            return;
        }
        inFlightSearchQuery = normalizedQuery;
        inFlightSearchContinuationToken = null;
        final long requestGen = ++searchRequestGeneration;
        if (!fromSwipeRefresh && progressIndicator != null) {
            progressIndicator.setVisibility(View.VISIBLE);
        }
        isSearchLoading = false;

        String searchUrl = "https://m.youtube.com/results?sp=mAEA&search_query=" + android.net.Uri.encode(query);
        InitialPageScrapperMain initialPageScrapperMain = new InitialPageScrapperMain(
                new InitialPageScrapperMain.OnScrapCompleteListener() {
                    @Override
                    public void onScrapSuccess(JSONObject result) {
                        runOnUiThread(() -> {
                            if (requestGen != searchRequestGeneration) {
                                return;
                            }
                            inFlightSearchQuery = null;
                            searchContinuationToken = result.optString("continuation", "");
                            searchHasMorePage = !searchContinuationToken.isEmpty();
                            JSONObject ytcfg = result.optJSONObject("ytcfg");
                            if (ytcfg != null) {
                                searchInnerTubeContext = ytcfg.optJSONObject("INNERTUBE_CONTEXT");
                                searchInnerTubeApiKey = ytcfg.optString("INNERTUBE_API_KEY");
                                HomeFeedCache.saveInnerTubeCredentials(searchInnerTubeContext, searchInnerTubeApiKey);
                            }
                            handleSearchResults(result, true);
                        });
                    }

                    @Override
                    public void onScrapError(Exception e) {
                        runOnUiThread(() -> {
                            if (requestGen != searchRequestGeneration) {
                                return;
                            }
                            inFlightSearchQuery = null;
                            isSearchLoading = false;
                            pendingAutoPlayFirstResult = false;
                            pendingAutoPlayQuery = null;
                            if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
                            if (searchSwipeRefreshLayout != null) searchSwipeRefreshLayout.setRefreshing(false);
                            Log.e("MainActivity", "Search query failed: " + e.getMessage());
                            Toast.makeText(MainActivity.this, "Search failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        });
                    }
                });
        initialPageScrapperMain.startScraping(MainActivity.this, searchUrl);
    }

    private void executeSearchDataApiQuery(
            @NonNull String apiKey,
            @NonNull String query,
            boolean fromSwipeRefresh
    ) {
        String normalizedQuery = query.trim();
        if (normalizedQuery.equals(inFlightSearchQuery) && !fromSwipeRefresh) {
            return;
        }
        inFlightSearchQuery = normalizedQuery;
        inFlightSearchContinuationToken = null;
        activeSearchDataApiQuery = normalizedQuery;
        final long requestGen = ++searchRequestGeneration;
        if (!fromSwipeRefresh && progressIndicator != null) {
            progressIndicator.setVisibility(View.VISIBLE);
        }
        isSearchLoading = false;

        YouTubeDataApiClient.fetchFeedOrSearch(apiKey, normalizedQuery, null, new YouTubeDataApiClient.ResultCallback() {
            @Override
            public void onSuccess(@NonNull JSONObject result) {
                if (requestGen != searchRequestGeneration) {
                    return;
                }
                inFlightSearchQuery = null;
                searchContinuationToken = result.optString("continuation", "");
                searchHasMorePage = !searchContinuationToken.isEmpty();
                handleSearchResults(result, true);
            }

            @Override
            public void onError(@NonNull Exception e) {
                if (requestGen != searchRequestGeneration) {
                    return;
                }
                inFlightSearchQuery = null;
                isSearchLoading = false;
                pendingAutoPlayFirstResult = false;
                pendingAutoPlayQuery = null;
                if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
                if (searchSwipeRefreshLayout != null) searchSwipeRefreshLayout.setRefreshing(false);
                Log.e("MainActivity", "Data API search query failed: " + e.getMessage());
                Toast.makeText(MainActivity.this, "Search failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void executeFeedQuery(String query, boolean isUserSearch, boolean fromSwipeRefresh) {
        if (isGoodCitizenMode()) {
            String apiKey = YouTubeDataApiClient.getConfiguredApiKey(this);
            if (apiKey.isEmpty()) {
                pendingAutoPlayFirstResult = false;
                pendingAutoPlayQuery = null;
                if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
                if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                Toast.makeText(
                        this,
                        "Add a YouTube Data API v3 key in Settings (or switch pipe) to search.",
                        Toast.LENGTH_LONG
                ).show();
                return;
            }
            executeDataApiFeed(apiKey, query, isUserSearch, false, fromSwipeRefresh);
            return;
        }
        String normalizedQuery = query != null ? query.trim() : "";
        if (!normalizedQuery.isEmpty() && normalizedQuery.equals(inFlightFeedQuery)) {
            return;
        }
        inFlightFeedQuery = normalizedQuery;
        final long requestGen = ++feedRequestGeneration;
        if (!fromSwipeRefresh) {
            progressIndicator.setVisibility(View.VISIBLE);
        }
        isLoading = false;

        String searchUrl = "https://m.youtube.com/results?sp=mAEA&search_query=" + android.net.Uri.encode(query);
        InitialPageScrapperMain initialPageScrapperMain = new InitialPageScrapperMain(
                new InitialPageScrapperMain.OnScrapCompleteListener() {
                    @Override
                    public void onScrapSuccess(JSONObject result) {
                        runOnUiThread(() -> {
                            if (requestGen != feedRequestGeneration) {
                                return;
                            }
                            inFlightFeedQuery = null;
                            continuationToken = result.optString("continuation", "");
                            hasMorePage = !continuationToken.isEmpty();
                            JSONObject ytcfg = result.optJSONObject("ytcfg");
                            if (ytcfg != null) {
                                innerTubeContext = ytcfg.optJSONObject("INNERTUBE_CONTEXT");
                                innerTubeApiKey = ytcfg.optString("INNERTUBE_API_KEY");
                                HomeFeedCache.saveInnerTubeCredentials(innerTubeContext, innerTubeApiKey);
                            }
                            handleVideoAndReelObjects(result, true);
                        });
                    }

                    @Override
                    public void onScrapError(Exception e) {
                        runOnUiThread(() -> {
                            if (requestGen != feedRequestGeneration) {
                                return;
                            }
                            inFlightFeedQuery = null;
                            isLoading = false;
                            pendingAutoPlayFirstResult = false;
                            pendingAutoPlayQuery = null;
                            progressIndicator.setVisibility(View.GONE);
                            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                            Log.e("MainActivity", "Feed query failed: " + e.getMessage());
                            if (isUserSearch) {
                                Toast.makeText(MainActivity.this, "Search failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                });
        initialPageScrapperMain.startScraping(MainActivity.this, searchUrl);
    }

    private void executeDataApiFeed(
            @NonNull String apiKey,
            @NonNull String query,
            boolean isUserSearch,
            boolean popularMode,
            boolean fromSwipeRefresh
    ) {
        String normalizedQuery = query.trim();
        String inFlightKey = popularMode ? "__popular__" : normalizedQuery;
        if (inFlightKey.equals(inFlightFeedQuery)) {
            return;
        }
        inFlightFeedQuery = inFlightKey;
        activeDataApiQuery = normalizedQuery;
        activeDataApiPopularMode = popularMode;
        final long requestGen = ++feedRequestGeneration;
        if (!fromSwipeRefresh && progressIndicator != null) {
            progressIndicator.setVisibility(View.VISIBLE);
        }
        isLoading = false;

        YouTubeDataApiClient.ResultCallback callback = new YouTubeDataApiClient.ResultCallback() {
            @Override
            public void onSuccess(@NonNull JSONObject result) {
                if (requestGen != feedRequestGeneration) {
                    return;
                }
                inFlightFeedQuery = null;
                continuationToken = result.optString("continuation", "");
                hasMorePage = !continuationToken.isEmpty();
                handleVideoAndReelObjects(result, true);
            }

            @Override
            public void onError(@NonNull Exception e) {
                if (requestGen != feedRequestGeneration) {
                    return;
                }
                inFlightFeedQuery = null;
                isLoading = false;
                pendingAutoPlayFirstResult = false;
                pendingAutoPlayQuery = null;
                if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
                if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                Log.e("MainActivity", "Data API feed query failed: " + e.getMessage());
                String prefix = isUserSearch ? "Search failed: " : "Refresh failed: ";
                Toast.makeText(MainActivity.this, prefix + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        };

        if (popularMode) {
            YouTubeDataApiClient.fetchPopularVideos(apiKey, null, callback);
        } else {
            YouTubeDataApiClient.fetchFeedOrSearch(apiKey, normalizedQuery, null, callback);
        }
    }

    private void viewFinding() {
        mainRootView = findViewById(R.id.main);
        playerStageContainer = findViewById(R.id.player_stage_container);
        bottomSheetLl = findViewById(R.id.bottom_sheet_ll);
        descSection = findViewById(R.id.description_section);
        webviewContainer = findViewById(R.id.sixteen_by_nine_container);
        bottomSheetLayout = findViewById(R.id.bottomSheetLayout);
        videoRecyclerView = findViewById(R.id.recycler_view_video_items);
        homeFeedHint = findViewById(R.id.home_feed_hint);
        homeEmptyHint = findViewById(R.id.home_empty_hint);
        webView = findViewById(R.id.webview);
        exoPlayerView = findViewById(R.id.exo_player_view);
        nativeLoadingIndicator = findViewById(R.id.native_player_loading);
        miniPlayerCard = findViewById(R.id.mini_player_card);
        miniPlayerPlayPauseBtn = findViewById(R.id.mini_player_play_pause);
        miniPlayerCloseBtn = findViewById(R.id.mini_player_close);
        miniPlayerProgress = findViewById(R.id.mini_player_progress);
        controls = findViewById(R.id.controls);
        unlockPill = findViewById(R.id.unlock_pill);
        nativeStatsOverlay = findViewById(R.id.native_stats_overlay);
        gestureFeedbackPill = findViewById(R.id.gesture_feedback_pill);
        chapterPillCard = findViewById(R.id.chapter_pill_card);
        chapterPillLabel = findViewById(R.id.chapter_pill_label);
        playerActionBar = findViewById(R.id.player_action_bar);
        controlsBottomBar = findViewById(R.id.controls_bottom_bar);
        settingsBtn = findViewById(R.id.player_settings);
        closePlayerBtn = findViewById(R.id.close_player);
        goodCitizenCollapseBtn = findViewById(R.id.good_citizen_collapse_button);
        muteBtn = findViewById(R.id.mute_button);
        captionBtn = findViewById(R.id.caption_button);
        fullscreenBtn = findViewById(R.id.fullscreen_button);
        lockUiBtn = findViewById(R.id.lock_button);
        playPauseBtn = findViewById(R.id.play_pause_button);
        portraitDeckStatus = findViewById(R.id.portrait_deck_status);
        portraitRewindBtn = findViewById(R.id.portrait_rewind_button);
        portraitPlayPauseBtn = findViewById(R.id.portrait_play_pause_button);
        portraitForwardBtn = findViewById(R.id.portrait_forward_button);
        portraitSpeedBtn = findViewById(R.id.portrait_speed_button);
        portraitQualityBtn = findViewById(R.id.portrait_quality_button);
        portraitMuteBtn = findViewById(R.id.portrait_mute_button);
        portraitFullscreenBtn = findViewById(R.id.portrait_fullscreen_button);
        portraitLockBtn = findViewById(R.id.portrait_lock_button);
        portraitPipBtn = findViewById(R.id.portrait_pip_button);
        portraitUtilsRow = findViewById(R.id.portrait_utils_row);
        portraitAudioBtn = findViewById(R.id.portrait_audio_button);
        portraitCaptionsBtn = findViewById(R.id.portrait_captions_button);
        portraitStatsBtn = findViewById(R.id.portrait_stats_button);
        rightControlZone = findViewById(R.id.right_tap_zone);
        leftControlZone = findViewById(R.id.left_tap_zone);
        seekBar = findViewById(R.id.seek_bar);
        currentTimeText = findViewById(R.id.current_time_text);
        totalTimeText = findViewById(R.id.total_time_text);
        progressIndicator = findViewById(R.id.progress_horizontal);
    }

    private void setupPlayer() {
        webView.addJavascriptInterface(new PlayerBridgeInterface(new PlayerListener() {
                    @Override
                    public void onReady() {
                        if (isNativeModeActive) {
                            if (webView != null) webView.pauseVideo();
                            return;
                        }
                        runOnUiThread(() -> {
                            if (nativeLoadingIndicator != null) {
                                nativeLoadingIndicator.setVisibility(View.GONE);
                            }
                        });
                    }

                    @Override
                    public void onStateChange(String newState) {
                        if (isNativeModeActive) {
                            if ("PLAYING".equals(newState) && webView != null) {
                                webView.pauseVideo();
                            }
                            return;
                        }
                        runOnUiThread(() -> {
                            boolean inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode();
                            switch (newState) {
                                case "PLAYING":
                                    if (nativeLoadingIndicator != null) {
                                        nativeLoadingIndicator.setVisibility(View.GONE);
                                    }
                                    updatePlayPauseUi(true);
                                    if (!inPip
                                            && controls != null
                                            && controls.getVisibility() == View.VISIBLE
                                            && shouldUseCustomOverlayControls()) {
                                        restartAutoHideTimer();
                                    }
                                    break;

                                case "BUFFERING":
                                    if (nativeLoadingIndicator != null && !inPip) {
                                        nativeLoadingIndicator.setVisibility(View.VISIBLE);
                                    }
                                    break;

                                case "PAUSED":
                                case "ENDED":
                                case "UNSTARTED":
                                case "CUED":
                                    if (nativeLoadingIndicator != null) {
                                        nativeLoadingIndicator.setVisibility(View.GONE);
                                    }
                                    updatePlayPauseUi(false);
                                    break;
                            }
                        });
                    }

                    @Override public void onPlaybackQualityChange(String quality) {
                        if (isNativeModeActive) return;
                        currentQuality = quality;
                        runOnUiThread(() -> updatePortraitDeckStatus());
                    }
                    @Override public void onPlaybackRateChange(float rate) {
                        if (isNativeModeActive) return;
                        currentPlaybackRate = rate;
                        runOnUiThread(() -> updatePortraitDeckStatus());
                    }
                    @Override public void onError(int errorCode) {
                        if (isNativeModeActive) return;
                        String message = formatYouTubeError(errorCode);
                        Log.e("MainActivity", "YouTube player error " + errorCode + ": " + message);
                        runOnUiThread(() -> {
                            if (nativeLoadingIndicator != null) {
                                nativeLoadingIndicator.setVisibility(View.GONE);
                            }
                            Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                    @Override public void onApiChange() {}
                    @Override public void onVideoDuration(double duration) {
                        if (isNativeModeActive) return;
                        totalDuration = duration;
                        runOnUiThread(() -> {
                            seekBar.setMax(1000);
                            totalTimeText.setText(formatTime(totalDuration));
                            if (iframeMediaSessionActive && iframeMediaAdapter != null) {
                                iframeMediaAdapter.updateProgress(
                                        (long) (currentSecond * 1000.0),
                                        (long) (totalDuration * 1000.0)
                                );
                            }
                        });
                    }
                    @Override public void onVideoCurrentTime(double currentTime) {
                        if (isNativeModeActive) return;
                        currentSecond = currentTime;
                        if (iframeMediaSessionActive && iframeMediaAdapter != null) {
                            runOnUiThread(() -> iframeMediaAdapter.updateProgress(
                                    (long) (currentSecond * 1000.0),
                                    (long) (totalDuration * 1000.0)
                            ));
                        }
                        if (totalDuration > 0) {
                            int progress = (int) ((currentSecond / totalDuration) * 1000);
                            runOnUiThread(() -> {
                                seekBar.setProgress(progress);
                                if (miniPlayerProgress != null) {
                                    miniPlayerProgress.setProgressCompat(progress, false);
                                }
                                currentTimeText.setText(formatTime(currentSecond));
                                updateCurrentChapterPill((long) (currentSecond * 1000.0));
                            });
                        } else {
                            runOnUiThread(() -> updateCurrentChapterPill((long) (currentSecond * 1000.0)));
                        }
                    }
                    @Override public void onVideoLoadedFraction(double fraction) {
                        if (isNativeModeActive) return;
                        long now = System.currentTimeMillis();
                        if (now - lastBufferUpdate > 500) { // update every 0.5 sec
                            lastBufferUpdate = now;
                            int bufferProgress = (int) (fraction * 1000);
                            runOnUiThread(() -> seekBar.setSecondaryProgress(bufferProgress));
                        }
                    }
                    @Override public void onVideoId(String videoId) {}

                    @Override
                    public void onVideoQuality(String qualityJson) {
                        if (isNativeModeActive) return;
                        try {
                            JSONArray jsonArray = new JSONArray(qualityJson);
                            availableQualities.clear();
                            for (int i = 0; i < jsonArray.length(); i++) {
                                availableQualities.add(jsonArray.getString(i));
                            }
                            runOnUiThread(() -> {
                                // Optional: show a small toast or log when qualities are loaded
                                Log.d("MainActivity", "Qualities updated: " + availableQualities);
                                showQualityDialog();
                            });
                        } catch (JSONException e) {
                            e.printStackTrace();
                        }
                    }

                }),
                "YouTubePlayerBridge");




        boolean useCustomControls = shouldUseCustomOverlayControls();
        boolean goodCitizen = isGoodCitizenModeActive();
        boolean backgroundPlayback = defaultPreferences.getBoolean("pref_background_playback", true);
        webView.setBackGroundPlayback(backgroundPlayback);

        if (useCustomControls) {
            showControls();
            webView.setWebviewInteraction(false);
            webviewContainer.setFocusable(true);
            webviewContainer.setClickable(true);
            leftControlZone.setVisibility(View.VISIBLE);
            rightControlZone.setVisibility(View.VISIBLE);
        } else {
            hideControls();
            webView.setWebviewInteraction(true);
            webviewContainer.setFocusable(false);
            webviewContainer.setClickable(false);
            leftControlZone.setVisibility(View.GONE);
            rightControlZone.setVisibility(View.GONE);
        }
        setupIframeWebChromeClient();
        loadIframePlayerHtml(!useCustomControls, goodCitizen, "");

        nativePlayerController = NativePlaybackService.obtainMainController(
                this,
                defaultPreferences,
                new NativeExoPlayerController.NativePlayerListener() {
                    @Override
                    public void onStateChanged(boolean playing, boolean buffering, boolean ended) {
                        if (!isNativeModeActive) return;
                        Log.d("MainActivity", "Native onStateChanged videoId=" + currentVideoId
                                + " playing=" + playing
                                + " buffering=" + buffering
                                + " ended=" + ended
                                + " playerViewVis=" + (exoPlayerView != null ? exoPlayerView.getVisibility() : -1)
                                + " playerViewSize=" + (exoPlayerView != null ? (exoPlayerView.getWidth() + "x" + exoPlayerView.getHeight()) : "null"));
                        runOnUiThread(() -> {
                            updatePlayPauseUi(playing);
                            if (nativeLoadingIndicator != null) {
                                nativeLoadingIndicator.setVisibility(buffering ? View.VISIBLE : View.GONE);
                            }
                            boolean inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode();
                            if (playing && !inPip
                                    && shouldUseCustomOverlayControls()
                                    && bottomSheetBehavior != null
                                    && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
                                showControls();
                            }
                        });
                    }

                    @Override
                    public void onProgress(long positionMs, long durationMs, int bufferedPercent) {
                        if (!isNativeModeActive) return;
                        currentSecond = positionMs / 1000.0;
                        totalDuration = durationMs / 1000.0;
                        runOnUiThread(() -> {
                            if (totalDuration > 0) {
                                seekBar.setMax(1000);
                                int progress = (int) ((currentSecond / totalDuration) * 1000);
                                seekBar.setProgress(progress);
                                seekBar.setSecondaryProgress(bufferedPercent * 10);
                                if (miniPlayerProgress != null) {
                                    miniPlayerProgress.setProgressCompat(progress, false);
                                }
                                currentTimeText.setText(formatTime(currentSecond));
                                totalTimeText.setText(formatTime(totalDuration));
                            }
                            updateCurrentChapterPill(positionMs);
                        });
                    }

                    @Override
                    public void onActiveFormatsChanged(StreamFormat videoFormat, StreamFormat audioFormat) {
                        if (videoFormat != null) {
                            Log.d("MainActivity", "Native video format: " + videoFormat.getVideoDisplayLabel());
                        }
                        if (audioFormat != null) {
                            Log.d("MainActivity", "Native audio format: " + audioFormat.getAudioDisplayLabel());
                        }
                        runOnUiThread(() -> {
                            updateMiniPlayerMetadata();
                            updatePortraitDeckStatus();
                            updateCaptionButtonState();
                        });
                    }

                    @Override
                    public void onPlayerError(String message) {
                        if (!isNativeModeActive) return;
                        Log.e("MainActivity", "Native onPlayerError videoId=" + currentVideoId + " message=" + message);
                        runOnUiThread(() -> {
                            if (nativeLoadingIndicator != null) {
                                nativeLoadingIndicator.setVisibility(View.GONE);
                            }
                            Toast.makeText(MainActivity.this, "ExoPlayer error: " + message, Toast.LENGTH_LONG).show();
                        });
                    }
                }
        );
        nativePlayerController.setAllowAudioOnly(true);
        nativePlayerController.setMediaSessionEnabled(true);
        isStatsOverlayVisible = defaultPreferences.getBoolean(NativeExoPlayerController.PREF_NATIVE_STATS_ENABLED, false);
        nativePlayerController.setReactiveRefreshHandler((videoId, resumePosMs, playWhenReady) ->
                PlayerStreamFetcher.refreshStreamsReactively(
                        MainActivity.this, innerTubeApiKey, innerTubeContext, videoId,
                        new PlayerStreamFetcher.StreamFetchCallback() {
                            @Override
                            public void onSuccess(PlayerStreamFetcher.StreamFetchResult result) {
                                runOnUiThread(() -> {
                                    if (!isNativeModeActive || !videoId.equals(currentVideoId) || nativePlayerController == null) {
                                        return;
                                    }
                                    nativePlayerController.loadStream(result, resumePosMs, playWhenReady);
                                });
                            }

                            @Override
                            public void onError(Exception error) {
                                runOnUiThread(() -> {
                                    if (!isNativeModeActive || !videoId.equals(currentVideoId)) return;
                                    if (nativeLoadingIndicator != null) {
                                        nativeLoadingIndicator.setVisibility(View.GONE);
                                    }
                                    Toast.makeText(MainActivity.this, "Stream expired & refresh failed", Toast.LENGTH_LONG).show();
                                });
                            }
                        }
                )
        );
        nativePlayerController.setExtrasListener(new NativeExoPlayerController.ExtrasListener() {
            @Override
            public void onStatsUpdated(@NonNull PlayerStats stats) {
                if (!isNativeModeActive || !isStatsOverlayVisible || nativeStatsOverlay == null) return;
                runOnUiThread(() -> {
                    if (nativeStatsOverlay != null && isNativeModeActive && isStatsOverlayVisible) {
                        nativeStatsOverlay.setText(stats.formatOverlayText());
                    }
                });
            }

            @Override
            public void onSleepTimerTriggered() {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Sleep timer paused playback", Toast.LENGTH_SHORT).show());
            }
        });
        nativePlayerController.attachPlayerView(exoPlayerView);
    }

    private void setupButton() {
        playPauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlayPause();
            }
        });
        closePlayerBtn.setOnClickListener(v -> minimizeToMiniPlayer());
        if (goodCitizenCollapseBtn != null) {
            goodCitizenCollapseBtn.setOnClickListener(v -> minimizeToMiniPlayer());
        }
        if (miniPlayerPlayPauseBtn != null) {
            miniPlayerPlayPauseBtn.setOnClickListener(v -> togglePlayPause());
        }
        if (miniPlayerCloseBtn != null) {
            miniPlayerCloseBtn.setOnClickListener(v -> dismissMiniPlayer());
        }
        if (miniPlayerCard != null) {
            MiniPlayerTouchHelper.attach(miniPlayerCard, bottomSheetLayout, new MiniPlayerTouchHelper.Host() {
                @Override
                public boolean isCollapsed() {
                    return bottomSheetBehavior != null
                            && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED;
                }

                @Override
                public void onExpand() {
                    expandMiniPlayer();
                }

                @Override
                public void computeDragBounds(@NonNull android.graphics.RectF outBounds) {
                    computeFloatingDragBounds(outBounds);
                }

                @Override
                public void onFloatingTranslationChanged(float tx, float ty) {
                    floatingMiniOffsetX = tx;
                    floatingMiniOffsetY = ty;
                }
            });
        }



        settingsBtn.setOnClickListener(v -> showPlayerSettingsDialog());
        if (fullscreenBtn != null) {
            fullscreenBtn.setOnClickListener(v -> toggleFullscreenOrientation());
        }
        if (lockUiBtn != null) {
            lockUiBtn.setOnClickListener(v -> setPlayerControlsLocked(true));
        }
        if (unlockPill != null) {
            unlockPill.setOnClickListener(v -> {
                setPlayerControlsLocked(false);
                showControls();
            });
        }
        setupPortraitDeckControls();
        updateFullscreenButton();
        applyVideoResizeMode();

        muteBtn.setOnClickListener(v -> toggleMute());
        if (captionBtn != null) {
            captionBtn.setOnClickListener(v -> {
                if (isNativeModeActive && nativePlayerController != null) {
                    NerdyPlayerDialogs.showCaptionsPicker(MainActivity.this, nativePlayerController);
                }
                restartAutoHideTimer();
            });
        }
        if (chapterPillCard != null) {
            chapterPillCard.setOnClickListener(v -> {
                if (activeChapters.isEmpty()) return;
                long posMs = isNativeModeActive && nativePlayerController != null
                        ? nativePlayerController.getCurrentPositionMs()
                        : (long) (currentSecond * 1000.0);
                NerdyPlayerDialogs.showChaptersDialog(MainActivity.this, activeChapters, posMs, chapter -> {
                    if (isNativeModeActive && nativePlayerController != null) {
                        nativePlayerController.seekTo(chapter.startMs);
                    } else if (webView != null) {
                        webView.seekTo((int) (chapter.startMs / 1000L));
                    }
                });
            });
        }
        webviewContainer.setOnClickListener(v -> {
            if (bottomSheetBehavior != null && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED) {
                expandMiniPlayer();
                return;
            }
            if (isPlayerControlsLocked) {
                showUnlockPill();
                return;
            }
            if (controls.getVisibility() == View.VISIBLE) {
                hideControls();
            } else {
                showControls();
            }
        });
        PlayerStageTouchHelper.Host stageTouchHost = new PlayerStageTouchHelper.Host() {
            @Override
            public boolean isControlsLocked() {
                return isPlayerControlsLocked;
            }

            @Override
            public void onShowUnlockPill() {
                showUnlockPill();
            }

            @Override
            public void onToggleControls() {
                if (controls.getVisibility() == View.VISIBLE) {
                    hideControls();
                } else {
                    showControls();
                }
            }

            @Override
            public void onSeekSeconds(int deltaSeconds) {
                seekBySeconds(deltaSeconds);
            }

            @Override
            public void onTempSpeedHoldStart() {
                if (isNativeModeActive && nativePlayerController != null) {
                    speedBeforeHold = nativePlayerController.getPlaybackSpeed();
                    nativePlayerController.setPlaybackSpeed(2.0f);
                } else if (webView != null) {
                    speedBeforeHold = currentPlaybackRate;
                    webView.setPlaybackRate(2.0);
                }
            }

            @Override
            public void onTempSpeedHoldEnd() {
                if (isNativeModeActive && nativePlayerController != null) {
                    nativePlayerController.setPlaybackSpeed(speedBeforeHold);
                } else if (webView != null) {
                    webView.setPlaybackRate(speedBeforeHold);
                }
            }

            @Override
            public void onShowGestureBadge(@NonNull String text) {
                if (gestureFeedbackPill != null) {
                    gestureFeedbackPill.setText(text);
                    gestureFeedbackPill.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onHideGestureBadge() {
                if (gestureFeedbackPill != null) {
                    gestureFeedbackPill.setVisibility(View.GONE);
                }
            }
        };
        PlayerStageTouchHelper.attach(this, leftControlZone, true, stageTouchHost);
        PlayerStageTouchHelper.attach(this, rightControlZone, false, stageTouchHost);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            boolean userSeeking = false;
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && totalDuration > 0) {
                    double seekTime = (progress / 1000.0) * totalDuration;
                    // You could show a preview time if you want
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                userSeeking = true;

            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                userSeeking = false;
                if (totalDuration > 0) {
                    double seekTime = (seekBar.getProgress() / 1000.0) * totalDuration;
                    if (isNativeModeActive && nativePlayerController != null) {
                        nativePlayerController.seekTo((long) (seekTime * 1000.0));
                    } else {
                        webView.seekTo((int) seekTime);
                    }
                }

            }
        });
    }


    private String formatYouTubeError(int errorCode) {
        switch (errorCode) {
            case 2:
                return "Invalid video ID or player parameter (Error 2)";
            case 5:
                return "HTML5 player playback error (Error 5)";
            case 100:
                return "Video not found or private (Error 100)";
            case 101:
            case 150:
                return "Embedded playback disabled by video owner (Error " + errorCode + ")";
            case 152:
            case 153:
                return "Player embedder/origin restriction (Error " + errorCode + ")";
            default:
                return "Playback error (Code " + errorCode + ")";
        }
    }

    private void showPlayerSettingsDialog() {
        if (isNativeModeActive && nativePlayerController != null) {
            showNativePlayerSettingsDialog();
            return;
        }
        String speedText = currentPlaybackRate == 1.0f ? "Normal (1.0x)" : currentPlaybackRate + "x";
        String[] options = {
                "Quality (" + formatQualityLabel(currentQuality) + ")",
                "Playback Speed (" + speedText + ")"
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle("Player Settings")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        webView.requestAvailableQualities();
                    } else {
                        showSpeedDialog();
                    }
                })
                .show();
    }

    private void showNativePlayerSettingsDialog() {
        if (nativePlayerController == null) return;
        NerdyPlayerDialogs.showSettingsMenu(
                this,
                nativePlayerController,
                defaultPreferences,
                new NerdyPlayerDialogs.HostCallbacks() {
                    @Override
                    public void onSpeedSelected(float speed) {
                        currentPlaybackRate = speed;
                        updatePortraitDeckStatus();
                    }

                    @Override
                    public void onStatsVisibilityToggled(boolean enabled) {
                        isStatsOverlayVisible = enabled;
                        updateStatsOverlayVisibility();
                    }

                    @Override
                    public boolean isStatsOverlayEnabled() {
                        return isStatsOverlayVisible;
                    }

                    @Override
                    public boolean includeLongFormExtras() {
                        return true;
                    }
                }
        );
    }

    private void updateStatsOverlayVisibility() {
        if (nativeStatsOverlay == null) return;
        boolean show = isNativeModeActive && isStatsOverlayVisible;
        nativeStatsOverlay.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && nativePlayerController != null) {
            nativeStatsOverlay.setText(nativePlayerController.buildStatsSnapshot(0).formatOverlayText());
        }
    }

    private void updateCaptionButtonState() {
        if (captionBtn == null) return;
        boolean hasCaptions = isNativeModeActive
                && nativePlayerController != null
                && !nativePlayerController.getAvailableCaptionTracks().isEmpty();
        captionBtn.setVisibility(hasCaptions ? View.VISIBLE : View.GONE);
        if (hasCaptions) {
            boolean active = nativePlayerController.getActiveCaptionTrack() != null;
            captionBtn.setAlpha(active ? 1.0f : 0.7f);
        }
    }

    private void updateCurrentChapterPill(long positionMs) {
        if (chapterPillCard == null || chapterPillLabel == null || activeChapters.isEmpty()) return;
        int idx = ChapterParser.findCurrentChapterIndex(activeChapters, positionMs);
        if (idx < 0) idx = 0;
        if (idx == lastChapterIdx) return;
        lastChapterIdx = idx;
        ChapterItem cur = activeChapters.get(idx);
        chapterPillLabel.setText("Ch " + (idx + 1) + "/" + activeChapters.size()
                + " • " + cur.formattedTime + " " + cur.title);
    }

    private void showSpeedDialog() {
        if (isNativeModeActive && nativePlayerController != null) {
            NerdyPlayerDialogs.showSpeedPicker(this, nativePlayerController, new NerdyPlayerDialogs.HostCallbacks() {
                @Override
                public void onSpeedSelected(float speed) {
                    currentPlaybackRate = speed;
                    updatePortraitDeckStatus();
                }

                @Override
                public void onStatsVisibilityToggled(boolean enabled) {
                    isStatsOverlayVisible = enabled;
                    updateStatsOverlayVisibility();
                }
            });
            return;
        }
        final double[] rates = {0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0};
        final String[] labels = {"0.25x", "0.5x", "0.75x", "Normal (1.0x)", "1.25x", "1.5x", "1.75x", "2.0x"};
        int checkedItem = 3;
        for (int i = 0; i < rates.length; i++) {
            if (Math.abs(rates[i] - currentPlaybackRate) < 0.01) {
                checkedItem = i;
                break;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Playback Speed")
                .setSingleChoiceItems(labels, checkedItem, (dialog, which) -> {
                    double rate = rates[which];
                    currentPlaybackRate = (float) rate;
                    webView.setPlaybackRate(rate);
                    updatePortraitDeckStatus();
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void showQualityDialog() {
        if (availableQualities == null || availableQualities.isEmpty()) {
            return;
        }
        int checkedItem = availableQualities.size() - 1;
        if (!currentQuality.isEmpty()) {
            int index = availableQualities.indexOf(currentQuality);
            if (index >= 0) checkedItem = index;
        }
        if (Objects.equals(currentQuality, "auto")) {
            int autoIdx = availableQualities.indexOf("auto");
            checkedItem = autoIdx >= 0 ? autoIdx : availableQualities.size() - 1;
        }

        String[] displayLabels = new String[availableQualities.size()];
        for (int i = 0; i < availableQualities.size(); i++) {
            displayLabels[i] = formatQualityLabel(availableQualities.get(i));
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Select Quality")
                .setSingleChoiceItems(
                        displayLabels,
                        checkedItem,
                        (dialog, which) -> {
                            String selectedQuality = availableQualities.get(which).trim();
                            currentQuality = selectedQuality;
                            runOnUiThread(() -> webView.setPlaybackQuality(selectedQuality));
                            dialog.dismiss();
                        })
                .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private String formatQualityLabel(String quality) {
        if (quality == null) return "Auto";
        switch (quality.trim().toLowerCase()) {
            case "highres": return "Highres (4K+)";
            case "hd2160": return "2160p (4K)";
            case "hd1440": return "1440p";
            case "hd1080": return "1080p";
            case "hd720": return "720p";
            case "large": return "480p";
            case "medium": return "360p";
            case "small": return "240p";
            case "tiny": return "144p";
            case "auto": return "Auto";
            default: return quality;
        }
    }




    private void applyWindowInsets() {
        View mainView = findViewById(R.id.main);
        View statusBarScrim = findViewById(R.id.status_bar_scrim);
        View descSection = findViewById(R.id.description_section);
        final int descPad = dpToPx(16);
        final int scrimFadePx = dpToPx(14);
        if (statusBarScrim != null) {
            int bgColor = resolveThemeBackgroundColor();
            int topAlpha = androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, 220);
            int midAlpha = androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, 140);
            statusBarScrim.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{topAlpha, midAlpha, android.graphics.Color.TRANSPARENT}
            ));
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(mainView, (v, insets) -> {
            androidx.core.graphics.Insets systemBars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars());
            androidx.core.graphics.Insets cutout = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            cutoutLeftPx = cutout.left;
            cutoutTopPx = cutout.top;
            cutoutRightPx = cutout.right;
            cutoutBottomPx = cutout.bottom;
            v.setPadding(systemBars.left, 0, systemBars.right, 0);
            statusBarTopPx = systemBars.top;
            if (statusBarScrim != null) {
                ViewGroup.LayoutParams scrimLp = statusBarScrim.getLayoutParams();
                scrimLp.height = systemBars.top + scrimFadePx;
                statusBarScrim.setLayoutParams(scrimLp);
            }
            if (searchBarContainer != null) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) searchBarContainer.getLayoutParams();
                int baseMargin = dpToPx(4);
                lp.topMargin = baseMargin + systemBars.top;
                searchBarContainer.setLayoutParams(lp);
            }
            if (searchOverlay != null) {
                searchOverlay.setPadding(0, systemBars.top, 0, 0);
            }
            if (searchSuggestionsRecycler != null) {
                androidx.core.graphics.Insets imeInsets = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime());
                searchSuggestionsRecycler.setPadding(0, 0, 0, Math.max(systemBars.bottom, imeInsets.bottom) + dpToPx(16));
            }
            navBarBottomPx = systemBars.bottom;
            if (bottomNav != null && bottomNav.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) bottomNav.getLayoutParams();
                lp.bottomMargin = dpToPx(6) + systemBars.bottom;
                bottomNav.setLayoutParams(lp);
            }
            int bottomNavH = getBottomNavOccupiedHeight();
            int listBottomPad = Math.max(systemBars.bottom, bottomNavH);
            if (videoRecyclerView != null) {
                videoRecyclerView.setPadding(
                        videoRecyclerView.getPaddingLeft(),
                        0,
                        videoRecyclerView.getPaddingRight(),
                        listBottomPad);
            }
            if (searchRecyclerView != null) {
                searchRecyclerView.setPadding(0, 0, 0, listBottomPad);
            }
            if (descSection != null) {
                descSection.setPadding(descPad, descPad, descPad, descPad + systemBars.bottom);
            }
            if (bottomSheetBehavior != null) {
                bottomSheetBehavior.setPeekHeight(computeMiniPlayerPeekHeight());
                adjustWebViewContainerLayout(bottomSheetBehavior.getState());
            }
            applyPlayerControlsSafeInsets();
            return insets;
        });
    }

    private void slideUpBottomNav() {
        if (bottomNav == null) return;
        ViewGroup.LayoutParams lp = bottomNav.getLayoutParams();
        if (lp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            androidx.coordinatorlayout.widget.CoordinatorLayout.Behavior<?> behavior =
                    ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) lp).getBehavior();
            if (behavior instanceof com.google.android.material.behavior.HideBottomViewOnScrollBehavior) {
                @SuppressWarnings("unchecked")
                com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View> hideBehavior =
                        (com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View>) behavior;
                hideBehavior.slideUp(bottomNav);
            }
        }
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private int resolveThemeBackgroundColor() {
        if (cachedThemeBackgroundColor == null) {
            android.util.TypedValue tv = new android.util.TypedValue();
            if (!getTheme().resolveAttribute(com.google.android.material.R.attr.colorSurface, tv, true)) {
                getTheme().resolveAttribute(android.R.attr.colorBackground, tv, true);
            }
            cachedThemeBackgroundColor = tv.data;
        }
        return cachedThemeBackgroundColor;
    }

    private int computeMiniPlayerWidthPx() {
        return dpToPx(MINI_PLAYER_WIDTH_DP);
    }

    private int computeMiniPlayerHeightPx() {
        return dpToPx(MINI_PLAYER_HEIGHT_DP);
    }

    private void syncMiniPlayerCardSize() {
        if (miniPlayerCard == null) return;
        int miniW = computeMiniPlayerWidthPx();
        int miniH = computeMiniPlayerHeightPx();
        ViewGroup.LayoutParams lp = miniPlayerCard.getLayoutParams();
        if (lp != null && (lp.width != miniW || lp.height != miniH)) {
            lp.width = miniW;
            lp.height = miniH;
            miniPlayerCard.setLayoutParams(lp);
        }
        if (bottomSheetBehavior != null) {
            int peekH = computeMiniPlayerPeekHeight();
            if (bottomSheetBehavior.getPeekHeight() != peekH) {
                bottomSheetBehavior.setPeekHeight(peekH);
            }
        }
    }

    private void selectNavTab(int id, boolean animate) {
        if (id == R.id.nav_shorts) {
            List<MediaItem> merged = collectMergedReels(allFeedItems);
            if (!merged.isEmpty()) {
                launchQuickWatch(merged, 0, true);
                return;
            }
        }
        if (id != R.id.nav_home && id != R.id.nav_shorts && id != R.id.nav_library && id != R.id.nav_more) {
            id = R.id.nav_home;
        }
        activeNavTabId = id;
        boolean showShorts = id == R.id.nav_shorts;
        boolean showMore = id == R.id.nav_more;
        boolean showLibrary = id == R.id.nav_library;
        updateFeedContainersVisibility();
        if (shortsEmptyContainer != null) {
            shortsEmptyContainer.setVisibility(showShorts ? View.VISIBLE : View.GONE);
        }
        if (libraryContainer != null) {
            libraryContainer.setVisibility(showLibrary ? View.VISIBLE : View.GONE);
        }
        if (moreContainer != null) {
            moreContainer.setVisibility(showMore ? View.VISIBLE : View.GONE);
        }
        if (showLibrary) {
            refreshLibraryOverview();
        }
        updateFloatingNavSelection(id, animate);
        updateFeedFilterVisibility();
        updateToolbarSearchState();
        updateBackCallback();
        if (appBarLayout != null) appBarLayout.setExpanded(true, false);
        slideUpBottomNav();
    }

    private void updateFloatingNavSelection(int activeTabId, boolean animate) {
        if (navTabs == null || navIcons == null || navLabels == null) return;
        if (floatingNavPill != null) {
            androidx.transition.TransitionManager.endTransitions(floatingNavPill);
            if (animate && floatingNavPill.isLaidOut()) {
                androidx.transition.ChangeBounds transition = new androidx.transition.ChangeBounds();
                transition.setDuration(170);
                transition.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
                androidx.transition.TransitionManager.beginDelayedTransition(floatingNavPill, transition);
            }
        }
        int activeTextColor = com.google.android.material.color.MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSecondaryContainer, android.graphics.Color.BLACK);
        int inactiveTextColor = com.google.android.material.color.MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurfaceVariant, android.graphics.Color.GRAY);
        for (int i = 0; i < navTabs.length; i++) {
            boolean isActive = (navTabIds[i] == activeTabId);
            if (navTabs[i] != null) {
                navTabs[i].setBackgroundResource(isActive
                        ? R.drawable.bg_floating_nav_item_active
                        : R.drawable.bg_floating_nav_item_ripple);
                navTabs[i].setSelected(isActive);
            }
            if (navIcons[i] != null) {
                navIcons[i].animate().cancel();
                navIcons[i].setAlpha(1f);
                navIcons[i].setVisibility(isActive ? View.VISIBLE : View.GONE);
            }
            if (navLabels[i] != null) {
                navLabels[i].setTextColor(isActive ? activeTextColor : inactiveTextColor);
            }
        }
    }

    private int getBottomNavOccupiedHeight() {
        if (bottomNav == null || bottomNav.getVisibility() != View.VISIBLE || bottomNav.getHeight() <= 0) {
            return Math.max(navBarBottomPx, cutoutBottomPx);
        }
        int bottomMargin = 0;
        if (bottomNav.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            bottomMargin = ((ViewGroup.MarginLayoutParams) bottomNav.getLayoutParams()).bottomMargin;
        }
        return bottomNav.getHeight() + bottomMargin;
    }

    private int computeMiniPlayerPeekHeight() {
        int bottomNavH = getBottomNavOccupiedHeight();
        return computeMiniPlayerHeightPx() + dpToPx(MINI_PLAYER_BOTTOM_GAP_DP) + bottomNavH;
    }

    private void resetFloatingMiniPlayerPosition() {
        floatingMiniOffsetX = 0f;
        floatingMiniOffsetY = 0f;
        if (bottomSheetLayout != null) {
            bottomSheetLayout.animate().cancel();
            bottomSheetLayout.setTranslationX(0f);
            bottomSheetLayout.setTranslationY(0f);
        }
    }

    private int computeMiniPlayerAnchorLeft(int containerW, int miniW) {
        View mainView = mainRootView != null ? mainRootView : findViewById(R.id.main);
        int padRight = mainView != null ? mainView.getPaddingRight() : 0;
        int extraCutoutRight = Math.max(0, cutoutRightPx - padRight);
        int marginH = dpToPx(MINI_PLAYER_MARGIN_END_DP);
        return Math.max(marginH, containerW - miniW - marginH - extraCutoutRight);
    }

    private void computeFloatingDragBounds(@NonNull android.graphics.RectF outBounds) {
        View mainView = mainRootView != null ? mainRootView : findViewById(R.id.main);
        int containerW = (mainView != null && mainView.getWidth() > 0)
                ? mainView.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        int containerH = (mainView != null && mainView.getHeight() > 0)
                ? mainView.getHeight()
                : getResources().getDisplayMetrics().heightPixels;
        int miniW = computeMiniPlayerWidthPx();
        int miniH = computeMiniPlayerHeightPx();
        int marginH = dpToPx(MINI_PLAYER_MARGIN_END_DP);
        int padLeft = mainView != null ? mainView.getPaddingLeft() : 0;
        int padRight = mainView != null ? mainView.getPaddingRight() : 0;
        int extraCutoutLeft = Math.max(0, cutoutLeftPx - padLeft);
        int extraCutoutRight = Math.max(0, cutoutRightPx - padRight);

        int anchorX = computeMiniPlayerAnchorLeft(containerW, miniW);
        int peekHeight = computeMiniPlayerPeekHeight();
        int anchorY = containerH - peekHeight;

        float minScreenX = marginH + extraCutoutLeft;
        float maxScreenX = Math.max(minScreenX, containerW - miniW - marginH - extraCutoutRight);
        float minScreenY = Math.max(statusBarTopPx, cutoutTopPx) + dpToPx(8);
        float maxScreenY = Math.max(minScreenY, Math.min(anchorY, containerH - miniH - dpToPx(8)));

        outBounds.set(minScreenX - anchorX, minScreenY - anchorY, maxScreenX - anchorX, maxScreenY - anchorY);
    }

    private void minimizeToMiniPlayer() {
        hideControls();
        setPlayerControlsLocked(false);
        resetFloatingMiniPlayerPosition();
        if (bottomSheetBehavior != null) {
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
        applyVideoResizeMode();
    }

    private void expandMiniPlayer() {
        if (bottomSheetBehavior != null) {
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        }
    }

    private void dismissMiniPlayer() {
        keepAudioInBackgroundFromPip = false;
        restoreVideoAfterPipBackground = false;
        wasCollapsedBeforePip = false;
        isLandscapeZoomed = false;
        applyVideoResizeMode();
        NativePlaybackService.clearMainSessionState();
        stopIframeMediaSession();
        currentVideoId = "";
        currentVideoTitle = "";
        currentChannelName = "";
        currentVideoThumbnailUrl = "";
        currentVideoDetails = null;
        currentVideoDetailsComplete = false;
        isOfflinePlayback = false;
        currentOfflineQualityLabel = "";
        activePlaybackPipe = null;
        activePipeRequest = null;
        updateOfflineButtonsVisibility(false);
        if (isNativeModeActive && nativePlayerController != null) {
            nativePlayerController.stopAndClear();
            if (nativeLoadingIndicator != null) {
                nativeLoadingIndicator.setVisibility(View.GONE);
            }
        } else if (webView != null) {
            webView.pauseVideo();
        }
        if (nativeStatsOverlay != null) nativeStatsOverlay.setVisibility(View.GONE);
        if (gestureFeedbackPill != null) gestureFeedbackPill.setVisibility(View.GONE);
        if (captionBtn != null) captionBtn.setVisibility(View.GONE);
        if (chapterPillCard != null) chapterPillCard.setVisibility(View.GONE);
        activeChapters = java.util.Collections.emptyList();
        lastChapterIdx = -1;
        resetWindowBrightnessOverride();
        exitIframeCustomFullscreen();
        setPlayerControlsLocked(false);
        updatePlayPauseUi(false);
        resetFloatingMiniPlayerPosition();
        bottomSheetLayout.setVisibility(View.GONE);
        if (isLandscapeMode()) {
            exitLandscapeFullscreen();
        } else {
            clearOrientationOverride();
        }
        SystemUiUtils.setSystemBarsVisible(this, true);
    }

    private void resetWindowBrightnessOverride() {
        android.view.Window window = getWindow();
        if (window != null) {
            android.view.WindowManager.LayoutParams lp = window.getAttributes();
            if (lp.screenBrightness >= 0f) {
                lp.screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
                window.setAttributes(lp);
            }
        }
    }

    private void updateMiniPlayerMetadata() {
        // Floating mini-player intentionally shows only the video plus top Play/Pause & Close actions.
    }

    private void configureBottomSheet(Bundle savedInstanceState) {
        bottomSheetLayout.setVisibility(View.GONE);
        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheetLayout);
        if (bottomSheetBehavior instanceof com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior) {
            com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?> miniBehavior =
                    (com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?>) bottomSheetBehavior;
            miniBehavior.setTouchTargetView(miniPlayerCard != null ? miniPlayerCard : webviewContainer);
            miniBehavior.setFullscreenSwipeTargetView(findViewById(R.id.player_stage_container));
            miniBehavior.setLandscapeFullscreenMode(isLandscapeMode());
            miniBehavior.setPassThroughExpandedTarget(isGoodCitizenModeActive());
            miniBehavior.setOnSwipeUpListener(this::enterLandscapeFullscreen);
            miniBehavior.setOnSwipeDownLandscapeListener(this::exitLandscapeFullscreen);
            miniBehavior.setOnPinchZoomListener(this::setResizeZoomed);
        }
        bottomSheetBehavior.setDraggable(!isPlayerControlsLocked && !isLandscapeMode());
        bottomSheetBehavior.setPeekHeight(computeMiniPlayerPeekHeight());
        if (bottomNav != null) {
            bottomNav.post(() -> {
                if (bottomSheetBehavior != null) {
                    bottomSheetBehavior.setPeekHeight(computeMiniPlayerPeekHeight());
                }
            });
        }

        bottomSheetBehavior.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            @Override
            public void onStateChanged(@NonNull View bottomSheet, int newState) {
                updateBackCallback();
                boolean sliding = newState == BottomSheetBehavior.STATE_DRAGGING
                        || newState == BottomSheetBehavior.STATE_SETTLING;
                setSlideHardwareLayersEnabled(sliding);

                if (newState == BottomSheetBehavior.STATE_COLLAPSED) {
                    if (isPlayerControlsLocked) {
                        setPlayerControlsLocked(false);
                    }
                    hideControls();
                    if (goodCitizenCollapseBtn != null) {
                        goodCitizenCollapseBtn.setVisibility(View.GONE);
                    }
                    applyVideoResizeMode();
                    applySlideState(0f);
                    SystemUiUtils.setSystemBarsVisible(MainActivity.this, true);
                } else if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    resetFloatingMiniPlayerPosition();
                    applyVideoResizeMode();
                    applySlideState(1f);
                    SystemUiUtils.setSystemBarsVisible(MainActivity.this, !isLandscapeMode());
                    webView.setOnTouchListener(null);
                    restoreVideoAfterPipIfExpanded();
                    if (shouldUseCustomOverlayControls() && controls != null) {
                        controls.setAlpha(1f);
                    }
                    updateGoodCitizenCollapseVisibility();
                }
            }

            @Override
            public void onSlide(@NonNull View bottomSheet, float slideOffset) {
                applySlideState(Math.max(0f, Math.min(1f, slideOffset)));
            }
        });

        if (getIntent().getExtras() == null) {
            bottomSheetLayout.post(() ->
                    bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED));
        }

        if (savedInstanceState != null) {
            int savedState = savedInstanceState.getInt(
                    "BOTTOM_SHEET_STATE", BottomSheetBehavior.STATE_COLLAPSED);
            bottomSheetLayout.post(() -> {
                if (bottomSheetLayout.getVisibility() == View.VISIBLE) {
                    bottomSheetBehavior.setState(savedState);
                } else {
                    bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                }
            });
        }
    }

    private void adjustWebViewContainerLayout(int newState) {
        boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int targetHeight = isLandscape ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;

        View stageContainer = findViewById(R.id.player_stage_container);
        if (stageContainer != null && stageContainer.getLayoutParams() instanceof android.widget.LinearLayout.LayoutParams) {
            android.widget.LinearLayout.LayoutParams stageLp =
                    (android.widget.LinearLayout.LayoutParams) stageContainer.getLayoutParams();
            if (stageLp.width != ViewGroup.LayoutParams.MATCH_PARENT || stageLp.height != targetHeight) {
                stageLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                stageLp.height = targetHeight;
                stageContainer.setLayoutParams(stageLp);
            }
        }

        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) webviewContainer.getLayoutParams();
        if (params.width != ViewGroup.LayoutParams.MATCH_PARENT || params.height != targetHeight) {
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = targetHeight;
            params.setMargins(0, 0, 0, 0);
            webviewContainer.setLayoutParams(params);
        }

        bottomSheetLayout.setPadding(0, 0, 0, 0);
        View mainView = findViewById(R.id.main);
        int fullHeight = mainView != null ? mainView.getHeight() : 0;
        if (fullHeight > 0 && bottomSheetLayout.getMinimumHeight() != fullHeight) {
            bottomSheetLayout.setMinimumHeight(fullHeight);
        }

        syncMiniPlayerCardSize();
        applySlideState(newState == BottomSheetBehavior.STATE_COLLAPSED ? 0f : 1f);
    }

    private void setSlideHardwareLayersEnabled(boolean enabled) {
        int layerType = enabled ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE;
        if (descSection != null && descSection.getLayerType() != layerType) {
            descSection.setLayerType(layerType, null);
        }
        if (miniPlayerCard != null && miniPlayerCard.getLayerType() != layerType) {
            miniPlayerCard.setLayerType(layerType, null);
        }
    }

    private void applySlideState(float t) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode()) {
            applyPipViewportLayout();
            return;
        }
        View desc = descSection != null ? descSection : findViewById(R.id.description_section);
        View sheetLl = bottomSheetLl != null ? bottomSheetLl : findViewById(R.id.bottom_sheet_ll);
        View mainView = mainRootView != null ? mainRootView : findViewById(R.id.main);
        boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        int containerW = (mainView != null && mainView.getWidth() > 0)
                ? mainView.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        int maxW = webviewContainer.getWidth() > 0 ? webviewContainer.getWidth() : containerW;
        int maxH = webviewContainer.getHeight();
        if (maxH <= 0) {
            maxH = isLandscape
                    ? ((mainView != null && mainView.getHeight() > 0)
                            ? mainView.getHeight()
                            : getResources().getDisplayMetrics().heightPixels)
                    : Math.round(maxW * 9f / 16f);
        }

        int miniW = computeMiniPlayerWidthPx();
        int miniH = computeMiniPlayerHeightPx();
        int targetMiniLeft = computeMiniPlayerAnchorLeft(containerW, miniW);

        float targetScale = Math.min(
                1f,
                Math.max((float) miniW / Math.max(1, maxW), (float) miniH / Math.max(1, maxH))
        );
        float scale = targetScale + (1f - targetScale) * t;
        float targetCropX = Math.max(0f, (maxW - (miniW / targetScale)) / 2f);
        float targetCropY = Math.max(0f, (maxH - (miniH / targetScale)) / 2f);
        int cropX = Math.round(targetCropX * (1f - t));
        int cropY = Math.round(targetCropY * (1f - t));

        float desiredLeft = targetMiniLeft * (1f - t);
        webviewContainer.setPivotX(0f);
        webviewContainer.setPivotY(0f);
        webviewContainer.setScaleX(scale);
        webviewContainer.setScaleY(scale);
        webviewContainer.setTranslationX(desiredLeft - (cropX * scale));
        webviewContainer.setTranslationY(-(cropY * scale));

        if (t < 0.99f && webView != null && (webView.getScaleX() != 1f || webView.getScaleY() != 1f)) {
            webView.setScaleX(1f);
            webView.setScaleY(1f);
        }

        if (t < 0.99f) {
            float cornerPx = dpToPx(12) * (1f - t) / Math.max(0.1f, scale);
            if (miniPlayerOutlineProvider == null) {
                miniPlayerOutlineProvider = new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, android.graphics.Outline outline) {
                        float r = Math.max(0f, currentClipCornerPx);
                        int left = Math.max(0, Math.min(view.getWidth() / 2, currentClipCropX));
                        int top = Math.max(0, Math.min(view.getHeight() / 2, currentClipCropY));
                        int right = Math.max(left + 1, view.getWidth() - left);
                        int bottom = Math.max(top + 1, view.getHeight() - top);
                        outline.setRoundRect(left, top, right, bottom, r);
                    }
                };
            }
            if (webviewContainer.getOutlineProvider() != miniPlayerOutlineProvider) {
                webviewContainer.setOutlineProvider(miniPlayerOutlineProvider);
            }
            if (!webviewContainer.getClipToOutline()) {
                webviewContainer.setClipToOutline(true);
            }
            if (Math.abs(cornerPx - currentClipCornerPx) >= 1.0f
                    || cropX != currentClipCropX
                    || cropY != currentClipCropY) {
                currentClipCornerPx = cornerPx;
                currentClipCropX = cropX;
                currentClipCropY = cropY;
                webviewContainer.invalidateOutline();
            }
        } else {
            currentClipCornerPx = 0f;
            currentClipCropX = 0;
            currentClipCropY = 0;
            if (webviewContainer.getClipToOutline()) {
                webviewContainer.setClipToOutline(false);
            }
        }

        if (bottomSheetLayout != null && bottomSheetBehavior != null) {
            int state = bottomSheetBehavior.getState();
            if (state == BottomSheetBehavior.STATE_SETTLING
                    || state == BottomSheetBehavior.STATE_EXPANDED
                    || t > 0f) {
                bottomSheetLayout.setTranslationX(floatingMiniOffsetX * (1f - t));
                bottomSheetLayout.setTranslationY(floatingMiniOffsetY * (1f - t));
            }
        }

        if (miniPlayerCard != null) {
            // INVISIBLE instead of GONE avoids CoordinatorLayout requestLayout() mid-slide
            int targetVis = t >= 0.45f ? View.INVISIBLE : View.VISIBLE;
            if (miniPlayerCard.getVisibility() != targetVis) {
                miniPlayerCard.setVisibility(targetVis);
            }
            miniPlayerCard.setTranslationX(targetMiniLeft);
            miniPlayerCard.setAlpha(Math.max(0f, Math.min(1f, 1f - (t / 0.35f))));
            boolean interactive = t < 0.12f;
            miniPlayerCard.setClickable(interactive);
            if (miniPlayerPlayPauseBtn != null) miniPlayerPlayPauseBtn.setClickable(interactive);
            if (miniPlayerCloseBtn != null) miniPlayerCloseBtn.setClickable(interactive);
        }

        if (controls != null && shouldUseCustomOverlayControls()
                && controls.getVisibility() == View.VISIBLE) {
            controls.setAlpha(t < 0.55f ? 0f : Math.min(1f, (t - 0.55f) / 0.45f));
        }
        if (goodCitizenCollapseBtn != null && goodCitizenCollapseBtn.getVisibility() == View.VISIBLE) {
            goodCitizenCollapseBtn.setAlpha(t < 0.55f ? 0f : Math.min(1f, (t - 0.55f) / 0.45f));
        }

        if (sheetLl != null) {
            sheetLl.setTranslationY(isLandscape ? 0f : statusBarTopPx * t);
        }

        int bgColor = isLandscape ? android.graphics.Color.BLACK : resolveThemeBackgroundColor();
        bottomSheetLayout.setBackgroundColor(t <= 0f
                ? android.graphics.Color.TRANSPARENT
                : androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, Math.round(255 * t)));

        if (desc != null) {
            if (isLandscape) {
                if (desc.getVisibility() != View.GONE) {
                    desc.setVisibility(View.GONE);
                }
            } else {
                int targetDescVis = t <= 0f ? View.INVISIBLE : View.VISIBLE;
                if (desc.getVisibility() != targetDescVis) {
                    desc.setVisibility(targetDescVis);
                }
                desc.setAlpha(t);
                desc.setTranslationY(maxH * (scale - 1f));
            }
        }
    }
    private void hideControls() {
        autoHideHandler.removeCallbacks(hideControlsRunnable);
        if (controls != null) {
            controls.setVisibility(View.GONE);
        }
    }
    private void showControls() {
        if (isPlayerControlsLocked) {
            showUnlockPill();
            return;
        }
        if (controls != null) {
            controls.setVisibility(View.VISIBLE);
        }
        restartAutoHideTimer();
    }
    private void restartAutoHideTimer() {
        autoHideHandler.removeCallbacks(hideControlsRunnable);
        autoHideHandler.postDelayed(hideControlsRunnable, AUTO_HIDE_DELAY_MILLIS);
    }

    private void setupPortraitDeckControls() {
        if (portraitRewindBtn != null) {
            portraitRewindBtn.setOnClickListener(v -> seekBySeconds(-10));
        }
        if (portraitPlayPauseBtn != null) {
            portraitPlayPauseBtn.setOnClickListener(v -> togglePlayPause());
        }
        if (portraitForwardBtn != null) {
            portraitForwardBtn.setOnClickListener(v -> seekBySeconds(10));
        }
        if (portraitSpeedBtn != null) {
            portraitSpeedBtn.setOnClickListener(v -> showSpeedDialog());
        }
        if (portraitQualityBtn != null) {
            portraitQualityBtn.setOnClickListener(v -> {
                if (isNativeModeActive && nativePlayerController != null) {
                    showNativePlayerSettingsDialog();
                } else if (webView != null) {
                    webView.requestAvailableQualities();
                }
            });
        }
        if (portraitMuteBtn != null) {
            portraitMuteBtn.setOnClickListener(v -> toggleMute());
        }
        if (portraitFullscreenBtn != null) {
            portraitFullscreenBtn.setOnClickListener(v -> enterLandscapeFullscreen());
        }
        if (portraitLockBtn != null) {
            portraitLockBtn.setOnClickListener(v -> setPlayerControlsLocked(!isPlayerControlsLocked));
        }
        if (portraitPipBtn != null) {
            boolean supportsPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
            portraitPipBtn.setVisibility(supportsPip ? View.VISIBLE : View.GONE);
            portraitPipBtn.setOnClickListener(v -> enterPictureInPictureSafe());
        }
        if (portraitAudioBtn != null) {
            portraitAudioBtn.setOnClickListener(v -> {
                if (!isNativeModeActive || nativePlayerController == null) return;
                boolean next = !nativePlayerController.isAudioOnlyMode();
                nativePlayerController.setAudioOnlyMode(next);
                portraitAudioBtn.setText(next ? "Video" : "Audio");
                Toast.makeText(this, next ? "Audio-only mode on" : "Video mode on", Toast.LENGTH_SHORT).show();
            });
        }
        if (portraitCaptionsBtn != null) {
            portraitCaptionsBtn.setOnClickListener(v -> {
                if (isNativeModeActive && nativePlayerController != null) {
                    NerdyPlayerDialogs.showCaptionsPicker(MainActivity.this, nativePlayerController);
                }
            });
        }
        if (portraitStatsBtn != null) {
            portraitStatsBtn.setOnClickListener(v -> {
                if (!isNativeModeActive) return;
                isStatsOverlayVisible = !isStatsOverlayVisible;
                defaultPreferences.edit()
                        .putBoolean(NativeExoPlayerController.PREF_NATIVE_STATS_ENABLED, isStatsOverlayVisible)
                        .apply();
                updateStatsOverlayVisibility();
                portraitStatsBtn.setText(isStatsOverlayVisible ? "Stats On" : "Stats");
            });
        }
        updateMuteUi(isMute);
        updatePlayPauseUi(isPlaying);
        updatePortraitDeckStatus();
    }

    private void seekBySeconds(int deltaSeconds) {
        if (isNativeModeActive && nativePlayerController != null) {
            nativePlayerController.seekBy(deltaSeconds * 1000L);
        } else if (webView != null) {
            double target = Math.max(0.0, currentSecond + deltaSeconds);
            if (totalDuration > 0) {
                target = Math.min(totalDuration, target);
            }
            webView.seekTo((int) target);
        }
    }

    private void toggleMute() {
        boolean targetMuted = !isMute;
        if (isNativeModeActive && nativePlayerController != null) {
            nativePlayerController.setMuted(targetMuted);
        } else if (webView != null) {
            if (targetMuted) {
                webView.mute();
            } else {
                webView.unMute();
            }
        }
        updateMuteUi(targetMuted);
    }

    private void updateMuteUi(boolean muted) {
        isMute = muted;
        int iconRes = muted ? R.drawable.ic_speaker_muted : R.drawable.ic_speaker;
        if (muteBtn != null) {
            muteBtn.setImageResource(iconRes);
        }
        if (portraitMuteBtn != null) {
            portraitMuteBtn.setIconResource(iconRes);
            portraitMuteBtn.setText(muted ? "Unmute" : "Mute");
        }
    }

    private void updatePlayPauseUi(boolean playing) {
        isPlaying = playing;
        int iconRes = playing ? R.drawable.ic_pause : R.drawable.ic_play;
        if (playPauseBtn != null) {
            playPauseBtn.setImageResource(iconRes);
        }
        if (miniPlayerPlayPauseBtn != null) {
            miniPlayerPlayPauseBtn.setImageResource(iconRes);
        }
        if (portraitPlayPauseBtn != null) {
            portraitPlayPauseBtn.setIconResource(iconRes);
            portraitPlayPauseBtn.setText(playing ? "Pause" : "Play");
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode()) {
            PipActionHelper.updateActions(this, playing);
        }
        if (!isNativeModeActive && iframeMediaSessionActive && iframeMediaAdapter != null) {
            iframeMediaAdapter.updateMetadata(currentVideoId, currentVideoTitle, currentChannelName, currentVideoThumbnailUrl);
            iframeMediaAdapter.updatePlaybackState(playing, false, false);
        }
    }

    private void updatePortraitDeckStatus() {
        String speedLabel = currentPlaybackRate == 1.0f ? "1.0x" : currentPlaybackRate + "x";
        String qualityLabel;
        if (isOfflinePlayback) {
            qualityLabel = !currentOfflineQualityLabel.isEmpty() ? currentOfflineQualityLabel : "Local";
        } else if (isNativeModeActive && nativePlayerController != null) {
            String q = nativePlayerController.getActiveQualitySummary();
            qualityLabel = (q != null && !q.isEmpty()) ? q : "Auto";
        } else {
            qualityLabel = formatQualityLabel(currentQuality);
        }
        if (portraitSpeedBtn != null) {
            portraitSpeedBtn.setText(speedLabel);
        }
        if (portraitQualityBtn != null) {
            boolean hideQuality = isOfflinePlayback || isGoodCitizenModeActive();
            portraitQualityBtn.setVisibility(hideQuality ? View.GONE : View.VISIBLE);
            portraitQualityBtn.setText(qualityLabel);
        }
        if (portraitPipBtn != null) {
            boolean supportsPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
            portraitPipBtn.setVisibility(supportsPip ? View.VISIBLE : View.GONE);
        }
        if (portraitDeckStatus != null) {
            String pipeTag = isOfflinePlayback ? "Offline" : (isNativeModeActive ? "ExoPlayer" : "IFrame");
            portraitDeckStatus.setText(pipeTag + " • " + qualityLabel + " • " + speedLabel);
        }
        if (portraitUtilsRow != null) {
            portraitUtilsRow.setVisibility((isNativeModeActive && !isOfflinePlayback) ? View.VISIBLE : View.GONE);
        }
        if (portraitAudioBtn != null && nativePlayerController != null) {
            portraitAudioBtn.setText(nativePlayerController.isAudioOnlyMode() ? "Video" : "Audio");
        }
        if (portraitStatsBtn != null) {
            portraitStatsBtn.setText(isStatsOverlayVisible ? "Stats On" : "Stats");
        }
    }

    private void updateOfflineButtonsVisibility(boolean offline) {
        if (offline) {
            if (captionBtn != null) captionBtn.setVisibility(View.GONE);
            if (chapterPillCard != null) chapterPillCard.setVisibility(View.GONE);
            if (nativeStatsOverlay != null) nativeStatsOverlay.setVisibility(View.GONE);
            if (settingsBtn != null) settingsBtn.setVisibility(View.GONE);
        } else {
            if (settingsBtn != null) settingsBtn.setVisibility(View.VISIBLE);
        }
        if (descSection != null) {
            View bm = descSection.findViewById(R.id.bookmark_button);
            if (bm != null) bm.setVisibility(offline ? View.GONE : View.VISIBLE);
            View likeBtn = descSection.findViewById(R.id.like_button);
            if (likeBtn != null) likeBtn.setVisibility(offline ? View.GONE : View.VISIBLE);
            View moreMenu = descSection.findViewById(R.id.player_more_menu_button);
            if (moreMenu != null) moreMenu.setVisibility(offline ? View.GONE : View.VISIBLE);
            if (offline) {
                View moreBtn = descSection.findViewById(R.id.more_button);
                if (moreBtn != null) moreBtn.setVisibility(View.GONE);
            }
        }
    }

    private void setPlayerControlsLocked(boolean locked) {
        isPlayerControlsLocked = locked;
        if (bottomSheetBehavior != null) {
            bottomSheetBehavior.setDraggable(!locked && !isLandscapeMode());
            if (bottomSheetBehavior instanceof com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior) {
                com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?> miniBehavior =
                        (com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?>) bottomSheetBehavior;
                miniBehavior.setSwipeUpEnabled(!locked);
                miniBehavior.setSwipeDownLandscapeEnabled(!locked);
                miniBehavior.setPinchEnabled(!locked);
            }
        }
        if (portraitLockBtn != null) {
            portraitLockBtn.setIconResource(locked ? R.drawable.ic_lock_open : R.drawable.ic_lock);
            portraitLockBtn.setText(locked ? "Unlock" : "Lock");
        }
        if (locked) {
            hideControls();
            if (!shouldUseCustomOverlayControls() && !isNativeModeActive) {
                leftControlZone.setVisibility(View.VISIBLE);
                rightControlZone.setVisibility(View.VISIBLE);
                if (webView != null) webView.setWebviewInteraction(false);
            }
            showUnlockPill();
        } else {
            hideUnlockPill();
            if (!shouldUseCustomOverlayControls() && !isNativeModeActive) {
                leftControlZone.setVisibility(View.GONE);
                rightControlZone.setVisibility(View.GONE);
                if (webView != null) webView.setWebviewInteraction(true);
            }
        }
        updateGoodCitizenCollapseVisibility();
    }

    private void showUnlockPill() {
        if (unlockPill == null) return;
        unlockPill.setVisibility(View.VISIBLE);
        autoHideHandler.removeCallbacks(hideUnlockPillRunnable);
        autoHideHandler.postDelayed(hideUnlockPillRunnable, UNLOCK_PILL_DELAY_MILLIS);
    }

    private void hideUnlockPill() {
        autoHideHandler.removeCallbacks(hideUnlockPillRunnable);
        if (unlockPill != null) {
            unlockPill.setVisibility(View.GONE);
        }
    }
    private void togglePlayPause() {
        if (isNativeModeActive && nativePlayerController != null) {
            if (isPlaying) {
                nativePlayerController.pause();
            } else {
                nativePlayerController.play();
            }
            return;
        }
        if (webView != null) {
            if (isPlaying) {
                webView.pauseVideo();
            } else {
                webView.playVideo();
            }
        }
    }
    private String formatTime(double seconds) {
        int totalSeconds = Math.max(0, (int) seconds);
        int hours = totalSeconds / 3600;
        int minutes = (totalSeconds % 3600) / 60;
        int secs = totalSeconds % 60;
        if (hours > 0) {
            return String.format("%d:%02d:%02d", hours, minutes, secs);
        }
        return String.format("%02d:%02d", minutes, secs);
    }


    private void playNow(String videoIdH,String channelThumbH, MediaItem video){
        String channelThumbnail ="";
        String videoId ="";
        if(videoIdH != null) {
            channelThumbnail = channelThumbH;
            videoId = videoIdH;
            currentVideoTitle = "";
            currentChannelName = "";
            currentVideoThumbnailUrl = "";
            if (defaultPreferences.getBoolean("pref_watch_history", true)) {
                HistoryManager historyManager = new HistoryManager(MainActivity.this);
                historyManager.touchWatchHistory(videoId);
            }
        } else if (video != null) {
            channelThumbnail = video.channelThumbnail;
            videoId = video.id;
            currentVideoTitle = video.title != null ? video.title : "";
            currentChannelName = video.channelName != null ? video.channelName : "";
            currentVideoThumbnailUrl = video.thumbnailUrl != null ? video.thumbnailUrl : "";
            if (defaultPreferences.getBoolean("pref_watch_history", true)) {
                HistoryManager historyManager = new HistoryManager(MainActivity.this);
                historyManager.saveWatchHistory(videoId, video.title, video.thumbnailUrl, video.channelName, video.channelThumbnail, video.duration, video.views, video.isReel);
            }
        }
        setPlayerControlsLocked(false);
        isOfflinePlayback = false;
        currentOfflineQualityLabel = "";
        updateOfflineButtonsVisibility(false);
        currentVideoId = videoId;
        currentVideoDetails = null;
        currentVideoDetailsComplete = false;
        keepAudioInBackgroundFromPip = false;
        restoreVideoAfterPipBackground = false;
        NativePlaybackService.clearPipReturnFlags();
        if (nativePlayerController != null) {
            nativePlayerController.setTransientAudioOnlyMode(false);
        }
        NativePlaybackService.updateMainSessionMetadata(
                videoId, currentVideoTitle, currentChannelName, currentVideoThumbnailUrl, null);
        activeChapters = java.util.Collections.emptyList();
        lastChapterIdx = -1;
        if (chapterPillCard != null) {
            chapterPillCard.setVisibility(View.GONE);
        }
        if (nativePlayerController != null) {
            nativePlayerController.setMediaMetadata(currentVideoTitle, currentChannelName, currentVideoThumbnailUrl);
        }
        if (miniPlayerProgress != null) {
            miniPlayerProgress.setProgressCompat(0, false);
        }
        updateMiniPlayerMetadata();
        updatePortraitDeckStatus();
        activePlaybackPipe = PipeRegistry.getPipe(defaultPreferences);
        activePipeRequest = new PipePlayRequest(
                MainActivity.this,
                videoId,
                channelThumbnail,
                video,
                innerTubeContext,
                innerTubeApiKey
        );
        activePlaybackPipe.startPlayback(activePipeRequest, pipeHost);
    }

    private void playOfflineItem(@NonNull com.anis.android.watch.offline.OfflineItem item) {
        if (!item.isPlayableOffline()) {
            Toast.makeText(this, "Video is not ready yet.", Toast.LENGTH_SHORT).show();
            return;
        }
        setPlayerControlsLocked(false);
        isOfflinePlayback = true;
        currentOfflineQualityLabel = (item.qualityLabel != null && !item.qualityLabel.isEmpty())
                ? item.qualityLabel : (item.isAudioOnly ? "Audio only" : "Saved");
        activePlaybackPipe = null;
        activePipeRequest = null;
        currentVideoId = item.videoId != null ? item.videoId : "";
        currentVideoTitle = item.title != null ? item.title : "";
        currentChannelName = item.channelName != null ? item.channelName : "";
        currentVideoThumbnailUrl = (item.localThumbnailPath != null && !item.localThumbnailPath.isEmpty()
                && new java.io.File(item.localThumbnailPath).exists())
                ? android.net.Uri.fromFile(new java.io.File(item.localThumbnailPath)).toString()
                : (item.thumbnailUrl != null ? item.thumbnailUrl : "");
        currentVideoDetails = null;
        currentVideoDetailsComplete = false;
        keepAudioInBackgroundFromPip = false;
        restoreVideoAfterPipBackground = false;
        NativePlaybackService.clearPipReturnFlags();
        activeChapters = java.util.Collections.emptyList();
        lastChapterIdx = -1;
        if (miniPlayerProgress != null) {
            miniPlayerProgress.setProgressCompat(0, false);
        }

        prepareExoPlayerSurface(currentVideoId);
        if (nativeLoadingIndicator != null) {
            nativeLoadingIndicator.setVisibility(View.GONE);
        }

        if (nativePlayerController != null) {
            nativePlayerController.setTransientAudioOnlyMode(false);
            nativePlayerController.loadLocalOfflineItem(item);
        }

        if (descSection != null) {
            descSection.setVisibility(View.VISIBLE);
            TextView titleTv = descSection.findViewById(R.id.titleTextView);
            if (titleTv != null) {
                titleTv.setText(currentVideoTitle);
                titleTv.setOnClickListener(null);
            }
            TextView channelTv = descSection.findViewById(R.id.channelName);
            if (channelTv != null) {
                channelTv.setText(currentChannelName);
            }
            TextView channelViewAge = descSection.findViewById(R.id.channelViewAge);
            if (channelViewAge != null) {
                channelViewAge.setText("Offline • " + currentOfflineQualityLabel);
            }
            View channelImv = descSection.findViewById(R.id.currentChannelImv);
            if (channelImv != null) {
                channelImv.setVisibility(View.GONE);
            }
            View shareBtn = descSection.findViewById(R.id.share_button);
            if (shareBtn != null && !currentVideoId.isEmpty()) {
                shareBtn.setOnClickListener(v -> {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, "https://www.youtube.com/watch?v=" + currentVideoId);
                    startActivity(Intent.createChooser(send, "Share video"));
                });
            }
        }

        NativePlaybackService.updateMainSessionMetadata(
                currentVideoId, currentVideoTitle, currentChannelName, currentVideoThumbnailUrl, null);
        updateOfflineButtonsVisibility(true);
        updateMiniPlayerMetadata();
        updatePortraitDeckStatus();
    }
    private void pauseActivePlaybackForExternalPlayer() {
        if (nativePlayerController != null) {
            nativePlayerController.pause();
        }
        if (webView != null) {
            webView.pauseVideo();
        }
    }

    private void launchQuickWatch(List<MediaItem> reelList, int position, boolean mergeFromAllFeed) {
        if (reelList == null || reelList.isEmpty()) return;
        pauseActivePlaybackForExternalPlayer();
        List<MediaItem> queue = reelList;
        int clickedPos = Math.max(0, Math.min(position, reelList.size() - 1));
        if (mergeFromAllFeed) {
            MediaItem clickedItem = reelList.get(clickedPos);
            List<MediaItem> merged = collectMergedReels(allFeedItems);
            if (!merged.isEmpty()) {
                int mergedIndex = findReelIndex(merged, clickedItem);
                if (merged.size() > MAX_REEL_INTENT_ITEMS) {
                    int half = MAX_REEL_INTENT_ITEMS / 2;
                    int start = Math.max(0, mergedIndex - half);
                    int end = Math.min(merged.size(), start + MAX_REEL_INTENT_ITEMS);
                    start = Math.max(0, end - MAX_REEL_INTENT_ITEMS);
                    queue = new ArrayList<>(merged.subList(start, end));
                    clickedPos = mergedIndex - start;
                } else {
                    queue = merged;
                    clickedPos = mergedIndex;
                }
            }
        }
        Intent intent = new Intent(MainActivity.this, ReelViewerActivity.class);
        intent.putParcelableArrayListExtra("reel_list", new ArrayList<>(queue));
        intent.putExtra("clicked_position", clickedPos);
        intent.putExtra("api_key", innerTubeApiKey);
        if (innerTubeContext != null) {
            intent.putExtra("inner_tube_context", innerTubeContext.toString());
        }
        startActivity(intent);
    }

    private void setupRecyclerView() {
        recyclerView = findViewById(R.id.recycler_view_video_items);

        // Use LinearLayoutManager for All/Videos and 2-column GridLayoutManager for Shorts
        feedLinearLayoutManager = new LinearLayoutManager(this);
        feedShortsGridLayoutManager = new GridLayoutManager(this, 2);
        feedShortsGridLayoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return (feedAdapter != null && feedAdapter.isShortsGridHeaderPosition(position)) ? 2 : 1;
            }
        });
        recyclerView.setLayoutManager(activeFeedFilter == FEED_FILTER_SHORTS
                ? feedShortsGridLayoutManager
                : feedLinearLayoutManager);

        feedAdapter = new FeedAdapter(this, feedItems, new FeedAdapter.OnItemClickListener() {
            @Override
            public void onVideoClick(MediaItem video) {
                playNow(null,null,video);
            }

            @Override
            public void onReelClick(List<MediaItem> reelList, int position) {
                if ("shelf".equals(defaultPreferences.getString("pref_shorts_mode", "shelf"))) {
                    launchQuickWatch(reelList, position, activeFeedFilter == FEED_FILTER_SHORTS);
                } else {
                    playNow(null, null, reelList.get(position));
                }
            }

        });
        feedAdapter.setShortsGridMode(activeFeedFilter == FEED_FILTER_SHORTS);




        recyclerView.setAdapter(feedAdapter);

        swipeRefreshLayout = findViewById(R.id.swipe_refresh_layout);
        swipeRefreshLayout.setOnRefreshListener(() -> refreshHomeFeed(true));

        // --- Infinite scroll setup ---
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);

                if (dy <= 0) return; // Only trigger on downward scroll

                RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
                if (!(lm instanceof LinearLayoutManager)) return;
                LinearLayoutManager activeLm = (LinearLayoutManager) lm;
                int visibleItemCount = activeLm.getChildCount();
                int totalItemCount = activeLm.getItemCount();
                int firstVisibleItemPosition = activeLm.findFirstVisibleItemPosition();

                if (!isLoading && hasMorePage
                        && continuationToken != null && !continuationToken.isEmpty()
                        && !continuationToken.equals(inFlightContinuationToken)) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now - lastNextPageRequestMs < NEXT_PAGE_COOLDOWN_MS) {
                        return;
                    }
                    if ((visibleItemCount + firstVisibleItemPosition) >= totalItemCount - 5) {
                        isLoading = true;
                        inFlightContinuationToken = continuationToken;
                        lastNextPageRequestMs = now;
                        progressIndicator.setVisibility(View.VISIBLE);

                        // Load next page
                        if (isGoodCitizenMode()) {
                            String apiKey = YouTubeDataApiClient.getConfiguredApiKey(MainActivity.this);
                            if (apiKey.isEmpty()) {
                                inFlightContinuationToken = null;
                                isLoading = false;
                                hasMorePage = false;
                                progressIndicator.setVisibility(View.GONE);
                                return;
                            }
                            final long requestGen = feedRequestGeneration;
                            YouTubeDataApiClient.ResultCallback pageCallback = new YouTubeDataApiClient.ResultCallback() {
                                @Override
                                public void onSuccess(@NonNull JSONObject result) {
                                    if (requestGen != feedRequestGeneration) {
                                        return;
                                    }
                                    inFlightContinuationToken = null;
                                    continuationToken = result.optString("continuation", "");
                                    if (continuationToken.isEmpty()) hasMorePage = false;
                                    handleVideoAndReelObjects(result, false);
                                }

                                @Override
                                public void onError(@NonNull Exception e) {
                                    if (requestGen != feedRequestGeneration) {
                                        return;
                                    }
                                    inFlightContinuationToken = null;
                                    isLoading = false;
                                    hasMorePage = false;
                                    progressIndicator.setVisibility(View.GONE);
                                    Log.e("MainActivity", "Data API next page failed: " + e.getMessage());
                                    if (!isFinishing() && !isDestroyed()) {
                                        Toast.makeText(MainActivity.this, "Couldn't load more: " + e.getMessage(), Toast.LENGTH_LONG).show();
                                    }
                                }
                            };
                            if (activeDataApiPopularMode) {
                                YouTubeDataApiClient.fetchPopularVideos(apiKey, continuationToken, pageCallback);
                            } else if (!activeDataApiQuery.isEmpty()) {
                                YouTubeDataApiClient.fetchFeedOrSearch(apiKey, activeDataApiQuery, continuationToken, pageCallback);
                            } else {
                                inFlightContinuationToken = null;
                                isLoading = false;
                                hasMorePage = false;
                                progressIndicator.setVisibility(View.GONE);
                            }
                            return;
                        }
                        NextPageScrapperMain nextPageScrapperMain = new NextPageScrapperMain(new NextPageScrapperMain.OnScrapCompleteListener() {
                            @Override
                            public void onScrapSuccess(JSONObject result) {
                                inFlightContinuationToken = null;
                                continuationToken = result.optString("continuation");
                                if (continuationToken.isEmpty()) hasMorePage = false;

                                handleVideoAndReelObjects(result, false);
                            }

                            @Override
                            public void onScrapError(Exception e) {
                                runOnUiThread(() -> {
                                    inFlightContinuationToken = null;
                                    isLoading = false;
                                    hasMorePage = false;
                                    progressIndicator.setVisibility(View.GONE);
                                    Log.e("MainActivity", "Next page load failed: " + e.getMessage());
                                    if (!isFinishing() && !isDestroyed()) {
                                        Toast.makeText(
                                                MainActivity.this,
                                                "Couldn't load more. Pull to refresh for a fresh feed.",
                                                Toast.LENGTH_LONG
                                        ).show();
                                    }
                                });
                            }
                        });

                        nextPageScrapperMain.StartScrapping(
                                MainActivity.this,
                                innerTubeContext,
                                innerTubeApiKey,
                                continuationToken
                        );
                    }
                }
            }
        });
    }

    private void setupSearchRecyclerView() {
        searchRecyclerView = findViewById(R.id.recycler_view_search_results);
        searchSwipeRefreshLayout = findViewById(R.id.search_swipe_refresh_layout);
        if (searchRecyclerView == null) return;

        searchRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        searchFeedAdapter = new FeedAdapter(this, searchFeedItems, new FeedAdapter.OnItemClickListener() {
            @Override
            public void onVideoClick(MediaItem video) {
                playNow(null, null, video);
            }

            @Override
            public void onReelClick(List<MediaItem> reelList, int position) {
                if ("shelf".equals(defaultPreferences.getString("pref_shorts_mode", "shelf"))) {
                    launchQuickWatch(reelList, position, false);
                } else {
                    playNow(null, null, reelList.get(position));
                }
            }
        });
        searchFeedAdapter.setShortsGridMode(false);
        searchRecyclerView.setAdapter(searchFeedAdapter);

        if (searchSwipeRefreshLayout != null) {
            searchSwipeRefreshLayout.setOnRefreshListener(() -> {
                if (currentSearchQuery != null && !currentSearchQuery.isEmpty()) {
                    executeSearchQuery(currentSearchQuery, true);
                } else {
                    searchSwipeRefreshLayout.setRefreshing(false);
                }
            });
        }

        searchRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                if (dy <= 0) return;

                RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
                if (!(lm instanceof LinearLayoutManager)) return;
                LinearLayoutManager activeLm = (LinearLayoutManager) lm;
                int visibleItemCount = activeLm.getChildCount();
                int totalItemCount = activeLm.getItemCount();
                int firstVisibleItemPosition = activeLm.findFirstVisibleItemPosition();

                if (!isSearchLoading && searchHasMorePage
                        && searchContinuationToken != null && !searchContinuationToken.isEmpty()
                        && !searchContinuationToken.equals(inFlightSearchContinuationToken)) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now - lastSearchNextPageRequestMs < NEXT_PAGE_COOLDOWN_MS) {
                        return;
                    }
                    if ((visibleItemCount + firstVisibleItemPosition) >= totalItemCount - 5) {
                        isSearchLoading = true;
                        inFlightSearchContinuationToken = searchContinuationToken;
                        lastSearchNextPageRequestMs = now;
                        if (progressIndicator != null) progressIndicator.setVisibility(View.VISIBLE);

                        final long requestGen = searchRequestGeneration;
                        if (isGoodCitizenMode()) {
                            String apiKey = YouTubeDataApiClient.getConfiguredApiKey(MainActivity.this);
                            if (apiKey.isEmpty() || activeSearchDataApiQuery.isEmpty()) {
                                inFlightSearchContinuationToken = null;
                                isSearchLoading = false;
                                searchHasMorePage = false;
                                if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
                                return;
                            }
                            YouTubeDataApiClient.fetchFeedOrSearch(apiKey, activeSearchDataApiQuery, searchContinuationToken, new YouTubeDataApiClient.ResultCallback() {
                                @Override
                                public void onSuccess(@NonNull JSONObject result) {
                                    if (requestGen != searchRequestGeneration) return;
                                    inFlightSearchContinuationToken = null;
                                    searchContinuationToken = result.optString("continuation", "");
                                    if (searchContinuationToken.isEmpty()) searchHasMorePage = false;
                                    handleSearchResults(result, false);
                                }

                                @Override
                                public void onError(@NonNull Exception e) {
                                    if (requestGen != searchRequestGeneration) return;
                                    inFlightSearchContinuationToken = null;
                                    isSearchLoading = false;
                                    searchHasMorePage = false;
                                    if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
                                    Log.e("MainActivity", "Data API search next page failed: " + e.getMessage());
                                    if (!isFinishing() && !isDestroyed()) {
                                        Toast.makeText(MainActivity.this, "Couldn't load more: " + e.getMessage(), Toast.LENGTH_LONG).show();
                                    }
                                }
                            });
                            return;
                        }

                        NextPageScrapperMain nextPageScrapperMain = new NextPageScrapperMain(new NextPageScrapperMain.OnScrapCompleteListener() {
                            @Override
                            public void onScrapSuccess(JSONObject result) {
                                runOnUiThread(() -> {
                                    if (requestGen != searchRequestGeneration) return;
                                    inFlightSearchContinuationToken = null;
                                    searchContinuationToken = result.optString("continuation");
                                    if (searchContinuationToken.isEmpty()) searchHasMorePage = false;
                                    handleSearchResults(result, false);
                                });
                            }

                            @Override
                            public void onScrapError(Exception e) {
                                runOnUiThread(() -> {
                                    if (requestGen != searchRequestGeneration) return;
                                    inFlightSearchContinuationToken = null;
                                    isSearchLoading = false;
                                    searchHasMorePage = false;
                                    if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
                                    Log.e("MainActivity", "Search next page load failed: " + e.getMessage());
                                    if (!isFinishing() && !isDestroyed()) {
                                        Toast.makeText(
                                                MainActivity.this,
                                                "Couldn't load more results. Pull to refresh to retry.",
                                                Toast.LENGTH_LONG
                                        ).show();
                                    }
                                });
                            }
                        });

                        nextPageScrapperMain.StartScrapping(
                                MainActivity.this,
                                searchInnerTubeContext,
                                searchInnerTubeApiKey,
                                searchContinuationToken
                        );
                    }
                }
            }
        });
    }

    private final PipeHost pipeHost = new PipeHost() {
        @Override
        public boolean isCurrentVideo(@NonNull String videoId) {
            return videoId.equals(currentVideoId);
        }

        @Override
        public @Nullable JSONObject getLoadedDetails(@NonNull String videoId) {
            return videoId.equals(currentVideoId) ? currentVideoDetails : null;
        }

        @Override
        public boolean hasCompleteDetails(@NonNull String videoId) {
            return videoId.equals(currentVideoId) && currentVideoDetailsComplete;
        }

        @Override
        public void showIframePlayer(@NonNull String videoId) {
            showIframeSurface(videoId);
        }

        @Override
        public void showNativePlayerLoading(@NonNull String videoId) {
            prepareExoPlayerSurface(videoId);
        }

        @Override
        public void onNativeStreamReady(@NonNull String videoId, @NonNull PlayerStreamFetcher.StreamFetchResult result) {
            Log.d("MainActivity", "fetchStreams onSuccess videoId=" + videoId
                    + " client=" + result.clientName
                    + " probe=" + result.diagnosticSummary);
            runOnUiThread(() -> {
                if (!isNativeModeActive || !videoId.equals(currentVideoId)) {
                    Log.w("MainActivity", "Ignoring stale native stream result videoId=" + videoId + " current=" + currentVideoId);
                    return;
                }
                if (nativePlayerController != null) {
                    nativePlayerController.loadStream(result);
                }
            });
        }

        @Override
        public void onNativeStreamError(@NonNull String videoId, @NonNull String message) {
            Log.e("MainActivity", "fetchStreams onError videoId=" + videoId + " msg=" + message);
            runOnUiThread(() -> {
                if (!isNativeModeActive || !videoId.equals(currentVideoId)) {
                    return;
                }
                if (nativeLoadingIndicator != null) {
                    nativeLoadingIndicator.setVisibility(View.GONE);
                }
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
            });
        }

        @Override
        public void renderMetadata(
                @NonNull String videoId,
                @NonNull JSONObject details,
                @NonNull String channelThumb,
                boolean showLikeButton,
                boolean isComplete
        ) {
            runOnUiThread(() -> {
                if (!videoId.equals(currentVideoId)) {
                    return;
                }
                currentVideoDetails = details;
                currentVideoDetailsComplete = currentVideoDetailsComplete || isComplete;
                String scrapedTitle = details.optString("title", "");
                String scrapedChannel = details.optString("ownerChannelName", "");
                String scrapedThumb = details.optString("thumbnailUrl", "");
                if (!scrapedTitle.isEmpty()) currentVideoTitle = scrapedTitle;
                if (!scrapedChannel.isEmpty()) currentChannelName = scrapedChannel;
                if (!scrapedThumb.isEmpty()) currentVideoThumbnailUrl = scrapedThumb;
                if (nativePlayerController != null) {
                    nativePlayerController.setMediaMetadata(currentVideoTitle, currentChannelName, currentVideoThumbnailUrl);
                }
                NativePlaybackService.updateMainSessionMetadata(
                        videoId, currentVideoTitle, currentChannelName, currentVideoThumbnailUrl, details);
                activeChapters = ChapterParser.parseFromDescription(details.optString("description", ""));
                lastChapterIdx = -1;
                if (chapterPillCard != null && chapterPillLabel != null) {
                    if (!activeChapters.isEmpty()) {
                        chapterPillCard.setVisibility(View.VISIBLE);
                        long curPos = isNativeModeActive && nativePlayerController != null
                                ? nativePlayerController.getCurrentPositionMs()
                                : (long) (currentSecond * 1000.0);
                        updateCurrentChapterPill(curPos);
                    } else {
                        chapterPillCard.setVisibility(View.GONE);
                    }
                }
                updateMiniPlayerMetadata();
                View descSection = findViewById(R.id.description_section);
                DescriptionUtils descriptionUtils = new DescriptionUtils(MainActivity.this, getLayoutInflater());
                descriptionUtils.updateSingleDescription(
                        descSection,
                        details,
                        channelThumb,
                        showLikeButton,
                        v -> {
                            if (activePlaybackPipe != null && activePipeRequest != null
                                    && videoId.equals(currentVideoId)) {
                                activePlaybackPipe.onMoreClicked(activePipeRequest, pipeHost);
                            }
                        }
                );
            });
        }

        @Override
        public void setMoreButtonLoading(boolean loading) {
            runOnUiThread(() -> {
                TextView moreBtn = findViewById(R.id.more_button);
                if (moreBtn != null) {
                    moreBtn.setEnabled(!loading);
                    moreBtn.setText(loading ? "Loading..." : "More");
                }
            });
        }

        @Override
        public void openDescriptionSheet(
                @NonNull String videoId,
                @NonNull JSONObject details,
                @NonNull String channelThumb
        ) {
            runOnUiThread(() -> {
                if (!videoId.equals(currentVideoId)) {
                    return;
                }
                DescriptionUtils descriptionUtils = new DescriptionUtils(MainActivity.this, getLayoutInflater());
                descriptionUtils.showMoreDescription(MainActivity.this, details, channelThumb);
            });
        }

        @Override
        public void showPipeError(@NonNull String videoId, @NonNull String message) {
            runOnUiThread(() -> {
                if (!videoId.equals(currentVideoId)) {
                    return;
                }
                if (currentVideoDetails == null) {
                    TextView titleTv = findViewById(R.id.titleTextView);
                    if (titleTv != null && titleTv.getText().length() == 0) {
                        titleTv.setText(message);
                    }
                }
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
            });
        }
    };

    private void configureControlsAndExpandSheet(boolean useCustomControls) {
        webviewContainer.setFocusable(useCustomControls);
        webviewContainer.setClickable(useCustomControls);
        leftControlZone.setVisibility(useCustomControls ? View.VISIBLE : View.GONE);
        rightControlZone.setVisibility(useCustomControls ? View.VISIBLE : View.GONE);
        if (useCustomControls) {
            showControls();
        } else {
            hideControls();
        }
        updateGoodCitizenCollapseVisibility();

        resetFloatingMiniPlayerPosition();
        bottomSheetLayout.setBackgroundColor(resolveThemeBackgroundColor());
        adjustWebViewContainerLayout(BottomSheetBehavior.STATE_EXPANDED);
        bottomSheetLayout.setVisibility(View.VISIBLE);
        bottomSheetLayout.post(() -> bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED));
    }

    private boolean isLandscapeMode() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void toggleFullscreenOrientation() {
        if (isLandscapeMode()) {
            exitLandscapeFullscreen();
        } else {
            enterLandscapeFullscreen();
        }
        restartAutoHideTimer();
    }

    private void enterLandscapeFullscreen() {
        if (isLandscapeMode()) return;
        if (bottomSheetBehavior != null
                && bottomSheetLayout != null
                && bottomSheetLayout.getVisibility() == View.VISIBLE
                && bottomSheetBehavior.getState() != BottomSheetBehavior.STATE_EXPANDED) {
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        }
        requestOrientationWithAutoRelease(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void exitLandscapeFullscreen() {
        resetWindowBrightnessOverride();
        exitIframeCustomFullscreen();
        setPlayerControlsLocked(false);
        requestOrientationWithAutoRelease(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    private void clearOrientationOverride() {
        pendingOrientationReleaseTarget = Configuration.ORIENTATION_UNDEFINED;
        orientationOverrideRequestedAtMs = 0L;
        orientationAlignedSinceMs = 0L;
        if (orientationResetListener != null) {
            orientationResetListener.disable();
        }
        if (getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    private boolean isSystemAutoRotateEnabled() {
        try {
            return android.provider.Settings.System.getInt(
                    getContentResolver(),
                    android.provider.Settings.System.ACCELEROMETER_ROTATION,
                    0
            ) == 1;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Applies an explicit portrait/landscape request. When system auto-rotate is enabled,
     * releases back to SCREEN_ORIENTATION_UNSPECIFIED only after the device rests steadily in
     * the target orientation, avoiding premature snap-backs to portrait. When auto-rotate is off,
     * holds SENSOR_LANDSCAPE until exiting fullscreen so portrait lock does not bounce back.
     */
    private void requestOrientationWithAutoRelease(int requestedOrientation) {
        if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                && !isSystemAutoRotateEnabled()) {
            clearOrientationOverride();
            return;
        }
        setRequestedOrientation(requestedOrientation);
        orientationOverrideRequestedAtMs = android.os.SystemClock.uptimeMillis();
        orientationAlignedSinceMs = 0L;
        if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            pendingOrientationReleaseTarget = Configuration.ORIENTATION_LANDSCAPE;
        } else if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
            pendingOrientationReleaseTarget = Configuration.ORIENTATION_PORTRAIT;
        } else {
            clearOrientationOverride();
            return;
        }
        if (orientationResetListener == null) {
            orientationResetListener = new android.view.OrientationEventListener(this) {
                @Override
                public void onOrientationChanged(int orientation) {
                    if (orientation == ORIENTATION_UNKNOWN
                            || pendingOrientationReleaseTarget == Configuration.ORIENTATION_UNDEFINED) {
                        orientationAlignedSinceMs = 0L;
                        return;
                    }
                    if (!isSystemAutoRotateEnabled()) {
                        // Holding SCREEN_ORIENTATION_SENSOR_LANDSCAPE prevents system portrait lock
                        // from immediately snapping fullscreen landscape back to portrait.
                        orientationAlignedSinceMs = 0L;
                        return;
                    }
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - orientationOverrideRequestedAtMs < 900L) {
                        return;
                    }
                    boolean physicalPortrait = orientation <= 20 || orientation >= 340;
                    boolean physicalLandscape = (orientation >= 75 && orientation <= 105)
                            || (orientation >= 255 && orientation <= 285);
                    boolean aligned = (pendingOrientationReleaseTarget == Configuration.ORIENTATION_PORTRAIT && physicalPortrait)
                            || (pendingOrientationReleaseTarget == Configuration.ORIENTATION_LANDSCAPE && physicalLandscape);
                    if (!aligned) {
                        orientationAlignedSinceMs = 0L;
                        return;
                    }
                    if (orientationAlignedSinceMs == 0L) {
                        orientationAlignedSinceMs = now;
                        return;
                    }
                    if (now - orientationAlignedSinceMs >= 500L) {
                        clearOrientationOverride();
                    }
                }
            };
        }
        if (orientationResetListener.canDetectOrientation()) {
            orientationResetListener.enable();
        }
    }

    private void updateFullscreenButton() {
        if (fullscreenBtn == null) return;
        boolean isLandscape = isLandscapeMode();
        fullscreenBtn.setImageResource(isLandscape ? R.drawable.ic_fit_screen : R.drawable.ic_fullscreen);
        fullscreenBtn.setContentDescription(isLandscape ? "Exit fullscreen" : "Enter fullscreen");
    }

    private void applyPlayerControlsSafeInsets() {
        boolean isLandscape = isLandscapeMode();
        int baseH = dpToPx(12);
        int leftPad = isLandscape
                ? (cutoutLeftPx > 0 ? cutoutLeftPx + baseH : dpToPx(24))
                : baseH;
        int rightPad = isLandscape
                ? (cutoutRightPx > 0 ? cutoutRightPx + baseH : dpToPx(24))
                : baseH;
        int topPad = isLandscape
                ? (cutoutTopPx > 0 ? cutoutTopPx + dpToPx(10) : dpToPx(14))
                : dpToPx(10);
        int bottomPad = isLandscape
                ? (cutoutBottomPx > 0 ? cutoutBottomPx + dpToPx(10) : dpToPx(14))
                : dpToPx(10);

        if (playerActionBar != null) {
            playerActionBar.setPadding(leftPad, topPad, rightPad, dpToPx(18));
        }
        if (controlsBottomBar != null) {
            controlsBottomBar.setPadding(leftPad, dpToPx(18), rightPad, bottomPad);
        }
    }

    private void setResizeZoomed(boolean zoomed) {
        if (!isLandscapeMode() || isPlayerControlsLocked) return;
        if (isLandscapeZoomed == zoomed) return;
        isLandscapeZoomed = zoomed;
        applyVideoResizeMode();
        if (controls != null && controls.getVisibility() == View.VISIBLE) {
            restartAutoHideTimer();
        }
        Toast.makeText(
                this,
                zoomed ? "Zoomed to fill" : "Fit to screen",
                Toast.LENGTH_SHORT
        ).show();
    }

    @OptIn(markerClass = UnstableApi.class)
    private void applyVideoResizeMode() {
        boolean isLandscape = isLandscapeMode();
        boolean isExpanded = bottomSheetBehavior == null
                || bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED;
        boolean inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode();
        boolean activeZoom = isLandscape && isExpanded && !inPip && isLandscapeZoomed;
        if (exoPlayerView != null) {
            exoPlayerView.setResizeMode(activeZoom
                    ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    : AspectRatioFrameLayout.RESIZE_MODE_FIT);
        }
        if (webView != null) {
            if (activeZoom && !isNativeModeActive && !isGoodCitizenModeActive() && webviewContainer != null) {
                int w = webviewContainer.getWidth();
                int h = webviewContainer.getHeight();
                float videoW = h * (16f / 9f);
                float fillScale = (w > 0 && h > 0 && w > videoW) ? Math.min(1.8f, w / videoW) : 1.25f;
                webView.setScaleX(fillScale);
                webView.setScaleY(fillScale);
            } else {
                webView.setScaleX(1f);
                webView.setScaleY(1f);
            }
        }
    }

    private boolean isGoodCitizenModeActive() {
        return !isNativeModeActive
                && activePlaybackPipe != null
                && activePlaybackPipe.getMode() == com.anis.android.watch.pipes.PipeMode.GOOD_CITIZEN;
    }

    private boolean shouldUseCustomOverlayControls() {
        return !isGoodCitizenModeActive();
    }

    private void updateGoodCitizenCollapseVisibility() {
        updateIframeTouchPassThrough();
        if (goodCitizenCollapseBtn == null) return;
        boolean expanded = bottomSheetBehavior == null
                || bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED;
        boolean show = isGoodCitizenModeActive()
                && expanded
                && !isPlayerControlsLocked
                && !isLandscapeMode();
        goodCitizenCollapseBtn.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            goodCitizenCollapseBtn.setAlpha(1f);
        }
    }

    private void updateIframeTouchPassThrough() {
        if (bottomSheetBehavior instanceof com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior) {
            com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?> miniBehavior =
                    (com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?>) bottomSheetBehavior;
            miniBehavior.setPassThroughExpandedTarget(isGoodCitizenModeActive() && !isPlayerControlsLocked);
        }
    }

    private void setupIframeWebChromeClient() {
        if (webView == null) return;
        webView.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (iframeCustomView != null) {
                    if (callback != null) {
                        callback.onCustomViewHidden();
                    }
                    return;
                }
                iframeCustomView = view;
                iframeCustomViewCallback = callback;
                updateBackCallback();
                ViewGroup contentParent = findViewById(android.R.id.content);
                if (contentParent != null) {
                    if (iframeFullscreenContainer == null) {
                        iframeFullscreenContainer = new FrameLayout(MainActivity.this);
                        iframeFullscreenContainer.setBackgroundColor(android.graphics.Color.BLACK);
                    }
                    iframeFullscreenContainer.removeAllViews();
                    iframeFullscreenContainer.addView(view, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
                    if (iframeFullscreenContainer.getParent() == null) {
                        contentParent.addView(iframeFullscreenContainer, new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
                    }
                    iframeFullscreenContainer.setVisibility(View.VISIBLE);
                }
                SystemUiUtils.setSystemBarsVisible(MainActivity.this, false);
                enterLandscapeFullscreen();
            }

            @Override
            public void onHideCustomView() {
                exitIframeCustomFullscreen();
            }
        });
    }

    private void exitIframeCustomFullscreen() {
        if (iframeCustomView == null && iframeCustomViewCallback == null) {
            return;
        }
        View viewToRemove = iframeCustomView;
        android.webkit.WebChromeClient.CustomViewCallback callback = iframeCustomViewCallback;
        iframeCustomView = null;
        iframeCustomViewCallback = null;
        updateBackCallback();
        if (iframeFullscreenContainer != null) {
            if (viewToRemove != null) {
                iframeFullscreenContainer.removeView(viewToRemove);
            }
            iframeFullscreenContainer.setVisibility(View.GONE);
            ViewGroup parent = (ViewGroup) iframeFullscreenContainer.getParent();
            if (parent != null) {
                parent.removeView(iframeFullscreenContainer);
            }
        }
        if (callback != null) {
            callback.onCustomViewHidden();
        }
        if (isLandscapeMode()) {
            exitLandscapeFullscreen();
        } else {
            SystemUiUtils.setSystemBarsVisible(MainActivity.this, true);
        }
    }

    private void loadIframePlayerHtml(boolean nativeControls, boolean includeOrigin, String initialVideoId) {
        loadIframePlayerHtml(nativeControls, includeOrigin, initialVideoId, 0.0);
    }

    private void loadIframePlayerHtml(boolean nativeControls, boolean includeOrigin, String initialVideoId, double startSec) {
        if (webView == null) return;
        String baseUrl = "https://" + getPackageName();
        StringBuilder vars = new StringBuilder();
        vars.append("{")
                .append("'autoplay': 1,")
                .append("'controls': ").append(nativeControls ? 1 : 0).append(",")
                .append("'rel': 0,")
                .append("'iv_load_policy': 3,")
                .append("'loop': 0,")
                .append("'disablekb': 1,")
                .append("'fs': ").append(includeOrigin ? 1 : 0).append(",")
                .append("'cc_load_policy': 0,")
                .append("'playsinline': 1,")
                .append("'enablejsapi': 1");
        int startInt = (int) Math.floor(Math.max(0.0, startSec));
        if (startInt > 0) {
            vars.append(",'start': ").append(startInt);
        }
        if (includeOrigin) {
            vars.append(",'origin': '").append(baseUrl).append("'");
        }
        vars.append("}");
        String safeVideoId = initialVideoId != null ? initialVideoId.replace("'", "") : "";
        String html = FileUtils.loadHtmlFromRaw(this)
                .replace("<<injectedPlayerVars>>", vars.toString())
                .replace("<<injectedVideoId>>", "'" + safeVideoId + "'");
        loadedIframeControlsVisible = nativeControls;
        loadedIframeHasOrigin = includeOrigin;
        webView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null);
    }

    private void showIframeSurface(String videoId) {
        showIframeSurface(videoId, 0.0);
    }

    private void showIframeSurface(String videoId, double startSec) {
        isNativeModeActive = false;
        isLandscapeZoomed = false;
        applyVideoResizeMode();
        updatePortraitDeckStatus();
        syncMiniPlayerCardSize();
        updateStatsOverlayVisibility();
        updateCaptionButtonState();
        if (nativePlayerController != null) {
            nativePlayerController.stopAndClear();
        }
        NativePlaybackService.clearMainSessionState();
        stopIframeMediaSession();
        if (exoPlayerView != null) {
            exoPlayerView.setVisibility(View.GONE);
        }
        if (nativeLoadingIndicator != null) {
            nativeLoadingIndicator.setVisibility(View.VISIBLE);
        }
        if (webView != null) {
            webView.setVisibility(View.VISIBLE);
        }
        boolean goodCitizen = isGoodCitizenModeActive();
        boolean useCustomControls = shouldUseCustomOverlayControls();
        boolean needNativeControls = !useCustomControls;
        boolean bgAllowed = keepAudioInBackgroundFromPip
                || defaultPreferences.getBoolean("pref_background_playback", true);
        webView.setBackGroundPlayback(bgAllowed);
        webView.setWebviewInteraction(needNativeControls);
        if (loadedIframeControlsVisible != needNativeControls || loadedIframeHasOrigin != goodCitizen) {
            loadIframePlayerHtml(needNativeControls, goodCitizen, videoId, startSec);
        } else {
            webView.loadVideo(videoId, Math.max(0.0, startSec));
        }
        configureControlsAndExpandSheet(useCustomControls);
    }

    private void prepareExoPlayerSurface(String videoId) {
        exitIframeCustomFullscreen();
        stopIframeMediaSession();
        isNativeModeActive = true;
        isLandscapeZoomed = false;
        syncMiniPlayerCardSize();
        ensureNotificationPermissionOnce();
        Log.d("MainActivity", "prepareExoPlayerSurface videoId=" + videoId
                + " apiKeyLen=" + (innerTubeApiKey != null ? innerTubeApiKey.length() : 0)
                + " hasCtx=" + (innerTubeContext != null));
        if (webView != null) {
            webView.pauseVideo();
            webView.setVisibility(View.GONE);
        }
        if (nativePlayerController != null) {
            nativePlayerController.stopAndClear();
        }
        if (exoPlayerView != null) {
            exoPlayerView.setVisibility(View.VISIBLE);
        }
        applyVideoResizeMode();
        updateStatsOverlayVisibility();
        updateCaptionButtonState();
        if (nativeLoadingIndicator != null) {
            nativeLoadingIndicator.setVisibility(View.VISIBLE);
        }

        boolean useCustomControls = true;
        if (exoPlayerView != null) {
            exoPlayerView.setUseController(false);
        }

        currentSecond = 0;
        totalDuration = 0;
        seekBar.setProgress(0);
        seekBar.setSecondaryProgress(0);
        currentTimeText.setText("00:00");
        totalTimeText.setText("00:00");
        updatePlayPauseUi(false);
        updatePortraitDeckStatus();

        configureControlsAndExpandSheet(useCustomControls);
    }
    private List<FeedItem> parseIncomingFeedItems(JSONObject result) {
        String shortsMode = defaultPreferences.getString("pref_shorts_mode", "shelf");
        boolean shortsEnabled = !"hidden".equals(shortsMode);
        boolean shortsInShelf = "shelf".equals(shortsMode);

        List<FeedItem> incomingItems = new ArrayList<>();
        JSONArray orderedFeed = result.optJSONArray("feed_items");
        if (orderedFeed != null) {
            for (int i = 0; i < orderedFeed.length(); i++) {
                JSONObject entry = orderedFeed.optJSONObject(i);
                if (entry == null) continue;

                String type = entry.optString("type");
                if ("video".equals(type)) {
                    JSONObject v = entry.optJSONObject("data");
                    if (v != null) {
                        incomingItems.add(new FeedItem.VideoCard(parseVideoItem(v)));
                    }
                } else if ("reels_shelf".equals(type) && shortsEnabled) {
                    JSONArray shelfReels = entry.optJSONArray("reels");
                    appendReelsToList(incomingItems, shelfReels, shortsInShelf);
                }
            }
        } else {
            // Fallback for legacy flat arrays
            if (shortsEnabled) {
                appendReelsToList(incomingItems, result.optJSONArray("reels"), shortsInShelf);
            }
            JSONArray videos = result.optJSONArray("videos");
            if (videos != null) {
                for (int i = 0; i < videos.length(); i++) {
                    JSONObject v = videos.optJSONObject(i);
                    if (v != null) {
                        incomingItems.add(new FeedItem.VideoCard(parseVideoItem(v)));
                    }
                }
            }
        }
        return incomingItems;
    }

    private void handleSearchResults(JSONObject result, boolean isFirstPage) {
        try {
            if (isFirstPage) searchFeedItems.clear();

            List<FeedItem> incomingItems = parseIncomingFeedItems(result);
            java.util.Set<String> seenIds = HomeFeedRanker.collectFeedIds(searchFeedItems);
            List<FeedItem> processedItems = HomeFeedRanker.processBatch(
                    incomingItems, seenIds, java.util.Collections.emptySet(), false);

            int startIndex = searchFeedItems.size();
            searchFeedItems.addAll(processedItems);
            if (searchFeedAdapter != null) {
                if (isFirstPage) {
                    searchFeedAdapter.notifyDataSetChanged();
                } else if (!processedItems.isEmpty()) {
                    searchFeedAdapter.notifyItemRangeInserted(startIndex, processedItems.size());
                }
            }
            if (isFirstPage && searchRecyclerView != null) {
                searchRecyclerView.scrollToPosition(0);
            }

            if (searchRecyclerView != null) searchRecyclerView.setVisibility(View.VISIBLE);
            if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
            if (searchSwipeRefreshLayout != null) searchSwipeRefreshLayout.setRefreshing(false);
            isSearchLoading = false;

            if (isFirstPage && pendingAutoPlayFirstResult) {
                String requestedQuery = pendingAutoPlayQuery;
                pendingAutoPlayFirstResult = false;
                pendingAutoPlayQuery = null;
                MediaItem firstPlayable = findFirstPlayableItem(searchFeedItems);
                if (firstPlayable != null) {
                    playNow(null, null, firstPlayable);
                } else {
                    Toast.makeText(
                            this,
                            "No playable result found" + (requestedQuery != null ? " for: " + requestedQuery : "."),
                            Toast.LENGTH_SHORT
                    ).show();
                }
            }
        } catch (Exception e) {
            isSearchLoading = false;
            pendingAutoPlayFirstResult = false;
            pendingAutoPlayQuery = null;
            if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
            if (searchSwipeRefreshLayout != null) searchSwipeRefreshLayout.setRefreshing(false);
            e.printStackTrace();
            Toast.makeText(this, "Error parsing search results: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void handleVideoAndReelObjects(JSONObject result, boolean isFirstPage) {
        try {
            if (isFirstPage) allFeedItems.clear();

            List<FeedItem> incomingItems = parseIncomingFeedItems(result);
            java.util.Set<String> seenIds = HomeFeedRanker.collectFeedIds(allFeedItems);
            HistoryManager historyManager = new HistoryManager(this);
            java.util.Set<String> watchedVideoIds =
                    HomeFeedRanker.extractWatchedVideoIds(historyManager.getWatchHistory(), 200);
            List<FeedItem> processedItems = HomeFeedRanker.processBatch(
                    incomingItems, seenIds, watchedVideoIds, true);
            allFeedItems.addAll(processedItems);

            if (isFirstPage) {
                applyFeedFilter(true);
            } else {
                List<FeedItem> displayBatch = filterFeedItems(processedItems, activeFeedFilter);
                int displayStartIndex = feedItems.size();
                if (!displayBatch.isEmpty()) {
                    feedItems.addAll(displayBatch);
                    if (activeFeedFilter == FEED_FILTER_SHORTS) {
                        if (displayStartIndex == 0) {
                            feedAdapter.notifyDataSetChanged();
                        } else {
                            feedAdapter.notifyItemRangeInserted(displayStartIndex + 1, displayBatch.size());
                        }
                    } else {
                        feedAdapter.notifyItemRangeInserted(displayStartIndex, displayBatch.size());
                    }
                }
            }

            HomeFeedCache.save(this, allFeedItems, continuationToken, hasMorePage, innerTubeContext, innerTubeApiKey);

            recyclerView.setVisibility(View.VISIBLE);
            progressIndicator.setVisibility(View.GONE);
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
            isLoading = false;
            updateHomeFeedHints();
        } catch (Exception e) {
            isLoading = false;
            progressIndicator.setVisibility(View.GONE);
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
            e.printStackTrace();
            Toast.makeText(this, "Error parsing: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    @Nullable
    private MediaItem findFirstPlayableItem(@NonNull List<FeedItem> items) {
        MediaItem firstReelFallback = null;
        for (FeedItem item : items) {
            if (item instanceof FeedItem.VideoCard) {
                MediaItem video = ((FeedItem.VideoCard) item).video;
                if (video != null) {
                    return video;
                }
            } else if (firstReelFallback == null && item instanceof FeedItem.ReelsShelf) {
                List<MediaItem> reels = ((FeedItem.ReelsShelf) item).reels;
                if (reels != null && !reels.isEmpty() && reels.get(0) != null) {
                    firstReelFallback = reels.get(0);
                }
            }
        }
        return firstReelFallback;
    }

    private void appendReelsToList(List<FeedItem> target, JSONArray reels, boolean inShelf) {
        if (reels == null || reels.length() == 0) return;
        if (inShelf) {
            List<MediaItem> reelList = new ArrayList<>();
            for (int i = 0; i < reels.length(); i++) {
                JSONObject r = reels.optJSONObject(i);
                if (r != null) reelList.add(parseReelItem(r));
            }
            if (!reelList.isEmpty()) {
                target.add(new FeedItem.ReelsShelf(reelList));
            }
        } else {
            for (int i = 0; i < reels.length(); i++) {
                JSONObject r = reels.optJSONObject(i);
                if (r != null) {
                    target.add(new FeedItem.VideoCard(parseReelItem(r)));
                }
            }
        }
    }

    private MediaItem parseReelItem(JSONObject r) {
        MediaItem item = new MediaItem();
        item.id = r.optString("reelId");
        item.title = r.optString("primaryText");
        item.thumbnailUrl = r.optString("thumbnail");
        item.views = r.optString("secondaryText");
        item.isReel = true;
        return item;
    }

    private MediaItem parseVideoItem(JSONObject v) {
        MediaItem item = new MediaItem();
        item.id = v.optString("videoId");
        item.title = v.optString("title");
        item.thumbnailUrl = v.optString("thumbnail");
        item.channelName = v.optString("channel");
        item.duration = v.optString("duration");
        item.views = v.optString("views");
        item.publishedTime = v.optString("publishedTime");
        item.channelThumbnail = v.optString("channelThumbnail");
        item.isReel = false;
        return item;
    }
}
