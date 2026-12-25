package com.miqu.android.thalamus.assistant.vision;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.net.Uri;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.thalamus.R;

import java.util.concurrent.ExecutorService;

/**
 * Fullscreen circle-to-select cropping dialog that returns a cached PNG Uri for the selected region.
 */
public final class CircleSelectDialog {

    public interface OnSelectionCompleteListener {
        void onSelectionComplete(
                @NonNull Uri croppedUri,
                @NonNull Uri sourceUri,
                @Nullable String originalName,
                @Nullable RectF normalizedCropRect
        );
    }

    private final Activity activity;
    private final ExecutorService executor;
    @Nullable
    private Dialog dialog;

    public CircleSelectDialog(@NonNull Activity activity, @NonNull ExecutorService executor) {
        this.activity = activity;
        this.executor = executor;
    }

    public void show(
            @NonNull Uri sourceUri,
            @Nullable String originalName,
            @NonNull OnSelectionCompleteListener listener
    ) {
        executor.submit(() -> {
            Bitmap decoded = ImageDecodeUtils.decodeOrientedBitmap(activity, sourceUri);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    if (decoded != null && !decoded.isRecycled()) {
                        decoded.recycle();
                    }
                    return;
                }
                if (decoded == null) {
                    Toast.makeText(activity, "Could not load image", Toast.LENGTH_SHORT).show();
                    return;
                }
                presentDialog(decoded, sourceUri, originalName, listener);
            });
        });
    }

    private void presentDialog(
            @NonNull Bitmap bitmap,
            @NonNull Uri sourceUri,
            @Nullable String originalName,
            @NonNull OnSelectionCompleteListener listener
    ) {
        dismiss();
        dialog = new Dialog(activity, R.style.Theme_Thalamus);
        View contentView = activity.getLayoutInflater().inflate(R.layout.dialog_circle_select, null);

        android.widget.TextView promptView = contentView.findViewById(R.id.tv_crop_prompt);
        CharSequence defaultPrompt = promptView != null ? promptView.getText() : "";
        Runnable resetPrompt = () -> {
            if (promptView != null) {
                promptView.setText(defaultPrompt);
            }
        };

        DrawingView drawingView = new DrawingView(activity, bitmap, (extractedBitmap, normalizedCropRect) -> {
            if (promptView != null) {
                promptView.removeCallbacks(resetPrompt);
            }
            dismiss();
            persistAndNotify(extractedBitmap, sourceUri, originalName, normalizedCropRect, listener);
        });
        drawingView.setOnHintListener(message -> {
            if (promptView != null) {
                promptView.removeCallbacks(resetPrompt);
                promptView.setText(message);
                promptView.postDelayed(resetPrompt, 1800L);
            }
        });
        drawingView.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        FrameLayout container = contentView.findViewById(R.id.drawing_layout);
        container.addView(drawingView);

        contentView.findViewById(R.id.btn_crop_cancel).setOnClickListener(v -> {
            if (dialog != null) {
                dialog.cancel();
            }
        });
        contentView.findViewById(R.id.btn_crop_full_image).setOnClickListener(v -> {
            Bitmap full = drawingView.extractFullBitmap();
            dismiss();
            if (full != null) {
                persistAndNotify(full, sourceUri, originalName, null, listener);
            }
        });

        dialog.setOnDismissListener(d -> {
            if (!bitmap.isRecycled()) {
                bitmap.recycle();
            }
        });
        dialog.setContentView(contentView);
        dialog.show();
    }

    private void persistAndNotify(
            @NonNull Bitmap croppedBitmap,
            @NonNull Uri sourceUri,
            @Nullable String originalName,
            @Nullable RectF normalizedCropRect,
            @NonNull OnSelectionCompleteListener listener
    ) {
        executor.submit(() -> {
            Uri savedUri = ImageDecodeUtils.saveBitmapToCache(activity, croppedBitmap);
            activity.runOnUiThread(() -> {
                if (!croppedBitmap.isRecycled()) {
                    croppedBitmap.recycle();
                }
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (savedUri == null) {
                    Toast.makeText(activity, "Could not save selection", Toast.LENGTH_SHORT).show();
                    return;
                }
                listener.onSelectionComplete(savedUri, sourceUri, originalName, normalizedCropRect);
            });
        });
    }

    public void dismiss() {
        if (dialog != null && dialog.isShowing()) {
            dialog.dismiss();
        }
        dialog = null;
    }
}
