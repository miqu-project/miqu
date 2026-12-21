package com.anis.android.watch.pipes;

import androidx.annotation.NonNull;

import com.anis.android.watch.scrappers.singlevideobyid.SingeVideoDetailsScrapperMain;

import org.json.JSONObject;

/**
 * Pipe 1 (Default): Good Citizen.
 * Plays videos via the embedded YouTube IFrame and avoids calling {@code youtubei/v1/player}.
 * Uses already-scraped {@code MediaItem} fields on tap, and only fetches {@code youtubei/v1/next}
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
            // Opened from History / deep link without title metadata: load header info via v1/next only.
            fetchNextMetadata(request, host, false);
        }
    }

    @Override
    public void onMoreClicked(@NonNull PipePlayRequest request, @NonNull PipeHost host) {
        JSONObject loaded = host.getLoadedDetails(request.videoId);
        if (host.hasCompleteDetails(request.videoId) && loaded != null) {
            host.openDescriptionSheet(request.videoId, loaded, request.channelThumb);
            return;
        }
        fetchNextMetadata(request, host, true);
    }

    private void fetchNextMetadata(
            @NonNull PipePlayRequest request,
            @NonNull PipeHost host,
            boolean openSheetOnSuccess
    ) {
        if (openSheetOnSuccess) {
            host.setMoreButtonLoading(true);
        }
        SingeVideoDetailsScrapperMain scraper = new SingeVideoDetailsScrapperMain(
                new SingeVideoDetailsScrapperMain.OnSingleScrapCompleteListener() {
                    @Override
                    public void onScrapSuccess(JSONObject result) {
                        if (openSheetOnSuccess) {
                            host.setMoreButtonLoading(false);
                        }
                        if (!host.isCurrentVideo(request.videoId)) {
                            return;
                        }
                        JSONObject merged = resolveMergedDetails(request, host, result);
                        boolean showLikes = PipeMetadataHelper.hasUsableLikes(merged);
                        host.renderMetadata(request.videoId, merged, request.channelThumb, showLikes, true);
                        if (openSheetOnSuccess) {
                            host.openDescriptionSheet(request.videoId, merged, request.channelThumb);
                        }
                    }

                    @Override
                    public void onScrapError(Exception e) {
                        if (openSheetOnSuccess) {
                            host.setMoreButtonLoading(false);
                        }
                        if (!host.isCurrentVideo(request.videoId)) {
                            return;
                        }
                        String msg = (e != null && e.getMessage() != null && !e.getMessage().isEmpty())
                                ? e.getMessage()
                                : "Could not load video details";
                        host.showPipeError(request.videoId, msg);
                    }
                }
        );
        scraper.StartNextOnly(
                request.context,
                request.innerTubeContext,
                request.innerTubeApiKey,
                request.videoId
        );
    }
}
