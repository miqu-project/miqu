package com.anis.android.watch.nativeplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.audiofx.LoudnessEnhancer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.source.SingleSampleMediaSource;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;
import androidx.media3.ui.PlayerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Native Media3 / ExoPlayer controller for playing YouTube v1/player streamingData formats
 * with full resolution, codec, caption, audio-only, bounded disk cache, A-B loop, loudness,
 * MediaSession notification, and telemetry support.
 */
@OptIn(markerClass = UnstableApi.class)
public class NativeExoPlayerController {

    private static final String TAG = "NativeExoPlayerCtrl";

    public static final String PREF_NATIVE_RESOLUTION = "pref_native_resolution";
    public static final String PREF_NATIVE_VIDEO_CODEC = "pref_native_video_codec";
    public static final String PREF_NATIVE_AUDIO_CODEC = "pref_native_audio_codec";
    public static final String PREF_NATIVE_SKIP_SILENCE = "pref_native_skip_silence";
    public static final String PREF_NATIVE_LOUDNESS_NORM = "pref_native_loudness_norm";
    public static final String PREF_NATIVE_VOLUME_BOOST_DB = "pref_native_volume_boost_db";
    public static final String PREF_NATIVE_STATS_ENABLED = "pref_native_stats_enabled";
    public static final String PREF_NATIVE_AUDIO_ONLY = "pref_native_audio_only";

    public interface NativePlayerListener {
        void onStateChanged(boolean isPlaying, boolean isBuffering, boolean isEnded);
        void onProgress(long positionMs, long durationMs, int bufferedPercent);
        void onActiveFormatsChanged(StreamFormat videoFormat, StreamFormat audioFormat);
        void onPlayerError(String message);
    }

    public interface ReactiveRefreshHandler {
        void refreshExpiredStream(@NonNull String videoId, long resumePosMs, boolean playWhenReady);
    }

    public interface ExtrasListener {
        default void onStatsUpdated(@NonNull PlayerStats stats) {}
        default void onSleepTimerTick(long remainingMs, boolean endOfVideoMode) {}
        default void onSleepTimerTriggered() {}
        default void onAbLoopChanged(long pointAMs, long pointBMs) {}
    }

    private final Context appContext;
    private final SharedPreferences prefs;
    private NativePlayerListener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ExoPlayer exoPlayer;
    private DefaultBandwidthMeter bandwidthMeter;
    private LoudnessEnhancer loudnessEnhancer;
    private PlayerView playerView;

    private PlayerStreamFetcher.StreamFetchResult rootResult;
    private PlayerStreamFetcher.StreamFetchResult currentResult;
    private StreamingManifest currentManifest;
    private StreamFormat activeVideoFormat;
    private StreamFormat activeAudioFormat;
    private CaptionTrack activeCaptionTrack;
    private boolean isUsingManifestSource = false;
    private boolean isOfflineMode = false;

    private int fallbackCandidateIndex = -1;
    private boolean triedH264AacFallback = false;
    private boolean triedManifestFallback = false;
    private boolean triedMuxedFallback = false;
    private boolean triedReactiveRefresh = false;
    private long lastKnownPositionMs = 0L;

    private String preferredResolution;
    private String preferredVideoCodec;
    private String preferredAudioCodec;
    private float playbackSpeed = 1.0f;
    private boolean isMuted = false;
    private boolean repeatOne = false;

    private boolean allowAudioOnly = false;
    private boolean audioOnlyMode = false;
    private boolean skipSilenceEnabled = false;
    private boolean loudnessNormalizeEnabled = false;
    private int volumeBoostDb = 0;
    private boolean mediaSessionEnabled = false;

    private MediaMetadata currentMediaMetadata = MediaMetadata.EMPTY;
    private ReactiveRefreshHandler reactiveRefreshHandler;
    private ExtrasListener extrasListener;

    // A-B Loop markers (-1 = unset)
    private long loopPointAMs = -1L;
    private long loopPointBMs = -1L;

    // Sleep timer state
    private long sleepDeadlineMs = 0L;
    private boolean sleepAtEndOfVideo = false;

    private boolean isTickerRunning = false;

    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (!isTickerRunning || exoPlayer == null) return;
            long pos = Math.max(0L, exoPlayer.getCurrentPosition());
            if (pos > 0L) {
                lastKnownPositionMs = pos;
            }
            long dur = Math.max(0L, exoPlayer.getDuration());
            if (dur == C.TIME_UNSET) dur = 0L;
            int buffered = exoPlayer.getBufferedPercentage();

            // Check A-B loop wrap before dispatching progress
            if (loopPointAMs >= 0L && loopPointBMs > loopPointAMs + 500L && pos >= loopPointBMs) {
                exoPlayer.seekTo(loopPointAMs);
                pos = loopPointAMs;
            }

            if (listener != null) {
                listener.onProgress(pos, dur, buffered);
            }
            if (extrasListener != null) {
                extrasListener.onStatsUpdated(buildStatsSnapshot(buffered));
                if (sleepDeadlineMs > 0L && !sleepAtEndOfVideo) {
                    long remaining = sleepDeadlineMs - System.currentTimeMillis();
                    if (remaining <= 0L) {
                        triggerSleepPause();
                    } else {
                        extrasListener.onSleepTimerTick(remaining, false);
                    }
                }
            }

            if (exoPlayer.isPlaying() || exoPlayer.getPlaybackState() == Player.STATE_BUFFERING) {
                long intervalMs = (loopPointAMs >= 0L && loopPointBMs > loopPointAMs) ? 200L : 500L;
                mainHandler.postDelayed(this, intervalMs);
            } else {
                isTickerRunning = false;
            }
        }
    };

    public NativeExoPlayerController(
            @NonNull Context context,
            @NonNull SharedPreferences prefs,
            @NonNull NativePlayerListener listener
    ) {
        this.appContext = context.getApplicationContext();
        this.prefs = prefs;
        this.listener = listener;
        this.preferredResolution = prefs.getString(PREF_NATIVE_RESOLUTION, StreamingManifest.AUTO);
        this.preferredVideoCodec = prefs.getString(PREF_NATIVE_VIDEO_CODEC, StreamingManifest.AUTO);
        this.preferredAudioCodec = prefs.getString(PREF_NATIVE_AUDIO_CODEC, StreamingManifest.AUTO);
        this.skipSilenceEnabled = prefs.getBoolean(PREF_NATIVE_SKIP_SILENCE, false);
        this.loudnessNormalizeEnabled = prefs.getBoolean(PREF_NATIVE_LOUDNESS_NORM, true);
        this.volumeBoostDb = Math.max(0, Math.min(12, prefs.getInt(PREF_NATIVE_VOLUME_BOOST_DB, 0)));
    }

    public void setAllowAudioOnly(boolean allow) {
        this.allowAudioOnly = allow;
        this.audioOnlyMode = allow && prefs.getBoolean(PREF_NATIVE_AUDIO_ONLY, false);
    }

    public void setMediaSessionEnabled(boolean enabled) {
        this.mediaSessionEnabled = enabled;
        if (!enabled) {
            NativePlaybackService.detachAndStop(appContext);
        } else if (exoPlayer != null && exoPlayer.isPlaying()) {
            NativePlaybackService.attachPlayer(appContext, exoPlayer);
        }
    }

    public void setReactiveRefreshHandler(@Nullable ReactiveRefreshHandler handler) {
        this.reactiveRefreshHandler = handler;
    }

    public void setExtrasListener(@Nullable ExtrasListener extrasListener) {
        this.extrasListener = extrasListener;
    }

    public void setMediaMetadata(
            @Nullable String title,
            @Nullable String channelName,
            @Nullable String artworkUrl
    ) {
        MediaMetadata.Builder builder = new MediaMetadata.Builder()
                .setTitle(title != null ? title : "")
                .setArtist(channelName != null ? channelName : "");
        if (artworkUrl != null && !artworkUrl.isEmpty()) {
            builder.setArtworkUri(Uri.parse(artworkUrl));
        }
        this.currentMediaMetadata = builder.build();
        if (exoPlayer != null) {
            exoPlayer.setPlaylistMetadata(currentMediaMetadata);
        }
    }

    public void setPlayerListener(@Nullable NativePlayerListener listener) {
        this.listener = listener;
        if (listener != null && exoPlayer != null) {
            notifyState();
        }
    }

    public boolean hasLoadedStream() {
        return exoPlayer != null && (currentManifest != null || isOfflineMode);
    }

    public boolean isOfflineMode() {
        return isOfflineMode;
    }

    public int getBufferedPercentage() {
        return exoPlayer != null ? exoPlayer.getBufferedPercentage() : 0;
    }

    public void detachUi() {
        if (playerView != null) {
            playerView.setPlayer(null);
            playerView = null;
        }
        this.listener = null;
        this.extrasListener = null;
        this.reactiveRefreshHandler = null;
    }

    public void attachPlayerView(PlayerView view) {
        this.playerView = view;
        if (exoPlayer != null && playerView != null) {
            playerView.setPlayer(exoPlayer);
        }
    }

    private void ensurePlayer() {
        if (exoPlayer != null) return;
        bandwidthMeter = new DefaultBandwidthMeter.Builder(appContext).build();
        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();

        exoPlayer = new ExoPlayer.Builder(appContext)
                .setBandwidthMeter(bandwidthMeter)
                .build();
        exoPlayer.setAudioAttributes(audioAttributes, true);
        exoPlayer.setHandleAudioBecomingNoisy(true);
        exoPlayer.setSkipSilenceEnabled(skipSilenceEnabled);
        exoPlayer.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                String stateName = playbackState == Player.STATE_IDLE ? "IDLE"
                        : playbackState == Player.STATE_BUFFERING ? "BUFFERING"
                        : playbackState == Player.STATE_READY ? "READY"
                        : playbackState == Player.STATE_ENDED ? "ENDED" : String.valueOf(playbackState);
                Log.d(TAG, "onPlaybackStateChanged=" + stateName
                        + " client=" + (currentResult != null ? currentResult.clientName : "null")
                        + " isPlaying=" + (exoPlayer != null && exoPlayer.isPlaying())
                        + " posMs=" + (exoPlayer != null ? exoPlayer.getCurrentPosition() : 0L)
                        + " durMs=" + (exoPlayer != null ? exoPlayer.getDuration() : 0L));

                if (playbackState == Player.STATE_ENDED && sleepAtEndOfVideo) {
                    triggerSleepPause();
                }

                notifyState();
                if (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING) {
                    startTicker();
                } else {
                    stopTicker();
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                Log.d(TAG, "onIsPlayingChanged=" + isPlaying
                        + " client=" + (currentResult != null ? currentResult.clientName : "null")
                        + " posMs=" + (exoPlayer != null ? exoPlayer.getCurrentPosition() : 0L));
                notifyState();
                if (isPlaying) {
                    startTicker();
                    if (mediaSessionEnabled && exoPlayer != null) {
                        NativePlaybackService.attachPlayer(appContext, exoPlayer);
                    }
                }
            }

            @Override
            public void onAudioSessionIdChanged(int audioSessionId) {
                setupOrUpdateLoudnessEnhancer(audioSessionId);
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                stopTicker();
                long resumePos = exoPlayer != null
                        ? Math.max(lastKnownPositionMs, exoPlayer.getCurrentPosition())
                        : lastKnownPositionMs;
                boolean playWhenReady = exoPlayer == null || exoPlayer.getPlayWhenReady();
                String errorDetails = describePlaybackException(error);
                int httpCode = extractHttpStatusCode(error);
                Log.e(TAG, "onPlayerError client=" + (currentResult != null ? currentResult.clientName : "null")
                        + " http=" + httpCode
                        + " resumePos=" + resumePos
                        + " vItag=" + (activeVideoFormat != null ? activeVideoFormat.itag : -1)
                        + " aItag=" + (activeAudioFormat != null ? activeAudioFormat.itag : -1)
                        + " manifest=" + isUsingManifestSource
                        + " detail=" + errorDetails, error);

                if (attemptErrorRecovery(resumePos, playWhenReady, httpCode)) {
                    return;
                }

                if (listener != null) {
                    listener.onPlayerError(errorDetails);
                }
            }
        });
        exoPlayer.setVolume(isMuted ? 0f : 1f);
        exoPlayer.setPlaybackSpeed(playbackSpeed);
        exoPlayer.setRepeatMode(repeatOne ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        exoPlayer.setPlaylistMetadata(currentMediaMetadata);
        setupOrUpdateLoudnessEnhancer(exoPlayer.getAudioSessionId());
        if (playerView != null) {
            playerView.setPlayer(exoPlayer);
        }
    }

    private void triggerSleepPause() {
        sleepDeadlineMs = 0L;
        sleepAtEndOfVideo = false;
        if (exoPlayer != null) {
            exoPlayer.pause();
        }
        if (extrasListener != null) {
            extrasListener.onSleepTimerTick(0L, false);
            extrasListener.onSleepTimerTriggered();
        }
    }

    private void notifyState() {
        if (exoPlayer == null || listener == null) return;
        int state = exoPlayer.getPlaybackState();
        boolean isBuffering = state == Player.STATE_BUFFERING;
        boolean isEnded = state == Player.STATE_ENDED;
        boolean isPlaying = exoPlayer.isPlaying();
        listener.onStateChanged(isPlaying, isBuffering, isEnded);
        long dur = exoPlayer.getDuration();
        if (dur != C.TIME_UNSET && dur > 0) {
            listener.onProgress(Math.max(0L, exoPlayer.getCurrentPosition()), dur, exoPlayer.getBufferedPercentage());
        }
    }

    private void startTicker() {
        if (isTickerRunning) return;
        isTickerRunning = true;
        mainHandler.removeCallbacks(progressTicker);
        mainHandler.post(progressTicker);
    }

    private void stopTicker() {
        isTickerRunning = false;
        mainHandler.removeCallbacks(progressTicker);
    }

    public void loadStream(@NonNull PlayerStreamFetcher.StreamFetchResult result) {
        loadStream(result, 0L, true);
    }

    public void loadStream(@NonNull PlayerStreamFetcher.StreamFetchResult result, long startPositionMs, boolean playWhenReady) {
        ensurePlayer();
        this.isOfflineMode = false;
        this.rootResult = result;
        this.fallbackCandidateIndex = -1;
        this.triedReactiveRefresh = false;
        this.activeCaptionTrack = null;
        this.loopPointAMs = -1L;
        this.loopPointBMs = -1L;
        this.lastKnownPositionMs = Math.max(0L, startPositionMs);
        if (extrasListener != null) {
            extrasListener.onAbLoopChanged(-1L, -1L);
        }
        applyStreamFetchResult(result, this.lastKnownPositionMs, playWhenReady);
    }

    public boolean loadLocalOfflineItem(@NonNull com.anis.android.watch.offline.OfflineItem item) {
        if (!item.isPlayableOffline()) {
            return false;
        }
        ensurePlayer();
        this.isOfflineMode = true;
        this.rootResult = null;
        this.currentResult = null;
        this.currentManifest = null;
        this.activeVideoFormat = null;
        this.activeAudioFormat = null;
        this.activeCaptionTrack = null;
        this.isUsingManifestSource = false;
        this.fallbackCandidateIndex = -1;
        this.lastKnownPositionMs = 0L;
        this.loopPointAMs = -1L;
        this.loopPointBMs = -1L;
        this.audioOnlyMode = item.isAudioOnly || !item.hasVideoFile();
        if (extrasListener != null) {
            extrasListener.onAbLoopChanged(-1L, -1L);
        }

        String artwork = (item.localThumbnailPath != null && !item.localThumbnailPath.isEmpty()
                && new java.io.File(item.localThumbnailPath).exists())
                ? Uri.fromFile(new java.io.File(item.localThumbnailPath)).toString()
                : item.thumbnailUrl;
        setMediaMetadata(item.title, item.channelName, artwork);

        androidx.media3.datasource.DefaultDataSource.Factory dsFactory =
                new androidx.media3.datasource.DefaultDataSource.Factory(appContext);
        androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory progFactory =
                new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dsFactory);

        androidx.media3.exoplayer.source.MediaSource source;
        if (item.hasVideoFile() && item.hasAudioFile()) {
            androidx.media3.exoplayer.source.MediaSource videoSource = progFactory.createMediaSource(
                    MediaItem.fromUri(Uri.fromFile(new java.io.File(item.videoFilePath))));
            androidx.media3.exoplayer.source.MediaSource audioSource = progFactory.createMediaSource(
                    MediaItem.fromUri(Uri.fromFile(new java.io.File(item.audioFilePath))));
            source = new androidx.media3.exoplayer.source.MergingMediaSource(videoSource, audioSource);
        } else if (item.hasVideoFile()) {
            source = progFactory.createMediaSource(
                    MediaItem.fromUri(Uri.fromFile(new java.io.File(item.videoFilePath))));
        } else {
            source = progFactory.createMediaSource(
                    MediaItem.fromUri(Uri.fromFile(new java.io.File(item.audioFilePath))));
        }

        exoPlayer.setMediaSource(source);
        exoPlayer.prepare();
        exoPlayer.setPlayWhenReady(true);
        notifyState();
        return true;
    }

    private void applyStreamFetchResult(
            @NonNull PlayerStreamFetcher.StreamFetchResult result,
            long positionMs,
            boolean playWhenReady
    ) {
        this.currentResult = result;
        this.currentManifest = result.manifest;
        this.activeVideoFormat = null;
        this.activeAudioFormat = null;
        this.isUsingManifestSource = false;
        this.triedH264AacFallback = false;
        this.triedManifestFallback = false;
        this.triedMuxedFallback = false;

        Log.d(TAG, "applyStreamFetchResult client=" + result.clientName
                + " videoId=" + (currentManifest != null ? currentManifest.videoId : "")
                + " preferManifest=" + result.preferManifestSource
                + " audioOnly=" + audioOnlyMode
                + " posMs=" + positionMs);
        applyLoudnessGain();
        applySelectedFormatsAndPrepare(positionMs, playWhenReady);
    }

    public void selectResolution(@NonNull String resolution) {
        this.preferredResolution = resolution;
        prefs.edit().putString(PREF_NATIVE_RESOLUTION, resolution).apply();
        if (currentManifest == null || exoPlayer == null) return;

        if (isUsingManifestSource) {
            applyManifestTrackConstraints();
            return;
        }
        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        applySelectedFormatsAndPrepare(pos, playWhenReady);
    }

    public void selectVideoCodec(@NonNull String codec) {
        this.preferredVideoCodec = codec;
        prefs.edit().putString(PREF_NATIVE_VIDEO_CODEC, codec).apply();
        if (currentManifest == null || exoPlayer == null) return;

        if (isUsingManifestSource) {
            applyManifestTrackConstraints();
            return;
        }
        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        applySelectedFormatsAndPrepare(pos, playWhenReady);
    }

    public void selectAudioCodec(@NonNull String codec) {
        this.preferredAudioCodec = codec;
        prefs.edit().putString(PREF_NATIVE_AUDIO_CODEC, codec).apply();
        if (currentManifest == null || exoPlayer == null) return;

        if (isUsingManifestSource) {
            applyManifestTrackConstraints();
            return;
        }
        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        applySelectedFormatsAndPrepare(pos, playWhenReady);
    }

    public void selectExactVideoFormat(@NonNull StreamFormat videoFormat) {
        if (currentManifest == null || exoPlayer == null) return;
        this.audioOnlyMode = false;
        if (allowAudioOnly) {
            prefs.edit().putBoolean(PREF_NATIVE_AUDIO_ONLY, false).apply();
        }
        this.preferredResolution = videoFormat.getResolutionKey();
        if (!videoFormat.codecFamily.isEmpty()) {
            this.preferredVideoCodec = videoFormat.codecFamily;
        }
        prefs.edit()
                .putString(PREF_NATIVE_RESOLUTION, preferredResolution)
                .putString(PREF_NATIVE_VIDEO_CODEC, preferredVideoCodec)
                .apply();

        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        StreamFormat audio = currentManifest.selectAudioFormat(preferredAudioCodec);
        prepareFormats(videoFormat, audio, pos, playWhenReady);
    }

    public void selectExactAudioFormat(@NonNull StreamFormat audioFormat) {
        if (currentManifest == null || exoPlayer == null) return;
        if (!audioFormat.codecFamily.isEmpty()) {
            this.preferredAudioCodec = audioFormat.codecFamily;
            prefs.edit().putString(PREF_NATIVE_AUDIO_CODEC, preferredAudioCodec).apply();
        }
        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        if (audioOnlyMode) {
            prepareFormats(null, audioFormat, pos, playWhenReady);
            return;
        }
        StreamFormat video = activeVideoFormat != null
                ? activeVideoFormat
                : currentManifest.selectVideoFormat(preferredResolution, preferredVideoCodec);
        if (video == null) {
            this.audioOnlyMode = true;
            prefs.edit().putBoolean(PREF_NATIVE_AUDIO_ONLY, true).apply();
        }
        prepareFormats(video, audioFormat, pos, playWhenReady);
    }

    public void setAudioOnlyMode(boolean enabled) {
        if (!allowAudioOnly) return;
        this.audioOnlyMode = enabled;
        prefs.edit().putBoolean(PREF_NATIVE_AUDIO_ONLY, enabled).apply();
        if (currentManifest == null || exoPlayer == null) return;

        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        applySelectedFormatsAndPrepare(pos, playWhenReady);
    }

    /**
     * Switches audio-only mode without overwriting the user's persisted preference
     * (used for PiP-to-background headphones handoff and restoring video on return).
     */
    public void setTransientAudioOnlyMode(boolean enabled) {
        if (!allowAudioOnly || this.audioOnlyMode == enabled) return;
        this.audioOnlyMode = enabled;
        if (currentManifest == null || exoPlayer == null) return;

        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        applySelectedFormatsAndPrepare(pos, playWhenReady);
    }

    public boolean isAudioOnlyMode() {
        return audioOnlyMode;
    }

    public void setActiveCaptionTrack(@Nullable CaptionTrack track) {
        this.activeCaptionTrack = track;
        if (exoPlayer == null || currentManifest == null) return;
        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        if (isUsingManifestSource) {
            applyManifestTrackConstraints();
            if (track == null) return;
        }
        if (activeVideoFormat != null || activeAudioFormat != null) {
            prepareFormats(activeVideoFormat, activeAudioFormat, pos, playWhenReady);
        } else {
            applySelectedFormatsAndPrepare(pos, playWhenReady);
        }
    }

    @Nullable
    public CaptionTrack getActiveCaptionTrack() {
        return activeCaptionTrack;
    }

    public void setSkipSilenceEnabled(boolean enabled) {
        this.skipSilenceEnabled = enabled;
        prefs.edit().putBoolean(PREF_NATIVE_SKIP_SILENCE, enabled).apply();
        if (exoPlayer != null) {
            exoPlayer.setSkipSilenceEnabled(enabled);
        }
    }

    public boolean isSkipSilenceEnabled() {
        return skipSilenceEnabled;
    }

    public void setLoudnessNormalizeEnabled(boolean enabled) {
        this.loudnessNormalizeEnabled = enabled;
        prefs.edit().putBoolean(PREF_NATIVE_LOUDNESS_NORM, enabled).apply();
        applyLoudnessGain();
    }

    public boolean isLoudnessNormalizeEnabled() {
        return loudnessNormalizeEnabled;
    }

    public void setVolumeBoostDb(int boostDb) {
        this.volumeBoostDb = Math.max(0, Math.min(12, boostDb));
        prefs.edit().putInt(PREF_NATIVE_VOLUME_BOOST_DB, this.volumeBoostDb).apply();
        applyLoudnessGain();
    }

    public int getVolumeBoostDb() {
        return volumeBoostDb;
    }

    public void setAbLoopMarkers(long pointAMs, long pointBMs) {
        this.loopPointAMs = pointAMs;
        this.loopPointBMs = pointBMs;
        if (extrasListener != null) {
            extrasListener.onAbLoopChanged(loopPointAMs, loopPointBMs);
        }
        if (exoPlayer != null && loopPointAMs >= 0L && loopPointBMs > loopPointAMs) {
            startTicker();
        }
    }

    public long getLoopPointAMs() {
        return loopPointAMs;
    }

    public long getLoopPointBMs() {
        return loopPointBMs;
    }

    public void startSleepTimerMinutes(int minutes) {
        if (minutes <= 0) {
            cancelSleepTimer();
            return;
        }
        this.sleepAtEndOfVideo = false;
        this.sleepDeadlineMs = System.currentTimeMillis() + (minutes * 60_000L);
        if (extrasListener != null) {
            extrasListener.onSleepTimerTick(minutes * 60_000L, false);
        }
        if (exoPlayer != null && exoPlayer.isPlaying()) {
            startTicker();
        }
    }

    public void setSleepAtEndOfVideo() {
        this.sleepDeadlineMs = 0L;
        this.sleepAtEndOfVideo = true;
        if (extrasListener != null) {
            extrasListener.onSleepTimerTick(1L, true);
        }
    }

    public void cancelSleepTimer() {
        this.sleepDeadlineMs = 0L;
        this.sleepAtEndOfVideo = false;
        if (extrasListener != null) {
            extrasListener.onSleepTimerTick(0L, false);
        }
    }

    public boolean isSleepTimerActive() {
        return sleepAtEndOfVideo || sleepDeadlineMs > System.currentTimeMillis();
    }

    public long getSleepRemainingMs() {
        if (sleepAtEndOfVideo) return -1L;
        if (sleepDeadlineMs <= 0L) return 0L;
        return Math.max(0L, sleepDeadlineMs - System.currentTimeMillis());
    }

    private void setupOrUpdateLoudnessEnhancer(int audioSessionId) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) {
            return;
        }
        releaseLoudnessEnhancer();
        try {
            loudnessEnhancer = new LoudnessEnhancer(audioSessionId);
            applyLoudnessGain();
        } catch (Throwable t) {
            Log.w(TAG, "LoudnessEnhancer unavailable on device: " + t.getMessage());
            loudnessEnhancer = null;
        }
    }

    private void applyLoudnessGain() {
        if (loudnessEnhancer == null) return;
        try {
            int gainMb = volumeBoostDb * 100;
            if (loudnessNormalizeEnabled && currentManifest != null && !Double.isNaN(currentManifest.loudnessDb)) {
                double delta = -currentManifest.loudnessDb;
                if (delta > 1.0) {
                    gainMb += Math.min(800, (int) Math.round((delta - 1.0) * 80.0));
                }
            }
            gainMb = Math.max(0, Math.min(1500, gainMb));
            loudnessEnhancer.setTargetGain(gainMb);
            loudnessEnhancer.setEnabled(gainMb > 0);
        } catch (Throwable ignored) {
        }
    }

    private void releaseLoudnessEnhancer() {
        if (loudnessEnhancer != null) {
            try {
                loudnessEnhancer.release();
            } catch (Throwable ignored) {
            }
            loudnessEnhancer = null;
        }
    }

    private void applySelectedFormatsAndPrepare(long positionMs, boolean playWhenReady) {
        if (currentManifest == null || currentResult == null) return;

        if (audioOnlyMode && !currentManifest.audioFormats.isEmpty()) {
            StreamFormat audio = currentManifest.selectAudioFormat(preferredAudioCodec);
            if (audio != null) {
                prepareFormats(null, audio, positionMs, playWhenReady);
                return;
            }
        }

        if (currentResult.preferManifestSource && prepareManifestSource(positionMs, playWhenReady)) {
            return;
        }

        if (currentManifest.hasAdaptivePair()) {
            StreamFormat video = currentManifest.selectVideoFormat(preferredResolution, preferredVideoCodec);
            StreamFormat audio = currentManifest.selectAudioFormat(preferredAudioCodec);
            if (video != null && audio != null) {
                prepareFormats(video, audio, positionMs, playWhenReady);
                return;
            }
        }

        if (!currentManifest.muxedFormats.isEmpty()) {
            StreamFormat muxed = currentManifest.selectBestMuxedFormat(preferredResolution);
            if (muxed != null) {
                prepareFormats(muxed, null, positionMs, playWhenReady);
                return;
            }
        }

        if (prepareManifestSource(positionMs, playWhenReady)) {
            return;
        }

        if (listener != null) {
            listener.onPlayerError("No playable stream found in v1/player response");
        }
    }

    private boolean prepareManifestSource(long positionMs, boolean playWhenReady) {
        if (exoPlayer == null || currentManifest == null) return false;
        DataSource.Factory dataSourceFactory = buildUncachedDataSourceFactory();

        MediaSource baseSource = null;
        if (!currentManifest.hlsManifestUrl.isEmpty()) {
            Log.d(TAG, "Preparing HLS manifest client=" + (currentResult != null ? currentResult.clientName : "")
                    + " posMs=" + positionMs);
            baseSource = new HlsMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(buildMediaItem(currentManifest.hlsManifestUrl));
        } else if (!currentManifest.dashManifestUrl.isEmpty()) {
            Log.d(TAG, "Preparing DASH manifest client=" + (currentResult != null ? currentResult.clientName : "")
                    + " posMs=" + positionMs);
            baseSource = new DashMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(buildMediaItem(currentManifest.dashManifestUrl));
        }
        if (baseSource == null) return false;

        isUsingManifestSource = true;
        triedManifestFallback = true;
        activeVideoFormat = null;
        activeAudioFormat = null;
        applyManifestTrackConstraints();

        MediaSource finalSource = mergeCaptionIfSelected(baseSource, dataSourceFactory);
        prepareAndStart(finalSource, positionMs, playWhenReady);
        if (listener != null) listener.onActiveFormatsChanged(null, null);
        return true;
    }

    private void prepareFormats(
            @Nullable StreamFormat video,
            @Nullable StreamFormat audio,
            long positionMs,
            boolean playWhenReady
    ) {
        if (exoPlayer == null || currentResult == null || (video == null && audio == null)) return;
        this.isUsingManifestSource = false;
        this.activeVideoFormat = video;
        this.activeAudioFormat = audio;

        Log.d(TAG, "prepareFormats client=" + currentResult.clientName
                + (video != null
                ? " video=[" + video.itag + " " + video.getResolutionKey() + " " + video.codecFamily + " clen=" + video.contentLength + "]"
                : " video=AUDIO_ONLY")
                + (audio != null ? " audio=[" + audio.itag + " " + audio.codecFamily + " clen=" + audio.contentLength + "]" : " muxed=true")
                + " cc=" + (activeCaptionTrack != null ? activeCaptionTrack.languageCode : "off")
                + " posMs=" + positionMs);

        DataSource.Factory uncachedFactory = buildUncachedDataSourceFactory();
        DataSource.Factory cachedFactory = StreamCacheManager.wrapDataSourceFactory(appContext, uncachedFactory);
        ProgressiveMediaSource.Factory progFactory = new ProgressiveMediaSource.Factory(cachedFactory);

        MediaSource baseSource;
        if (video == null) {
            baseSource = progFactory.createMediaSource(buildMediaItem(audio.url));
        } else if (audio != null && !video.isMuxed()) {
            MediaSource videoSource = progFactory.createMediaSource(buildMediaItem(video.url));
            MediaSource audioSource = progFactory.createMediaSource(buildMediaItem(audio.url));
            baseSource = new MergingMediaSource(true, videoSource, audioSource);
        } else {
            baseSource = progFactory.createMediaSource(buildMediaItem(video.url));
        }

        // Clear manifest-only track constraints while honoring active caption visibility
        TrackSelectionParameters.Builder tspBuilder = exoPlayer.getTrackSelectionParameters()
                .buildUpon()
                .clearVideoSizeConstraints()
                .setPreferredVideoMimeTypes()
                .setPreferredAudioMimeTypes()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, activeCaptionTrack == null);
        exoPlayer.setTrackSelectionParameters(tspBuilder.build());

        MediaSource finalSource = mergeCaptionIfSelected(baseSource, uncachedFactory);
        prepareAndStart(finalSource, positionMs, playWhenReady);

        if (listener != null) {
            listener.onActiveFormatsChanged(activeVideoFormat, activeAudioFormat);
        }
    }

    private void prepareAndStart(@NonNull MediaSource source, long positionMs, boolean playWhenReady) {
        exoPlayer.setMediaSource(source, positionMs);
        exoPlayer.setPlaylistMetadata(currentMediaMetadata);
        exoPlayer.setPlaybackSpeed(playbackSpeed);
        exoPlayer.setVolume(isMuted ? 0f : 1f);
        exoPlayer.setSkipSilenceEnabled(skipSilenceEnabled);
        exoPlayer.setPlayWhenReady(playWhenReady);
        exoPlayer.prepare();
        if (mediaSessionEnabled && playWhenReady) {
            NativePlaybackService.attachPlayer(appContext, exoPlayer);
        }
    }

    private MediaItem buildMediaItem(@NonNull String uri) {
        return new MediaItem.Builder()
                .setUri(Uri.parse(uri))
                .setMediaMetadata(currentMediaMetadata)
                .build();
    }

    private MediaSource mergeCaptionIfSelected(@NonNull MediaSource baseSource, @NonNull DataSource.Factory factory) {
        if (activeCaptionTrack == null || activeCaptionTrack.getWebVttUrl().isEmpty()) {
            return baseSource;
        }
        MediaItem.SubtitleConfiguration subtitleConfig = new MediaItem.SubtitleConfiguration.Builder(
                Uri.parse(activeCaptionTrack.getWebVttUrl()))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(activeCaptionTrack.languageCode)
                .setLabel(activeCaptionTrack.getDisplayLabel())
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build();
        MediaSource subtitleSource = new SingleSampleMediaSource.Factory(factory)
                .createMediaSource(subtitleConfig, C.TIME_UNSET);
        return new MergingMediaSource(true, baseSource, subtitleSource);
    }

    private boolean attemptErrorRecovery(long resumePos, boolean playWhenReady, int httpCode) {
        if (exoPlayer == null) return false;

        // 1. Try H.264 + AAC inside the same manifest if VP9/AV1/Opus failed
        if (currentManifest != null && !isUsingManifestSource && !triedH264AacFallback
                && currentManifest.hasAdaptivePair()) {
            triedH264AacFallback = true;
            StreamFormat h264Video = audioOnlyMode ? null : currentManifest.selectVideoFormat(preferredResolution, "H.264");
            StreamFormat aacAudio = currentManifest.selectAudioFormat("AAC");
            boolean differs = aacAudio != null
                    && (audioOnlyMode
                    ? (activeAudioFormat == null || aacAudio.itag != activeAudioFormat.itag)
                    : (h264Video != null && (activeVideoFormat == null || h264Video.itag != activeVideoFormat.itag
                    || activeAudioFormat == null || aacAudio.itag != activeAudioFormat.itag)));
            if (differs) {
                Log.w(TAG, "Recovering with H.264/AAC fallback on client=" + currentResult.clientName);
                prepareFormats(h264Video, aacAudio, resumePos, playWhenReady);
                return true;
            }
        }

        // 2. Try HLS / DASH manifest within the same client response
        if (currentManifest != null && !triedManifestFallback && !audioOnlyMode && currentManifest.hasManifestStreams()) {
            Log.w(TAG, "Recovering with HLS/DASH manifest fallback on client=" + currentResult.clientName);
            if (prepareManifestSource(resumePos, playWhenReady)) {
                return true;
            }
        }

        // 3. Try muxed format within the same client response
        if (currentManifest != null && !triedMuxedFallback && !audioOnlyMode && !currentManifest.muxedFormats.isEmpty()) {
            triedMuxedFallback = true;
            StreamFormat muxed = currentManifest.selectBestMuxedFormat(preferredResolution);
            if (muxed != null && (activeVideoFormat == null || muxed.itag != activeVideoFormat.itag)) {
                Log.w(TAG, "Recovering with muxed format fallback itag=" + muxed.itag);
                prepareFormats(muxed, null, resumePos, playWhenReady);
                return true;
            }
        }

        // 4. Advance to next InnerTube client in cascade
        if (rootResult != null && fallbackCandidateIndex + 1 < rootResult.fallbackCandidates.size()) {
            fallbackCandidateIndex++;
            PlayerStreamFetcher.StreamFetchResult nextCandidate =
                    rootResult.fallbackCandidates.get(fallbackCandidateIndex);
            Log.w(TAG, "Advancing to fallback InnerTube client [" + (fallbackCandidateIndex + 1)
                    + "/" + rootResult.fallbackCandidates.size() + "]: " + nextCandidate.clientName);
            applyStreamFetchResult(nextCandidate, resumePos, playWhenReady);
            return true;
        }

        // 5. Reactive-only expired URL refresh (at most once per load, only on 403/410 or expired manifest)
        boolean looksExpired = httpCode == 403 || httpCode == 410
                || (currentResult != null && currentResult.isLikelyExpired());
        String videoId = currentManifest != null ? currentManifest.videoId : "";
        if (!triedReactiveRefresh && looksExpired && reactiveRefreshHandler != null && !videoId.isEmpty()) {
            triedReactiveRefresh = true;
            Log.w(TAG, "Triggering reactive single-shot refresh for expired stream videoId=" + videoId
                    + " http=" + httpCode + " resumePos=" + resumePos);
            reactiveRefreshHandler.refreshExpiredStream(videoId, resumePos, playWhenReady);
            return true;
        }

        return false;
    }

    private int extractHttpStatusCode(@NonNull PlaybackException error) {
        Throwable cause = error.getCause();
        while (cause != null) {
            if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
                return ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
            }
            cause = cause.getCause();
        }
        return -1;
    }

    private String describePlaybackException(@NonNull PlaybackException error) {
        int code = extractHttpStatusCode(error);
        if (code > 0) {
            return "HTTP " + code + " (" + (currentResult != null ? currentResult.clientName : "stream") + ")";
        }
        Throwable cause = error.getCause();
        String base = error.getMessage() != null ? error.getMessage() : "Playback error (" + error.errorCode + ")";
        if (cause != null && cause.getMessage() != null && !cause.getMessage().isEmpty()) {
            return base + ": " + cause.getMessage();
        }
        return base;
    }

    private void applyManifestTrackConstraints() {
        if (exoPlayer == null) return;
        TrackSelectionParameters.Builder builder = exoPlayer.getTrackSelectionParameters().buildUpon();
        if (StreamingManifest.AUTO.equalsIgnoreCase(preferredResolution)) {
            builder.clearVideoSizeConstraints();
        } else {
            int maxHeight = StreamingManifest.parseHeightFromLabel(preferredResolution);
            if (maxHeight > 0) {
                builder.setMaxVideoSize(Integer.MAX_VALUE, maxHeight);
            }
        }
        String videoMime = mapCodecFamilyToVideoMime(preferredVideoCodec);
        if (videoMime != null) {
            builder.setPreferredVideoMimeType(videoMime);
        } else {
            builder.setPreferredVideoMimeTypes();
        }
        String audioMime = mapCodecFamilyToAudioMime(preferredAudioCodec);
        if (audioMime != null) {
            builder.setPreferredAudioMimeType(audioMime);
        } else {
            builder.setPreferredAudioMimeTypes();
        }
        if (activeCaptionTrack != null && !activeCaptionTrack.languageCode.isEmpty()) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setPreferredTextLanguage(activeCaptionTrack.languageCode);
        } else {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        }
        exoPlayer.setTrackSelectionParameters(builder.build());
    }

    @Nullable
    private static String mapCodecFamilyToVideoMime(@Nullable String codec) {
        if (codec == null || codec.isEmpty() || StreamingManifest.AUTO.equalsIgnoreCase(codec)) return null;
        if ("AV1".equalsIgnoreCase(codec)) return MimeTypes.VIDEO_AV1;
        if ("VP9".equalsIgnoreCase(codec)) return MimeTypes.VIDEO_VP9;
        if ("H.264".equalsIgnoreCase(codec)) return MimeTypes.VIDEO_H264;
        if ("HEVC".equalsIgnoreCase(codec)) return MimeTypes.VIDEO_H265;
        return null;
    }

    @Nullable
    private static String mapCodecFamilyToAudioMime(@Nullable String codec) {
        if (codec == null || codec.isEmpty() || StreamingManifest.AUTO.equalsIgnoreCase(codec)) return null;
        if ("Opus".equalsIgnoreCase(codec)) return MimeTypes.AUDIO_OPUS;
        if ("AAC".equalsIgnoreCase(codec)) return MimeTypes.AUDIO_AAC;
        return null;
    }

    private DataSource.Factory buildUncachedDataSourceFactory() {
        String label = currentResult != null ? currentResult.clientName : "STREAM";
        String ua = currentResult != null ? currentResult.userAgent : null;
        Map<String, String> headers = (currentResult != null && currentResult.httpHeaders != null && !currentResult.httpHeaders.isEmpty())
                ? new HashMap<>(currentResult.httpHeaders)
                : null;
        return new YoutubeRangeDataSource.Factory(label, ua, headers);
    }

    @NonNull
    public PlayerStats buildStatsSnapshot(int bufferedPercent) {
        String client = currentResult != null ? currentResult.clientName : "-";
        String vid = currentManifest != null ? currentManifest.videoId : "";
        int vItag = activeVideoFormat != null ? activeVideoFormat.itag : -1;
        String vSummary;
        if (activeVideoFormat != null) {
            vSummary = activeVideoFormat.getVideoDisplayLabel() + " [itag " + activeVideoFormat.itag + "]";
        } else if (exoPlayer != null && exoPlayer.getVideoFormat() != null) {
            Format vf = exoPlayer.getVideoFormat();
            vSummary = vf.height + "p" + (vf.frameRate > 0 ? " " + Math.round(vf.frameRate) + "fps" : "")
                    + (vf.codecs != null ? " • " + vf.codecs : "");
        } else {
            vSummary = isUsingManifestSource ? "Adaptive Stream" : "-";
        }

        String aSummary;
        if (activeAudioFormat != null) {
            aSummary = activeAudioFormat.getAudioDisplayLabel() + " [itag " + activeAudioFormat.itag + "]";
        } else if (exoPlayer != null && exoPlayer.getAudioFormat() != null) {
            Format af = exoPlayer.getAudioFormat();
            aSummary = (af.codecs != null ? af.codecs : "Audio")
                    + (af.bitrate > 0 ? " • " + Math.round(af.bitrate / 1000f) + " kbps" : "");
        } else {
            aSummary = "-";
        }

        int dropped = 0;
        if (exoPlayer != null) {
            DecoderCounters dc = exoPlayer.getVideoDecoderCounters();
            if (dc != null) {
                dc.ensureUpdated();
                dropped = dc.droppedBufferCount;
            }
        }
        long bw = bandwidthMeter != null ? bandwidthMeter.getBitrateEstimate() : 0L;
        long cacheBytes = StreamCacheManager.getUsedBytes(appContext);
        double loudness = currentManifest != null ? currentManifest.loudnessDb : Double.NaN;
        String cc = activeCaptionTrack != null ? activeCaptionTrack.getDisplayLabel() : "Off";

        return new PlayerStats(
                client,
                vid,
                isUsingManifestSource,
                audioOnlyMode,
                vItag,
                vSummary,
                aSummary,
                dropped,
                bw,
                bufferedPercent,
                cacheBytes,
                loudness,
                playbackSpeed,
                cc
        );
    }

    public void setRepeatOne(boolean repeatOne) {
        this.repeatOne = repeatOne;
        if (exoPlayer != null) {
            exoPlayer.setRepeatMode(repeatOne ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        }
    }

    public void play() {
        if (exoPlayer != null) {
            exoPlayer.play();
        }
    }

    public void pause() {
        if (exoPlayer != null) {
            exoPlayer.pause();
        }
    }

    public void seekTo(long positionMs) {
        if (exoPlayer != null) {
            long dur = exoPlayer.getDuration();
            long clamped = Math.max(0L, positionMs);
            if (dur != C.TIME_UNSET && dur > 0) {
                clamped = Math.min(clamped, dur);
            }
            exoPlayer.seekTo(clamped);
        }
    }

    public void seekBy(long deltaMs) {
        if (exoPlayer != null) {
            seekTo(exoPlayer.getCurrentPosition() + deltaMs);
        }
    }

    public void setPlaybackSpeed(float speed) {
        this.playbackSpeed = speed;
        if (exoPlayer != null) {
            exoPlayer.setPlaybackSpeed(speed);
        }
    }

    public float getPlaybackSpeed() {
        return playbackSpeed;
    }

    public void setMuted(boolean muted) {
        this.isMuted = muted;
        if (exoPlayer != null) {
            exoPlayer.setVolume(muted ? 0f : 1f);
        }
    }

    public boolean isMuted() {
        return isMuted;
    }

    public boolean isPlaying() {
        return exoPlayer != null && exoPlayer.isPlaying();
    }

    public long getCurrentPositionMs() {
        return exoPlayer != null ? Math.max(0L, exoPlayer.getCurrentPosition()) : 0L;
    }

    public long getDurationMs() {
        if (exoPlayer == null) return 0L;
        long dur = exoPlayer.getDuration();
        return dur == C.TIME_UNSET ? 0L : Math.max(0L, dur);
    }

    public StreamingManifest getCurrentManifest() {
        return currentManifest;
    }

    public List<CaptionTrack> getAvailableCaptionTracks() {
        return currentManifest != null ? currentManifest.captionTracks : Collections.emptyList();
    }

    public StreamFormat getActiveVideoFormat() {
        return activeVideoFormat;
    }

    public StreamFormat getActiveAudioFormat() {
        return activeAudioFormat;
    }

    public String getPreferredResolution() {
        return preferredResolution;
    }

    public String getPreferredVideoCodec() {
        return preferredVideoCodec;
    }

    public String getPreferredAudioCodec() {
        return preferredAudioCodec;
    }

    public String getActiveQualitySummary() {
        if (audioOnlyMode) {
            return activeAudioFormat != null
                    ? "Audio • " + activeAudioFormat.codecFamily
                    : "Audio-Only";
        }
        if (activeVideoFormat != null) {
            String res = activeVideoFormat.getResolutionKey();
            if (!activeVideoFormat.codecFamily.isEmpty()) {
                return res + " • " + activeVideoFormat.codecFamily;
            }
            return res;
        }
        if (isUsingManifestSource) {
            if (exoPlayer != null && exoPlayer.getVideoFormat() != null && exoPlayer.getVideoFormat().height > 0) {
                return exoPlayer.getVideoFormat().height + "p";
            }
            return StreamingManifest.AUTO.equalsIgnoreCase(preferredResolution)
                    ? "Auto (Stream)"
                    : preferredResolution;
        }
        return "Auto";
    }

    public List<String> getAvailableResolutions() {
        return currentManifest != null ? currentManifest.getAvailableResolutions() : Collections.emptyList();
    }

    public List<String> getAvailableVideoCodecs() {
        return currentManifest != null ? currentManifest.getAvailableVideoCodecs() : Collections.emptyList();
    }

    public List<String> getAvailableAudioCodecs() {
        return currentManifest != null ? currentManifest.getAvailableAudioCodecs() : Collections.emptyList();
    }

    public void stopAndClear() {
        stopTicker();
        cancelSleepTimer();
        loopPointAMs = -1L;
        loopPointBMs = -1L;
        if (exoPlayer != null) {
            exoPlayer.stop();
            exoPlayer.clearMediaItems();
        }
        if (mediaSessionEnabled) {
            NativePlaybackService.detachAndStop(appContext);
        }
        currentResult = null;
        rootResult = null;
        currentManifest = null;
        activeVideoFormat = null;
        activeAudioFormat = null;
        activeCaptionTrack = null;
        fallbackCandidateIndex = -1;
        lastKnownPositionMs = 0L;
        isOfflineMode = false;
    }

    public void release() {
        stopTicker();
        cancelSleepTimer();
        releaseLoudnessEnhancer();
        if (mediaSessionEnabled) {
            NativePlaybackService.detachAndStop(appContext);
        }
        if (playerView != null) {
            playerView.setPlayer(null);
            playerView = null;
        }
        if (exoPlayer != null) {
            exoPlayer.release();
            exoPlayer = null;
        }
        currentResult = null;
        rootResult = null;
        currentManifest = null;
        activeVideoFormat = null;
        activeAudioFormat = null;
        activeCaptionTrack = null;
        fallbackCandidateIndex = -1;
        lastKnownPositionMs = 0L;
        isUsingManifestSource = false;
        isOfflineMode = false;
        audioOnlyMode = false;
        NativePlaybackService.clearSharedMainControllerIfSame(this);
    }
}
