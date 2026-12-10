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
            String serverAbrStreamingUrl = "";
            String lengthSeconds = "";
            String keywords = "";
            String captionLanguages = "";
            boolean isLiveContent = false;
            boolean isFamilySafe = true;
            boolean isUnlisted = false;
            boolean playableInEmbed = true;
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
                JSONArray countries = playerRenderer.optJSONArray("availableCountries");
                if (countries != null) {
                    availableCountriesCount = countries.length();
                }
            }

            if (coreDetails != null) {
                if (title.isEmpty()) title = coreDetails.optString("title", "");
                if (description.isEmpty()) description = coreDetails.optString("shortDescription", "");
                if (ownerChannelName.isEmpty()) ownerChannelName = coreDetails.optString("author", "");
                if (externalChannelId.isEmpty()) externalChannelId = coreDetails.optString("channelId", "");
                if (viewCount.isEmpty()) viewCount = coreDetails.optString("viewCount", "");
                if (lengthSeconds.isEmpty()) lengthSeconds = coreDetails.optString("lengthSeconds", "");
                isLiveContent = coreDetails.optBoolean("isLiveContent", false);
                if (canonicalUrl.isEmpty()) {
                    String vid = coreDetails.optString("videoId", "");
                    if (!vid.isEmpty()) {
                        canonicalUrl = "https://www.youtube.com/watch?v=" + vid;
                    }
                }
                JSONArray kwArray = coreDetails.optJSONArray("keywords");
                if (kwArray != null && kwArray.length() > 0) {
                    StringBuilder kwBuilder = new StringBuilder();
                    for (int i = 0; i < kwArray.length(); i++) {
                        String kw = kwArray.optString(i, "").trim();
                        if (!kw.isEmpty()) {
                            if (kwBuilder.length() > 0) kwBuilder.append(",");
                            kwBuilder.append(kw);
                        }
                    }
                    keywords = kwBuilder.toString();
                }
            }

            if (playability != null) {
                playableInEmbed = playability.optBoolean("playableInEmbed", true);
            }

            JSONObject captions = videoDetails.optJSONObject("captions");
            JSONObject tracklist = captions != null
                    ? captions.optJSONObject("playerCaptionsTracklistRenderer")
                    : null;
            JSONArray tracks = tracklist != null ? tracklist.optJSONArray("captionTracks") : null;
            if (tracks != null && tracks.length() > 0) {
                Set<String> langs = new LinkedHashSet<>();
                for (int i = 0; i < tracks.length(); i++) {
                    JSONObject track = tracks.optJSONObject(i);
                    if (track == null) continue;
                    String langName = YouTubeFeedParser.extractText(track.optJSONObject("name"));
                    if (langName.isEmpty()) langName = track.optString("languageCode", "");
                    if (!langName.isEmpty()) langs.add(langName);
                }
                captionLanguages = String.join(", ", langs);
            }

            JSONObject streamingData = videoDetails.optJSONObject("streamingData");
            if (streamingData != null) {
                serverAbrStreamingUrl = streamingData.optString("serverAbrStreamingUrl", "");
            }

            populateResult(result, title, description, ownerProfileUrl, externalChannelId,
                    viewCount, likeCount, publishDate, uploadDate, category,
                    ownerChannelName, canonicalUrl, serverAbrStreamingUrl,
                    lengthSeconds, keywords, captionLanguages,
                    isLiveContent, isFamilySafe, isUnlisted, playableInEmbed, availableCountriesCount);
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

            JSONObject currentWatch = findFirstObject(nextJson, "currentVideoEndpoint");
            if (currentWatch != null) {
                JSONObject watchEndpoint = currentWatch.optJSONObject("watchEndpoint");
                if (watchEndpoint != null) {
                    String vid = watchEndpoint.optString("videoId", "");
                    if (!vid.isEmpty()) {
                        canonicalUrl = "https://www.youtube.com/watch?v=" + vid;
                    }
                }
            }

            if (uploadDate.isEmpty()) uploadDate = publishDate;

            populateResult(result, title, description, ownerProfileUrl, externalChannelId,
                    viewCount, likeCount, publishDate, uploadDate, "",
                    ownerChannelName, canonicalUrl, "",
                    "", "", "", false, true, false, true, 0);
        } catch (Exception e) {
            Log.w(TAG, "Error parsing single video details from /next", e);
        }
        return result;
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
