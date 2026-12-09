package com.miqu.android.doctor;

import android.app.Application;

import com.google.android.material.color.DynamicColors;

public class DoctorApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // Enable Material You dynamic colors on supported devices (Android 12+ / API 31+)
        DynamicColors.applyToActivitiesIfAvailable(this);
    }
}
