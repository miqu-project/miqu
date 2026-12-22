package com.anis.android.watch.nativeplayer;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.preference.PreferenceManager;

import com.anis.android.watch.R;
import com.anis.android.watch.home.activity.MainActivity;

import org.json.JSONObject;

/**
 * Media3 MediaSessionService binding the active ExoPlayer instance to OS lockscreen,
 * foreground media notification, and Bluetooth hardware controls without extra YouTube network requests.
 * Also hosts the process-scoped main NativeExoPlayerController + session metadata so background
 * playback survives Activity destruction and restores cleanly into Mini Player + Feed.
 */
@OptIn(markerClass = UnstableApi.class)
public class NativePlaybackService extends MediaSessionService {

    private static final String TAG = "NativePlaybackService";

    public static final class SessionSnapshot {
        public String videoId = "";
        public String title = "";
        public String channelName = "";
        public String thumbnailUrl = "";
        public JSONObject videoDetails = null;
        public boolean openMiniPlayerOnReturn = false;
        public boolean restoreVideoOnExpand = false;
    }

    private static volatile NativeExoPlayerController sharedMainController;
    private static final SessionSnapshot sessionSnapshot = new SessionSnapshot();

    private static volatile Player activePlayer;
    private static volatile NativePlaybackService runningInstance;

    private MediaSession mediaSession;

    @NonNull
    public static synchronized NativeExoPlayerController obtainMainController(
            @NonNull Context context,
            @NonNull SharedPreferences prefs,
            @NonNull NativeExoPlayerController.NativePlayerListener listener
    ) {
        if (sharedMainController == null) {
            sharedMainController = new NativeExoPlayerController(
                    context.getApplicationContext(),
                    prefs,
                    listener
            );
            sharedMainController.setAllowAudioOnly(true);
            sharedMainController.setMediaSessionEnabled(true);
        } else {
            sharedMainController.setPlayerListener(listener);
        }
        return sharedMainController;
    }

    public static synchronized void clearSharedMainControllerIfSame(
            @NonNull NativeExoPlayerController controller
    ) {
        if (sharedMainController == controller) {
            sharedMainController = null;
        }
    }

    public static synchronized boolean hasRecoverableMainSession() {
        return sharedMainController != null
                && sharedMainController.hasLoadedStream()
                && !sessionSnapshot.videoId.isEmpty();
    }

    public static synchronized boolean shouldPreserveControllerOnDestroy(@NonNull SharedPreferences prefs) {
        if (!hasRecoverableMainSession()) return false;
        boolean bgAllowed = sessionSnapshot.openMiniPlayerOnReturn
                || prefs.getBoolean("pref_background_playback", true);
        return bgAllowed && sharedMainController.isPlaying();
    }

    public static synchronized void updateMainSessionMetadata(
            @Nullable String videoId,
            @Nullable String title,
            @Nullable String channelName,
            @Nullable String thumbnailUrl,
            @Nullable JSONObject details
    ) {
        if (videoId != null) sessionSnapshot.videoId = videoId;
        if (title != null && !title.isEmpty()) sessionSnapshot.title = title;
        if (channelName != null && !channelName.isEmpty()) sessionSnapshot.channelName = channelName;
        if (thumbnailUrl != null && !thumbnailUrl.isEmpty()) sessionSnapshot.thumbnailUrl = thumbnailUrl;
        if (details != null) sessionSnapshot.videoDetails = details;
    }

    public static synchronized void markPipAudioHandoff(boolean restoreVideoOnExpand) {
        sessionSnapshot.openMiniPlayerOnReturn = true;
        sessionSnapshot.restoreVideoOnExpand = restoreVideoOnExpand;
    }

    public static synchronized void clearPipReturnFlags() {
        sessionSnapshot.openMiniPlayerOnReturn = false;
        sessionSnapshot.restoreVideoOnExpand = false;
    }

    public static synchronized void clearMainSessionState() {
        sessionSnapshot.videoId = "";
        sessionSnapshot.title = "";
        sessionSnapshot.channelName = "";
        sessionSnapshot.thumbnailUrl = "";
        sessionSnapshot.videoDetails = null;
        sessionSnapshot.openMiniPlayerOnReturn = false;
        sessionSnapshot.restoreVideoOnExpand = false;
    }

    @NonNull
    public static synchronized SessionSnapshot getSessionSnapshot() {
        SessionSnapshot copy = new SessionSnapshot();
        copy.videoId = sessionSnapshot.videoId;
        copy.title = sessionSnapshot.title;
        copy.channelName = sessionSnapshot.channelName;
        copy.thumbnailUrl = sessionSnapshot.thumbnailUrl;
        copy.videoDetails = sessionSnapshot.videoDetails;
        copy.openMiniPlayerOnReturn = sessionSnapshot.openMiniPlayerOnReturn;
        copy.restoreVideoOnExpand = sessionSnapshot.restoreVideoOnExpand;
        return copy;
    }

    public static synchronized boolean consumeOpenMiniPlayerOnReturn() {
        boolean v = sessionSnapshot.openMiniPlayerOnReturn;
        sessionSnapshot.openMiniPlayerOnReturn = false;
        return v;
    }

    public static synchronized boolean consumeRestoreVideoOnExpand() {
        boolean v = sessionSnapshot.restoreVideoOnExpand;
        sessionSnapshot.restoreVideoOnExpand = false;
        return v;
    }

    public static void attachPlayer(@NonNull Context context, @NonNull Player player) {
        activePlayer = player;
        NativePlaybackService instance = runningInstance;
        if (instance != null) {
            instance.ensureSession();
            return;
        }
        try {
            Intent intent = new Intent(context.getApplicationContext(), NativePlaybackService.class);
            context.getApplicationContext().startService(intent);
        } catch (Exception e) {
            Log.w(TAG, "Unable to start NativePlaybackService: " + e.getMessage());
        }
    }

    public static void detachAndStop(@NonNull Context context) {
        activePlayer = null;
        NativePlaybackService instance = runningInstance;
        if (instance != null) {
            instance.releaseSession();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                instance.stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                //noinspection deprecation
                instance.stopForeground(true);
            }
            instance.stopSelf();
        } else {
            try {
                context.getApplicationContext().stopService(
                        new Intent(context.getApplicationContext(), NativePlaybackService.class));
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        runningInstance = this;
        DefaultMediaNotificationProvider notificationProvider =
                new DefaultMediaNotificationProvider.Builder(this).build();
        notificationProvider.setSmallIcon(R.drawable.ic_headphones);
        setMediaNotificationProvider(notificationProvider);
        ensureSession();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        if (mediaSession == null) {
            ensureSession();
        }
        return super.onStartCommand(intent, flags, startId);
    }

    private void ensureSession() {
        Player player = activePlayer;
        if (player == null) {
            return;
        }
        boolean sessionChanged = false;
        if (mediaSession == null) {
            Intent launchIntent = new Intent(this, MainActivity.class);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent sessionActivity = PendingIntent.getActivity(this, 0, launchIntent, pendingFlags);

            mediaSession = new MediaSession.Builder(this, player)
                    .setSessionActivity(sessionActivity)
                    .build();
            addSession(mediaSession);
            sessionChanged = true;
        } else if (mediaSession.getPlayer() != player) {
            mediaSession.setPlayer(player);
            sessionChanged = true;
        }
        // Only trigger an explicit notification refresh when creating/rebinding the session;
        // calling onUpdateNotification inside every onStartCommand loops because Media3's
        // startForeground() itself dispatches startForegroundService -> onStartCommand.
        if (sessionChanged && (player.isPlaying() || player.getPlayWhenReady())) {
            onUpdateNotification(mediaSession, true);
        }
    }

    @Nullable
    @Override
    public MediaSession onGetSession(@NonNull MediaSession.ControllerInfo controllerInfo) {
        ensureSession();
        return mediaSession;
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        boolean bgEnabled = sessionSnapshot.openMiniPlayerOnReturn
                || prefs.getBoolean("pref_background_playback", true);
        Player player = mediaSession != null ? mediaSession.getPlayer() : activePlayer;
        if (!bgEnabled || player == null || !player.getPlayWhenReady()) {
            if (player != null) {
                player.pause();
            }
            if (sharedMainController != null) {
                sharedMainController.stopAndClear();
            }
            clearMainSessionState();
            releaseSession();
            stopSelf();
        }
    }

    private void releaseSession() {
        if (mediaSession != null) {
            try {
                removeSession(mediaSession);
            } catch (Exception ignored) {
            }
            mediaSession.release();
            mediaSession = null;
        }
    }

    @Override
    public void onDestroy() {
        runningInstance = null;
        releaseSession();
        super.onDestroy();
    }
}
