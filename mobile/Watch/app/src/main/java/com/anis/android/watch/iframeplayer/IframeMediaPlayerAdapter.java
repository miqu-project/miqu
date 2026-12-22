package com.anis.android.watch.iframeplayer;

import android.net.Uri;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.SimpleBasePlayer;
import androidx.media3.common.util.UnstableApi;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

/**
 * Adapts the WebView-hosted YouTube IFrame player to Media3's {@link Player} interface
 * so Good Citizen and Moderate modes share {@code NativePlaybackService} (same foreground
 * service, MediaStyle notification, artwork, and scrubbing seekbar as Nerdy/ExoPlayer).
 */
@OptIn(markerClass = UnstableApi.class)
public class IframeMediaPlayerAdapter extends SimpleBasePlayer {

    public interface Callback {
        void onPlay();
        void onPause();
        void onSeekTo(long positionMs);
        void onStop();
    }

    private final Callback callback;

    private String videoId = "iframe_video";
    private String title = "Playing video";
    private String channel = "";
    private String thumbnailUrl = "";
    private boolean isPlaying = false;
    private boolean isBuffering = false;
    private boolean isEnded = false;
    private long positionMs = 0L;
    private long durationMs = 0L;
    private long lastPushedPositionMs = -1L;
    private float playbackRate = 1.0f;

    public IframeMediaPlayerAdapter(@NonNull Callback callback) {
        super(Looper.getMainLooper());
        this.callback = callback;
    }

    public void updateMetadata(
            @Nullable String videoId,
            @Nullable String title,
            @Nullable String channel,
            @Nullable String thumbnailUrl
    ) {
        String newId = (videoId != null && !videoId.isEmpty()) ? videoId : "iframe_video";
        String newTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "Playing video";
        String newChannel = channel != null ? channel.trim() : "";
        String newThumb = thumbnailUrl != null ? thumbnailUrl.trim() : "";
        boolean changed = !newId.equals(this.videoId)
                || !newTitle.equals(this.title)
                || !newChannel.equals(this.channel)
                || !newThumb.equals(this.thumbnailUrl);
        this.videoId = newId;
        this.title = newTitle;
        this.channel = newChannel;
        this.thumbnailUrl = newThumb;
        if (changed) {
            invalidateState();
        }
    }

    public void updatePlaybackState(boolean playing, boolean buffering, boolean ended) {
        boolean changed = this.isPlaying != playing
                || this.isBuffering != buffering
                || this.isEnded != ended;
        this.isPlaying = playing;
        this.isBuffering = buffering;
        this.isEnded = ended;
        if (changed) {
            invalidateState();
        }
    }

    public void updateProgress(long positionMs, long durationMs) {
        long clampedPos = Math.max(0L, positionMs);
        long clampedDur = Math.max(0L, durationMs);
        boolean durChanged = clampedDur != this.durationMs;
        boolean posJumped = lastPushedPositionMs < 0L
                || Math.abs(clampedPos - lastPushedPositionMs) >= 1500L;
        this.positionMs = clampedPos;
        this.durationMs = clampedDur;
        if (durChanged || posJumped) {
            this.lastPushedPositionMs = clampedPos;
            invalidateState();
        }
    }

    public void updatePlaybackRate(float rate) {
        float safeRate = rate > 0f ? rate : 1.0f;
        if (this.playbackRate != safeRate) {
            this.playbackRate = safeRate;
            invalidateState();
        }
    }

    @NonNull
    @Override
    protected State getState() {
        Commands commands = new Commands.Builder()
                .addAll(
                        Player.COMMAND_PLAY_PAUSE,
                        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_GET_METADATA,
                        Player.COMMAND_GET_TIMELINE,
                        Player.COMMAND_STOP
                )
                .build();

        MediaMetadata.Builder metaBuilder = new MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(channel);
        if (!thumbnailUrl.isEmpty()) {
            metaBuilder.setArtworkUri(Uri.parse(thumbnailUrl));
        }

        MediaItem mediaItem = new MediaItem.Builder()
                .setMediaId(videoId)
                .setMediaMetadata(metaBuilder.build())
                .build();

        long durationUs = durationMs > 0L ? C.msToUs(durationMs) : C.TIME_UNSET;
        MediaItemData itemData = new MediaItemData.Builder(videoId)
                .setMediaItem(mediaItem)
                .setMediaMetadata(metaBuilder.build())
                .setDurationUs(durationUs)
                .setIsSeekable(durationMs > 0L)
                .build();

        int playbackState = isEnded
                ? Player.STATE_ENDED
                : (isBuffering ? Player.STATE_BUFFERING : Player.STATE_READY);

        PositionSupplier contentPos = (isPlaying && !isBuffering && !isEnded)
                ? PositionSupplier.getExtrapolating(positionMs, playbackRate)
                : PositionSupplier.getConstant(positionMs);

        return new State.Builder()
                .setAvailableCommands(commands)
                .setPlaylist(ImmutableList.of(itemData))
                .setCurrentMediaItemIndex(0)
                .setPlaybackState(playbackState)
                .setPlayWhenReady(isPlaying, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackParameters(new PlaybackParameters(playbackRate))
                .setContentPositionMs(contentPos)
                .setTotalBufferedDurationMs(PositionSupplier.getConstant(0L))
                .build();
    }

    @NonNull
    @Override
    protected ListenableFuture<?> handleSetPlayWhenReady(boolean playWhenReady) {
        this.isPlaying = playWhenReady;
        if (playWhenReady) {
            this.isEnded = false;
            callback.onPlay();
        } else {
            callback.onPause();
        }
        return Futures.immediateVoidFuture();
    }

    @NonNull
    @Override
    protected ListenableFuture<?> handleSeek(int mediaItemIndex, long positionMs, int seekCommand) {
        long clamped = Math.max(0L, positionMs);
        this.positionMs = clamped;
        this.lastPushedPositionMs = clamped;
        callback.onSeekTo(clamped);
        return Futures.immediateVoidFuture();
    }

    @NonNull
    @Override
    protected ListenableFuture<?> handleStop() {
        this.isPlaying = false;
        callback.onStop();
        return Futures.immediateVoidFuture();
    }
}
