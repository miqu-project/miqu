package com.anis.android.watch.scrappers;

import com.anis.android.watch.scrappers.initialpage.GetInitialData;
import com.anis.android.watch.scrappers.initialpage.Parser;
import com.anis.android.watch.scrappers.nextpage.ParserForNextPage;
import com.anis.android.watch.scrappers.singlevideobyid.ParserSingleVideo;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class YouTubeFeedParserTest {

    @Test
    public void initialParser_preservesInterleavedVideosAndShortsShelves_andHandlesMissingPublishedTime() throws Exception {
        JSONObject ytInitialData = new JSONObject("{\n" +
                "  \"contents\": {\n" +
                "    \"sectionListRenderer\": {\n" +
                "      \"contents\": [\n" +
                "        {\n" +
                "          \"itemSectionRenderer\": {\n" +
                "            \"contents\": [\n" +
                "              {\n" +
                "                \"videoWithContextRenderer\": {\n" +
                "                  \"videoId\": \"vid1\",\n" +
                "                  \"headline\": {\"runs\": [{\"text\": \"First Video\"}]},\n" +
                "                  \"shortBylineText\": {\"runs\": [{\"text\": \"Channel A\"}]},\n" +
                "                  \"shortViewCountText\": {\"runs\": [{\"text\": \"10K views\"}]},\n" +
                "                  \"lengthText\": {\"runs\": [{\"text\": \"5:00\"}]},\n" +
                "                  \"thumbnail\": {\"thumbnails\": [{\"url\": \"https://i.ytimg.com/1.jpg\"}]}\n" +
                "                }\n" +
                "              },\n" +
                "              {\n" +
                "                \"reelShelfRenderer\": {\n" +
                "                  \"items\": [\n" +
                "                    {\n" +
                "                      \"shortsLockupViewModel\": {\n" +
                "                        \"overlayMetadata\": {\n" +
                "                          \"primaryText\": {\"content\": \"Short One\"},\n" +
                "                          \"secondaryText\": {\"content\": \"1M views\"}\n" +
                "                        },\n" +
                "                        \"thumbnail\": {\"sources\": [{\"url\": \"https://i.ytimg.com/s1.jpg\"}]},\n" +
                "                        \"inlinePlayerData\": {\n" +
                "                          \"onVisible\": {\n" +
                "                            \"innertubeCommand\": {\n" +
                "                              \"watchEndpoint\": {\"videoId\": \"short1\"}\n" +
                "                            }\n" +
                "                          }\n" +
                "                        }\n" +
                "                      }\n" +
                "                    }\n" +
                "                  ]\n" +
                "                }\n" +
                "              },\n" +
                "              {\n" +
                "                \"videoWithContextRenderer\": {\n" +
                "                  \"videoId\": \"vid2\",\n" +
                "                  \"headline\": {\"runs\": [{\"text\": \"Second Video\"}]},\n" +
                "                  \"publishedTimeText\": {\"runs\": [{\"text\": \"2 days ago\"}]}\n" +
                "                }\n" +
                "              }\n" +
                "            ]\n" +
                "          }\n" +
                "        },\n" +
                "        {\n" +
                "          \"itemSectionRenderer\": {\"contents\": []}\n" +
                "        },\n" +
                "        {\n" +
                "          \"continuationItemRenderer\": {\n" +
                "            \"continuationEndpoint\": {\n" +
                "              \"clickTrackingParams\": \"ctp123\",\n" +
                "              \"continuationCommand\": {\"token\": \"tok_abc\"}\n" +
                "            }\n" +
                "          }\n" +
                "        }\n" +
                "      ]\n" +
                "    }\n" +
                "  }\n" +
                "}");

        Parser.ParsedFeed feed = Parser.parseFeed(ytInitialData);
        assertEquals(3, feed.feedItems.length());
        assertEquals("video", feed.feedItems.getJSONObject(0).getString("type"));
        assertEquals("vid1", feed.feedItems.getJSONObject(0).getJSONObject("data").getString("videoId"));

        assertEquals("reels_shelf", feed.feedItems.getJSONObject(1).getString("type"));
        JSONArray shelfReels = feed.feedItems.getJSONObject(1).getJSONArray("reels");
        assertEquals(1, shelfReels.length());
        assertEquals("short1", shelfReels.getJSONObject(0).getString("reelId"));

        assertEquals("video", feed.feedItems.getJSONObject(2).getString("type"));
        assertEquals("vid2", feed.feedItems.getJSONObject(2).getJSONObject("data").getString("videoId"));

        JSONObject continuation = Parser.extractContinuation(ytInitialData);
        assertEquals("tok_abc", continuation.getString("continuation"));
        assertEquals("ctp123", continuation.getString("clickTrackingParams"));
    }

    @Test
    public void nextPageParser_preservesOrder_andFindsContinuationAtAnyIndex() throws Exception {
        JSONObject nextPage = new JSONObject("{\n" +
                "  \"onResponseReceivedCommands\": [\n" +
                "    {\n" +
                "      \"appendContinuationItemsAction\": {\n" +
                "        \"continuationItems\": [\n" +
                "          {\n" +
                "            \"continuationItemRenderer\": {\n" +
                "              \"continuationEndpoint\": {\n" +
                "                \"continuationCommand\": {\"token\": \"next_tok\"}\n" +
                "              }\n" +
                "            }\n" +
                "          },\n" +
                "          {\n" +
                "            \"itemSectionRenderer\": {\n" +
                "              \"contents\": [\n" +
                "                {\n" +
                "                  \"reelShelfRenderer\": {\n" +
                "                    \"items\": [\n" +
                "                      {\n" +
                "                        \"shortsLockupViewModel\": {\n" +
                "                          \"onTap\": {\n" +
                "                            \"innertubeCommand\": {\n" +
                "                              \"reelWatchEndpoint\": {\"videoId\": \"short_next\"}\n" +
                "                            }\n" +
                "                          }\n" +
                "                        }\n" +
                "                      }\n" +
                "                    ]\n" +
                "                  }\n" +
                "                },\n" +
                "                {\n" +
                "                  \"videoWithContextRenderer\": {\n" +
                "                    \"videoId\": \"vid_next\",\n" +
                "                    \"headline\": {\"simpleText\": \"Next Video\"}\n" +
                "                  }\n" +
                "                }\n" +
                "              ]\n" +
                "            }\n" +
                "          }\n" +
                "        ]\n" +
                "      }\n" +
                "    }\n" +
                "  ]\n" +
                "}");

        ParserForNextPage.ParsedFeed feed = ParserForNextPage.parseFeed(nextPage);
        assertEquals(2, feed.feedItems.length());
        assertEquals("reels_shelf", feed.feedItems.getJSONObject(0).getString("type"));
        assertEquals("short_next", feed.feedItems.getJSONObject(0).getJSONArray("reels").getJSONObject(0).getString("reelId"));
        assertEquals("video", feed.feedItems.getJSONObject(1).getString("type"));
        assertEquals("Next Video", feed.feedItems.getJSONObject(1).getJSONObject("data").getString("title"));

        JSONObject continuation = ParserForNextPage.extractContinuationFromResponse(nextPage);
        assertEquals("next_tok", continuation.getString("continuation"));
    }

    @Test
    public void getInitialData_handlesEscapedQuotesAndLargePayloads() {
        StringBuilder large = new StringBuilder();
        large.append("<script>var ytInitialData = '{\"title\":\"Don\\'t stop\",\"pad\":\"");
        for (int i = 0; i < 300_000; i++) {
            large.append('a');
        }
        large.append("\"}';</script>");
        String extracted = GetInitialData.extractInitialData(large.toString());
        assertNotNull(extracted);
        assertEquals(300_032, extracted.length());
    }

    @Test
    public void getInitialData_directJsonHandlesEmbeddedSemicolonBrace() {
        String html = "<script>var ytInitialData = {\"text\":\"a};b\",\"ok\":true};</script>";
        String extracted = GetInitialData.extractInitialData(html);
        assertNotNull(extracted);
        assertEquals("{\"text\":\"a};b\",\"ok\":true}", extracted);
    }

    @Test
    public void initialParser_parsesLiveGridShelfViewModelStructure() throws Exception {
        JSONObject ytInitialData = new JSONObject("{\n" +
                "  \"contents\": {\n" +
                "    \"sectionListRenderer\": {\n" +
                "      \"contents\": [\n" +
                "        {\n" +
                "          \"itemSectionRenderer\": {\n" +
                "            \"contents\": [\n" +
                "              {\n" +
                "                \"gridShelfViewModel\": {\n" +
                "                  \"contents\": [\n" +
                "                    {\n" +
                "                      \"shortsLockupViewModel\": {\n" +
                "                        \"overlayMetadata\": {\n" +
                "                          \"primaryText\": {\"content\": \"#music\"},\n" +
                "                          \"secondRow\": {\"metadataParts\": [{\"text\": {\"content\": \"268K views\"}}]}\n" +
                "                        },\n" +
                "                        \"thumbnailViewModel\": {\n" +
                "                          \"thumbnailViewModel\": {\n" +
                "                            \"image\": {\"sources\": [{\"url\": \"https://i.ytimg.com/vi/aq9bSXJ7JEA/oar2.jpg\"}]}\n" +
                "                          }\n" +
                "                        },\n" +
                "                        \"onTap\": {\n" +
                "                          \"innertubeCommand\": {\n" +
                "                            \"reelWatchEndpoint\": {\"videoId\": \"aq9bSXJ7JEA\"}\n" +
                "                          }\n" +
                "                        }\n" +
                "                      }\n" +
                "                    }\n" +
                "                  ]\n" +
                "                }\n" +
                "              }\n" +
                "            ]\n" +
                "          }\n" +
                "        }\n" +
                "      ]\n" +
                "    }\n" +
                "  }\n" +
                "}");

        Parser.ParsedFeed feed = Parser.parseFeed(ytInitialData);
        assertEquals(1, feed.feedItems.length());
        assertEquals("reels_shelf", feed.feedItems.getJSONObject(0).getString("type"));
        JSONObject reel = feed.feedItems.getJSONObject(0).getJSONArray("reels").getJSONObject(0);
        assertEquals("aq9bSXJ7JEA", reel.getString("reelId"));
        assertEquals("#music", reel.getString("primaryText"));
        assertEquals("268K views", reel.getString("secondaryText"));
        assertEquals("https://i.ytimg.com/vi/aq9bSXJ7JEA/oar2.jpg", reel.getString("thumbnail"));
    }

    @Test
    public void singleVideoParser_fallsBackToVideoDetails_andHandlesSimpleText() throws Exception {
        JSONObject payload = new JSONObject("{\n" +
                "  \"microformat\": {\n" +
                "    \"playerMicroformatRenderer\": {\n" +
                "      \"title\": {\"simpleText\": \"Simple Title\"},\n" +
                "      \"description\": {\"runs\": [{\"text\": \"Line 1 \"}, {\"text\": \"Line 2\"}]}\n" +
                "    }\n" +
                "  },\n" +
                "  \"videoDetails\": {\n" +
                "    \"author\": \"Fallback Author\",\n" +
                "    \"viewCount\": \"999\"\n" +
                "  }\n" +
                "}");

        JSONObject parsed = ParserSingleVideo.extractDetails(payload);
        assertEquals("Simple Title", parsed.getString("title"));
        assertEquals("Line 1 Line 2", parsed.getString("description"));
        assertEquals("Fallback Author", parsed.getString("ownerChannelName"));
        assertEquals("999", parsed.getString("viewCount"));
    }
}
