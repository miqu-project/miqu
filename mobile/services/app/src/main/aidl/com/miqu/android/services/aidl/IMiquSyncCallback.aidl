package com.miqu.android.services.aidl;

interface IMiquSyncCallback {
    void onPeersUpdated(String allPeersJson);
    void onActivityAdded(String entryJson);
    void onTransferProgress(String filename, String peerAlias, long done, long total, boolean isUpload, boolean finished, boolean ok);
    void onPairConfirmRequested(long reqId, String peerName, String platform, String sasCode);
    void onIncomingFileConsentRequested(long reqId, String peerAlias, String filename, long sizeBytes);
    void onConsentDismissed();
    void onServiceStopping();
    void onActionResult(long clientTag, boolean ok, String error);
    void onRemoteAppsResult(long clientTag, String sessionId, boolean ok, String appsJson, String error);
}
