package com.anis.android.watch.scrappers.initialpage;

import com.anis.android.watch.scrappers.commonUtils.JsonUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts and decodes YouTube's ytInitialData JSON from the HTML source.
 */
public class GetInitialData {

    private static final Pattern SINGLE_QUOTED_START =
            Pattern.compile("var ytInitialData\\s*=\\s*'");

    private static final Pattern DIRECT_DECL_PATTERN =
            Pattern.compile("var ytInitialData\\s*=\\s*\\{");

    public static String extractInitialData(String html) {
        if (html == null || html.isEmpty()) return null;
        try {
            // Primary pattern: single-quoted escaped JS string (linear scan, no regex backtracking)
            Matcher startMatcher = SINGLE_QUOTED_START.matcher(html);
            if (startMatcher.find()) {
                String encoded = extractSingleQuotedString(html, startMatcher.end());
                if (encoded != null) {
                    String decoded = JsonUtils.decodeUnicode(encoded).trim();

                    if (decoded.startsWith("\"") && decoded.endsWith("\"")) {
                        decoded = decoded.substring(1, decoded.length() - 1);
                    }

                    return decoded;
                }
            }

            // Fallback pattern: direct JSON object (brace-balanced so embedded "};" won't truncate)
            Matcher directMatcher = DIRECT_DECL_PATTERN.matcher(html);
            if (directMatcher.find()) {
                int start = directMatcher.end() - 1;
                return extractBalancedJsonObject(html, start);
            }

        } catch (Exception ignored) { }

        return null;
    }

    private static String extractSingleQuotedString(String text, int startIndex) {
        boolean escaped = false;
        for (int i = startIndex; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = true;
            } else if (c == '\'') {
                return text.substring(startIndex, i);
            }
        }
        return null;
    }

    private static String extractBalancedJsonObject(String text, int startIndex) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;

        for (int i = startIndex; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (inString) {
                if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return text.substring(startIndex, i + 1);
                }
            }
        }
        return null;
    }
}
