package com.miqu.android.search.lens;

import com.miqu.android.search.EdgeToEdgeHelper;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.miqu.android.search.R;
import com.miqu.android.search.ai.AiChatActivity;
import com.miqu.android.search.main.SettingsActivity;
import com.miqu.android.search.textprocessors.define.Define;
import com.miqu.android.search.textprocessors.translate.Translate;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LensActivity extends AppCompatActivity implements OCRProcessor.OCRCallback {
    private static final String TAG = "LensActivity";
    private static final int CAMERA_PERMISSION_REQUEST_CODE = 100;
    private static final int MAX_DECODE_DIMENSION = 2560;

    private TextInputEditText ocrResultEditText;
    private MaterialButton redrawCircleButton;
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private OCRProcessor ocrProcessor;
    private Bitmap originalImage;
    private Dialog croppingDialog;
    private Uri originalUri;
    private LinearProgressIndicator progressIndicator;
    private View resultContainer;
    private View setupBanner;
    private View emptyStateCard;
    private View previewCard;
    private ImageView previewImageView;

    private final ActivityResultLauncher<String> pickImageLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) {
                    Log.d(TAG, "Image URI: " + uri);
                    originalUri = uri;
                    showCircleToSearchDialog(uri);
                }
            });

    private final ActivityResultLauncher<Intent> captureImageLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Uri imageUri = result.getData().getData();
                    if (imageUri != null) {
                        Log.d(TAG, "Captured image URI: " + imageUri);
                        originalUri = imageUri;
                        showCircleToSearchDialog(imageUri);
                    } else {
                        progressIndicator.setVisibility(View.GONE);
                        Toast.makeText(LensActivity.this, "Uri is empty", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    progressIndicator.setVisibility(View.GONE);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lens);
        EdgeToEdgeHelper.applyToolbarScreen(
                this,
                findViewById(R.id.main),
                findViewById(R.id.app_bar),
                findViewById(R.id.scroll_view),
                null
        );

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        findViewById(R.id.btn_lens_settings).setOnClickListener(v -> launchLensSettings());

        setupBanner = findViewById(R.id.lens_setup_banner);
        findViewById(R.id.btn_lens_setup_action).setOnClickListener(v -> launchLensSettings());
        updateSetupBanner();

        emptyStateCard = findViewById(R.id.lens_empty_state);
        previewCard = findViewById(R.id.lens_preview_card);
        previewImageView = findViewById(R.id.lens_preview_image);
        redrawCircleButton = findViewById(R.id.redraw_circle);
        ocrResultEditText = findViewById(R.id.ocr_result_text_view);
        resultContainer = findViewById(R.id.lens_result_container);
        progressIndicator = findViewById(R.id.progress_indicator_lens);
        ocrProcessor = new OCRProcessor(this, this);

        View.OnClickListener cameraClick = v -> onCameraClicked();
        View.OnClickListener galleryClick = v -> openGallery();
        View.OnClickListener reselectClick = v -> {
            if (originalUri != null) {
                showCircleToSearchDialog(originalUri);
            } else {
                Toast.makeText(LensActivity.this, "No image selected yet.", Toast.LENGTH_SHORT).show();
            }
        };

        findViewById(R.id.capture_image_button).setOnClickListener(cameraClick);
        findViewById(R.id.btn_preview_camera).setOnClickListener(cameraClick);
        findViewById(R.id.pick_from_gallery_button).setOnClickListener(galleryClick);
        findViewById(R.id.btn_preview_gallery).setOnClickListener(galleryClick);
        redrawCircleButton.setOnClickListener(reselectClick);
        previewImageView.setOnClickListener(reselectClick);

        findViewById(R.id.btn_lens_copy).setOnClickListener(v -> {
            String text = getOcrText();
            if (!text.isEmpty()) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("OCR Text", text));
                    Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
                }
            }
        });
        findViewById(R.id.btn_lens_translate).setOnClickListener(v -> {
            String text = getOcrText();
            Intent intent = new Intent(this, Translate.class);
            intent.setAction(Intent.ACTION_TRANSLATE);
            intent.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(intent);
        });
        findViewById(R.id.btn_lens_define).setOnClickListener(v -> {
            String text = getOcrText();
            Intent intent = new Intent(this, Define.class);
            intent.putExtra(Intent.EXTRA_PROCESS_TEXT, text);
            startActivity(intent);
        });
        findViewById(R.id.btn_lens_ask_ai).setOnClickListener(v -> {
            String text = getOcrText();
            Intent intent = new Intent(this, AiChatActivity.class);
            intent.putExtra("INPUT", text);
            startActivity(intent);
        });
        findViewById(R.id.btn_lens_share).setOnClickListener(v -> {
            String text = getOcrText();
            if (!text.isEmpty()) {
                Intent shareIntent = new Intent(Intent.ACTION_SEND);
                shareIntent.setType("text/plain");
                shareIntent.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(shareIntent, "Share extracted text"));
            }
        });

        if (getIntent().hasExtra("IMAGE_URI_RECEVIED_FROM_ASSIST")) {
            String uriString = getIntent().getStringExtra("IMAGE_URI_RECEVIED_FROM_ASSIST");
            if (uriString != null) {
                originalUri = Uri.parse(uriString);
                if (!TessDataManager.isInstalled(this)) {
                    Toast.makeText(this, "Please set up offline OCR first.", Toast.LENGTH_SHORT).show();
                    launchLensSettings();
                    return;
                }
                showCircleToSearchDialog(originalUri);
            }
        }
    }

    private void onCameraClicked() {
        if (!TessDataManager.isInstalled(this)) {
            Toast.makeText(this, "Please set up offline OCR first.", Toast.LENGTH_SHORT).show();
            launchLensSettings();
            return;
        }
        if (ContextCompat.checkSelfPermission(LensActivity.this, android.Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            launchCaptureImageActivity();
        } else {
            ActivityCompat.requestPermissions(
                    LensActivity.this,
                    new String[]{android.Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST_CODE
            );
        }
    }

    private void launchCaptureImageActivity() {
        progressIndicator.setVisibility(View.VISIBLE);
        Intent intent = new Intent(this, CaptureImageActivity.class);
        captureImageLauncher.launch(intent);
    }

    private void openGallery() {
        if (!TessDataManager.isInstalled(this)) {
            Toast.makeText(this, "Please set up offline OCR first.", Toast.LENGTH_SHORT).show();
            launchLensSettings();
            return;
        }
        pickImageLauncher.launch("image/*");
    }

    private void showCircleToSearchDialog(Uri imageUri) {
        if (imageUri == null) {
            progressIndicator.setVisibility(View.GONE);
            Toast.makeText(this, "Image not available", Toast.LENGTH_SHORT).show();
            return;
        }
        progressIndicator.setVisibility(View.VISIBLE);
        executorService.submit(() -> {
            Bitmap decoded = decodeOrientedBitmap(imageUri);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (decoded != null && !decoded.isRecycled()) {
                        decoded.recycle();
                    }
                    return;
                }
                if (decoded == null) {
                    progressIndicator.setVisibility(View.GONE);
                    Toast.makeText(LensActivity.this, "Image not available", Toast.LENGTH_SHORT).show();
                    return;
                }
                previewImageView.setImageBitmap(null);
                if (originalImage != null && !originalImage.isRecycled()) {
                    originalImage.recycle();
                }
                originalImage = decoded;
                previewImageView.setImageBitmap(decoded);
                emptyStateCard.setVisibility(View.GONE);
                previewCard.setVisibility(View.VISIBLE);
                presentCroppingDialog(decoded);
            });
        });
    }

    private void presentCroppingDialog(@NonNull Bitmap bitmap) {
        if (croppingDialog != null && croppingDialog.isShowing()) {
            croppingDialog.dismiss();
        }
        croppingDialog = new Dialog(this, R.style.Theme_Search);
        View circleToSearchView = getLayoutInflater().inflate(R.layout.layout_cicle_to_search, null);

        DrawingView drawingView = new DrawingView(this, bitmap, extractedBitmap -> {
            if (croppingDialog != null && croppingDialog.isShowing()) {
                croppingDialog.dismiss();
            }
            processCroppedImage(extractedBitmap);
        });

        FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        );
        drawingView.setLayoutParams(layoutParams);

        FrameLayout layout = circleToSearchView.findViewById(R.id.drawing_layout);
        layout.addView(drawingView);

        circleToSearchView.findViewById(R.id.btn_crop_cancel).setOnClickListener(v -> {
            if (croppingDialog != null) {
                croppingDialog.cancel();
            }
        });
        circleToSearchView.findViewById(R.id.btn_crop_full_image).setOnClickListener(v -> {
            Bitmap full = drawingView.extractFullBitmap();
            if (croppingDialog != null && croppingDialog.isShowing()) {
                croppingDialog.dismiss();
            }
            if (full != null) {
                processCroppedImage(full);
            } else {
                progressIndicator.setVisibility(View.GONE);
            }
        });

        croppingDialog.setOnCancelListener(d -> progressIndicator.setVisibility(View.GONE));
        croppingDialog.setContentView(circleToSearchView);
        croppingDialog.show();
    }

    @Nullable
    private Bitmap decodeOrientedBitmap(@NonNull Uri uri) {
        try {
            BitmapFactory.Options boundsOpts = new BitmapFactory.Options();
            boundsOpts.inJustDecodeBounds = true;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                BitmapFactory.decodeStream(is, null, boundsOpts);
            }

            int sampleSize = calculateInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, MAX_DECODE_DIMENSION);
            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = sampleSize;
            decodeOpts.inPreferredConfig = Bitmap.Config.ARGB_8888;

            Bitmap raw;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                raw = BitmapFactory.decodeStream(is, null, decodeOpts);
            }
            if (raw == null) return null;

            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try (InputStream exifStream = getContentResolver().openInputStream(uri)) {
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

    private void processCroppedImage(Bitmap bitmap) {
        progressIndicator.setVisibility(View.VISIBLE);
        executorService.submit(() -> ocrProcessor.processImage(bitmap));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (croppingDialog != null && croppingDialog.isShowing()) {
            croppingDialog.dismiss();
        }
        if (previewImageView != null) {
            previewImageView.setImageBitmap(null);
        }
        if (ocrProcessor != null) {
            ocrProcessor.recycle();
        }
        if (originalImage != null && !originalImage.isRecycled()) {
            originalImage.recycle();
            originalImage = null;
        }
        if (!executorService.isShutdown()) {
            executorService.shutdown();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == CAMERA_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                launchCaptureImageActivity();
            } else {
                Toast.makeText(this, "Camera permission is required to use this feature", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onOCRComplete(String extractedText) {
        runOnUiThread(() -> {
            progressIndicator.setVisibility(View.GONE);
            resultContainer.setVisibility(View.VISIBLE);
            if (extractedText == null || extractedText.trim().isEmpty()) {
                ocrResultEditText.setText("No text could be extracted. Try again.");
            } else {
                ocrResultEditText.setText(extractedText);
            }
        });
    }

    private String getOcrText() {
        return ocrResultEditText.getText() != null ? ocrResultEditText.getText().toString().trim() : "";
    }

    private void updateSetupBanner() {
        if (setupBanner != null) {
            setupBanner.setVisibility(TessDataManager.isInstalled(this) ? View.GONE : View.VISIBLE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateSetupBanner();
    }

    private void launchLensSettings() {
        Intent settingsIntent = new Intent(LensActivity.this, SettingsActivity.class);
        settingsIntent.putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_LENS);
        startActivity(settingsIntent);
    }
}
