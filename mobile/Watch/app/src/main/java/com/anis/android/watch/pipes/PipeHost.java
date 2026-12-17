package com.anis.android.watch.pipes;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.nativeplayer.PlayerStreamFetcher;

import org.json.JSONObject;

/**
 * Host callbacks implemented by the player screen (e.g. MainActivity) so individual pipes
 * remain decoupled from Activity internals and view hierarchies.
 */
public interface PipeHost {

    /** Returns true while the requested videoId is still the active video in the player. */
    boolean isCurrentVideo(@NonNull String videoId);

    /** Returns any already-fetched or seeded details cached on the current playback session. */
    @Nullable
    JSONObject getLoadedDetails(@NonNull String videoId);

    /** Returns true once full metadata (from v1/next or v1/player) has been loaded for {@code videoId}. */
    boolean hasCompleteDetails(@NonNull String videoId);

    /** Switches player surface to WebView IFrame and starts loading {@code videoId}. */
    void showIframePlayer(@NonNull String videoId);

    /** Switches player surface to native ExoPlayer loading state before stream resolution completes. */
    void showNativePlayerLoading(@NonNull String videoId);

    /** Passes resolved native streams to ExoPlayer when still active for {@code videoId}. */
    void onNativeStreamReady(@NonNull String videoId, @NonNull PlayerStreamFetcher.StreamFetchResult result);

    /** Notifies the host if native stream fetching failed. */
    void onNativeStreamError(@NonNull String videoId, @NonNull String message);

    /**
     * Populates the player bottom sheet & mini-player metadata.
     *
     * @param showLikeButton whether the inline Like pill should be shown for this pipe/state
     * @param isComplete     whether extended details (e.g. full description / likes) are loaded
     */
    void renderMetadata(
            @NonNull String videoId,
            @NonNull JSONObject details,
            @NonNull String channelThumb,
            boolean showLikeButton,
            boolean isComplete
    );

    /** Updates loading visual feedback on the "More" pill while lazy details are in flight. */
    void setMoreButtonLoading(boolean loading);

    /** Opens the detailed description bottom sheet dialog for {@code videoId}. */
    void openDescriptionSheet(
            @NonNull String videoId,
            @NonNull JSONObject details,
            @NonNull String channelThumb
    );

    /** Shows an error message to the user if metadata/stream loading fails. */
    void showPipeError(@NonNull String videoId, @NonNull String message);
}
