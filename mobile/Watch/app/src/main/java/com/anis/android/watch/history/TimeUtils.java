package com.anis.android.watch.history;

import android.os.Build;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Locale;

public class TimeUtils {

    private static final String DEFAULT_PATTERN = "MMM dd, yyyy • hh:mm a";
    public static String formatTimestamp(long timestampMillis) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            DateTimeFormatter formatter = DateTimeFormatter
                    .ofPattern(DEFAULT_PATTERN, Locale.getDefault())
                    .withZone(ZoneId.systemDefault());
            return formatter.format(Instant.ofEpochMilli(timestampMillis));
        } else {
            SimpleDateFormat sdf = new SimpleDateFormat(DEFAULT_PATTERN, Locale.getDefault());
            return sdf.format(new Date(timestampMillis));
        }
    }

}
