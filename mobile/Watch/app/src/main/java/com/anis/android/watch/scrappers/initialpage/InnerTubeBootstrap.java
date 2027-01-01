package com.anis.android.watch.scrappers.initialpage;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.anis.android.watch.home.homeutils.HomeFeedCache;
import com.anis.android.watch.scrappers.commonUtils.ScrapperHttpClient;

import org.json.JSONObject;

/**
 * Lazily bootstraps InnerTube session credentials ({@code INNERTUBE_API_KEY} and
 * {@code INNERTUBE_CONTEXT}) on demand when missing — for example after switching from
 * Good Citizen mode (Data API v3 cache) to Moderate or Nerdy mode without refreshing the feed.
 */
public final class InnerTubeBootstrap {

    private static final String TAG = "InnerTubeBootstrap";
    private static final String BOOTSTRAP_URL = "https://m.youtube.com/";

    public interface Callback {
        void onReady(@NonNull String apiKey, @Nullable JSONObject innerTubeContext);
        void onError(@NonNull Exception error);
    }

    private InnerTubeBootstrap() {}

    public static void ensureCredentials(
            @Nullable Context context,
            @Nullable String currentApiKey,
            @Nullable JSONObject currentContext,
            @NonNull Callback callback
    ) {
        if (currentApiKey != null && !currentApiKey.trim().isEmpty()) {
            JSONObject ctx = currentContext != null ? currentContext : HomeFeedCache.getInnerTubeContext();
            callback.onReady(currentApiKey.trim(), ctx);
            return;
        }

        String cachedKey = HomeFeedCache.getInnerTubeApiKey();
        if (cachedKey != null && !cachedKey.trim().isEmpty()) {
            JSONObject cachedCtx = currentContext != null ? currentContext : HomeFeedCache.getInnerTubeContext();
            callback.onReady(cachedKey.trim(), cachedCtx);
            return;
        }

        if (context == null) {
            callback.onError(new IllegalStateException("InnerTube API key is not ready yet"));
            return;
        }

        final Context appContext = context.getApplicationContext();
        Log.d(TAG, "Bootstrapping InnerTube credentials lazily from " + BOOTSTRAP_URL);
        // HttpGet.fetch deduplicates concurrent GET requests for the same URL via ScrapperHttpClient.
        HttpGet.fetch(appContext, BOOTSTRAP_URL, new HttpGet.Callback() {
            @Override
            public void onSuccess(String html) {
                try {
                    JSONObject ytcfg = YtcfgExtractor.extractAndDecodeYtCfg(html);
                    ScrapperHttpClient.updateSessionMetadata(ytcfg);
                    String apiKey = ytcfg != null ? ytcfg.optString("INNERTUBE_API_KEY", "").trim() : "";
                    JSONObject innerTubeContext = ytcfg != null ? ytcfg.optJSONObject("INNERTUBE_CONTEXT") : null;
                    if (apiKey.isEmpty()) {
                        callback.onError(new IllegalStateException("Could not extract InnerTube API key"));
                        return;
                    }
                    HomeFeedCache.saveInnerTubeCredentials(innerTubeContext, apiKey);
                    callback.onReady(apiKey, innerTubeContext);
                } catch (Exception e) {
                    callback.onError(e);
                }
            }

            @Override
            public void onError(Exception e) {
                callback.onError(e != null ? e : new IllegalStateException("Failed to fetch InnerTube session"));
            }
        });
    }
}
