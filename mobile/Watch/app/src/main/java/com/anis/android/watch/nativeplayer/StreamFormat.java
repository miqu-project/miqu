package com.anis.android.watch.nativeplayer;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Represents a single playable format entry from InnerTube v1/player streamingData.
 */
public class StreamFormat {

    public final int itag;
    public final String url;
    public final String mimeType;
    public final String container;
    public final String codecs;
    public final String codecFamily;
    public final int width;
    public final int height;
    public final int fps;
    public final String qualityLabel;
    public final String quality;
    public final long bitrate;
    public final long contentLength;
    public final boolean isVideo;
    public final boolean isAudio;
    public final boolean isHdr;
    public final int audioChannels;
    public final int audioSampleRate;
    public final String audioQuality;
    public final String audioTrackId;
    public final String audioTrackDisplayName;
    public final boolean isDefaultAudioTrack;

    public StreamFormat(
            int itag,
            String url,
            String mimeType,
            String container,
            String codecs,
            String codecFamily,
            int width,
            int height,
            int fps,
            String qualityLabel,
            String quality,
            long bitrate,
            long contentLength,
            boolean isVideo,
            boolean isAudio,
            boolean isHdr,
            int audioChannels,
            int audioSampleRate,
            String audioQuality,
            String audioTrackId,
            String audioTrackDisplayName,
            boolean isDefaultAudioTrack
    ) {
        this.itag = itag;
        this.url = url != null ? url : "";
        this.mimeType = mimeType != null ? mimeType : "";
        this.container = container != null ? container : "";
        this.codecs = codecs != null ? codecs : "";
        this.codecFamily = codecFamily != null ? codecFamily : "";
        this.width = width;
        this.height = height;
        this.fps = fps;
        this.qualityLabel = qualityLabel != null ? qualityLabel : "";
        this.quality = quality != null ? quality : "";
        this.bitrate = bitrate;
        this.contentLength = contentLength;
        this.isVideo = isVideo;
        this.isAudio = isAudio;
        this.isHdr = isHdr;
        this.audioChannels = audioChannels;
        this.audioSampleRate = audioSampleRate;
        this.audioQuality = audioQuality != null ? audioQuality : "";
        this.audioTrackId = audioTrackId != null ? audioTrackId : "";
        this.audioTrackDisplayName = audioTrackDisplayName != null ? audioTrackDisplayName : "";
        this.isDefaultAudioTrack = isDefaultAudioTrack;
    }

    public boolean isMuxed() {
        return isVideo && isAudio;
    }

    public String getResolutionKey() {
        if (!qualityLabel.isEmpty()) {
            return qualityLabel;
        }
        if (height > 0) {
            String base = height + "p" + (fps > 30 ? String.valueOf(fps) : "");
            return isHdr ? base + " HDR" : base;
        }
        return !quality.isEmpty() ? quality : "Unknown";
    }

    public String getVideoDisplayLabel() {
        StringBuilder sb = new StringBuilder(getResolutionKey());
        if (!codecFamily.isEmpty()) {
            sb.append(" • ").append(codecFamily);
        }
        if (bitrate > 0) {
            sb.append(" • ").append(formatBitrate(bitrate));
        }
        return sb.toString();
    }

    public String getAudioDisplayLabel() {
        StringBuilder sb = new StringBuilder();
        if (!audioTrackDisplayName.isEmpty()) {
            sb.append(audioTrackDisplayName).append(" • ");
        }
        if (!codecFamily.isEmpty()) {
            sb.append(codecFamily);
        } else if (!container.isEmpty()) {
            sb.append(container.toUpperCase(Locale.US));
        } else {
            sb.append("Audio");
        }
        if (bitrate > 0) {
            sb.append(" • ").append(formatBitrate(bitrate));
        }
        if (audioChannels > 2) {
            sb.append(" • ").append(audioChannels).append("ch");
        }
        return sb.toString();
    }

    public static String formatBitrate(long bps) {
        if (bps >= 1_000_000L) {
            return String.format(Locale.US, "%.1f Mbps", bps / 1_000_000.0);
        }
        if (bps >= 1_000L) {
            return Math.round(bps / 1_000.0) + " kbps";
        }
        return bps + " bps";
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("itag", itag);
        obj.put("url", url);
        obj.put("mimeType", mimeType);
        obj.put("container", container);
        obj.put("codecs", codecs);
        obj.put("codecFamily", codecFamily);
        obj.put("width", width);
        obj.put("height", height);
        obj.put("fps", fps);
        obj.put("qualityLabel", qualityLabel);
        obj.put("quality", quality);
        obj.put("bitrate", bitrate);
        obj.put("contentLength", contentLength);
        obj.put("isVideo", isVideo);
        obj.put("isAudio", isAudio);
        obj.put("isHdr", isHdr);
        obj.put("audioChannels", audioChannels);
        obj.put("audioSampleRate", audioSampleRate);
        obj.put("audioQuality", audioQuality);
        obj.put("audioTrackId", audioTrackId);
        obj.put("audioTrackDisplayName", audioTrackDisplayName);
        obj.put("isDefaultAudioTrack", isDefaultAudioTrack);
        return obj;
    }

    public static StreamFormat fromJson(JSONObject obj) {
        if (obj == null) return null;
        return new StreamFormat(
                obj.optInt("itag", 0),
                obj.optString("url", ""),
                obj.optString("mimeType", ""),
                obj.optString("container", ""),
                obj.optString("codecs", ""),
                obj.optString("codecFamily", ""),
                obj.optInt("width", 0),
                obj.optInt("height", 0),
                obj.optInt("fps", 0),
                obj.optString("qualityLabel", ""),
                obj.optString("quality", ""),
                obj.optLong("bitrate", 0L),
                obj.optLong("contentLength", 0L),
                obj.optBoolean("isVideo", false),
                obj.optBoolean("isAudio", false),
                obj.optBoolean("isHdr", false),
                obj.optInt("audioChannels", 0),
                obj.optInt("audioSampleRate", 0),
                obj.optString("audioQuality", ""),
                obj.optString("audioTrackId", ""),
                obj.optString("audioTrackDisplayName", ""),
                obj.optBoolean("isDefaultAudioTrack", false)
        );
    }
}
