package com.anis.android.watch.home.homeutils;

import com.anis.android.watch.home.model.FeedItem;
import com.anis.android.watch.home.model.MediaItem;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HomeFeedRankerTest {

    private static MediaItem video(String id, String channel) {
        MediaItem item = new MediaItem();
        item.id = id;
        item.channelName = channel;
        item.title = "Title " + id;
        return item;
    }

    @Test
    public void deduplicatesVideosAndReelsAcrossBatches() {
        Set<String> seenIds = new HashSet<>(Collections.singletonList("v1"));
        List<FeedItem> incoming = Arrays.asList(
                new FeedItem.VideoCard(video("v1", "ChA")),
                new FeedItem.VideoCard(video("v2", "ChB")),
                new FeedItem.VideoCard(video("v2", "ChB")),
                new FeedItem.ReelsShelf(Arrays.asList(video("r1", "ChC"), video("r1", "ChC")))
        );

        List<FeedItem> result = HomeFeedRanker.processBatch(
                incoming, seenIds, Collections.emptySet(), false);

        assertEquals(2, result.size());
        assertEquals("v2", ((FeedItem.VideoCard) result.get(0)).video.id);
        assertEquals(1, ((FeedItem.ReelsShelf) result.get(1)).reels.size());
        assertEquals("r1", ((FeedItem.ReelsShelf) result.get(1)).reels.get(0).id);
    }

    @Test
    public void demotesWatchedVideosBehindFreshOnesOnHomeFeed() {
        Set<String> seenIds = new HashSet<>();
        Set<String> watchedIds = new HashSet<>(Collections.singletonList("v1"));
        List<FeedItem> incoming = Arrays.asList(
                new FeedItem.VideoCard(video("v1", "ChA")),
                new FeedItem.VideoCard(video("v2", "ChB")),
                new FeedItem.VideoCard(video("v3", "ChC"))
        );

        List<FeedItem> result = HomeFeedRanker.processBatch(incoming, seenIds, watchedIds, true);

        assertEquals(3, result.size());
        assertEquals("v2", ((FeedItem.VideoCard) result.get(0)).video.id);
        assertEquals("v3", ((FeedItem.VideoCard) result.get(1)).video.id);
        assertEquals("v1", ((FeedItem.VideoCard) result.get(2)).video.id);
    }

    @Test
    public void interleavesChannelsToAvoidConsecutiveRepeats() {
        List<MediaItem> input = Arrays.asList(
                video("v1", "Alpha"),
                video("v2", "Alpha"),
                video("v3", "Alpha"),
                video("v4", "Beta"),
                video("v5", "Gamma")
        );

        List<MediaItem> ranked = HomeFeedRanker.diversifyByChannel(input);

        assertEquals(5, ranked.size());
        assertEquals("Alpha", ranked.get(0).channelName);
        assertEquals("Beta", ranked.get(1).channelName);
        assertEquals("Alpha", ranked.get(2).channelName);
        assertEquals("Gamma", ranked.get(3).channelName);
        assertEquals("Alpha", ranked.get(4).channelName);
    }

    @Test
    public void preservesReelsShelfPositionWhileRankingVideos() {
        Set<String> seenIds = new HashSet<>();
        Set<String> watchedIds = new HashSet<>(Collections.singletonList("v1"));
        List<FeedItem> incoming = Arrays.asList(
                new FeedItem.VideoCard(video("v1", "Alpha")),
                new FeedItem.ReelsShelf(Collections.singletonList(video("r1", "ShortCh"))),
                new FeedItem.VideoCard(video("v2", "Beta"))
        );

        List<FeedItem> result = HomeFeedRanker.processBatch(incoming, seenIds, watchedIds, true);

        assertEquals(3, result.size());
        assertTrue(result.get(0) instanceof FeedItem.VideoCard);
        assertEquals("v2", ((FeedItem.VideoCard) result.get(0)).video.id);
        assertTrue(result.get(1) instanceof FeedItem.ReelsShelf);
        assertTrue(result.get(2) instanceof FeedItem.VideoCard);
        assertEquals("v1", ((FeedItem.VideoCard) result.get(2)).video.id);
    }
}
