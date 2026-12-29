package com.miqu.android.services.aidl;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;

interface IMiquOnnxService {
    boolean isReady();
    boolean loadModel(String sessionId, in ParcelFileDescriptor modelFd, long offset, long length, int intraOpThreads);
    boolean isModelLoaded(String sessionId);
    void unloadModel(String sessionId);
    Bundle run(String sessionId, in Bundle inputs, String outputName);
}
