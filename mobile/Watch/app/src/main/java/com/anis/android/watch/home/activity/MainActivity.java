package com.anis.android.watch.home.activity;

import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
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
import android.widget.TextView;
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
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.anis.android.watch.R;
import com.anis.android.watch.history.HistoryActivity;
import com.anis.android.watch.history.HistoryManager;
import com.anis.android.watch.home.adapter.FeedAdapter;
import com.anis.android.watch.home.homeutils.DescriptionUtils;
import com.anis.android.watch.home.homeutils.FileUtils;
import com.anis.android.watch.home.homeutils.HomeFeedCache;
import com.anis.android.watch.home.homeutils.HomeFeedQueryBuilder;


import com.anis.android.watch.home.model.FeedItem;
import com.anis.android.watch.home.model.MediaItem;
import com.anis.android.watch.home.homeutils.SystemUiUtils;
import com.anis.android.watch.log.LogActivity;
import com.anis.android.watch.iframeplayer.CustomWebView;
import com.anis.android.watch.iframeplayer.PlayerBridgeInterface;
import com.anis.android.watch.iframeplayer.PlayerListener;
import com.anis.android.watch.nativeplayer.NativeExoPlayerController;
import com.anis.android.watch.nativeplayer.PlayerStreamFetcher;
import com.anis.android.watch.nativeplayer.StreamFormat;
import com.anis.android.watch.nativeplayer.StreamingManifest;
import com.anis.android.watch.pipes.PipeHost;
import com.anis.android.watch.pipes.PipePlayRequest;
import com.anis.android.watch.pipes.PipeRegistry;
import com.anis.android.watch.pipes.PipesActivity;
import com.anis.android.watch.pipes.PlaybackPipe;
import com.anis.android.watch.reelviewer.ReelViewerActivity;

import com.anis.android.watch.scrappers.initialpage.InitialPageScrapperMain;
import com.anis.android.watch.scrappers.nextpage.NextPageScrapperMain;
import com.anis.android.watch.settings.SettingsActivity;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.search.SearchBar;
import com.google.android.material.search.SearchView;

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
    private boolean isNativeModeActive = false;
    private String currentVideoId = "";
    private JSONObject currentVideoDetails;
    private boolean currentVideoDetailsComplete = false;
    private PlaybackPipe activePlaybackPipe;
    private PipePlayRequest activePipeRequest;
    private com.google.android.material.bottomnavigation.BottomNavigationView bottomNav;
    private View moreContainer;
    private View searchBarContainer;
    private SearchBar searchBar;
    private SearchView materialSearchView;
    private FrameLayout bottomSheetLayout, webviewContainer;
    private int statusBarTopPx = 0;
    private int navBarBottomPx = 0;
    private int cutoutLeftPx = 0;
    private int cutoutTopPx = 0;
    private int cutoutRightPx = 0;
    private int cutoutBottomPx = 0;
    private View playerActionBar, controlsBottomBar;
    private BottomSheetBehavior<FrameLayout> bottomSheetBehavior;
    private boolean collapsingFromLandscape = false;
    private android.view.OrientationEventListener orientationResetListener;
    private int pendingOrientationReleaseTarget = Configuration.ORIENTATION_UNDEFINED;

    private RecyclerView videoRecyclerView;
    private RelativeLayout controls;
    private boolean isPlaying = false;
    private  boolean isMute = false;
    private static final int AUTO_HIDE_DELAY_MILLIS = 3000; // 3 seconds
    private static final int UNLOCK_PILL_DELAY_MILLIS = 2500;
    private static final int MINI_PLAYER_BAR_HEIGHT_DP = 68;
    private static final int MINI_PLAYER_VIDEO_WIDTH_DP = 104;
    private static final int MINI_PLAYER_BOTTOM_GAP_DP = 10;
    private com.google.android.material.card.MaterialCardView miniPlayerCard;
    private TextView miniPlayerTitle, miniPlayerSubtitle;
    private AppCompatImageButton miniPlayerPlayPauseBtn, miniPlayerCloseBtn;
    private LinearProgressIndicator miniPlayerProgress;
    private String currentVideoTitle = "";
    private String currentChannelName = "";
    private final Handler autoHideHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideControlsRunnable = this::hideControls;
    private final Runnable hideUnlockPillRunnable = this::hideUnlockPill;
    private boolean isPlayerControlsLocked = false;
    private View unlockPill;
    private TextView portraitDeckStatus;
    private com.google.android.material.button.MaterialButton portraitRewindBtn, portraitPlayPauseBtn,
            portraitForwardBtn, portraitSpeedBtn, portraitQualityBtn, portraitMuteBtn,
            portraitFullscreenBtn, portraitLockBtn, portraitPipBtn;
    private AppCompatImageButton settingsBtn,playPauseBtn, closePlayerBtn,muteBtn,lockUiBtn,resizeModeBtn,fullscreenBtn;
    private int nativeResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
    private View rightControlZone, leftControlZone;
    private long lastBufferUpdate = 0;
    private TextView currentTimeText, totalTimeText;
    private AppCompatSeekBar seekBar;
    private double currentSecond;
    private double totalDuration;
    private  boolean isLoading = false;
    private static final long NEXT_PAGE_COOLDOWN_MS = 1200L;
    private String inFlightFeedQuery = null;
    private String inFlightContinuationToken = null;
    private long lastNextPageRequestMs = 0L;
    private LinearProgressIndicator progressIndicator;


    private String currentQuality = "auto";
    private float currentPlaybackRate = 1.0f;
    private List<String> availableQualities = new ArrayList<>();
    private RecyclerView recyclerView;
    private SwipeRefreshLayout swipeRefreshLayout;
    private FeedAdapter feedAdapter;
    private List<FeedItem> feedItems = new ArrayList<>();

    private String continuationToken;
    private JSONObject innerTubeContext;
    private String innerTubeApiKey;
    private boolean hasMorePage = true;
    private SharedPreferences defaultPreferences;

    private Drawable defaultSearchNavIcon;
    private boolean isShowingSearchResults = false;
    private String currentSearchQuery;
    private List<FeedItem> savedFeedItems;
    private String savedContinuationToken;
    private JSONObject savedInnerTubeContext;
    private String savedInnerTubeApiKey;
    private boolean savedHasMorePage;
    private Parcelable savedRecyclerState;


    private final ActivityResultLauncher<Intent> historyLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == RESULT_OK) {
                            Intent data = result.getData();
                            if (data != null) {
                                String video_id = data.getStringExtra("video_id");
                                String channelThumb = data.getStringExtra("channel_thumb");
                                playNow(video_id,channelThumb,null);
                            }
                        }
                    });


    private int activeNavTabId = R.id.nav_home;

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
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (materialSearchView != null && materialSearchView.isShowing()) {
                    materialSearchView.hide();
                } else if (bottomSheetLayout != null
                        && bottomSheetLayout.getVisibility() == View.VISIBLE
                        && isLandscapeMode()) {
                    exitLandscapeFullscreen();
                } else if (bottomNav != null && bottomNav.getSelectedItemId() == R.id.nav_more) {
                    bottomNav.setSelectedItemId(R.id.nav_home);
                } else if (bottomSheetBehavior != null
                        && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
                    bottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                } else if (isShowingSearchResults) {
                    exitSearchResults();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
        setupButton();
        setupRecyclerView();
        addFligToDismiss();
        loadHomeFeedIfEnabled();
    }



    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("active_tab", bottomNav != null ? bottomNav.getSelectedItemId() : activeNavTabId);
        outState.putInt("BOTTOM_SHEET_STATE", bottomSheetBehavior.getState());

        // Save API key
        outState.putString("api_key", innerTubeApiKey);

        // Save context as string
        if (innerTubeContext != null) {
            outState.putString("inner_tube_context", innerTubeContext.toString());
        }
    }


    @Override
    protected void onStop() {
        super.onStop();
        if (!defaultPreferences.getBoolean("pref_background_playback", false)
                && (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !isInPictureInPictureMode())) {
            if (isNativeModeActive && nativePlayerController != null) {
                nativePlayerController.pause();
            } else if (webView != null) {
                webView.pauseVideo();
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (nativePlayerController != null) {
            nativePlayerController.release();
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
        PictureInPictureParams.Builder pipBuilder = new PictureInPictureParams.Builder()
                .setAspectRatio(new android.util.Rational(16, 9));
        enterPictureInPictureMode(pipBuilder.build());
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();

        if (webviewContainer.getVisibility() == View.VISIBLE
                && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            enterPictureInPictureSafe();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode,
                                              @NonNull Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);

        View descSection = findViewById(R.id.description_section);
        if (isInPictureInPictureMode) {
            if (getSupportActionBar() != null) getSupportActionBar().hide();
            hideControls();
            hideUnlockPill();
            if (videoRecyclerView != null) videoRecyclerView.setVisibility(View.GONE);
            if (bottomNav != null) bottomNav.setVisibility(View.GONE);
            if (searchBarContainer != null) searchBarContainer.setVisibility(View.GONE);
            if (miniPlayerCard != null) miniPlayerCard.setVisibility(View.GONE);
            if (descSection != null) descSection.setVisibility(View.GONE);
        } else {
            if (getSupportActionBar() != null) getSupportActionBar().show();
            if (videoRecyclerView != null) videoRecyclerView.setVisibility(View.VISIBLE);
            if (bottomNav != null) bottomNav.setVisibility(View.VISIBLE);
            if (searchBarContainer != null) searchBarContainer.setVisibility(View.VISIBLE);
            if (bottomSheetBehavior != null) {
                adjustWebViewContainerLayout(bottomSheetBehavior.getState());
            }
            SystemUiUtils.setSystemBarsVisible(this, !isLandscapeMode());
            applyPlayerControlsSafeInsets();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        SystemUiUtils.setSystemBarsVisible(this, newConfig.orientation != Configuration.ORIENTATION_LANDSCAPE);
        int currentState = bottomSheetBehavior.getState();
        if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            if (bottomSheetLayout.getVisibility() == View.VISIBLE
                    && currentState != BottomSheetBehavior.STATE_EXPANDED) {
                currentState = BottomSheetBehavior.STATE_EXPANDED;
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
        } else if (newConfig.orientation == Configuration.ORIENTATION_PORTRAIT) {
            if (collapsingFromLandscape) {
                collapsingFromLandscape = false;
            } else if (bottomSheetLayout.getVisibility() == View.VISIBLE) {
                currentState = BottomSheetBehavior.STATE_EXPANDED;
                bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
        }
        adjustWebViewContainerLayout(currentState);
        applyNativeResizeMode();
        updateFullscreenButton();
        applyPlayerControlsSafeInsets();
        bottomSheetLayout.post(() -> {
            SystemUiUtils.setSystemBarsVisible(this, !isLandscapeMode());
            View mainView = findViewById(R.id.main);
            if (mainView != null) {
                androidx.core.view.ViewCompat.requestApplyInsets(mainView);
            }
            adjustWebViewContainerLayout(bottomSheetBehavior.getState());
            applyNativeResizeMode();
            updateFullscreenButton();
            applyPlayerControlsSafeInsets();
        });
    }



    private void setupToolbar() {
        bottomNav = findViewById(R.id.bottom_nav);
        moreContainer = findViewById(R.id.more_container);
        searchBarContainer = findViewById(R.id.search_bar_container);
        searchBar = findViewById(R.id.search_bar);
        materialSearchView = findViewById(R.id.search_view);
        defaultSearchNavIcon = searchBar.getNavigationIcon();
        materialSearchView.getEditText().setOnEditorActionListener((v, actionId, event) -> {
            String query = materialSearchView.getText().toString().trim();
            if (!query.isEmpty()) {
                performSearch(query);
            }
            return true;
        });
    }

    private void setupDrawer() {
        View swipeRefresh = findViewById(R.id.swipe_refresh_layout);
        if (bottomNav != null) {
            bottomNav.post(() -> {
                int h = bottomNav.getHeight();
                if (videoRecyclerView != null) {
                    videoRecyclerView.setPadding(0, 0, 0, h);
                }
                if (moreContainer != null) {
                    moreContainer.setPadding(0, 0, 0, h);
                }
            });
            bottomNav.setOnItemSelectedListener(item -> {
                int id = item.getItemId();
                activeNavTabId = id;
                boolean showMore = id == R.id.nav_more;
                if (swipeRefresh != null) {
                    swipeRefresh.setVisibility(showMore ? View.GONE : View.VISIBLE);
                }
                if (moreContainer != null) {
                    moreContainer.setVisibility(showMore ? View.VISIBLE : View.GONE);
                }
                slideUpBottomNav();
                return id == R.id.nav_home || id == R.id.nav_more;
            });
            bottomNav.setSelectedItemId(activeNavTabId);
        }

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

        View drawerHistory = findViewById(R.id.drawer_history);
        if (drawerHistory != null) {
            drawerHistory.setOnClickListener(v -> historyLauncher.launch(new Intent(this, HistoryActivity.class)));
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

        View drawerPipes = findViewById(R.id.drawer_pipes);
        if (drawerPipes != null) {
            drawerPipes.setOnClickListener(v -> startActivity(new Intent(this, PipesActivity.class)));
        }

        View drawerExit = findViewById(R.id.drawer_exit);
        if (drawerExit != null) {
            drawerExit.setOnClickListener(v -> finishAffinity());
        }
    }

    private void snapshotPreSearchState() {
        savedFeedItems = new ArrayList<>(feedItems);
        savedContinuationToken = continuationToken;
        savedHasMorePage = hasMorePage;
        savedInnerTubeContext = innerTubeContext;
        savedInnerTubeApiKey = innerTubeApiKey;
        if (recyclerView != null && recyclerView.getLayoutManager() != null) {
            savedRecyclerState = recyclerView.getLayoutManager().onSaveInstanceState();
        }
    }

    private void setSearchResultsMode(boolean active, @Nullable String query) {
        isShowingSearchResults = active;
        currentSearchQuery = active ? query : null;
        if (active) {
            searchBar.setText(query != null ? query : "");
            searchBar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
            searchBar.setNavigationContentDescription("Back");
            searchBar.setNavigationOnClickListener(v -> exitSearchResults());
        } else {
            searchBar.setText("");
            materialSearchView.setText("");
            searchBar.setNavigationIcon(defaultSearchNavIcon);
            searchBar.setNavigationContentDescription(null);
            searchBar.setNavigationOnClickListener(v -> materialSearchView.show());
        }
    }

    private void exitSearchResults() {
        if (!isShowingSearchResults) return;

        isLoading = false;
        progressIndicator.setVisibility(View.GONE);

        feedItems.clear();
        if (savedFeedItems != null) {
            feedItems.addAll(savedFeedItems);
        }
        feedAdapter.notifyDataSetChanged();

        continuationToken = savedContinuationToken;
        hasMorePage = savedHasMorePage;
        innerTubeContext = savedInnerTubeContext;
        innerTubeApiKey = savedInnerTubeApiKey;

        if (recyclerView != null && recyclerView.getLayoutManager() != null && savedRecyclerState != null) {
            recyclerView.getLayoutManager().onRestoreInstanceState(savedRecyclerState);
        }

        savedFeedItems = null;
        savedRecyclerState = null;

        setSearchResultsMode(false, null);
    }

    private void loadHomeFeedIfEnabled() {
        if (!defaultPreferences.getBoolean("pref_home_feed", true)) {
            return;
        }
        if (HomeFeedCache.hasCachedFeed()) {
            List<FeedItem> cachedItems = HomeFeedCache.getFeedItems();
            if (cachedItems != null) {
                feedItems.clear();
                feedItems.addAll(cachedItems);
                feedAdapter.notifyDataSetChanged();
                continuationToken = HomeFeedCache.getContinuationToken();
                hasMorePage = HomeFeedCache.hasMorePage();
                innerTubeContext = HomeFeedCache.getInnerTubeContext();
                innerTubeApiKey = HomeFeedCache.getInnerTubeApiKey();
                recyclerView.setVisibility(View.VISIBLE);
                return;
            }
        }
        refreshHomeFeed(false);
    }

    private void refreshHomeFeed(boolean fromSwipeRefresh) {
        if (!defaultPreferences.getBoolean("pref_home_feed", true)) {
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
            return;
        }
        HistoryManager historyManager = new HistoryManager(this);
        String seedQuery = HomeFeedQueryBuilder.buildSeedQuery(
                historyManager.getSearchHistory(),
                historyManager.getWatchHistory());
        if (seedQuery != null && !seedQuery.isEmpty()) {
            executeFeedQuery(seedQuery, false, fromSwipeRefresh);
        } else if (swipeRefreshLayout != null) {
            swipeRefreshLayout.setRefreshing(false);
        }
    }

    private void performSearch(String query) {
        if (!isShowingSearchResults) {
            snapshotPreSearchState();
        }
        if (defaultPreferences.getBoolean("pref_search_history", true)) {
            HistoryManager historyManager = new HistoryManager(MainActivity.this);
            historyManager.saveSearchHistory(query);
        }
        setSearchResultsMode(true, query);
        materialSearchView.hide();
        executeFeedQuery(query, true, false);
    }

    private void executeFeedQuery(String query, boolean isUserSearch, boolean fromSwipeRefresh) {
        String normalizedQuery = query != null ? query.trim() : "";
        if (!normalizedQuery.isEmpty() && normalizedQuery.equals(inFlightFeedQuery)) {
            return;
        }
        inFlightFeedQuery = normalizedQuery;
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
                            inFlightFeedQuery = null;
                            continuationToken = result.optString("continuation", "");
                            hasMorePage = !continuationToken.isEmpty();
                            JSONObject ytcfg = result.optJSONObject("ytcfg");
                            if (ytcfg != null) {
                                innerTubeContext = ytcfg.optJSONObject("INNERTUBE_CONTEXT");
                                innerTubeApiKey = ytcfg.optString("INNERTUBE_API_KEY");
                            }
                            handleVideoAndReelObjects(result, true);
                        });
                    }

                    @Override
                    public void onScrapError(Exception e) {
                        runOnUiThread(() -> {
                            inFlightFeedQuery = null;
                            isLoading = false;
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

    private void viewFinding() {
        webviewContainer = findViewById(R.id.sixteen_by_nine_container);
        bottomSheetLayout = findViewById(R.id.bottomSheetLayout);
        videoRecyclerView = findViewById(R.id.recycler_view_video_items);
        webView = findViewById(R.id.webview);
        exoPlayerView = findViewById(R.id.exo_player_view);
        nativeLoadingIndicator = findViewById(R.id.native_player_loading);
        miniPlayerCard = findViewById(R.id.mini_player_card);
        miniPlayerTitle = findViewById(R.id.mini_player_title);
        miniPlayerSubtitle = findViewById(R.id.mini_player_subtitle);
        miniPlayerPlayPauseBtn = findViewById(R.id.mini_player_play_pause);
        miniPlayerCloseBtn = findViewById(R.id.mini_player_close);
        miniPlayerProgress = findViewById(R.id.mini_player_progress);
        controls = findViewById(R.id.controls);
        unlockPill = findViewById(R.id.unlock_pill);
        playerActionBar = findViewById(R.id.player_action_bar);
        controlsBottomBar = findViewById(R.id.controls_bottom_bar);
        settingsBtn = findViewById(R.id.player_settings);
        closePlayerBtn = findViewById(R.id.close_player);
        muteBtn = findViewById(R.id.mute_button);
        resizeModeBtn = findViewById(R.id.resize_mode_button);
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
                        runOnUiThread(() ->
                                Toast.makeText(MainActivity.this, "Player Ready", Toast.LENGTH_SHORT).show());
                    }

                    @Override
                    public void onStateChange(String newState) {
                        switch (newState) {
                            case "PLAYING":
                                updatePlayPauseUi(true);
                                if (defaultPreferences.getBoolean("show_custom_controls",true)){
                                    runOnUiThread(() -> showControls());
                                }
                                break;

                            case "PAUSED":
                            case "ENDED":
                            case "BUFFERING":
                            case "UNSTARTED":
                            case "CUED":
                                updatePlayPauseUi(false);
                                break;
                        }

                    }

                    @Override public void onPlaybackQualityChange(String quality) {
                        currentQuality = quality;
                        runOnUiThread(() -> updatePortraitDeckStatus());
                    }
                    @Override public void onPlaybackRateChange(float rate) {
                        currentPlaybackRate = rate;
                        runOnUiThread(() -> updatePortraitDeckStatus());
                    }
                    @Override public void onError(int errorCode) {
                        String message = formatYouTubeError(errorCode);
                        Log.e("MainActivity", "YouTube player error " + errorCode + ": " + message);
                        runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show());
                    }
                    @Override public void onApiChange() {}
                    @Override public void onVideoDuration(double duration) {
                        totalDuration = duration;
                        runOnUiThread(() -> {
                            seekBar.setMax(1000);
                            totalTimeText.setText(formatTime(totalDuration));
                        });


                    }
                    @Override public void onVideoCurrentTime(double currentTime) {
                        currentSecond = currentTime;
                        if (totalDuration > 0) {
                            int progress = (int) ((currentSecond / totalDuration) * 1000);
                            runOnUiThread(() -> {
                                seekBar.setProgress(progress);
                                if (miniPlayerProgress != null) {
                                    miniPlayerProgress.setProgressCompat(progress, false);
                                }
                                currentTimeText.setText(formatTime(currentSecond));
                            });
                        }


                    }
                    @Override public void onVideoLoadedFraction(double fraction) {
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




        boolean backgroundPlayback = defaultPreferences.getBoolean("pref_background_playback", false);
        webView.setBackGroundPlayback(backgroundPlayback);

        String html ="";


        if (defaultPreferences.getBoolean("show_custom_controls",true)){
            showControls();
            webView.setWebviewInteraction(false);
            webviewContainer.setFocusable(true);
            webviewContainer.setClickable(true);
            leftControlZone.setVisibility(View.VISIBLE);
            rightControlZone.setVisibility(View.VISIBLE);
            html = FileUtils.loadHtmlFromRaw(this)
                    .replace("<<injectedPlayerVars>>", "{"
                            + "'autoplay': 1,"           // don't autoplay
                            + "'controls': 0,"           // hide or show controls
                            + "'rel': 0,"                // don't show related videos
                            + "'modestbranding': 1,"     // minimal branding
                            + "'iv_load_policy': 3,"     // hide annotations
                            + "'loop': 0,"               // no loop initially
                            + "'disablekb': 1,"          // disable keyboard controls
                            + "'fs': 0,"                 // hide fullscreen button
                            + "'cc_load_policy': 0,"     // no captions
                            + "'playsinline': 1,"        // play inline on iOS
                            + "'enablejsapi': 1"         // allow JavaScript API control
                            + "}")
                    .replace("<<injectedVideoId>>", "''"); // no video initially




        } else {
            hideControls();
            webView.setWebviewInteraction(true);
            webviewContainer.setFocusable(false);
            webviewContainer.setClickable(false);
            leftControlZone.setVisibility(View.GONE);
            rightControlZone.setVisibility(View.GONE);
            html  = FileUtils.loadHtmlFromRaw(this)
                    .replace("<<injectedPlayerVars>>", "{"
                            + "'autoplay': 1,"           // don't autoplay
                            + "'controls': 1,"           // hide or show controls
                            + "'rel': 0,"                // don't show related videos
                            + "'modestbranding': 1,"     // minimal branding
                            + "'iv_load_policy': 3,"     // hide annotations
                            + "'loop': 0,"               // no loop initially
                            + "'disablekb': 1,"          // disable keyboard controls
                            + "'fs': 0,"                 // hide fullscreen button
                            + "'cc_load_policy': 0,"     // no captions
                            + "'playsinline': 1,"        // play inline on iOS
                            + "'enablejsapi': 1"         // allow JavaScript API control
                            + "}")
                    .replace("<<injectedVideoId>>", "''"); // no video initially
        }



        webView.loadDataWithBaseURL("https://" + getPackageName(), html, "text/html", "UTF-8", null);

        nativePlayerController = new NativeExoPlayerController(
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
                            if (playing && defaultPreferences.getBoolean("show_custom_controls", true)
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
        nativePlayerController.attachPlayerView(exoPlayerView);
    }

    private void setupButton() {
        playPauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlayPause();
            }
        });
        closePlayerBtn.setOnClickListener(v -> dismissMiniPlayer());
        if (miniPlayerPlayPauseBtn != null) {
            miniPlayerPlayPauseBtn.setOnClickListener(v -> togglePlayPause());
        }
        if (miniPlayerCloseBtn != null) {
            miniPlayerCloseBtn.setOnClickListener(v -> dismissMiniPlayer());
        }
        if (miniPlayerCard != null) {
            miniPlayerCard.setOnClickListener(v -> expandMiniPlayer());
        }



        settingsBtn.setOnClickListener(v -> showPlayerSettingsDialog());
        if (resizeModeBtn != null) {
            resizeModeBtn.setOnClickListener(v -> toggleNativeResizeMode());
        }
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
        applyNativeResizeMode();

        muteBtn.setOnClickListener(v -> toggleMute());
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
        GestureDetector leftDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (isPlayerControlsLocked) {
                    showUnlockPill();
                    return true;
                }
                seekBySeconds(-10);
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (isPlayerControlsLocked) {
                    showUnlockPill();
                    return true;
                }
                if (controls.getVisibility() == View.VISIBLE) {
                    hideControls();
                } else {
                    showControls();
                }
                return true;
            }
        });

        GestureDetector rightDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (isPlayerControlsLocked) {
                    showUnlockPill();
                    return true;
                }
                seekBySeconds(10);
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (isPlayerControlsLocked) {
                    showUnlockPill();
                    return true;
                }
                if (controls.getVisibility() == View.VISIBLE) {
                    hideControls();
                } else {
                    showControls();
                }
                return true;
            }
        });









        leftControlZone.setOnTouchListener((v, event) -> leftDetector.onTouchEvent(event));
        rightControlZone.setOnTouchListener((v, event) -> rightDetector.onTouchEvent(event));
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
        String speedText = currentPlaybackRate == 1.0f ? "Normal (1.0x)" : currentPlaybackRate + "x";
        String resLabel = nativePlayerController.getActiveQualitySummary();
        String videoCodecLabel = StreamingManifest.AUTO.equalsIgnoreCase(nativePlayerController.getPreferredVideoCodec())
                ? "Auto" : nativePlayerController.getPreferredVideoCodec();
        StreamFormat activeAudio = nativePlayerController.getActiveAudioFormat();
        String audioLabel = activeAudio != null
                ? activeAudio.getAudioDisplayLabel()
                : (StreamingManifest.AUTO.equalsIgnoreCase(nativePlayerController.getPreferredAudioCodec())
                        ? "Auto" : nativePlayerController.getPreferredAudioCodec());

        String[] options = {
                "Resolution (" + resLabel + ")",
                "Video Codec (" + videoCodecLabel + ")",
                "Exact Video Stream",
                "Audio Stream (" + audioLabel + ")",
                "Playback Speed (" + speedText + ")"
        };

        new MaterialAlertDialogBuilder(this)
                .setTitle("Native Player Settings")
                .setItems(options, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            showNativeResolutionDialog();
                            break;
                        case 1:
                            showNativeVideoCodecDialog();
                            break;
                        case 2:
                            showNativeExactFormatDialog();
                            break;
                        case 3:
                            showNativeAudioFormatDialog();
                            break;
                        case 4:
                            showSpeedDialog();
                            break;
                    }
                })
                .show();
    }

    private void showNativeResolutionDialog() {
        List<String> resolutions = nativePlayerController.getAvailableResolutions();
        List<String> values = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        values.add(StreamingManifest.AUTO);
        labels.add("Auto (Best <= 1080p)");
        for (String res : resolutions) {
            values.add(res);
            labels.add(res);
        }

        String currentPref = nativePlayerController.getPreferredResolution();
        int checked = 0;
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).equalsIgnoreCase(currentPref)) {
                checked = i;
                break;
            }
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Select Resolution")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, which) -> {
                    nativePlayerController.selectResolution(values.get(which));
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void showNativeVideoCodecDialog() {
        List<String> codecs = nativePlayerController.getAvailableVideoCodecs();
        List<String> values = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        values.add(StreamingManifest.AUTO);
        labels.add("Auto (Best available)");
        for (String codec : codecs) {
            values.add(codec);
            labels.add(codec);
        }

        String currentPref = nativePlayerController.getPreferredVideoCodec();
        int checked = 0;
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).equalsIgnoreCase(currentPref)) {
                checked = i;
                break;
            }
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Prefer Video Codec")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, which) -> {
                    nativePlayerController.selectVideoCodec(values.get(which));
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void showNativeExactFormatDialog() {
        StreamingManifest manifest = nativePlayerController.getCurrentManifest();
        if (manifest == null) {
            Toast.makeText(this, "No stream formats loaded yet", Toast.LENGTH_SHORT).show();
            return;
        }
        List<StreamFormat> formats = !manifest.videoFormats.isEmpty()
                ? manifest.videoFormats
                : manifest.muxedFormats;
        if (formats.isEmpty()) {
            Toast.makeText(this, "Using adaptive manifest stream", Toast.LENGTH_SHORT).show();
            return;
        }

        StreamFormat active = nativePlayerController.getActiveVideoFormat();
        String[] labels = new String[formats.size()];
        int checked = -1;
        for (int i = 0; i < formats.size(); i++) {
            StreamFormat fmt = formats.get(i);
            labels[i] = fmt.getVideoDisplayLabel() + " [itag " + fmt.itag + "]";
            if (active != null && active.itag == fmt.itag) {
                checked = i;
            }
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Exact Video Format")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    nativePlayerController.selectExactVideoFormat(formats.get(which));
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void showNativeAudioFormatDialog() {
        StreamingManifest manifest = nativePlayerController.getCurrentManifest();
        if (manifest == null || manifest.audioFormats.isEmpty()) {
            Toast.makeText(this, "No separate audio formats available", Toast.LENGTH_SHORT).show();
            return;
        }
        List<StreamFormat> audioFormats = manifest.audioFormats;
        StreamFormat active = nativePlayerController.getActiveAudioFormat();
        String[] labels = new String[audioFormats.size()];
        int checked = -1;
        for (int i = 0; i < audioFormats.size(); i++) {
            StreamFormat fmt = audioFormats.get(i);
            labels[i] = fmt.getAudioDisplayLabel() + " [itag " + fmt.itag + "]";
            if (active != null && active.itag == fmt.itag) {
                checked = i;
            }
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Select Audio Stream")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    nativePlayerController.selectExactAudioFormat(audioFormats.get(which));
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                .show();
    }

    private void showSpeedDialog() {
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
                    if (isNativeModeActive && nativePlayerController != null) {
                        nativePlayerController.setPlaybackSpeed((float) rate);
                    } else {
                        webView.setPlaybackRate(rate);
                    }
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
                int baseMargin = dpToPx(8);
                lp.topMargin = baseMargin + systemBars.top;
                searchBarContainer.setLayoutParams(lp);
            }
            navBarBottomPx = systemBars.bottom;
            if (videoRecyclerView != null) {
                int bottomNavH = bottomNav != null ? bottomNav.getHeight() : 0;
                videoRecyclerView.setPadding(0, 0, 0, Math.max(systemBars.bottom, bottomNavH));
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
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.colorBackground, tv, true);
        return tv.data;
    }

    private int computeMiniPlayerPeekHeight() {
        int bottomNavH = (bottomNav != null && bottomNav.getVisibility() == View.VISIBLE && bottomNav.getHeight() > 0)
                ? bottomNav.getHeight()
                : navBarBottomPx;
        return dpToPx(MINI_PLAYER_BAR_HEIGHT_DP + MINI_PLAYER_BOTTOM_GAP_DP) + bottomNavH;
    }

    private void expandMiniPlayer() {
        if (bottomSheetBehavior != null) {
            bottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        }
    }

    private void dismissMiniPlayer() {
        if (isNativeModeActive && nativePlayerController != null) {
            nativePlayerController.stopAndClear();
            if (nativeLoadingIndicator != null) {
                nativeLoadingIndicator.setVisibility(View.GONE);
            }
        } else if (webView != null) {
            webView.pauseVideo();
        }
        setPlayerControlsLocked(false);
        updatePlayPauseUi(false);
        bottomSheetLayout.setVisibility(View.GONE);
        if (isLandscapeMode()) {
            exitLandscapeFullscreen();
        } else {
            clearOrientationOverride();
        }
        SystemUiUtils.setSystemBarsVisible(this, true);
    }

    private void updateMiniPlayerMetadata() {
        if (miniPlayerTitle != null) {
            miniPlayerTitle.setText(currentVideoTitle != null && !currentVideoTitle.isEmpty()
                    ? currentVideoTitle
                    : "Playing video");
        }
        if (miniPlayerSubtitle != null) {
            StringBuilder sub = new StringBuilder();
            if (currentChannelName != null && !currentChannelName.isEmpty()) {
                sub.append(currentChannelName);
            }
            if (isNativeModeActive && nativePlayerController != null) {
                String q = nativePlayerController.getActiveQualitySummary();
                if (q != null && !q.isEmpty()) {
                    if (sub.length() > 0) sub.append(" • ");
                    sub.append(q);
                }
            }
            miniPlayerSubtitle.setText(sub.toString());
            miniPlayerSubtitle.setVisibility(sub.length() > 0 ? View.VISIBLE : View.GONE);
        }
    }

    private void configureBottomSheet(Bundle savedInstanceState) {
        bottomSheetLayout.setVisibility(View.GONE);
        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheetLayout);
        if (bottomSheetBehavior instanceof com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior) {
            com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?> miniBehavior =
                    (com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?>) bottomSheetBehavior;
            miniBehavior.setTouchTargetView(miniPlayerCard != null ? miniPlayerCard : webviewContainer);
            miniBehavior.setFullscreenSwipeTargetView(findViewById(R.id.player_stage_container));
            miniBehavior.setOnSwipeUpListener(this::enterLandscapeFullscreen);
        }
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
                if (newState == BottomSheetBehavior.STATE_COLLAPSED) {
                    if (isPlayerControlsLocked) {
                        setPlayerControlsLocked(false);
                    }
                    if (isLandscapeMode()) {
                        collapsingFromLandscape = true;
                        exitLandscapeFullscreen();
                    }
                    applySlideState(0f);
                    addFligToDismiss();
                } else if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    applySlideState(1f);
                    webView.setOnTouchListener(null);
                    if (defaultPreferences.getBoolean("show_custom_controls", true) && controls != null) {
                        controls.setAlpha(1f);
                    }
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
            bottomSheetLayout.post(() ->
                    bottomSheetBehavior.setState(savedState));
        }
    }




    private void addFligToDismiss(){
        GestureDetector swipeDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {

            private static final int SWIPE_THRESHOLD = 90;
            private static final int SWIPE_VELOCITY_THRESHOLD = 100;

            @Override
            public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                if (bottomSheetBehavior != null && bottomSheetBehavior.getState() == BottomSheetBehavior.STATE_COLLAPSED) {
                    expandMiniPlayer();
                    return true;
                }
                return false;
            }

            @Override
            public boolean onFling(@Nullable MotionEvent e1, @NonNull MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null) return false;

                float diffX = e2.getX() - e1.getX();
                float diffY = e2.getY() - e1.getY();

                if (Math.abs(diffX) > Math.abs(diffY)
                        && Math.abs(diffX) > SWIPE_THRESHOLD
                        && Math.abs(velocityX) > SWIPE_VELOCITY_THRESHOLD) {
                    dismissMiniPlayer();
                    return true;
                }
                return false;
            }
        });

        if (miniPlayerCard != null) {
            miniPlayerCard.setOnTouchListener((v, event) -> swipeDetector.onTouchEvent(event));
        }
        if(bottomSheetBehavior.getState()!=BottomSheetBehavior.STATE_EXPANDED){
            if (!defaultPreferences.getBoolean("show_custom_controls",true)){
                webView.setOnTouchListener((v, event) -> swipeDetector.onTouchEvent(event));
            }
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

        applySlideState(newState == BottomSheetBehavior.STATE_COLLAPSED ? 0f : 1f);
    }

    private void applySlideState(float t) {
        View descSection = findViewById(R.id.description_section);
        View bottomSheetLl = findViewById(R.id.bottom_sheet_ll);
        View mainView = findViewById(R.id.main);
        boolean isLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        int maxW = webviewContainer.getWidth();
        if (maxW <= 0) {
            maxW = (mainView != null && mainView.getWidth() > 0)
                    ? mainView.getWidth()
                    : getResources().getDisplayMetrics().widthPixels;
        }
        int maxH = webviewContainer.getHeight();
        if (maxH <= 0) {
            maxH = Math.round(maxW * 9f / 16f);
        }

        if (isLandscape && t > 0.9f) {
            webviewContainer.setPivotX(0f);
            webviewContainer.setPivotY(0f);
            webviewContainer.setScaleX(1f);
            webviewContainer.setScaleY(1f);
            webviewContainer.setTranslationX(0f);
            webviewContainer.setTranslationY(0f);
            webviewContainer.setClipToOutline(false);
        } else {
            float minScale = Math.min(1f, (float) dpToPx(MINI_PLAYER_VIDEO_WIDTH_DP) / maxW);
            float scale = minScale + (1f - minScale) * t;

            webviewContainer.setPivotX(0f);
            webviewContainer.setPivotY(0f);
            webviewContainer.setScaleX(scale);
            webviewContainer.setScaleY(scale);
            webviewContainer.setTranslationX(dpToPx(18) * (1f - t));
            webviewContainer.setTranslationY(dpToPx(5) * (1f - t));

            if (t < 0.99f) {
                final float cornerPx = dpToPx(10) * (1f - t) / Math.max(0.1f, scale);
                webviewContainer.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, android.graphics.Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerPx);
                    }
                });
                webviewContainer.setClipToOutline(true);
            } else {
                webviewContainer.setClipToOutline(false);
            }
        }

        if (miniPlayerCard != null) {
            miniPlayerCard.setVisibility(t >= 0.98f ? View.GONE : View.VISIBLE);
            miniPlayerCard.setAlpha(Math.max(0f, Math.min(1f, 1f - t * 1.4f)));
        }

        if (controls != null && defaultPreferences.getBoolean("show_custom_controls", true)) {
            if (t < 0.55f) {
                controls.setVisibility(View.GONE);
                controls.setAlpha(0f);
            } else {
                controls.setAlpha(Math.min(1f, (t - 0.55f) / 0.45f));
            }
        }

        if (bottomSheetLl != null) {
            bottomSheetLl.setTranslationY(isLandscape ? 0f : statusBarTopPx * t);
        }

        int bgColor = isLandscape ? android.graphics.Color.BLACK : resolveThemeBackgroundColor();
        bottomSheetLayout.setBackgroundColor(t <= 0f
                ? android.graphics.Color.TRANSPARENT
                : androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, Math.round(255 * t)));

        if (descSection != null) {
            if (isLandscape) {
                descSection.setVisibility(View.GONE);
            } else {
                float minScale = Math.min(1f, (float) dpToPx(MINI_PLAYER_VIDEO_WIDTH_DP) / maxW);
                float scale = minScale + (1f - minScale) * t;
                descSection.setVisibility(t <= 0f ? View.INVISIBLE : View.VISIBLE);
                descSection.setAlpha(t);
                descSection.setTranslationY(maxH * (scale - 1f));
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
    }

    private void updatePortraitDeckStatus() {
        String speedLabel = currentPlaybackRate == 1.0f ? "1.0x" : currentPlaybackRate + "x";
        String qualityLabel;
        if (isNativeModeActive && nativePlayerController != null) {
            String q = nativePlayerController.getActiveQualitySummary();
            qualityLabel = (q != null && !q.isEmpty()) ? q : "Auto";
        } else {
            qualityLabel = formatQualityLabel(currentQuality);
        }
        if (portraitSpeedBtn != null) {
            portraitSpeedBtn.setText(speedLabel);
        }
        if (portraitQualityBtn != null) {
            portraitQualityBtn.setText(qualityLabel);
        }
        if (portraitDeckStatus != null) {
            String pipeTag = isNativeModeActive ? "ExoPlayer" : "IFrame";
            portraitDeckStatus.setText(pipeTag + " • " + qualityLabel + " • " + speedLabel);
        }
    }

    private void setPlayerControlsLocked(boolean locked) {
        isPlayerControlsLocked = locked;
        if (bottomSheetBehavior != null) {
            bottomSheetBehavior.setDraggable(!locked);
            if (bottomSheetBehavior instanceof com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior) {
                ((com.anis.android.watch.home.homeutils.MiniPlayerBottomSheetBehavior<?>) bottomSheetBehavior)
                        .setSwipeUpEnabled(!locked);
            }
        }
        if (portraitLockBtn != null) {
            portraitLockBtn.setIconResource(locked ? R.drawable.ic_lock_open : R.drawable.ic_lock);
            portraitLockBtn.setText(locked ? "Unlock" : "Lock");
        }
        if (locked) {
            hideControls();
            showUnlockPill();
        } else {
            hideUnlockPill();
        }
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
        if (isPlaying) {
            webView.pauseVideo();
        } else {
            webView.playVideo();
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
        } else if (video != null) {
            channelThumbnail = video.channelThumbnail;
            videoId = video.id;
            currentVideoTitle = video.title != null ? video.title : "";
            currentChannelName = video.channelName != null ? video.channelName : "";
            if (defaultPreferences.getBoolean("pref_watch_history", true)) {
                HistoryManager historyManager = new HistoryManager(MainActivity.this);
                historyManager.saveWatchHistory(videoId, video.title, video.thumbnailUrl, video.channelName, video.channelThumbnail, video.duration, video.views);
            }
        }
        setPlayerControlsLocked(false);
        currentVideoId = videoId;
        currentVideoDetails = null;
        currentVideoDetailsComplete = false;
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
    private void setupRecyclerView() {
        recyclerView = findViewById(R.id.recycler_view_video_items);

        // Use LinearLayoutManager for vertical scrolling
        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        recyclerView.setLayoutManager(layoutManager);

        feedAdapter = new FeedAdapter(this, feedItems, new FeedAdapter.OnItemClickListener() {
            @Override
            public void onVideoClick(MediaItem video) {
                playNow(null,null,video);
            }

            @Override
            public void onReelClick(List<MediaItem> reelList, int position) {
                if ("shelf".equals(defaultPreferences.getString("pref_shorts_mode", "shelf"))) {
                    Intent intent = new Intent(MainActivity.this, ReelViewerActivity.class);
                    intent.putParcelableArrayListExtra("reel_list", new ArrayList<>(reelList));
                    intent.putExtra("clicked_position", position);
                    intent.putExtra("api_key", innerTubeApiKey);
                    if (innerTubeContext != null) {
                        intent.putExtra("inner_tube_context", innerTubeContext.toString());
                    }
                    startActivity(intent);
                } else {
                    playNow(null, null, reelList.get(position));
                }
            }

        });




        recyclerView.setAdapter(feedAdapter);

        swipeRefreshLayout = findViewById(R.id.swipe_refresh_layout);
        swipeRefreshLayout.setOnRefreshListener(() -> {
            if (isShowingSearchResults && currentSearchQuery != null && !currentSearchQuery.isEmpty()) {
                executeFeedQuery(currentSearchQuery, true, true);
            } else {
                refreshHomeFeed(true);
            }
        });

        // --- Infinite scroll setup ---
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);

                if (dy <= 0) return; // Only trigger on downward scroll

                int visibleItemCount = layoutManager.getChildCount();
                int totalItemCount = layoutManager.getItemCount();
                int firstVisibleItemPosition = layoutManager.findFirstVisibleItemPosition();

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
                                inFlightContinuationToken = null;
                                isLoading = false;
                                progressIndicator.setVisibility(View.GONE);
                                Log.e("MainActivity", "Next page load failed: " + e.getMessage());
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
                if (!scrapedTitle.isEmpty()) currentVideoTitle = scrapedTitle;
                if (!scrapedChannel.isEmpty()) currentChannelName = scrapedChannel;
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
        setPlayerControlsLocked(false);
        requestOrientationWithAutoRelease(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    private void clearOrientationOverride() {
        pendingOrientationReleaseTarget = Configuration.ORIENTATION_UNDEFINED;
        if (orientationResetListener != null) {
            orientationResetListener.disable();
        }
        if (getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    /**
     * Applies an explicit portrait/landscape request and automatically releases back to
     * SCREEN_ORIENTATION_UNSPECIFIED once the physical device aligns with that target,
     * preserving system auto-rotate without bouncing immediately back.
     */
    private void requestOrientationWithAutoRelease(int requestedOrientation) {
        setRequestedOrientation(requestedOrientation);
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
                        return;
                    }
                    boolean physicalPortrait = orientation <= 25 || orientation >= 335;
                    boolean physicalLandscape = (orientation >= 65 && orientation <= 115)
                            || (orientation >= 245 && orientation <= 295);
                    if ((pendingOrientationReleaseTarget == Configuration.ORIENTATION_PORTRAIT && physicalPortrait)
                            || (pendingOrientationReleaseTarget == Configuration.ORIENTATION_LANDSCAPE && physicalLandscape)) {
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

    @OptIn(markerClass = UnstableApi.class)
    private void toggleNativeResizeMode() {
        if (!isNativeModeActive || exoPlayerView == null || !isLandscapeMode()) return;
        nativeResizeMode = (nativeResizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT)
                ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                : AspectRatioFrameLayout.RESIZE_MODE_FIT;
        applyNativeResizeMode();
        restartAutoHideTimer();
        Toast.makeText(
                this,
                nativeResizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        ? "Zoomed to fill"
                        : "Fit to screen",
                Toast.LENGTH_SHORT
        ).show();
    }

    @OptIn(markerClass = UnstableApi.class)
    private void applyNativeResizeMode() {
        boolean isLandscape = isLandscapeMode();
        if (exoPlayerView != null) {
            exoPlayerView.setResizeMode(isLandscape ? nativeResizeMode : AspectRatioFrameLayout.RESIZE_MODE_FIT);
        }
        if (resizeModeBtn != null) {
            resizeModeBtn.setVisibility(isNativeModeActive && isLandscape ? View.VISIBLE : View.GONE);
            boolean isZoomed = nativeResizeMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
            resizeModeBtn.setImageResource(isZoomed ? R.drawable.ic_zoom_fit : R.drawable.ic_zoom_fill);
            resizeModeBtn.setContentDescription(isZoomed ? "Fit to screen" : "Zoom to fill");
        }
    }

    private void showIframeSurface(String videoId) {
        isNativeModeActive = false;
        applyNativeResizeMode();
        updatePortraitDeckStatus();
        if (nativePlayerController != null) {
            nativePlayerController.stopAndClear();
        }
        if (exoPlayerView != null) {
            exoPlayerView.setVisibility(View.GONE);
        }
        if (nativeLoadingIndicator != null) {
            nativeLoadingIndicator.setVisibility(View.GONE);
        }
        if (webView != null) {
            webView.setVisibility(View.VISIBLE);
        }
        boolean useCustomControls = defaultPreferences.getBoolean("show_custom_controls", true);
        webView.setWebviewInteraction(!useCustomControls);
        webView.loadVideo(videoId, 0);
        configureControlsAndExpandSheet(useCustomControls);
    }

    private void prepareExoPlayerSurface(String videoId) {
        isNativeModeActive = true;
        Log.d("MainActivity", "prepareExoPlayerSurface videoId=" + videoId
                + " apiKeyLen=" + (innerTubeApiKey != null ? innerTubeApiKey.length() : 0)
                + " hasCtx=" + (innerTubeContext != null));
        if (webView != null) {
            webView.pauseVideo();
            webView.setVisibility(View.GONE);
        }
        if (exoPlayerView != null) {
            exoPlayerView.setVisibility(View.VISIBLE);
        }
        applyNativeResizeMode();
        if (nativeLoadingIndicator != null) {
            nativeLoadingIndicator.setVisibility(View.VISIBLE);
        }

        boolean useCustomControls = defaultPreferences.getBoolean("show_custom_controls", true);
        if (exoPlayerView != null) {
            exoPlayerView.setUseController(!useCustomControls);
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
    private void handleVideoAndReelObjects(JSONObject result, boolean isFirstPage) {
        try {
            int startIndex = isFirstPage ? 0 : feedItems.size();
            if (isFirstPage) feedItems.clear();

            String shortsMode = defaultPreferences.getString("pref_shorts_mode", "shelf");
            boolean shortsEnabled = !"hidden".equals(shortsMode);
            boolean shortsInShelf = "shelf".equals(shortsMode);

            JSONArray orderedFeed = result.optJSONArray("feed_items");
            if (orderedFeed != null) {
                for (int i = 0; i < orderedFeed.length(); i++) {
                    JSONObject entry = orderedFeed.optJSONObject(i);
                    if (entry == null) continue;

                    String type = entry.optString("type");
                    if ("video".equals(type)) {
                        JSONObject v = entry.optJSONObject("data");
                        if (v != null) {
                            feedItems.add(new FeedItem.VideoCard(parseVideoItem(v)));
                        }
                    } else if ("reels_shelf".equals(type) && shortsEnabled) {
                        JSONArray shelfReels = entry.optJSONArray("reels");
                        appendReelsToFeed(shelfReels, shortsInShelf);
                    }
                }
            } else {
                // Fallback for legacy flat arrays
                if (shortsEnabled) {
                    appendReelsToFeed(result.optJSONArray("reels"), shortsInShelf);
                }
                JSONArray videos = result.optJSONArray("videos");
                if (videos != null) {
                    for (int i = 0; i < videos.length(); i++) {
                        JSONObject v = videos.optJSONObject(i);
                        if (v != null) {
                            feedItems.add(new FeedItem.VideoCard(parseVideoItem(v)));
                        }
                    }
                }
            }

            int addedCount = feedItems.size() - startIndex;

            if (isFirstPage) {
                feedAdapter.notifyDataSetChanged();
                recyclerView.scrollToPosition(0);
            } else if (addedCount > 0) {
                feedAdapter.notifyItemRangeInserted(startIndex, addedCount);
            }

            if (!isShowingSearchResults) {
                HomeFeedCache.save(feedItems, continuationToken, hasMorePage, innerTubeContext, innerTubeApiKey);
            }

            recyclerView.setVisibility(View.VISIBLE);
            progressIndicator.setVisibility(View.GONE);
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
            isLoading = false;

        } catch (Exception e) {
            isLoading = false;
            progressIndicator.setVisibility(View.GONE);
            if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
            e.printStackTrace();
            Toast.makeText(this, "Error parsing: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void appendReelsToFeed(JSONArray reels, boolean inShelf) {
        if (reels == null || reels.length() == 0) return;
        if (inShelf) {
            List<MediaItem> reelList = new ArrayList<>();
            for (int i = 0; i < reels.length(); i++) {
                JSONObject r = reels.optJSONObject(i);
                if (r != null) reelList.add(parseReelItem(r));
            }
            if (!reelList.isEmpty()) {
                feedItems.add(new FeedItem.ReelsShelf(reelList));
            }
        } else {
            for (int i = 0; i < reels.length(); i++) {
                JSONObject r = reels.optJSONObject(i);
                if (r != null) {
                    feedItems.add(new FeedItem.VideoCard(parseReelItem(r)));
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
