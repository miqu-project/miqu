package com.anis.android.watch.home.homeutils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.home.model.FeedItem;
import com.anis.android.watch.home.model.MediaItem;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure local post-processor for the Watch home feed (zero extra network calls).
 *
 * Applies:
 * 1. Deduplication across both the incoming batch and already-displayed feed items.
 * 2. Watched-video demotion on the home feed so fresh videos surface before re-runs.
 * 3. Soft channel-diversity interleaving to avoid back-to-back cards from the same channel.
 */
public final class HomeFeedRanker {

    private HomeFeedRanker() {
    }

    @NonNull
    public static Set<String> extractWatchedVideoIds(@Nullable JSONArray watchHistory, int maxEntries) {
        Set<String> watchedIds = new HashSet<>();
        if (watchHistory == null || maxEntries <= 0) {
            return watchedIds;
        }
        int limit = Math.min(watchHistory.length(), maxEntries);
        for (int i = 0; i < limit; i++) {
            JSONObject entry = watchHistory.optJSONObject(i);
            if (entry == null) continue;
            String videoId = entry.optString("videoId", "").trim();
            if (!videoId.isEmpty()) {
                watchedIds.add(videoId);
            }
        }
        return watchedIds;
    }

    @NonNull
    public static Set<String> collectFeedIds(@Nullable List<FeedItem> items) {
        Set<String> ids = new HashSet<>();
        if (items == null) {
            return ids;
        }
        for (FeedItem item : items) {
            if (item instanceof FeedItem.VideoCard) {
                MediaItem video = ((FeedItem.VideoCard) item).video;
                if (video != null && video.id != null && !video.id.trim().isEmpty()) {
                    ids.add(video.id.trim());
                }
            } else if (item instanceof FeedItem.ReelsShelf) {
                List<MediaItem> reels = ((FeedItem.ReelsShelf) item).reels;
                if (reels == null) continue;
                for (MediaItem reel : reels) {
                    if (reel != null && reel.id != null && !reel.id.trim().isEmpty()) {
                        ids.add(reel.id.trim());
                    }
                }
            }
        }
        return ids;
    }

    /**
     * Deduplicates incoming items against {@code seenIds} (mutating {@code seenIds} with newly
     * accepted IDs). When {@code applyHomeRanking} is true, demotes already-watched videos
     * behind fresh ones and applies soft channel interleaving while preserving reels shelf slots.
     */
    @NonNull
    public static List<FeedItem> processBatch(@NonNull List<FeedItem> incoming,
                                              @NonNull Set<String> seenIds,
                                              @NonNull Set<String> watchedVideoIds,
                                              boolean applyHomeRanking) {
        if (incoming.isEmpty()) {
            return new ArrayList<>();
        }

        // First pass: deduplicate videos & reels while remembering shelf positions
        List<FeedItem> deduped = new ArrayList<>(incoming.size());
        List<MediaItem> unwatchedVideos = new ArrayList<>();
        List<MediaItem> watchedVideos = new ArrayList<>();

        for (FeedItem item : incoming) {
            if (item instanceof FeedItem.ReelsShelf) {
                List<MediaItem> originalReels = ((FeedItem.ReelsShelf) item).reels;
                if (originalReels == null || originalReels.isEmpty()) continue;
                List<MediaItem> uniqueReels = new ArrayList<>(originalReels.size());
                for (MediaItem reel : originalReels) {
                    if (reel == null) continue;
                    String id = safeTrim(reel.id);
                    if (!id.isEmpty() && !seenIds.add(id)) {
                        continue;
                    }
                    uniqueReels.add(reel);
                }
                if (!uniqueReels.isEmpty()) {
                    deduped.add(new FeedItem.ReelsShelf(uniqueReels));
                }
            } else if (item instanceof FeedItem.VideoCard) {
                MediaItem video = ((FeedItem.VideoCard) item).video;
                if (video == null) continue;
                String id = safeTrim(video.id);
                if (!id.isEmpty() && !seenIds.add(id)) {
                    continue;
                }
                if (applyHomeRanking) {
                    if (!id.isEmpty() && watchedVideoIds.contains(id)) {
                        watchedVideos.add(video);
                    } else {
                        unwatchedVideos.add(video);
                    }
                }
                deduped.add(item);
            }
        }

        if (!applyHomeRanking) {
            return deduped;
        }

        List<MediaItem> rankedVideos = new ArrayList<>(unwatchedVideos.size() + watchedVideos.size());
        rankedVideos.addAll(diversifyByChannel(unwatchedVideos));
        rankedVideos.addAll(diversifyByChannel(watchedVideos));

        // Re-inject ranked videos into the video slots while keeping ReelsShelf positions intact
        List<FeedItem> result = new ArrayList<>(deduped.size());
        int videoIndex = 0;
        for (FeedItem item : deduped) {
            if (item instanceof FeedItem.ReelsShelf) {
                result.add(item);
            } else if (videoIndex < rankedVideos.size()) {
                result.add(new FeedItem.VideoCard(rankedVideos.get(videoIndex++)));
            }
        }
        return result;
    }

    /**
     * Soft greedy interleaving so two consecutive video cards avoid sharing the same channel
     * whenever another channel is available in the remaining queue.
     */
    @NonNull
    static List<MediaItem> diversifyByChannel(@NonNull List<MediaItem> videos) {
        if (videos.size() <= 2) {
            return new ArrayList<>(videos);
        }

        LinkedList<MediaItem> queue = new LinkedList<>(videos);
        List<MediaItem> result = new ArrayList<>(videos.size());
        String lastChannel = "";

        while (!queue.isEmpty()) {
            int chosenIndex = 0;
            if (!lastChannel.isEmpty()) {
                for (int i = 0; i < queue.size(); i++) {
                    String candidateChannel = normalizeChannel(queue.get(i).channelName);
                    if (candidateChannel.isEmpty() || !candidateChannel.equals(lastChannel)) {
                        chosenIndex = i;
                        break;
                    }
                }
            }
            MediaItem chosen = queue.remove(chosenIndex);
            result.add(chosen);
            lastChannel = normalizeChannel(chosen.channelName);
        }

        return result;
    }

    private static String normalizeChannel(@Nullable String channelName) {
        return safeTrim(channelName).toLowerCase(Locale.US);
    }

    private static String safeTrim(@Nullable String value) {
        return value == null ? "" : value.trim();
    }
}
