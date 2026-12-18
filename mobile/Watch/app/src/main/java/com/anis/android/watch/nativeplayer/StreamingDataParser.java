package com.anis.android.watch.nativeplayer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses InnerTube v1/player responses into a structured {@link StreamingManifest}.
 * Only formats with direct playable URLs (or HLS/DASH manifests) are included.
 */
public final class StreamingDataParser {

    private static final Pattern CODECS_PATTERN = Pattern.compile("codecs=\"([^\"]+)\"");

    private StreamingDataParser() {}

    public static StreamingManifest parse(String videoId, JSONObject playerResponse) {
        if (playerResponse == null) {
            return new StreamingManifest(videoId, "", "", 0L, null, null, null);
        }

        JSONObject streamingData = playerResponse.has("streamingData")
                ? playerResponse.optJSONObject("streamingData")
                : playerResponse;

        if (streamingData == null) {
            return new StreamingManifest(videoId, "", "", 0L, null, null, null);
        }

        String resolvedId = videoId != null ? videoId : "";
        if (resolvedId.isEmpty()) {
            JSONObject vd = playerResponse.optJSONObject("videoDetails");
            if (vd != null) {
                resolvedId = vd.optString("videoId", "");
            }
        }

        String hlsUrl = streamingData.optString("hlsManifestUrl", "");
        String dashUrl = streamingData.optString("dashManifestUrl", "");
        long expiresIn = parseLongSafe(streamingData.optString("expiresInSeconds", "0"));

        List<StreamFormat> muxed = new ArrayList<>();
        List<StreamFormat> videoOnly = new ArrayList<>();
        List<StreamFormat> audioOnly = new ArrayList<>();

        parseFormatArray(streamingData.optJSONArray("formats"), true, muxed, videoOnly, audioOnly);
        parseFormatArray(streamingData.optJSONArray("adaptiveFormats"), false, muxed, videoOnly, audioOnly);

        Comparator<StreamFormat> videoComparator = (a, b) -> {
            int cmp = Integer.compare(b.height, a.height);
            if (cmp != 0) return cmp;
            cmp = Integer.compare(b.fps, a.fps);
            if (cmp != 0) return cmp;
            cmp = Long.compare(b.bitrate, a.bitrate);
            if (cmp != 0) return cmp;
            return Integer.compare(codecRank(b.codecFamily), codecRank(a.codecFamily));
        };
        muxed.sort(videoComparator);
        videoOnly.sort(videoComparator);

        audioOnly.sort((a, b) -> {
            int cmp = Boolean.compare(b.isDefaultAudioTrack, a.isDefaultAudioTrack);
            if (cmp != 0) return cmp;
            cmp = Long.compare(b.bitrate, a.bitrate);
            if (cmp != 0) return cmp;
            return Integer.compare(audioCodecRank(b.codecFamily), audioCodecRank(a.codecFamily));
        });

        return new StreamingManifest(
                resolvedId,
                hlsUrl,
                dashUrl,
                expiresIn,
                muxed,
                videoOnly,
                audioOnly,
                parseCaptionTracks(playerResponse),
                parseLoudnessDb(playerResponse)
        );
    }

    private static List<CaptionTrack> parseCaptionTracks(JSONObject playerResponse) {
        List<CaptionTrack> result = new ArrayList<>();
        if (playerResponse == null) return result;
        JSONObject captions = playerResponse.optJSONObject("captions");
        JSONObject tracklist = captions != null
                ? captions.optJSONObject("playerCaptionsTracklistRenderer")
                : null;
        JSONArray tracks = tracklist != null ? tracklist.optJSONArray("captionTracks") : null;
        if (tracks == null) return result;

        for (int i = 0; i < tracks.length(); i++) {
            JSONObject t = tracks.optJSONObject(i);
            if (t == null) continue;
            String baseUrl = t.optString("baseUrl", "");
            if (baseUrl.isEmpty()) continue;
            String languageCode = t.optString("languageCode", "");
            String kind = t.optString("kind", "");
            boolean isAsr = "asr".equalsIgnoreCase(kind);
            String name = extractPlainText(t.optJSONObject("name"));
            if (name.isEmpty()) name = languageCode;
            result.add(new CaptionTrack(languageCode, name, baseUrl, isAsr));
        }
        return result;
    }

    private static double parseLoudnessDb(JSONObject playerResponse) {
        if (playerResponse == null) return Double.NaN;
        JSONObject playerConfig = playerResponse.optJSONObject("playerConfig");
        JSONObject audioConfig = playerConfig != null ? playerConfig.optJSONObject("audioConfig") : null;
        if (audioConfig != null && audioConfig.has("loudnessDb")) {
            return audioConfig.optDouble("loudnessDb", Double.NaN);
        }
        return Double.NaN;
    }

    private static String extractPlainText(JSONObject textObj) {
        if (textObj == null) return "";
        String simple = textObj.optString("simpleText", "");
        if (!simple.isEmpty()) return simple;
        JSONArray runs = textObj.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) sb.append(run.optString("text", ""));
        }
        return sb.toString();
    }

    private static void parseFormatArray(
            JSONArray array,
            boolean fromMuxedArray,
            List<StreamFormat> muxed,
            List<StreamFormat> videoOnly,
            List<StreamFormat> audioOnly
    ) {
        if (array == null) return;
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj == null) continue;

            String url = obj.optString("url", "");
            if (url.isEmpty()) {
                // Formats with only signatureCipher require JS player signature decryption
                continue;
            }

            int itag = obj.optInt("itag", 0);
            String mimeType = obj.optString("mimeType", "");
            String lowerMime = mimeType.toLowerCase(Locale.US);
            String container = extractContainer(lowerMime);
            String codecs = extractCodecs(mimeType);

            int width = obj.optInt("width", 0);
            int height = obj.optInt("height", 0);
            int fps = obj.optInt("fps", 0);
            String qualityLabel = obj.optString("qualityLabel", "");
            String quality = obj.optString("quality", "");
            long bitrate = obj.optLong("bitrate", 0L);
            if (bitrate <= 0L) {
                bitrate = obj.optLong("averageBitrate", 0L);
            }
            long contentLength = parseLongSafe(obj.optString("contentLength", "0"));

            boolean hasVideoMime = lowerMime.startsWith("video/") || height > 0;
            boolean hasAudioMime = lowerMime.startsWith("audio/");
            boolean isMuxed = fromMuxedArray || (hasVideoMime && codecs.contains(","));
            boolean isVideo = hasVideoMime;
            boolean isAudio = hasAudioMime || isMuxed;

            boolean isHdr = qualityLabel.toUpperCase(Locale.US).contains("HDR");
            JSONObject colorInfo = obj.optJSONObject("colorInfo");
            if (!isHdr && colorInfo != null) {
                String transfer = colorInfo.optString("transferCharacteristics", "");
                if (transfer.contains("SMPTE2084") || transfer.contains("ARIB_STD_B67")) {
                    isHdr = true;
                }
            }

            int audioChannels = obj.optInt("audioChannels", 0);
            int audioSampleRate = (int) parseLongSafe(obj.optString("audioSampleRate", "0"));
            String audioQuality = obj.optString("audioQuality", "");

            String audioTrackId = "";
            String audioTrackDisplayName = "";
            boolean isDefaultAudioTrack = false;
            JSONObject audioTrack = obj.optJSONObject("audioTrack");
            if (audioTrack != null) {
                audioTrackId = audioTrack.optString("id", "");
                audioTrackDisplayName = audioTrack.optString("displayName", "");
                isDefaultAudioTrack = audioTrack.optBoolean("audioIsDefault", false);
            }

            String codecFamily = normalizeCodecFamily(codecs, isVideo && !isAudio);

            StreamFormat fmt = new StreamFormat(
                    itag,
                    url,
                    mimeType,
                    container,
                    codecs,
                    codecFamily,
                    width,
                    height,
                    fps,
                    qualityLabel,
                    quality,
                    bitrate,
                    contentLength,
                    isVideo,
                    isAudio,
                    isHdr,
                    audioChannels,
                    audioSampleRate,
                    audioQuality,
                    audioTrackId,
                    audioTrackDisplayName,
                    isDefaultAudioTrack
            );

            if (isMuxed) {
                muxed.add(fmt);
            } else if (isVideo) {
                videoOnly.add(fmt);
            } else if (isAudio) {
                audioOnly.add(fmt);
            }
        }
    }

    private static String extractContainer(String lowerMime) {
        int slash = lowerMime.indexOf('/');
        if (slash < 0) return "";
        int semi = lowerMime.indexOf(';', slash);
        if (semi < 0) return lowerMime.substring(slash + 1).trim();
        return lowerMime.substring(slash + 1, semi).trim();
    }

    private static String extractCodecs(String mimeType) {
        if (mimeType == null || mimeType.isEmpty()) return "";
        Matcher matcher = CODECS_PATTERN.matcher(mimeType);
        return matcher.find() ? matcher.group(1).trim() : "";
    }

    public static String normalizeCodecFamily(String codecs, boolean preferVideo) {
        if (codecs == null || codecs.isEmpty()) return "";
        String lower = codecs.toLowerCase(Locale.US);
        if (preferVideo) {
            if (lower.contains("av01")) return "AV1";
            if (lower.contains("vp09") || lower.contains("vp9")) return "VP9";
            if (lower.contains("vp8")) return "VP8";
            if (lower.contains("avc1") || lower.contains("h264")) return "H.264";
            if (lower.contains("hev1") || lower.contains("hvc1")) return "HEVC";
        } else {
            if (lower.contains("opus")) return "Opus";
            if (lower.contains("mp4a")) return "AAC";
            if (lower.contains("ec-3")) return "EAC3";
            if (lower.contains("ac-3")) return "AC3";
            if (lower.contains("vorbis")) return "Vorbis";
            if (lower.contains("av01")) return "AV1";
            if (lower.contains("vp09") || lower.contains("vp9")) return "VP9";
            if (lower.contains("avc1")) return "H.264";
        }
        int dot = lower.indexOf('.');
        return dot > 0 ? codecs.substring(0, dot).toUpperCase(Locale.US) : codecs.toUpperCase(Locale.US);
    }

    private static int codecRank(String family) {
        if ("AV1".equals(family)) return 3;
        if ("VP9".equals(family)) return 2;
        if ("H.264".equals(family)) return 1;
        return 0;
    }

    private static int audioCodecRank(String family) {
        if ("Opus".equals(family)) return 2;
        if ("AAC".equals(family)) return 1;
        return 0;
    }

    private static long parseLongSafe(String raw) {
        if (raw == null || raw.isEmpty()) return 0L;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }
}
