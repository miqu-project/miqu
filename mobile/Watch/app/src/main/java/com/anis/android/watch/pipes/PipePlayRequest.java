package com.anis.android.watch.pipes;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.home.model.MediaItem;

import org.json.JSONObject;

/**
 * Immutable request snapshot passed into a {@link PlaybackPipe} when playing or inspecting a video.
 */
public final class PipePlayRequest {

    @NonNull public final Context context;
    @NonNull public final String videoId;
    @NonNull public final String channelThumb;
    @Nullable public final MediaItem feedItem;
    @Nullable public final JSONObject innerTubeContext;
    @Nullable public final String innerTubeApiKey;

    public PipePlayRequest(
            @NonNull Context context,
            @NonNull String videoId,
            @Nullable String channelThumb,
            @Nullable MediaItem feedItem,
            @Nullable JSONObject innerTubeContext,
            @Nullable String innerTubeApiKey
    ) {
        this.context = context;
        this.videoId = videoId;
        this.channelThumb = channelThumb != null ? channelThumb : "";
        this.feedItem = feedItem;
        this.innerTubeContext = innerTubeContext;
        this.innerTubeApiKey = innerTubeApiKey;
    }
}
