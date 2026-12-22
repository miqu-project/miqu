package com.anis.android.watch.scrappers.dataapi;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.time.Instant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class YouTubeDataApiMapperTest {

    @Test
    public void formatIsoDuration_handlesHoursMinutesSeconds() {
        assertEquals("0:45", YouTubeDataApiMapper.formatIsoDuration("PT45S"));
        assertEquals("4:05", YouTubeDataApiMapper.formatIsoDuration("PT4M5S"));
        assertEquals("1:02:03", YouTubeDataApiMapper.formatIsoDuration("PT1H2M3S"));
        assertEquals("25:00:00", YouTubeDataApiMapper.formatIsoDuration("P1DT1H"));
        assertEquals("", YouTubeDataApiMapper.formatIsoDuration("invalid"));
    }

    @Test
    public void formatCompactCount_formatsSuffixesCleanly() {
        assertEquals("850", YouTubeDataApiMapper.formatCompactCount(850));
        assertEquals("1.5K", YouTubeDataApiMapper.formatCompactCount(1500));
        assertEquals("42K", YouTubeDataApiMapper.formatCompactCount(42300));
        assertEquals("1.2M", YouTubeDataApiMapper.formatCompactCount(1234567));
        assertEquals("2.4B", YouTubeDataApiMapper.formatCompactCount(2400000000L));
    }

    @Test
    public void mapSearchResponse_enrichesWithVideosAndChannels() throws Exception {
        long nowMs = Instant.parse("2026-12-21T15:00:00Z").toEpochMilli();

        JSONObject searchJson = new JSONObject("{"
                + "\"nextPageToken\":\"PAGE_2\","
                + "\"items\":[{"
                + "  \"id\":{\"videoId\":\"vid123\"},"
                + "  \"snippet\":{"
                + "    \"title\":\"Test Video\","
                + "    \"channelTitle\":\"My Channel\","
                + "    \"channelId\":\"ch1\","
                + "    \"publishedAt\":\"2026-12-19T15:00:00Z\","
                + "    \"thumbnails\":{\"high\":{\"url\":\"https://i.ytimg.com/vi/vid123/hqdefault.jpg\"}}"
                + "  }"
                + "}]"
                + "}");

        JSONObject videosJson = new JSONObject("{"
                + "\"items\":[{"
                + "  \"id\":\"vid123\","
                + "  \"contentDetails\":{\"duration\":\"PT12M34S\"},"
                + "  \"statistics\":{\"viewCount\":\"1234567\"}"
                + "}]"
                + "}");

        JSONObject channelsJson = new JSONObject("{"
                + "\"items\":[{"
                + "  \"id\":\"ch1\","
                + "  \"snippet\":{\"thumbnails\":{\"default\":{\"url\":\"https://yt3.ggpht.com/avatar.jpg\"}}}"
                + "}]"
                + "}");

        JSONObject result = YouTubeDataApiMapper.mapSearchResponse(searchJson, videosJson, channelsJson, nowMs);
        assertEquals("success", result.getString("status"));
        assertEquals("PAGE_2", result.getString("continuation"));
        assertEquals(1, result.getInt("video_count"));

        JSONArray feedItems = result.getJSONArray("feed_items");
        assertEquals(1, feedItems.length());
        JSONObject entry = feedItems.getJSONObject(0);
        assertEquals("video", entry.getString("type"));
        JSONObject data = entry.getJSONObject("data");
        assertEquals("vid123", data.getString("videoId"));
        assertEquals("Test Video", data.getString("title"));
        assertEquals("My Channel", data.getString("channel"));
        assertEquals("12:34", data.getString("duration"));
        assertEquals("1.2M views", data.getString("views"));
        assertEquals("2 days ago", data.getString("publishedTime"));
        assertEquals("https://yt3.ggpht.com/avatar.jpg", data.getString("channelThumbnail"));
    }

    @Test
    public void mapSingleVideoDetails_mapsDescriptionStatsAndTags() throws Exception {
        JSONObject videosJson = new JSONObject("{"
                + "\"items\":[{"
                + "  \"id\":\"abc999\","
                + "  \"snippet\":{"
                + "    \"title\":\"Deep Dive\","
                + "    \"description\":\"Full description\","
                + "    \"channelTitle\":\"Tech Channel\","
                + "    \"channelId\":\"ch9\","
                + "    \"publishedAt\":\"2026-12-01T10:00:00Z\","
                + "    \"tags\":[\"android\",\"java\"],"
                + "    \"categoryId\":\"28\""
                + "  },"
                + "  \"contentDetails\":{\"duration\":\"PT3M9S\"},"
                + "  \"statistics\":{\"viewCount\":\"5000\",\"likeCount\":\"250\"}"
                + "}]"
                + "}");

        JSONObject details = YouTubeDataApiMapper.mapSingleVideoDetails(videosJson, "abc999");
        assertEquals("abc999", details.getString("videoId"));
        assertEquals("Deep Dive", details.getString("title"));
        assertEquals("Full description", details.getString("description"));
        assertEquals("Tech Channel", details.getString("ownerChannelName"));
        assertEquals("https://www.youtube.com/channel/ch9", details.getString("ownerProfileUrl"));
        assertEquals("2026-12-01", details.getString("publishDate"));
        assertEquals("android,java", details.getString("keywords"));
        assertEquals("189", details.getString("lengthSeconds"));
        assertEquals("3:09", details.getString("displayDuration"));
        assertEquals("5000", details.getString("viewCount"));
        assertEquals("250", details.getString("likeCount"));
    }

    @Test
    public void extractErrorMessage_handlesQuotaAndInvalidKey() {
        String quota = "{\"error\":{\"errors\":[{\"reason\":\"quotaExceeded\"}],\"message\":\"quota\"}}";
        assertTrue(YouTubeDataApiMapper.extractErrorMessage(403, quota).toLowerCase().contains("quota"));

        String invalid = "{\"error\":{\"errors\":[{\"reason\":\"keyInvalid\"}],\"message\":\"bad\"}}";
        assertTrue(YouTubeDataApiMapper.extractErrorMessage(400, invalid).toLowerCase().contains("invalid"));
    }
}
