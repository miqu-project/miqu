package com.anis.android.watch.scrappers.singlevideobyid;

import android.util.Log;

import com.anis.android.watch.scrappers.commonUtils.JsonUtils;
import com.anis.android.watch.scrappers.commonUtils.YouTubeFeedParser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

public class ParserSingleVideo {

    private static final String TAG = "ParserSingleVideo";

    public static JSONObject extractDetails(JSONObject videoDetails) {
        if (videoDetails == null) return new JSONObject();
        if (videoDetails.has("microformat") || videoDetails.has("videoDetails")) {
            return extractDetailsFromPlayer(videoDetails);
        }
        if (videoDetails.has("contents") || videoDetails.has("engagementPanels")) {
            return extractDetailsFromNext(videoDetails);
        }
        return extractDetailsFromPlayer(videoDetails);
    }

    private static JSONObject extractDetailsFromPlayer(JSONObject videoDetails) {
        JSONObject result = new JSONObject();
        try {
            JSONObject microformat = videoDetails.optJSONObject("microformat");
            JSONObject playerRenderer = microformat != null
                    ? microformat.optJSONObject("playerMicroformatRenderer")
                    : null;
            JSONObject coreDetails = videoDetails.optJSONObject("videoDetails");
            JSONObject playability = videoDetails.optJSONObject("playabilityStatus");

            String title = "";
            String description = "";
            String ownerProfileUrl = "";
            String externalChannelId = "";
            String viewCount = "";
            String likeCount = "";
            String publishDate = "";
            String uploadDate = "";
            String category = "";
            String ownerChannelName = "";
            String canonicalUrl = "";
            String videoId = "";
            String thumbnailUrl = "";
            String lengthSeconds = "";
            String keywords = "";
            String embedUrl = "";
            String liveStartTimestamp = "";
            String liveEndTimestamp = "";
            int embedWidth = 0;
            int embedHeight = 0;
            boolean isLiveContent = false;
            boolean isLive = false;
            boolean isUpcoming = false;
            boolean isPrivate = false;
            boolean isCrawlable = true;
            boolean allowRatings = true;
            boolean isFamilySafe = true;
            boolean isUnlisted = false;
            boolean isShortsEligible = false;
            boolean hasYpcMetadata = false;
            int availableCountriesCount = 0;

            if (playerRenderer != null) {
                title = YouTubeFeedParser.extractText(playerRenderer.optJSONObject("title"));
                description = YouTubeFeedParser.extractText(playerRenderer.optJSONObject("description"));
                ownerProfileUrl = playerRenderer.optString("ownerProfileUrl", "");
                externalChannelId = playerRenderer.optString("externalChannelId", "");
                viewCount = playerRenderer.optString("viewCount", "");
                likeCount = playerRenderer.optString("likeCount", "");
                publishDate = playerRenderer.optString("publishDate", "");
                uploadDate = playerRenderer.optString("uploadDate", "");
                category = playerRenderer.optString("category", "");
                ownerChannelName = playerRenderer.optString("ownerChannelName", "");
                canonicalUrl = playerRenderer.optString("canonicalUrl", "");
                lengthSeconds = playerRenderer.optString("lengthSeconds", "");
                isFamilySafe = playerRenderer.optBoolean("isFamilySafe", true);
                isUnlisted = playerRenderer.optBoolean("isUnlisted", false);
                isShortsEligible = playerRenderer.optBoolean("isShortsEligible", false);
                hasYpcMetadata = playerRenderer.optBoolean("hasYpcMetadata", false);
                thumbnailUrl = extractBestThumbnailUrl(playerRenderer.optJSONObject("thumbnail"));

                JSONArray countries = playerRenderer.optJSONArray("availableCountries");
                if (countries != null) {
                    availableCountriesCount = countries.length();
                }

                JSONObject embed = playerRenderer.optJSONObject("embed");
                if (embed != null) {
                    embedUrl = embed.optString("iframeUrl", "");
                    embedWidth = embed.optInt("width", 0);
                    embedHeight = embed.optInt("height", 0);
                }

                JSONObject liveBroadcast = playerRenderer.optJSONObject("liveBroadcastDetails");
                if (liveBroadcast != null) {
                    isLive = liveBroadcast.optBoolean("isLiveNow", false);
                    liveStartTimestamp = liveBroadcast.optString("startTimestamp", "");
                    liveEndTimestamp = liveBroadcast.optString("endTimestamp", "");
                }
            }

            if (coreDetails != null) {
                if (videoId.isEmpty()) videoId = coreDetails.optString("videoId", "");
                if (title.isEmpty()) title = coreDetails.optString("title", "");
                if (description.isEmpty()) description = coreDetails.optString("shortDescription", "");
                if (ownerChannelName.isEmpty()) ownerChannelName = coreDetails.optString("author", "");
                if (externalChannelId.isEmpty()) externalChannelId = coreDetails.optString("channelId", "");
                if (viewCount.isEmpty()) viewCount = coreDetails.optString("viewCount", "");
                if (lengthSeconds.isEmpty()) lengthSeconds = coreDetails.optString("lengthSeconds", "");
                isLiveContent = coreDetails.optBoolean("isLiveContent", false);
                isLive = isLive || coreDetails.optBoolean("isLive", false);
                isUpcoming = coreDetails.optBoolean("isUpcoming", false);
                isPrivate = coreDetails.optBoolean("isPrivate", false);
                isCrawlable = coreDetails.optBoolean("isCrawlable", true);
                allowRatings = coreDetails.optBoolean("allowRatings", true);

                String coreThumb = extractBestThumbnailUrl(coreDetails.optJSONObject("thumbnail"));
                if (!coreThumb.isEmpty()) {
                    thumbnailUrl = coreThumb;
                }

                if (canonicalUrl.isEmpty() && !videoId.isEmpty()) {
                    canonicalUrl = "https://www.youtube.com/watch?v=" + videoId;
                }
                keywords = joinNonEmptyStrings(coreDetails.optJSONArray("keywords"), ",");
            }

            JsonUtils.safePut(result, "videoId", videoId);
            JsonUtils.safePut(result, "title", title);
            JsonUtils.safePut(result, "description", description);
            JsonUtils.safePut(result, "ownerProfileUrl", ownerProfileUrl);
            JsonUtils.safePut(result, "externalChannelId", externalChannelId);
            JsonUtils.safePut(result, "viewCount", viewCount);
            JsonUtils.safePut(result, "likeCount", likeCount);
            JsonUtils.safePut(result, "publishDate", publishDate);
            JsonUtils.safePut(result, "uploadDate", uploadDate);
            JsonUtils.safePut(result, "category", category);
            JsonUtils.safePut(result, "ownerChannelName", ownerChannelName);
            JsonUtils.safePut(result, "canonicalUrl", canonicalUrl);
            JsonUtils.safePut(result, "thumbnailUrl", thumbnailUrl);
            JsonUtils.safePut(result, "lengthSeconds", lengthSeconds);
            JsonUtils.safePut(result, "keywords", keywords);
            JsonUtils.safePut(result, "embedUrl", embedUrl);
            result.put("embedWidth", embedWidth);
            result.put("embedHeight", embedHeight);
            JsonUtils.safePut(result, "liveStartTimestamp", liveStartTimestamp);
            JsonUtils.safePut(result, "liveEndTimestamp", liveEndTimestamp);
            result.put("isLiveContent", isLiveContent);
            result.put("isLive", isLive);
            result.put("isUpcoming", isUpcoming);
            result.put("isPrivate", isPrivate);
            result.put("isCrawlable", isCrawlable);
            result.put("allowRatings", allowRatings);
            result.put("isFamilySafe", isFamilySafe);
            result.put("isUnlisted", isUnlisted);
            result.put("isShortsEligible", isShortsEligible);
            result.put("hasYpcMetadata", hasYpcMetadata);
            result.put("availableCountriesCount", availableCountriesCount);

            extractPlayability(playability, result);
            extractCaptions(videoDetails.optJSONObject("captions"), result);
            extractStreamingData(videoDetails.optJSONObject("streamingData"), result);
            extractAudioConfig(videoDetails.optJSONObject("playerConfig"), result);
            extractStoryboards(videoDetails.optJSONObject("storyboards"), result);
            extractEndscreen(videoDetails.optJSONObject("endscreen"), result);
        } catch (Exception e) {
            Log.w(TAG, "Error parsing single video details", e);
        }
        return result;
    }

    public static JSONObject extractDetailsFromNext(JSONObject nextJson) {
        JSONObject result = new JSONObject();
        if (nextJson == null) return result;
        try {
            String title = "";
            String description = "";
            String ownerProfileUrl = "";
            String externalChannelId = "";
            String viewCount = "";
            String likeCount = "";
            String publishDate = "";
            String uploadDate = "";
            String ownerChannelName = "";
            String canonicalUrl = "";

            JSONObject slimInfo = findFirstObject(nextJson, "slimVideoInformationRenderer");
            if (slimInfo != null) {
                title = YouTubeFeedParser.extractText(slimInfo.optJSONObject("title"));
                String subtitle = YouTubeFeedParser.extractText(slimInfo.optJSONObject("expandedSubtitle"));
                if (subtitle.isEmpty()) {
                    subtitle = YouTubeFeedParser.extractText(slimInfo.optJSONObject("collapsedSubtitle"));
                }
                if (!subtitle.isEmpty()) {
                    String[] parts = subtitle.split("\\s*[•·]\\s*");
                    for (String part : parts) {
                        String trimmed = part.trim();
                        if (viewCount.isEmpty() && trimmed.toLowerCase().contains("view")) {
                            viewCount = trimmed.replaceAll("(?i)\\s*views?", "").trim();
                        } else if (publishDate.isEmpty() && !trimmed.isEmpty()) {
                            publishDate = trimmed;
                        }
                    }
                }
            }

            if (title.isEmpty()) {
                JSONObject primaryInfo = findFirstObject(nextJson, "videoPrimaryInfoRenderer");
                if (primaryInfo != null) {
                    title = YouTubeFeedParser.extractText(primaryInfo.optJSONObject("title"));
                    if (viewCount.isEmpty()) {
                        JSONObject vcRenderer = findFirstObject(primaryInfo, "videoViewCountRenderer");
                        if (vcRenderer != null) {
                            viewCount = YouTubeFeedParser.extractText(vcRenderer.optJSONObject("viewCount"))
                                    .replaceAll("(?i)\\s*views?", "").trim();
                        }
                    }
                    if (publishDate.isEmpty()) {
                        publishDate = YouTubeFeedParser.extractText(primaryInfo.optJSONObject("dateText"));
                    }
                }
            }

            JSONObject slimOwner = findFirstObject(nextJson, "slimOwnerRenderer");
            if (slimOwner != null) {
                ownerChannelName = YouTubeFeedParser.extractText(slimOwner.optJSONObject("title"));
                JSONObject browseEndpoint = findFirstObject(slimOwner, "browseEndpoint");
                if (browseEndpoint != null) {
                    externalChannelId = browseEndpoint.optString("browseId", "");
                    String baseUrl = browseEndpoint.optString("canonicalBaseUrl", "");
                    if (!baseUrl.isEmpty()) {
                        ownerProfileUrl = "https://www.youtube.com" + baseUrl;
                    }
                }
            } else {
                JSONObject ownerRenderer = findFirstObject(nextJson, "videoOwnerRenderer");
                if (ownerRenderer != null) {
                    ownerChannelName = YouTubeFeedParser.extractText(ownerRenderer.optJSONObject("title"));
                    JSONObject browseEndpoint = findFirstObject(ownerRenderer, "browseEndpoint");
                    if (browseEndpoint != null) {
                        externalChannelId = browseEndpoint.optString("browseId", "");
                        String baseUrl = browseEndpoint.optString("canonicalBaseUrl", "");
                        if (!baseUrl.isEmpty()) {
                            ownerProfileUrl = "https://www.youtube.com" + baseUrl;
                        }
                    }
                }
            }

            JSONObject slimDesc = findFirstObject(nextJson, "slimVideoDescriptionRenderer");
            if (slimDesc != null) {
                description = YouTubeFeedParser.extractText(slimDesc.optJSONObject("description"));
            }
            if (description.isEmpty()) {
                JSONObject expandableDesc = findFirstObject(nextJson, "expandableVideoDescriptionBodyRenderer");
                if (expandableDesc != null) {
                    JSONObject attrBody = expandableDesc.optJSONObject("attributedDescriptionBodyText");
                    if (attrBody != null) {
                        description = attrBody.optString("content", "");
                    }
                }
            }

            JSONObject likeButtonVm = findFirstObject(nextJson, "likeButtonViewModel");
            if (likeButtonVm != null) {
                JSONObject buttonVm = findFirstObject(likeButtonVm, "buttonViewModel");
                if (buttonVm != null) {
                    likeCount = buttonVm.optString("title", "");
                }
            }

            String videoId = "";
            JSONObject currentWatch = findFirstObject(nextJson, "currentVideoEndpoint");
            if (currentWatch != null) {
                JSONObject watchEndpoint = currentWatch.optJSONObject("watchEndpoint");
                if (watchEndpoint != null) {
                    String vid = watchEndpoint.optString("videoId", "");
                    if (!vid.isEmpty()) {
                        videoId = vid;
                        canonicalUrl = "https://www.youtube.com/watch?v=" + vid;
                    }
                }
            }

            if (uploadDate.isEmpty()) uploadDate = publishDate;

            JsonUtils.safePut(result, "videoId", videoId);
            populateResult(result, title, description, ownerProfileUrl, externalChannelId,
                    viewCount, likeCount, publishDate, uploadDate, "",
                    ownerChannelName, canonicalUrl, "",
                    "", "", "", false, true, false, true, 0);
        } catch (Exception e) {
            Log.w(TAG, "Error parsing single video details from /next", e);
        }
        return result;
    }

    private static void extractPlayability(JSONObject playability, JSONObject result) throws JSONException {
        String status = "";
        String reason = "";
        boolean playableInEmbed = true;
        if (playability != null) {
            status = playability.optString("status", "");
            reason = playability.optString("reason", "");
            playableInEmbed = playability.optBoolean("playableInEmbed", true);
        }
        JsonUtils.safePut(result, "playabilityStatus", status);
        JsonUtils.safePut(result, "playabilityReason", reason);
        result.put("playableInEmbed", playableInEmbed);
    }

    private static void extractCaptions(JSONObject captions, JSONObject result) throws JSONException {
        String captionLanguages = "";
        int captionTrackCount = 0;
        boolean hasManualCaptions = false;
        boolean hasAutoCaptions = false;
        int translationLanguagesCount = 0;

        JSONObject tracklist = captions != null
                ? captions.optJSONObject("playerCaptionsTracklistRenderer")
                : null;
        if (tracklist != null) {
            JSONArray tracks = tracklist.optJSONArray("captionTracks");
            if (tracks != null && tracks.length() > 0) {
                captionTrackCount = tracks.length();
                Set<String> langs = new LinkedHashSet<>();
                for (int i = 0; i < tracks.length(); i++) {
                    JSONObject track = tracks.optJSONObject(i);
                    if (track == null) continue;
                    String kind = track.optString("kind", "");
                    if ("asr".equalsIgnoreCase(kind)) {
                        hasAutoCaptions = true;
                    } else {
                        hasManualCaptions = true;
                    }
                    String langName = YouTubeFeedParser.extractText(track.optJSONObject("name"));
                    if (langName.isEmpty()) langName = track.optString("languageCode", "");
                    if (!langName.isEmpty()) langs.add(langName);
                }
                captionLanguages = String.join(", ", langs);
            }
            JSONArray translationLangs = tracklist.optJSONArray("translationLanguages");
            if (translationLangs != null) {
                translationLanguagesCount = translationLangs.length();
            }
        }

        JsonUtils.safePut(result, "captionLanguages", captionLanguages);
        result.put("captionTrackCount", captionTrackCount);
        result.put("hasManualCaptions", hasManualCaptions);
        result.put("hasAutoCaptions", hasAutoCaptions);
        result.put("translationLanguagesCount", translationLanguagesCount);
    }

    private static void extractStreamingData(JSONObject streamingData, JSONObject result) throws JSONException {
        String serverAbrStreamingUrl = "";
        String streamExpiresInSeconds = "";
        boolean hasHlsManifest = false;
        boolean hasDashManifest = false;
        String maxVideoQuality = "";
        int maxHeight = 0;
        int maxFps = 0;
        boolean isHdr = false;
        int maxAudioBitrateKbps = 0;
        String audioSampleRate = "";
        int audioChannels = 0;
        int formatCount = 0;
        Set<String> videoCodecs = new LinkedHashSet<>();
        Set<String> audioCodecs = new LinkedHashSet<>();

        if (streamingData != null) {
            serverAbrStreamingUrl = streamingData.optString("serverAbrStreamingUrl", "");
            streamExpiresInSeconds = streamingData.optString("expiresInSeconds", "");
            hasHlsManifest = !streamingData.optString("hlsManifestUrl", "").isEmpty();
            hasDashManifest = !streamingData.optString("dashManifestUrl", "").isEmpty();

            JSONArray[] formatArrays = new JSONArray[]{
                    streamingData.optJSONArray("formats"),
                    streamingData.optJSONArray("adaptiveFormats")
            };
            for (JSONArray arr : formatArrays) {
                if (arr == null) continue;
                formatCount += arr.length();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject fmt = arr.optJSONObject(i);
                    if (fmt == null) continue;

                    String mimeType = fmt.optString("mimeType", "");
                    int height = fmt.optInt("height", 0);
                    int fps = fmt.optInt("fps", 0);
                    String qualityLabel = fmt.optString("qualityLabel", "");

                    if (mimeType.startsWith("video/") || height > 0) {
                        if (height > maxHeight || (height == maxHeight && fps > maxFps)) {
                            maxHeight = height;
                            maxFps = fps;
                            maxVideoQuality = !qualityLabel.isEmpty()
                                    ? qualityLabel
                                    : (height > 0 ? height + "p" + (fps > 30 ? fps : "") : "");
                        } else if (maxVideoQuality.isEmpty() && !qualityLabel.isEmpty()) {
                            maxVideoQuality = qualityLabel;
                        }
                        if (fps > maxFps) maxFps = fps;
                        if (qualityLabel.toUpperCase(java.util.Locale.US).contains("HDR")) {
                            isHdr = true;
                        }
                        JSONObject colorInfo = fmt.optJSONObject("colorInfo");
                        if (colorInfo != null) {
                            String transfer = colorInfo.optString("transferCharacteristics", "");
                            if (transfer.contains("SMPTE2084") || transfer.contains("ARIB_STD_B67")) {
                                isHdr = true;
                            }
                        }
                        collectVideoCodecs(mimeType, videoCodecs);
                    }

                    if (mimeType.startsWith("audio/") || fmt.has("audioQuality") || fmt.has("audioChannels")) {
                        int bitrate = fmt.optInt("bitrate", 0);
                        int kbps = bitrate > 0 ? Math.round(bitrate / 1000f) : 0;
                        if (kbps > maxAudioBitrateKbps) {
                            maxAudioBitrateKbps = kbps;
                        }
                        String sr = fmt.optString("audioSampleRate", "");
                        if (!sr.isEmpty() && audioSampleRate.isEmpty()) {
                            audioSampleRate = sr;
                        }
                        int ch = fmt.optInt("audioChannels", 0);
                        if (ch > audioChannels) {
                            audioChannels = ch;
                        }
                        collectAudioCodecs(mimeType, audioCodecs);
                    }
                }
            }
        }

        JsonUtils.safePut(result, "serverAbrStreamingUrl", serverAbrStreamingUrl);
        JsonUtils.safePut(result, "streamExpiresInSeconds", streamExpiresInSeconds);
        result.put("hasHlsManifest", hasHlsManifest);
        result.put("hasDashManifest", hasDashManifest);
        JsonUtils.safePut(result, "maxVideoQuality", maxVideoQuality);
        result.put("maxFps", maxFps);
        result.put("isHdr", isHdr);
        JsonUtils.safePut(result, "videoCodecs", String.join(", ", videoCodecs));
        JsonUtils.safePut(result, "audioCodecs", String.join(", ", audioCodecs));
        result.put("maxAudioBitrateKbps", maxAudioBitrateKbps);
        JsonUtils.safePut(result, "audioSampleRate", audioSampleRate);
        result.put("audioChannels", audioChannels);
        result.put("formatCount", formatCount);
    }

    private static void extractAudioConfig(JSONObject playerConfig, JSONObject result) throws JSONException {
        String loudnessDb = "";
        JSONObject audioConfig = playerConfig != null ? playerConfig.optJSONObject("audioConfig") : null;
        if (audioConfig != null && audioConfig.has("loudnessDb")) {
            double val = audioConfig.optDouble("loudnessDb", Double.NaN);
            if (!Double.isNaN(val)) {
                loudnessDb = String.format(java.util.Locale.US, "%.1f", val);
            }
        }
        JsonUtils.safePut(result, "loudnessDb", loudnessDb);
    }

    private static void extractStoryboards(JSONObject storyboards, JSONObject result) throws JSONException {
        boolean hasStoryboard = false;
        if (storyboards != null) {
            JSONObject specRenderer = storyboards.optJSONObject("playerStoryboardSpecRenderer");
            if (specRenderer == null) {
                specRenderer = storyboards.optJSONObject("playerLiveStoryboardSpecRenderer");
            }
            if (specRenderer != null && !specRenderer.optString("spec", "").isEmpty()) {
                hasStoryboard = true;
            }
        }
        result.put("hasStoryboard", hasStoryboard);
    }

    private static void extractEndscreen(JSONObject endscreen, JSONObject result) throws JSONException {
        int endscreenCount = 0;
        Set<String> titles = new LinkedHashSet<>();
        JSONObject renderer = endscreen != null ? endscreen.optJSONObject("endscreenRenderer") : null;
        JSONArray elements = renderer != null ? renderer.optJSONArray("elements") : null;
        if (elements != null) {
            endscreenCount = elements.length();
            for (int i = 0; i < elements.length() && titles.size() < 5; i++) {
                JSONObject item = elements.optJSONObject(i);
                JSONObject elem = item != null ? item.optJSONObject("endscreenElementRenderer") : null;
                if (elem == null) continue;
                String title = YouTubeFeedParser.extractText(elem.optJSONObject("title"));
                if (!title.isEmpty()) {
                    titles.add(title);
                }
            }
        }
        result.put("endscreenCount", endscreenCount);
        JsonUtils.safePut(result, "endscreenTitles", String.join(" • ", titles));
    }

    private static String extractBestThumbnailUrl(JSONObject thumbnailObj) {
        if (thumbnailObj == null) return "";
        JSONArray thumbnails = thumbnailObj.optJSONArray("thumbnails");
        if (thumbnails == null || thumbnails.length() == 0) return "";
        String bestUrl = "";
        int bestArea = -1;
        for (int i = 0; i < thumbnails.length(); i++) {
            JSONObject thumb = thumbnails.optJSONObject(i);
            if (thumb == null) continue;
            String url = thumb.optString("url", "");
            if (url.isEmpty()) continue;
            int w = thumb.optInt("width", 0);
            int h = thumb.optInt("height", 0);
            int area = w * h;
            if (area >= bestArea) {
                bestArea = area;
                bestUrl = url;
            }
        }
        return bestUrl;
    }

    private static String joinNonEmptyStrings(JSONArray array, String delimiter) {
        if (array == null || array.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i, "").trim();
            if (!value.isEmpty()) {
                if (sb.length() > 0) sb.append(delimiter);
                sb.append(value);
            }
        }
        return sb.toString();
    }

    private static void collectVideoCodecs(String mimeType, Set<String> out) {
        String lower = mimeType.toLowerCase(java.util.Locale.US);
        if (lower.contains("av01")) out.add("AV1");
        if (lower.contains("vp09") || lower.contains("vp9")) out.add("VP9");
        if (lower.contains("avc1")) out.add("H.264");
        if (lower.contains("hev1") || lower.contains("hvc1")) out.add("HEVC");
    }

    private static void collectAudioCodecs(String mimeType, Set<String> out) {
        String lower = mimeType.toLowerCase(java.util.Locale.US);
        if (lower.contains("opus")) out.add("Opus");
        if (lower.contains("mp4a")) out.add("AAC");
        if (lower.contains("ec-3") || lower.contains("ac-3")) out.add("Dolby");
    }

    private static void populateResult(
            JSONObject result,
            String title,
            String description,
            String ownerProfileUrl,
            String externalChannelId,
            String viewCount,
            String likeCount,
            String publishDate,
            String uploadDate,
            String category,
            String ownerChannelName,
            String canonicalUrl,
            String serverAbrStreamingUrl,
            String lengthSeconds,
            String keywords,
            String captionLanguages,
            boolean isLiveContent,
            boolean isFamilySafe,
            boolean isUnlisted,
            boolean playableInEmbed,
            int availableCountriesCount
    ) throws JSONException {
        JsonUtils.safePut(result, "title", title);
        JsonUtils.safePut(result, "description", description);
        JsonUtils.safePut(result, "ownerProfileUrl", ownerProfileUrl);
        JsonUtils.safePut(result, "externalChannelId", externalChannelId);
        JsonUtils.safePut(result, "viewCount", viewCount);
        JsonUtils.safePut(result, "likeCount", likeCount);
        JsonUtils.safePut(result, "publishDate", publishDate);
        JsonUtils.safePut(result, "uploadDate", uploadDate);
        JsonUtils.safePut(result, "category", category);
        JsonUtils.safePut(result, "ownerChannelName", ownerChannelName);
        JsonUtils.safePut(result, "canonicalUrl", canonicalUrl);
        JsonUtils.safePut(result, "serverAbrStreamingUrl", serverAbrStreamingUrl);
        JsonUtils.safePut(result, "lengthSeconds", lengthSeconds);
        JsonUtils.safePut(result, "keywords", keywords);
        JsonUtils.safePut(result, "captionLanguages", captionLanguages);
        result.put("isLiveContent", isLiveContent);
        result.put("isFamilySafe", isFamilySafe);
        result.put("isUnlisted", isUnlisted);
        result.put("playableInEmbed", playableInEmbed);
        result.put("availableCountriesCount", availableCountriesCount);
    }

    private static JSONObject findFirstObject(Object node, String targetKey) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has(targetKey)) {
                JSONObject found = obj.optJSONObject(targetKey);
                if (found != null) return found;
            }
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject nested = findFirstObject(obj.opt(key), targetKey);
                if (nested != null) return nested;
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject nested = findFirstObject(arr.opt(i), targetKey);
                if (nested != null) return nested;
            }
        }
        return null;
    }
}
