package com.miqu.android.services.ocr;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import androidx.annotation.Nullable;

import com.miqu.android.services.aidl.IMiquOcrService;

import java.io.FileDescriptor;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared offline Tesseract OCR host owned by Miqu Services.
 * Callers supply a readable image ParcelFileDescriptor over signature-protected AIDL.
 */
public class MiquOcrService extends Service {
    private static final String TAG = "MiquOcrService";
    private static final int MAX_DECODE_DIM_PX = 2560;
    public static final long IDLE_UNLOAD_MS = 3L * 60L * 1000L;

    private static volatile boolean engineLoaded = false;

    public static boolean isEngineLoaded() {
        return engineLoaded;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object processorLock = new Object();
    private final Set<String> cancelledRequests = ConcurrentHashMap.newKeySet();

    private OcrProcessor processor;
    private volatile String activeRequestKey;
    private long lastUsedMs = 0L;

    private final Runnable idleUnloadRunnable = this::evictIfIdle;

    private final IMiquOcrService.Stub binder = new IMiquOcrService.Stub() {
        @Override
        public boolean isReady() {
            return TessDataManager.isInstalled(MiquOcrService.this);
        }

        @Override
        public String getStatusSummary() {
            if (!TessDataManager.isInstalled(MiquOcrService.this)) {
                return "Language data not installed";
            }
            return "eng.traineddata · " + TessDataManager.getInstalledSizeLabel(MiquOcrService.this);
        }

        @Override
        public String recognizeFd(String requestId, ParcelFileDescriptor imageFd, String lang) throws RemoteException {
            if (imageFd == null) {
                throw new RemoteException("Image file descriptor is null");
            }
            String key = scopedKey(requestId);
            Bitmap bitmap = null;
            try (ParcelFileDescriptor pfd = imageFd) {
                if (!TessDataManager.isInstalled(MiquOcrService.this)) {
                    throw new RemoteException("OCR_DATA_MISSING: Set up OCR language data in Miqu Services first.");
                }
                if (cancelledRequests.remove(key)) {
                    return "";
                }

                bitmap = decodeOrientedBitmap(pfd.getFileDescriptor());
                if (bitmap == null) {
                    throw new RemoteException("Failed to decode image for OCR");
                }
                if (cancelledRequests.remove(key)) {
                    return "";
                }

                OcrProcessor proc;
                synchronized (processorLock) {
                    if (processor == null) {
                        processor = new OcrProcessor(MiquOcrService.this);
                    }
                    proc = processor;
                    activeRequestKey = key;
                    lastUsedMs = SystemClock.elapsedRealtime();
                    mainHandler.removeCallbacks(idleUnloadRunnable);
                }

                try {
                    String text = proc.recognize(bitmap, lang);
                    engineLoaded = proc.isLoaded();
                    return cancelledRequests.remove(key) ? "" : text;
                } finally {
                    synchronized (processorLock) {
                        if (key.equals(activeRequestKey)) {
                            activeRequestKey = null;
                        }
                        lastUsedMs = SystemClock.elapsedRealtime();
                        scheduleIdleEvictionLocked();
                    }
                }
            } catch (RemoteException re) {
                throw re;
            } catch (Exception e) {
                Log.e(TAG, "OCR failed for " + key, e);
                throw new RemoteException("OCR failed: " + e.getMessage());
            } finally {
                cancelledRequests.remove(key);
                if (bitmap != null && !bitmap.isRecycled()) {
                    bitmap.recycle();
                }
            }
        }

        @Override
        public void cancel(String requestId) {
            String key = scopedKeySafe(requestId);
            if (key == null) return;
            cancelledRequests.add(key);
            if (key.equals(activeRequestKey)) {
                OcrProcessor proc = processor;
                if (proc != null) {
                    proc.cancel();
                }
            }
        }
    };

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(idleUnloadRunnable);
        synchronized (processorLock) {
            if (processor != null) {
                processor.recycle();
                processor = null;
            }
            engineLoaded = false;
        }
    }

    private void scheduleIdleEvictionLocked() {
        mainHandler.removeCallbacks(idleUnloadRunnable);
        if (processor != null) {
            mainHandler.postDelayed(idleUnloadRunnable, IDLE_UNLOAD_MS);
        }
    }

    private void evictIfIdle() {
        synchronized (processorLock) {
            if (processor == null || activeRequestKey != null) {
                return;
            }
            if (SystemClock.elapsedRealtime() - lastUsedMs >= IDLE_UNLOAD_MS) {
                processor.recycle();
                processor = null;
                engineLoaded = false;
                Log.i(TAG, "Unloaded idle Tesseract OCR engine");
            } else {
                scheduleIdleEvictionLocked();
            }
        }
    }

    private static String scopedKey(String requestId) throws RemoteException {
        if (requestId == null || requestId.trim().isEmpty()) {
            return Binder.getCallingUid() + ":default";
        }
        return Binder.getCallingUid() + ":" + requestId.trim();
    }

    @Nullable
    private static String scopedKeySafe(String requestId) {
        if (requestId == null || requestId.trim().isEmpty()) {
            return null;
        }
        return Binder.getCallingUid() + ":" + requestId.trim();
    }

    @Nullable
    private static Bitmap decodeOrientedBitmap(FileDescriptor fd) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFileDescriptor(fd, null, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }

        int sampleSize = 1;
        int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
        while (maxDim / sampleSize > MAX_DECODE_DIM_PX * 2) {
            sampleSize *= 2;
        }

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try {
            Os.lseek(fd, 0, OsConstants.SEEK_SET);
        } catch (ErrnoException e) {
            Log.w(TAG, "Failed to rewind OCR image fd before decode", e);
        }
        Bitmap raw = BitmapFactory.decodeFileDescriptor(fd, null, opts);
        if (raw == null) {
            return null;
        }

        int rotation = 0;
        try {
            Os.lseek(fd, 0, OsConstants.SEEK_SET);
            ExifInterface exif = new ExifInterface(fd);
            int orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90: rotation = 90; break;
                case ExifInterface.ORIENTATION_ROTATE_180: rotation = 180; break;
                case ExifInterface.ORIENTATION_ROTATE_270: rotation = 270; break;
                default: rotation = 0; break;
            }
        } catch (Exception ignored) {}

        if (rotation == 0) {
            return raw;
        }
        Matrix m = new Matrix();
        m.postRotate(rotation);
        Bitmap rotated = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
        if (rotated != raw) {
            raw.recycle();
        }
        return rotated;
    }
}
