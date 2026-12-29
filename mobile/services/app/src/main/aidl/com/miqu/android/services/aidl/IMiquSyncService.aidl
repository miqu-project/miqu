package com.miqu.android.services.aidl;

import android.os.ParcelFileDescriptor;
import com.miqu.android.services.aidl.IMiquSyncCallback;

interface IMiquSyncService {
    void registerCallback(IMiquSyncCallback callback);
    void unregisterCallback(IMiquSyncCallback callback);
    void setUiVisible(boolean visible);
    void requestShutdown();

    String getDeviceInfoJson();
    String getAllPeersJson();
    String getTrustedPeersJson();
    String getNearbyPeersJson();
    String getActivityLogJson();

    boolean isAutoClipboard();
    void setAutoClipboard(boolean enabled);
    boolean hasSilentClipboardAccess();
    boolean hasReadLogsPermission();
    boolean hasOverlayPermission();
    void ensureClipboardLogWatcher();
    int readAndBroadcastClipboard(boolean force);
    boolean isNearbyDiscoverable();
    void setNearbyDiscoverable(boolean visible);
    boolean isRemoteTypeEnabled();
    void triggerAnnounce();

    void resolveDecision(long reqId, boolean accepted);
    void pushActivity(String title, String deviceSub, String subtitle, String kind, String scope, String attachmentName, String attachmentMeta);

    void pairWithPeer(String sessionId, long clientTag);
    void unpairDevice(String identityFp);
    void sendChat(String sessionId, String text, String scope, long clientTag);
    void broadcastChatNearby(String text, long clientTag);
    void sendFileFd(String sessionId, String scope, in ParcelFileDescriptor fd, String displayName, long sizeBytes);
    void broadcastFileNearbyFd(in ParcelFileDescriptor fd, String displayName, long sizeBytes);
    void sendRemoteType(String sessionId, String text, String scope, long clientTag);
    void fetchRemoteApps(String sessionId, long clientTag);
    void launchRemoteApp(String sessionId, String appId, long clientTag);
}
