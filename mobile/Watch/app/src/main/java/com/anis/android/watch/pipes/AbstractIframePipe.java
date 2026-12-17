package com.anis.android.watch.pipes;

import androidx.annotation.NonNull;

import org.json.JSONObject;

/**
 * Shared base class for IFrame-based playback pipes ({@link GoodCitizenPipe} and
 * {@link ModerateIframePipe}) to avoid duplicating WebView startup and feed preview rendering.
 */
abstract class AbstractIframePipe implements PlaybackPipe {

    protected final void startIframeAndSeedPreview(
            @NonNull PipePlayRequest request,
            @NonNull PipeHost host
    ) {
        host.showIframePlayer(request.videoId);
        JSONObject seed = PipeMetadataHelper.fromMediaItem(request.videoId, request.feedItem);
        host.renderMetadata(request.videoId, seed, request.channelThumb, false, false);
    }

    protected final JSONObject resolveMergedDetails(
            @NonNull PipePlayRequest request,
            @NonNull PipeHost host,
            @NonNull JSONObject fetched
    ) {
        JSONObject existing = host.getLoadedDetails(request.videoId);
        if (existing == null && request.feedItem != null) {
            existing = PipeMetadataHelper.fromMediaItem(request.videoId, request.feedItem);
        }
        return PipeMetadataHelper.mergePreferringPrimary(fetched, existing);
    }
}
