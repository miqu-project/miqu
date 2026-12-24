package com.miqu.android.thalamus.assistant.command;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

/**
 * Resolves and launches installed Android applications by exact display label.
 */
public final class AppLauncher {

    private AppLauncher() {
    }

    public static boolean launchByExactLabel(@NonNull Context context, @Nullable String rawName) {
        if (rawName == null) {
            return false;
        }
        String target = rawName.trim();
        if (target.isEmpty()) {
            return false;
        }
        try {
            PackageManager pm = context.getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            for (ApplicationInfo info : apps) {
                CharSequence label = pm.getApplicationLabel(info);
                if (label != null && label.toString().equalsIgnoreCase(target)) {
                    Intent launchIntent = pm.getLaunchIntentForPackage(info.packageName);
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(launchIntent);
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }
}
