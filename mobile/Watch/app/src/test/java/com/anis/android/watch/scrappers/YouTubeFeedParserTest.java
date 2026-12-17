package com.anis.android.watch.scrappers;

import com.anis.android.watch.scrappers.initialpage.GetInitialData;
import com.anis.android.watch.scrappers.initialpage.Parser;
import com.anis.android.watch.scrappers.nextpage.ParserForNextPage;
import com.anis.android.watch.scrappers.singlevideobyid.ParserSingleVideo;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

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

    @Test
    public void singleVideoParser_extractsFullPlayerPayloadMetadata() throws Exception {
        JSONObject payload = new JSONObject("{\n" +
                "  \"playabilityStatus\": {\n" +
                "    \"status\": \"OK\",\n" +
                "    \"playableInEmbed\": true\n" +
                "  },\n" +
                "  \"streamingData\": {\n" +
                "    \"expiresInSeconds\": \"21540\",\n" +
                "    \"dashManifestUrl\": \"https://manifest.example/dash.mpd\",\n" +
                "    \"hlsManifestUrl\": \"https://manifest.example/hls.m3u8\",\n" +
                "    \"serverAbrStreamingUrl\": \"https://abr.example/stream\",\n" +
                "    \"formats\": [\n" +
                "      {\"mimeType\": \"video/mp4; codecs=\\\"avc1.64001F, mp4a.40.2\\\"\", \"height\": 720, \"fps\": 30, \"qualityLabel\": \"720p\", \"bitrate\": 1200000, \"audioChannels\": 2, \"audioSampleRate\": \"44100\"}\n" +
                "    ],\n" +
                "    \"adaptiveFormats\": [\n" +
                "      {\"mimeType\": \"video/webm; codecs=\\\"vp09.02.51.10\\\"\", \"height\": 2160, \"fps\": 60, \"qualityLabel\": \"2160p60 HDR\", \"colorInfo\": {\"transferCharacteristics\": \"COLOR_TRANSFER_CHARACTERISTICS_SMPTE2084\"}},\n" +
                "      {\"mimeType\": \"audio/webm; codecs=\\\"opus\\\"\", \"bitrate\": 160000, \"audioChannels\": 2, \"audioSampleRate\": \"48000\"}\n" +
                "    ]\n" +
                "  },\n" +
                "  \"captions\": {\n" +
                "    \"playerCaptionsTracklistRenderer\": {\n" +
                "      \"captionTracks\": [\n" +
                "        {\"name\": {\"simpleText\": \"English\"}, \"languageCode\": \"en\"},\n" +
                "        {\"name\": {\"simpleText\": \"Spanish (auto-generated)\"}, \"languageCode\": \"es\", \"kind\": \"asr\"}\n" +
                "      ],\n" +
                "      \"translationLanguages\": [{\"languageCode\": \"fr\"}, {\"languageCode\": \"de\"}]\n" +
                "    }\n" +
                "  },\n" +
                "  \"videoDetails\": {\n" +
                "    \"videoId\": \"vid123\",\n" +
                "    \"title\": \"Full Player Video\",\n" +
                "    \"lengthSeconds\": \"305\",\n" +
                "    \"keywords\": [\"tech\", \"android\"],\n" +
                "    \"isLive\": false,\n" +
                "    \"isUpcoming\": false,\n" +
                "    \"isPrivate\": false,\n" +
                "    \"isCrawlable\": true,\n" +
                "    \"allowRatings\": true,\n" +
                "    \"thumbnail\": {\"thumbnails\": [{\"url\": \"https://i.ytimg.com/vi/vid123/hqdefault.jpg\", \"width\": 480, \"height\": 360}, {\"url\": \"https://i.ytimg.com/vi/vid123/maxresdefault.jpg\", \"width\": 1280, \"height\": 720}]}\n" +
                "  },\n" +
                "  \"microformat\": {\n" +
                "    \"playerMicroformatRenderer\": {\n" +
                "      \"category\": \"Science & Technology\",\n" +
                "      \"isShortsEligible\": true,\n" +
                "      \"hasYpcMetadata\": false,\n" +
                "      \"embed\": {\"iframeUrl\": \"https://www.youtube.com/embed/vid123\", \"width\": 1280, \"height\": 720},\n" +
                "      \"liveBroadcastDetails\": {\"isLiveNow\": false, \"startTimestamp\": \"2026-01-01T00:00:00Z\"}\n" +
                "    }\n" +
                "  },\n" +
                "  \"playerConfig\": {\n" +
                "    \"audioConfig\": {\"loudnessDb\": -2.4}\n" +
                "  },\n" +
                "  \"storyboards\": {\n" +
                "    \"playerStoryboardSpecRenderer\": {\"spec\": \"https://i.ytimg.com/sb/vid123/storyboard3_L$L/$N.jpg\"}\n" +
                "  },\n" +
                "  \"endscreen\": {\n" +
                "    \"endscreenRenderer\": {\n" +
                "      \"elements\": [\n" +
                "        {\"endscreenElementRenderer\": {\"title\": {\"simpleText\": \"Next Recommended Video\"}}}\n" +
                "      ]\n" +
                "    }\n" +
                "  }\n" +
                "}");

        JSONObject parsed = ParserSingleVideo.extractDetails(payload);
        assertEquals("vid123", parsed.getString("videoId"));
        assertEquals("https://i.ytimg.com/vi/vid123/maxresdefault.jpg", parsed.getString("thumbnailUrl"));
        assertEquals("OK", parsed.getString("playabilityStatus"));
        assertEquals("2160p60 HDR", parsed.getString("maxVideoQuality"));
        assertEquals(60, parsed.getInt("maxFps"));
        assertTrue(parsed.getBoolean("isHdr"));
        assertEquals("H.264, VP9", parsed.getString("videoCodecs"));
        assertEquals("AAC, Opus", parsed.getString("audioCodecs"));
        assertEquals(1200, parsed.getInt("maxAudioBitrateKbps"));
        assertEquals("44100", parsed.getString("audioSampleRate"));
        assertEquals(2, parsed.getInt("audioChannels"));
        assertEquals(3, parsed.getInt("formatCount"));
        assertTrue(parsed.getBoolean("hasDashManifest"));
        assertTrue(parsed.getBoolean("hasHlsManifest"));
        assertEquals("21540", parsed.getString("streamExpiresInSeconds"));
        assertEquals("English, Spanish (auto-generated)", parsed.getString("captionLanguages"));
        assertEquals(2, parsed.getInt("captionTrackCount"));
        assertTrue(parsed.getBoolean("hasManualCaptions"));
        assertTrue(parsed.getBoolean("hasAutoCaptions"));
        assertEquals(2, parsed.getInt("translationLanguagesCount"));
        assertTrue(parsed.getBoolean("isShortsEligible"));
        assertFalse(parsed.getBoolean("hasYpcMetadata"));
        assertEquals("https://www.youtube.com/embed/vid123", parsed.getString("embedUrl"));
        assertEquals(1280, parsed.getInt("embedWidth"));
        assertEquals(720, parsed.getInt("embedHeight"));
        assertEquals("2026-01-01T00:00:00Z", parsed.getString("liveStartTimestamp"));
        assertEquals("-2.4", parsed.getString("loudnessDb"));
        assertTrue(parsed.getBoolean("hasStoryboard"));
        assertEquals(1, parsed.getInt("endscreenCount"));
        assertEquals("Next Recommended Video", parsed.getString("endscreenTitles"));
    }
}
