package com.miqu.android.services.aidl;

import com.miqu.android.services.aidl.IMiquAiCallback;

interface IMiquAiService {
    String getStatusJson();
    void chatStream(String requestId, String messagesJson, String systemPrompt, IMiquAiCallback callback);
    void cancel(String requestId);
}
