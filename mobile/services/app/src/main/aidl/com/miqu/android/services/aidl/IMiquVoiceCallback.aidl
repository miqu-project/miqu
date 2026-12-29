package com.miqu.android.services.aidl;

interface IMiquVoiceCallback {
    void onSpeakStart(String requestId);
    void onSpeakDone(String requestId);
    void onSpeakError(String requestId, String message);
    void onListenReady(String requestId);
    void onListenPartial(String requestId, String text);
    void onListenFinal(String requestId, String text);
    void onListenError(String requestId, String message);
}
