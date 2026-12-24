package com.miqu.android.thalamus.assistant;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.thalamus.HttpClientProvider;
import com.miqu.android.thalamus.ThalamusContract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Routes media playback requests to Miqu Watch (headless foreground service preferred,
 * Activity fallback second), falling back to YouTube / YouTube Music search if Watch is absent.
 */
final class MediaPlaybackRouter {

    private static final String TAG = "MediaPlaybackRouter";
    private static final Pattern VIDEO_ID_JSON_PATTERN = Pattern.compile("\"videoId\"\\s*:\\s*\"([A-Za-z0-9_-]{11})\"");

    static final int WATCH_LAUNCH_NONE = 0;
    static final int WATCH_LAUNCH_ACTIVITY = 1;
    static final int WATCH_LAUNCH_HEADLESS = 2;

    interface PlaybackCallback {
        void onAwaitingWatchFeedback(@NonNull String message);
        void onExternalAppLaunched();
        void onMessage(@NonNull String message);
    }

    private MediaPlaybackRouter() {
    }

    static boolean isWatchHeadlessAvailable(@NonNull Context context) {
        Intent serviceIntent = new Intent(ThalamusContract.WATCH_ACTION_PLAY_HEADLESS);
        serviceIntent.setClassName(ThalamusContract.WATCH_PACKAGE, ThalamusContract.WATCH_SERVICE_CLASS);
        return context.getPackageManager().resolveService(serviceIntent, 0) != null;
    }

    static boolean isWatchActivityAvailable(@NonNull Context context) {
        Intent watchIntent = new Intent(ThalamusContract.WATCH_ACTION_SEARCH_AND_PLAY);
        watchIntent.setPackage(ThalamusContract.WATCH_PACKAGE);
        return watchIntent.resolveActivity(context.getPackageManager()) != null;
    }

    @Nullable
    static Call play(
            @NonNull Context context,
            @NonNull String rawQuery,
            boolean isMusic,
            @NonNull PlaybackCallback callback) {
        String processedQuery = rawQuery.trim();
        if (processedQuery.isEmpty()) {
            callback.onMessage("Please specify what to play.");
            return null;
        }

        int launchMode = tryLaunchWatchApp(context, processedQuery);
        if (launchMode == WATCH_LAUNCH_HEADLESS) {
            callback.onAwaitingWatchFeedback("Asking Watch to play \"" + processedQuery + "\"...");
            return null;
        }
        if (launchMode == WATCH_LAUNCH_ACTIVITY) {
            callback.onExternalAppLaunched();
            return null;
        }

        // Watch is not installed/available — fall back to YouTube / YouTube Music.
        return searchForVideoId(processedQuery, videoId -> {
            if (videoId == null || videoId.isEmpty()) {
                callback.onMessage("Could not find a video for " + processedQuery);
                return;
            }
            String url = isMusic
                    ? "https://music.youtube.com/watch?v=" + videoId
                    : "https://m.youtube.com/watch?v=" + videoId;
            Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            browserIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(browserIntent);
                if (!isMusic) {
                    Toast.makeText(context, "Playing", Toast.LENGTH_SHORT).show();
                }
                callback.onExternalAppLaunched();
            } catch (Exception e) {
                callback.onMessage("Unable to open playback link: " + e.getMessage());
            }
        });
    }

    private static int tryLaunchWatchApp(@NonNull Context context, @NonNull String query) {
        // 1. Prefer covert headless playback via Watch's foreground MediaSessionService.
        Intent serviceIntent = new Intent(ThalamusContract.WATCH_ACTION_PLAY_HEADLESS);
        serviceIntent.setClassName(ThalamusContract.WATCH_PACKAGE, ThalamusContract.WATCH_SERVICE_CLASS);
        serviceIntent.putExtra(ThalamusContract.WATCH_EXTRA_QUERY, query);
        if (context.getPackageManager().resolveService(serviceIntent, 0) != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent);
                } else {
                    context.startService(serviceIntent);
                }
                return WATCH_LAUNCH_HEADLESS;
            } catch (Exception e) {
                Log.w(TAG, "Headless Watch service failed, falling back to activity", e);
            }
        }

        // 2. Fall back to Watch's MainActivity intent if headless service is unavailable.
        Intent watchIntent = new Intent(ThalamusContract.WATCH_ACTION_SEARCH_AND_PLAY);
        watchIntent.setPackage(ThalamusContract.WATCH_PACKAGE);
        watchIntent.putExtra(ThalamusContract.WATCH_EXTRA_QUERY, query);
        watchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (watchIntent.resolveActivity(context.getPackageManager()) != null) {
            try {
                context.startActivity(watchIntent);
                return WATCH_LAUNCH_ACTIVITY;
            } catch (Exception e) {
                Log.w(TAG, "Failed to launch Watch app, falling back", e);
            }
        }
        return WATCH_LAUNCH_NONE;
    }

    private interface VideoIdCallback {
        void onVideoIdFound(@Nullable String videoId);
    }

    @NonNull
    private static Call searchForVideoId(@NonNull String query, @NonNull VideoIdCallback callback) {
        String url = "https://m.youtube.com/results?sp=mAEA&search_query=" + Uri.encode(query);
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build();
        Call call = HttpClientProvider.getClient().newCall(request);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call c, @NonNull IOException e) {
                if (c.isCanceled()) return;
                new Handler(Looper.getMainLooper()).post(() -> callback.onVideoIdFound(null));
            }

            @Override
            public void onResponse(@NonNull Call c, @NonNull Response response) {
                if (c.isCanceled()) return;
                String videoId = null;
                try (ResponseBody body = response.body()) {
                    if (response.isSuccessful() && body != null) {
                        List<String> videoIds = extractVideoIds(body.string());
                        if (!videoIds.isEmpty() && !videoIds.get(0).isEmpty()) {
                            videoId = videoIds.get(0);
                        }
                    }
                } catch (Exception ignored) {
                }
                final String foundId = videoId;
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (!c.isCanceled()) {
                        callback.onVideoIdFound(foundId);
                    }
                });
            }
        });
        return call;
    }

    @NonNull
    private static List<String> extractVideoIds(@NonNull String response) {
        List<String> videoIds = new ArrayList<>();
        String[] parts = response.split("/vi\\\\/");
        for (int i = 1; i < parts.length; i++) {
            String[] subParts = parts[i].split("\\\\");
            if (subParts.length > 0 && !subParts[0].isEmpty()) {
                videoIds.add(subParts[0]);
            }
        }
        if (videoIds.isEmpty()) {
            Matcher matcher = VIDEO_ID_JSON_PATTERN.matcher(response);
            if (matcher.find()) {
                videoIds.add(matcher.group(1));
            }
        }
        return videoIds;
    }
}
