package com.anis.android.watch.home.model;

import java.util.List;

public abstract class FeedItem {

    // Horizontal carousel of reels
    public static class ReelsShelf extends FeedItem {
        public List<MediaItem> reels;
        public ReelsShelf(List<MediaItem> reels) {
            this.reels = reels;
        }
    }

    // Single vertical video card
    public static class VideoCard extends FeedItem {
        public MediaItem video;
        public VideoCard(MediaItem video) {
            this.video = video;
        }
    }
}
