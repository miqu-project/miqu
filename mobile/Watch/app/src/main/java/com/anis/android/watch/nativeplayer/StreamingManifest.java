package com.anis.android.watch.nativeplayer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Structured representation of playable streams extracted from InnerTube v1/player streamingData.
 */
public class StreamingManifest {

    public static final String AUTO = "auto";

    public final String videoId;
    public final String hlsManifestUrl;
    public final String dashManifestUrl;
    public final long expiresInSeconds;
    public final List<StreamFormat> muxedFormats;
    public final List<StreamFormat> videoFormats;
    public final List<StreamFormat> audioFormats;
    public final List<CaptionTrack> captionTracks;
    public final double loudnessDb;

    public StreamingManifest(
            String videoId,
            String hlsManifestUrl,
            String dashManifestUrl,
            long expiresInSeconds,
            List<StreamFormat> muxedFormats,
            List<StreamFormat> videoFormats,
            List<StreamFormat> audioFormats
    ) {
        this(videoId, hlsManifestUrl, dashManifestUrl, expiresInSeconds,
                muxedFormats, videoFormats, audioFormats, null, Double.NaN);
    }

    public StreamingManifest(
            String videoId,
            String hlsManifestUrl,
            String dashManifestUrl,
            long expiresInSeconds,
            List<StreamFormat> muxedFormats,
            List<StreamFormat> videoFormats,
            List<StreamFormat> audioFormats,
            List<CaptionTrack> captionTracks,
            double loudnessDb
    ) {
        this.videoId = videoId != null ? videoId : "";
        this.hlsManifestUrl = hlsManifestUrl != null ? hlsManifestUrl : "";
        this.dashManifestUrl = dashManifestUrl != null ? dashManifestUrl : "";
        this.expiresInSeconds = expiresInSeconds;
        this.muxedFormats = muxedFormats != null ? Collections.unmodifiableList(new ArrayList<>(muxedFormats)) : Collections.emptyList();
        this.videoFormats = videoFormats != null ? Collections.unmodifiableList(new ArrayList<>(videoFormats)) : Collections.emptyList();
        this.audioFormats = audioFormats != null ? Collections.unmodifiableList(new ArrayList<>(audioFormats)) : Collections.emptyList();
        this.captionTracks = captionTracks != null ? Collections.unmodifiableList(new ArrayList<>(captionTracks)) : Collections.emptyList();
        this.loudnessDb = loudnessDb;
    }

    public boolean hasAdaptivePair() {
        return !videoFormats.isEmpty() && !audioFormats.isEmpty();
    }

    public boolean hasDirectPlayableStreams() {
        return hasAdaptivePair() || !muxedFormats.isEmpty();
    }

    public boolean hasManifestStreams() {
        return !hlsManifestUrl.isEmpty() || !dashManifestUrl.isEmpty();
    }

    public boolean hasAnyPlayableSource() {
        return hasDirectPlayableStreams() || hasManifestStreams();
    }

    public List<String> getAvailableResolutions() {
        Set<String> seen = new LinkedHashSet<>();
        for (StreamFormat fmt : videoFormats) {
            seen.add(fmt.getResolutionKey());
        }
        if (seen.isEmpty()) {
            for (StreamFormat fmt : muxedFormats) {
                seen.add(fmt.getResolutionKey());
            }
        }
        return new ArrayList<>(seen);
    }

    public List<String> getAvailableVideoCodecs() {
        Set<String> seen = new LinkedHashSet<>();
        for (StreamFormat fmt : videoFormats) {
            if (!fmt.codecFamily.isEmpty()) {
                seen.add(fmt.codecFamily);
            }
        }
        return new ArrayList<>(seen);
    }

    public List<String> getAvailableAudioCodecs() {
        Set<String> seen = new LinkedHashSet<>();
        for (StreamFormat fmt : audioFormats) {
            if (!fmt.codecFamily.isEmpty()) {
                seen.add(fmt.codecFamily);
            }
        }
        return new ArrayList<>(seen);
    }

    public StreamFormat selectVideoFormat(String preferredResolution, String preferredCodec) {
        if (videoFormats.isEmpty()) {
            return null;
        }
        String targetRes = preferredResolution == null || preferredResolution.isEmpty() ? AUTO : preferredResolution;
        String targetCodec = preferredCodec == null || preferredCodec.isEmpty() ? AUTO : preferredCodec;

        List<StreamFormat> codecFiltered = filterByCodec(videoFormats, targetCodec);
        List<StreamFormat> pool = codecFiltered.isEmpty() ? videoFormats : codecFiltered;

        if (AUTO.equalsIgnoreCase(targetRes)) {
            for (StreamFormat fmt : pool) {
                if (fmt.height <= 1080) {
                    return fmt;
                }
            }
            return pool.get(0);
        }

        for (StreamFormat fmt : pool) {
            if (fmt.getResolutionKey().equalsIgnoreCase(targetRes)) {
                return fmt;
            }
        }

        int targetHeight = parseHeightFromLabel(targetRes);
        if (targetHeight > 0) {
            for (StreamFormat fmt : pool) {
                if (fmt.height == targetHeight) {
                    return fmt;
                }
            }
            // Closest lower resolution if exact height isn't available
            for (StreamFormat fmt : pool) {
                if (fmt.height > 0 && fmt.height < targetHeight) {
                    return fmt;
                }
            }
        }

        // Retry across all codecs if preferred codec didn't have the requested resolution
        if (!AUTO.equalsIgnoreCase(targetCodec) && pool != videoFormats) {
            for (StreamFormat fmt : videoFormats) {
                if (fmt.getResolutionKey().equalsIgnoreCase(targetRes)) {
                    return fmt;
                }
            }
        }

        return pool.get(0);
    }

    public StreamFormat selectAudioFormat(String preferredCodec) {
        if (audioFormats.isEmpty()) {
            return null;
        }
        String targetCodec = preferredCodec == null || preferredCodec.isEmpty() ? AUTO : preferredCodec;

        List<StreamFormat> defaultTracks = new ArrayList<>();
        for (StreamFormat fmt : audioFormats) {
            if (fmt.isDefaultAudioTrack) {
                defaultTracks.add(fmt);
            }
        }
        List<StreamFormat> basePool = defaultTracks.isEmpty() ? audioFormats : defaultTracks;
        List<StreamFormat> codecFiltered = filterByCodec(basePool, targetCodec);
        List<StreamFormat> pool = codecFiltered.isEmpty() ? basePool : codecFiltered;
        return pool.get(0);
    }

    public StreamFormat selectBestMuxedFormat(String preferredResolution) {
        if (muxedFormats.isEmpty()) {
            return null;
        }
        String targetRes = preferredResolution == null || preferredResolution.isEmpty() ? AUTO : preferredResolution;
        if (!AUTO.equalsIgnoreCase(targetRes)) {
            for (StreamFormat fmt : muxedFormats) {
                if (fmt.getResolutionKey().equalsIgnoreCase(targetRes)) {
                    return fmt;
                }
            }
            int targetHeight = parseHeightFromLabel(targetRes);
            if (targetHeight > 0) {
                for (StreamFormat fmt : muxedFormats) {
                    if (fmt.height > 0 && fmt.height <= targetHeight) {
                        return fmt;
                    }
                }
            }
        }
        return muxedFormats.get(0);
    }

    private static List<StreamFormat> filterByCodec(List<StreamFormat> formats, String targetCodec) {
        if (AUTO.equalsIgnoreCase(targetCodec)) {
            return formats;
        }
        List<StreamFormat> filtered = new ArrayList<>();
        for (StreamFormat fmt : formats) {
            if (fmt.codecFamily.equalsIgnoreCase(targetCodec)
                    || fmt.codecs.toLowerCase(Locale.US).contains(targetCodec.toLowerCase(Locale.US))) {
                filtered.add(fmt);
            }
        }
        return filtered;
    }

    public static int parseHeightFromLabel(String label) {
        if (label == null || label.isEmpty()) return 0;
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < label.length(); i++) {
            char c = label.charAt(i);
            if (Character.isDigit(c)) {
                digits.append(c);
            } else if (digits.length() > 0) {
                break;
            }
        }
        if (digits.length() == 0) return 0;
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("videoId", videoId);
        obj.put("hlsManifestUrl", hlsManifestUrl);
        obj.put("dashManifestUrl", dashManifestUrl);
        obj.put("expiresInSeconds", expiresInSeconds);
        obj.put("muxedFormats", formatsToJsonArray(muxedFormats));
        obj.put("videoFormats", formatsToJsonArray(videoFormats));
        obj.put("audioFormats", formatsToJsonArray(audioFormats));
        JSONArray capArr = new JSONArray();
        for (CaptionTrack ct : captionTracks) {
            capArr.put(ct.toJson());
        }
        obj.put("captionTracks", capArr);
        if (!Double.isNaN(loudnessDb)) {
            obj.put("loudnessDb", loudnessDb);
        }
        return obj;
    }

    public static StreamingManifest fromJson(JSONObject obj) {
        if (obj == null) return null;
        return new StreamingManifest(
                obj.optString("videoId", ""),
                obj.optString("hlsManifestUrl", ""),
                obj.optString("dashManifestUrl", ""),
                obj.optLong("expiresInSeconds", 0L),
                formatsFromJsonArray(obj.optJSONArray("muxedFormats")),
                formatsFromJsonArray(obj.optJSONArray("videoFormats")),
                formatsFromJsonArray(obj.optJSONArray("audioFormats")),
                captionsFromJsonArray(obj.optJSONArray("captionTracks")),
                obj.has("loudnessDb") ? obj.optDouble("loudnessDb", Double.NaN) : Double.NaN
        );
    }

    private static List<CaptionTrack> captionsFromJsonArray(JSONArray arr) {
        List<CaptionTrack> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            CaptionTrack ct = CaptionTrack.fromJson(arr.optJSONObject(i));
            if (ct != null) list.add(ct);
        }
        return list;
    }

    private static JSONArray formatsToJsonArray(List<StreamFormat> formats) throws JSONException {
        JSONArray arr = new JSONArray();
        for (StreamFormat fmt : formats) {
            arr.put(fmt.toJson());
        }
        return arr;
    }

    private static List<StreamFormat> formatsFromJsonArray(JSONArray arr) {
        List<StreamFormat> list = new ArrayList<>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            StreamFormat fmt = StreamFormat.fromJson(arr.optJSONObject(i));
            if (fmt != null && !fmt.url.isEmpty()) {
                list.add(fmt);
            }
        }
        return list;
    }
}
