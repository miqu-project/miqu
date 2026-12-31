package com.miqu.android.services.aidl;

oneway interface IMiquAiCallback {
    void onModelResolved(String requestId, String source, String model, boolean isLocal);
    void onChunk(String requestId, String delta);
    void onDone(String requestId);
    void onError(String requestId, String error);
}
