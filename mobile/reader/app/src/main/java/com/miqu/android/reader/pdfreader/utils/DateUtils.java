package com.miqu.android.reader.pdfreader.utils;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

public class DateUtils {

    public static String formatPdfDate(String pdfDate) {
        if (pdfDate == null || !pdfDate.startsWith("D:")) return pdfDate;

        try {
            // Remove "D:" prefix
            String cleaned = pdfDate.substring(2);

            // Extract timezone offset if present
            String timezone = "";
            int tzIndex = Math.max(cleaned.indexOf('+'), cleaned.indexOf('-'));
            if (tzIndex != -1) {
                timezone = cleaned.substring(tzIndex).replaceAll("'", "");
                cleaned = cleaned.substring(0, tzIndex);
            }

            // Pad cleaned string to 14 characters (YYYYMMDDHHmmss)
            while (cleaned.length() < 14) {
                cleaned += "0";
            }

            // Truncate seconds to 2 digits (clip if invalid)
            if (cleaned.length() > 14) {
                cleaned = cleaned.substring(0, 14);
            }

            // Build full date string with timezone if present
            String fullDate = cleaned + (timezone.isEmpty() ? "+0000" : timezone);

            // Parse using DateTimeFormatter
            DateTimeFormatter inputFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmssZ");
            ZonedDateTime zonedDateTime = ZonedDateTime.parse(fullDate, inputFormatter);

            // Format to human-readable
            DateTimeFormatter outputFormatter = DateTimeFormatter.ofPattern("MMMM d, yyyy, hh:mm a");
            return outputFormatter.format(zonedDateTime);
        } catch (DateTimeParseException e) {
            e.printStackTrace();
            return pdfDate; // fallback to raw value
        }
    }
}
