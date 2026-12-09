package com.anis.android.watch.scrappers.singlevideobyid;

import org.json.JSONObject;

public class ParserSingleVideo {
    public static JSONObject extractDetails(JSONObject videoDetails) {
        JSONObject result = new JSONObject();

        try {
            JSONObject microformat = videoDetails.optJSONObject("microformat");
            JSONObject playerRenderer = null;
            if (microformat != null) {
                playerRenderer = microformat.optJSONObject("playerMicroformatRenderer");
            }

            String title = null;
            String description = null;
            String ownerProfileUrl = null;
            String externalChannelId = null;
            String viewCount = "";
            String likeCount = "";
            String publishDate = "";
            String uploadDate = "";
            String category = "";
            String ownerChannelName = "";
            String canonicalUrl = "";
            String serverAbrStreamingUrl = null;

            if (playerRenderer != null) {
                // Extract title
                JSONObject titleObj = playerRenderer.optJSONObject("title");
                if (titleObj != null && titleObj.has("runs")) {
                    title = titleObj.getJSONArray("runs")
                            .getJSONObject(0)
                            .optString("text", "");
                }

                // Extract description
                JSONObject descObj = playerRenderer.optJSONObject("description");
                if (descObj != null && descObj.has("runs")) {
                    description = descObj.getJSONArray("runs")
                            .getJSONObject(0)
                            .optString("text", "");
                }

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

            // Extract streaming data
            JSONObject streamingData = videoDetails.optJSONObject("streamingData");
            if (streamingData != null) {
                serverAbrStreamingUrl = streamingData.optString("serverAbrStreamingUrl", "");
            }

            // Put all extracted fields into the result JSON
            result.put("title", title);
            result.put("description", description);
            result.put("ownerProfileUrl", ownerProfileUrl);
            result.put("externalChannelId", externalChannelId);
            result.put("viewCount", viewCount);
            result.put("likeCount", likeCount);
            result.put("publishDate", publishDate);
            result.put("uploadDate", uploadDate);
            result.put("category", category);
            result.put("ownerChannelName", ownerChannelName);
            result.put("canonicalUrl",canonicalUrl);
            result.put("serverAbrStreamingUrl", serverAbrStreamingUrl);

        } catch (Exception e) {
            e.printStackTrace();
        }

        return result;
    }
}
