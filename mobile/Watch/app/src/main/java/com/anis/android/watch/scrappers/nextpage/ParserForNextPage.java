package com.anis.android.watch.scrappers.nextpage;

import android.util.Log;

import com.anis.android.watch.scrappers.commonUtils.YouTubeFeedParser;

import org.json.JSONArray;
import org.json.JSONObject;

public class ParserForNextPage {

    private static final String TAG = "ParserForNextPage";

    public static class ParsedFeed {
        public final JSONArray feedItems = new JSONArray();
        public final JSONArray videos = new JSONArray();
        public final JSONArray reels = new JSONArray();
    }

    public static ParsedFeed parseFeed(JSONObject response) {
        ParsedFeed parsed = new ParsedFeed();
        if (response == null) return parsed;

        try {
            JSONArray commands = response.optJSONArray("onResponseReceivedCommands");
            if (commands == null || commands.length() == 0) return parsed;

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
                    YouTubeFeedParser.parseSectionContents(
                            contents,
                            parsed.feedItems,
                            parsed.videos,
                            parsed.reels
                    );
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Error parsing next-page feed", e);
        }

        return parsed;
    }

    public static JSONArray extractVideoArray(JSONObject response) {
        return parseFeed(response).videos;
    }

    public static JSONArray extractReels(JSONObject responseJson) {
        return parseFeed(responseJson).reels;
    }

    public static JSONObject extractContinuationFromResponse(JSONObject response) {
        JSONObject continuationInfo = new JSONObject();
        if (response == null) return continuationInfo;

        try {
            JSONArray commands = response.optJSONArray("onResponseReceivedCommands");
            if (commands == null) return continuationInfo;

            for (int i = 0; i < commands.length(); i++) {
                JSONObject cmd = commands.optJSONObject(i);
                if (cmd == null) continue;

                JSONObject appendAction = cmd.optJSONObject("appendContinuationItemsAction");
                if (appendAction == null) continue;

                JSONArray continuationItems = appendAction.optJSONArray("continuationItems");
                JSONObject found = YouTubeFeedParser.extractContinuationFromItems(continuationItems);
                if (found.has("continuation")) {
                    return found;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Error extracting next-page continuation", e);
        }
        return continuationInfo;
    }
}
