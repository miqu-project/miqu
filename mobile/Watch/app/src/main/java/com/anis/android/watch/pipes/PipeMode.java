package com.anis.android.watch.pipes;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Defines all supported playback & metadata pipes in Watch along with their capabilities
 * and user-facing documentation metadata.
 */
public enum PipeMode {
    GOOD_CITIZEN(
            "good_citizen",
            "Good Citizen (Data API v3 · IFrame)",
            "Good Citizen",
            "No scraping",
            "Official Data API v3 (BYO key) · IFrame · 0 HTML scrapes",
            "Uses your own YouTube Data API v3 key for search, home feed refresh, and lazy video details — zero HTML scraping and zero unofficial youtubei calls. Video plays in YouTube's official embedded IFrame.",
            "History Query / Search -> Data API v3 -> IFrame Embed -> Optional videos.list on \"More\"",
            "Search/refresh: search.list + videos.list + channels.list (102 quota units/page). Empty history falls back to chart=mostPopular (1 unit). More: videos.list (1 unit). Never scrapes HTML or calls youtubei.",
            "Shows title, channel name/avatar, duration, views, publish time, Share, and More. Hides the Like button initially until details are loaded via More.",
            "Plays Shorts inside the lightweight Shorts WebView player (0 v1/player calls).",
            "Strictly avoiding HTML scraping and unofficial endpoints with a free Google Cloud API key."
    ),
    MODERATE_IFRAME(
            "manual_scrap_iframe",
            "Moderate (IFrame · Full Metadata)",
            "Moderate",
            "Balanced metadata",
            "Eager v1/player metadata (v1/next fallback) · IFrame",
            "Plays video inside the YouTube IFrame while eagerly fetching rich details (likes, tags, category, quality badge, channel profile link) as soon as you open a video.",
            "Feed / Search -> IFrame Embed + Eager v1/player (v1/next fallback)",
            "Calls m.youtube.com/youtubei/v1/player once per video click for rich metadata (falls back to v1/next if gated), while video streams through WebView IFrame.",
            "Shows all metadata right away: title, channel card & link, likes, full description, tags, category, max resolution badge, and caption summary.",
            "Plays Shorts inside the Shorts WebView player (0 v1/player stream extraction calls).",
            "Users who want full likes, tags, and technical video info immediately with familiar IFrame playback."
    ),
    NERDY_EXOPLAYER(
            "manual_scrap_exoplayer",
            "Nerdy (Native Media3 / ExoPlayer)",
            "Nerdy",
            "Full stream control",
            "Native Media3/ExoPlayer · Single v1/player stream + details",
            "Extracts raw adaptive video/audio formats directly from v1/player for native Media3 playback: exact codec/itag pickers, Audio-Only mode, bounded 150 MB disk segment cache, Skip Silence, loudness normalization & boost, CC subtitles, Stats for Nerds, chapters, A-B loop, sleep timer, 2x long-press, landscape brightness/volume swipes, and lockscreen MediaSession controls.",
            "Feed / Search -> PlayerStreamFetcher (v1/player + PO-Token) -> SimpleCache + Media3 ExoPlayer",
            "Calls youtubei/v1/player once per click (plus reactive-only refresh on 403/expiry cooldown) and caches read segments locally without preloading feeds. Captions stay off (0 calls) until explicitly toggled.",
            "Shows full technical metadata, clickable description chapters, CC picker, Audio-Only toggle, and optional live Stats for Nerds HUD. Hides Likes cleanly whenever the active client omits likeCount.",
            "Plays Shorts natively in ExoPlayer with adaptive streams, CC, Audio/Video pickers, 2x long-press hold, Skip Silence, loudness boost, fit/zoom toggle, and Stats for Nerds.",
            "Power users who want native Media3 playback, exact stream/quality control, and custom controls without WebView player limits."
    );

    public static final PipeMode DEFAULT = GOOD_CITIZEN;

    private final String prefValue;
    private final String pickerLabel;
    private final String shortTitle;
    private final String badgeText;
    private final String headlineSummary;
    private final String overview;
    private final String pipelineFlow;
    private final String networkFootprint;
    private final String uiVisibilityNotes;
    private final String shortsBehavior;
    private final String bestFor;

    PipeMode(
            String prefValue,
            String pickerLabel,
            String shortTitle,
            String badgeText,
            String headlineSummary,
            String overview,
            String pipelineFlow,
            String networkFootprint,
            String uiVisibilityNotes,
            String shortsBehavior,
            String bestFor
    ) {
        this.prefValue = prefValue;
        this.pickerLabel = pickerLabel;
        this.shortTitle = shortTitle;
        this.badgeText = badgeText;
        this.headlineSummary = headlineSummary;
        this.overview = overview;
        this.pipelineFlow = pipelineFlow;
        this.networkFootprint = networkFootprint;
        this.uiVisibilityNotes = uiVisibilityNotes;
        this.shortsBehavior = shortsBehavior;
        this.bestFor = bestFor;
    }

    @NonNull
    public static PipeMode fromPrefValue(@Nullable String rawValue) {
        if (rawValue != null) {
            for (PipeMode mode : values()) {
                if (mode.prefValue.equals(rawValue)) {
                    return mode;
                }
            }
        }
        return DEFAULT;
    }

    @NonNull
    public static List<PipeMode> allInOrder() {
        return Collections.unmodifiableList(Arrays.asList(values()));
    }

    @NonNull
    public String getPrefValue() {
        return prefValue;
    }

    @NonNull
    public String getPickerLabel() {
        return pickerLabel;
    }

    @NonNull
    public String getShortTitle() {
        return shortTitle;
    }

    @NonNull
    public String getBadgeText() {
        return badgeText;
    }

    @NonNull
    public String getHeadlineSummary() {
        return headlineSummary;
    }

    @NonNull
    public String getOverview() {
        return overview;
    }

    @NonNull
    public String getPipelineFlow() {
        return pipelineFlow;
    }

    @NonNull
    public String getNetworkFootprint() {
        return networkFootprint;
    }

    @NonNull
    public String getUiVisibilityNotes() {
        return uiVisibilityNotes;
    }

    @NonNull
    public String getShortsBehavior() {
        return shortsBehavior;
    }

    @NonNull
    public String getBestFor() {
        return bestFor;
    }

    public boolean usesNativePlayer() {
        return this == NERDY_EXOPLAYER;
    }
}
