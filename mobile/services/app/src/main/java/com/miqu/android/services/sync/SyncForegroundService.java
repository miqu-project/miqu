package com.miqu.android.services.sync;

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
import android.os.ParcelFileDescriptor;
import android.os.RemoteCallbackList;
import android.os.RemoteException;
import android.provider.Settings;
import android.text.format.Formatter;

import androidx.core.app.NotificationCompat;

import com.miqu.android.services.ServicesHomeActivity;
import com.miqu.android.services.aidl.IMiquSyncCallback;
import com.miqu.android.services.aidl.IMiquSyncService;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared MiquSync background daemon hosted inside Miqu Services.
 * Frontends (such as com.miqu.android.miqusync) bind via signature-protected AIDL.
 */
public class SyncForegroundService extends Service implements SyncProtocol.Listener {

    public static final String FRONTEND_PACKAGE = "com.miqu.android.miqusync";
    public static final String ACTION_LOCAL_BIND = "com.miqu.android.services.sync.LOCAL_BIND";
    public static final String ACTION_STOP_SERVICE = "com.miqu.android.services.sync.STOP_SERVICE";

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

    private static final String ACTION_DECISION_ALLOW = "com.miqu.android.services.sync.DECISION_ALLOW";
    private static final String ACTION_DECISION_DENY = "com.miqu.android.services.sync.DECISION_DENY";
    private static final String EXTRA_REQUEST_ID = "req_id";
    private static final String EXTRA_NOTIF_ID = "notif_id";

    private static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    public enum EntryKind {
        SYSTEM, SENT, RECEIVED
    }

    public enum Scope {
        NONE, PUBLIC, PRIVATE, MULTI, TRUSTED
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
            this.title = title != null ? title : "";
            this.deviceSub = deviceSub != null ? deviceSub : "";
            this.subtitle = subtitle != null ? subtitle : "";
            this.kind = kind != null ? kind : EntryKind.SYSTEM;
            this.scope = scope != null ? scope : Scope.NONE;
            this.attachmentName = attachmentName != null ? attachmentName : "";
            this.attachmentMeta = attachmentMeta != null ? attachmentMeta : "";
            this.timestamp = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                    .format(new java.util.Date());
        }

        JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("title", title);
                obj.put("deviceSub", deviceSub);
                obj.put("subtitle", subtitle);
                obj.put("kind", kind.name());
                obj.put("scope", scope.name());
                obj.put("attachmentName", attachmentName);
                obj.put("attachmentMeta", attachmentMeta);
                obj.put("timestamp", timestamp);
            } catch (JSONException ignored) {}
            return obj;
        }
    }

    public interface DecisionCallback {
        void onDecision(boolean accepted);
    }

    public class LocalBinder extends Binder {
        public SyncForegroundService getService() {
            return SyncForegroundService.this;
        }
    }

    private final IBinder localBinder = new LocalBinder();
    private final RemoteCallbackList<IMiquSyncCallback> callbacks = new RemoteCallbackList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<ActivityEntry> activityLog = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong reqSeq = new AtomicLong(0);
    private final ConcurrentHashMap<Long, DecisionCallback> pendingDecisions = new ConcurrentHashMap<>();
    private final java.util.Set<Integer> activeMessageNotifIds =
            Collections.newSetFromMap(new ConcurrentHashMap<>());

    private SyncProtocol protocol;
    private ClipboardManager clipboardManager;
    private String lastClipHash = "";
    private boolean autoClipboard = true;
    private volatile boolean uiVisible = false;
    private volatile boolean stopping = false;

    private Thread logcatWatchThread;
    private volatile Process logcatProcess;
    private volatile boolean logcatWatching;
    private volatile long lastSilentLaunchAtMs;
    private volatile long lastRemoteClipAtMs;

    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = () -> {
        if (!autoClipboard || clipboardManager == null) return;
        readAndBroadcastClipboard();
    };

    private final IMiquSyncService.Stub aidlBinder = new IMiquSyncService.Stub() {
        @Override
        public void registerCallback(IMiquSyncCallback callback) {
            if (callback != null) callbacks.register(callback);
        }

        @Override
        public void unregisterCallback(IMiquSyncCallback callback) {
            if (callback != null) callbacks.unregister(callback);
        }

        @Override
        public void setUiVisible(boolean visible) {
            SyncForegroundService.this.setUiVisible(visible);
        }

        @Override
        public void requestShutdown() {
            mainHandler.post(SyncForegroundService.this::requestShutdown);
        }

        @Override
        public String getDeviceInfoJson() {
            JSONObject o = new JSONObject();
            try {
                if (protocol != null) {
                    o.put("deviceId", protocol.getDeviceId());
                    o.put("deviceName", protocol.getDeviceName());
                    o.put("alias", protocol.getAlias());
                    o.put("identityFp", protocol.getIdentityFp());
                    o.put("tcpPort", protocol.getTcpPort());
                    o.put("trustedPort", protocol.getTrustedPort());
                    o.put("discoverable", protocol.isNearbyDiscoverable());
                }
            } catch (JSONException ignored) {}
            return o.toString();
        }

        @Override
        public String getAllPeersJson() {
            return protocol != null ? peersToJson(protocol.getPeersSnapshot()) : "[]";
        }

        @Override
        public String getTrustedPeersJson() {
            return protocol != null ? peersToJson(protocol.getTrustedPeersSnapshot()) : "[]";
        }

        @Override
        public String getNearbyPeersJson() {
            return protocol != null ? peersToJson(protocol.getNearbyPeersSnapshot()) : "[]";
        }

        @Override
        public String getActivityLogJson() {
            JSONArray arr = new JSONArray();
            synchronized (activityLog) {
                for (ActivityEntry e : activityLog) {
                    arr.put(e.toJson());
                }
            }
            return arr.toString();
        }

        @Override
        public boolean isAutoClipboard() {
            return autoClipboard;
        }

        @Override
        public void setAutoClipboard(boolean enabled) {
            mainHandler.post(() -> SyncForegroundService.this.setAutoClipboard(enabled));
        }

        @Override
        public boolean hasSilentClipboardAccess() {
            return SyncForegroundService.this.hasSilentClipboardAccess();
        }

        @Override
        public boolean hasReadLogsPermission() {
            return checkSelfPermission(android.Manifest.permission.READ_LOGS)
                    == PackageManager.PERMISSION_GRANTED;
        }

        @Override
        public boolean hasOverlayPermission() {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    || Settings.canDrawOverlays(SyncForegroundService.this);
        }

        @Override
        public void ensureClipboardLogWatcher() {
            SyncForegroundService.this.ensureClipboardLogWatcher();
        }

        @Override
        public int readAndBroadcastClipboard(boolean force) {
            return SyncForegroundService.this.readAndBroadcastClipboard(force);
        }

        @Override
        public boolean isNearbyDiscoverable() {
            return protocol != null && protocol.isNearbyDiscoverable();
        }

        @Override
        public void setNearbyDiscoverable(boolean visible) {
            if (protocol != null) protocol.setNearbyDiscoverable(visible);
        }

        @Override
        public boolean isRemoteTypeEnabled() {
            return RemoteTypeAccessibilityService.isServiceEnabled();
        }

        @Override
        public void triggerAnnounce() {
            if (protocol != null) protocol.triggerAnnounce();
        }

        @Override
        public void resolveDecision(long reqId, boolean accepted) {
            DecisionCallback cb = pendingDecisions.get(reqId);
            if (cb != null) cb.onDecision(accepted);
        }

        @Override
        public void pushActivity(String title, String deviceSub, String subtitle, String kind, String scope,
                                 String attachmentName, String attachmentMeta) {
            EntryKind k = EntryKind.SYSTEM;
            Scope s = Scope.NONE;
            try { k = EntryKind.valueOf(kind); } catch (Exception ignored) {}
            try { s = Scope.valueOf(scope); } catch (Exception ignored) {}
            SyncForegroundService.this.pushActivity(title, deviceSub, subtitle, k, s, attachmentName, attachmentMeta);
        }

        @Override
        public void pairWithPeer(String sessionId, long clientTag) {
            SyncProtocol.PeerInfo peer = findPeer(sessionId);
            if (protocol == null || peer == null) {
                emitActionResult(clientTag, false, "Peer not found");
                return;
            }
            protocol.pairWithPeer(peer, (ok, err) -> emitActionResult(clientTag, ok, err));
        }

        @Override
        public void unpairDevice(String identityFp) {
            if (protocol != null && identityFp != null) {
                protocol.unpairDevice(identityFp);
            }
        }

        @Override
        public void sendChat(String sessionId, String text, String scope, long clientTag) {
            SyncProtocol.PeerInfo peer = findPeer(sessionId);
            if (protocol == null || peer == null) {
                emitActionResult(clientTag, false, "Peer not found");
                return;
            }
            protocol.sendChat(peer, text, scope,
                    () -> emitActionResult(clientTag, true, ""),
                    () -> emitActionResult(clientTag, false, "Send failed"));
        }

        @Override
        public void broadcastChatNearby(String text, long clientTag) {
            if (protocol == null) {
                emitActionResult(clientTag, false, "Service unavailable");
                return;
            }
            protocol.broadcastChatNearby(text,
                    () -> emitActionResult(clientTag, true, ""),
                    () -> emitActionResult(clientTag, false, "No Nearby devices reached"));
        }

        @Override
        public void sendFileFd(String sessionId, String scope, ParcelFileDescriptor fd, String displayName, long sizeBytes) {
            if (fd == null) return;
            SyncProtocol.PeerInfo peer = findPeer(sessionId);
            if (protocol == null || peer == null) {
                try { fd.close(); } catch (Exception ignored) {}
                return;
            }
            protocol.sendFileFd(peer, fd, displayName, sizeBytes, scope);
        }

        @Override
        public void broadcastFileNearbyFd(ParcelFileDescriptor fd, String displayName, long sizeBytes) {
            if (fd == null) return;
            if (protocol == null) {
                try { fd.close(); } catch (Exception ignored) {}
                return;
            }
            new Thread(() -> {
                File tmp = new File(getCacheDir(), "sync_bcast_" + System.currentTimeMillis() + ".bin");
                long copied = 0;
                try (InputStream is = new ParcelFileDescriptor.AutoCloseInputStream(fd);
                     FileOutputStream fos = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = is.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        copied += n;
                    }
                    fos.flush();
                } catch (Exception e) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    onLog("Failed to stage broadcast file: " + e.getMessage());
                    return;
                }
                long finalSize = sizeBytes > 0 ? sizeBytes : copied;
                protocol.broadcastFileNearbyTemp(tmp, displayName, finalSize);
            }, "miqusync-stage-bcast").start();
        }

        @Override
        public void sendRemoteType(String sessionId, String text, String scope, long clientTag) {
            SyncProtocol.PeerInfo peer = findPeer(sessionId);
            if (protocol == null || peer == null) {
                emitActionResult(clientTag, false, "Peer not found");
                return;
            }
            protocol.sendRemoteType(peer, text, scope, (ok, err) -> emitActionResult(clientTag, ok, err));
        }

        @Override
        public void fetchRemoteApps(String sessionId, long clientTag) {
            SyncProtocol.PeerInfo peer = findPeer(sessionId);
            if (protocol == null || peer == null) {
                emitRemoteAppsResult(clientTag, sessionId, false, "[]", "Peer not found");
                return;
            }
            protocol.fetchRemoteApps(peer, (ok, apps, err) -> {
                JSONArray arr = new JSONArray();
                if (apps != null) {
                    for (SyncProtocol.RemoteAppInfo a : apps) {
                        JSONObject o = new JSONObject();
                        try {
                            o.put("id", a.id);
                            o.put("name", a.name);
                            arr.put(o);
                        } catch (JSONException ignored) {}
                    }
                }
                emitRemoteAppsResult(clientTag, sessionId, ok, arr.toString(), err != null ? err : "");
            });
        }

        @Override
        public void launchRemoteApp(String sessionId, String appId, long clientTag) {
            SyncProtocol.PeerInfo peer = findPeer(sessionId);
            if (protocol == null || peer == null) {
                emitActionResult(clientTag, false, "Peer not found");
                return;
            }
            protocol.launchRemoteApp(peer, appId, (ok, err) -> emitActionResult(clientTag, ok, err));
        }
    };

    private SyncProtocol.PeerInfo findPeer(String sessionId) {
        if (protocol == null || sessionId == null) return null;
        for (SyncProtocol.PeerInfo p : protocol.getPeersSnapshot()) {
            if (sessionId.equals(p.sessionId)) return p;
        }
        return null;
    }

    private static String peersToJson(List<SyncProtocol.PeerInfo> peers) {
        JSONArray arr = new JSONArray();
        if (peers != null) {
            for (SyncProtocol.PeerInfo p : peers) {
                JSONObject o = new JSONObject();
                try {
                    o.put("sessionId", p.sessionId != null ? p.sessionId : "");
                    o.put("alias", p.alias != null ? p.alias : "");
                    o.put("platform", p.platform != null ? p.platform : "");
                    o.put("ip", p.ip != null ? p.ip : "");
                    o.put("tcpPort", p.tcpPort);
                    o.put("trustedPort", p.trustedPort);
                    o.put("certFp", p.certFp != null ? p.certFp : "");
                    o.put("deviceId", p.deviceId != null ? p.deviceId : "");
                    o.put("identityFp", p.identityFp != null ? p.identityFp : "");
                    o.put("isTrusted", p.isTrusted);
                    o.put("online", p.online);
                    o.put("lastSeenMs", p.lastSeenMs);
                    arr.put(o);
                } catch (JSONException ignored) {}
            }
        }
        return arr.toString();
    }

    private interface CallbackInvoker {
        void call(IMiquSyncCallback cb) throws RemoteException;
    }

    private void broadcastCallback(CallbackInvoker invoker) {
        mainHandler.post(() -> {
            int n = callbacks.beginBroadcast();
            try {
                for (int i = 0; i < n; i++) {
                    try {
                        invoker.call(callbacks.getBroadcastItem(i));
                    } catch (RemoteException ignored) {}
                }
            } finally {
                callbacks.finishBroadcast();
            }
        });
    }

    private void emitActionResult(long clientTag, boolean ok, String error) {
        broadcastCallback(cb -> cb.onActionResult(clientTag, ok, error != null ? error : ""));
    }

    private void emitRemoteAppsResult(long clientTag, String sessionId, boolean ok, String appsJson, String error) {
        broadcastCallback(cb -> cb.onRemoteAppsResult(clientTag, sessionId, ok, appsJson, error));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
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
        running = false;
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

        broadcastCallback(IMiquSyncCallback::onServiceStopping);
        stopSelf();
    }

    @Override
    public IBinder onBind(Intent intent) {
        if (intent != null && ACTION_LOCAL_BIND.equals(intent.getAction())) {
            return localBinder;
        }
        return aidlBinder;
    }

    @Override
    public void onDestroy() {
        running = false;
        stopClipboardLogWatcher();
        if (clipboardManager != null) {
            clipboardManager.removePrimaryClipChangedListener(clipListener);
        }
        if (protocol != null) {
            protocol.stop();
        }
        callbacks.kill();
        super.onDestroy();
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

    public void setAutoClipboard(boolean enabled) {
        this.autoClipboard = enabled;
        updateServiceNotification();
        ensureClipboardLogWatcher();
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
                    if (proc != null) proc.destroy();
                    if (logcatProcess == proc) logcatProcess = null;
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
            if (clip == null || clip.getItemCount() == 0) return CLIP_EMPTY;
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            if (cs == null) return CLIP_EMPTY;
            String text = cs.toString();
            if (text.isEmpty()) return CLIP_EMPTY;

            String hash = SyncProtocol.fnv1aHex(text);
            if (!force && hash.equals(lastClipHash)) return CLIP_SKIPPED;
            int sent = protocol.broadcastClipboard(text, hash);
            if (sent <= 0) return CLIP_NO_PEERS;
            lastClipHash = hash;
            return sent;
        } catch (Exception e) {
            android.util.Log.w("MiquSync", "Clipboard read failed: " + e.getMessage());
            return CLIP_EMPTY;
        }
    }

    public void pushActivity(String title, String subtitle) {
        pushActivity(title, "", subtitle, EntryKind.SYSTEM, Scope.NONE, "", "");
    }

    public void pushActivity(String title, String subtitle, EntryKind kind) {
        pushActivity(title, "", subtitle, kind, Scope.NONE, "", "");
    }

    public void pushActivity(String title, String deviceSub, String subtitle, EntryKind kind, Scope scope,
                             String attachmentName, String attachmentMeta) {
        ActivityEntry entry = new ActivityEntry(title, deviceSub, subtitle, kind, scope, attachmentName, attachmentMeta);
        activityLog.add(entry);
        String json = entry.toJson().toString();
        broadcastCallback(cb -> cb.onActivityAdded(json));
    }

    @Override
    public void onPeersChanged(List<SyncProtocol.PeerInfo> allPeers) {
        String json = peersToJson(allPeers);
        broadcastCallback(cb -> cb.onPeersUpdated(json));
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
        broadcastCallback(cb -> cb.onTransferProgress(filename, peerAlias, doneBytes, totalBytes, isUpload, finished, ok));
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
                broadcastCallback(IMiquSyncCallback::onConsentDismissed);
                latch.countDown();
            }
        };
        pendingDecisions.put(reqId, resolver);

        String prettyCode = SyncProtocol.formatSasCode(sasCode);
        showDecisionNotification(PAIR_NOTIF_ID, reqId,
                "Pair with " + peerName + "?",
                "Code: " + prettyCode + " — confirm both screens match.",
                "Match & Trust", "Cancel");

        broadcastCallback(cb -> cb.onPairConfirmRequested(reqId, peerName, platform, sasCode));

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
                broadcastCallback(IMiquSyncCallback::onConsentDismissed);
                latch.countDown();
            }
        };
        pendingDecisions.put(reqId, resolver);

        String sizeStr = Formatter.formatShortFileSize(this, sizeBytes);
        showDecisionNotification(FILE_NOTIF_ID, reqId,
                "Incoming file from " + peerAlias,
                filename + " (" + sizeStr + ") · Nearby device",
                "Accept", "Decline");

        broadcastCallback(cb -> cb.onIncomingFileConsentRequested(reqId, peerAlias, filename, sizeBytes));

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

    private PendingIntent buildOpenFrontendPi(int reqCode) {
        Intent openIntent = getPackageManager().getLaunchIntentForPackage(FRONTEND_PACKAGE);
        if (openIntent == null) {
            openIntent = new Intent(this, ServicesHomeActivity.class);
        }
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, reqCode, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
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

        Notification notif = new NotificationCompat.Builder(this, MESSAGES_CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(preview)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(preview))
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(buildOpenFrontendPi(notifId))
                .build();
        try {
            nm.notify(notifId, notif);
            activeMessageNotifIds.add(notifId);
        } catch (SecurityException ignored) {}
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

        Notification notif = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(buildOpenFrontendPi(notifId))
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
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("MiquSync")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentIntent(buildOpenFrontendPi(0))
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
