package com.miqu.android.miqupass;

import android.app.Application;

import com.google.android.material.color.DynamicColors;

public class MiquPassApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        DynamicColors.applyToActivitiesIfAvailable(this);
    }
}
