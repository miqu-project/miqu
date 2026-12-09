package com.anis.android.watch.scrappers.initialpage;

import com.anis.android.watch.scrappers.commonUtils.JsonUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts and decodes YouTube's ytInitialData JSON from the HTML source.
 */
public class GetInitialData {

    private static final Pattern PRIMARY_PATTERN =
            Pattern.compile("var ytInitialData\\s*=\\s*'([^']+)';");

    private static final Pattern FALLBACK_PATTERN =
            Pattern.compile("var ytInitialData\\s*=\\s*(\\{.+?\\})\\s*;");

    public static String extractInitialData(String html) {
        try {
            // Primary pattern: encoded string form
            Matcher matcher = PRIMARY_PATTERN.matcher(html);
            if (matcher.find()) {
                String encoded = matcher.group(1);
                String decoded = JsonUtils.decodeUnicode(encoded).trim();

                if (decoded.startsWith("\"") && decoded.endsWith("\"")) {
                    decoded = decoded.substring(1, decoded.length() - 1);
                }

                return decoded;
            }

            // Fallback pattern: direct JSON form
            matcher = FALLBACK_PATTERN.matcher(html);
            if (matcher.find()) {
                return matcher.group(1);
            }

        } catch (Exception ignored) { }

        return null;
    }
}
