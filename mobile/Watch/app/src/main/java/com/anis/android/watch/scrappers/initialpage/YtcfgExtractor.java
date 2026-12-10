package com.anis.android.watch.scrappers.initialpage;

import android.util.Log;

import com.anis.android.watch.scrappers.commonUtils.JsonUtils;

import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class YtcfgExtractor {
    private static final String TAG = "YTCFG";
    private static final Pattern YT_CFG_PATTERN =
            Pattern.compile("ytcfg\\.set\\s*\\(\\s*(\\{.*?\\})\\s*\\);", Pattern.DOTALL);
    public static JSONObject extractAndDecodeYtCfg(String htmlContent) {
        if (htmlContent == null || htmlContent.isEmpty()) {
            return JsonUtils.buildError("Empty or null HTML content");
        }

        try {
            Matcher matcher = YT_CFG_PATTERN.matcher(htmlContent);
            String lastMatch = null;
            while (matcher.find()) {
                lastMatch = matcher.group(1); // use the last occurrence
            }

            if (lastMatch == null) {
                Log.w(TAG, "❌ ytcfg JSON not found in HTML.");
                return JsonUtils.buildError("ytcfg JSON not found");
            }

            String decoded = JsonUtils.decodeUnicode(lastMatch)
                    .replaceAll("\\\\\"", "\"")
                    .replaceAll("\\\\/", "/")
                    .replaceAll("\\\\n", "")
                    .trim();

            if (!decoded.startsWith("{")) decoded = "{" + decoded;
            if (!decoded.endsWith("}")) decoded = decoded + "}";

            JSONObject ytcfg = JsonUtils.parseJsonSafely(decoded);
            if (ytcfg == null) {
                return JsonUtils.buildError("Failed to parse ytcfg JSON");
            }

            // ✅ Directly extract details from the raw ytcfg
            JSONObject details = getDetailsFromYtcfg(ytcfg);
            details.put("raw", ytcfg);
            details.put("status", "success");
            return details;

        } catch (Exception e) {
            return JsonUtils.buildError("Error extracting ytcfg: " + e.getMessage());
        }
    }

    public static JSONObject getDetailsFromYtcfg(JSONObject ytcfg) {
        try {
            if (ytcfg == null) {
                return JsonUtils.buildError("No ytcfg JSON provided");
            }

            String apiKey = ytcfg.optString("INNERTUBE_API_KEY", null);
            String visitorData = ytcfg.optString("VISITOR_DATA", null);
            JSONObject context = ytcfg.optJSONObject("INNERTUBE_CONTEXT");
            String clientName = ytcfg.optString("INNERTUBE_CONTEXT_CLIENT_NAME", "");
            if (clientName.isEmpty() && ytcfg.has("INNERTUBE_CONTEXT_CLIENT_NAME")) {
                clientName = String.valueOf(ytcfg.optInt("INNERTUBE_CONTEXT_CLIENT_NAME", 2));
            }
            String clientVersion = ytcfg.optString("INNERTUBE_CONTEXT_CLIENT_VERSION", "");
            if (clientVersion.isEmpty()) {
                clientVersion = ytcfg.optString("INNERTUBE_CLIENT_VERSION", "");
            }
            if (clientVersion.isEmpty() && context != null) {
                JSONObject client = context.optJSONObject("client");
                if (client != null) {
                    clientVersion = client.optString("clientVersion", "");
                }
            }

            JSONObject basePostBody = new JSONObject();
            if (context != null) basePostBody.put("context", context);

            JSONObject result = new JSONObject();
            result.put("INNERTUBE_API_KEY", apiKey);
            result.put("VISITOR_DATA", visitorData);
            result.put("INNERTUBE_CONTEXT", context);
            result.put("INNERTUBE_CONTEXT_CLIENT_NAME", clientName);
            result.put("INNERTUBE_CONTEXT_CLIENT_VERSION", clientVersion);
            result.put("basePostBody", basePostBody);

            return result;

        } catch (Exception e) {
            return JsonUtils.buildError("Error extracting ytcfg details: " + e.getMessage());
        }
    }
}
