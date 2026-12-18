package com.anis.android.watch.nativeplayer;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.util.Rational;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;

import com.anis.android.watch.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds Android Picture-in-Picture params and handles RemoteAction buttons:
 * - Headphones action: hides PiP and hands off playback to background audio
 * - Play / Pause action: toggles playback directly from the PiP overlay
 */
@RequiresApi(api = Build.VERSION_CODES.O)
public final class PipActionHelper {

    public static final String ACTION_PIP_TOGGLE_PLAY = "com.anis.android.watch.action.PIP_TOGGLE_PLAY";
    public static final String ACTION_PIP_BACKGROUND_AUDIO = "com.anis.android.watch.action.PIP_BACKGROUND_AUDIO";

    private static final int REQ_TOGGLE_PLAY = 401;
    private static final int REQ_BACKGROUND_AUDIO = 402;

    public interface PipCommandListener {
        void onPipTogglePlayPause();
        void onPipListenInBackground();
    }

    private PipActionHelper() {}

    @NonNull
    public static PictureInPictureParams buildParams(
            @NonNull Context context,
            boolean isPlaying,
            @Nullable View sourceView
    ) {
        List<RemoteAction> actions = new ArrayList<>(2);
        actions.add(new RemoteAction(
                Icon.createWithResource(context, R.drawable.ic_headphones),
                "Audio only",
                "Hide PiP and keep playing in background",
                buildPendingBroadcast(context, ACTION_PIP_BACKGROUND_AUDIO, REQ_BACKGROUND_AUDIO)
        ));
        actions.add(new RemoteAction(
                Icon.createWithResource(context, isPlaying ? R.drawable.ic_pause : R.drawable.ic_play),
                isPlaying ? "Pause" : "Play",
                isPlaying ? "Pause playback" : "Resume playback",
                buildPendingBroadcast(context, ACTION_PIP_TOGGLE_PLAY, REQ_TOGGLE_PLAY)
        ));

        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(16, 9))
                .setActions(actions);

        if (sourceView != null && sourceView.getWidth() > 0 && sourceView.getHeight() > 0) {
            Rect bounds = new Rect();
            sourceView.getGlobalVisibleRect(bounds);
            if (!bounds.isEmpty()) {
                builder.setSourceRectHint(bounds);
            }
        }
        return builder.build();
    }

    public static void updateActions(
            @NonNull Activity activity,
            boolean isPlaying
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !activity.isInPictureInPictureMode()) {
            return;
        }
        activity.setPictureInPictureParams(buildParams(activity, isPlaying, null));
    }

    @NonNull
    public static BroadcastReceiver registerReceiver(
            @NonNull Context context,
            @NonNull PipCommandListener listener
    ) {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                if (intent == null || intent.getAction() == null) return;
                String action = intent.getAction();
                android.util.Log.d("PipActionHelper", "onReceive action=" + action);
                if (ACTION_PIP_TOGGLE_PLAY.equals(action)) {
                    listener.onPipTogglePlayPause();
                } else if (ACTION_PIP_BACKGROUND_AUDIO.equals(action)) {
                    listener.onPipListenInBackground();
                }
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_PIP_TOGGLE_PLAY);
        filter.addAction(ACTION_PIP_BACKGROUND_AUDIO);
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        return receiver;
    }

    private static PendingIntent buildPendingBroadcast(
            @NonNull Context context,
            @NonNull String action,
            int requestCode
    ) {
        Intent intent = new Intent(action).setPackage(context.getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, requestCode, intent, flags);
    }
}
