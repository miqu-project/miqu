package com.miqu.android.services;

import android.app.Application;

import com.google.android.material.color.DynamicColors;

public class ServicesApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        DynamicColors.applyToActivitiesIfAvailable(this);
    }
}
