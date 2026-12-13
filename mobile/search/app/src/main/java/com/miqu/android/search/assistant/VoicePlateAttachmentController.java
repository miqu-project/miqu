package com.miqu.android.search.assistant;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.miqu.android.search.R;
import com.miqu.android.search.assistant.vision.CircleSelectDialog;
import com.miqu.android.search.assistant.vision.ImageDecodeUtils;
import com.miqu.android.search.assistant.vision.OCRProcessor;
import com.miqu.android.search.assistant.vision.TessDataManager;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Manages staged image/file attachments, circle-to-select cropping, and OCR mode in VoicePlateActivity.
 */
public final class VoicePlateAttachmentController {

    public static final class PendingAttachment {
        @NonNull public final Uri uri;
        @Nullable public final String name;
        @Nullable public final String mime;
        public final boolean isImage;
        public final boolean ocrMode;

        PendingAttachment(
                @NonNull Uri uri,
                @Nullable String name,
                @Nullable String mime,
                boolean isImage,
                boolean ocrMode
        ) {
            this.uri = uri;
            this.name = name;
            this.mime = mime;
            this.isImage = isImage;
            this.ocrMode = ocrMode;
        }
    }

    public interface Host {
        void onAttachmentRequiresKeyboardMode();
        void onOcrStarted();
        void onOcrResult(@NonNull String text);
        void onOcrCancelled();
    }

    private final Activity activity;
    private final Host host;
    private final View previewStrip;
    private final ImageView previewThumb;
    private final TextView previewName;
    private final TextView previewType;
    private final MaterialButton btnOcrToggle;
    private final MaterialButton btnReselect;
    private final MaterialButton btnRemove;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final CircleSelectDialog cropDialog;
    @Nullable
    private OCRProcessor ocrProcessor;
    @Nullable
    private Future<?> activeOcrFuture;
    private volatile long activeOcrToken = 0L;
    private volatile long runningOcrToken = 0L;

    @Nullable
    private Uri attachedUri;
    @Nullable
    private Uri attachedOriginalImageUri;
    @Nullable
    private String attachedName;
    @Nullable
    private String attachedMime;
    private boolean attachedIsImage;
    private boolean isOcrMode;
    private boolean screenshotDismissedByUser;

    public VoicePlateAttachmentController(
            @NonNull Activity activity,
            @NonNull Host host,
            @Nullable View previewStrip,
            @Nullable ImageView previewThumb,
            @Nullable TextView previewName,
            @Nullable TextView previewType,
            @Nullable MaterialButton btnOcrToggle,
            @Nullable MaterialButton btnReselect,
            @Nullable MaterialButton btnRemove
    ) {
        this.activity = activity;
        this.host = host;
        this.previewStrip = previewStrip;
        this.previewThumb = previewThumb;
        this.previewName = previewName;
        this.previewType = previewType;
        this.btnOcrToggle = btnOcrToggle;
        this.btnReselect = btnReselect;
        this.btnRemove = btnRemove;
        this.cropDialog = new CircleSelectDialog(activity, executor);

        wireListeners();
    }

    private void wireListeners() {
        if (btnOcrToggle != null) {
            btnOcrToggle.setOnClickListener(v -> {
                if (attachedIsImage && attachedUri != null) {
                    setOcrMode(!isOcrMode);
                }
            });
        }
        View.OnClickListener reselectClick = v -> {
            if (attachedIsImage && attachedOriginalImageUri != null) {
                openCropDialog(attachedOriginalImageUri);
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

    public void resetSessionFlags() {
        screenshotDismissedByUser = false;
    }

    public void attachAssistScreenshotIfAvailable(@Nullable Uri screenshotUri) {
        if (screenshotUri != null && attachedUri == null && !screenshotDismissedByUser) {
            stageAttachment(screenshotUri, true, screenshotUri, "Screen capture");
        }
    }

    public void handlePickedUri(@NonNull Uri uri, boolean fromImagePicker) {
        if (fromImagePicker) {
            openCropDialog(uri);
            return;
        }
        String mime = safeGetMimeType(uri);
        if (mime != null && mime.startsWith("image/")) {
            openCropDialog(uri);
        } else {
            stageAttachment(uri, false, null, null);
        }
    }

    public void openCropDialog(@NonNull Uri sourceUri) {
        cropDialog.show(sourceUri, resolveAttachmentName(sourceUri),
                (croppedUri, srcUri, originalName) ->
                        stageAttachment(croppedUri, true, srcUri, originalName));
    }

    public void stageAttachment(
            @NonNull Uri uri,
            boolean fromImagePicker,
            @Nullable Uri originalImageUri,
            @Nullable String overrideName
    ) {
        String mime = safeGetMimeType(uri);
        if (mime == null && fromImagePicker) {
            mime = "image/png";
        }
        boolean isImage = fromImagePicker || (mime != null && mime.startsWith("image/"));
        String name = (overrideName != null && !overrideName.trim().isEmpty())
                ? overrideName
                : resolveAttachmentName(uri);

        boolean keepOcrMode = isImage
                && isOcrMode
                && originalImageUri != null
                && originalImageUri.equals(attachedOriginalImageUri);

        attachedUri = uri;
        attachedOriginalImageUri = isImage ? (originalImageUri != null ? originalImageUri : uri) : null;
        attachedName = name;
        attachedMime = mime;
        attachedIsImage = isImage;
        screenshotDismissedByUser = false;

        host.onAttachmentRequiresKeyboardMode();

        if (previewStrip != null) {
            previewStrip.setVisibility(View.VISIBLE);
        }
        if (previewName != null) {
            previewName.setText(name);
        }
        if (previewType != null) {
            previewType.setText(isImage ? "Image attached" : (mime != null ? mime : "File attached"));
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
        if (btnOcrToggle != null) {
            btnOcrToggle.setVisibility(isImage ? View.VISIBLE : View.GONE);
        }
        if (btnReselect != null) {
            btnReselect.setVisibility(
                    (isImage && attachedOriginalImageUri != null) ? View.VISIBLE : View.GONE);
        }
        setOcrMode(keepOcrMode);
    }

    @Nullable
    public PendingAttachment consumeForSend() {
        if (attachedUri == null) {
            return null;
        }
        PendingAttachment pending = new PendingAttachment(
                attachedUri,
                attachedName,
                attachedMime,
                attachedIsImage,
                isOcrMode && attachedIsImage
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
        setOcrMode(false);
        if (previewThumb != null) {
            previewThumb.setImageDrawable(null);
        }
        if (btnOcrToggle != null) {
            btnOcrToggle.setVisibility(View.GONE);
        }
        if (btnReselect != null) {
            btnReselect.setVisibility(View.GONE);
        }
        if (previewStrip != null) {
            previewStrip.setVisibility(View.GONE);
        }
    }

    public void setVoiceModeHidden(boolean hidden) {
        if (btnOcrToggle != null) {
            btnOcrToggle.setVisibility((!hidden && attachedIsImage) ? View.VISIBLE : View.GONE);
        }
    }

    public void runOcr(@NonNull Uri targetUri) {
        if (!TessDataManager.isInstalled(activity)) {
            host.onOcrResult("Please set up offline OCR in Settings → Lens Settings first.");
            return;
        }
        final long ocrToken = ++activeOcrToken;
        runningOcrToken = ocrToken;
        host.onOcrStarted();
        if (ocrProcessor == null) {
            ocrProcessor = new OCRProcessor(activity, extractedText -> activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed() || runningOcrToken != activeOcrToken) {
                    return;
                }
                String cleaned = extractedText != null ? extractedText.trim() : "";
                host.onOcrResult(cleaned.isEmpty() ? "No text found in the image." : cleaned);
            }));
        }
        activeOcrFuture = executor.submit(() -> {
            if (ocrToken != activeOcrToken || Thread.currentThread().isInterrupted()) {
                return;
            }
            Bitmap bitmap = ImageDecodeUtils.decodeOrientedBitmap(activity, targetUri);
            if (bitmap == null) {
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed() && ocrToken == activeOcrToken) {
                        host.onOcrResult("Could not read attached image.");
                    }
                });
                return;
            }
            try {
                if (ocrToken == activeOcrToken && !Thread.currentThread().isInterrupted() && ocrProcessor != null) {
                    ocrProcessor.processImage(bitmap);
                }
            } finally {
                if (!bitmap.isRecycled()) {
                    bitmap.recycle();
                }
            }
        });
    }

    public void cancelOcr() {
        activeOcrToken++;
        if (activeOcrFuture != null) {
            activeOcrFuture.cancel(true);
            activeOcrFuture = null;
        }
        if (ocrProcessor != null) {
            ocrProcessor.recycle();
            ocrProcessor = null;
        }
        host.onOcrCancelled();
    }

    public void release() {
        activeOcrToken++;
        if (activeOcrFuture != null) {
            activeOcrFuture.cancel(true);
            activeOcrFuture = null;
        }
        cropDialog.dismiss();
        if (ocrProcessor != null) {
            ocrProcessor.recycle();
            ocrProcessor = null;
        }
        executor.shutdownNow();
    }

    private void setOcrMode(boolean enabled) {
        isOcrMode = enabled && attachedIsImage;
        if (btnOcrToggle != null) {
            int bgColor = isOcrMode
                    ? MaterialColors.getColor(btnOcrToggle, com.google.android.material.R.attr.colorPrimaryContainer)
                    : Color.TRANSPARENT;
            int iconColor = MaterialColors.getColor(
                    btnOcrToggle,
                    isOcrMode
                            ? com.google.android.material.R.attr.colorOnPrimaryContainer
                            : com.google.android.material.R.attr.colorOnSurfaceVariant);
            btnOcrToggle.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            btnOcrToggle.setIconTint(ColorStateList.valueOf(iconColor));
            btnOcrToggle.setSelected(isOcrMode);
        }
        if (previewType != null && attachedIsImage) {
            previewType.setText(
                    isOcrMode ? "OCR selected • Tap Send to extract text" : "Image attached");
        }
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
