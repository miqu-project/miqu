package com.anis.android.watch.nativeplayer;

import java.util.Locale;

/**
 * Snapshot of live Media3 telemetry for the Stats for Nerds overlay.
 */
public final class PlayerStats {

    public final String clientName;
    public final String videoId;
    public final boolean isManifestSource;
    public final boolean isAudioOnly;
    public final int videoItag;
    public final String videoSummary;
    public final String audioSummary;
    public final int droppedFrames;
    public final long bandwidthEstimateBps;
    public final int bufferedPercent;
    public final long cacheUsedBytes;
    public final double loudnessDb;
    public final float playbackSpeed;
    public final String captionLabel;

    public PlayerStats(
            String clientName,
            String videoId,
            boolean isManifestSource,
            boolean isAudioOnly,
            int videoItag,
            String videoSummary,
            String audioSummary,
            int droppedFrames,
            long bandwidthEstimateBps,
            int bufferedPercent,
            long cacheUsedBytes,
            double loudnessDb,
            float playbackSpeed,
            String captionLabel
    ) {
        this.clientName = clientName != null ? clientName : "";
        this.videoId = videoId != null ? videoId : "";
        this.isManifestSource = isManifestSource;
        this.isAudioOnly = isAudioOnly;
        this.videoItag = videoItag;
        this.videoSummary = videoSummary != null ? videoSummary : "";
        this.audioSummary = audioSummary != null ? audioSummary : "";
        this.droppedFrames = droppedFrames;
        this.bandwidthEstimateBps = bandwidthEstimateBps;
        this.bufferedPercent = bufferedPercent;
        this.cacheUsedBytes = cacheUsedBytes;
        this.loudnessDb = loudnessDb;
        this.playbackSpeed = playbackSpeed;
        this.captionLabel = captionLabel != null ? captionLabel : "Off";
    }

    public String formatOverlayText() {
        StringBuilder sb = new StringBuilder();
        sb.append("Video ID: ").append(videoId.isEmpty() ? "-" : videoId)
                .append("  |  Pipe: ").append(clientName)
                .append(isManifestSource ? " (Manifest)" : " (Direct)");
        sb.append("\nVideo: ").append(isAudioOnly ? "Disabled (Audio-Only)" : videoSummary);
        sb.append("\nAudio: ").append(audioSummary.isEmpty() ? "-" : audioSummary);
        if (!Double.isNaN(loudnessDb)) {
            sb.append(String.format(Locale.US, "  |  %.1f dB", loudnessDb));
        }
        sb.append("\nNet: ").append(formatBandwidth(bandwidthEstimateBps))
                .append("  |  Buf: ").append(bufferedPercent).append("%")
                .append("  |  Cache: ").append(formatBytes(cacheUsedBytes));
        sb.append("\nDrops: ").append(droppedFrames)
                .append("  |  Speed: ").append(String.format(Locale.US, "%.2fx", playbackSpeed))
                .append("  |  CC: ").append(captionLabel);
        return sb.toString();
    }

    private static String formatBandwidth(long bps) {
        if (bps <= 0L) return "-";
        double mbps = bps / 1_000_000.0;
        if (mbps >= 1.0) {
            return String.format(Locale.US, "%.1f Mbps", mbps);
        }
        return (bps / 1000L) + " kbps";
    }

    private static String formatBytes(long bytes) {
        if (bytes <= 0L) return "0 MB";
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
