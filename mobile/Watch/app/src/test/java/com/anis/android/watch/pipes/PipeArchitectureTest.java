package com.anis.android.watch.pipes;

import com.anis.android.watch.home.model.MediaItem;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class PipeArchitectureTest {

    @Test
    public void pipeMode_resolvesAllKnownValuesAndFallsBackToGoodCitizen() {
        assertEquals(PipeMode.GOOD_CITIZEN, PipeMode.fromPrefValue(null));
        assertEquals(PipeMode.GOOD_CITIZEN, PipeMode.fromPrefValue(""));
        assertEquals(PipeMode.GOOD_CITIZEN, PipeMode.fromPrefValue("unknown_value"));
        assertEquals(PipeMode.GOOD_CITIZEN, PipeMode.fromPrefValue("good_citizen"));
        assertEquals(PipeMode.MODERATE_IFRAME, PipeMode.fromPrefValue("manual_scrap_iframe"));
        assertEquals(PipeMode.NERDY_EXOPLAYER, PipeMode.fromPrefValue("manual_scrap_exoplayer"));

        assertFalse(PipeMode.GOOD_CITIZEN.usesNativePlayer());
        assertFalse(PipeMode.MODERATE_IFRAME.usesNativePlayer());
        assertTrue(PipeMode.NERDY_EXOPLAYER.usesNativePlayer());
    }

    @Test
    public void pipeRegistry_returnsModularImplementationPerMode() {
        assertEquals(PipeMode.GOOD_CITIZEN, PipeRegistry.getPipe((android.content.SharedPreferences) null).getMode());
        assertSame(PipeMode.GOOD_CITIZEN, PipeRegistry.getPipe(PipeMode.GOOD_CITIZEN).getMode());
        assertSame(PipeMode.MODERATE_IFRAME, PipeRegistry.getPipe(PipeMode.MODERATE_IFRAME).getMode());
        assertSame(PipeMode.NERDY_EXOPLAYER, PipeRegistry.getPipe(PipeMode.NERDY_EXOPLAYER).getMode());
        assertTrue(PipeRegistry.getPipe(PipeMode.GOOD_CITIZEN) instanceof GoodCitizenPipe);
        assertTrue(PipeRegistry.getPipe(PipeMode.MODERATE_IFRAME) instanceof ModerateIframePipe);
        assertTrue(PipeRegistry.getPipe(PipeMode.NERDY_EXOPLAYER) instanceof NerdyExoPlayerPipe);
    }

    @Test
    public void pipeMetadataHelper_buildsFromMediaItemAndMergesWithoutClobbering() throws Exception {
        MediaItem item = new MediaItem();
        item.id = "abc123XYZ";
        item.title = "Feed Title";
        item.channelName = "Creator";
        item.views = "1.4M views";
        item.publishedTime = "3 days ago";
        item.duration = "12:34";
        item.thumbnailUrl = "https://i.ytimg.com/vi/abc123XYZ/hqdefault.jpg";

        JSONObject seeded = PipeMetadataHelper.fromMediaItem(item.id, item);
        assertEquals("abc123XYZ", seeded.getString("videoId"));
        assertEquals("https://www.youtube.com/watch?v=abc123XYZ", seeded.getString("canonicalUrl"));
        assertEquals("Feed Title", seeded.getString("title"));
        assertEquals("Creator", seeded.getString("ownerChannelName"));
        assertEquals("1.4M", seeded.getString("viewCount"));
        assertEquals("3 days ago", seeded.getString("publishDate"));
        assertEquals("12:34", seeded.getString("displayDuration"));

        JSONObject nextFetched = new JSONObject();
        nextFetched.put("title", "Full Title");
        nextFetched.put("description", "Full description body");
        nextFetched.put("likeCount", "45K");
        nextFetched.put("ownerChannelName", ""); // should NOT clobber "Creator"
        nextFetched.put("lengthSeconds", "");

        JSONObject merged = PipeMetadataHelper.mergePreferringPrimary(nextFetched, seeded);
        assertEquals("Full Title", merged.getString("title"));
        assertEquals("Full description body", merged.getString("description"));
        assertEquals("45K", merged.getString("likeCount"));
        assertEquals("Creator", merged.getString("ownerChannelName"));
        assertEquals("12:34", merged.getString("displayDuration"));
        assertEquals("1.4M", merged.getString("viewCount"));
    }

    @Test
    public void pipeMetadataHelper_validatesUsableLikesCorrectly() throws Exception {
        assertFalse(PipeMetadataHelper.hasUsableLikes(null));
        assertFalse(PipeMetadataHelper.hasUsableLikes(new JSONObject()));
        assertFalse(PipeMetadataHelper.hasUsableLikes(new JSONObject("{\"likeCount\":\"\"}")));
        assertFalse(PipeMetadataHelper.hasUsableLikes(new JSONObject("{\"likeCount\":\"0\"}")));
        assertFalse(PipeMetadataHelper.hasUsableLikes(new JSONObject("{\"likeCount\":\"Like\"}")));
        assertTrue(PipeMetadataHelper.hasUsableLikes(new JSONObject("{\"likeCount\":\"42\"}")));
        assertTrue(PipeMetadataHelper.hasUsableLikes(new JSONObject("{\"likeCount\":\"18K\"}")));
    }
}
