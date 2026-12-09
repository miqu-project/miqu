package com.anis.android.watch.scrappers.nextpage;

import com.anis.android.watch.scrappers.commonUtils.JsonUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class ParserForNextPage {
    public static JSONArray extractVideoArray(JSONObject response) {
        JSONArray videoArray = new JSONArray();

        try {
            // Get onResponseReceivedCommands array
            JSONArray commands = response.optJSONArray("onResponseReceivedCommands");
            if (commands == null || commands.length() == 0) return videoArray;

            // Loop through possible command objects
            for (int i = 0; i < commands.length(); i++) {
                JSONObject cmd = commands.optJSONObject(i);
                if (cmd == null) continue;

                JSONObject appendAction = cmd
                        .optJSONObject("appendContinuationItemsAction");
                if (appendAction == null) continue;

                JSONArray continuationItems = appendAction
                        .optJSONArray("continuationItems");
                if (continuationItems == null || continuationItems.length() == 0) continue;

                // Usually the first object holds itemSectionRenderer
                JSONObject firstItem = continuationItems.optJSONObject(0);
                if (firstItem == null) continue;

                JSONObject itemSectionRenderer = firstItem
                        .optJSONObject("itemSectionRenderer");
                if (itemSectionRenderer == null) continue;

                JSONArray contents = itemSectionRenderer.optJSONArray("contents");
                if (contents == null) continue;

                for (int j = 0; j < contents.length(); j++) {
                    JSONObject item = contents.optJSONObject(j);
                    if (item == null) continue;

                    JSONObject videoRenderer = item.optJSONObject("videoWithContextRenderer");
                    if (videoRenderer != null) {
                        JSONObject videoDetails = extractVideoDetails(videoRenderer);
                        if (videoDetails != null && videoDetails.length() > 0) {
                            videoArray.put(videoDetails);
                        }
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace(); // better than silent ignore
        }

        return videoArray;
    }

    // -------------------------------------------------------------
    //  Extract Video Details
    // -------------------------------------------------------------
    private static JSONObject extractVideoDetails(JSONObject video) {
        JSONObject videoDetails = new JSONObject();

        try {
            JSONObject headline = video.optJSONObject("headline");
            if (headline != null) {
                JSONArray runs = headline.optJSONArray("runs");
                if (runs != null && runs.length() > 0) {
                    JsonUtils.safePut(videoDetails, "title", runs.getJSONObject(0).optString("text"));
                }
            }

            JsonUtils.safePut(videoDetails, "videoId", video.optString("videoId"));
            JsonUtils.safePut(videoDetails, "isWatched", video.optBoolean("isWatched"));
            JsonUtils.safePut(videoDetails, "trackingParams", video.optString("trackingParams"));

            JSONObject thumbnail = video.optJSONObject("thumbnail");
            if (thumbnail != null) {
                JSONArray thumbnails = thumbnail.optJSONArray("thumbnails");
                if (thumbnails != null && thumbnails.length() > 0) {
                    JsonUtils.safePut(videoDetails, "thumbnail",
                            thumbnails.getJSONObject(thumbnails.length() - 1).optString("url"));
                }
            }
            JSONObject channelThumbnail = video.optJSONObject("channelThumbnail");
            if (channelThumbnail != null) {
                JSONObject channelThumbnailWithLinkRenderer = channelThumbnail.optJSONObject("channelThumbnailWithLinkRenderer");
                JSONObject lastThumbnailObject = null;
                if (channelThumbnailWithLinkRenderer != null) {
                    lastThumbnailObject = channelThumbnailWithLinkRenderer.optJSONObject("thumbnail");
                }

                JSONArray thumbnails = null;
                if (lastThumbnailObject != null) {
                    thumbnails = lastThumbnailObject.optJSONArray("thumbnails");
                }
                if (thumbnails != null && thumbnails.length() > 0) {
                    JsonUtils.safePut(videoDetails, "channelThumbnail",
                            thumbnails.getJSONObject(0).optString("url"));
                }
            }

            JSONObject byline = video.optJSONObject("shortBylineText");
            if (byline != null) {
                JSONArray runs = byline.optJSONArray("runs");
                if (runs != null && runs.length() > 0) {
                    JsonUtils.safePut(videoDetails, "channel", runs.getJSONObject(0).optString("text"));
                }
            }

            JSONObject lengthText = video.optJSONObject("lengthText");
            if (lengthText != null) {
                JSONArray runs = lengthText.optJSONArray("runs");
                if (runs != null && runs.length() > 0) {
                    JsonUtils.safePut(videoDetails, "duration", runs.getJSONObject(0).optString("text"));
                }
            }

            JSONObject viewCount = video.optJSONObject("shortViewCountText");
            if (viewCount != null) {
                JSONArray runs = viewCount.optJSONArray("runs");
                if (runs != null && runs.length() > 0) {
                    JsonUtils.safePut(videoDetails, "views", runs.getJSONObject(0).optString("text"));
                }
            }

            JSONObject publishedTime = video.optJSONObject("publishedTimeText");
            if (publishedTime != null) {
                JSONArray runs = publishedTime.optJSONArray("runs");
                if (runs != null && runs.length() > 0) {
                    JsonUtils.safePut(videoDetails, "publishedTime", runs.getJSONObject(0).optString("text"));
                }
            }

        } catch (JSONException ignored) {
        }

        return videoDetails;
    }

    // -------------------------------------------------------------
    //  Extract Continuation Data
    // -------------------------------------------------------------
    public static JSONObject extractContinuationFromResponse(JSONObject response) {
        JSONObject continuationInfo = new JSONObject();
        try {
            // Get onResponseReceivedCommands array
            JSONArray commands = response.optJSONArray("onResponseReceivedCommands");
            // Loop through possible command objects
            for (int i = 0; i < commands.length(); i++) {
                JSONObject cmd = commands.optJSONObject(i);
                if (cmd == null) continue;

                JSONObject appendAction = cmd
                        .optJSONObject("appendContinuationItemsAction");
                if (appendAction == null) continue;

                JSONArray continuationItems = appendAction
                        .optJSONArray("continuationItems");
                if (continuationItems == null || continuationItems.length() == 0) continue;

                // Usually the first object holds itemSectionRenderer
                JSONObject firstItem = continuationItems.optJSONObject(1);
                if (firstItem == null) continue;

                JSONObject itemContinuationRenderer = firstItem
                        .optJSONObject("continuationItemRenderer");
                if (itemContinuationRenderer == null) continue;

                JSONObject continuationEndPoint = itemContinuationRenderer.optJSONObject("continuationEndpoint");

                JSONObject continuationCommand = continuationEndPoint.optJSONObject("continuationCommand");
                String continuationToken = continuationCommand.optString("token");


                continuationInfo.put("continuation", continuationToken);
                continuationInfo.put("clickTrackingParams", "");

                System.out.println("[extractContinuationFromResponse] Extracted continuation and clickTrackingParams successfully");
            }

        } catch (JSONException e){

        };
        return continuationInfo;
    }
    public static JSONArray extractReels(JSONObject responseJson) {
        JSONArray reelsArray = new JSONArray();
        if (responseJson == null) return reelsArray;

        try {
            JSONArray commands = responseJson.optJSONArray("onResponseReceivedCommands");
            if (commands == null || commands.length() == 0) return reelsArray;

            for (int i = 0; i < commands.length(); i++) {
                JSONObject cmd = commands.optJSONObject(i);
                if (cmd == null) continue;

                JSONObject appendAction = cmd.optJSONObject("appendContinuationItemsAction");
                if (appendAction == null) continue;

                JSONArray continuationItems = appendAction.optJSONArray("continuationItems");
                if (continuationItems == null || continuationItems.length() == 0) continue;

                for (int ci = 0; ci < continuationItems.length(); ci++) {
                    JSONObject section = continuationItems.optJSONObject(ci);
                    if (section == null) continue;

                    JSONObject itemSectionRenderer = section.optJSONObject("itemSectionRenderer");
                    if (itemSectionRenderer == null) continue;

                    JSONArray contents = itemSectionRenderer.optJSONArray("contents");
                    if (contents == null) continue;

                    // ✅ Loop through *all* possible reelShelfRenderer items
                    for (int j = 0; j < contents.length(); j++) {
                        JSONObject item = contents.optJSONObject(j);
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
                                if (reelDetails.length() > 0)
                                    reelsArray.put(reelDetails);
                            }
                        }
                    }
                }
            }

        } catch (Exception e) {
            e.printStackTrace();
        }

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

}
