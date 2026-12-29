package com.miqu.android.services.aidl;

import com.miqu.android.services.aidl.IMiquVoiceCallback;

interface IMiquVoiceService {
    void registerCallback(IMiquVoiceCallback callback);
    void unregisterCallback(IMiquVoiceCallback callback);
    void speak(String requestId, String text, String languageTag, boolean flush);
    void stopSpeaking();
    void startListening(String requestId, String languageTag);
    void stopListening();
    String getStatusJson();
    void cancelListening();
    void startPcmSession(String requestId, String languageTag);
    void pushPcmChunk(String requestId, in byte[] pcm16Le);
    void finishPcmSession(String requestId);
}
