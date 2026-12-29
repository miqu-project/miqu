package com.miqu.android.services.client;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.provider.OpenableColumns;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.miqu.android.services.aidl.IMiquSyncCallback;
import com.miqu.android.services.aidl.IMiquSyncService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared AIDL client for MiquSync background daemon hosted inside Miqu Services.
 */
public final class MiquSyncClient {

    public static final String SERVICES_PACKAGE = MiquServicesClient.SERVICES_PACKAGE;
    public static final String ACTION_SYNC_SERVICE = "com.miqu.android.services.action.SYNC_SERVICE";

    public static final int CLIP_SKIPPED = 0;
    public static final int CLIP_EMPTY = -1;
    public static final int CLIP_NO_PEERS = -2;

    public static final class DeviceInfo {
        public String deviceId = "";
        public String deviceName = "";
        public String alias = "";
        public String identityFp = "";
        public int tcpPort;
        public int trustedPort;
        public boolean discoverable = true;
    }

    public static final class PeerInfo {
        public String sessionId = "";
        public String alias = "";
        public String platform = "";
        public String ip = "";
        public int tcpPort;
        public int trustedPort;
        public String certFp = "";
        public String deviceId = "";
        public String identityFp = "";
        public boolean isTrusted;
        public boolean online;
        public long lastSeenMs;
    }

    public static final class RemoteAppInfo {
        public String id = "";
        public String name = "";
    }

    public static final class ActivityEntry {
        public String title = "";
        public String deviceSub = "";
        public String subtitle = "";
        public String kind = "SYSTEM";
        public String scope = "NONE";
        public String attachmentName = "";
        public String attachmentMeta = "";
        public String timestamp = "";
    }

    public interface ActionCallback {
        void onResult(boolean ok, String error);
    }

    public interface RemoteAppsCallback {
        void onResult(boolean ok, List<RemoteAppInfo> apps, String error);
    }

    public interface Listener {
        default void onConnected() {}
        default void onDisconnected() {}
        default void onServiceMissing() {}
        default void onPeersUpdated(List<PeerInfo> allPeers) {}
        default void onActivityAdded(ActivityEntry entry) {}
        default void onTransferProgress(String filename, String peerAlias, long done, long total,
                                        boolean isUpload, boolean finished, boolean ok) {}
        default void onPairConfirmRequested(long reqId, String peerName, String platform, String sasCode) {}
        default void onIncomingFileConsentRequested(long reqId, String peerAlias, String filename, long sizeBytes) {}
        default void onConsentDismissed() {}
        default void onServiceStopping() {}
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

    public static String formatSasCode(String raw) {
        if (raw == null) return "";
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 6) {
            return digits.substring(0, 3) + " " + digits.substring(3);
        }
        return raw;
    }

    public static final class SyncConnection {
        private final Context appContext;
        private final Listener listener;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());
        private final AtomicLong tagSeq = new AtomicLong(1);
        private final ConcurrentHashMap<Long, ActionCallback> actionCallbacks = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<Long, RemoteAppsCallback> appsCallbacks = new ConcurrentHashMap<>();

        private volatile IMiquSyncService service;
        private boolean bound = false;
        private boolean closed = false;

        private final IMiquSyncCallback callback = new IMiquSyncCallback.Stub() {
            @Override
            public void onPeersUpdated(String allPeersJson) {
                List<PeerInfo> peers = parsePeers(allPeersJson);
                mainHandler.post(() -> listener.onPeersUpdated(peers));
            }

            @Override
            public void onActivityAdded(String entryJson) {
                ActivityEntry e = parseEntry(entryJson);
                if (e != null) mainHandler.post(() -> listener.onActivityAdded(e));
            }

            @Override
            public void onTransferProgress(String filename, String peerAlias, long done, long total,
                                           boolean isUpload, boolean finished, boolean ok) {
                mainHandler.post(() -> listener.onTransferProgress(
                        filename, peerAlias, done, total, isUpload, finished, ok));
            }

            @Override
            public void onPairConfirmRequested(long reqId, String peerName, String platform, String sasCode) {
                mainHandler.post(() -> listener.onPairConfirmRequested(reqId, peerName, platform, sasCode));
            }

            @Override
            public void onIncomingFileConsentRequested(long reqId, String peerAlias, String filename, long sizeBytes) {
                mainHandler.post(() -> listener.onIncomingFileConsentRequested(reqId, peerAlias, filename, sizeBytes));
            }

            @Override
            public void onConsentDismissed() {
                mainHandler.post(listener::onConsentDismissed);
            }

            @Override
            public void onServiceStopping() {
                mainHandler.post(listener::onServiceStopping);
            }

            @Override
            public void onActionResult(long clientTag, boolean ok, String error) {
                ActionCallback cb = actionCallbacks.remove(clientTag);
                if (cb != null) mainHandler.post(() -> cb.onResult(ok, error != null ? error : ""));
            }

            @Override
            public void onRemoteAppsResult(long clientTag, String sessionId, boolean ok, String appsJson, String error) {
                RemoteAppsCallback cb = appsCallbacks.remove(clientTag);
                if (cb != null) {
                    List<RemoteAppInfo> apps = parseRemoteApps(appsJson);
                    mainHandler.post(() -> cb.onResult(ok, apps, error != null ? error : ""));
                }
            }
        };

        private final ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                if (closed) return;
                service = IMiquSyncService.Stub.asInterface(binder);
                try {
                    service.registerCallback(callback);
                } catch (RemoteException ignored) {}
                mainHandler.post(listener::onConnected);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                service = null;
                if (!closed) mainHandler.post(listener::onDisconnected);
            }
        };

        public SyncConnection(@NonNull Context context, @NonNull Listener listener) {
            this.appContext = context.getApplicationContext();
            this.listener = listener;
        }

        public boolean startAndBind() {
            if (closed) return false;
            if (!MiquServicesClient.isInstalled(appContext)) {
                listener.onServiceMissing();
                return false;
            }
            if (bound) return true;
            Intent intent = new Intent(ACTION_SYNC_SERVICE);
            intent.setPackage(SERVICES_PACKAGE);
            try {
                ContextCompat.startForegroundService(appContext, intent);
            } catch (Exception ignored) {}
            try {
                bound = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE);
                if (!bound) listener.onServiceMissing();
                return bound;
            } catch (SecurityException se) {
                listener.onServiceMissing();
                return false;
            }
        }

        public boolean isConnected() {
            return service != null;
        }

        public void setUiVisible(boolean visible) {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.setUiVisible(visible); } catch (RemoteException ignored) {}
            }
        }

        public void requestShutdown() {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.requestShutdown(); } catch (RemoteException ignored) {}
            }
        }

        public DeviceInfo getDeviceInfo() {
            IMiquSyncService s = service;
            if (s == null) return new DeviceInfo();
            try {
                JSONObject o = new JSONObject(s.getDeviceInfoJson());
                DeviceInfo info = new DeviceInfo();
                info.deviceId = o.optString("deviceId", "");
                info.deviceName = o.optString("deviceName", "");
                info.alias = o.optString("alias", "");
                info.identityFp = o.optString("identityFp", "");
                info.tcpPort = o.optInt("tcpPort", 0);
                info.trustedPort = o.optInt("trustedPort", 0);
                info.discoverable = o.optBoolean("discoverable", true);
                return info;
            } catch (Exception e) {
                return new DeviceInfo();
            }
        }

        public List<PeerInfo> getAllPeers() {
            IMiquSyncService s = service;
            if (s == null) return new ArrayList<>();
            try { return parsePeers(s.getAllPeersJson()); } catch (RemoteException e) { return new ArrayList<>(); }
        }

        public List<PeerInfo> getTrustedPeers() {
            IMiquSyncService s = service;
            if (s == null) return new ArrayList<>();
            try { return parsePeers(s.getTrustedPeersJson()); } catch (RemoteException e) { return new ArrayList<>(); }
        }

        public List<PeerInfo> getNearbyPeers() {
            IMiquSyncService s = service;
            if (s == null) return new ArrayList<>();
            try { return parsePeers(s.getNearbyPeersJson()); } catch (RemoteException e) { return new ArrayList<>(); }
        }

        public List<ActivityEntry> getActivityLog() {
            IMiquSyncService s = service;
            if (s == null) return new ArrayList<>();
            try { return parseEntries(s.getActivityLogJson()); } catch (RemoteException e) { return new ArrayList<>(); }
        }

        public boolean isAutoClipboard() {
            IMiquSyncService s = service;
            if (s == null) return false;
            try { return s.isAutoClipboard(); } catch (RemoteException e) { return false; }
        }

        public void setAutoClipboard(boolean enabled) {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.setAutoClipboard(enabled); } catch (RemoteException ignored) {}
            }
        }

        public boolean hasSilentClipboardAccess() {
            IMiquSyncService s = service;
            if (s == null) return false;
            try { return s.hasSilentClipboardAccess(); } catch (RemoteException e) { return false; }
        }

        public boolean hasReadLogsPermission() {
            IMiquSyncService s = service;
            if (s == null) return false;
            try { return s.hasReadLogsPermission(); } catch (RemoteException e) { return false; }
        }

        public boolean hasOverlayPermission() {
            IMiquSyncService s = service;
            if (s == null) return false;
            try { return s.hasOverlayPermission(); } catch (RemoteException e) { return false; }
        }

        public void ensureClipboardLogWatcher() {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.ensureClipboardLogWatcher(); } catch (RemoteException ignored) {}
            }
        }

        public int readAndBroadcastClipboard(boolean force) {
            IMiquSyncService s = service;
            if (s == null) return CLIP_SKIPPED;
            try { return s.readAndBroadcastClipboard(force); } catch (RemoteException e) { return CLIP_SKIPPED; }
        }

        public boolean isNearbyDiscoverable() {
            IMiquSyncService s = service;
            if (s == null) return true;
            try { return s.isNearbyDiscoverable(); } catch (RemoteException e) { return true; }
        }

        public void setNearbyDiscoverable(boolean visible) {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.setNearbyDiscoverable(visible); } catch (RemoteException ignored) {}
            }
        }

        public boolean isRemoteTypeEnabled() {
            IMiquSyncService s = service;
            if (s == null) return false;
            try { return s.isRemoteTypeEnabled(); } catch (RemoteException e) { return false; }
        }

        public void triggerAnnounce() {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.triggerAnnounce(); } catch (RemoteException ignored) {}
            }
        }

        public void resolveDecision(long reqId, boolean accepted) {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.resolveDecision(reqId, accepted); } catch (RemoteException ignored) {}
            }
        }

        public void pushActivity(String title, String deviceSub, String subtitle, String kind, String scope,
                                 String attachmentName, String attachmentMeta) {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.pushActivity(title, deviceSub, subtitle, kind, scope, attachmentName, attachmentMeta); }
                catch (RemoteException ignored) {}
            }
        }

        public void pairWithPeer(@NonNull String sessionId, @Nullable ActionCallback cb) {
            IMiquSyncService s = service;
            if (s == null) {
                if (cb != null) cb.onResult(false, "Service not connected");
                return;
            }
            long tag = tagSeq.getAndIncrement();
            if (cb != null) actionCallbacks.put(tag, cb);
            try {
                s.pairWithPeer(sessionId, tag);
            } catch (RemoteException e) {
                actionCallbacks.remove(tag);
                if (cb != null) cb.onResult(false, e.getMessage());
            }
        }

        public void unpairDevice(@NonNull String identityFp) {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.unpairDevice(identityFp); } catch (RemoteException ignored) {}
            }
        }

        public void sendChat(@NonNull String sessionId, @NonNull String text, @NonNull String scope, @Nullable ActionCallback cb) {
            IMiquSyncService s = service;
            if (s == null) {
                if (cb != null) cb.onResult(false, "Service not connected");
                return;
            }
            long tag = tagSeq.getAndIncrement();
            if (cb != null) actionCallbacks.put(tag, cb);
            try {
                s.sendChat(sessionId, text, scope, tag);
            } catch (RemoteException e) {
                actionCallbacks.remove(tag);
                if (cb != null) cb.onResult(false, e.getMessage());
            }
        }

        public void broadcastChatNearby(@NonNull String text, @Nullable ActionCallback cb) {
            IMiquSyncService s = service;
            if (s == null) {
                if (cb != null) cb.onResult(false, "Service not connected");
                return;
            }
            long tag = tagSeq.getAndIncrement();
            if (cb != null) actionCallbacks.put(tag, cb);
            try {
                s.broadcastChatNearby(text, tag);
            } catch (RemoteException e) {
                actionCallbacks.remove(tag);
                if (cb != null) cb.onResult(false, e.getMessage());
            }
        }

        public void sendFile(@NonNull String sessionId, @NonNull Uri uri, @NonNull String scope) {
            IMiquSyncService s = service;
            if (s == null) return;
            String[] meta = queryUriMeta(appContext, uri);
            long size = -1;
            try { size = Long.parseLong(meta[1]); } catch (Exception ignored) {}
            try (ParcelFileDescriptor pfd = appContext.getContentResolver().openFileDescriptor(uri, "r")) {
                if (pfd != null) {
                    if (size < 0) size = pfd.getStatSize();
                    s.sendFileFd(sessionId, scope, pfd, meta[0], size);
                }
            } catch (Exception ignored) {}
        }

        public void broadcastFileNearby(@NonNull Uri uri) {
            IMiquSyncService s = service;
            if (s == null) return;
            String[] meta = queryUriMeta(appContext, uri);
            long size = -1;
            try { size = Long.parseLong(meta[1]); } catch (Exception ignored) {}
            try (ParcelFileDescriptor pfd = appContext.getContentResolver().openFileDescriptor(uri, "r")) {
                if (pfd != null) {
                    if (size < 0) size = pfd.getStatSize();
                    s.broadcastFileNearbyFd(pfd, meta[0], size);
                }
            } catch (Exception ignored) {}
        }

        public void sendRemoteType(@NonNull String sessionId, @NonNull String text, @NonNull String scope, @Nullable ActionCallback cb) {
            IMiquSyncService s = service;
            if (s == null) {
                if (cb != null) cb.onResult(false, "Service not connected");
                return;
            }
            long tag = tagSeq.getAndIncrement();
            if (cb != null) actionCallbacks.put(tag, cb);
            try {
                s.sendRemoteType(sessionId, text, scope, tag);
            } catch (RemoteException e) {
                actionCallbacks.remove(tag);
                if (cb != null) cb.onResult(false, e.getMessage());
            }
        }

        public void fetchRemoteApps(@NonNull String sessionId, @Nullable RemoteAppsCallback cb) {
            IMiquSyncService s = service;
            if (s == null) {
                if (cb != null) cb.onResult(false, new ArrayList<>(), "Service not connected");
                return;
            }
            long tag = tagSeq.getAndIncrement();
            if (cb != null) appsCallbacks.put(tag, cb);
            try {
                s.fetchRemoteApps(sessionId, tag);
            } catch (RemoteException e) {
                appsCallbacks.remove(tag);
                if (cb != null) cb.onResult(false, new ArrayList<>(), e.getMessage());
            }
        }

        public void launchRemoteApp(@NonNull String sessionId, @NonNull String appId, @Nullable ActionCallback cb) {
            IMiquSyncService s = service;
            if (s == null) {
                if (cb != null) cb.onResult(false, "Service not connected");
                return;
            }
            long tag = tagSeq.getAndIncrement();
            if (cb != null) actionCallbacks.put(tag, cb);
            try {
                s.launchRemoteApp(sessionId, appId, tag);
            } catch (RemoteException e) {
                actionCallbacks.remove(tag);
                if (cb != null) cb.onResult(false, e.getMessage());
            }
        }

        public void unbindOnly() {
            IMiquSyncService s = service;
            if (s != null) {
                try { s.unregisterCallback(callback); } catch (RemoteException ignored) {}
                service = null;
            }
            if (bound) {
                try { appContext.unbindService(conn); } catch (IllegalArgumentException ignored) {}
                bound = false;
            }
        }

        public void close() {
            closed = true;
            actionCallbacks.clear();
            appsCallbacks.clear();
            unbindOnly();
        }
    }

    private static String[] queryUriMeta(Context ctx, Uri uri) {
        String name = "shared_file";
        long size = -1;
        ContentResolver cr = ctx.getContentResolver();
        try (Cursor c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
            }
        } catch (Exception ignored) {}
        return new String[]{name, String.valueOf(size)};
    }

    private static List<PeerInfo> parsePeers(String json) {
        List<PeerInfo> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                PeerInfo p = new PeerInfo();
                p.sessionId = o.optString("sessionId", "");
                p.alias = o.optString("alias", "");
                p.platform = o.optString("platform", "");
                p.ip = o.optString("ip", "");
                p.tcpPort = o.optInt("tcpPort", 0);
                p.trustedPort = o.optInt("trustedPort", 0);
                p.certFp = o.optString("certFp", "");
                p.deviceId = o.optString("deviceId", "");
                p.identityFp = o.optString("identityFp", "");
                p.isTrusted = o.optBoolean("isTrusted", false);
                p.online = o.optBoolean("online", false);
                p.lastSeenMs = o.optLong("lastSeenMs", 0L);
                out.add(p);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static List<RemoteAppInfo> parseRemoteApps(String json) {
        List<RemoteAppInfo> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                RemoteAppInfo a = new RemoteAppInfo();
                a.id = o.optString("id", "");
                a.name = o.optString("name", "");
                out.add(a);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static ActivityEntry parseEntry(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(json);
            ActivityEntry e = new ActivityEntry();
            e.title = o.optString("title", "");
            e.deviceSub = o.optString("deviceSub", "");
            e.subtitle = o.optString("subtitle", "");
            e.kind = o.optString("kind", "SYSTEM");
            e.scope = o.optString("scope", "NONE");
            e.attachmentName = o.optString("attachmentName", "");
            e.attachmentMeta = o.optString("attachmentMeta", "");
            e.timestamp = o.optString("timestamp", "");
            return e;
        } catch (Exception e) {
            return null;
        }
    }

    private static List<ActivityEntry> parseEntries(String json) {
        List<ActivityEntry> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                ActivityEntry e = parseEntry(arr.getJSONObject(i).toString());
                if (e != null) out.add(e);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private MiquSyncClient() {}
}
