package com.miqu.android.miqusync;

import android.app.Application;

import com.google.android.material.color.DynamicColors;

public class MiquSyncApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        DynamicColors.applyToActivitiesIfAvailable(this);
    }
}
