package com.anis.android.watch.scrappers.commonUtils;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class JsonUtils {

    private static final String TAG = "JsonUtils";

    // Common unicode escape pattern used by both extractors
    private static final Pattern UNICODE_ESCAPE_PATTERN =
            Pattern.compile("\\\\x([0-9a-fA-F]{2})|\\\\u([0-9a-fA-F]{4})");

    // --- Unicode Decoding ---
    public static String decodeUnicode(String input) {
        if (input == null || input.isEmpty()) return input;

        try {
            Matcher matcher = UNICODE_ESCAPE_PATTERN.matcher(input);
            StringBuffer decoded = new StringBuffer();

            while (matcher.find()) {
                try {
                    String hex = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
                    char ch = (char) Integer.parseInt(hex, 16);
                    matcher.appendReplacement(decoded, String.valueOf(ch));
                } catch (Exception e) {
                    matcher.appendReplacement(decoded, matcher.group(0));
                }
            }

            matcher.appendTail(decoded);
            return decoded.toString();

        } catch (Exception e) {
            return input;
        }
    }

    // --- Safe JSON parsing (with cleanup) ---
    public static JSONObject parseJsonSafely(String jsonString) {
        if (jsonString == null || jsonString.isEmpty()) return null;

        try {
            return new JSONObject(new JSONTokener(jsonString));
        } catch (JSONException e1) {
            try {
                return new JSONObject(new JSONTokener(cleanJson(jsonString)));
            } catch (JSONException e2) {
                try {
                    return new JSONObject(new JSONTokener(repairJson(jsonString)));
                } catch (JSONException e3) {
                    Log.w(TAG, "JSON parse failed: " + e3.getMessage());
                    return null;
                }
            }
        }
    }

    // --- Light cleanup before retry ---
    private static String cleanJson(String input) {
        if (input == null) return "";
        input = input.replaceAll(";\\s*$", "")
                .replaceAll("\\s+", " ")
                .replaceAll("\\\\\"", "\"")
                .replaceAll("\\\\/", "/");

        if (!input.startsWith("{")) input = "{" + input;
        if (!input.endsWith("}")) input = input + "}";

        return input.trim();
    }

    // --- Heavy repair fallback ---
    private static String repairJson(String input) {
        if (input == null) return "{}";
        input = input.replace("\\\"", "\"").replace("\\\\", "\\");
        if (!input.startsWith("{")) input = "{" + input;
        if (!input.endsWith("}")) input = input + "}";
        return input.trim();
    }

    // --- Error object helper ---
    public static JSONObject buildError(String message) {
        JSONObject error = new JSONObject();
        try {
            error.put("status", "error");
            error.put("error", message);
        } catch (JSONException ignored) { }
        return error;
    }

    // --- Safe put helper ---
    public static void safePut(JSONObject obj, String key, Object value) throws JSONException {
        if (obj != null && key != null && value != null) {
            obj.put(key, value);
        }
    }
}
