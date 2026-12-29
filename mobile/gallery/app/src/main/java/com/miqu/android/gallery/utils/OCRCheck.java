package com.miqu.android.gallery.utils;

import android.content.Context;

import androidx.annotation.NonNull;

import com.miqu.android.services.client.MiquServicesClient;

/**
 * Helper for checking Miqu Services OCR availability from Gallery.
 */
public class OCRCheck {

    public boolean isServiceInstalled(@NonNull Context context) {
        return MiquServicesClient.isInstalled(context);
    }
}
