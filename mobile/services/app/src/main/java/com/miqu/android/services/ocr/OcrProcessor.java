package com.miqu.android.services.ocr;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.googlecode.tesseract.android.TessBaseAPI;

import java.io.File;

/**
 * Thread-safe Tesseract LSTM OCR processor with preprocessing and cooperative cancellation.
 */
public class OcrProcessor {

    private static final String TAG = "MiquOcrProcessor";
    private static final int MIN_TARGET_SHORT_SIDE_PX = 500;
    private static final int MAX_DIMENSION_PX = 2560;
    private static final int BORDER_PADDING_PX = 24;
    private static final float CONTRAST_BOOST = 1.25f;

    private final Object tessLock = new Object();
    private final Object stopLock = new Object();
    private final Context appContext;

    private TessBaseAPI tessBaseAPI;
    private boolean initialized = false;
    private volatile boolean recycled = false;
    private long loadedFileTimestamp = -1L;
    private long loadedFileLength = -1L;
    private volatile String activeLang = null;

    public OcrProcessor(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
    }

    private boolean ensureInitializedLocked(@NonNull String lang) {
        if (recycled) {
            return false;
        }
        File trainedDataFile = TessDataManager.getTrainedDataFile(appContext);
        if (!TessDataManager.isValidTrainedData(trainedDataFile)) {
            releaseTessLocked();
            return false;
        }

        long currentTimestamp = trainedDataFile.lastModified();
        long currentLength = trainedDataFile.length();
        if (initialized && tessBaseAPI != null
                && lang.equals(activeLang)
                && currentTimestamp == loadedFileTimestamp
                && currentLength == loadedFileLength) {
            return true;
        }

        releaseTessLocked();
        String langDataPath = TessDataManager.getTessRootDir(appContext).getAbsolutePath() + File.separator;
        TessBaseAPI api = new TessBaseAPI();
        try {
            boolean ok = api.init(langDataPath, lang, TessBaseAPI.OEM_LSTM_ONLY);
            if (!ok) {
                api.recycle();
                return false;
            }
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
            api.setVariable("user_defined_dpi", "300");
            api.setVariable(TessBaseAPI.VAR_SAVE_BLOB_CHOICES, TessBaseAPI.VAR_FALSE);
            synchronized (stopLock) {
                if (recycled) {
                    api.recycle();
                    return false;
                }
                tessBaseAPI = api;
            }
            initialized = true;
            activeLang = lang;
            loadedFileTimestamp = currentTimestamp;
            loadedFileLength = currentLength;
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to initialize Tesseract", e);
            try {
                api.recycle();
            } catch (Exception ignored) {}
            return false;
        }
    }

    @NonNull
    public String recognize(@Nullable Bitmap bitmap, @Nullable String requestedLang) {
        if (bitmap == null || bitmap.isRecycled()) {
            return "";
        }
        String lang = (requestedLang == null || requestedLang.trim().isEmpty())
                ? TessDataManager.LANG_ENG
                : requestedLang.trim();

        Bitmap preprocessed = null;
        try {
            preprocessed = preprocessForOcr(bitmap);
            if (preprocessed == null) {
                return "";
            }

            String extractedText;
            synchronized (tessLock) {
                if (recycled) {
                    return "";
                }
                if (!ensureInitializedLocked(lang) || tessBaseAPI == null) {
                    throw new IllegalStateException("OCR traineddata not installed in Miqu Services");
                }
                tessBaseAPI.setImage(preprocessed);
                extractedText = tessBaseAPI.getUTF8Text();
                tessBaseAPI.clear();
            }
            return cleanOcrOutput(extractedText);
        } finally {
            if (preprocessed != null && preprocessed != bitmap && !preprocessed.isRecycled()) {
                preprocessed.recycle();
            }
        }
    }

    @Nullable
    private Bitmap preprocessForOcr(@NonNull Bitmap source) {
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }

        int shortSide = Math.min(width, height);
        int longSide = Math.max(width, height);

        float scale = 1.0f;
        if (shortSide < MIN_TARGET_SHORT_SIDE_PX) {
            float upScale = (float) MIN_TARGET_SHORT_SIDE_PX / shortSide;
            float maxSafeScale = (float) MAX_DIMENSION_PX / longSide;
            scale = Math.min(Math.min(upScale, 3.0f), maxSafeScale);
        } else if (longSide > MAX_DIMENSION_PX) {
            scale = (float) MAX_DIMENSION_PX / longSide;
        }

        int targetW = Math.max(1, Math.round(width * scale));
        int targetH = Math.max(1, Math.round(height * scale));

        Bitmap scaled = source;
        boolean createdScaled = false;
        if (targetW != width || targetH != height) {
            scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true);
            createdScaled = (scaled != source);
        }

        try {
            Bitmap result = Bitmap.createBitmap(
                    targetW + BORDER_PADDING_PX * 2,
                    targetH + BORDER_PADDING_PX * 2,
                    Bitmap.Config.ARGB_8888
            );
            Canvas canvas = new Canvas(result);
            canvas.drawColor(Color.WHITE);

            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            ColorMatrix grayscale = new ColorMatrix();
            grayscale.setSaturation(0f);

            float translate = (-0.5f * CONTRAST_BOOST + 0.5f) * 255f;
            ColorMatrix contrast = new ColorMatrix(new float[]{
                    CONTRAST_BOOST, 0, 0, 0, translate,
                    0, CONTRAST_BOOST, 0, 0, translate,
                    0, 0, CONTRAST_BOOST, 0, translate,
                    0, 0, 0, 1, 0
            });
            grayscale.postConcat(contrast);
            paint.setColorFilter(new ColorMatrixColorFilter(grayscale));

            canvas.drawBitmap(scaled, BORDER_PADDING_PX, BORDER_PADDING_PX, paint);
            return result;
        } finally {
            if (createdScaled && !scaled.isRecycled()) {
                scaled.recycle();
            }
        }
    }

    @NonNull
    private static String cleanOcrOutput(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String[] lines = raw.replace("\r\n", "\n").split("\n");
        StringBuilder cleaned = new StringBuilder();
        boolean previousBlank = false;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                if (!previousBlank && cleaned.length() > 0) {
                    cleaned.append('\n');
                    previousBlank = true;
                }
            } else {
                if (cleaned.length() > 0 && !previousBlank) {
                    cleaned.append('\n');
                }
                cleaned.append(trimmed);
                previousBlank = false;
            }
        }
        return cleaned.toString().trim();
    }

    private void releaseTessLocked() {
        TessBaseAPI api;
        synchronized (stopLock) {
            api = tessBaseAPI;
            tessBaseAPI = null;
            if (api != null) {
                try { api.stop(); } catch (Exception ignored) {}
                try { api.recycle(); } catch (Exception ignored) {}
            }
        }
        initialized = false;
        activeLang = null;
        loadedFileTimestamp = -1L;
        loadedFileLength = -1L;
    }

    /**
     * Signals an in-flight Tesseract recognition to abort without blocking on {@code tessLock}.
     */
    public void cancel() {
        synchronized (stopLock) {
            if (!recycled && tessBaseAPI != null) {
                try {
                    tessBaseAPI.stop();
                } catch (Exception ignored) {}
            }
        }
    }

    public boolean isLoaded() {
        synchronized (stopLock) {
            return tessBaseAPI != null && !recycled;
        }
    }

    public void recycle() {
        synchronized (tessLock) {
            recycled = true;
            releaseTessLocked();
        }
    }
}
