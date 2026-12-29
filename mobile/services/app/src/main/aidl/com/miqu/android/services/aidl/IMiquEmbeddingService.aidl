package com.miqu.android.services.aidl;

interface IMiquEmbeddingService {
    boolean isReady();
    float[] embedText(String query);
}
