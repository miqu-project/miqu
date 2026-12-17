package com.anis.android.watch.nativeplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.ui.PlayerView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Native Media3 / ExoPlayer controller for playing YouTube v1/player streamingData formats
 * with full resolution and codec selection control.
 */
@OptIn(markerClass = UnstableApi.class)
public class NativeExoPlayerController {

    private static final String TAG = "NativeExoPlayerCtrl";

    public static final String PREF_NATIVE_RESOLUTION = "pref_native_resolution";
    public static final String PREF_NATIVE_VIDEO_CODEC = "pref_native_video_codec";
    public static final String PREF_NATIVE_AUDIO_CODEC = "pref_native_audio_codec";

    public interface NativePlayerListener {
        void onStateChanged(boolean isPlaying, boolean isBuffering, boolean isEnded);
        void onProgress(long positionMs, long durationMs, int bufferedPercent);
        void onActiveFormatsChanged(StreamFormat videoFormat, StreamFormat audioFormat);
        void onPlayerError(String message);
    }

    private final Context appContext;
    private final SharedPreferences prefs;
    private final NativePlayerListener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ExoPlayer exoPlayer;
    private PlayerView playerView;

    private PlayerStreamFetcher.StreamFetchResult rootResult;
    private PlayerStreamFetcher.StreamFetchResult currentResult;
    private StreamingManifest currentManifest;
    private StreamFormat activeVideoFormat;
    private StreamFormat activeAudioFormat;
    private boolean isUsingManifestSource = false;

    private int fallbackCandidateIndex = -1;
    private boolean triedH264AacFallback = false;
    private boolean triedManifestFallback = false;
    private boolean triedMuxedFallback = false;
    private long lastKnownPositionMs = 0L;

    private String preferredResolution;
    private String preferredVideoCodec;
    private String preferredAudioCodec;
    private float playbackSpeed = 1.0f;
    private boolean isMuted = false;
    private boolean repeatOne = false;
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
            if (listener != null) {
                listener.onProgress(pos, dur, buffered);
            }
            if (exoPlayer.isPlaying() || exoPlayer.getPlaybackState() == Player.STATE_BUFFERING) {
                mainHandler.postDelayed(this, 500L);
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
    }

    public void attachPlayerView(PlayerView view) {
        this.playerView = view;
        if (exoPlayer != null && playerView != null) {
            playerView.setPlayer(exoPlayer);
        }
    }

    private void ensurePlayer() {
        if (exoPlayer != null) return;
        exoPlayer = new ExoPlayer.Builder(appContext).build();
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
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                stopTicker();
                long resumePos = exoPlayer != null ? Math.max(lastKnownPositionMs, exoPlayer.getCurrentPosition()) : lastKnownPositionMs;
                boolean playWhenReady = exoPlayer == null || exoPlayer.getPlayWhenReady();
                String errorDetails = describePlaybackException(error);
                Log.e(TAG, "onPlayerError client=" + (currentResult != null ? currentResult.clientName : "null")
                        + " resumePos=" + resumePos
                        + " vItag=" + (activeVideoFormat != null ? activeVideoFormat.itag : -1)
                        + " aItag=" + (activeAudioFormat != null ? activeAudioFormat.itag : -1)
                        + " manifest=" + isUsingManifestSource
                        + " detail=" + errorDetails, error);

                if (attemptErrorRecovery(resumePos, playWhenReady)) {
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
        if (playerView != null) {
            playerView.setPlayer(exoPlayer);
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
        ensurePlayer();
        this.rootResult = result;
        this.fallbackCandidateIndex = -1;
        this.lastKnownPositionMs = 0L;
        applyStreamFetchResult(result, 0L, true);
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
                + " posMs=" + positionMs);
        applySelectedFormatsAndPrepare(positionMs, playWhenReady);
    }

    public void selectResolution(@NonNull String resolution) {
        this.preferredResolution = resolution;
        prefs.edit().putString(PREF_NATIVE_RESOLUTION, resolution).apply();
        if (currentManifest == null || exoPlayer == null) return;

        if (isUsingManifestSource) {
            applyManifestResolutionCap(resolution);
            return;
        }
        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        applySelectedFormatsAndPrepare(pos, playWhenReady);
    }

    public void selectVideoCodec(@NonNull String codec) {
        this.preferredVideoCodec = codec;
        prefs.edit().putString(PREF_NATIVE_VIDEO_CODEC, codec).apply();
        if (currentManifest == null || exoPlayer == null || isUsingManifestSource) return;

        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        applySelectedFormatsAndPrepare(pos, playWhenReady);
    }

    public void selectAudioCodec(@NonNull String codec) {
        this.preferredAudioCodec = codec;
        prefs.edit().putString(PREF_NATIVE_AUDIO_CODEC, codec).apply();
        if (currentManifest == null || exoPlayer == null || isUsingManifestSource) return;

        long pos = Math.max(0L, exoPlayer.getCurrentPosition());
        boolean playWhenReady = exoPlayer.getPlayWhenReady();
        applySelectedFormatsAndPrepare(pos, playWhenReady);
    }

    public void selectExactVideoFormat(@NonNull StreamFormat videoFormat) {
        if (currentManifest == null || exoPlayer == null) return;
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
        StreamFormat video = activeVideoFormat != null
                ? activeVideoFormat
                : currentManifest.selectVideoFormat(preferredResolution, preferredVideoCodec);
        prepareFormats(video, audioFormat, pos, playWhenReady);
    }

    private void applySelectedFormatsAndPrepare(long positionMs, boolean playWhenReady) {
        if (currentManifest == null || currentResult == null) return;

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
        DataSource.Factory dataSourceFactory = buildDataSourceFactory();

        if (!currentManifest.hlsManifestUrl.isEmpty()) {
            isUsingManifestSource = true;
            triedManifestFallback = true;
            Log.d(TAG, "Preparing HLS manifest client=" + (currentResult != null ? currentResult.clientName : "")
                    + " posMs=" + positionMs);
            MediaSource hlsSource = new HlsMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(currentManifest.hlsManifestUrl)));
            applyManifestResolutionCap(preferredResolution);
            exoPlayer.setMediaSource(hlsSource, positionMs);
            exoPlayer.setPlaybackSpeed(playbackSpeed);
            exoPlayer.setVolume(isMuted ? 0f : 1f);
            exoPlayer.setPlayWhenReady(playWhenReady);
            exoPlayer.prepare();
            if (listener != null) listener.onActiveFormatsChanged(null, null);
            return true;
        }

        if (!currentManifest.dashManifestUrl.isEmpty()) {
            isUsingManifestSource = true;
            triedManifestFallback = true;
            Log.d(TAG, "Preparing DASH manifest client=" + (currentResult != null ? currentResult.clientName : "")
                    + " posMs=" + positionMs);
            MediaSource dashSource = new DashMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(currentManifest.dashManifestUrl)));
            applyManifestResolutionCap(preferredResolution);
            exoPlayer.setMediaSource(dashSource, positionMs);
            exoPlayer.setPlaybackSpeed(playbackSpeed);
            exoPlayer.setVolume(isMuted ? 0f : 1f);
            exoPlayer.setPlayWhenReady(playWhenReady);
            exoPlayer.prepare();
            if (listener != null) listener.onActiveFormatsChanged(null, null);
            return true;
        }
        return false;
    }

    private void prepareFormats(StreamFormat video, StreamFormat audio, long positionMs, boolean playWhenReady) {
        if (exoPlayer == null || currentResult == null || video == null) return;
        this.isUsingManifestSource = false;
        this.activeVideoFormat = video;
        this.activeAudioFormat = audio;

        Log.d(TAG, "prepareFormats client=" + currentResult.clientName
                + " video=[" + video.itag + " " + video.getResolutionKey() + " " + video.codecFamily + " clen=" + video.contentLength + "]"
                + (audio != null ? " audio=[" + audio.itag + " " + audio.codecFamily + " clen=" + audio.contentLength + "]" : " muxed=true")
                + " posMs=" + positionMs);

        DataSource.Factory dataSourceFactory = buildDataSourceFactory();
        ProgressiveMediaSource.Factory progFactory = new ProgressiveMediaSource.Factory(dataSourceFactory);

        MediaSource source;
        if (audio != null && !video.isMuxed()) {
            MediaSource videoSource = progFactory.createMediaSource(MediaItem.fromUri(Uri.parse(video.url)));
            MediaSource audioSource = progFactory.createMediaSource(MediaItem.fromUri(Uri.parse(audio.url)));
            source = new MergingMediaSource(true, videoSource, audioSource);
        } else {
            source = progFactory.createMediaSource(MediaItem.fromUri(Uri.parse(video.url)));
        }

        exoPlayer.setMediaSource(source, positionMs);
        exoPlayer.setPlaybackSpeed(playbackSpeed);
        exoPlayer.setVolume(isMuted ? 0f : 1f);
        exoPlayer.setPlayWhenReady(playWhenReady);
        exoPlayer.prepare();

        if (listener != null) {
            listener.onActiveFormatsChanged(activeVideoFormat, activeAudioFormat);
        }
    }

    private boolean attemptErrorRecovery(long resumePos, boolean playWhenReady) {
        if (exoPlayer == null) return false;

        // 1. Try H.264 + AAC inside the same manifest if VP9/AV1/Opus failed
        if (currentManifest != null && !isUsingManifestSource && !triedH264AacFallback
                && currentManifest.hasAdaptivePair()) {
            triedH264AacFallback = true;
            StreamFormat h264Video = currentManifest.selectVideoFormat(preferredResolution, "H.264");
            StreamFormat aacAudio = currentManifest.selectAudioFormat("AAC");
            boolean differs = h264Video != null && aacAudio != null
                    && (activeVideoFormat == null || h264Video.itag != activeVideoFormat.itag
                    || activeAudioFormat == null || aacAudio.itag != activeAudioFormat.itag);
            if (differs) {
                Log.w(TAG, "Recovering with H.264/AAC fallback on client=" + currentResult.clientName);
                prepareFormats(h264Video, aacAudio, resumePos, playWhenReady);
                return true;
            }
        }

        // 2. Try HLS / DASH manifest within the same client response
        if (currentManifest != null && !triedManifestFallback && currentManifest.hasManifestStreams()) {
            Log.w(TAG, "Recovering with HLS/DASH manifest fallback on client=" + currentResult.clientName);
            if (prepareManifestSource(resumePos, playWhenReady)) {
                return true;
            }
        }

        // 3. Try muxed format within the same client response
        if (currentManifest != null && !triedMuxedFallback && !currentManifest.muxedFormats.isEmpty()) {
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

        return false;
    }

    private String describePlaybackException(@NonNull PlaybackException error) {
        Throwable cause = error.getCause();
        if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
            int code = ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
            return "HTTP " + code + " (" + (currentResult != null ? currentResult.clientName : "stream") + ")";
        }
        String base = error.getMessage() != null ? error.getMessage() : "Playback error (" + error.errorCode + ")";
        if (cause != null && cause.getMessage() != null && !cause.getMessage().isEmpty()) {
            return base + ": " + cause.getMessage();
        }
        return base;
    }

    private void applyManifestResolutionCap(String resolution) {
        if (exoPlayer == null) return;
        TrackSelectionParameters.Builder builder = exoPlayer.getTrackSelectionParameters().buildUpon();
        if (StreamingManifest.AUTO.equalsIgnoreCase(resolution)) {
            builder.clearVideoSizeConstraints();
        } else {
            int maxHeight = StreamingManifest.parseHeightFromLabel(resolution);
            if (maxHeight > 0) {
                builder.setMaxVideoSize(Integer.MAX_VALUE, maxHeight);
            }
        }
        exoPlayer.setTrackSelectionParameters(builder.build());
    }

    private DataSource.Factory buildDataSourceFactory() {
        String label = currentResult != null ? currentResult.clientName : "STREAM";
        String ua = currentResult != null ? currentResult.userAgent : null;
        Map<String, String> headers = (currentResult != null && currentResult.httpHeaders != null && !currentResult.httpHeaders.isEmpty())
                ? new HashMap<>(currentResult.httpHeaders)
                : null;
        return new YoutubeRangeDataSource.Factory(label, ua, headers);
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
        if (activeVideoFormat != null) {
            String res = activeVideoFormat.getResolutionKey();
            if (!activeVideoFormat.codecFamily.isEmpty()) {
                return res + " • " + activeVideoFormat.codecFamily;
            }
            return res;
        }
        if (isUsingManifestSource) {
            return StreamingManifest.AUTO.equalsIgnoreCase(preferredResolution)
                    ? "Auto (Stream)"
                    : preferredResolution;
        }
        return "Auto";
    }

    public List<String> getAvailableResolutions() {
        return currentManifest != null ? currentManifest.getAvailableResolutions() : java.util.Collections.emptyList();
    }

    public List<String> getAvailableVideoCodecs() {
        return currentManifest != null ? currentManifest.getAvailableVideoCodecs() : java.util.Collections.emptyList();
    }

    public List<String> getAvailableAudioCodecs() {
        return currentManifest != null ? currentManifest.getAvailableAudioCodecs() : java.util.Collections.emptyList();
    }

    public void stopAndClear() {
        stopTicker();
        if (exoPlayer != null) {
            exoPlayer.stop();
            exoPlayer.clearMediaItems();
        }
        currentResult = null;
        rootResult = null;
        currentManifest = null;
        activeVideoFormat = null;
        activeAudioFormat = null;
        fallbackCandidateIndex = -1;
        lastKnownPositionMs = 0L;
    }

    public void release() {
        stopTicker();
        if (playerView != null) {
            playerView.setPlayer(null);
        }
        if (exoPlayer != null) {
            exoPlayer.release();
            exoPlayer = null;
        }
    }
}
