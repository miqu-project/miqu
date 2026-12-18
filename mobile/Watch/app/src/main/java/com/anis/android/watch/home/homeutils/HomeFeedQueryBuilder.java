package com.anis.android.watch.home.homeutils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Builds a weighted, diverse YouTube search seed from the user's local search and watch history
 * to populate the home feed without extra network requests.
 *
 * Improvements over naive uniform/linear sampling:
 * - Aggregates duplicate topics/queries using sub-linear frequency boosting (sqrt) so a single
 *   repetitive search or binge-watch does not starve other interests.
 * - Combines positional decay with timestamp half-life decay when timestamps are available.
 * - Balances search intent and watch history explicitly instead of over-weighting watch history.
 * - Avoids recently used seed queries so pull-to-refresh surfaces fresh topics.
 */
public final class HomeFeedQueryBuilder {

    private static final int MAX_HISTORY_ITEMS = 30;
    private static final int MAX_TITLE_KEYWORDS = 3;
    private static final double RECENCY_HALF_LIFE_MS = 3.0 * 24.0 * 60.0 * 60.0 * 1000.0; // 3 days
    private static final double SEARCH_SOURCE_MULTIPLIER = 1.15;
    private static final double WATCH_CHANNEL_MULTIPLIER = 0.85;
    private static final double WATCH_KEYWORD_MULTIPLIER = 0.90;
    private static final double WATCH_COMBO_MULTIPLIER = 0.55;

    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "the", "and", "for", "with", "from", "this", "that", "your", "you", "are",
            "was", "were", "have", "has", "had", "not", "but", "what", "when", "where",
            "why", "how", "who", "which", "will", "can", "all", "out", "about", "into",
            "over", "just", "more", "new", "full", "official", "video", "videos", "hd",
            "4k", "shorts", "short", "part", "episode", "live", "feat", "ft", "vs",
            "audio", "lyric", "lyrics", "music", "trailer", "teaser", "clip", "clips"
    ));

    private static final class CandidateStats {
        final String displayQuery;
        double score;
        int count;

        CandidateStats(String displayQuery, double initialScore) {
            this.displayQuery = displayQuery;
            this.score = initialScore;
            this.count = 1;
        }

        void add(double additionalScore) {
            this.count += 1;
            this.score += additionalScore;
        }

        double effectiveWeight() {
            // Sub-linear boost so repeated items stay favored without monopolizing the feed
            return score / Math.sqrt(count);
        }
    }

    private HomeFeedQueryBuilder() {
    }

    @Nullable
    public static String buildSeedQuery(@Nullable JSONArray searchHistory,
                                        @Nullable JSONArray watchHistory) {
        return buildSeedQuery(searchHistory, watchHistory, Collections.emptyList(), new Random(), System.currentTimeMillis());
    }

    @Nullable
    public static String buildSeedQuery(@Nullable JSONArray searchHistory,
                                        @Nullable JSONArray watchHistory,
                                        @NonNull Random random) {
        return buildSeedQuery(searchHistory, watchHistory, Collections.emptyList(), random, System.currentTimeMillis());
    }

    @Nullable
    public static String buildSeedQuery(@Nullable JSONArray searchHistory,
                                        @Nullable JSONArray watchHistory,
                                        @Nullable Collection<String> recentSeeds,
                                        @NonNull Random random) {
        return buildSeedQuery(searchHistory, watchHistory, recentSeeds, random, System.currentTimeMillis());
    }

    @Nullable
    public static String buildSeedQuery(@Nullable JSONArray searchHistory,
                                        @Nullable JSONArray watchHistory,
                                        @Nullable Collection<String> recentSeeds,
                                        @NonNull Random random,
                                        long nowMs) {
        Map<String, CandidateStats> candidateMap = new LinkedHashMap<>();
        Map<String, Integer> channelCounts = new HashMap<>();

        if (searchHistory != null) {
            int limit = Math.min(searchHistory.length(), MAX_HISTORY_ITEMS);
            for (int i = 0; i < limit; i++) {
                JSONObject entry = searchHistory.optJSONObject(i);
                if (entry == null) continue;
                String query = normalizeSpaces(entry.optString("query", ""));
                if (query.isEmpty()) continue;
                double recency = computeRecencyWeight(i, limit, entry.optLong("timestamp", 0L), nowMs);
                addCandidate(candidateMap, query, recency * SEARCH_SOURCE_MULTIPLIER);
            }
        }

        if (watchHistory != null) {
            int limit = Math.min(watchHistory.length(), MAX_HISTORY_ITEMS);
            for (int i = 0; i < limit; i++) {
                JSONObject entry = watchHistory.optJSONObject(i);
                if (entry == null) continue;
                String channelName = normalizeSpaces(entry.optString("channelName", ""));
                String title = normalizeSpaces(entry.optString("title", ""));
                String keywords = extractKeywords(title, MAX_TITLE_KEYWORDS);
                double recency = computeRecencyWeight(i, limit, entry.optLong("timestamp", 0L), nowMs);

                if (!channelName.isEmpty()) {
                    String channelKey = normalizeKey(channelName);
                    int seenCount = channelCounts.getOrDefault(channelKey, 0);
                    channelCounts.put(channelKey, seenCount + 1);
                    // Dampen channels watched many times in a row so variety stays high
                    double channelDampening = 1.0 / (1.0 + 0.35 * seenCount);
                    addCandidate(candidateMap, channelName, recency * WATCH_CHANNEL_MULTIPLIER * channelDampening);
                }

                if (!keywords.isEmpty()) {
                    addCandidate(candidateMap, keywords, recency * WATCH_KEYWORD_MULTIPLIER);
                }

                if (!channelName.isEmpty() && !keywords.isEmpty()) {
                    // Lower weight than standalone topic/channel so we don't just re-surface the exact watched video
                    addCandidate(candidateMap, channelName + " " + keywords, recency * WATCH_COMBO_MULTIPLIER);
                }
            }
        }

        if (candidateMap.isEmpty()) {
            return null;
        }

        Set<String> excludedKeys = new HashSet<>();
        if (recentSeeds != null) {
            for (String seed : recentSeeds) {
                String key = normalizeKey(seed);
                if (!key.isEmpty()) {
                    excludedKeys.add(key);
                }
            }
        }

        List<CandidateStats> pool = new ArrayList<>();
        for (Map.Entry<String, CandidateStats> entry : candidateMap.entrySet()) {
            if (!excludedKeys.contains(entry.getKey())) {
                pool.add(entry.getValue());
            }
        }

        // Fall back to full candidate set if every topic was used recently
        if (pool.isEmpty()) {
            pool.addAll(candidateMap.values());
        }

        double totalWeight = 0.0;
        for (CandidateStats candidate : pool) {
            totalWeight += Math.max(0.01, candidate.effectiveWeight());
        }

        double target = random.nextDouble() * totalWeight;
        for (CandidateStats candidate : pool) {
            target -= Math.max(0.01, candidate.effectiveWeight());
            if (target < 0) {
                return candidate.displayQuery;
            }
        }

        return pool.get(0).displayQuery;
    }

    private static void addCandidate(Map<String, CandidateStats> map, String query, double score) {
        String key = normalizeKey(query);
        if (key.isEmpty() || score <= 0.0) return;
        CandidateStats existing = map.get(key);
        if (existing == null) {
            map.put(key, new CandidateStats(query, score));
        } else {
            existing.add(score);
        }
    }

    private static double computeRecencyWeight(int index, int limit, long timestampMs, long nowMs) {
        double positionalDecay = Math.max(1.0, limit - index) / (double) Math.max(1, limit);
        if (timestampMs > 0L && nowMs > timestampMs) {
            double ageMs = nowMs - timestampMs;
            double timeDecay = Math.pow(0.5, ageMs / RECENCY_HALF_LIFE_MS);
            return 0.55 * positionalDecay + 0.45 * Math.max(0.1, timeDecay);
        }
        return positionalDecay;
    }

    private static String normalizeSpaces(@Nullable String raw) {
        if (raw == null) return "";
        return raw.trim().replaceAll("\\s+", " ");
    }

    private static String normalizeKey(@Nullable String raw) {
        return normalizeSpaces(raw).toLowerCase(Locale.US);
    }

    static String extractKeywords(@Nullable String title, int maxWords) {
        if (title == null || title.trim().isEmpty() || maxWords <= 0) {
            return "";
        }
        String cleaned = title.replaceAll("[^\\p{L}\\p{Nd}\\s]", " ");
        String[] tokens = cleaned.trim().split("\\s+");
        StringBuilder result = new StringBuilder();
        Set<String> seen = new HashSet<>();
        int count = 0;
        for (String token : tokens) {
            if (token.length() < 3) continue;
            String lower = token.toLowerCase(Locale.US);
            if (STOP_WORDS.contains(lower)) continue;
            if (!seen.add(lower)) continue;
            if (result.length() > 0) result.append(' ');
            result.append(token);
            count++;
            if (count >= maxWords) break;
        }
        return result.toString();
    }
}
