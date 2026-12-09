package com.miqu.android.gallery.utils;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import com.miqu.android.gallery.wallpaper.SetWallpaperActivity;

public class WallpaperIntentResolver {
    /**
     * Attempts to launch the system wallpaper picker, falling back to a custom activity if unavailable.
     *
     * @param context  The context used to resolve and start the activity.
     * @param imageUri The URI of the image to be set as the wallpaper.
     */
    public static void resolve(Context context, Uri imageUri) {
        if (context == null || imageUri == null) {
            return;
        }

        Intent wallpaperIntent = new Intent(Intent.ACTION_ATTACH_DATA);
        wallpaperIntent.setDataAndType(imageUri, "image/*");
        wallpaperIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        // Target the standard AOSP wallpaper picker component
        wallpaperIntent.setComponent(new ComponentName(
                "com.android.wallpaper",
                "com.android.wallpaper.picker.StandalonePreviewActivity"
        ));

        // Check if the system has this specific component
        if (wallpaperIntent.resolveActivity(context.getPackageManager()) != null) {
            context.startActivity(wallpaperIntent);
        } else {
            // Fallback to our custom cropping/setting activity
            Intent fallbackIntent = new Intent(context, SetWallpaperActivity.class);
            fallbackIntent.setData(imageUri);
            fallbackIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(fallbackIntent);
        }
    }
}
