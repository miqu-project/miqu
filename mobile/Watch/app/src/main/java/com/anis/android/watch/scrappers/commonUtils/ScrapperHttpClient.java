package com.anis.android.watch.scrappers.commonUtils;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebSettings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Shared OkHttpClient, persistent CookieJar, aligned headers, deduplication, and 429/503 backoff.
 */
public final class ScrapperHttpClient {

    private static final int TIMEOUT_SECONDS = 15;
    private static final int MAX_BACKOFF_RETRIES = 2;
    private static final long BASE_BACKOFF_MS = 2_000L;
    private static final long MAX_RETRY_AFTER_MS = 30_000L;
    private static final long GLOBAL_COOLDOWN_MS = 20_000L;
    private static final String PREFS_COOKIES = "watch_http_cookies";
    private static final String KEY_COOKIES_JSON = "cookies_v1";
    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    public static final String MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private static volatile OkHttpClient okHttpClient;
    private static volatile String cachedUserAgent;
    private static volatile String visitorData = "";
    private static volatile String clientName = "2";
    private static volatile String clientVersion = "";
    private static volatile long rateLimitedUntilMs = 0L;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Map<String, List<StringCallback>> IN_FLIGHT_STRING = new ConcurrentHashMap<>();
    private static final Map<String, List<JsonCallback>> IN_FLIGHT_JSON = new ConcurrentHashMap<>();

    public interface StringCallback {
        void onSuccess(String body);
        void onError(Exception e);
    }

    public interface JsonCallback {
        void onSuccess(JSONObject json);
        void onError(Exception e);
    }

    private ScrapperHttpClient() {}

    public static OkHttpClient getClient(Context context) {
        if (okHttpClient == null) {
            synchronized (ScrapperHttpClient.class) {
                if (okHttpClient == null) {
                    okHttpClient = new OkHttpClient.Builder()
                            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .cookieJar(new PersistentCookieJar(context.getApplicationContext()))
                            .build();
                }
            }
        }
        return okHttpClient;
    }

    public static String getUserAgent(Context context) {
        if (cachedUserAgent != null) {
            return cachedUserAgent;
        }
        if (context != null) {
            try {
                String defaultUa = WebSettings.getDefaultUserAgent(context.getApplicationContext());
                if (defaultUa != null && !defaultUa.trim().isEmpty()) {
                    cachedUserAgent = defaultUa.replace("; wv)", ")");
                    return cachedUserAgent;
                }
            } catch (Exception ignored) {
                // Fall back to static mobile Chrome UA if WebView is unavailable.
            }
        }
        cachedUserAgent = MOBILE_USER_AGENT;
        return cachedUserAgent;
    }

    public static void updateSessionMetadata(JSONObject ytcfgDetails) {
        if (ytcfgDetails == null) return;
        String vd = ytcfgDetails.optString("VISITOR_DATA", "");
        if (!vd.isEmpty()) visitorData = vd;

        String cn = ytcfgDetails.optString("INNERTUBE_CONTEXT_CLIENT_NAME", "");
        if (!cn.isEmpty()) clientName = cn;

        String cv = ytcfgDetails.optString("INNERTUBE_CONTEXT_CLIENT_VERSION", "");
        if (!cv.isEmpty()) clientVersion = cv;
    }

    public static Request buildGetRequest(Context context, String url) {
        return new Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", getUserAgent(context))
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Upgrade-Insecure-Requests", "1")
                .header("Sec-Fetch-Site", "none")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Dest", "document")
                .header("Sec-Fetch-User", "?1")
                .build();
    }

    public static Request buildInnerTubePostRequest(Context context, String url, JSONObject body) {
        RequestBody requestBody = RequestBody.create(body.toString(), JSON_MEDIA_TYPE);
        Request.Builder builder = new Request.Builder()
                .url(url)
                .post(requestBody)
                .header("User-Agent", getUserAgent(context))
                .header("Accept", "*/*")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Content-Type", "application/json")
                .header("Origin", "https://m.youtube.com")
                .header("Referer", "https://m.youtube.com/")
                .header("Sec-Fetch-Site", "same-origin")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Dest", "empty")
                .header("X-YouTube-Client-Name", clientName.isEmpty() ? "2" : clientName);

        if (!clientVersion.isEmpty()) {
            builder.header("X-YouTube-Client-Version", clientVersion);
        }
        if (!visitorData.isEmpty()) {
            builder.header("X-Goog-Visitor-Id", visitorData);
        }
        return builder.build();
    }

    public static void enqueueString(Context context, Request request, StringCallback callback) {
        enqueueStringDedup(context, null, request, callback);
    }

    public static void enqueueStringDedup(Context context, String dedupKey, Request request, StringCallback callback) {
        if (isRateLimited()) {
            postError(callback, new IOException(rateLimitMessage()));
            return;
        }
        if (dedupKey != null && !dedupKey.isEmpty()) {
            synchronized (IN_FLIGHT_STRING) {
                List<StringCallback> waiters = IN_FLIGHT_STRING.get(dedupKey);
                if (waiters != null) {
                    if (callback != null) waiters.add(callback);
                    return;
                }
                waiters = new ArrayList<>();
                if (callback != null) waiters.add(callback);
                IN_FLIGHT_STRING.put(dedupKey, waiters);
            }
        }
        executeStringWithBackoff(context.getApplicationContext(), dedupKey, request, callback, 0);
    }

    public static void enqueueJson(Context context, Request request, JsonCallback callback) {
        enqueueJsonDedup(context, null, request, callback);
    }

    public static void enqueueJsonDedup(Context context, String dedupKey, Request request, JsonCallback callback) {
        if (isRateLimited()) {
            postError(callback, new IOException(rateLimitMessage()));
            return;
        }
        if (dedupKey != null && !dedupKey.isEmpty()) {
            synchronized (IN_FLIGHT_JSON) {
                List<JsonCallback> waiters = IN_FLIGHT_JSON.get(dedupKey);
                if (waiters != null) {
                    if (callback != null) waiters.add(callback);
                    return;
                }
                waiters = new ArrayList<>();
                if (callback != null) waiters.add(callback);
                IN_FLIGHT_JSON.put(dedupKey, waiters);
            }
        }
        executeJsonWithBackoff(context.getApplicationContext(), dedupKey, request, callback, 0);
    }

    private static void executeStringWithBackoff(
            Context appContext,
            String dedupKey,
            Request request,
            StringCallback singleCallback,
            int attempt
    ) {
        getClient(appContext).newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                completeStringError(dedupKey, singleCallback, e);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try (ResponseBody body = response.body()) {
                    int code = response.code();
                    if (isBackoffStatus(code)) {
                        if (attempt < MAX_BACKOFF_RETRIES) {
                            long delayMs = computeBackoffMs(response.header("Retry-After"), attempt);
                            MAIN_HANDLER.postDelayed(
                                    () -> executeStringWithBackoff(appContext, dedupKey, request, singleCallback, attempt + 1),
                                    delayMs
                            );
                            return;
                        }
                        activateRateLimitCooldown(response.header("Retry-After"));
                        completeStringError(dedupKey, singleCallback,
                                new IOException("HTTP " + code + " rate limited"));
                        return;
                    }
                    if (!response.isSuccessful()) {
                        completeStringError(dedupKey, singleCallback,
                                new IOException("HTTP " + code + " " + response.message()));
                        return;
                    }
                    String text = body != null ? body.string() : "";
                    completeStringSuccess(dedupKey, singleCallback, text);
                } catch (Exception e) {
                    completeStringError(dedupKey, singleCallback, e);
                }
            }
        });
    }

    private static void executeJsonWithBackoff(
            Context appContext,
            String dedupKey,
            Request request,
            JsonCallback singleCallback,
            int attempt
    ) {
        getClient(appContext).newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                completeJsonError(dedupKey, singleCallback, e);
            }

            @Override
            public void onResponse(Call call, Response response) {
                try (ResponseBody body = response.body()) {
                    int code = response.code();
                    if (isBackoffStatus(code)) {
                        if (attempt < MAX_BACKOFF_RETRIES) {
                            long delayMs = computeBackoffMs(response.header("Retry-After"), attempt);
                            MAIN_HANDLER.postDelayed(
                                    () -> executeJsonWithBackoff(appContext, dedupKey, request, singleCallback, attempt + 1),
                                    delayMs
                            );
                            return;
                        }
                        activateRateLimitCooldown(response.header("Retry-After"));
                        completeJsonError(dedupKey, singleCallback,
                                new IOException("HTTP " + code + " rate limited"));
                        return;
                    }
                    if (!response.isSuccessful()) {
                        completeJsonError(dedupKey, singleCallback,
                                new IOException("HTTP " + code + " " + response.message()));
                        return;
                    }
                    String text = body != null ? body.string() : "";
                    JSONObject json = new JSONObject(text);
                    completeJsonSuccess(dedupKey, singleCallback, json);
                } catch (Exception e) {
                    completeJsonError(dedupKey, singleCallback, e);
                }
            }
        });
    }

    private static boolean isBackoffStatus(int code) {
        return code == 429 || code == 503;
    }

    private static boolean isRateLimited() {
        return System.currentTimeMillis() < rateLimitedUntilMs;
    }

    private static String rateLimitMessage() {
        long remainingSec = Math.max(1L, (rateLimitedUntilMs - System.currentTimeMillis() + 999L) / 1000L);
        return "Rate limit cooldown active (" + remainingSec + "s remaining)";
    }

    private static void activateRateLimitCooldown(String retryAfterHeader) {
        long cooldownMs = parseRetryAfterMs(retryAfterHeader);
        if (cooldownMs <= 0L) cooldownMs = GLOBAL_COOLDOWN_MS;
        rateLimitedUntilMs = System.currentTimeMillis() + cooldownMs;
    }

    private static long computeBackoffMs(String retryAfterHeader, int attempt) {
        long retryAfterMs = parseRetryAfterMs(retryAfterHeader);
        if (retryAfterMs > 0L) {
            return Math.min(retryAfterMs, MAX_RETRY_AFTER_MS);
        }
        long exp = BASE_BACKOFF_MS * (1L << attempt);
        long jitter = ThreadLocalRandom.current().nextLong(250L, 900L);
        return Math.min(exp + jitter, MAX_RETRY_AFTER_MS);
    }

    private static long parseRetryAfterMs(String header) {
        if (header == null || header.trim().isEmpty()) return 0L;
        try {
            long seconds = Long.parseLong(header.trim());
            return Math.max(0L, Math.min(seconds * 1000L, MAX_RETRY_AFTER_MS));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static void completeStringSuccess(String dedupKey, StringCallback singleCallback, String body) {
        if (dedupKey != null && !dedupKey.isEmpty()) {
            List<StringCallback> waiters;
            synchronized (IN_FLIGHT_STRING) {
                waiters = IN_FLIGHT_STRING.remove(dedupKey);
            }
            if (waiters != null) {
                MAIN_HANDLER.post(() -> {
                    for (StringCallback cb : waiters) cb.onSuccess(body);
                });
                return;
            }
        }
        if (singleCallback != null) {
            MAIN_HANDLER.post(() -> singleCallback.onSuccess(body));
        }
    }

    private static void completeStringError(String dedupKey, StringCallback singleCallback, Exception e) {
        if (dedupKey != null && !dedupKey.isEmpty()) {
            List<StringCallback> waiters;
            synchronized (IN_FLIGHT_STRING) {
                waiters = IN_FLIGHT_STRING.remove(dedupKey);
            }
            if (waiters != null) {
                MAIN_HANDLER.post(() -> {
                    for (StringCallback cb : waiters) cb.onError(e);
                });
                return;
            }
        }
        postError(singleCallback, e);
    }

    private static void completeJsonSuccess(String dedupKey, JsonCallback singleCallback, JSONObject json) {
        if (dedupKey != null && !dedupKey.isEmpty()) {
            List<JsonCallback> waiters;
            synchronized (IN_FLIGHT_JSON) {
                waiters = IN_FLIGHT_JSON.remove(dedupKey);
            }
            if (waiters != null) {
                MAIN_HANDLER.post(() -> {
                    for (JsonCallback cb : waiters) cb.onSuccess(json);
                });
                return;
            }
        }
        if (singleCallback != null) {
            MAIN_HANDLER.post(() -> singleCallback.onSuccess(json));
        }
    }

    private static void completeJsonError(String dedupKey, JsonCallback singleCallback, Exception e) {
        if (dedupKey != null && !dedupKey.isEmpty()) {
            List<JsonCallback> waiters;
            synchronized (IN_FLIGHT_JSON) {
                waiters = IN_FLIGHT_JSON.remove(dedupKey);
            }
            if (waiters != null) {
                MAIN_HANDLER.post(() -> {
                    for (JsonCallback cb : waiters) cb.onError(e);
                });
                return;
            }
        }
        postError(singleCallback, e);
    }

    private static void postError(StringCallback callback, Exception e) {
        if (callback != null) {
            MAIN_HANDLER.post(() -> callback.onError(e));
        }
    }

    private static void postError(JsonCallback callback, Exception e) {
        if (callback != null) {
            MAIN_HANDLER.post(() -> callback.onError(e));
        }
    }

    private static final class PersistentCookieJar implements CookieJar {
        private final SharedPreferences prefs;
        private final Map<String, Cookie> cookieStore = new ConcurrentHashMap<>();

        PersistentCookieJar(Context context) {
            this.prefs = context.getSharedPreferences(PREFS_COOKIES, Context.MODE_PRIVATE);
            loadFromPrefs();
        }

        @Override
        public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
            long now = System.currentTimeMillis();
            boolean changed = false;
            for (Cookie cookie : cookies) {
                String key = cookieKey(cookie);
                if (cookie.expiresAt() <= now) {
                    if (cookieStore.remove(key) != null) changed = true;
                } else {
                    cookieStore.put(key, cookie);
                    changed = true;
                }
            }
            if (changed) {
                saveToPrefs();
            }
        }

        @Override
        public List<Cookie> loadForRequest(HttpUrl url) {
            long now = System.currentTimeMillis();
            List<Cookie> valid = new ArrayList<>();
            boolean removed = false;
            Iterator<Map.Entry<String, Cookie>> it = cookieStore.entrySet().iterator();
            while (it.hasNext()) {
                Cookie cookie = it.next().getValue();
                if (cookie.expiresAt() <= now) {
                    it.remove();
                    removed = true;
                } else if (cookie.matches(url)) {
                    valid.add(cookie);
                }
            }
            if (removed) {
                saveToPrefs();
            }
            return valid;
        }

        private String cookieKey(Cookie cookie) {
            return cookie.domain() + "|" + cookie.path() + "|" + cookie.name();
        }

        private void loadFromPrefs() {
            String raw = prefs.getString(KEY_COOKIES_JSON, "");
            if (raw.isEmpty()) return;
            try {
                long now = System.currentTimeMillis();
                JSONArray array = new JSONArray(raw);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject obj = array.optJSONObject(i);
                    if (obj == null) continue;
                    long expiresAt = obj.optLong("expiresAt", 0L);
                    if (expiresAt <= now) continue;
                    Cookie.Builder builder = new Cookie.Builder()
                            .name(obj.getString("name"))
                            .value(obj.getString("value"))
                            .expiresAt(expiresAt)
                            .path(obj.optString("path", "/"));
                    String domain = obj.getString("domain");
                    if (obj.optBoolean("hostOnly", false)) {
                        builder.hostOnlyDomain(domain);
                    } else {
                        builder.domain(domain);
                    }
                    if (obj.optBoolean("secure", false)) builder.secure();
                    if (obj.optBoolean("httpOnly", false)) builder.httpOnly();
                    Cookie cookie = builder.build();
                    cookieStore.put(cookieKey(cookie), cookie);
                }
            } catch (Exception ignored) {
                // Ignore corrupt persisted cookie cache.
            }
        }

        private synchronized void saveToPrefs() {
            try {
                JSONArray array = new JSONArray();
                long now = System.currentTimeMillis();
                for (Cookie cookie : cookieStore.values()) {
                    if (!cookie.persistent() || cookie.expiresAt() <= now) continue;
                    JSONObject obj = new JSONObject();
                    obj.put("name", cookie.name());
                    obj.put("value", cookie.value());
                    obj.put("expiresAt", cookie.expiresAt());
                    obj.put("domain", cookie.domain());
                    obj.put("path", cookie.path());
                    obj.put("secure", cookie.secure());
                    obj.put("httpOnly", cookie.httpOnly());
                    obj.put("hostOnly", cookie.hostOnly());
                    array.put(obj);
                }
                prefs.edit().putString(KEY_COOKIES_JSON, array.toString()).apply();
            } catch (Exception ignored) {
                // Best-effort persistence.
            }
        }
    }
}
