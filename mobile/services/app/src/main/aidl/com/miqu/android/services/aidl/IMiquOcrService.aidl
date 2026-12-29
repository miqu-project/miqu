package com.miqu.android.services.aidl;

import android.os.ParcelFileDescriptor;

interface IMiquOcrService {
    boolean isReady();
    String getStatusSummary();
    String recognizeFd(String requestId, in ParcelFileDescriptor imageFd, String lang);
    void cancel(String requestId);
}
