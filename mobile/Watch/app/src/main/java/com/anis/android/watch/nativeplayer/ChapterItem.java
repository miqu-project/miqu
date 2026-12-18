package com.anis.android.watch.nativeplayer;

/**
 * Represents a timestamped chapter extracted from a video description.
 */
public final class ChapterItem {

    public final long startMs;
    public final String title;
    public final String formattedTime;

    public ChapterItem(long startMs, String title, String formattedTime) {
        this.startMs = Math.max(0L, startMs);
        this.title = title != null ? title : "";
        this.formattedTime = formattedTime != null ? formattedTime : "";
    }
}
