package com.miqu.android.gallery.utils;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

import androidx.print.PrintHelper;

import java.io.FileNotFoundException;

public class MediaPrintUtils {

    private static final String TAG = "MediaPrintUtils";

    /**
     * Attempts to print the provided image URI.
     *
     * @param context    The context used for UI toasts and the PrintHelper.
     * @param imageUri   The URI of the image to print.
     * @param printTitle The title to display on the print job.
     */
    public static void printImage(Context context, Uri imageUri, String printTitle) {
        if (imageUri == null) return;

        PrintHelper printHelper = new PrintHelper(context);
        printHelper.setScaleMode(PrintHelper.SCALE_MODE_FIT);

        try {
            printHelper.printBitmap("Print: " + printTitle, imageUri);
        } catch (FileNotFoundException e) {
            Log.e(TAG, "Failed to locate file for printing", e);
            Toast.makeText(context, "Failed to prepare print job", Toast.LENGTH_SHORT).show();
        }
    }
}