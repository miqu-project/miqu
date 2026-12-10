package com.anis.android.watch.home.homeutils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class HomeFeedQueryBuilderTest {

    @Test
    public void returnsNullWhenBothHistoriesAreEmpty() {
        assertNull(HomeFeedQueryBuilder.buildSeedQuery(null, null, new Random(0)));
        assertNull(HomeFeedQueryBuilder.buildSeedQuery(new JSONArray(), new JSONArray(), new Random(0)));
    }

    @Test
    public void usesSearchHistoryWhenWatchHistoryIsEmpty() throws Exception {
        JSONArray searches = new JSONArray();
        searches.put(new JSONObject().put("query", "lofi beats"));

        String seed = HomeFeedQueryBuilder.buildSeedQuery(searches, new JSONArray(), new Random(0));
        assertEquals("lofi beats", seed);
    }

    @Test
    public void extractsMeaningfulKeywordsFromWatchHistory() throws Exception {
        JSONArray watches = new JSONArray();
        watches.put(new JSONObject()
                .put("channelName", "Quran Weekly")
                .put("title", "The Best Recitation of Surah Rahman | Official Video 4K"));

        String seed = HomeFeedQueryBuilder.buildSeedQuery(new JSONArray(), watches, new Random(1));
        assertNotNull(seed);
        assertTrue("Expected channel or filtered keywords in seed: " + seed,
                seed.contains("Quran Weekly") || seed.contains("Best Recitation Surah"));
    }

    @Test
    public void extractKeywordsFiltersStopWordsAndShortTokens() {
        String keywords = HomeFeedQueryBuilder.extractKeywords("The Top 10 AI Tools for 2026 - Official Video!", 3);
        assertEquals("Top Tools 2026", keywords);
    }
}
