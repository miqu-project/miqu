package com.anis.android.watch.nativeplayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses YouTube-style timestamped chapters from video descriptions without any extra network calls.
 */
public final class ChapterParser {

    private static final Pattern LINE_TIMESTAMP_PATTERN = Pattern.compile(
            "^(?:[•\\-*–—|\\[\\(]\\s*)?((?:\\d{1,2}:)?\\d{1,2}:\\d{2})(?:[\\]\\)]?)\\s*(?:[-–—:|•]+\\s*)?(.+)$"
    );

    private ChapterParser() {}

    public static List<ChapterItem> parseFromDescription(String description) {
        if (description == null || description.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String[] lines = description.split("\\r?\\n");
        List<ChapterItem> items = new ArrayList<>();
        long lastSeenStart = -1L;

        for (String rawLine : lines) {
            if (rawLine == null) continue;
            String line = rawLine.trim();
            if (line.isEmpty()) continue;

            Matcher m = LINE_TIMESTAMP_PATTERN.matcher(line);
            if (!m.matches()) continue;

            long ms = parseTimestampMs(m.group(1));
            String title = cleanChapterTitle(m.group(2));
            if (ms < 0L || title.isEmpty()) continue;
            if (ms == lastSeenStart) continue;

            lastSeenStart = ms;
            items.add(new ChapterItem(ms, title, formatMs(ms)));
        }

        if (items.size() < 2) {
            return Collections.emptyList();
        }

        items.sort(Comparator.comparingLong(c -> c.startMs));

        // Deduplicate identical start times while keeping first parsed label
        List<ChapterItem> deduped = new ArrayList<>(items.size());
        long prev = -1L;
        for (ChapterItem item : items) {
            if (item.startMs != prev) {
                deduped.add(item);
                prev = item.startMs;
            }
        }
        return deduped.size() >= 2 ? Collections.unmodifiableList(deduped) : Collections.emptyList();
    }

    public static int findCurrentChapterIndex(List<ChapterItem> chapters, long positionMs) {
        if (chapters == null || chapters.isEmpty()) return -1;
        int matched = -1;
        for (int i = 0; i < chapters.size(); i++) {
            if (chapters.get(i).startMs <= positionMs + 250L) {
                matched = i;
            } else {
                break;
            }
        }
        return matched;
    }

    public static long parseTimestampMs(String ts) {
        if (ts == null || ts.trim().isEmpty()) return -1L;
        String[] parts = ts.trim().split(":");
        try {
            if (parts.length == 2) {
                long mins = Long.parseLong(parts[0]);
                long secs = Long.parseLong(parts[1]);
                if (secs >= 60) return -1L;
                return (mins * 60L + secs) * 1000L;
            } else if (parts.length == 3) {
                long hrs = Long.parseLong(parts[0]);
                long mins = Long.parseLong(parts[1]);
                long secs = Long.parseLong(parts[2]);
                if (mins >= 60 || secs >= 60) return -1L;
                return (hrs * 3600L + mins * 60L + secs) * 1000L;
            }
        } catch (NumberFormatException ignored) {
        }
        return -1L;
    }

    private static String cleanChapterTitle(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim()
                .replaceAll("^[-–—:|•]+\\s*", "")
                .replaceAll("\\s*[-–—:|•]+$", "")
                .trim();
        return cleaned;
    }

    public static String formatMs(long ms) {
        long totalSeconds = Math.max(0L, ms / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }
}
