package com.miqu.android.recitation.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.miqu.android.recitation.model.Reciter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Manages cached and online reciter & bitrate availability from AlQuran Cloud and Islamic Network CDN.
 */
public final class ReciterCatalogRepository {

    public static final int[] KNOWN_BITRATES_DESC = {192, 128, 64, 48, 40, 32};

    private static final String TAG = "ReciterCatalogRepo";
    private static final String PREFS_NAME = "reciter_catalog_cache";
    private static final String KEY_ARABIC_JSON = "arabic_reciters_json";
    private static final String KEY_TRANSLATION_JSON = "translation_reciters_json";
    private static final String KEY_BITRATES_PREFIX = "bitrates_";
    private static final String EDITIONS_API_URL = "https://api.alquran.cloud/v1/edition?format=audio";
    private static final int TIMEOUT_MS = 4500;

    private static final ExecutorService NETWORK_EXECUTOR = Executors.newCachedThreadPool();
    private static volatile Handler mainHandler;

    private static void postToMain(Runnable runnable) {
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }
        mainHandler.post(runnable);
    }

    public static final class CatalogResult {
        public final List<Reciter> arabicReciters;
        public final List<Reciter> translationReciters;
        public final boolean fromNetwork;

        public CatalogResult(List<Reciter> arabicReciters, List<Reciter> translationReciters, boolean fromNetwork) {
            this.arabicReciters = arabicReciters;
            this.translationReciters = translationReciters;
            this.fromNetwork = fromNetwork;
        }
    }

    public interface Callback<T> {
        void onResult(T result);
    }

    private ReciterCatalogRepository() {}

    public static List<Reciter> getArabicReciters(Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        List<Reciter> cached = parseReciterList(prefs.getString(KEY_ARABIC_JSON, null), false);
        return cached.isEmpty() ? new ArrayList<>(Reciter.ARABIC_RECITERS) : cached;
    }

    public static List<Reciter> getTranslationReciters(Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        List<Reciter> cached = parseReciterList(prefs.getString(KEY_TRANSLATION_JSON, null), true);
        return cached.isEmpty() ? new ArrayList<>(Reciter.TRANSLATION_RECITERS) : cached;
    }

    public static Reciter findReciterById(Context context, String identifier) {
        if (identifier != null) {
            for (Reciter r : getArabicReciters(context)) {
                if (r.identifier.equals(identifier)) return r;
            }
            for (Reciter r : getTranslationReciters(context)) {
                if (r.identifier.equals(identifier)) return r;
            }
        }
        return Reciter.getReciter(identifier);
    }

    /**
     * Returns cached bitrates for {@code reciterId}, or an empty list if none have been probed yet.
     */
    public static List<Integer> getCachedBitratesIfPresent(Context context, String reciterId) {
        if (reciterId == null || reciterId.isEmpty()) return Collections.emptyList();
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_BITRATES_PREFIX + reciterId, null);
        if (raw != null && !raw.isEmpty()) {
            List<Integer> parsed = new ArrayList<>();
            for (String part : raw.split(",")) {
                try {
                    int val = Integer.parseInt(part.trim());
                    if (val > 0) parsed.add(val);
                } catch (NumberFormatException ignored) {
                }
            }
            if (!parsed.isEmpty()) return parsed;
        }
        return Collections.emptyList();
    }

    public static List<Integer> getCachedBitrates(Context context, String reciterId) {
        List<Integer> cached = getCachedBitratesIfPresent(context, reciterId);
        if (!cached.isEmpty()) return cached;
        return Arrays.asList(192, 128, 64, 48, 40, 32);
    }

    public static int pickBestBitrate(List<Integer> available, int preferred, int fallback) {
        int target = preferred > 0 ? preferred : (fallback > 0 ? fallback : 128);
        if (available == null || available.isEmpty()) return target;
        if (available.contains(target)) return target;
        int best = available.get(0);
        int bestDiff = Math.abs(best - target);
        for (int br : available) {
            int diff = Math.abs(br - target);
            if (diff < bestDiff) {
                best = br;
                bestDiff = diff;
            }
        }
        return best;
    }

    /**
     * Resolves the best known bitrate for immediate playback without blocking on network.
     * Uses probed/cached bitrates if present, otherwise falls back to {@code preferred} or {@code reciterFallback}.
     */
    public static int resolveBitrateForPlayback(
            Context context,
            String reciterId,
            int preferred,
            int reciterFallback) {
        List<Integer> cached = getCachedBitratesIfPresent(context, reciterId);
        if (!cached.isEmpty()) {
            return pickBestBitrate(cached, preferred, reciterFallback);
        }
        if (preferred > 0) return preferred;
        return reciterFallback > 0 ? reciterFallback : 128;
    }

    /**
     * Picks the next untried fallback bitrate from {@code available} after a playback failure,
     * or {@code -1} if none remain.
     */
    public static int pickNextFallbackBitrate(
            int preferred,
            int reciterFallback,
            List<Integer> available,
            Set<Integer> tried) {
        if (available == null || available.isEmpty()) return -1;
        List<Integer> remaining = new ArrayList<>();
        for (int br : available) {
            if (tried == null || !tried.contains(br)) {
                remaining.add(br);
            }
        }
        if (remaining.isEmpty()) return -1;
        return pickBestBitrate(remaining, preferred, reciterFallback);
    }

    public static void syncCatalog(Context context, Callback<CatalogResult> callback) {
        final Context appCtx = context.getApplicationContext();
        NETWORK_EXECUTOR.execute(() -> {
            CatalogResult result = fetchAndCacheCatalog(appCtx);
            if (result == null) {
                result = new CatalogResult(
                        getArabicReciters(appCtx),
                        getTranslationReciters(appCtx),
                        false);
            }
            final CatalogResult finalResult = result;
            postToMain(() -> callback.onResult(finalResult));
        });
    }

    public static void probeAvailableBitrates(
            Context context,
            String reciterId,
            Callback<List<Integer>> callback) {
        final Context appCtx = context.getApplicationContext();
        NETWORK_EXECUTOR.execute(() -> {
            List<Integer> available = probeBitratesSync(reciterId);
            if (!available.isEmpty()) {
                cacheBitrates(appCtx, reciterId, available);
            } else {
                available = getCachedBitrates(appCtx, reciterId);
            }
            final List<Integer> finalList = available;
            postToMain(() -> callback.onResult(finalList));
        });
    }

    /**
     * Probes supported bitrates and returns only verified/cached bitrates (or empty if unavailable).
     */
    public static void probeBitratesStrict(
            Context context,
            String reciterId,
            Callback<List<Integer>> callback) {
        final Context appCtx = context.getApplicationContext();
        NETWORK_EXECUTOR.execute(() -> {
            List<Integer> available = probeBitratesSync(reciterId);
            if (!available.isEmpty()) {
                cacheBitrates(appCtx, reciterId, available);
            } else {
                available = getCachedBitratesIfPresent(appCtx, reciterId);
            }
            final List<Integer> finalList = available;
            postToMain(() -> callback.onResult(finalList));
        });
    }

    private static CatalogResult fetchAndCacheCatalog(Context appCtx) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(EDITIONS_API_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;

            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
            }

            JSONObject root = new JSONObject(sb.toString());
            JSONArray data = root.optJSONArray("data");
            if (data == null || data.length() == 0) return null;

            Map<String, Reciter> arabicMap = new LinkedHashMap<>();
            for (Reciter builtin : Reciter.ARABIC_RECITERS) {
                arabicMap.put(builtin.identifier, builtin);
            }
            Map<String, Reciter> transMap = new LinkedHashMap<>();
            for (Reciter builtin : Reciter.TRANSLATION_RECITERS) {
                transMap.put(builtin.identifier, builtin);
            }

            List<Reciter> extraArabic = new ArrayList<>();
            List<Reciter> extraTrans = new ArrayList<>();

            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("identifier", "").trim();
                String lang = item.optString("language", "ar").trim();
                String type = item.optString("type", "").trim();
                String engName = item.optString("englishName", "").trim();
                String nativeName = item.optString("name", "").trim();
                if (id.isEmpty()) continue;
                // Only verse-by-verse and translation audio editions have per-ayah CDN files.
                if ("surahbysurah".equalsIgnoreCase(type)) continue;

                String displayName = !engName.isEmpty() ? engName : (!nativeName.isEmpty() ? nativeName : id);
                boolean isTranslation = !"ar".equalsIgnoreCase(lang);

                if (!isTranslation) {
                    if (!arabicMap.containsKey(id)) {
                        extraArabic.add(new Reciter(displayName, id, 64, false));
                    }
                } else {
                    if (!transMap.containsKey(id)) {
                        String labeled = displayName + " (" + lang.toUpperCase(Locale.ROOT) + ")";
                        extraTrans.add(new Reciter(labeled, id, 64, true));
                    }
                }
            }

            Comparator<Reciter> byName = (a, b) -> a.name.compareToIgnoreCase(b.name);
            Collections.sort(extraArabic, byName);
            Collections.sort(extraTrans, byName);

            List<Reciter> mergedArabic = new ArrayList<>(arabicMap.values());
            mergedArabic.addAll(extraArabic);

            List<Reciter> mergedTrans = new ArrayList<>(transMap.values());
            mergedTrans.addAll(extraTrans);

            SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit()
                    .putString(KEY_ARABIC_JSON, serializeReciterList(mergedArabic))
                    .putString(KEY_TRANSLATION_JSON, serializeReciterList(mergedTrans))
                    .apply();

            return new CatalogResult(mergedArabic, mergedTrans, true);
        } catch (Exception e) {
            Log.w(TAG, "Failed to sync reciter catalog", e);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static List<Integer> probeBitratesSync(String reciterId) {
        if (reciterId == null || reciterId.isEmpty()) return Collections.emptyList();
        final Map<Integer, Boolean> results = Collections.synchronizedMap(new HashMap<>());
        final CountDownLatch latch = new CountDownLatch(KNOWN_BITRATES_DESC.length);
        for (int br : KNOWN_BITRATES_DESC) {
            NETWORK_EXECUTOR.execute(() -> {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL("https://cdn.islamic.network/quran/audio/" + br + "/" + reciterId + "/1.mp3");
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("HEAD");
                    conn.setConnectTimeout(TIMEOUT_MS);
                    conn.setReadTimeout(TIMEOUT_MS);
                    results.put(br, conn.getResponseCode() == HttpURLConnection.HTTP_OK);
                } catch (Exception e) {
                    results.put(br, false);
                } finally {
                    if (conn != null) conn.disconnect();
                    latch.countDown();
                }
            });
        }
        try {
            latch.await(TIMEOUT_MS + 1000L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }

        List<Integer> available = new ArrayList<>();
        for (int br : KNOWN_BITRATES_DESC) {
            if (Boolean.TRUE.equals(results.get(br))) {
                available.add(br);
            }
        }
        return available;
    }

    private static void cacheBitrates(Context appCtx, String reciterId, List<Integer> bitrates) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bitrates.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(bitrates.get(i));
        }
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_BITRATES_PREFIX + reciterId, sb.toString())
                .apply();
    }

    private static String serializeReciterList(List<Reciter> list) {
        JSONArray arr = new JSONArray();
        for (Reciter r : list) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("name", r.name);
                obj.put("id", r.identifier);
                obj.put("bitrate", r.bitrate);
                obj.put("trans", r.isTranslation);
                arr.put(obj);
            } catch (Exception ignored) {
            }
        }
        return arr.toString();
    }

    private static List<Reciter> parseReciterList(String json, boolean defaultTranslation) {
        if (json == null || json.isEmpty()) return Collections.emptyList();
        List<Reciter> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String name = obj.optString("name", "");
                String id = obj.optString("id", "");
                int bitrate = obj.optInt("bitrate", 64);
                boolean isTrans = obj.optBoolean("trans", defaultTranslation);
                if (!name.isEmpty() && !id.isEmpty()) {
                    list.add(new Reciter(name, id, bitrate, isTrans));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to parse cached reciters", e);
        }
        return list;
    }
}
