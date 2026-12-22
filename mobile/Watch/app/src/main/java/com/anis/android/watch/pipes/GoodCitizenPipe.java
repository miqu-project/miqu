package com.anis.android.watch.pipes;

import androidx.annotation.NonNull;

import com.anis.android.watch.scrappers.dataapi.YouTubeDataApiClient;

import org.json.JSONObject;

/**
 * Pipe 1 (Default): Good Citizen.
 * Plays videos via the embedded YouTube IFrame and avoids HTML scraping and unofficial
 * {@code youtubei} calls. Uses already-loaded {@code MediaItem} fields on tap, and fetches
 * extended details via official YouTube Data API v3 ({@code videos.list}, 1 quota unit)
 * lazily when the user taps "More" (or when opened without feed metadata, e.g. from History).
 */
public final class GoodCitizenPipe extends AbstractIframePipe {

    @NonNull
    @Override
    public PipeMode getMode() {
        return PipeMode.GOOD_CITIZEN;
    }

    @Override
    public void startPlayback(@NonNull PipePlayRequest request, @NonNull PipeHost host) {
        startIframeAndSeedPreview(request, host);
        boolean hasSeedTitle = request.feedItem != null
                && request.feedItem.title != null
                && !request.feedItem.title.trim().isEmpty();
        if (!hasSeedTitle) {
            // Opened from History / deep link without title metadata: load header info via Data API v3.
            fetchDataApiMetadata(request, host, false);
        }
    }

    @Override
    public void onMoreClicked(@NonNull PipePlayRequest request, @NonNull PipeHost host) {
        JSONObject loaded = host.getLoadedDetails(request.videoId);
        if (host.hasCompleteDetails(request.videoId) && loaded != null) {
            host.openDescriptionSheet(request.videoId, loaded, request.channelThumb);
            return;
        }
        fetchDataApiMetadata(request, host, true);
    }

    private void fetchDataApiMetadata(
            @NonNull PipePlayRequest request,
            @NonNull PipeHost host,
            boolean openSheetOnSuccess
    ) {
        String apiKey = YouTubeDataApiClient.getConfiguredApiKey(request.context);
        if (apiKey.isEmpty()) {
            host.showPipeError(
                    request.videoId,
                    "Add a YouTube Data API v3 key in Settings to load video details in Good Citizen mode."
            );
            return;
        }
        if (openSheetOnSuccess) {
            host.setMoreButtonLoading(true);
        }
        YouTubeDataApiClient.fetchVideoDetails(
                apiKey,
                request.videoId,
                new YouTubeDataApiClient.ResultCallback() {
                    @Override
                    public void onSuccess(@NonNull JSONObject result) {
                        if (!host.isCurrentVideo(request.videoId)) {
                            return;
                        }
                        if (openSheetOnSuccess) {
                            host.setMoreButtonLoading(false);
                        }
                        JSONObject merged = resolveMergedDetails(request, host, result);
                        boolean showLikes = PipeMetadataHelper.hasUsableLikes(merged);
                        host.renderMetadata(request.videoId, merged, request.channelThumb, showLikes, true);
                        if (openSheetOnSuccess) {
                            host.openDescriptionSheet(request.videoId, merged, request.channelThumb);
                        }
                    }

                    @Override
                    public void onError(@NonNull Exception e) {
                        if (!host.isCurrentVideo(request.videoId)) {
                            return;
                        }
                        if (openSheetOnSuccess) {
                            host.setMoreButtonLoading(false);
                        }
                        String msg = (e.getMessage() != null && !e.getMessage().isEmpty())
                                ? e.getMessage()
                                : "Could not load video details";
                        host.showPipeError(request.videoId, msg);
                    }
                }
        );
    }
}
