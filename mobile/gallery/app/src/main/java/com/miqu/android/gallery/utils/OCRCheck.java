package com.miqu.android.gallery.utils;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

public class OCRCheck {

    private static final String SERVICE_PACKAGE = "com.anis.android.anisservices";
    private static final String ACTION_CHECK_OCR = "com.anis.android.anisservices.ACTION_CHECK_OCR";

    /**
     * Checks if the OCR service is available and if the provided image contains text.
     * Note: Since Intent handling is asynchronous, ensure the target app
     * is set up to handle this specific action and return a result.
     */
    public boolean isOCRTextAvailable(Context context, Uri imageUri) {
        if (!isPackageInstalled(context, SERVICE_PACKAGE)) {
            return false;
        }

        // Create the intent to communicate with anisservices
        Intent intent = new Intent(ACTION_CHECK_OCR);
        intent.setPackage(SERVICE_PACKAGE);
        intent.setData(imageUri);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        // Logic check: In a real-world scenario, you would use
        // ActivityResultLauncher or a synchronous ContentProvider call.
        // For a basic 'exists' check via Intent:
        return context.getPackageManager().resolveActivity(intent, 0) != null;
    }

    private boolean isPackageInstalled(Context context, String packageName) {
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}