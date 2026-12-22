package com.anis.android.watch.scrappers.dataapi;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Official YouTube Data API v3 client used by Good Citizen mode.
 * Never scrapes HTML and never calls unofficial {@code youtubei} endpoints.
 */
public final class YouTubeDataApiClient {

    public static final String PREF_KEY_API_KEY = "pref_youtube_data_api_key";

    private static final String BASE_URL = "https://www.googleapis.com/youtube/v3";
    private static final int DEFAULT_MAX_RESULTS = 25;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static volatile OkHttpClient httpClient;

    public interface ResultCallback {
        void onSuccess(@NonNull JSONObject result);
        void onError(@NonNull Exception e);
    }

    private YouTubeDataApiClient() {
    }

    @NonNull
    public static String getConfiguredApiKey(@Nullable Context context) {
        if (context == null) return "";
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
        return getConfiguredApiKey(prefs);
    }

    @NonNull
    public static String getConfiguredApiKey(@Nullable SharedPreferences prefs) {
        if (prefs == null) return "";
        String raw = prefs.getString(PREF_KEY_API_KEY, "");
        return raw != null ? raw.trim() : "";
    }

    public static boolean hasApiKey(@Nullable Context context) {
        return !getConfiguredApiKey(context).isEmpty();
    }

    /**
     * Searches YouTube via {@code search.list} (100 units), then enriches durations/views via
     * batched {@code videos.list} (1 unit) and channel avatars via batched {@code channels.list} (1 unit).
     */
    public static void fetchFeedOrSearch(
            @NonNull String apiKey,
            @NonNull String query,
            @Nullable String pageToken,
            @NonNull ResultCallback callback
    ) {
        Uri.Builder uri = Uri.parse(BASE_URL + "/search").buildUpon()
                .appendQueryParameter("part", "snippet")
                .appendQueryParameter("type", "video")
                .appendQueryParameter("maxResults", String.valueOf(DEFAULT_MAX_RESULTS))
                .appendQueryParameter("q", query.trim())
                .appendQueryParameter("key", apiKey.trim());
        if (pageToken != null && !pageToken.trim().isEmpty()) {
            uri.appendQueryParameter("pageToken", pageToken.trim());
        }

        enqueueJsonGet(uri.build().toString(), new ResultCallback() {
            @Override
            public void onSuccess(@NonNull JSONObject searchJson) {
                String videoIds = YouTubeDataApiMapper.collectSearchVideoIds(searchJson);
                String channelIds = YouTubeDataApiMapper.collectChannelIds(searchJson);
                if (videoIds.isEmpty()) {
                    deliverMappedSearch(searchJson, null, null, callback);
                    return;
                }
                fetchVideosBatch(apiKey, videoIds, new ResultCallback() {
                    @Override
                    public void onSuccess(@NonNull JSONObject videosJson) {
                        if (channelIds.isEmpty()) {
                            deliverMappedSearch(searchJson, videosJson, null, callback);
                            return;
                        }
                        fetchChannelsBatch(apiKey, channelIds, new ResultCallback() {
                            @Override
                            public void onSuccess(@NonNull JSONObject channelsJson) {
                                deliverMappedSearch(searchJson, videosJson, channelsJson, callback);
                            }

                            @Override
                            public void onError(@NonNull Exception e) {
                                // Still show results even if avatar enrichment fails.
                                deliverMappedSearch(searchJson, videosJson, null, callback);
                            }
                        });
                    }

                    @Override
                    public void onError(@NonNull Exception e) {
                        // Still show search snippets even if stats enrichment fails.
                        deliverMappedSearch(searchJson, null, null, callback);
                    }
                });
            }

            @Override
            public void onError(@NonNull Exception e) {
                postError(callback, e);
            }
        });
    }

    /**
     * Loads popular videos via {@code videos.list?chart=mostPopular} (only 1 quota unit!),
     * optionally enriched with channel avatars via {@code channels.list} (1 unit).
     */
    public static void fetchPopularVideos(
            @NonNull String apiKey,
            @Nullable String pageToken,
            @NonNull ResultCallback callback
    ) {
        String regionCode = resolveRegionCode();
        Uri.Builder uri = Uri.parse(BASE_URL + "/videos").buildUpon()
                .appendQueryParameter("part", "snippet,contentDetails,statistics")
                .appendQueryParameter("chart", "mostPopular")
                .appendQueryParameter("maxResults", String.valueOf(DEFAULT_MAX_RESULTS))
                .appendQueryParameter("regionCode", regionCode)
                .appendQueryParameter("key", apiKey.trim());
        if (pageToken != null && !pageToken.trim().isEmpty()) {
            uri.appendQueryParameter("pageToken", pageToken.trim());
        }

        enqueueJsonGet(uri.build().toString(), new ResultCallback() {
            @Override
            public void onSuccess(@NonNull JSONObject videosJson) {
                String channelIds = YouTubeDataApiMapper.collectChannelIds(videosJson);
                if (channelIds.isEmpty()) {
                    deliverMappedPopular(videosJson, null, callback);
                    return;
                }
                fetchChannelsBatch(apiKey, channelIds, new ResultCallback() {
                    @Override
                    public void onSuccess(@NonNull JSONObject channelsJson) {
                        deliverMappedPopular(videosJson, channelsJson, callback);
                    }

                    @Override
                    public void onError(@NonNull Exception e) {
                        deliverMappedPopular(videosJson, null, callback);
                    }
                });
            }

            @Override
            public void onError(@NonNull Exception e) {
                postError(callback, e);
            }
        });
    }

    /**
     * Fetches full metadata for a single video via {@code videos.list} (1 quota unit).
     * Used by {@code GoodCitizenPipe} when tapping "More" or opening from History.
     */
    public static void fetchVideoDetails(
            @NonNull String apiKey,
            @NonNull String videoId,
            @NonNull ResultCallback callback
    ) {
        String url = Uri.parse(BASE_URL + "/videos").buildUpon()
                .appendQueryParameter("part", "snippet,contentDetails,statistics")
                .appendQueryParameter("id", videoId.trim())
                .appendQueryParameter("key", apiKey.trim())
                .build()
                .toString();

        enqueueJsonGet(url, new ResultCallback() {
            @Override
            public void onSuccess(@NonNull JSONObject json) {
                try {
                    JSONObject mapped = YouTubeDataApiMapper.mapSingleVideoDetails(json, videoId);
                    postSuccess(callback, mapped);
                } catch (Exception e) {
                    postError(callback, e);
                }
            }

            @Override
            public void onError(@NonNull Exception e) {
                postError(callback, e);
            }
        });
    }

    private static void fetchVideosBatch(
            @NonNull String apiKey,
            @NonNull String commaSeparatedIds,
            @NonNull ResultCallback callback
    ) {
        String url = Uri.parse(BASE_URL + "/videos").buildUpon()
                .appendQueryParameter("part", "contentDetails,statistics")
                .appendQueryParameter("id", commaSeparatedIds)
                .appendQueryParameter("key", apiKey.trim())
                .build()
                .toString();
        enqueueJsonGet(url, callback);
    }

    private static void fetchChannelsBatch(
            @NonNull String apiKey,
            @NonNull String commaSeparatedChannelIds,
            @NonNull ResultCallback callback
    ) {
        String url = Uri.parse(BASE_URL + "/channels").buildUpon()
                .appendQueryParameter("part", "snippet")
                .appendQueryParameter("id", commaSeparatedChannelIds)
                .appendQueryParameter("key", apiKey.trim())
                .build()
                .toString();
        enqueueJsonGet(url, callback);
    }

    private static void deliverMappedSearch(
            @NonNull JSONObject searchJson,
            @Nullable JSONObject videosJson,
            @Nullable JSONObject channelsJson,
            @NonNull ResultCallback callback
    ) {
        try {
            JSONObject mapped = YouTubeDataApiMapper.mapSearchResponse(
                    searchJson, videosJson, channelsJson, System.currentTimeMillis());
            postSuccess(callback, mapped);
        } catch (Exception e) {
            postError(callback, e);
        }
    }

    private static void deliverMappedPopular(
            @NonNull JSONObject videosJson,
            @Nullable JSONObject channelsJson,
            @NonNull ResultCallback callback
    ) {
        try {
            JSONObject mapped = YouTubeDataApiMapper.mapPopularVideosResponse(
                    videosJson, channelsJson, System.currentTimeMillis());
            postSuccess(callback, mapped);
        } catch (Exception e) {
            postError(callback, e);
        }
    }

    private static void enqueueJsonGet(@NonNull String url, @NonNull ResultCallback callback) {
        Request request = new Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .build();

        getClient().newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                callback.onError(e);
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                try (ResponseBody body = response.body()) {
                    String raw = body != null ? body.string() : "";
                    if (!response.isSuccessful()) {
                        String msg = YouTubeDataApiMapper.extractErrorMessage(response.code(), raw);
                        callback.onError(new IOException(msg));
                        return;
                    }
                    callback.onSuccess(new JSONObject(raw));
                } catch (Exception e) {
                    callback.onError(e);
                }
            }
        });
    }

    private static void postSuccess(@NonNull ResultCallback callback, @NonNull JSONObject result) {
        MAIN_HANDLER.post(() -> callback.onSuccess(result));
    }

    private static void postError(@NonNull ResultCallback callback, @NonNull Exception error) {
        MAIN_HANDLER.post(() -> callback.onError(error));
    }

    @NonNull
    private static String resolveRegionCode() {
        String country = Locale.getDefault().getCountry();
        if (country != null && country.length() == 2) {
            return country.toUpperCase(Locale.US);
        }
        return "US";
    }

    @NonNull
    private static OkHttpClient getClient() {
        if (httpClient == null) {
            synchronized (YouTubeDataApiClient.class) {
                if (httpClient == null) {
                    httpClient = new OkHttpClient.Builder()
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(15, TimeUnit.SECONDS)
                            .writeTimeout(15, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return httpClient;
    }
}
