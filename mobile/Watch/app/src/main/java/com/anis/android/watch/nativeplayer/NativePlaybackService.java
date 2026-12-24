package com.anis.android.watch.nativeplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.preference.PreferenceManager;

import com.anis.android.watch.R;
import com.anis.android.watch.home.activity.MainActivity;
import com.anis.android.watch.home.homeutils.FileUtils;
import com.anis.android.watch.home.model.MediaItem;
import com.anis.android.watch.iframeplayer.CustomWebView;
import com.anis.android.watch.iframeplayer.IframeMediaPlayerAdapter;
import com.anis.android.watch.iframeplayer.PlayerBridgeInterface;
import com.anis.android.watch.iframeplayer.PlayerListener;
import com.anis.android.watch.pipes.PipeMetadataHelper;
import com.anis.android.watch.pipes.PipeMode;
import com.anis.android.watch.pipes.PipeRegistry;
import com.anis.android.watch.scrappers.dataapi.YouTubeDataApiClient;
import com.anis.android.watch.scrappers.initialpage.InitialPageScrapperMain;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Media3 MediaSessionService binding the active ExoPlayer instance to OS lockscreen,
 * foreground media notification, and Bluetooth hardware controls without extra YouTube network requests.
 * Also hosts the process-scoped main NativeExoPlayerController + session metadata so background
 * playback survives Activity destruction and restores cleanly into Mini Player + Feed.
 */
@OptIn(markerClass = UnstableApi.class)
public class NativePlaybackService extends MediaSessionService {

    private static final String TAG = "NativePlaybackService";
    public static final String ACTION_PLAY_HEADLESS = "com.anis.android.watch.ACTION_PLAY_HEADLESS";
    public static final String ACTION_OPEN_FROM_NOTIFICATION = "com.anis.android.watch.ACTION_OPEN_FROM_NOTIFICATION";
    public static final String EXTRA_QUERY = "query";
    private static final String THALAMUS_PACKAGE = "com.miqu.android.thalamus";
    private static final String THALAMUS_FEEDBACK_ACTION = "com.miqu.android.thalamus.assistant.ACTION_ECOSYSTEM_FEEDBACK";
    private static final String THALAMUS_FEEDBACK_SOURCE = "Watch";
    private static final String HEADLESS_CHANNEL_ID = "watch_headless_playback";
    private static final int HEADLESS_NOTIFICATION_ID = 1001;

    private static final class HeadlessResult {
        final String videoId;
        final String title;
        final String channel;
        final String thumbnailUrl;
        final String channelThumbnail;
        final MediaItem mediaItem;
        final JSONObject details;

        HeadlessResult(
                String videoId,
                String title,
                String channel,
                String thumbnailUrl,
                String channelThumbnail,
                MediaItem mediaItem,
                JSONObject details
        ) {
            this.videoId = videoId;
            this.title = title;
            this.channel = channel;
            this.thumbnailUrl = thumbnailUrl;
            this.channelThumbnail = channelThumbnail;
            this.mediaItem = mediaItem;
            this.details = details;
        }
    }

    public static final class HeadlessIframeSnapshot {
        public final String videoId;
        public final String title;
        public final String channelName;
        public final String thumbnailUrl;
        public final String channelThumbnail;
        public final MediaItem mediaItem;
        public final JSONObject videoDetails;
        public final double positionSec;
        public final double durationSec;

        public HeadlessIframeSnapshot(
                String videoId,
                String title,
                String channelName,
                String thumbnailUrl,
                String channelThumbnail,
                MediaItem mediaItem,
                JSONObject videoDetails,
                double positionSec,
                double durationSec
        ) {
            this.videoId = videoId;
            this.title = title;
            this.channelName = channelName;
            this.thumbnailUrl = thumbnailUrl;
            this.channelThumbnail = channelThumbnail;
            this.mediaItem = mediaItem;
            this.videoDetails = videoDetails;
            this.positionSec = positionSec;
            this.durationSec = durationSec;
        }
    }

    public static final class SessionSnapshot {
        public String videoId = "";
        public String title = "";
        public String channelName = "";
        public String thumbnailUrl = "";
        public String channelThumbnail = "";
        public JSONObject videoDetails = null;
        public boolean openMiniPlayerOnReturn = false;
        public boolean restoreVideoOnExpand = false;
    }

    private static volatile NativeExoPlayerController sharedMainController;
    private static final SessionSnapshot sessionSnapshot = new SessionSnapshot();

    private static volatile Player activePlayer;
    private static volatile NativePlaybackService runningInstance;

    private MediaSession mediaSession;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private CustomWebView headlessWebView;
    private IframeMediaPlayerAdapter headlessIframeAdapter;
    private double headlessCurrentSec = 0.0;
    private double headlessDurationSec = 0.0;
    private long headlessRequestGen = 0L;
    private long activeIframeReqGen = 0L;
    private boolean headlessPlaybackFeedbackSent = false;

    @NonNull
    public static synchronized NativeExoPlayerController obtainMainController(
            @NonNull Context context,
            @NonNull SharedPreferences prefs,
            @NonNull NativeExoPlayerController.NativePlayerListener listener
    ) {
        if (sharedMainController == null) {
            sharedMainController = new NativeExoPlayerController(
                    context.getApplicationContext(),
                    prefs,
                    listener
            );
            sharedMainController.setAllowAudioOnly(true);
            sharedMainController.setMediaSessionEnabled(true);
        } else {
            sharedMainController.setPlayerListener(listener);
        }
        return sharedMainController;
    }

    public static synchronized void clearSharedMainControllerIfSame(
            @NonNull NativeExoPlayerController controller
    ) {
        if (sharedMainController == controller) {
            sharedMainController = null;
        }
    }

    public static synchronized boolean hasRecoverableMainSession() {
        return sharedMainController != null
                && sharedMainController.hasLoadedStream()
                && !sessionSnapshot.videoId.isEmpty();
    }

    public static synchronized boolean hasActiveHeadlessIframeSession() {
        NativePlaybackService instance = runningInstance;
        return instance != null
                && instance.activeIframeTarget != null
                && instance.activeIframeTarget.videoId != null
                && !instance.activeIframeTarget.videoId.isEmpty()
                && instance.headlessWebView != null;
    }

    @Nullable
    public static synchronized HeadlessIframeSnapshot consumeHeadlessIframeSession(@NonNull Context context) {
        NativePlaybackService instance = runningInstance;
        if (instance == null || instance.activeIframeTarget == null
                || instance.activeIframeTarget.videoId == null
                || instance.activeIframeTarget.videoId.isEmpty()) {
            return null;
        }
        HeadlessResult target = instance.activeIframeTarget;
        HeadlessIframeSnapshot snapshot = new HeadlessIframeSnapshot(
                target.videoId,
                target.title != null ? target.title : "",
                target.channel != null ? target.channel : "",
                target.thumbnailUrl != null ? target.thumbnailUrl : "",
                target.channelThumbnail != null ? target.channelThumbnail : "",
                target.mediaItem,
                target.details,
                Math.max(0.0, instance.headlessCurrentSec),
                Math.max(0.0, instance.headlessDurationSec)
        );
        instance.activeIframeTarget = null;
        instance.activeIframeReqGen = 0L;
        instance.headlessCurrentSec = 0.0;
        instance.headlessDurationSec = 0.0;
        instance.releaseHeadlessWebView();
        if (activePlayer == instance.headlessIframeAdapter) {
            detachAndStop(context);
        }
        return snapshot;
    }

    public static synchronized boolean shouldPreserveControllerOnDestroy(@NonNull SharedPreferences prefs) {
        if (!hasRecoverableMainSession()) return false;
        boolean bgAllowed = sessionSnapshot.openMiniPlayerOnReturn
                || prefs.getBoolean("pref_background_playback", true);
        return bgAllowed && sharedMainController.isPlaying();
    }

    public static synchronized void updateMainSessionMetadata(
            @Nullable String videoId,
            @Nullable String title,
            @Nullable String channelName,
            @Nullable String thumbnailUrl,
            @Nullable JSONObject details
    ) {
        if (videoId != null) sessionSnapshot.videoId = videoId;
        if (title != null && !title.isEmpty()) sessionSnapshot.title = title;
        if (channelName != null && !channelName.isEmpty()) sessionSnapshot.channelName = channelName;
        if (thumbnailUrl != null && !thumbnailUrl.isEmpty()) sessionSnapshot.thumbnailUrl = thumbnailUrl;
        if (details != null) sessionSnapshot.videoDetails = details;
    }

    public static synchronized void updateMainSessionChannelThumbnail(@Nullable String channelThumbnail) {
        if (channelThumbnail != null && !channelThumbnail.isEmpty()) {
            sessionSnapshot.channelThumbnail = channelThumbnail;
        }
    }

    public static synchronized void markPipAudioHandoff(boolean restoreVideoOnExpand) {
        sessionSnapshot.openMiniPlayerOnReturn = true;
        sessionSnapshot.restoreVideoOnExpand = restoreVideoOnExpand;
    }

    public static synchronized void clearPipReturnFlags() {
        sessionSnapshot.openMiniPlayerOnReturn = false;
        sessionSnapshot.restoreVideoOnExpand = false;
    }

    public static synchronized void clearMainSessionState() {
        sessionSnapshot.videoId = "";
        sessionSnapshot.title = "";
        sessionSnapshot.channelName = "";
        sessionSnapshot.thumbnailUrl = "";
        sessionSnapshot.channelThumbnail = "";
        sessionSnapshot.videoDetails = null;
        sessionSnapshot.openMiniPlayerOnReturn = false;
        sessionSnapshot.restoreVideoOnExpand = false;
    }

    @NonNull
    public static synchronized SessionSnapshot getSessionSnapshot() {
        SessionSnapshot copy = new SessionSnapshot();
        copy.videoId = sessionSnapshot.videoId;
        copy.title = sessionSnapshot.title;
        copy.channelName = sessionSnapshot.channelName;
        copy.thumbnailUrl = sessionSnapshot.thumbnailUrl;
        copy.channelThumbnail = sessionSnapshot.channelThumbnail;
        copy.videoDetails = sessionSnapshot.videoDetails;
        copy.openMiniPlayerOnReturn = sessionSnapshot.openMiniPlayerOnReturn;
        copy.restoreVideoOnExpand = sessionSnapshot.restoreVideoOnExpand;
        return copy;
    }

    public static synchronized boolean consumeOpenMiniPlayerOnReturn() {
        boolean v = sessionSnapshot.openMiniPlayerOnReturn;
        sessionSnapshot.openMiniPlayerOnReturn = false;
        return v;
    }

    public static synchronized boolean consumeRestoreVideoOnExpand() {
        boolean v = sessionSnapshot.restoreVideoOnExpand;
        sessionSnapshot.restoreVideoOnExpand = false;
        return v;
    }

    public static void attachPlayer(@NonNull Context context, @NonNull Player player) {
        activePlayer = player;
        NativePlaybackService instance = runningInstance;
        if (instance != null) {
            instance.ensureSession();
            return;
        }
        try {
            Intent intent = new Intent(context.getApplicationContext(), NativePlaybackService.class);
            context.getApplicationContext().startService(intent);
        } catch (Exception e) {
            Log.w(TAG, "Unable to start NativePlaybackService: " + e.getMessage());
        }
    }

    public static void detachAndStop(@NonNull Context context) {
        activePlayer = null;
        NativePlaybackService instance = runningInstance;
        if (instance != null) {
            instance.releaseSession();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                instance.stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                //noinspection deprecation
                instance.stopForeground(true);
            }
            instance.stopSelf();
        } else {
            try {
                context.getApplicationContext().stopService(
                        new Intent(context.getApplicationContext(), NativePlaybackService.class));
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        runningInstance = this;
        DefaultMediaNotificationProvider notificationProvider =
                new DefaultMediaNotificationProvider.Builder(this).build();
        notificationProvider.setSmallIcon(R.drawable.ic_headphones);
        setMediaNotificationProvider(notificationProvider);
        ensureSession();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        if (intent != null && ACTION_PLAY_HEADLESS.equals(intent.getAction())) {
            String query = intent.getStringExtra(EXTRA_QUERY);
            handleHeadlessSearchAndPlay(query);
            return START_NOT_STICKY;
        }
        if (mediaSession == null) {
            ensureSession();
        }
        return super.onStartCommand(intent, flags, startId);
    }

    private void handleHeadlessSearchAndPlay(@Nullable String rawQuery) {
        String query = rawQuery != null ? rawQuery.trim() : "";
        ensureHeadlessForegroundPlaceholder(query.isEmpty() ? "Watch" : "Searching: " + query);
        if (query.isEmpty()) {
            sendAssistantFeedback("error", "No video title specified.");
            showHeadlessToast("No video title specified.");
            return;
        }

        final long reqGen = ++headlessRequestGen;
        headlessPlaybackFeedbackSent = false;
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        final PipeMode mode = PipeRegistry.resolveMode(prefs);
        Log.d(TAG, "Headless search & play: query=\"" + query + "\" mode=" + mode);

        if (mode == PipeMode.GOOD_CITIZEN) {
            String apiKey = YouTubeDataApiClient.getConfiguredApiKey(this);
            if (apiKey.isEmpty()) {
                String msg = "Add a YouTube Data API v3 key in Watch Settings for Good Citizen mode.";
                sendAssistantFeedback("error", msg);
                showHeadlessToast(msg);
                stopHeadlessIfIdle();
                return;
            }
            YouTubeDataApiClient.fetchFeedOrSearch(apiKey, query, null, new YouTubeDataApiClient.ResultCallback() {
                @Override
                public void onSuccess(@NonNull JSONObject result) {
                    mainHandler.post(() -> {
                        if (reqGen != headlessRequestGen) return;
                        onHeadlessSearchResult(result, mode, prefs, null, "", query, reqGen);
                    });
                }

                @Override
                public void onError(@NonNull Exception e) {
                    mainHandler.post(() -> {
                        if (reqGen != headlessRequestGen) return;
                        String msg = "Search failed: " + e.getMessage();
                        sendAssistantFeedback("error", msg);
                        showHeadlessToast("Watch " + msg);
                        stopHeadlessIfIdle();
                    });
                }
            });
        } else {
            String searchUrl = "https://m.youtube.com/results?sp=mAEA&search_query=" + Uri.encode(query);
            InitialPageScrapperMain scraper = new InitialPageScrapperMain(
                    new InitialPageScrapperMain.OnScrapCompleteListener() {
                        @Override
                        public void onScrapSuccess(JSONObject result) {
                            mainHandler.post(() -> {
                                if (reqGen != headlessRequestGen) return;
                                JSONObject ytcfg = result.optJSONObject("ytcfg");
                                JSONObject innerTubeContext = ytcfg != null
                                        ? ytcfg.optJSONObject("INNERTUBE_CONTEXT") : null;
                                String innerTubeApiKey = ytcfg != null
                                        ? ytcfg.optString("INNERTUBE_API_KEY", "") : "";
                                onHeadlessSearchResult(
                                        result, mode, prefs, innerTubeContext, innerTubeApiKey, query, reqGen);
                            });
                        }

                        @Override
                        public void onScrapError(Exception e) {
                            mainHandler.post(() -> {
                                if (reqGen != headlessRequestGen) return;
                                String msg = "Search failed: " + e.getMessage();
                                sendAssistantFeedback("error", msg);
                                showHeadlessToast("Watch " + msg);
                                stopHeadlessIfIdle();
                            });
                        }
                    });
            scraper.startScraping(getApplicationContext(), searchUrl);
        }
    }

    private void onHeadlessSearchResult(
            @NonNull JSONObject result,
            @NonNull PipeMode mode,
            @NonNull SharedPreferences prefs,
            @Nullable JSONObject innerTubeContext,
            @NonNull String innerTubeApiKey,
            @NonNull String query,
            long reqGen
    ) {
        HeadlessResult first = extractFirstHeadlessResult(result);
        if (first == null || first.videoId.isEmpty()) {
            String msg = "No playable result found for \"" + query + "\".";
            sendAssistantFeedback("error", msg);
            showHeadlessToast(msg);
            stopHeadlessIfIdle();
            return;
        }
        Log.d(TAG, "Headless result: id=" + first.videoId + " title=\"" + first.title + "\" mode=" + mode);

        if (mode == PipeMode.NERDY_EXOPLAYER) {
            playHeadlessWithExoPlayer(first, prefs, innerTubeContext, innerTubeApiKey, reqGen);
        } else {
            playHeadlessWithIframe(first, reqGen);
        }
    }

    private void playHeadlessWithExoPlayer(
            @NonNull HeadlessResult target,
            @NonNull SharedPreferences prefs,
            @Nullable JSONObject innerTubeContext,
            @NonNull String innerTubeApiKey,
            long reqGen
    ) {
        releaseHeadlessWebView();
        ensureHeadlessIframeAdapter();
        headlessIframeAdapter.updateMetadata(target.videoId, target.title, target.channel, target.thumbnailUrl);
        headlessIframeAdapter.updatePlaybackState(true, true, false);

        PlayerStreamFetcher.fetchStreams(
                getApplicationContext(),
                innerTubeApiKey,
                innerTubeContext,
                target.videoId,
                new PlayerStreamFetcher.StreamFetchCallback() {
                    @Override
                    public void onSuccess(PlayerStreamFetcher.StreamFetchResult streamResult) {
                        mainHandler.post(() -> {
                            if (reqGen != headlessRequestGen) return;
                            final boolean[] exoLoadStarted = {false};
                            NativeExoPlayerController controller = obtainMainController(
                                    getApplicationContext(),
                                    prefs,
                                    new NativeExoPlayerController.NativePlayerListener() {
                                        @Override
                                        public void onStateChanged(boolean isPlaying, boolean isBuffering, boolean isEnded) {
                                            if (exoLoadStarted[0]
                                                    && reqGen == headlessRequestGen
                                                    && isPlaying
                                                    && !isBuffering
                                                    && !headlessPlaybackFeedbackSent) {
                                                headlessPlaybackFeedbackSent = true;
                                                sendAssistantFeedback("success", "Playing \"" + target.title + "\"");
                                            }
                                        }

                                        @Override
                                        public void onProgress(long positionMs, long durationMs, int bufferedPercent) {
                                        }

                                        @Override
                                        public void onActiveFormatsChanged(StreamFormat videoFormat, StreamFormat audioFormat) {
                                        }

                                        @Override
                                        public void onPlayerError(String message) {
                                            Log.w(TAG, "Headless ExoPlayer error: " + message);
                                            if (exoLoadStarted[0]
                                                    && reqGen == headlessRequestGen
                                                    && !headlessPlaybackFeedbackSent) {
                                                headlessPlaybackFeedbackSent = true;
                                                sendAssistantFeedback("error", "Playback error: " + message);
                                            }
                                        }
                                    });
                            controller.stopAndClear();
                            controller.setAllowAudioOnly(true);
                            controller.setTransientAudioOnlyMode(true);
                            controller.setMediaSessionEnabled(true);
                            JSONObject mergedDetails = PipeMetadataHelper.mergePreferringPrimary(
                                    streamResult.videoDetails,
                                    target.details
                            );
                            updateMainSessionMetadata(
                                    target.videoId,
                                    target.title,
                                    target.channel,
                                    target.thumbnailUrl,
                                    mergedDetails
                            );
                            updateMainSessionChannelThumbnail(target.channelThumbnail);
                            controller.setMediaMetadata(target.title, target.channel, target.thumbnailUrl);
                            exoLoadStarted[0] = true;
                            controller.loadStream(streamResult);
                        });
                    }

                    @Override
                    public void onError(Exception error) {
                        mainHandler.post(() -> {
                            if (reqGen != headlessRequestGen) return;
                            String msg = (error != null && error.getMessage() != null)
                                    ? error.getMessage() : "Failed to load stream";
                            sendAssistantFeedback("error", "Playback failed: " + msg);
                            showHeadlessToast("Watch playback failed: " + msg);
                            stopHeadlessIfIdle();
                        });
                    }
                });
    }

    private HeadlessResult activeIframeTarget;

    private void playHeadlessWithIframe(@NonNull HeadlessResult target, long reqGen) {
        if (sharedMainController != null) {
            sharedMainController.stopAndClear();
        }
        clearMainSessionState();
        activeIframeReqGen = reqGen;
        activeIframeTarget = target;
        headlessCurrentSec = 0.0;
        headlessDurationSec = 0.0;

        ensureHeadlessIframeAdapter();
        headlessIframeAdapter.updateMetadata(target.videoId, target.title, target.channel, target.thumbnailUrl);
        headlessIframeAdapter.updateProgress(0L, 0L);
        headlessIframeAdapter.updatePlaybackState(true, true, false);
        activePlayer = headlessIframeAdapter;
        ensureSession();
        if (mediaSession != null) {
            safeUpdateNotification(mediaSession, false);
        }

        if (headlessWebView == null) {
            headlessWebView = new CustomWebView(getApplicationContext());
            headlessWebView.setBackGroundPlayback(true);
            headlessWebView.addJavascriptInterface(new PlayerBridgeInterface(new PlayerListener() {
                @Override
                public void onReady() {
                    if (headlessWebView != null) {
                        headlessWebView.playVideo();
                    }
                }

                @Override
                public void onStateChange(String newState) {
                    if (headlessIframeAdapter == null || newState == null) return;
                    if (activeIframeReqGen != headlessRequestGen) return;
                    switch (newState) {
                        case "PLAYING":
                            headlessIframeAdapter.updatePlaybackState(true, false, false);
                            if (!headlessPlaybackFeedbackSent) {
                                headlessPlaybackFeedbackSent = true;
                                String title = activeIframeTarget != null ? activeIframeTarget.title : "video";
                                sendAssistantFeedback("success", "Playing \"" + title + "\"");
                            }
                            break;
                        case "BUFFERING":
                            headlessIframeAdapter.updatePlaybackState(true, true, false);
                            break;
                        case "PAUSED":
                            headlessIframeAdapter.updatePlaybackState(false, false, false);
                            break;
                        case "ENDED":
                            headlessIframeAdapter.updatePlaybackState(false, false, true);
                            break;
                        default:
                            break;
                    }
                }

                @Override
                public void onPlaybackQualityChange(String quality) {
                }

                @Override
                public void onPlaybackRateChange(float rate) {
                    if (headlessIframeAdapter != null) {
                        headlessIframeAdapter.updatePlaybackRate(rate);
                    }
                }

                @Override
                public void onError(int error) {
                    Log.w(TAG, "Headless IFrame player error: " + error);
                    if (activeIframeReqGen == headlessRequestGen && !headlessPlaybackFeedbackSent) {
                        headlessPlaybackFeedbackSent = true;
                        sendAssistantFeedback("error", "IFrame player error (code " + error + ").");
                    }
                }

                @Override
                public void onApiChange() {
                }

                @Override
                public void onVideoDuration(double duration) {
                    headlessDurationSec = Math.max(0.0, duration);
                    if (headlessIframeAdapter != null) {
                        headlessIframeAdapter.updateProgress(
                                (long) (headlessCurrentSec * 1000.0),
                                (long) (headlessDurationSec * 1000.0)
                        );
                    }
                }

                @Override
                public void onVideoCurrentTime(double currentTime) {
                    headlessCurrentSec = Math.max(0.0, currentTime);
                    if (headlessIframeAdapter != null) {
                        headlessIframeAdapter.updateProgress(
                                (long) (headlessCurrentSec * 1000.0),
                                (long) (headlessDurationSec * 1000.0)
                        );
                    }
                }

                @Override
                public void onVideoLoadedFraction(double fraction) {
                }

                @Override
                public void onVideoId(String videoId) {
                }

                @Override
                public void onVideoQuality(String qualityJson) {
                }
            }), "YouTubePlayerBridge");
        } else {
            headlessWebView.stopLoading();
            headlessWebView.setBackGroundPlayback(true);
        }

        String baseUrl = "https://" + getPackageName();
        String vars = "{'autoplay': 1,'controls': 0,'rel': 0,'iv_load_policy': 3,'loop': 0,"
                + "'disablekb': 1,'fs': 0,'cc_load_policy': 0,'playsinline': 1,"
                + "'enablejsapi': 1,'origin': '" + baseUrl + "'}";
        String safeVideoId = target.videoId.replace("'", "");
        String html = FileUtils.loadHtmlFromRaw(this)
                .replace("<<injectedPlayerVars>>", vars)
                .replace("<<injectedVideoId>>", "'" + safeVideoId + "'");
        headlessWebView.loadDataWithBaseURL(baseUrl, html, "text/html", "UTF-8", null);
    }

    private void ensureHeadlessForegroundPlaceholder(@NonNull String title) {
        promoteHeadlessForegroundImmediately(title);
        if (activePlayer == null) {
            ensureHeadlessIframeAdapter();
            headlessIframeAdapter.updateMetadata("headless_pending", title, "Watch", "");
            headlessIframeAdapter.updatePlaybackState(true, true, false);
            activePlayer = headlessIframeAdapter;
        }
        ensureSession();
        if (mediaSession != null) {
            safeUpdateNotification(mediaSession, false);
        }
    }

    private void promoteHeadlessForegroundImmediately(@NonNull String title) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = nm.getNotificationChannel(HEADLESS_CHANNEL_ID);
                if (channel == null) {
                    channel = new NotificationChannel(
                            HEADLESS_CHANNEL_ID,
                            "Background Playback",
                            NotificationManager.IMPORTANCE_LOW
                    );
                    channel.setShowBadge(false);
                    nm.createNotificationChannel(channel);
                }
            }

            Intent launchIntent = new Intent(this, MainActivity.class);
            launchIntent.setAction(ACTION_OPEN_FROM_NOTIFICATION);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent contentIntent = PendingIntent.getActivity(this, 0, launchIntent, pendingFlags);

            Notification notification = new NotificationCompat.Builder(this, HEADLESS_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_headphones)
                    .setContentTitle(title)
                    .setContentText("Watch")
                    .setContentIntent(contentIntent)
                    .setOngoing(true)
                    .setSilent(true)
                    .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .build();

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                        HEADLESS_NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                );
            } else {
                startForeground(HEADLESS_NOTIFICATION_ID, notification);
            }
        } catch (Exception e) {
            Log.w(TAG, "Unable to promote headless service to foreground: " + e.getMessage());
        }
    }

    private void safeUpdateNotification(@NonNull MediaSession session, boolean startInForegroundRequired) {
        try {
            onUpdateNotification(session, startInForegroundRequired);
        } catch (IllegalStateException e) {
            // Includes ForegroundServiceStartNotAllowedException on API 31+
            Log.w(TAG, "Unable to update media notification: " + e.getMessage());
        }
    }

    private void ensureHeadlessIframeAdapter() {
        if (headlessIframeAdapter != null) return;
        headlessIframeAdapter = new IframeMediaPlayerAdapter(new IframeMediaPlayerAdapter.Callback() {
            @Override
            public void onPlay() {
                if (headlessWebView != null) {
                    headlessWebView.playVideo();
                }
            }

            @Override
            public void onPause() {
                if (headlessWebView != null) {
                    headlessWebView.pauseVideo();
                }
            }

            @Override
            public void onSeekTo(long positionMs) {
                if (headlessWebView != null) {
                    headlessCurrentSec = positionMs / 1000.0;
                    headlessWebView.seekTo(headlessCurrentSec);
                }
            }

            @Override
            public void onStop() {
                activeIframeTarget = null;
                activeIframeReqGen = 0L;
                headlessCurrentSec = 0.0;
                headlessDurationSec = 0.0;
                releaseHeadlessWebView();
                detachAndStop(NativePlaybackService.this);
            }
        });
    }

    private void stopHeadlessIfIdle() {
        boolean exoPlaying = sharedMainController != null && sharedMainController.isPlaying();
        if (!exoPlaying && headlessWebView == null) {
            detachAndStop(this);
        }
    }

    private void releaseHeadlessWebView() {
        if (headlessWebView != null) {
            try {
                headlessWebView.stopLoading();
                headlessWebView.loadUrl("about:blank");
                headlessWebView.destroy();
            } catch (Exception ignored) {
            }
            headlessWebView = null;
        }
    }

    private void showHeadlessToast(@NonNull String message) {
        mainHandler.post(() -> Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show());
    }

    private void sendAssistantFeedback(@NonNull String status, @NonNull String message) {
        try {
            Intent feedback = new Intent(THALAMUS_FEEDBACK_ACTION);
            feedback.setPackage(THALAMUS_PACKAGE);
            feedback.putExtra("source", THALAMUS_FEEDBACK_SOURCE);
            feedback.putExtra("status", status);
            feedback.putExtra("message", message);
            feedback.putExtra("close_assistant", false);
            sendBroadcast(feedback);
        } catch (Exception e) {
            Log.w(TAG, "Failed to send ecosystem feedback to Thalamus", e);
        }
    }

    @Nullable
    private static HeadlessResult extractFirstHeadlessResult(@NonNull JSONObject result) {
        HeadlessResult reelFallback = null;
        JSONArray feedItems = result.optJSONArray("feed_items");
        if (feedItems != null) {
            for (int i = 0; i < feedItems.length(); i++) {
                JSONObject entry = feedItems.optJSONObject(i);
                if (entry == null) continue;
                String type = entry.optString("type");
                if ("video".equals(type)) {
                    JSONObject v = entry.optJSONObject("data");
                    HeadlessResult parsed = parseHeadlessItem(v);
                    if (parsed != null) return parsed;
                } else if (reelFallback == null && "reels_shelf".equals(type)) {
                    JSONArray reels = entry.optJSONArray("reels");
                    if (reels != null && reels.length() > 0) {
                        reelFallback = parseHeadlessItem(reels.optJSONObject(0));
                    }
                }
            }
        }
        JSONArray videos = result.optJSONArray("videos");
        if (videos != null) {
            for (int i = 0; i < videos.length(); i++) {
                HeadlessResult parsed = parseHeadlessItem(videos.optJSONObject(i));
                if (parsed != null) return parsed;
            }
        }
        if (reelFallback != null) {
            return reelFallback;
        }
        JSONArray reels = result.optJSONArray("reels");
        if (reels != null && reels.length() > 0) {
            return parseHeadlessItem(reels.optJSONObject(0));
        }
        return null;
    }

    @Nullable
    private static HeadlessResult parseHeadlessItem(@Nullable JSONObject v) {
        if (v == null) return null;
        String id = v.optString("videoId", "");
        if (id.isEmpty()) return null;
        String title = v.optString("title", "Playing video");
        String channel = v.optString("channel", "");
        String thumbnail = v.optString("thumbnail", "");
        String channelThumbnail = v.optString("channelThumbnail", "");
        String duration = v.optString("duration", "");
        String views = v.optString("views", "");
        String publishedTime = v.optString("publishedTime", "");
        boolean isReel = v.optBoolean("isReel", false);

        MediaItem item = new MediaItem();
        item.id = id;
        item.title = title;
        item.channelName = channel;
        item.thumbnailUrl = thumbnail;
        item.channelThumbnail = channelThumbnail;
        item.duration = duration;
        item.views = views;
        item.publishedTime = publishedTime;
        item.isReel = isReel;

        JSONObject details = PipeMetadataHelper.fromMediaItem(id, item);
        copyExtraIfPresent(v, details, "likeCount");
        copyExtraIfPresent(v, details, "description");
        copyExtraIfPresent(v, details, "ownerProfileUrl");
        return new HeadlessResult(id, title, channel, thumbnail, channelThumbnail, item, details);
    }

    private static void copyExtraIfPresent(@NonNull JSONObject src, @NonNull JSONObject dst, @NonNull String key) {
        String val = src.optString(key, "");
        if (!val.isEmpty() && dst.optString(key, "").isEmpty()) {
            try {
                dst.put(key, val);
            } catch (Exception ignored) {
            }
        }
    }

    private void ensureSession() {
        Player player = activePlayer;
        if (player == null) {
            return;
        }
        boolean sessionChanged = false;
        if (mediaSession == null) {
            Intent launchIntent = new Intent(this, MainActivity.class);
            launchIntent.setAction(ACTION_OPEN_FROM_NOTIFICATION);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent sessionActivity = PendingIntent.getActivity(this, 0, launchIntent, pendingFlags);

            mediaSession = new MediaSession.Builder(this, player)
                    .setSessionActivity(sessionActivity)
                    .build();
            try {
                addSession(mediaSession);
            } catch (IllegalStateException e) {
                Log.w(TAG, "Unable to register media session: " + e.getMessage());
            }
            sessionChanged = true;
        } else if (mediaSession.getPlayer() != player) {
            mediaSession.setPlayer(player);
            sessionChanged = true;
        }
        // Only trigger an explicit notification refresh when creating/rebinding the session;
        // calling onUpdateNotification inside every onStartCommand loops because Media3's
        // startForeground() itself dispatches startForegroundService -> onStartCommand.
        if (sessionChanged && (player.isPlaying() || player.getPlayWhenReady())) {
            safeUpdateNotification(mediaSession, false);
        }
    }

    @Nullable
    @Override
    public MediaSession onGetSession(@NonNull MediaSession.ControllerInfo controllerInfo) {
        ensureSession();
        return mediaSession;
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        boolean bgEnabled = sessionSnapshot.openMiniPlayerOnReturn
                || prefs.getBoolean("pref_background_playback", true);
        Player player = mediaSession != null ? mediaSession.getPlayer() : activePlayer;
        if (!bgEnabled || player == null || !player.getPlayWhenReady()) {
            if (player != null) {
                player.pause();
            }
            if (sharedMainController != null) {
                sharedMainController.stopAndClear();
            }
            clearMainSessionState();
            releaseSession();
            stopSelf();
        }
    }

    private void releaseSession() {
        if (mediaSession != null) {
            try {
                removeSession(mediaSession);
            } catch (Exception ignored) {
            }
            mediaSession.release();
            mediaSession = null;
        }
    }

    @Override
    public void onDestroy() {
        runningInstance = null;
        releaseHeadlessWebView();
        releaseSession();
        super.onDestroy();
    }
}
