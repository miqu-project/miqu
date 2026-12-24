package com.miqu.android.thalamus.assistant.vision;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Shared helpers for decoding EXIF-oriented bitmaps and persisting cropped attachments.
 */
public final class ImageDecodeUtils {
    private static final String TAG = "ImageDecodeUtils";
    public static final int DEFAULT_MAX_DIMENSION = 2560;
    private static final long CACHE_RETENTION_MS = 24L * 60L * 60L * 1000L;

    private ImageDecodeUtils() {
    }

    @Nullable
    public static Bitmap decodeOrientedBitmap(@NonNull Context context, @NonNull Uri uri) {
        return decodeOrientedBitmap(context, uri, DEFAULT_MAX_DIMENSION);
    }

    @Nullable
    public static Bitmap decodeOrientedBitmap(@NonNull Context context, @NonNull Uri uri, int maxDim) {
        try {
            BitmapFactory.Options boundsOpts = new BitmapFactory.Options();
            boundsOpts.inJustDecodeBounds = true;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                BitmapFactory.decodeStream(is, null, boundsOpts);
            }

            int sampleSize = calculateInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDim);
            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = sampleSize;
            decodeOpts.inPreferredConfig = Bitmap.Config.ARGB_8888;

            Bitmap raw;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                raw = BitmapFactory.decodeStream(is, null, decodeOpts);
            }
            if (raw == null) return null;

            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try (InputStream exifStream = context.getContentResolver().openInputStream(uri)) {
                if (exifStream != null) {
                    ExifInterface exif = new ExifInterface(exifStream);
                    orientation = exif.getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                    );
                }
            } catch (Exception ignored) {
            }

            return applyExifOrientation(raw, orientation);
        } catch (Exception e) {
            Log.e(TAG, "Error decoding image", e);
            return null;
        }
    }

    @Nullable
    public static Uri saveBitmapToCache(@NonNull Context context, @NonNull Bitmap bitmap) {
        try {
            File dir = new File(context.getCacheDir(), "attachments");
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            pruneOldCacheFiles(dir);
            File outFile = new File(dir, "crop_" + System.currentTimeMillis() + ".png");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            return Uri.fromFile(outFile);
        } catch (Exception e) {
            Log.e(TAG, "Error saving cropped bitmap", e);
            return null;
        }
    }

    private static void pruneOldCacheFiles(@NonNull File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        long cutoff = System.currentTimeMillis() - CACHE_RETENTION_MS;
        for (File file : files) {
            if (file.isFile() && file.lastModified() < cutoff) {
                file.delete();
            }
        }
    }

    private static int calculateInSampleSize(int width, int height, int maxDim) {
        int inSampleSize = 1;
        while ((width / inSampleSize) > maxDim || (height / inSampleSize) > maxDim) {
            inSampleSize *= 2;
        }
        return Math.max(1, inSampleSize);
    }

    @NonNull
    private static Bitmap applyExifOrientation(@NonNull Bitmap source, int orientation) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.postRotate(90f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.postRotate(180f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.postRotate(270f);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.preScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.preScale(1f, -1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.postRotate(90f);
                matrix.preScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.postRotate(270f);
                matrix.preScale(-1f, 1f);
                break;
            default:
                return source;
        }
        Bitmap transformed = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), matrix, true);
        if (transformed != source) {
            source.recycle();
        }
        return transformed;
    }
}
