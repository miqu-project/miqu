package com.miqu.android.thalamus.assistant;

import android.app.Activity;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.miqu.android.services.client.MiquServicesClient;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.assistant.vision.CircleSelectDialog;
import com.miqu.android.thalamus.assistant.vision.ImageDecodeUtils;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Manages staged image/file attachments, circle-to-select cropping, and OCR mode in VoicePlateActivity.
 */
public final class VoicePlateAttachmentController {

    public static final class PendingAttachment {
        @NonNull public final Uri uri;
        @Nullable public final Uri originalUri;
        @Nullable public final String name;
        @Nullable public final String mime;
        public final boolean isImage;
        public final boolean isAssistScreenshot;
        @Nullable public final RectF normalizedCropRect;

        PendingAttachment(
                @NonNull Uri uri,
                @Nullable Uri originalUri,
                @Nullable String name,
                @Nullable String mime,
                boolean isImage,
                boolean isAssistScreenshot,
                @Nullable RectF normalizedCropRect
        ) {
            this.uri = uri;
            this.originalUri = originalUri;
            this.name = name;
            this.mime = mime;
            this.isImage = isImage;
            this.isAssistScreenshot = isAssistScreenshot;
            this.normalizedCropRect = normalizedCropRect;
        }
    }

    public interface Host {
        void onAttachmentRequiresKeyboardMode();
        void onOcrStarted();
        void onOcrResult(@NonNull String text);
        void onOcrCancelled();
        void onAssistCropReady(@NonNull Uri croppedUri, @NonNull Uri sourceUri);
    }

    private final Activity activity;
    private final Host host;
    private final View previewStrip;
    private final ImageView previewThumb;
    private final TextView previewName;
    private final TextView previewType;
    private final MaterialButton btnReselect;
    private final MaterialButton btnRemove;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final CircleSelectDialog cropDialog;
    private final MiquServicesClient.OcrConnection ocrConn;
    @Nullable
    private volatile String activeOcrRequestId;
    @Nullable
    private Future<?> activeOcrFuture;
    private volatile long activeOcrToken = 0L;

    @Nullable
    private Uri attachedUri;
    @Nullable
    private Uri attachedOriginalImageUri;
    @Nullable
    private String attachedName;
    @Nullable
    private String attachedMime;
    private boolean attachedIsImage;
    private boolean attachedIsAssistScreenshot;
    @Nullable
    private RectF attachedCropRect;
    private boolean screenshotDismissedByUser;

    public VoicePlateAttachmentController(
            @NonNull Activity activity,
            @NonNull Host host,
            @Nullable View previewStrip,
            @Nullable ImageView previewThumb,
            @Nullable TextView previewName,
            @Nullable TextView previewType,
            @Nullable MaterialButton btnReselect,
            @Nullable MaterialButton btnRemove
    ) {
        this.activity = activity;
        this.host = host;
        this.previewStrip = previewStrip;
        this.previewThumb = previewThumb;
        this.previewName = previewName;
        this.previewType = previewType;
        this.btnReselect = btnReselect;
        this.btnRemove = btnRemove;
        this.cropDialog = new CircleSelectDialog(activity, executor);
        this.ocrConn = new MiquServicesClient.OcrConnection(activity);
        this.ocrConn.bind();

        wireListeners();
    }

    private void wireListeners() {
        View.OnClickListener reselectClick = v -> {
            if (attachedIsImage && attachedOriginalImageUri != null) {
                openCropDialog(attachedOriginalImageUri, attachedIsAssistScreenshot);
            }
        };
        if (btnReselect != null) {
            btnReselect.setOnClickListener(reselectClick);
        }
        if (previewThumb != null) {
            previewThumb.setOnClickListener(reselectClick);
        }
        if (btnRemove != null) {
            btnRemove.setOnClickListener(v -> {
                screenshotDismissedByUser = true;
                clear();
            });
        }
    }

    public boolean hasAttachment() {
        return attachedUri != null;
    }

    public boolean isImageAttached() {
        return attachedIsImage;
    }

    @Nullable
    public Uri getAttachedUri() {
        return attachedUri;
    }

    @Nullable
    public Uri getAttachedOriginalImageUri() {
        return attachedOriginalImageUri;
    }

    public void resetSessionFlags() {
        screenshotDismissedByUser = false;
    }

    public void attachAssistScreenshotIfAvailable(@Nullable Uri screenshotUri) {
        if (screenshotUri != null && attachedUri == null && !screenshotDismissedByUser) {
            stageAttachment(screenshotUri, true, screenshotUri, "Screen capture", false, true, null);
        }
    }

    public void handlePickedUri(@NonNull Uri uri, boolean fromImagePicker) {
        if (fromImagePicker) {
            openCropDialog(uri, false);
            return;
        }
        String mime = safeGetMimeType(uri);
        if (mime != null && mime.startsWith("image/")) {
            openCropDialog(uri, false);
        } else {
            stageAttachment(uri, false, null, null);
        }
    }

    public void openCropDialog(@NonNull Uri sourceUri) {
        openCropDialog(sourceUri, false);
    }

    private void openCropDialog(@NonNull Uri sourceUri, boolean isAssistScreenshot) {
        cropDialog.show(sourceUri, resolveAttachmentName(sourceUri),
                (croppedUri, srcUri, originalName, normalizedCropRect) ->
                        stageAttachment(
                                croppedUri,
                                true,
                                srcUri,
                                originalName,
                                true,
                                isAssistScreenshot,
                                normalizedCropRect
                        ));
    }

    public void stageAttachment(
            @NonNull Uri uri,
            boolean fromImagePicker,
            @Nullable Uri originalImageUri,
            @Nullable String overrideName
    ) {
        stageAttachment(uri, fromImagePicker, originalImageUri, overrideName, true, false, null);
    }

    public void restageAttachment(
            @NonNull Uri uri,
            boolean isImage,
            @Nullable Uri originalImageUri,
            @Nullable String overrideName,
            boolean isAssistScreenshot,
            @Nullable RectF normalizedCropRect
    ) {
        stageAttachment(uri, isImage, originalImageUri, overrideName, true, isAssistScreenshot, normalizedCropRect);
    }

    private void stageAttachment(
            @NonNull Uri uri,
            boolean fromImagePicker,
            @Nullable Uri originalImageUri,
            @Nullable String overrideName,
            boolean switchToKeyboardMode,
            boolean isAssistScreenshot,
            @Nullable RectF normalizedCropRect
    ) {
        String mime = safeGetMimeType(uri);
        if (mime == null && fromImagePicker) {
            mime = "image/png";
        }
        boolean isImage = fromImagePicker || (mime != null && mime.startsWith("image/"));
        String name = (overrideName != null && !overrideName.trim().isEmpty())
                ? overrideName
                : resolveAttachmentName(uri);

        attachedUri = uri;
        attachedOriginalImageUri = isImage ? (originalImageUri != null ? originalImageUri : uri) : null;
        attachedName = name;
        attachedMime = mime;
        attachedIsImage = isImage;
        attachedIsAssistScreenshot = isImage && isAssistScreenshot;
        attachedCropRect = (isImage && isAssistScreenshot && normalizedCropRect != null)
                ? new RectF(normalizedCropRect)
                : null;
        screenshotDismissedByUser = false;

        if (switchToKeyboardMode) {
            host.onAttachmentRequiresKeyboardMode();
        }

        if (previewStrip != null) {
            previewStrip.setVisibility(View.VISIBLE);
        }
        if (previewName != null) {
            previewName.setText(name);
        }
        if (previewType != null) {
            previewType.setText(isImage ? "Image attached • Send \"ocr\" to extract text" : (mime != null ? mime : "File attached"));
        }
        if (previewThumb != null) {
            if (isImage) {
                previewThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                previewThumb.setPadding(0, 0, 0, 0);
                previewThumb.setImageURI(null);
                previewThumb.setImageURI(uri);
            } else {
                int pad = Math.round(10 * activity.getResources().getDisplayMetrics().density);
                previewThumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
                previewThumb.setPadding(pad, pad, pad, pad);
                previewThumb.setImageResource(R.drawable.ic_file);
            }
        }
        if (btnReselect != null) {
            btnReselect.setVisibility(
                    (isImage && attachedOriginalImageUri != null) ? View.VISIBLE : View.GONE);
        }
    }

    @Nullable
    public PendingAttachment consumeForSend() {
        if (attachedUri == null) {
            return null;
        }
        PendingAttachment pending = new PendingAttachment(
                attachedUri,
                attachedOriginalImageUri,
                attachedName,
                attachedMime,
                attachedIsImage,
                attachedIsAssistScreenshot,
                attachedCropRect != null ? new RectF(attachedCropRect) : null
        );
        clear();
        return pending;
    }

    public void clear() {
        attachedUri = null;
        attachedOriginalImageUri = null;
        attachedName = null;
        attachedMime = null;
        attachedIsImage = false;
        attachedIsAssistScreenshot = false;
        attachedCropRect = null;
        if (previewThumb != null) {
            previewThumb.setImageDrawable(null);
        }
        if (btnReselect != null) {
            btnReselect.setVisibility(View.GONE);
        }
        if (previewStrip != null) {
            previewStrip.setVisibility(View.GONE);
        }
    }

    /**
     * Crops a screen-space selection rect from an assist screenshot bitmap, stages it for
     * preview/reselect, and runs OCR on the cropped region.
     */
    public void cropAssistScreenshotAndRunOcr(
            @NonNull Uri screenshotUri,
            @NonNull Rect screenRect
    ) {
        if (!MiquServicesClient.isInstalled(activity)) {
            host.onOcrResult(MiquServicesClient.MSG_INSTALL_REQUIRED);
            return;
        }
        final long ocrToken = ++activeOcrToken;
        final String reqId = "crop-" + ocrToken;
        activeOcrRequestId = reqId;

        DisplayMetrics realMetrics = new DisplayMetrics();
        WindowManager wm = (WindowManager) activity.getSystemService(Context.WINDOW_SERVICE);
        if (wm != null && wm.getDefaultDisplay() != null) {
            wm.getDefaultDisplay().getRealMetrics(realMetrics);
        } else {
            realMetrics = activity.getResources().getDisplayMetrics();
        }
        final int displayW = Math.max(1, realMetrics.widthPixels);
        final int displayH = Math.max(1, realMetrics.heightPixels);

        activeOcrFuture = executor.submit(() -> {
            if (ocrToken != activeOcrToken || Thread.currentThread().isInterrupted()) {
                return;
            }
            Bitmap fullBitmap = ImageDecodeUtils.decodeOrientedBitmap(activity, screenshotUri);
            if (fullBitmap == null) {
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed() && ocrToken == activeOcrToken) {
                        host.onOcrResult("Could not read screen capture.");
                    }
                });
                return;
            }
            Bitmap cropped = null;
            try {
                int bw = fullBitmap.getWidth();
                int bh = fullBitmap.getHeight();
                float scaleX = bw / (float) displayW;
                float scaleY = bh / (float) displayH;
                int left = Math.max(0, Math.min(bw - 1, Math.round(screenRect.left * scaleX)));
                int top = Math.max(0, Math.min(bh - 1, Math.round(screenRect.top * scaleY)));
                int right = Math.max(left + 1, Math.min(bw, Math.round(screenRect.right * scaleX)));
                int bottom = Math.max(top + 1, Math.min(bh, Math.round(screenRect.bottom * scaleY)));
                int cw = Math.max(1, right - left);
                int ch = Math.max(1, bottom - top);

                cropped = Bitmap.createBitmap(fullBitmap, left, top, cw, ch);
                final Uri savedCropUri = ImageDecodeUtils.saveBitmapToCache(activity, cropped);
                if (savedCropUri == null) {
                    activity.runOnUiThread(() -> {
                        if (!activity.isFinishing() && !activity.isDestroyed() && ocrToken == activeOcrToken) {
                            host.onOcrResult("Could not stage cropped selection.");
                        }
                    });
                    return;
                }
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed() && ocrToken == activeOcrToken) {
                        host.onAssistCropReady(savedCropUri, screenshotUri);
                        host.onOcrStarted();
                    }
                });

                if (ocrToken == activeOcrToken && !Thread.currentThread().isInterrupted()) {
                    try {
                        if (!ocrConn.isReady(5_000L)) {
                            postOcrResult(ocrToken, "No screen text under circle. Set up OCR language data in Miqu Services.");
                            return;
                        }
                        String extractedText = ocrConn.recognizeUri(reqId, savedCropUri, "eng", 15_000L);
                        String cleaned = extractedText.trim();
                        postOcrResult(ocrToken, cleaned.isEmpty() ? "No text found in the selected area." : cleaned);
                    } catch (Exception e) {
                        String msg = e.getMessage() != null ? e.getMessage() : "OCR failed";
                        if (msg.contains(MiquServicesClient.OCR_ERR_DATA_MISSING)) {
                            postOcrResult(ocrToken, "No screen text under circle. Set up OCR language data in Miqu Services.");
                        } else {
                            postOcrResult(ocrToken, "OCR error: " + msg);
                        }
                    }
                }
            } finally {
                if (reqId.equals(activeOcrRequestId)) {
                    activeOcrRequestId = null;
                }
                if (cropped != null && cropped != fullBitmap && !cropped.isRecycled()) {
                    cropped.recycle();
                }
                if (!fullBitmap.isRecycled()) {
                    fullBitmap.recycle();
                }
            }
        });
    }

    private void postOcrResult(long ocrToken, @NonNull String text) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && ocrToken == activeOcrToken) {
                host.onOcrResult(text);
            }
        });
    }

    public void cancelOcr() {
        activeOcrToken++;
        String req = activeOcrRequestId;
        activeOcrRequestId = null;
        if (activeOcrFuture != null) {
            activeOcrFuture.cancel(true);
            activeOcrFuture = null;
        }
        if (req != null) {
            ocrConn.cancel(req);
        }
        host.onOcrCancelled();
    }

    public void release() {
        activeOcrToken++;
        String req = activeOcrRequestId;
        activeOcrRequestId = null;
        if (activeOcrFuture != null) {
            activeOcrFuture.cancel(true);
            activeOcrFuture = null;
        }
        cropDialog.dismiss();
        if (req != null) {
            ocrConn.cancel(req);
        }
        ocrConn.close();
        executor.shutdownNow();
    }

    @Nullable
    private String safeGetMimeType(@NonNull Uri uri) {
        try {
            return activity.getContentResolver().getType(uri);
        } catch (Exception ignored) {
            return null;
        }
    }

    @NonNull
    private String resolveAttachmentName(@NonNull Uri uri) {
        String name = null;
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            try (Cursor cursor = activity.getContentResolver().query(
                    uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) {
                        name = cursor.getString(idx);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (name == null || name.trim().isEmpty()) {
            name = uri.getLastPathSegment();
        }
        return (name == null || name.trim().isEmpty()) ? "Attachment" : name;
    }
}
