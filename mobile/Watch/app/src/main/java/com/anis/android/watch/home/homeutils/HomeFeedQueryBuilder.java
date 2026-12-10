package com.anis.android.watch.home.homeutils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * Builds a weighted random YouTube search seed from the user's local search and watch history
 * to populate the home feed on app launch.
 */
public final class HomeFeedQueryBuilder {

    private static final int MAX_HISTORY_ITEMS = 20;
    private static final int MAX_TITLE_KEYWORDS = 3;

    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "the", "and", "for", "with", "from", "this", "that", "your", "you", "are",
            "was", "were", "have", "has", "had", "not", "but", "what", "when", "where",
            "why", "how", "who", "which", "will", "can", "all", "out", "about", "into",
            "over", "just", "more", "new", "full", "official", "video", "videos", "hd",
            "4k", "shorts", "short", "part", "episode", "live"
    ));

    private static final class WeightedCandidate {
        final String query;
        final int weight;

        WeightedCandidate(String query, int weight) {
            this.query = query;
            this.weight = weight;
        }
    }

    private HomeFeedQueryBuilder() {
    }

    @Nullable
    public static String buildSeedQuery(@Nullable JSONArray searchHistory,
                                        @Nullable JSONArray watchHistory) {
        return buildSeedQuery(searchHistory, watchHistory, new Random());
    }

    @Nullable
    public static String buildSeedQuery(@Nullable JSONArray searchHistory,
                                        @Nullable JSONArray watchHistory,
                                        @NonNull Random random) {
        List<WeightedCandidate> candidates = new ArrayList<>();

        if (searchHistory != null) {
            int limit = Math.min(searchHistory.length(), MAX_HISTORY_ITEMS);
            for (int i = 0; i < limit; i++) {
                JSONObject entry = searchHistory.optJSONObject(i);
                if (entry == null) continue;
                String query = entry.optString("query", "").trim();
                if (!query.isEmpty()) {
                    candidates.add(new WeightedCandidate(query, Math.max(1, MAX_HISTORY_ITEMS - i)));
                }
            }
        }

        if (watchHistory != null) {
            int limit = Math.min(watchHistory.length(), MAX_HISTORY_ITEMS);
            for (int i = 0; i < limit; i++) {
                JSONObject entry = watchHistory.optJSONObject(i);
                if (entry == null) continue;
                String channelName = entry.optString("channelName", "").trim();
                String title = entry.optString("title", "").trim();
                String keywords = extractKeywords(title, MAX_TITLE_KEYWORDS);
                int weight = Math.max(1, MAX_HISTORY_ITEMS - i);

                if (!channelName.isEmpty() && !keywords.isEmpty()) {
                    candidates.add(new WeightedCandidate(channelName + " " + keywords, weight));
                    candidates.add(new WeightedCandidate(channelName, Math.max(1, weight / 2)));
                    candidates.add(new WeightedCandidate(keywords, Math.max(1, weight / 2)));
                } else if (!channelName.isEmpty()) {
                    candidates.add(new WeightedCandidate(channelName, weight));
                } else if (!keywords.isEmpty()) {
                    candidates.add(new WeightedCandidate(keywords, weight));
                }
            }
        }

        if (candidates.isEmpty()) {
            return null;
        }

        int totalWeight = 0;
        for (WeightedCandidate candidate : candidates) {
            totalWeight += candidate.weight;
        }

        int target = random.nextInt(totalWeight);
        for (WeightedCandidate candidate : candidates) {
            target -= candidate.weight;
            if (target < 0) {
                return candidate.query;
            }
        }

        return candidates.get(0).query;
    }

    static String extractKeywords(@Nullable String title, int maxWords) {
        if (title == null || title.trim().isEmpty() || maxWords <= 0) {
            return "";
        }
        String cleaned = title.replaceAll("[^\\p{L}\\p{Nd}\\s]", " ");
        String[] tokens = cleaned.trim().split("\\s+");
        StringBuilder result = new StringBuilder();
        int count = 0;
        for (String token : tokens) {
            if (token.length() < 3) continue;
            String lower = token.toLowerCase(Locale.US);
            if (STOP_WORDS.contains(lower)) continue;
            if (result.length() > 0) result.append(' ');
            result.append(token);
            count++;
            if (count >= maxWords) break;
        }
        return result.toString();
    }
}
