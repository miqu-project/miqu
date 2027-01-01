package com.anis.android.watch.pipes;

import androidx.annotation.NonNull;

import com.anis.android.watch.scrappers.initialpage.InnerTubeBootstrap;
import com.anis.android.watch.scrappers.singlevideobyid.SingeVideoDetailsScrapperMain;

import org.json.JSONObject;

/**
 * Pipe 2: Moderate Citizen.
 * Plays videos via the embedded YouTube IFrame and eagerly fetches full metadata
 * ({@code v1/player} with {@code v1/next} fallback) as soon as playback begins.
 */
public final class ModerateIframePipe extends AbstractIframePipe {

    @NonNull
    @Override
    public PipeMode getMode() {
        return PipeMode.MODERATE_IFRAME;
    }

    @Override
    public void startPlayback(@NonNull PipePlayRequest request, @NonNull PipeHost host) {
        startIframeAndSeedPreview(request, host);
        SingeVideoDetailsScrapperMain scraper = new SingeVideoDetailsScrapperMain(
                new SingeVideoDetailsScrapperMain.OnSingleScrapCompleteListener() {
                    @Override
                    public void onScrapSuccess(JSONObject result) {
                        if (!host.isCurrentVideo(request.videoId)) {
                            return;
                        }
                        JSONObject merged = resolveMergedDetails(request, host, result);
                        boolean showLikes = PipeMetadataHelper.hasUsableLikes(merged);
                        host.renderMetadata(request.videoId, merged, request.channelThumb, showLikes, true);
                    }

                    @Override
                    public void onScrapError(Exception e) {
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
        InnerTubeBootstrap.ensureCredentials(
                request.context,
                request.innerTubeApiKey,
                request.innerTubeContext,
                new InnerTubeBootstrap.Callback() {
                    @Override
                    public void onReady(@NonNull String apiKey, @androidx.annotation.Nullable JSONObject innerTubeContext) {
                        if (!host.isCurrentVideo(request.videoId)) {
                            return;
                        }
                        scraper.StartScrapping(
                                request.context,
                                innerTubeContext,
                                apiKey,
                                request.videoId
                        );
                    }

                    @Override
                    public void onError(@NonNull Exception e) {
                        if (!host.isCurrentVideo(request.videoId)) {
                            return;
                        }
                        String msg = (e.getMessage() != null && !e.getMessage().isEmpty())
                                ? e.getMessage()
                                : "Could not load video details";
                        host.showPipeError(request.videoId, msg);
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
