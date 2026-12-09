package com.anis.android.watch.scrappers.initialpage;

import android.util.Log;

import com.anis.android.watch.scrappers.commonUtils.JsonUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Parses decoded YouTube ytInitialData JSON into structured objects.
 */
public class Parser {

    // ---------------------------------------------------------------------------------------------
    // VIDEO EXTRACTION
    // ---------------------------------------------------------------------------------------------

    public static JSONArray extractVideos(JSONObject ytInitialData) {
        JSONArray videos = new JSONArray();
        if (ytInitialData == null) return videos;

        try {
            JSONObject contents = ytInitialData.optJSONObject("contents");
            if (contents == null) return videos;

            JSONObject sectionList = contents.optJSONObject("sectionListRenderer");
            if (sectionList == null) return videos;

            JSONArray sections = sectionList.optJSONArray("contents");
            if (sections == null) return videos;

            for (int i = 0; i < sections.length(); i++) {
                JSONObject section = sections.optJSONObject(i);
                if (section == null) continue;

                JSONObject itemSection = section.optJSONObject("itemSectionRenderer");
                if (itemSection == null) continue;

                JSONArray items = itemSection.optJSONArray("contents");
                if (items == null) continue;

                for (int j = 0; j < items.length(); j++) {
                    JSONObject item = items.optJSONObject(j);
                    if (item == null) continue;

                    JSONObject videoRenderer = item.optJSONObject("videoWithContextRenderer");
                    if (videoRenderer != null) {
                        JSONObject videoDetails = extractVideoDetails(videoRenderer);
                        if (videoDetails.length() > 0) {
                            videos.put(videoDetails);
                        }
                    }
                }
            }

        } catch (Exception ignored) { }

        return videos;
    }

    private static JSONObject extractVideoDetails(JSONObject video) {
        JSONObject details = new JSONObject();

        try {
            // Title
            JSONObject headline = video.optJSONObject("headline");
            if (headline != null) {
                JSONArray runs = headline.optJSONArray("runs");
                if (runs != null && runs.length() > 0) {
                    JsonUtils.safePut(details, "title", runs.getJSONObject(0).optString("text"));
                }
            }

            // Basic info
            JsonUtils.safePut(details, "videoId", video.optString("videoId"));
            JsonUtils.safePut(details, "isWatched", video.optBoolean("isWatched"));
            JsonUtils.safePut(details, "trackingParams", video.optString("trackingParams"));

            // Thumbnail
            JSONObject thumbnail = video.optJSONObject("thumbnail");
            if (thumbnail != null) {
                JSONArray thumbs = thumbnail.optJSONArray("thumbnails");
                if (thumbs != null && thumbs.length() > 0) {
                    JsonUtils.safePut(details, "thumbnail",
                            thumbs.getJSONObject(thumbs.length() - 1).optString("url"));
                }
            }

            // Channel thumbnail
            JSONObject channelThumb = video.optJSONObject("channelThumbnail");
            if (channelThumb != null) {
                JSONObject channelThumbRenderer =
                        channelThumb.optJSONObject("channelThumbnailWithLinkRenderer");

                JSONObject thumbObj = channelThumbRenderer != null
                        ? channelThumbRenderer.optJSONObject("thumbnail") : null;

                JSONArray thumbs = thumbObj != null ? thumbObj.optJSONArray("thumbnails") : null;
                if (thumbs != null && thumbs.length() > 0) {
                    JsonUtils.safePut(details, "channelThumbnail",
                            thumbs.getJSONObject(0).optString("url"));
                }
            }

            // Channel name
            JSONObject byline = video.optJSONObject("shortBylineText");
            if (byline != null) {
                JSONArray runs = byline.optJSONArray("runs");
                if (runs != null && runs.length() > 0) {
                    JsonUtils.safePut(details, "channel",
                            runs.getJSONObject(0).optString("text"));
                }
            }

            // Duration
            JSONObject lengthText = video.optJSONObject("lengthText");
            if (lengthText != null) {
                JSONArray runs = lengthText.optJSONArray("runs");
                if (runs != null && runs.length() > 0) {
                    JsonUtils.safePut(details, "duration",
                            runs.getJSONObject(0).optString("text"));
                }
            }

            // Views
            JSONObject viewCount = video.optJSONObject("shortViewCountText");
            if (viewCount != null) {
                JSONArray runs = viewCount.optJSONArray("runs");
                if (runs != null && runs.length() > 0) {
                    JsonUtils.safePut(details, "views",
                            runs.getJSONObject(0).optString("text"));
                }
            }

            // Published Time
            JSONObject publishedTime = video.optJSONObject("publishedTimeText");


            JSONArray runs = publishedTime.optJSONArray("runs");
            if (runs != null && runs.length() > 0) {
                JsonUtils.safePut(details, "publishedTime",
                        runs.getJSONObject(0).optString("text"));
            }

        } catch (JSONException ignored) { }

        return details;
    }

    // ---------------------------------------------------------------------------------------------
    // REELS EXTRACTION
    // ---------------------------------------------------------------------------------------------
    public static JSONArray extractReels(JSONObject ytInitialData) {
        JSONArray reelsArray = new JSONArray();
        if (ytInitialData == null) return reelsArray;

        try {
            JSONObject contents = ytInitialData.optJSONObject("contents");
            if (contents == null) return reelsArray;

            JSONObject sectionList = contents.optJSONObject("sectionListRenderer");
            if (sectionList == null) return reelsArray;

            JSONArray sections = sectionList.optJSONArray("contents");
            if (sections == null) return reelsArray;

            for (int i = 0; i < sections.length(); i++) {
                JSONObject section = sections.optJSONObject(i);
                if (section == null) continue;

                JSONObject itemSection = section.optJSONObject("itemSectionRenderer");
                if (itemSection == null) continue;

                JSONArray items = itemSection.optJSONArray("contents");
                if (items == null) continue;

                // Handle multiple reelShelfRenderer per section
                for (int j = 0; j < items.length(); j++) {
                    JSONObject item = items.optJSONObject(j);
                    if (item == null) continue;

                    JSONObject reelShelfRenderer = item.optJSONObject("reelShelfRenderer");
                    if (reelShelfRenderer == null) continue;

                    JSONArray reelItems = reelShelfRenderer.optJSONArray("items");
                    if (reelItems == null) continue;

                    for (int k = 0; k < reelItems.length(); k++) {
                        JSONObject reelItem = reelItems.optJSONObject(k);
                        if (reelItem == null) continue;

                        JSONObject lockupViewModel = reelItem.optJSONObject("shortsLockupViewModel");
                        if (lockupViewModel != null) {
                            JSONObject reelDetails = extractReelDetails(lockupViewModel);
                            if (reelDetails.length() > 0) {
                                reelsArray.put(reelDetails);
                            }
                        }
                    }
                }
            }

        } catch (Exception ignored) { }

        return reelsArray;
    }

    private static JSONObject extractReelDetails(JSONObject lockupViewModel) {
        JSONObject reelsDetails = new JSONObject();
        if (lockupViewModel == null) return reelsDetails;

        try {
            // Overlay metadata
            JSONObject overlayMeta = lockupViewModel.optJSONObject("overlayMetadata");
            if (overlayMeta != null) {
                JSONObject primaryTextObj = overlayMeta.optJSONObject("primaryText");
                JSONObject secondaryTextObj = overlayMeta.optJSONObject("secondaryText");

                String primaryText = primaryTextObj != null ? primaryTextObj.optString("content", "") : "";
                String secondaryText = secondaryTextObj != null ? secondaryTextObj.optString("content", "") : "";

                JsonUtils.safePut(reelsDetails, "primaryText", primaryText);
                JsonUtils.safePut(reelsDetails, "secondaryText", secondaryText);
            }

            // Thumbnail
            JSONObject thumbnail = lockupViewModel.optJSONObject("thumbnail");
            if (thumbnail != null) {
                JSONArray sources = thumbnail.optJSONArray("sources");
                if (sources != null && sources.length() > 0) {
                    JSONObject firstSource = sources.optJSONObject(0);
                    if (firstSource != null) {
                        JsonUtils.safePut(reelsDetails, "thumbnail", firstSource.optString("url", ""));
                    }
                }
            }

            // Reel ID
            JSONObject inlinePlayerData = lockupViewModel.optJSONObject("inlinePlayerData");
            JSONObject onVisible = inlinePlayerData != null ? inlinePlayerData.optJSONObject("onVisible") : null;
            JSONObject innertubeCommand = onVisible != null ? onVisible.optJSONObject("innertubeCommand") : null;
            JSONObject watchEndpoint = innertubeCommand != null ? innertubeCommand.optJSONObject("watchEndpoint") : null;

            String reelId = watchEndpoint != null ? watchEndpoint.optString("videoId", "") : "";
            if (!reelId.isEmpty()) JsonUtils.safePut(reelsDetails, "reelId", reelId);

        } catch (JSONException ignored) { }

        return reelsDetails;
    }

    // ---------------------------------------------------------------------------------------------
    // CONTINUATION EXTRACTION
    // ---------------------------------------------------------------------------------------------

    public static JSONObject extractContinuation(JSONObject ytInitialData) {
        JSONObject continuationInfo = new JSONObject();

        try {
            if (ytInitialData == null) return continuationInfo;

            JSONObject sectionList = ytInitialData
                    .optJSONObject("contents")
                    .optJSONObject("sectionListRenderer");

            if (sectionList == null) return continuationInfo;

            JSONArray contentsArray = sectionList.optJSONArray("contents");
            if (contentsArray == null || contentsArray.length() < 2) return continuationInfo;

            JSONObject continuationItem = contentsArray
                    .optJSONObject(1)
                    .optJSONObject("continuationItemRenderer");

            if (continuationItem == null) return continuationInfo;

            JSONObject endpoint = continuationItem.optJSONObject("continuationEndpoint");
            if (endpoint == null) return continuationInfo;

            String token = endpoint
                    .optJSONObject("continuationCommand")
                    .optString("token", null);

            String tracking = endpoint.optString("clickTrackingParams", null);

            if (token != null) continuationInfo.put("continuation", token);
            if (tracking != null) continuationInfo.put("clickTrackingParams", tracking);

        } catch (Exception ignored) { }

        return continuationInfo;
    }
}
