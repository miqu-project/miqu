package com.miqu.android.miqusync;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

/**
 * Invisible one-shot trampoline activity launched from the persistent notification's
 * "Send Clipboard" button (or automatically when optional READ_LOGS silent sync detects
 * a background copy). Having a real focused window lets Android 10+ grant
 * ClipboardManager.getPrimaryClip() access without root or Shizuku.
 */
public class SendClipboardActivity extends Activity {

    public static final String EXTRA_SILENT = "silent";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SyncForegroundService syncService;
    private boolean bound;
    private boolean hasFocus;
    private boolean handled;
    private boolean silent;

    private final Runnable timeoutFinish = this::finishQuietly;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            SyncForegroundService.LocalBinder binder = (SyncForegroundService.LocalBinder) service;
            syncService = binder.getService();
            bound = true;
            trySendAndFinish();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            syncService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        silent = getIntent() != null && getIntent().getBooleanExtra(EXTRA_SILENT, false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
        } else {
            overridePendingTransition(0, 0);
        }

        Intent svcIntent = new Intent(this, SyncForegroundService.class);
        bindService(svcIntent, connection, Context.BIND_AUTO_CREATE);
        handler.postDelayed(timeoutFinish, 1500);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        silent = intent != null && intent.getBooleanExtra(EXTRA_SILENT, false);
        handled = false;
        if (hasFocus && syncService != null) {
            trySendAndFinish();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        this.hasFocus = hasFocus;
        if (hasFocus) {
            // Post to next loop tick so WindowManager finishes promoting focus before clipboard read.
            handler.post(this::trySendAndFinish);
        }
    }

    private void trySendAndFinish() {
        if (handled || !hasFocus || syncService == null) return;
        handled = true;
        handler.removeCallbacks(timeoutFinish);

        int result = syncService.readAndBroadcastClipboard(!silent);
        if (!silent) {
            if (result > 0) {
                Toast.makeText(getApplicationContext(), "Clipboard sent", Toast.LENGTH_SHORT).show();
            } else if (result == SyncForegroundService.CLIP_NO_PEERS) {
                Toast.makeText(getApplicationContext(), "No paired devices online", Toast.LENGTH_SHORT).show();
            } else if (result == SyncForegroundService.CLIP_EMPTY) {
                Toast.makeText(getApplicationContext(), "Clipboard is empty", Toast.LENGTH_SHORT).show();
            }
        }
        finishQuietly();
    }

    private void finishQuietly() {
        if (isFinishing()) return;
        finish();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        } else {
            overridePendingTransition(0, 0);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(timeoutFinish);
        if (bound) {
            unbindService(connection);
            bound = false;
        }
        super.onDestroy();
    }
}
