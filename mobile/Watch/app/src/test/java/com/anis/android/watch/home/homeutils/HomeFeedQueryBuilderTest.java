package com.anis.android.watch.home.homeutils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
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

    @Test
    public void extractKeywordsDeduplicatesRepeatedWords() {
        String keywords = HomeFeedQueryBuilder.extractKeywords("Kotlin Kotlin Coroutines Guide Guide", 3);
        assertEquals("Kotlin Coroutines Guide", keywords);
    }

    @Test
    public void avoidsRecentlyUsedSeedsWhenAlternativesExist() throws Exception {
        JSONArray searches = new JSONArray();
        searches.put(new JSONObject().put("query", "lofi beats"));
        searches.put(new JSONObject().put("query", "android compose"));

        String seed = HomeFeedQueryBuilder.buildSeedQuery(
                searches,
                new JSONArray(),
                Collections.singletonList("lofi beats"),
                new Random(0));
        assertEquals("android compose", seed);
    }

    @Test
    public void fallsBackWhenAllSeedsWereRecentlyUsed() throws Exception {
        JSONArray searches = new JSONArray();
        searches.put(new JSONObject().put("query", "lofi beats"));
        searches.put(new JSONObject().put("query", "android compose"));

        String seed = HomeFeedQueryBuilder.buildSeedQuery(
                searches,
                new JSONArray(),
                Arrays.asList("lofi beats", "android compose"),
                new Random(0));
        assertNotNull(seed);
        assertTrue(seed.equals("lofi beats") || seed.equals("android compose"));
    }

    @Test
    public void favorsFreshTimestampedEntryOverStaleEntry() throws Exception {
        long now = 10_000_000_000L;
        long thirtyDaysAgo = now - (30L * 24L * 60L * 60L * 1000L);
        JSONArray searches = new JSONArray();
        searches.put(new JSONObject().put("query", "fresh topic").put("timestamp", now));
        searches.put(new JSONObject().put("query", "stale topic").put("timestamp", thirtyDaysAgo));

        int freshWins = 0;
        Random random = new Random(42);
        for (int i = 0; i < 200; i++) {
            String pick = HomeFeedQueryBuilder.buildSeedQuery(
                    searches, new JSONArray(), Collections.emptyList(), random, now);
            if ("fresh topic".equals(pick)) {
                freshWins++;
            }
        }
        assertTrue("Expected fresh topic to win majority of draws, got " + freshWins, freshWins > 120);
        assertNotEquals(0, freshWins);
    }
}
