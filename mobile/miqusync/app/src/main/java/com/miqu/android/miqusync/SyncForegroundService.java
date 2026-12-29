package com.miqu.android.miqusync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.format.Formatter;

import androidx.core.app.NotificationCompat;

import java.io.BufferedReader;
import java.io.InputStreamReader;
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
    private static final String MESSAGES_CHANNEL_ID = "miqusync_messages";
    private static final int NOTIF_ID = 4101;
    private static final int SEND_CLIP_REQ_CODE = 4102;
    private static final int PAIR_NOTIF_ID = 4103;
    private static final int FILE_NOTIF_ID = 4104;
    private static final int STOP_REQ_CODE = 4106;
    private static final int MSG_NOTIF_BASE = 4200;

    public static final int CLIP_SKIPPED = 0;
    public static final int CLIP_EMPTY = -1;
    public static final int CLIP_NO_PEERS = -2;

    private static final String ACTION_DECISION_ALLOW = "com.miqu.android.miqusync.DECISION_ALLOW";
    private static final String ACTION_DECISION_DENY = "com.miqu.android.miqusync.DECISION_DENY";
    public static final String ACTION_STOP_SERVICE = "com.miqu.android.miqusync.STOP_SERVICE";
    private static final String EXTRA_REQUEST_ID = "req_id";
    private static final String EXTRA_NOTIF_ID = "notif_id";

    public enum EntryKind {
        SYSTEM,
        SENT,
        RECEIVED
    }

    public enum Scope {
        NONE,
        PUBLIC,
        PRIVATE,
        MULTI,
        TRUSTED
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

    public interface DecisionCallback {
        void onDecision(boolean accepted);
    }

    public interface UiObserver {
        void onPeersUpdated(List<SyncProtocol.PeerInfo> allPeers);
        void onActivityAdded(ActivityEntry entry);
        void onTransferProgress(String filename, String peerAlias, long done, long total, boolean isUpload, boolean finished, boolean ok);
        void onPairConfirmRequested(String peerName, String platform, String sasCode, DecisionCallback callback);
        void onIncomingFileConsentRequested(String peerAlias, String filename, long sizeBytes, DecisionCallback callback);
        void onConsentDismissed();
        void onServiceStopping();
    }

    public class LocalBinder extends Binder {
        public SyncForegroundService getService() {
            return SyncForegroundService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<ActivityEntry> activityLog = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong reqSeq = new AtomicLong(0);
    private final ConcurrentHashMap<Long, DecisionCallback> pendingDecisions = new ConcurrentHashMap<>();

    private SyncProtocol protocol;
    private ClipboardManager clipboardManager;
    private String lastClipHash = "";
    private boolean autoClipboard = true;
    private volatile boolean uiVisible = false;
    private volatile boolean stopping = false;
    private final java.util.Set<Integer> activeMessageNotifIds =
            java.util.Collections.newSetFromMap(new ConcurrentHashMap<>());
    private UiObserver uiObserver;

    private Thread logcatWatchThread;
    private volatile Process logcatProcess;
    private volatile boolean logcatWatching;
    private volatile long lastSilentLaunchAtMs;
    private volatile long lastRemoteClipAtMs;

    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = () -> {
        if (!autoClipboard || clipboardManager == null) return;
        readAndBroadcastClipboard();
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        protocol = new SyncProtocol(this);
        protocol.setListener(this);
        protocol.start();

        startForeground(NOTIF_ID, buildNotification("MiquSync active · mTLS :" + protocol.getTrustedPort()));

        clipboardManager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboardManager != null) {
            clipboardManager.addPrimaryClipChangedListener(clipListener);
        }
        ensureClipboardLogWatcher();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String action = intent.getAction();
            if (ACTION_STOP_SERVICE.equals(action)) {
                requestShutdown();
                return START_NOT_STICKY;
            }
            if (ACTION_DECISION_ALLOW.equals(action) || ACTION_DECISION_DENY.equals(action)) {
                long reqId = intent.getLongExtra(EXTRA_REQUEST_ID, -1L);
                DecisionCallback cb = pendingDecisions.get(reqId);
                if (cb != null) {
                    cb.onDecision(ACTION_DECISION_ALLOW.equals(action));
                }
            }
        }
        return START_STICKY;
    }

    public void requestShutdown() {
        if (stopping) return;
        stopping = true;
        android.util.Log.i("MiquSync", "Stopping MiquSync service cleanly");

        stopClipboardLogWatcher();
        if (clipboardManager != null) {
            try {
                clipboardManager.removePrimaryClipChangedListener(clipListener);
            } catch (Exception ignored) {}
        }
        if (protocol != null) {
            protocol.stop();
        }
        for (DecisionCallback cb : pendingDecisions.values()) {
            try { cb.onDecision(false); } catch (Exception ignored) {}
        }
        pendingDecisions.clear();

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            for (Integer id : activeMessageNotifIds) nm.cancel(id);
            activeMessageNotifIds.clear();
            nm.cancel(PAIR_NOTIF_ID);
            nm.cancel(FILE_NOTIF_ID);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }

        UiObserver obs = this.uiObserver;
        this.uiObserver = null;
        if (obs != null) {
            mainHandler.post(obs::onServiceStopping);
        }
        stopSelf();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        stopClipboardLogWatcher();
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

    public void setUiVisible(boolean visible) {
        this.uiVisible = visible;
        if (visible) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                for (Integer id : activeMessageNotifIds) {
                    nm.cancel(id);
                }
            }
            activeMessageNotifIds.clear();
        }
    }

    public List<ActivityEntry> getActivityLogSnapshot() {
        synchronized (activityLog) {
            return new ArrayList<>(activityLog);
        }
    }

    public void setAutoClipboard(boolean enabled) {
        this.autoClipboard = enabled;
        updateServiceNotification();
        ensureClipboardLogWatcher();
    }

    public boolean isAutoClipboard() {
        return autoClipboard;
    }

    public boolean hasSilentClipboardAccess() {
        boolean readLogs = checkSelfPermission(android.Manifest.permission.READ_LOGS)
                == PackageManager.PERMISSION_GRANTED;
        boolean overlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        return readLogs && overlay;
    }

    public synchronized void ensureClipboardLogWatcher() {
        if (!autoClipboard || !hasSilentClipboardAccess()) {
            stopClipboardLogWatcher();
            return;
        }
        if (logcatWatching) return;
        logcatWatching = true;
        final String pkgNeedle = "Denying clipboard access to " + getPackageName();
        logcatWatchThread = new Thread(() -> {
            android.util.Log.i("MiquSync", "Silent clipboard READ_LOGS watcher started");
            while (logcatWatching) {
                Process proc = null;
                try {
                    proc = new ProcessBuilder("logcat", "-b", "system", "-T", "1", "-s", "ClipboardService:E")
                            .redirectErrorStream(true)
                            .start();
                    logcatProcess = proc;
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                        String line;
                        while (logcatWatching && (line = br.readLine()) != null) {
                            if (!line.contains(pkgNeedle)) continue;
                            if (!autoClipboard || !hasSilentClipboardAccess()) continue;
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (now - lastRemoteClipAtMs < 1500L) continue;
                            if (now - lastSilentLaunchAtMs < 1000L) continue;
                            if (!hasOnlineTrustedPeer()) continue;
                            lastSilentLaunchAtMs = now;
                            mainHandler.post(this::launchSilentClipboardRead);
                        }
                    }
                } catch (Exception e) {
                    if (logcatWatching) {
                        android.util.Log.w("MiquSync", "Clipboard log watcher error: " + e.getMessage());
                    }
                } finally {
                    if (proc != null) {
                        proc.destroy();
                    }
                    if (logcatProcess == proc) {
                        logcatProcess = null;
                    }
                }
                if (logcatWatching) {
                    try {
                        Thread.sleep(2000L);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                }
            }
            android.util.Log.i("MiquSync", "Silent clipboard READ_LOGS watcher stopped");
        }, "miqusync-clip-logcat");
        logcatWatchThread.setDaemon(true);
        logcatWatchThread.start();
    }

    private synchronized void stopClipboardLogWatcher() {
        logcatWatching = false;
        Process proc = logcatProcess;
        logcatProcess = null;
        if (proc != null) proc.destroy();
        if (logcatWatchThread != null) {
            logcatWatchThread.interrupt();
            logcatWatchThread = null;
        }
    }

    private boolean hasOnlineTrustedPeer() {
        if (protocol == null) return false;
        for (SyncProtocol.PeerInfo p : protocol.getTrustedPeersSnapshot()) {
            if (p.online) return true;
        }
        return false;
    }

    private void launchSilentClipboardRead() {
        if (!autoClipboard || !hasSilentClipboardAccess()) return;
        try {
            Intent intent = new Intent(this, SendClipboardActivity.class)
                    .putExtra(SendClipboardActivity.EXTRA_SILENT, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(intent);
        } catch (Exception e) {
            android.util.Log.w("MiquSync", "Silent clipboard launch failed: " + e.getMessage());
        }
    }

    public void readAndBroadcastClipboard() {
        readAndBroadcastClipboard(false);
    }

    public int readAndBroadcastClipboard(boolean force) {
        if (clipboardManager == null || protocol == null) return CLIP_SKIPPED;
        try {
            ClipData clip = clipboardManager.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return CLIP_EMPTY;
            }
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            if (cs == null) return CLIP_EMPTY;
            String text = cs.toString();
            if (text.isEmpty()) return CLIP_EMPTY;

            String hash = SyncProtocol.fnv1aHex(text);
            if (!force && hash.equals(lastClipHash)) return CLIP_SKIPPED;
            int sent = protocol.broadcastClipboard(text, hash);
            if (sent <= 0) {
                return CLIP_NO_PEERS;
            }
            lastClipHash = hash;
            return sent;
        } catch (Exception e) {
            android.util.Log.w("MiquSync", "Clipboard read failed: " + e.getMessage());
            return CLIP_EMPTY;
        }
    }

    public void pushActivity(String title, String subtitle) {
        pushActivity(title, subtitle, EntryKind.SYSTEM);
    }

    public void pushActivity(String title, String subtitle, EntryKind kind) {
        pushActivity(title, "", subtitle, kind, Scope.NONE, "", "");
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
    public void onPeersChanged(List<SyncProtocol.PeerInfo> allPeers) {
        mainHandler.post(() -> {
            if (uiObserver != null) uiObserver.onPeersUpdated(allPeers);
        });
    }

    @Override
    public void onChatReceived(String peerAlias, String scope, String text, boolean isTrusted) {
        Scope s = isTrusted ? Scope.TRUSTED : ("private".equals(scope) ? Scope.PRIVATE : Scope.PUBLIC);
        String sender = isTrusted ? peerAlias : extractRandomName(peerAlias);
        pushActivity(sender,
                isTrusted ? "mTLS" : extractDeviceName(peerAlias),
                text, EntryKind.RECEIVED, s, "", "");
        if (!uiVisible && text != null && !text.isEmpty()) {
            String title = isTrusted ? sender : (sender + " (Nearby)");
            showMessageNotification(sender, title, text);
        }
    }

    @Override
    public void onClipboardReceived(String peerAlias, String originId, String hash, String text) {
        if (!autoClipboard || hash.equals(lastClipHash)) return;
        lastClipHash = hash;
        lastRemoteClipAtMs = android.os.SystemClock.elapsedRealtime();
        mainHandler.post(() -> {
            try {
                if (clipboardManager != null) {
                    clipboardManager.setPrimaryClip(ClipData.newPlainText("MiquSync", text));
                }
            } catch (Exception ignored) {}
        });
    }

    @Override
    public void onFileProgress(String filename, String peerAlias, String scope, long doneBytes, long totalBytes,
                               boolean isUpload, boolean finished, boolean ok, boolean isTrusted) {
        mainHandler.post(() -> {
            if (uiObserver != null) {
                uiObserver.onTransferProgress(filename, peerAlias, doneBytes, totalBytes, isUpload, finished, ok);
            }
        });
        if (finished && !ok) {
            pushActivity("System", "Transfer failed: " + filename + " (" + peerAlias + ")", EntryKind.SYSTEM);
        } else if (finished && !isUpload) {
            Scope s = isTrusted ? Scope.TRUSTED : ("private".equals(scope) ? Scope.PRIVATE : Scope.PUBLIC);
            String sender = isTrusted ? peerAlias : extractRandomName(peerAlias);
            pushActivity(sender,
                    isTrusted ? "mTLS" : extractDeviceName(peerAlias),
                    "", EntryKind.RECEIVED, s, filename, "Saved to Downloads/MiquSync");
            if (!uiVisible) {
                String title = isTrusted ? ("File from " + sender) : ("File from " + sender + " (Nearby)");
                showMessageNotification("file:" + sender, title, filename + " · Saved to Downloads/MiquSync");
            }
        }
    }

    @Override
    public boolean onConfirmPair(String peerName, String platform, String sasCode, String peerFp) {
        long reqId = reqSeq.incrementAndGet();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean result = new AtomicBoolean(false);
        AtomicBoolean resolved = new AtomicBoolean(false);

        DecisionCallback resolver = accepted -> {
            if (resolved.compareAndSet(false, true)) {
                result.set(accepted);
                cancelNotification(PAIR_NOTIF_ID);
                mainHandler.post(() -> {
                    if (uiObserver != null) uiObserver.onConsentDismissed();
                });
                latch.countDown();
            }
        };
        pendingDecisions.put(reqId, resolver);

        String prettyCode = SyncProtocol.formatSasCode(sasCode);
        showDecisionNotification(PAIR_NOTIF_ID, reqId,
                "Pair with " + peerName + "?",
                "Code: " + prettyCode + " — confirm both screens match.",
                "Match & Trust", "Cancel");

        mainHandler.post(() -> {
            if (uiObserver != null) {
                uiObserver.onPairConfirmRequested(peerName, platform, sasCode, resolver);
            }
        });

        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                resolver.onDecision(false);
                pushActivity("System", "Pairing request from " + peerName + " timed out");
            }
        } catch (InterruptedException e) {
            resolver.onDecision(false);
            Thread.currentThread().interrupt();
        } finally {
            pendingDecisions.remove(reqId);
        }
        return result.get();
    }

    @Override
    public boolean onConfirmIncomingFile(String peerAlias, String filename, long sizeBytes) {
        long reqId = reqSeq.incrementAndGet();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean result = new AtomicBoolean(false);
        AtomicBoolean resolved = new AtomicBoolean(false);

        DecisionCallback resolver = accepted -> {
            if (resolved.compareAndSet(false, true)) {
                result.set(accepted);
                cancelNotification(FILE_NOTIF_ID);
                mainHandler.post(() -> {
                    if (uiObserver != null) uiObserver.onConsentDismissed();
                });
                latch.countDown();
            }
        };
        pendingDecisions.put(reqId, resolver);

        String sizeStr = Formatter.formatShortFileSize(this, sizeBytes);
        showDecisionNotification(FILE_NOTIF_ID, reqId,
                "Incoming file from " + peerAlias,
                filename + " (" + sizeStr + ") · Nearby device",
                "Accept", "Decline");

        mainHandler.post(() -> {
            if (uiObserver != null) {
                uiObserver.onIncomingFileConsentRequested(peerAlias, filename, sizeBytes, resolver);
            }
        });

        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                resolver.onDecision(false);
                pushActivity("System", "File transfer from " + peerAlias + " timed out");
            }
        } catch (InterruptedException e) {
            resolver.onDecision(false);
            Thread.currentThread().interrupt();
        } finally {
            pendingDecisions.remove(reqId);
        }
        return result.get();
    }

    @Override
    public void onLog(String message) {
        // Keep diagnostic startup/status logs out of the chat feed; surface only actionable errors/pairings.
        android.util.Log.i("MiquSync", message);
        if (message != null && (message.startsWith("Paired ")
                || message.startsWith("Unpaired ")
                || message.startsWith("Pairing ")
                || message.startsWith("Declined ")
                || message.startsWith("Saved ")
                || message.startsWith("Failed ")
                || message.startsWith("Blocked "))) {
            pushActivity("System", message);
        }
    }

    private void cancelNotification(int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(id);
    }

    private void showMessageNotification(String key, String title, String body) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        int notifId = MSG_NOTIF_BASE + ((key != null ? key.hashCode() : 0) & 0x3FF);
        String preview = body.length() > 240 ? (body.substring(0, 240) + "…") : body;

        Intent openIntent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, notifId, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notif = new NotificationCompat.Builder(this, MESSAGES_CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(preview)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(preview))
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .build();
        try {
            nm.notify(notifId, notif);
            activeMessageNotifIds.add(notifId);
        } catch (SecurityException ignored) {
            // POST_NOTIFICATIONS denied on Android 13+
        }
    }

    private void showDecisionNotification(int notifId, long reqId, String title, String body,
                                          String allowLabel, String denyLabel) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;

        Intent allowIntent = new Intent(this, SyncForegroundService.class)
                .setAction(ACTION_DECISION_ALLOW)
                .putExtra(EXTRA_REQUEST_ID, reqId)
                .putExtra(EXTRA_NOTIF_ID, notifId);
        PendingIntent allowPi = PendingIntent.getService(
                this, (int) (reqId * 2), allowIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent denyIntent = new Intent(this, SyncForegroundService.class)
                .setAction(ACTION_DECISION_DENY)
                .putExtra(EXTRA_REQUEST_ID, reqId)
                .putExtra(EXTRA_NOTIF_ID, notifId);
        PendingIntent denyPi = PendingIntent.getService(
                this, (int) (reqId * 2 + 1), denyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, notifId, openIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification notif = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .addAction(0, allowLabel, allowPi)
                .addAction(0, denyLabel, denyPi)
                .build();
        nm.notify(notifId, notif);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "MiquSync Background Service", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);

                NotificationChannel alertCh = new NotificationChannel(
                        ALERT_CHANNEL_ID, "MiquSync Pairing & File Requests", NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(alertCh);

                NotificationChannel msgCh = new NotificationChannel(
                        MESSAGES_CHANNEL_ID, "MiquSync Messages & Files", NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(msgCh);
            }
        }
    }

    private void updateServiceNotification() {
        if (protocol == null) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification("MiquSync active · mTLS :" + protocol.getTrustedPort()));
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("MiquSync")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentIntent(pi)
                .setOngoing(true);
        if (autoClipboard) {
            Intent sendClipIntent = new Intent(this, SendClipboardActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent sendClipPi = PendingIntent.getActivity(
                    this, SEND_CLIP_REQ_CODE, sendClipIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(0, "Send Clipboard", sendClipPi);
        }
        Intent stopIntent = new Intent(this, SyncForegroundService.class).setAction(ACTION_STOP_SERVICE);
        PendingIntent stopPi = PendingIntent.getService(
                this, STOP_REQ_CODE, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        builder.addAction(0, "Stop", stopPi);
        return builder.build();
    }
}
