package com.anis.android.watch.scrappers.commonUtils;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Shared, null-safe parser for YouTube mobile search/feed JSON structures
 * (both initial ytInitialData and next-page youtubei/v1/search responses).
 */
public final class YouTubeFeedParser {

    private static final String TAG = "YouTubeFeedParser";

    public static final String TYPE_VIDEO = "video";
    public static final String TYPE_REELS_SHELF = "reels_shelf";

    private YouTubeFeedParser() {}

    /**
     * Parses a section's {@code contents} array in order, populating {@code orderedFeed}
     * with interleaved {@code video} and {@code reels_shelf} entries, as well as optional
     * flat {@code flatVideos} and {@code flatReels} arrays for backwards compatibility.
     */
    public static void parseSectionContents(
            JSONArray contents,
            JSONArray orderedFeed,
            JSONArray flatVideos,
            JSONArray flatReels
    ) {
        if (contents == null) return;

        for (int i = 0; i < contents.length(); i++) {
            JSONObject item = contents.optJSONObject(i);
            if (item == null) continue;

            JSONObject videoRenderer = item.optJSONObject("videoWithContextRenderer");
            if (videoRenderer == null) {
                videoRenderer = item.optJSONObject("videoRenderer");
            }
            if (videoRenderer != null) {
                JSONObject videoDetails = extractVideoDetails(videoRenderer);
                if (videoDetails != null && videoDetails.length() > 0) {
                    if (flatVideos != null) flatVideos.put(videoDetails);
                    if (orderedFeed != null) {
                        JSONObject entry = new JSONObject();
                        safePutQuiet(entry, "type", TYPE_VIDEO);
                        safePutQuiet(entry, "data", videoDetails);
                        orderedFeed.put(entry);
                    }
                }
                continue;
            }

            JSONObject reelShelfRenderer = item.optJSONObject("reelShelfRenderer");
            if (reelShelfRenderer != null) {
                JSONArray shelfReels = extractReelsFromShelf(reelShelfRenderer.optJSONArray("items"));
                if (shelfReels.length() > 0) {
                    appendShelfToOutputs(shelfReels, orderedFeed, flatReels);
                }
                continue;
            }

            JSONObject gridShelfViewModel = item.optJSONObject("gridShelfViewModel");
            if (gridShelfViewModel != null) {
                JSONArray shelfReels = extractReelsFromShelf(gridShelfViewModel.optJSONArray("contents"));
                if (shelfReels.length() > 0) {
                    appendShelfToOutputs(shelfReels, orderedFeed, flatReels);
                }
            }
        }
    }

    private static void appendShelfToOutputs(
            JSONArray shelfReels,
            JSONArray orderedFeed,
            JSONArray flatReels
    ) {
        if (flatReels != null) {
            for (int k = 0; k < shelfReels.length(); k++) {
                JSONObject r = shelfReels.optJSONObject(k);
                if (r != null) flatReels.put(r);
            }
        }
        if (orderedFeed != null) {
            JSONObject entry = new JSONObject();
            safePutQuiet(entry, "type", TYPE_REELS_SHELF);
            safePutQuiet(entry, "reels", shelfReels);
            orderedFeed.put(entry);
        }
    }

    public static JSONArray extractReelsFromShelf(JSONArray reelItems) {
        JSONArray shelfReels = new JSONArray();
        if (reelItems == null) return shelfReels;

        for (int k = 0; k < reelItems.length(); k++) {
            JSONObject reelItem = reelItems.optJSONObject(k);
            if (reelItem == null) continue;

            JSONObject lockupViewModel = reelItem.optJSONObject("shortsLockupViewModel");
            if (lockupViewModel != null) {
                JSONObject reelDetails = extractReelDetails(lockupViewModel);
                if (reelDetails != null && reelDetails.length() > 0) {
                    shelfReels.put(reelDetails);
                }
                continue;
            }

            JSONObject legacyReel = reelItem.optJSONObject("reelItemRenderer");
            if (legacyReel != null) {
                JSONObject reelDetails = extractLegacyReelDetails(legacyReel);
                if (reelDetails != null && reelDetails.length() > 0) {
                    shelfReels.put(reelDetails);
                }
            }
        }
        return shelfReels;
    }

    public static JSONObject extractVideoDetails(JSONObject video) {
        if (video == null) return null;

        String videoId = video.optString("videoId", "");
        if (videoId.isEmpty()) return null;

        JSONObject details = new JSONObject();
        try {
            String title = extractText(video.optJSONObject("headline"));
            if (title.isEmpty()) {
                title = extractText(video.optJSONObject("title"));
            }
            JsonUtils.safePut(details, "title", title);
            JsonUtils.safePut(details, "videoId", videoId);
            JsonUtils.safePut(details, "isWatched", video.optBoolean("isWatched", false));
            JsonUtils.safePut(details, "trackingParams", video.optString("trackingParams", ""));

            // Video thumbnail (prefer highest resolution = last)
            String thumbUrl = extractThumbnailUrl(video.optJSONObject("thumbnail"), true);
            if (!thumbUrl.isEmpty()) {
                JsonUtils.safePut(details, "thumbnail", thumbUrl);
            }

            // Channel thumbnail
            JSONObject channelThumb = video.optJSONObject("channelThumbnail");
            if (channelThumb != null) {
                JSONObject linkRenderer = channelThumb.optJSONObject("channelThumbnailWithLinkRenderer");
                JSONObject thumbObj = linkRenderer != null ? linkRenderer.optJSONObject("thumbnail") : null;
                String channelThumbUrl = extractThumbnailUrl(thumbObj, false);
                if (!channelThumbUrl.isEmpty()) {
                    JsonUtils.safePut(details, "channelThumbnail", channelThumbUrl);
                }
            }

            String channel = extractText(video.optJSONObject("shortBylineText"));
            if (channel.isEmpty()) {
                channel = extractText(video.optJSONObject("longBylineText"));
            }
            JsonUtils.safePut(details, "channel", channel);
            JsonUtils.safePut(details, "duration", extractText(video.optJSONObject("lengthText")));
            JsonUtils.safePut(details, "views", extractText(video.optJSONObject("shortViewCountText")));
            JsonUtils.safePut(details, "publishedTime", extractText(video.optJSONObject("publishedTimeText")));
        } catch (Exception e) {
            Log.w(TAG, "Error extracting video details for " + videoId, e);
        }
        return details;
    }

    public static JSONObject extractReelDetails(JSONObject lockupViewModel) {
        if (lockupViewModel == null) return null;

        String reelId = extractReelVideoId(lockupViewModel);
        if (reelId.isEmpty()) return null;

        JSONObject reelsDetails = new JSONObject();
        try {
            JSONObject overlayMeta = lockupViewModel.optJSONObject("overlayMetadata");
            if (overlayMeta != null) {
                String primaryText = extractText(overlayMeta.optJSONObject("primaryText"));
                String secondaryText = extractText(overlayMeta.optJSONObject("secondaryText"));
                if (secondaryText.isEmpty()) {
                    secondaryText = extractSecondRowText(overlayMeta.optJSONObject("secondRow"));
                }
                JsonUtils.safePut(reelsDetails, "primaryText", primaryText);
                JsonUtils.safePut(reelsDetails, "secondaryText", secondaryText);
            }

            // Thumbnail (sources array, thumbnailViewModel.image.sources, or reelWatchEndpoint.thumbnail)
            String thumbUrl = extractSourcesThumbnail(lockupViewModel.optJSONObject("thumbnail"));
            if (thumbUrl.isEmpty()) {
                JSONObject thumbVm = lockupViewModel.optJSONObject("thumbnailViewModel");
                if (thumbVm != null) {
                    JSONObject thumbInner = thumbVm.optJSONObject("thumbnailViewModel");
                    JSONObject imageObj = thumbInner != null
                            ? thumbInner.optJSONObject("image")
                            : thumbVm.optJSONObject("image");
                    thumbUrl = extractSourcesThumbnail(imageObj);
                }
            }
            if (thumbUrl.isEmpty()) {
                thumbUrl = extractEndpointThumbnail(lockupViewModel.optJSONObject("onTap"));
            }
            if (!thumbUrl.isEmpty()) {
                JsonUtils.safePut(reelsDetails, "thumbnail", thumbUrl);
            }

            JsonUtils.safePut(reelsDetails, "reelId", reelId);
        } catch (Exception e) {
            Log.w(TAG, "Error extracting reel details for " + reelId, e);
        }
        return reelsDetails;
    }

    private static JSONObject extractLegacyReelDetails(JSONObject reelRenderer) {
        String reelId = reelRenderer.optString("videoId", "");
        if (reelId.isEmpty()) return null;

        JSONObject reelsDetails = new JSONObject();
        try {
            JsonUtils.safePut(reelsDetails, "reelId", reelId);
            JsonUtils.safePut(reelsDetails, "primaryText", extractText(reelRenderer.optJSONObject("headline")));
            JsonUtils.safePut(reelsDetails, "secondaryText", extractText(reelRenderer.optJSONObject("viewCountText")));
            String thumbUrl = extractThumbnailUrl(reelRenderer.optJSONObject("thumbnail"), true);
            if (!thumbUrl.isEmpty()) {
                JsonUtils.safePut(reelsDetails, "thumbnail", thumbUrl);
            }
        } catch (Exception e) {
            Log.w(TAG, "Error extracting legacy reel details for " + reelId, e);
        }
        return reelsDetails;
    }

    private static String extractReelVideoId(JSONObject lockupViewModel) {
        // 1. inlinePlayerData.onVisible.innertubeCommand.watchEndpoint.videoId
        JSONObject inlinePlayerData = lockupViewModel.optJSONObject("inlinePlayerData");
        JSONObject onVisible = inlinePlayerData != null ? inlinePlayerData.optJSONObject("onVisible") : null;
        String id = extractVideoIdFromCommand(onVisible != null ? onVisible.optJSONObject("innertubeCommand") : null);
        if (!id.isEmpty()) return id;

        // 2. onTap.innertubeCommand.(reelWatchEndpoint|watchEndpoint).videoId
        JSONObject onTap = lockupViewModel.optJSONObject("onTap");
        id = extractVideoIdFromCommand(onTap != null ? onTap.optJSONObject("innertubeCommand") : null);
        return id;
    }

    private static String extractVideoIdFromCommand(JSONObject innertubeCommand) {
        if (innertubeCommand == null) return "";
        JSONObject reelWatch = innertubeCommand.optJSONObject("reelWatchEndpoint");
        if (reelWatch != null) {
            String id = reelWatch.optString("videoId", "");
            if (!id.isEmpty()) return id;
        }
        JSONObject watch = innertubeCommand.optJSONObject("watchEndpoint");
        if (watch != null) {
            return watch.optString("videoId", "");
        }
        return "";
    }

    /**
     * Scans a container array (e.g. {@code sectionListRenderer.contents} or
     * {@code appendContinuationItemsAction.continuationItems}) for a
     * {@code continuationItemRenderer} without assuming a fixed index.
     */
    public static JSONObject extractContinuationFromItems(JSONArray items) {
        JSONObject continuationInfo = new JSONObject();
        if (items == null) return continuationInfo;

        for (int i = 0; i < items.length(); i++) {
            JSONObject entry = items.optJSONObject(i);
            if (entry == null) continue;

            JSONObject continuationItem = entry.optJSONObject("continuationItemRenderer");
            if (continuationItem == null) continue;

            JSONObject endpoint = continuationItem.optJSONObject("continuationEndpoint");
            if (endpoint == null) continue;

            JSONObject command = endpoint.optJSONObject("continuationCommand");
            if (command == null) continue;

            String token = command.optString("token", "");
            if (token.isEmpty()) continue;

            safePutQuiet(continuationInfo, "continuation", token);
            safePutQuiet(continuationInfo, "clickTrackingParams", endpoint.optString("clickTrackingParams", ""));
            break;
        }
        return continuationInfo;
    }

    /**
     * Extracts text from YouTube text objects supporting {@code runs}, {@code simpleText}, or {@code content}.
     */
    public static String extractText(JSONObject textObj) {
        if (textObj == null) return "";
        if (textObj.has("content")) {
            String content = textObj.optString("content", "");
            if (!content.isEmpty()) return content;
        }
        if (textObj.has("simpleText")) {
            String simple = textObj.optString("simpleText", "");
            if (!simple.isEmpty()) return simple;
        }
        JSONArray runs = textObj.optJSONArray("runs");
        if (runs == null || runs.length() == 0) return "";
        if (runs.length() == 1) {
            JSONObject first = runs.optJSONObject(0);
            return first != null ? first.optString("text", "") : "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) sb.append(run.optString("text", ""));
        }
        return sb.toString();
    }

    private static String extractThumbnailUrl(JSONObject thumbnailObj, boolean preferLast) {
        if (thumbnailObj == null) return "";
        JSONArray thumbs = thumbnailObj.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) return "";
        int index = preferLast ? thumbs.length() - 1 : 0;
        JSONObject item = thumbs.optJSONObject(index);
        return item != null ? item.optString("url", "") : "";
    }

    private static String extractSourcesThumbnail(JSONObject obj) {
        if (obj == null) return "";
        JSONArray sources = obj.optJSONArray("sources");
        if (sources == null || sources.length() == 0) return "";
        JSONObject firstSource = sources.optJSONObject(0);
        return firstSource != null ? firstSource.optString("url", "") : "";
    }

    private static String extractSecondRowText(JSONObject secondRow) {
        if (secondRow == null) return "";
        JSONArray parts = secondRow.optJSONArray("metadataParts");
        if (parts == null || parts.length() == 0) return "";
        JSONObject first = parts.optJSONObject(0);
        if (first == null) return "";
        return extractText(first.optJSONObject("text"));
    }

    private static String extractEndpointThumbnail(JSONObject onTap) {
        if (onTap == null) return "";
        JSONObject cmd = onTap.optJSONObject("innertubeCommand");
        if (cmd == null) return "";
        JSONObject reelWatch = cmd.optJSONObject("reelWatchEndpoint");
        if (reelWatch == null) return "";
        return extractThumbnailUrl(reelWatch.optJSONObject("thumbnail"), true);
    }

    private static void safePutQuiet(JSONObject obj, String key, Object value) {
        try {
            JsonUtils.safePut(obj, key, value);
        } catch (JSONException ignored) { }
    }
}
