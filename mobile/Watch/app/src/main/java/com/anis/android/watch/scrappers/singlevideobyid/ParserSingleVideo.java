package com.anis.android.watch.scrappers.singlevideobyid;

import android.util.Log;

import com.anis.android.watch.scrappers.commonUtils.JsonUtils;
import com.anis.android.watch.scrappers.commonUtils.YouTubeFeedParser;

import org.json.JSONObject;

public class ParserSingleVideo {

    private static final String TAG = "ParserSingleVideo";

    public static JSONObject extractDetails(JSONObject videoDetails) {
        JSONObject result = new JSONObject();
        if (videoDetails == null) return result;

        try {
            JSONObject microformat = videoDetails.optJSONObject("microformat");
            JSONObject playerRenderer = microformat != null
                    ? microformat.optJSONObject("playerMicroformatRenderer")
                    : null;
            JSONObject coreDetails = videoDetails.optJSONObject("videoDetails");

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
            }

            if (coreDetails != null) {
                if (title.isEmpty()) title = coreDetails.optString("title", "");
                if (description.isEmpty()) description = coreDetails.optString("shortDescription", "");
                if (ownerChannelName.isEmpty()) ownerChannelName = coreDetails.optString("author", "");
                if (externalChannelId.isEmpty()) externalChannelId = coreDetails.optString("channelId", "");
                if (viewCount.isEmpty()) viewCount = coreDetails.optString("viewCount", "");
            }

            JSONObject streamingData = videoDetails.optJSONObject("streamingData");
            if (streamingData != null) {
                serverAbrStreamingUrl = streamingData.optString("serverAbrStreamingUrl", "");
            }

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
        } catch (Exception e) {
            Log.w(TAG, "Error parsing single video details", e);
        }

        return result;
    }
}
