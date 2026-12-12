package com.miqu.android.gallery.utils;

import android.util.Pair;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * Pure-static date/time helpers for the viewer screen.
 * No Android context required — safe to unit-test directly.
 */
public final class ViewerDateUtils {

    private ViewerDateUtils() {}

    /**
     * Returns a human-readable expiry string for a trashed item.
     *
     * @param expiresSeconds epoch-seconds when the item will be auto-deleted (0 = unknown)
     */
    public static String expiryText(long expiresSeconds) {
        if (expiresSeconds <= 0) return "";
        if (expiresSeconds > 9_999_999_999L) {
            expiresSeconds /= 1_000L;
        }

        long nowMillis = System.currentTimeMillis();
        long expiresMillis = expiresSeconds * 1_000L;

        if (expiresMillis <= nowMillis) return "Expired";

        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate();
        LocalDate expiryDate = Instant.ofEpochMilli(expiresMillis).atZone(zone).toLocalDate();

        long days = ChronoUnit.DAYS.between(today, expiryDate);
        String dateStr = expiryDate.format(DateTimeFormatter.ofPattern("d MMM"));
        if (days <= 0) return "Deletes today";
        if (days == 1) return "Deletes tomorrow (" + dateStr + ")";
        return days + " days left • Deletes " + dateStr;
    }

    /**
     * Returns a (title, subtitle) pair for the toolbar.
     * Title  → "Today" / "Yesterday" / "14 Jun"
     * Subtitle → "HH:mm"
     *
     * @param timestampSeconds epoch-seconds (milliseconds are auto-corrected)
     */
    public static Pair<String, String> getTitleAndSubtitle(long timestampSeconds) {
        // Guard: if caller accidentally passed millis, convert down
        if (timestampSeconds > 9_999_999_999L) {
            timestampSeconds /= 1_000L;
        }

        ZoneId zone = ZoneId.systemDefault();
        ZonedDateTime dt   = Instant.ofEpochSecond(timestampSeconds).atZone(zone);
        LocalDate date     = dt.toLocalDate();
        LocalDate today    = LocalDate.now(zone);

        String title;
        if (date.equals(today)) {
            title = "Today";
        } else if (date.equals(today.minusDays(1))) {
            title = "Yesterday";
        } else {
            title = dt.format(DateTimeFormatter.ofPattern("dd MMM"));
        }

        String subtitle = dt.format(DateTimeFormatter.ofPattern("HH:mm"));
        return new Pair<>(title, subtitle);
    }
}