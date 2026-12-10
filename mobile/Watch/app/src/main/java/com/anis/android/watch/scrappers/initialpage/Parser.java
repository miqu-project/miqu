package com.anis.android.watch.scrappers.initialpage;

import android.util.Log;

import com.anis.android.watch.scrappers.commonUtils.YouTubeFeedParser;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Parses decoded YouTube ytInitialData JSON into structured objects.
 */
public class Parser {

    private static final String TAG = "InitialPageParser";

    public static class ParsedFeed {
        public final JSONArray feedItems = new JSONArray();
        public final JSONArray videos = new JSONArray();
        public final JSONArray reels = new JSONArray();
    }

    public static ParsedFeed parseFeed(JSONObject ytInitialData) {
        ParsedFeed parsed = new ParsedFeed();
        if (ytInitialData == null) return parsed;

        try {
            JSONArray sections = getSectionContents(ytInitialData);
            if (sections == null) return parsed;

            for (int i = 0; i < sections.length(); i++) {
                JSONObject section = sections.optJSONObject(i);
                if (section == null) continue;

                JSONObject itemSection = section.optJSONObject("itemSectionRenderer");
                if (itemSection == null) continue;

                JSONArray items = itemSection.optJSONArray("contents");
                YouTubeFeedParser.parseSectionContents(
                        items,
                        parsed.feedItems,
                        parsed.videos,
                        parsed.reels
                );
            }
        } catch (Exception e) {
            Log.w(TAG, "Error parsing initial feed", e);
        }

        return parsed;
    }

    public static JSONArray extractVideos(JSONObject ytInitialData) {
        return parseFeed(ytInitialData).videos;
    }

    public static JSONArray extractReels(JSONObject ytInitialData) {
        return parseFeed(ytInitialData).reels;
    }

    public static JSONObject extractContinuation(JSONObject ytInitialData) {
        if (ytInitialData == null) return new JSONObject();

        try {
            JSONArray sections = getSectionContents(ytInitialData);
            return YouTubeFeedParser.extractContinuationFromItems(sections);
        } catch (Exception e) {
            Log.w(TAG, "Error extracting continuation", e);
            return new JSONObject();
        }
    }

    private static JSONArray getSectionContents(JSONObject ytInitialData) {
        JSONObject contents = ytInitialData.optJSONObject("contents");
        if (contents == null) return null;

        JSONObject sectionList = contents.optJSONObject("sectionListRenderer");
        if (sectionList == null) return null;

        return sectionList.optJSONArray("contents");
    }
}
