package com.anis.android.watch.nativeplayer;

import android.content.Context;
import android.util.Log;

import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;
import com.anis.android.watch.scrappers.initialpage.InnerTubeBootstrap;
import com.anis.android.watch.scrappers.singlevideobyid.ParserSingleVideo;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Fetches playable streamingData formats from InnerTube v1/player for native Media3 playback.
 * Resolves streams with in-memory caching, in-flight request coalescing, bot-check cooldowns,
 * and sequential short-circuiting to minimize network bursts.
 */
public final class PlayerStreamFetcher {

    private static final String TAG = "PlayerStreamFetcher";
    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");
    private static final long VISITOR_CACHE_TTL_MS = 30L * 60L * 1000L;
    private static final long RESULT_CACHE_TTL_MS = 20L * 60L * 1000L;
    private static final long VR_COOLDOWN_MS = 30L * 60L * 1000L;
    private static final int MAX_RESULT_CACHE_SIZE = 32;

    private static final String IOS_USER_AGENT =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
    private static final String ANDROID_VR_USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
    private static final String ANDROID_USER_AGENT =
            "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip";

    private static final ExecutorService FETCH_EXECUTOR = Executors.newCachedThreadPool();

    private static final class CachedStreamEntry {
        final StreamFetchResult result;
        final long fetchedAtMs;

        CachedStreamEntry(StreamFetchResult result, long fetchedAtMs) {
            this.result = result;
            this.fetchedAtMs = fetchedAtMs;
        }
    }

    private static final Map<String, CachedStreamEntry> RESULT_CACHE =
            new LinkedHashMap<String, CachedStreamEntry>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedStreamEntry> eldest) {
                    return size() > MAX_RESULT_CACHE_SIZE;
                }
            };
    private static final Map<String, List<StreamFetchCallback>> IN_FLIGHT = new HashMap<>();

    private static volatile String cachedVrVisitorData = "";
    private static volatile long cachedVrVisitorFetchedAtMs = 0L;
    private static volatile long vrCooldownUntilMs = 0L;

    public static final class StreamFetchResult {
        public final String clientName;
        public final StreamingManifest manifest;
        public final JSONObject videoDetails;
        public final String userAgent;
        public final Map<String, String> httpHeaders;
        public final List<StreamFetchResult> fallbackCandidates;
        public final boolean preferManifestSource;
        public final String diagnosticSummary;
        public final long fetchedAtMs;

        public StreamFetchResult(
                StreamingManifest manifest,
                JSONObject videoDetails,
                String userAgent,
                Map<String, String> httpHeaders
        ) {
            this("UNKNOWN", manifest, videoDetails, userAgent, httpHeaders,
                    Collections.emptyList(), false, "", System.currentTimeMillis());
        }

        public StreamFetchResult(
                String clientName,
                StreamingManifest manifest,
                JSONObject videoDetails,
                String userAgent,
                Map<String, String> httpHeaders,
                List<StreamFetchResult> fallbackCandidates,
                boolean preferManifestSource,
                String diagnosticSummary
        ) {
            this(clientName, manifest, videoDetails, userAgent, httpHeaders,
                    fallbackCandidates, preferManifestSource, diagnosticSummary, System.currentTimeMillis());
        }

        public StreamFetchResult(
                String clientName,
                StreamingManifest manifest,
                JSONObject videoDetails,
                String userAgent,
                Map<String, String> httpHeaders,
                List<StreamFetchResult> fallbackCandidates,
                boolean preferManifestSource,
                String diagnosticSummary,
                long fetchedAtMs
        ) {
            this.clientName = clientName != null ? clientName : "UNKNOWN";
            this.manifest = manifest;
            this.videoDetails = videoDetails;
            this.userAgent = userAgent;
            this.httpHeaders = httpHeaders != null ? httpHeaders : new HashMap<>();
            this.fallbackCandidates = fallbackCandidates != null
                    ? Collections.unmodifiableList(new ArrayList<>(fallbackCandidates))
                    : Collections.emptyList();
            this.preferManifestSource = preferManifestSource;
            this.diagnosticSummary = diagnosticSummary != null ? diagnosticSummary : "";
            this.fetchedAtMs = fetchedAtMs;
        }

        public boolean isLikelyExpired() {
            if (manifest == null || manifest.expiresInSeconds <= 0L) return false;
            long ageMs = Math.max(0L, System.currentTimeMillis() - fetchedAtMs);
            long safeWindowMs = Math.max(60_000L, (manifest.expiresInSeconds - 120L) * 1000L);
            return ageMs >= safeWindowMs;
        }

        public StreamFetchResult withFallbacks(List<StreamFetchResult> fallbacks) {
            return new StreamFetchResult(
                    clientName,
                    manifest,
                    videoDetails,
                    userAgent,
                    httpHeaders,
                    fallbacks,
                    preferManifestSource,
                    diagnosticSummary,
                    fetchedAtMs
            );
        }
    }

    public interface StreamFetchCallback {
        void onSuccess(StreamFetchResult result);
        void onError(Exception error);
    }

    private static final class ScoredCandidate {
        final StreamFetchResult result;
        final int score;
        final int priorityTieBreaker;
        final String probeDetail;

        ScoredCandidate(StreamFetchResult result, int score, int priorityTieBreaker, String probeDetail) {
            this.result = result;
            this.score = score;
            this.priorityTieBreaker = priorityTieBreaker;
            this.probeDetail = probeDetail;
        }
    }

    private PlayerStreamFetcher() {}

    public static void fetchStreams(
            Context context,
            String apiKey,
            JSONObject sessionContext,
            String videoId,
            StreamFetchCallback callback
    ) {
        if (context == null || videoId == null || videoId.isEmpty()) {
            if (callback != null) {
                callback.onError(new IllegalArgumentException("Missing videoId or context"));
            }
            return;
        }
        if (apiKey == null || apiKey.trim().isEmpty()) {
            InnerTubeBootstrap.ensureCredentials(
                    context,
                    apiKey,
                    sessionContext,
                    new InnerTubeBootstrap.Callback() {
                        @Override
                        public void onReady(@androidx.annotation.NonNull String resolvedKey,
                                            @androidx.annotation.Nullable JSONObject resolvedContext) {
                            fetchStreams(context, resolvedKey, resolvedContext, videoId, callback);
                        }

                        @Override
                        public void onError(@androidx.annotation.NonNull Exception error) {
                            if (callback != null) {
                                callback.onError(error);
                            }
                        }
                    }
            );
            return;
        }

        StreamFetchResult cached = getCachedResult(videoId);
        if (cached != null) {
            Log.d(TAG, "fetchStreams CACHE_HIT videoId=" + videoId + " client=" + cached.clientName);
            if (callback != null) {
                callback.onSuccess(cached);
            }
            return;
        }

        synchronized (IN_FLIGHT) {
            List<StreamFetchCallback> waiters = IN_FLIGHT.get(videoId);
            if (waiters != null) {
                if (callback != null) {
                    waiters.add(callback);
                }
                Log.d(TAG, "fetchStreams COALESCED in-flight videoId=" + videoId);
                return;
            }
            List<StreamFetchCallback> initialWaiters = new ArrayList<>();
            if (callback != null) {
                initialWaiters.add(callback);
            }
            IN_FLIGHT.put(videoId, initialWaiters);
        }

        final Context appContext = context.getApplicationContext();
        final java.lang.ref.WeakReference<Context> callerContextRef = new java.lang.ref.WeakReference<>(context);
        final String sessionVisitorData = extractVisitorData(sessionContext);
        Log.d(TAG, "fetchStreams START videoId=" + videoId
                + " apiKeyLen=" + apiKey.length()
                + " hasSessionCtx=" + (sessionContext != null));

        StreamFetchCallback coalescingCallback = new StreamFetchCallback() {
            @Override
            public void onSuccess(StreamFetchResult result) {
                putCachedResult(videoId, result);
                List<StreamFetchCallback> listeners = drainWaiters(videoId);
                for (StreamFetchCallback cb : listeners) {
                    cb.onSuccess(result);
                }
            }

            @Override
            public void onError(Exception error) {
                List<StreamFetchCallback> listeners = drainWaiters(videoId);
                for (StreamFetchCallback cb : listeners) {
                    cb.onError(error);
                }
            }
        };

        FETCH_EXECUTOR.execute(() -> {
            try {
                resolveAllCandidates(appContext, callerContextRef, apiKey, sessionContext, sessionVisitorData, videoId, coalescingCallback);
            } catch (Exception e) {
                Log.e(TAG, "fetchStreams unexpected failure for " + videoId, e);
                coalescingCallback.onError(e);
            }
        });
    }

    private static final Map<String, Long> REFRESH_COOLDOWN_UNTIL = new HashMap<>();
    private static final long REFRESH_COOLDOWN_MS = 30_000L;

    public static void invalidateCache(String videoId) {
        if (videoId == null || videoId.isEmpty()) return;
        synchronized (RESULT_CACHE) {
            RESULT_CACHE.remove(videoId);
        }
    }

    /**
     * Reactive-only stream refresh when a long-paused stream expires with HTTP 403/410.
     * Protected by a 30s per-video cooldown so it can never loop or burst v1/player calls.
     */
    public static void refreshStreamsReactively(
            Context context,
            String apiKey,
            JSONObject sessionContext,
            String videoId,
            StreamFetchCallback callback
    ) {
        if (videoId == null || videoId.isEmpty()) {
            if (callback != null) callback.onError(new IllegalArgumentException("Missing videoId"));
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (REFRESH_COOLDOWN_UNTIL) {
            Long until = REFRESH_COOLDOWN_UNTIL.get(videoId);
            if (until != null && now < until) {
                if (callback != null) {
                    callback.onError(new IOException("Refresh cooldown active for " + videoId));
                }
                return;
            }
            REFRESH_COOLDOWN_UNTIL.put(videoId, now + REFRESH_COOLDOWN_MS);
        }
        invalidateCache(videoId);
        fetchStreams(context, apiKey, sessionContext, videoId, callback);
    }

    private static StreamFetchResult getCachedResult(String videoId) {
        long now = System.currentTimeMillis();
        synchronized (RESULT_CACHE) {
            CachedStreamEntry entry = RESULT_CACHE.get(videoId);
            if (entry == null) return null;
            if ((now - entry.fetchedAtMs) > RESULT_CACHE_TTL_MS || entry.result.isLikelyExpired()) {
                RESULT_CACHE.remove(videoId);
                return null;
            }
            return entry.result;
        }
    }

    private static void putCachedResult(String videoId, StreamFetchResult result) {
        if (videoId == null || result == null) return;
        synchronized (RESULT_CACHE) {
            RESULT_CACHE.put(videoId, new CachedStreamEntry(result, System.currentTimeMillis()));
        }
    }

    private static List<StreamFetchCallback> drainWaiters(String videoId) {
        synchronized (IN_FLIGHT) {
            List<StreamFetchCallback> removed = IN_FLIGHT.remove(videoId);
            return removed != null ? removed : Collections.emptyList();
        }
    }

    private static void resolveAllCandidates(
            Context appContext,
            java.lang.ref.WeakReference<Context> callerContextRef,
            String apiKey,
            JSONObject sessionContext,
            String sessionVisitorData,
            String videoId,
            StreamFetchCallback callback
    ) {
        List<ScoredCandidate> validCandidates = new ArrayList<>();

        // 1. Query IOS first; if it passes deep-range or HLS (e.g., Shorts), stop immediately with 1 API call.
        ScoredCandidate iosCandidate = queryAndProbeIos(appContext, apiKey, sessionVisitorData, videoId, 20);
        if (iosCandidate != null) {
            validCandidates.add(iosCandidate);
        }

        boolean hasDeepPlayable = hasDeepScore(validCandidates);

        // 2. If IOS didn't give a deep-playable stream, try ANDROID_VR unless it is in bot-check cooldown.
        if (!hasDeepPlayable && System.currentTimeMillis() >= vrCooldownUntilMs) {
            String vrVisitor = getOrFetchVrVisitorData(appContext, apiKey);
            ScoredCandidate vrCandidate = queryAndProbeAndroidVr(appContext, apiKey, vrVisitor, videoId, 30);
            if (vrCandidate != null) {
                validCandidates.add(vrCandidate);
                hasDeepPlayable = hasDeepScore(validCandidates);
            }
        } else if (!hasDeepPlayable) {
            Log.d(TAG, "Skipping ANDROID_VR (bot cooldown active) videoId=" + videoId);
        }

        // 3. Query ANDROID only if IOS returned no playable source at all (avoid duplicate un-tokenized burst).
        if (!hasDeepPlayable && iosCandidate == null) {
            ScoredCandidate androidCandidate = queryAndProbeAndroid(appContext, apiKey, sessionVisitorData, videoId, 10);
            if (androidCandidate != null) {
                validCandidates.add(androidCandidate);
                hasDeepPlayable = hasDeepScore(validCandidates);
            }
        }

        // 4. If unauthenticated clients hit the ~1MB/15% PO-token cutoff, capture live stream/poToken via WebView.
        if (!hasDeepPlayable) {
            Log.d(TAG, "No deep-playable stream without PO token for videoId=" + videoId
                    + "; invoking WebViewPoTokenProvider...");
            Context tokenCtx = callerContextRef != null && callerContextRef.get() != null
                    ? callerContextRef.get() : appContext;
            WebViewPoTokenProvider.CapturedToken token = WebViewPoTokenProvider.captureForVideoSync(tokenCtx, videoId);
            if (token != null) {
                boolean webViewSucceeded = false;
                if (!token.observedMediaUrl.isEmpty()) {
                    ScoredCandidate directCandidate = probeObservedWebViewMedia(videoId, token, 50);
                    if (directCandidate != null) {
                        validCandidates.add(directCandidate);
                        if (directCandidate.score >= 80) {
                            webViewSucceeded = true;
                        }
                    }
                }
                if (!webViewSucceeded && token.playerResponse != null) {
                    ScoredCandidate embedCandidate = probeCapturedEmbedResponse(videoId, token, 38);
                    if (embedCandidate != null) {
                        validCandidates.add(embedCandidate);
                        if (embedCandidate.score >= 80) {
                            webViewSucceeded = true;
                        }
                    }
                }
                if (!webViewSucceeded && !token.poToken.isEmpty()) {
                    List<Callable<ScoredCandidate>> potTasks = new ArrayList<>();
                    potTasks.add(() -> queryAndProbeMwebWithPot(appContext, apiKey, token, videoId, 35));
                    potTasks.add(() -> queryAndProbeWebSafariWithPot(appContext, apiKey, token, videoId, 40));
                    try {
                        List<Future<ScoredCandidate>> potFutures = FETCH_EXECUTOR.invokeAll(potTasks, 10, TimeUnit.SECONDS);
                        for (Future<ScoredCandidate> f : potFutures) {
                            if (f.isDone() && !f.isCancelled()) {
                                try {
                                    ScoredCandidate sc = f.get();
                                    if (sc != null) {
                                        validCandidates.add(sc);
                                    }
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }

        // 5. Last resort: try session MWEB context only if everything else failed
        if (validCandidates.isEmpty() && sessionContext != null) {
            ScoredCandidate sessionCandidate = queryAndProbeSession(appContext, apiKey, sessionContext, videoId, 5);
            if (sessionCandidate != null) {
                validCandidates.add(sessionCandidate);
            }
        }

        if (validCandidates.isEmpty()) {
            String msg = "No playable streamingData formats returned by v1/player";
            Log.e(TAG, "fetchStreams FAILED videoId=" + videoId + " reason=" + msg);
            if (callback != null) {
                callback.onError(new IOException(msg));
            }
            return;
        }

        validCandidates.sort((a, b) -> {
            int cmp = Integer.compare(b.score, a.score);
            if (cmp != 0) return cmp;
            return Integer.compare(b.priorityTieBreaker, a.priorityTieBreaker);
        });

        // Merge non-empty videoDetails across candidates so title/author is always populated
        JSONObject mergedDetails = null;
        for (ScoredCandidate sc : validCandidates) {
            mergedDetails = mergeDetails(mergedDetails, sc.result.videoDetails);
        }

        StringBuilder summary = new StringBuilder();
        List<StreamFetchResult> orderedResults = new ArrayList<>(validCandidates.size());
        for (int i = 0; i < validCandidates.size(); i++) {
            ScoredCandidate sc = validCandidates.get(i);
            if (i > 0) summary.append(" | ");
            summary.append(sc.result.clientName).append("(score=").append(sc.score)
                    .append(",").append(sc.probeDetail).append(")");

            StreamFetchResult enriched = new StreamFetchResult(
                    sc.result.clientName,
                    sc.result.manifest,
                    mergeDetails(sc.result.videoDetails, mergedDetails),
                    sc.result.userAgent,
                    sc.result.httpHeaders,
                    Collections.emptyList(),
                    sc.result.preferManifestSource,
                    sc.probeDetail
            );
            orderedResults.add(enriched);
        }

        StreamFetchResult primary = orderedResults.get(0);
        List<StreamFetchResult> fallbacks = orderedResults.size() > 1
                ? orderedResults.subList(1, orderedResults.size())
                : Collections.emptyList();
        primary = primary.withFallbacks(fallbacks);

        Log.d(TAG, "fetchStreams RESOLVED videoId=" + videoId
                + " selected=" + primary.clientName
                + " preferManifest=" + primary.preferManifestSource
                + " fallbacks=" + fallbacks.size()
                + " summary=[" + summary + "]");

        if (callback != null) {
            callback.onSuccess(primary);
        }
    }

    private static String getOrFetchVrVisitorData(Context context, String apiKey) {
        long now = System.currentTimeMillis();
        if (!cachedVrVisitorData.isEmpty() && (now - cachedVrVisitorFetchedAtMs) < VISITOR_CACHE_TTL_MS) {
            return cachedVrVisitorData;
        }
        try {
            JSONObject vrClient = new JSONObject();
            vrClient.put("clientName", "ANDROID_VR");
            vrClient.put("clientVersion", "1.61.48");
            vrClient.put("deviceMake", "Oculus");
            vrClient.put("deviceModel", "Quest 3");
            vrClient.put("androidSdkVersion", 32);
            vrClient.put("osName", "Android");
            vrClient.put("osVersion", "12L");
            vrClient.put("hl", "en");
            vrClient.put("gl", "US");

            JSONObject ctx = new JSONObject();
            ctx.put("client", vrClient);
            JSONObject body = new JSONObject();
            body.put("context", ctx);

            Request req = new Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/visitor_id?key=" + apiKey)
                    .post(RequestBody.create(body.toString(), JSON_MEDIA_TYPE))
                    .header("User-Agent", ANDROID_VR_USER_AGENT)
                    .header("Content-Type", "application/json")
                    .header("X-YouTube-Client-Name", "28")
                    .header("X-YouTube-Client-Version", "1.61.48")
                    .build();

            try (Response resp = YoutubeRangeDataSource.getSharedMediaClient().newCall(req).execute()) {
                ResponseBody rb = resp.body();
                if (resp.isSuccessful() && rb != null) {
                    JSONObject json = new JSONObject(rb.string());
                    JSONObject rc = json.optJSONObject("responseContext");
                    String v = rc != null ? rc.optString("visitorData", "") : "";
                    if (!v.isEmpty()) {
                        cachedVrVisitorData = v;
                        cachedVrVisitorFetchedAtMs = now;
                        Log.d(TAG, "Fetched fresh ANDROID_VR visitorData len=" + v.length());
                        return v;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "ANDROID_VR visitor_id fetch failed: " + e.getMessage());
        }
        return "";
    }

    private static ScoredCandidate queryAndProbeAndroidVr(
            Context context, String apiKey, String vrVisitor, String videoId, int tieBreaker
    ) {
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "ANDROID_VR");
            client.put("clientVersion", "1.61.48");
            client.put("deviceMake", "Oculus");
            client.put("deviceModel", "Quest 3");
            client.put("androidSdkVersion", 32);
            client.put("osName", "Android");
            client.put("osVersion", "12L");
            client.put("hl", "en");
            client.put("gl", "US");
            if (vrVisitor != null && !vrVisitor.isEmpty()) {
                client.put("visitorData", vrVisitor);
            }

            JSONObject ctx = new JSONObject();
            ctx.put("client", client);
            JSONObject postData = new JSONObject();
            postData.put("context", ctx);
            postData.put("videoId", videoId);
            postData.put("contentCheckOk", true);
            postData.put("racyCheckOk", true);

            Request.Builder reqBuilder = new Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?key=" + apiKey)
                    .post(RequestBody.create(postData.toString(), JSON_MEDIA_TYPE))
                    .header("User-Agent", ANDROID_VR_USER_AGENT)
                    .header("Content-Type", "application/json")
                    .header("X-YouTube-Client-Name", "28")
                    .header("X-YouTube-Client-Version", "1.61.48");
            if (vrVisitor != null && !vrVisitor.isEmpty()) {
                reqBuilder.header("X-Goog-Visitor-Id", vrVisitor);
            }

            return executeAndProbeCandidate(
                    context, "ANDROID_VR", reqBuilder.build(), ANDROID_VR_USER_AGENT, null, videoId, tieBreaker, false);
        } catch (Exception e) {
            Log.w(TAG, "ANDROID_VR build error: " + e.getMessage());
            return null;
        }
    }

    private static ScoredCandidate queryAndProbeIos(
            Context context, String apiKey, String visitorData, String videoId, int tieBreaker
    ) {
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "IOS");
            client.put("clientVersion", "20.10.4");
            client.put("deviceMake", "Apple");
            client.put("deviceModel", "iPhone16,2");
            client.put("osName", "iPhone");
            client.put("osVersion", "18.3.2.22D82");
            client.put("hl", "en");
            client.put("gl", "US");
            if (visitorData != null && !visitorData.isEmpty()) {
                client.put("visitorData", visitorData);
            }

            JSONObject ctx = new JSONObject();
            ctx.put("client", client);
            JSONObject postData = new JSONObject();
            postData.put("context", ctx);
            postData.put("videoId", videoId);
            postData.put("contentCheckOk", true);
            postData.put("racyCheckOk", true);

            Request.Builder reqBuilder = new Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?key=" + apiKey)
                    .post(RequestBody.create(postData.toString(), JSON_MEDIA_TYPE))
                    .header("User-Agent", IOS_USER_AGENT)
                    .header("Content-Type", "application/json")
                    .header("X-YouTube-Client-Name", "5")
                    .header("X-YouTube-Client-Version", "20.10.4");
            if (visitorData != null && !visitorData.isEmpty()) {
                reqBuilder.header("X-Goog-Visitor-Id", visitorData);
            }

            return executeAndProbeCandidate(
                    context, "IOS", reqBuilder.build(), IOS_USER_AGENT, null, videoId, tieBreaker, false);
        } catch (Exception e) {
            Log.w(TAG, "IOS build error: " + e.getMessage());
            return null;
        }
    }

    private static ScoredCandidate queryAndProbeAndroid(
            Context context, String apiKey, String visitorData, String videoId, int tieBreaker
    ) {
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "ANDROID");
            client.put("clientVersion", "20.10.38");
            client.put("androidSdkVersion", 30);
            client.put("osName", "Android");
            client.put("osVersion", "11");
            client.put("hl", "en");
            client.put("gl", "US");
            if (visitorData != null && !visitorData.isEmpty()) {
                client.put("visitorData", visitorData);
            }

            JSONObject ctx = new JSONObject();
            ctx.put("client", client);
            JSONObject postData = new JSONObject();
            postData.put("context", ctx);
            postData.put("videoId", videoId);
            postData.put("contentCheckOk", true);
            postData.put("racyCheckOk", true);

            Request.Builder reqBuilder = new Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?key=" + apiKey)
                    .post(RequestBody.create(postData.toString(), JSON_MEDIA_TYPE))
                    .header("User-Agent", ANDROID_USER_AGENT)
                    .header("Content-Type", "application/json")
                    .header("X-YouTube-Client-Name", "3")
                    .header("X-YouTube-Client-Version", "20.10.38");
            if (visitorData != null && !visitorData.isEmpty()) {
                reqBuilder.header("X-Goog-Visitor-Id", visitorData);
            }

            return executeAndProbeCandidate(
                    context, "ANDROID", reqBuilder.build(), ANDROID_USER_AGENT, null, videoId, tieBreaker, false);
        } catch (Exception e) {
            Log.w(TAG, "ANDROID build error: " + e.getMessage());
            return null;
        }
    }

    private static ScoredCandidate queryAndProbeSession(
            Context context, String apiKey, JSONObject sessionContext, String videoId, int tieBreaker
    ) {
        try {
            JSONObject postData = new JSONObject();
            postData.put("context", sessionContext);
            postData.put("videoId", videoId);
            postData.put("contentCheckOk", true);
            postData.put("racyCheckOk", true);

            String playerUrl = "https://m.youtube.com/youtubei/v1/player?key=" + apiKey;
            Request req = ScrapperHttpClient.buildInnerTubePostRequest(context, playerUrl, postData);
            Map<String, String> headers = new HashMap<>();
            headers.put("Origin", "https://m.youtube.com");
            headers.put("Referer", "https://m.youtube.com/");

            return executeAndProbeCandidate(
                    context, "SESSION", req, ScrapperHttpClient.getUserAgent(context), headers, videoId, tieBreaker, true);
        } catch (Exception e) {
            Log.w(TAG, "SESSION build error: " + e.getMessage());
            return null;
        }
    }

    private static ScoredCandidate executeAndProbeCandidate(
            Context context,
            String clientName,
            Request playerRequest,
            String streamUserAgent,
            Map<String, String> streamHeaders,
            String videoId,
            int tieBreaker,
            boolean useSharedCookieClientForPlayerCall
    ) {
        OkHttpClient callClient = useSharedCookieClientForPlayerCall && context != null
                ? ScrapperHttpClient.getClient(context)
                : YoutubeRangeDataSource.getSharedMediaClient();

        try (Response response = callClient.newCall(playerRequest).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) {
                if ("ANDROID_VR".equals(clientName) && response.code() == 429) {
                    vrCooldownUntilMs = System.currentTimeMillis() + VR_COOLDOWN_MS;
                    Log.w(TAG, "ANDROID_VR HTTP 429; enabling 30m cooldown");
                } else {
                    Log.w(TAG, clientName + " v1/player HTTP " + response.code() + " videoId=" + videoId);
                }
                return null;
            }
            JSONObject json = new JSONObject(body.string());
            String playability = extractPlayabilityReason(json);
            if ("ANDROID_VR".equals(clientName)
                    && playability.toLowerCase(Locale.US).contains("not a bot")) {
                vrCooldownUntilMs = System.currentTimeMillis() + VR_COOLDOWN_MS;
                Log.w(TAG, "ANDROID_VR bot check detected; enabling 30m cooldown");
            }
            StreamingManifest manifest = StreamingDataParser.parse(videoId, json);
            JSONObject details = ParserSingleVideo.extractDetails(json);

            Log.d(TAG, clientName + " v1/player videoId=" + videoId
                    + " playability=" + playability
                    + " video=" + manifest.videoFormats.size()
                    + " audio=" + manifest.audioFormats.size()
                    + " muxed=" + manifest.muxedFormats.size()
                    + " hls=" + !manifest.hlsManifestUrl.isEmpty()
                    + " dash=" + !manifest.dashManifestUrl.isEmpty());

            if (!manifest.hasAnyPlayableSource()) {
                return null;
            }

            return probeAndScoreCandidate(clientName, manifest, details, streamUserAgent, streamHeaders, tieBreaker);
        } catch (Exception e) {
            Log.w(TAG, clientName + " v1/player error videoId=" + videoId + ": " + e.getMessage());
            return null;
        }
    }

    private static ScoredCandidate probeAndScoreCandidate(
            String clientName,
            StreamingManifest manifest,
            JSONObject details,
            String userAgent,
            Map<String, String> headers,
            int tieBreaker
    ) {
        boolean directOk = false;
        boolean deepRangeOk = false;
        boolean hlsOk = false;
        StringBuilder probeNotes = new StringBuilder();

        // 1. Check HLS if present (often bypasses 1MB/2MB progressive 403 cutoff)
        if (!manifest.hlsManifestUrl.isEmpty()) {
            int hlsCode = probeGetStatus(manifest.hlsManifestUrl, userAgent, headers, null);
            probeNotes.append("hls=").append(hlsCode);
            if (hlsCode >= 200 && hlsCode < 300) {
                hlsOk = true;
            }
        }

        // 2. Probe primary adaptive or muxed format URLs
        StreamFormat probeVideo = null;
        StreamFormat probeAudio = null;
        if (manifest.hasAdaptivePair()) {
            probeVideo = manifest.selectVideoFormat(StreamingManifest.AUTO, StreamingManifest.AUTO);
            probeAudio = manifest.selectAudioFormat(StreamingManifest.AUTO);
        } else if (!manifest.muxedFormats.isEmpty()) {
            probeVideo = manifest.selectBestMuxedFormat(StreamingManifest.AUTO);
        }

        if (probeVideo != null) {
            int vStart = probeGetStatus(probeVideo.url, userAgent, headers, "bytes=0-1023");
            int vDeep = vStart;
            if ((vStart == 200 || vStart == 206) && probeVideo.contentLength > 1_200_000L) {
                long offset = computeDeepProbeOffset(probeVideo.contentLength);
                vDeep = probeGetStatus(probeVideo.url, userAgent, headers, "bytes=" + offset + "-" + (offset + 1023L));
            }

            int aStart = 206;
            int aDeep = 206;
            if (probeAudio != null) {
                aStart = probeGetStatus(probeAudio.url, userAgent, headers, "bytes=0-1023");
                aDeep = aStart;
                if ((aStart == 200 || aStart == 206) && probeAudio.contentLength > 1_200_000L) {
                    long offset = computeDeepProbeOffset(probeAudio.contentLength);
                    aDeep = probeGetStatus(probeAudio.url, userAgent, headers, "bytes=" + offset + "-" + (offset + 1023L));
                }
            }

            if (probeNotes.length() > 0) probeNotes.append(" ");
            probeNotes.append("v0=").append(vStart).append(" vDeep=").append(vDeep)
                    .append(" a0=").append(aStart).append(" aDeep=").append(aDeep);

            directOk = (vStart == 200 || vStart == 206) && (aStart == 200 || aStart == 206);
            deepRangeOk = (vDeep == 200 || vDeep == 206) && (aDeep == 200 || aDeep == 206);
        }

        int score;
        boolean preferManifest = false;
        if (directOk && deepRangeOk) {
            score = 100;
        } else if (hlsOk) {
            score = 85;
            preferManifest = true;
        } else if (directOk) {
            score = 45; // Works for Shorts or initial chunk before 1MB/2MB cutoff
        } else if (!manifest.dashManifestUrl.isEmpty()) {
            score = 30;
            preferManifest = true;
        } else {
            score = 10;
        }

        Log.d(TAG, clientName + " probe result videoId=" + manifest.videoId
                + " score=" + score + " preferManifest=" + preferManifest + " [" + probeNotes + "]");

        StreamFetchResult result = new StreamFetchResult(
                clientName,
                manifest,
                details,
                userAgent,
                headers,
                Collections.emptyList(),
                preferManifest,
                probeNotes.toString()
        );
        return new ScoredCandidate(result, score, tieBreaker, probeNotes.toString());
    }

    private static long computeDeepProbeOffset(long contentLength) {
        // Test ~35% into the file so YouTube's ~10-15% un-tokenized cap is immediately exposed
        long thirtyFivePct = (long) (contentLength * 0.35);
        long minDeep = 1_200_000L;
        long maxValid = Math.max(minDeep, contentLength - 2048L);
        return Math.max(minDeep, Math.min(thirtyFivePct, maxValid));
    }

    private static ScoredCandidate queryAndProbeWebSafariWithPot(
            Context context, String apiKey, WebViewPoTokenProvider.CapturedToken token, String videoId, int tieBreaker
    ) {
        try {
            String safariUa = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15";
            JSONObject client = new JSONObject();
            client.put("clientName", "WEB");
            client.put("clientVersion", token.clientVersion.isEmpty() ? "2.20250312.01.00" : token.clientVersion);
            client.put("hl", "en");
            client.put("gl", "US");
            if (!token.visitorData.isEmpty()) client.put("visitorData", token.visitorData);

            JSONObject ctx = new JSONObject();
            ctx.put("client", client);

            JSONObject postData = new JSONObject();
            postData.put("context", ctx);
            postData.put("videoId", videoId);
            postData.put("contentCheckOk", true);
            postData.put("racyCheckOk", true);

            JSONObject sid = new JSONObject();
            sid.put("poToken", token.poToken);
            postData.put("serviceIntegrityDimensions", sid);

            if (token.signatureTimestamp > 0) {
                JSONObject cpc = new JSONObject();
                cpc.put("html5Preference", "HTML5_PREF_WANTS");
                cpc.put("signatureTimestamp", token.signatureTimestamp);
                JSONObject pbc = new JSONObject();
                pbc.put("contentPlaybackContext", cpc);
                postData.put("playbackContext", pbc);
            }

            Request.Builder rb = new Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?key=" + apiKey)
                    .post(RequestBody.create(postData.toString(), JSON_MEDIA_TYPE))
                    .header("User-Agent", safariUa)
                    .header("Content-Type", "application/json")
                    .header("Origin", "https://www.youtube.com")
                    .header("Referer", "https://www.youtube.com/")
                    .header("X-YouTube-Client-Name", "1");
            if (!token.visitorData.isEmpty()) rb.header("X-Goog-Visitor-Id", token.visitorData);

            Map<String, String> h = new HashMap<>();
            h.put("Origin", "https://www.youtube.com");
            h.put("Referer", "https://www.youtube.com/");
            return executeAndProbeCandidate(context, "WEB_SAFARI_POT", rb.build(), safariUa, h, videoId, tieBreaker, true);
        } catch (Exception e) {
            return null;
        }
    }

    private static ScoredCandidate queryAndProbeMwebWithPot(
            Context context, String apiKey, WebViewPoTokenProvider.CapturedToken token, String videoId, int tieBreaker
    ) {
        try {
            String ua = !token.userAgent.isEmpty()
                    ? token.userAgent
                    : "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36";
            JSONObject client = new JSONObject();
            client.put("clientName", "MWEB");
            client.put("clientVersion", "2.20250312.01.00");
            client.put("hl", "en");
            client.put("gl", "US");
            if (!token.visitorData.isEmpty()) client.put("visitorData", token.visitorData);

            JSONObject ctx = new JSONObject();
            ctx.put("client", client);

            JSONObject postData = new JSONObject();
            postData.put("context", ctx);
            postData.put("videoId", videoId);
            postData.put("contentCheckOk", true);
            postData.put("racyCheckOk", true);

            JSONObject sid = new JSONObject();
            sid.put("poToken", token.poToken);
            postData.put("serviceIntegrityDimensions", sid);

            if (token.signatureTimestamp > 0) {
                JSONObject cpc = new JSONObject();
                cpc.put("html5Preference", "HTML5_PREF_WANTS");
                cpc.put("signatureTimestamp", token.signatureTimestamp);
                JSONObject pbc = new JSONObject();
                pbc.put("contentPlaybackContext", cpc);
                postData.put("playbackContext", pbc);
            }

            Request.Builder rb = new Request.Builder()
                    .url("https://m.youtube.com/youtubei/v1/player?key=" + apiKey)
                    .post(RequestBody.create(postData.toString(), JSON_MEDIA_TYPE))
                    .header("User-Agent", ua)
                    .header("Content-Type", "application/json")
                    .header("Origin", "https://m.youtube.com")
                    .header("Referer", "https://m.youtube.com/")
                    .header("X-YouTube-Client-Name", "2");
            if (!token.visitorData.isEmpty()) rb.header("X-Goog-Visitor-Id", token.visitorData);

            Map<String, String> h = new HashMap<>();
            h.put("Origin", "https://m.youtube.com");
            h.put("Referer", "https://m.youtube.com/");
            return executeAndProbeCandidate(context, "MWEB_POT", rb.build(), ua, h, videoId, tieBreaker, true);
        } catch (Exception e) {
            return null;
        }
    }

    private static ScoredCandidate queryAndProbeIosWithPot(
            Context context, String apiKey, WebViewPoTokenProvider.CapturedToken token, String videoId, int tieBreaker
    ) {
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "IOS");
            client.put("clientVersion", "20.10.4");
            client.put("deviceMake", "Apple");
            client.put("deviceModel", "iPhone16,2");
            client.put("osName", "iPhone");
            client.put("osVersion", "18.3.2.22D82");
            client.put("hl", "en");
            client.put("gl", "US");
            if (!token.visitorData.isEmpty()) client.put("visitorData", token.visitorData);

            JSONObject ctx = new JSONObject();
            ctx.put("client", client);
            JSONObject postData = new JSONObject();
            postData.put("context", ctx);
            postData.put("videoId", videoId);
            postData.put("contentCheckOk", true);
            postData.put("racyCheckOk", true);

            JSONObject sid = new JSONObject();
            sid.put("poToken", token.poToken);
            postData.put("serviceIntegrityDimensions", sid);

            Request.Builder rb = new Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?key=" + apiKey)
                    .post(RequestBody.create(postData.toString(), JSON_MEDIA_TYPE))
                    .header("User-Agent", IOS_USER_AGENT)
                    .header("Content-Type", "application/json")
                    .header("X-YouTube-Client-Name", "5")
                    .header("X-YouTube-Client-Version", "20.10.4");
            if (!token.visitorData.isEmpty()) rb.header("X-Goog-Visitor-Id", token.visitorData);

            return executeAndProbeCandidate(context, "IOS_POT", rb.build(), IOS_USER_AGENT, null, videoId, tieBreaker, false);
        } catch (Exception e) {
            return null;
        }
    }

    private static ScoredCandidate queryAndProbeAndroidWithPot(
            Context context, String apiKey, WebViewPoTokenProvider.CapturedToken token, String videoId, int tieBreaker
    ) {
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "ANDROID");
            client.put("clientVersion", "20.10.38");
            client.put("androidSdkVersion", 30);
            client.put("osName", "Android");
            client.put("osVersion", "11");
            client.put("hl", "en");
            client.put("gl", "US");
            if (!token.visitorData.isEmpty()) client.put("visitorData", token.visitorData);

            JSONObject ctx = new JSONObject();
            ctx.put("client", client);
            JSONObject postData = new JSONObject();
            postData.put("context", ctx);
            postData.put("videoId", videoId);
            postData.put("contentCheckOk", true);
            postData.put("racyCheckOk", true);

            JSONObject sid = new JSONObject();
            sid.put("poToken", token.poToken);
            postData.put("serviceIntegrityDimensions", sid);

            Request.Builder rb = new Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?key=" + apiKey)
                    .post(RequestBody.create(postData.toString(), JSON_MEDIA_TYPE))
                    .header("User-Agent", ANDROID_USER_AGENT)
                    .header("Content-Type", "application/json")
                    .header("X-YouTube-Client-Name", "3")
                    .header("X-YouTube-Client-Version", "20.10.38");
            if (!token.visitorData.isEmpty()) rb.header("X-Goog-Visitor-Id", token.visitorData);

            return executeAndProbeCandidate(context, "ANDROID_POT", rb.build(), ANDROID_USER_AGENT, null, videoId, tieBreaker, false);
        } catch (Exception e) {
            return null;
        }
    }

    private static ScoredCandidate probeCapturedEmbedResponse(
            String videoId, WebViewPoTokenProvider.CapturedToken token, int tieBreaker
    ) {
        try {
            StreamingManifest manifest = StreamingDataParser.parse(videoId, token.playerResponse);
            Log.d(TAG, "EMBED_CAPTURED parsed videoId=" + videoId
                    + " video=" + manifest.videoFormats.size()
                    + " audio=" + manifest.audioFormats.size()
                    + " muxed=" + manifest.muxedFormats.size()
                    + " hls=" + !manifest.hlsManifestUrl.isEmpty()
                    + " dash=" + !manifest.dashManifestUrl.isEmpty());
            if (!manifest.hasAnyPlayableSource()) return null;
            JSONObject details = ParserSingleVideo.extractDetails(token.playerResponse);
            Map<String, String> h = new HashMap<>();
            h.put("Origin", "https://www.youtube.com");
            h.put("Referer", "https://www.youtube.com/");
            return probeAndScoreCandidate("EMBED_CAPTURED", manifest, details, token.userAgent, h, tieBreaker);
        } catch (Exception e) {
            return null;
        }
    }

    private static ScoredCandidate probeObservedWebViewMedia(
            String videoId, WebViewPoTokenProvider.CapturedToken token, int tieBreaker
    ) {
        try {
            String url = token.observedMediaUrl;
            if (url == null || url.isEmpty()) return null;
            android.net.Uri u = android.net.Uri.parse(url);
            boolean isHls = url.contains(".m3u8");
            JSONObject details = token.playerResponse != null
                    ? ParserSingleVideo.extractDetails(token.playerResponse) : null;

            StreamingManifest manifest;
            if (isHls) {
                manifest = new StreamingManifest(videoId, url, "", 0L, null, null, null);
            } else {
                int itag = 18;
                try {
                    String itStr = u.getQueryParameter("itag");
                    if (itStr != null && !itStr.isEmpty()) itag = Integer.parseInt(itStr);
                } catch (Exception ignored) {}
                long clen = 0L;
                try {
                    String clStr = u.getQueryParameter("clen");
                    if (clStr != null && !clStr.isEmpty()) clen = Long.parseLong(clStr);
                } catch (Exception ignored) {}
                String mime = u.getQueryParameter("mime");
                if (mime == null || mime.isEmpty()) mime = "video/mp4";
                StreamFormat fmt = new StreamFormat(
                        itag, url, mime, "MP4", "", "H.264",
                        640, 360, 30, "360p", "medium",
                        600_000L, clen, true, true, false,
                        2, 44100, "", "", "original", true
                );
                manifest = new StreamingManifest(
                        videoId, "", "", 0L,
                        java.util.Collections.singletonList(fmt), null, null
                );
            }
            Map<String, String> h = new HashMap<>();
            h.put("Origin", "https://m.youtube.com");
            h.put("Referer", "https://m.youtube.com/");
            return probeAndScoreCandidate("WEBVIEW_DIRECT", manifest, details, token.userAgent, h, tieBreaker);
        } catch (Exception e) {
            return null;
        }
    }

    private static int probeGetStatus(
            String url,
            String userAgent,
            Map<String, String> headers,
            String rangeHeader
    ) {
        if (url == null || url.isEmpty()) return -1;
        Request.Builder rb = new Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", userAgent != null ? userAgent : ANDROID_USER_AGENT);
        if (rangeHeader != null && !rangeHeader.isEmpty()) {
            rb.header("Range", rangeHeader);
        }
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    rb.header(entry.getKey(), entry.getValue());
                }
            }
        }
        try (Response resp = YoutubeRangeDataSource.getSharedMediaClient().newCall(rb.build()).execute()) {
            return resp.code();
        } catch (Exception e) {
            return -2;
        }
    }

    private static boolean hasDeepScore(List<ScoredCandidate> candidates) {
        for (ScoredCandidate sc : candidates) {
            if (sc.score >= 80) {
                return true;
            }
        }
        return false;
    }

    private static String extractVisitorData(JSONObject sessionContext) {
        if (sessionContext == null) return "";
        JSONObject client = sessionContext.optJSONObject("client");
        return client != null ? client.optString("visitorData", "") : "";
    }

    private static JSONObject mergeDetails(JSONObject primary, JSONObject secondary) {
        if (primary != null && !primary.optString("title", "").isEmpty()) {
            return primary;
        }
        return secondary != null ? secondary : primary;
    }

    private static String extractPlayabilityReason(JSONObject json) {
        if (json == null) return "";
        JSONObject playability = json.optJSONObject("playabilityStatus");
        if (playability == null) return "";
        String status = playability.optString("status", "");
        String reason = playability.optString("reason", "");
        if (!reason.isEmpty()) return reason;
        return status;
    }
}
