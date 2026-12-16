package com.miqu.android.miqusync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public class SyncForegroundService extends Service implements SyncProtocol.Listener {

    private static final String CHANNEL_ID = "miqusync_service";
    private static final String ALERT_CHANNEL_ID = "miqusync_alerts";
    private static final int NOTIF_ID = 4101;
    private static final int ALERT_NOTIF_ID = 4102;
    private static final String ACTION_REMOTE_TYPE_ALLOW = "com.miqu.android.miqusync.REMOTE_TYPE_ALLOW";
    private static final String ACTION_REMOTE_TYPE_DENY = "com.miqu.android.miqusync.REMOTE_TYPE_DENY";
    private static final String EXTRA_REQUEST_ID = "req_id";

    public enum EntryKind {
        SYSTEM,
        SENT,
        RECEIVED
    }

    public enum Scope {
        NONE,
        PUBLIC,
        PRIVATE,
        MULTI
    }

    public static String extractRandomName(String alias) {
        if (alias == null) return "";
        int idx = alias.indexOf(" · ");
        return idx >= 0 ? alias.substring(idx + 3).trim() : alias;
    }

    public static String extractDeviceName(String alias) {
        if (alias == null) return "";
        int idx = alias.indexOf(" · ");
        return idx >= 0 ? alias.substring(0, idx).trim() : "";
    }

    public static class ActivityEntry {
        public final String title;
        public final String deviceSub;
        public final String subtitle;
        public final EntryKind kind;
        public final Scope scope;
        public final String attachmentName;
        public final String attachmentMeta;
        public final String timestamp;

        public ActivityEntry(String title, String subtitle, EntryKind kind) {
            this(title, "", subtitle, kind, Scope.NONE, "", "");
        }

        public ActivityEntry(String title, String subtitle, EntryKind kind, Scope scope,
                             String attachmentName, String attachmentMeta) {
            this(title, "", subtitle, kind, scope, attachmentName, attachmentMeta);
        }

        public ActivityEntry(String title, String deviceSub, String subtitle, EntryKind kind, Scope scope,
                             String attachmentName, String attachmentMeta) {
            this.title = title;
            this.deviceSub = deviceSub != null ? deviceSub : "";
            this.subtitle = subtitle;
            this.kind = kind;
            this.scope = scope;
            this.attachmentName = attachmentName != null ? attachmentName : "";
            this.attachmentMeta = attachmentMeta != null ? attachmentMeta : "";
            this.timestamp = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                    .format(new java.util.Date());
        }
    }

    public interface RemoteTypeDecisionCallback {
        void onDecision(boolean allowed);
    }

    public interface UiObserver {
        void onPeersUpdated(List<SyncProtocol.PeerInfo> peers);
        void onActivityAdded(ActivityEntry entry);
        void onTransferProgress(String filename, String peerAlias, long done, long total, boolean isUpload, boolean finished, boolean ok);
        void onRemoteTypeConsentRequested(String peerAlias, String preview, RemoteTypeDecisionCallback callback);
        void onRemoteTypeConsentDismissed();
    }

    public class LocalBinder extends Binder {
        public SyncForegroundService getService() {
            return SyncForegroundService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<ActivityEntry> activityLog = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong remoteTypeReqSeq = new AtomicLong(0);
    private final ConcurrentHashMap<Long, RemoteTypeDecisionCallback> pendingRemoteTypeDecisions = new ConcurrentHashMap<>();

    private SyncProtocol protocol;
    private ClipboardManager clipboardManager;
    private String lastClipHash = "";
    private boolean autoClipboard = true;
    private UiObserver uiObserver;

    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = () -> {
        if (!autoClipboard || clipboardManager == null) return;
        readAndBroadcastClipboard(true);
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        protocol = new SyncProtocol(this);
        protocol.setListener(this);
        protocol.start();

        startForeground(NOTIF_ID, buildNotification("Session: " + protocol.getAlias()));

        clipboardManager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboardManager != null) {
            clipboardManager.addPrimaryClipChangedListener(clipListener);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String action = intent.getAction();
            if (ACTION_REMOTE_TYPE_ALLOW.equals(action) || ACTION_REMOTE_TYPE_DENY.equals(action)) {
                long reqId = intent.getLongExtra(EXTRA_REQUEST_ID, -1L);
                RemoteTypeDecisionCallback cb = pendingRemoteTypeDecisions.get(reqId);
                if (cb != null) {
                    cb.onDecision(ACTION_REMOTE_TYPE_ALLOW.equals(action));
                }
            }
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        if (clipboardManager != null) {
            clipboardManager.removePrimaryClipChangedListener(clipListener);
        }
        if (protocol != null) {
            protocol.stop();
        }
        super.onDestroy();
    }

    public SyncProtocol getProtocol() { return protocol; }

    public void setUiObserver(UiObserver observer) {
        this.uiObserver = observer;
    }

    public List<ActivityEntry> getActivityLogSnapshot() {
        synchronized (activityLog) {
            return new ArrayList<>(activityLog);
        }
    }

    public void setAutoClipboard(boolean enabled) {
        this.autoClipboard = enabled;
    }

    public boolean isAutoClipboard() {
        return autoClipboard;
    }

    public void readAndBroadcastClipboard(boolean silentIfEmpty) {
        if (clipboardManager == null) return;
        try {
            ClipData clip = clipboardManager.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                if (!silentIfEmpty) pushActivity("Clipboard", "Clipboard is empty");
                return;
            }
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            if (cs == null) return;
            String text = cs.toString();
            if (text.isEmpty()) return;

            String hash = SyncProtocol.fnv1aHex(text);
            if (hash.equals(lastClipHash)) return;
            lastClipHash = hash;
            protocol.broadcastClipboard(text, hash);
            String preview = text.length() > 80 ? text.substring(0, 80) + "..." : text;
            pushActivity("Clipboard -> All Devices", preview, EntryKind.SENT);
        } catch (Exception ignored) {}
    }

    public void pushActivity(String title, String subtitle) {
        pushActivity(title, subtitle, EntryKind.SYSTEM);
    }

    public void pushActivity(String title, String subtitle, EntryKind kind) {
        pushActivity(title, subtitle, kind, Scope.NONE, "", "");
    }

    public void pushActivity(String title, String subtitle, EntryKind kind, Scope scope,
                             String attachmentName, String attachmentMeta) {
        pushActivity(title, "", subtitle, kind, scope, attachmentName, attachmentMeta);
    }

    public void pushActivity(String title, String deviceSub, String subtitle, EntryKind kind, Scope scope,
                             String attachmentName, String attachmentMeta) {
        ActivityEntry entry = new ActivityEntry(title, deviceSub, subtitle, kind, scope, attachmentName, attachmentMeta);
        activityLog.add(entry);
        mainHandler.post(() -> {
            if (uiObserver != null) uiObserver.onActivityAdded(entry);
        });
    }

    @Override
    public void onPeersChanged(List<SyncProtocol.PeerInfo> peers) {
        mainHandler.post(() -> {
            if (uiObserver != null) uiObserver.onPeersUpdated(peers);
        });
    }

    @Override
    public void onChatReceived(String peerAlias, String scope, String text) {
        Scope s = "private".equals(scope) ? Scope.PRIVATE : Scope.PUBLIC;
        pushActivity(extractRandomName(peerAlias), extractDeviceName(peerAlias),
                text, EntryKind.RECEIVED, s, "", "");
    }

    @Override
    public void onClipboardReceived(String peerAlias, String originId, String hash, String text) {
        if (!autoClipboard || hash.equals(lastClipHash)) return;
        lastClipHash = hash;
        mainHandler.post(() -> {
            try {
                if (clipboardManager != null) {
                    clipboardManager.setPrimaryClip(ClipData.newPlainText("MiquSync", text));
                }
            } catch (Exception ignored) {}
            String preview = text.length() > 80 ? text.substring(0, 80) + "..." : text;
            pushActivity(extractRandomName(peerAlias), extractDeviceName(peerAlias),
                    preview, EntryKind.RECEIVED, Scope.PUBLIC, "Clipboard Sync", "Auto-copied");
        });
    }

    @Override
    public void onFileProgress(String filename, String peerAlias, String scope, long doneBytes, long totalBytes,
                               boolean isUpload, boolean finished, boolean ok) {
        mainHandler.post(() -> {
            if (uiObserver != null) {
                uiObserver.onTransferProgress(filename, peerAlias, doneBytes, totalBytes, isUpload, finished, ok);
            }
        });
        if (finished && !ok) {
            pushActivity("System", "Transfer failed: " + filename + " (" + peerAlias + ")", EntryKind.SYSTEM);
        } else if (finished && !isUpload) {
            Scope s = "private".equals(scope) ? Scope.PRIVATE : Scope.PUBLIC;
            pushActivity(extractRandomName(peerAlias), extractDeviceName(peerAlias),
                    "", EntryKind.RECEIVED, s, filename, "Saved to Downloads/MiquSync");
        }
    }

    @Override
    public boolean onConfirmRemoteType(String sessionId, String peerAlias, String preview) {
        long reqId = remoteTypeReqSeq.incrementAndGet();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean result = new AtomicBoolean(false);
        AtomicBoolean resolved = new AtomicBoolean(false);

        RemoteTypeDecisionCallback resolver = allowed -> {
            if (resolved.compareAndSet(false, true)) {
                result.set(allowed);
                NotificationManager nm = getSystemService(NotificationManager.class);
                if (nm != null) nm.cancel(ALERT_NOTIF_ID);
                mainHandler.post(() -> {
                    if (uiObserver != null) uiObserver.onRemoteTypeConsentDismissed();
                });
                latch.countDown();
            }
        };
        pendingRemoteTypeDecisions.put(reqId, resolver);

        showRemoteTypeAlertNotification(reqId, peerAlias, preview);
        mainHandler.post(() -> {
            if (uiObserver != null) {
                uiObserver.onRemoteTypeConsentRequested(peerAlias, preview, resolver);
            }
        });

        try {
            if (!latch.await(25, TimeUnit.SECONDS)) {
                resolver.onDecision(false);
                pushActivity("System", "Remote typing request from " + peerAlias + " timed out");
            }
        } catch (InterruptedException e) {
            resolver.onDecision(false);
            Thread.currentThread().interrupt();
        } finally {
            pendingRemoteTypeDecisions.remove(reqId);
        }
        return result.get();
    }

    @Override
    public void onLog(String message) {
        pushActivity("System", message);
    }

    private void showRemoteTypeAlertNotification(long reqId, String peerAlias, String preview) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;

        Intent allowIntent = new Intent(this, SyncForegroundService.class)
                .setAction(ACTION_REMOTE_TYPE_ALLOW)
                .putExtra(EXTRA_REQUEST_ID, reqId);
        PendingIntent allowPi = PendingIntent.getService(
                this, (int) (reqId * 2), allowIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent denyIntent = new Intent(this, SyncForegroundService.class)
                .setAction(ACTION_REMOTE_TYPE_DENY)
                .putExtra(EXTRA_REQUEST_ID, reqId);
        PendingIntent denyPi = PendingIntent.getService(
                this, (int) (reqId * 2 + 1), denyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 1, openIntent, PendingIntent.FLAG_IMMUTABLE);

        String body = peerAlias + " wants to type into your focused text box: \"" + preview + "\"";
        Notification notif = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                .setContentTitle("Allow Remote Typing?")
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body + "\nAllow for this session?"))
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .addAction(0, "Allow (Session)", allowPi)
                .addAction(0, "Deny", denyPi)
                .build();
        nm.notify(ALERT_NOTIF_ID, notif);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "MiquSync Background Service", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);

                NotificationChannel alertCh = new NotificationChannel(
                        ALERT_CHANNEL_ID, "MiquSync Remote Type Requests", NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(alertCh);
            }
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("MiquSync")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
