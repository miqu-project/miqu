package com.miqu.android.thalamus;

import android.app.Application;

import com.google.android.material.color.DynamicColors;

public class ThalamusApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // Enable Material You dynamic colors on supported devices (Android 12+ / API 31+)
        DynamicColors.applyToActivitiesIfAvailable(this);
    }
}
