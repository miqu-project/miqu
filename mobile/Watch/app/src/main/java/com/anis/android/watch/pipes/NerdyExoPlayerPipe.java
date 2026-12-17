package com.anis.android.watch.pipes;

import androidx.annotation.NonNull;

import com.anis.android.watch.nativeplayer.PlayerStreamFetcher;

import org.json.JSONObject;

/**
 * Pipe 3: Nerdy (Native Media3 / ExoPlayer).
 * Resolves raw adaptive media streams from {@code youtubei/v1/player} once via
 * {@link PlayerStreamFetcher} and reuses the same response's {@code videoDetails}
 * for the UI — avoiding any duplicate metadata request.
 */
public final class NerdyExoPlayerPipe implements PlaybackPipe {

    @NonNull
    @Override
    public PipeMode getMode() {
        return PipeMode.NERDY_EXOPLAYER;
    }

    @Override
    public void startPlayback(@NonNull PipePlayRequest request, @NonNull PipeHost host) {
        host.showNativePlayerLoading(request.videoId);
        JSONObject seed = PipeMetadataHelper.fromMediaItem(request.videoId, request.feedItem);
        host.renderMetadata(request.videoId, seed, request.channelThumb, false, false);

        PlayerStreamFetcher.fetchStreams(
                request.context,
                request.innerTubeApiKey,
                request.innerTubeContext,
                request.videoId,
                new PlayerStreamFetcher.StreamFetchCallback() {
                    @Override
                    public void onSuccess(PlayerStreamFetcher.StreamFetchResult result) {
                        if (!host.isCurrentVideo(request.videoId)) {
                            return;
                        }
                        host.onNativeStreamReady(request.videoId, result);
                        JSONObject existing = host.getLoadedDetails(request.videoId);
                        if (existing == null && request.feedItem != null) {
                            existing = PipeMetadataHelper.fromMediaItem(request.videoId, request.feedItem);
                        }
                        JSONObject merged = PipeMetadataHelper.mergePreferringPrimary(result.videoDetails, existing);
                        boolean showLikes = PipeMetadataHelper.hasUsableLikes(merged);
                        host.renderMetadata(request.videoId, merged, request.channelThumb, showLikes, true);
                    }

                    @Override
                    public void onError(Exception error) {
                        if (!host.isCurrentVideo(request.videoId)) {
                            return;
                        }
                        String msg = (error != null && error.getMessage() != null && !error.getMessage().isEmpty())
                                ? error.getMessage()
                                : "Failed to load native stream";
                        host.onNativeStreamError(request.videoId, msg);
                    }
                }
        );
    }

    @Override
    public void onMoreClicked(@NonNull PipePlayRequest request, @NonNull PipeHost host) {
        JSONObject loaded = host.getLoadedDetails(request.videoId);
        if (loaded != null) {
            host.openDescriptionSheet(request.videoId, loaded, request.channelThumb);
        }
    }
}
