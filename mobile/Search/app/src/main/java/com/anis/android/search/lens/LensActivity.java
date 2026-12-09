package com.anis.android.search.lens;

import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.anis.android.search.R;
import com.anis.android.search.main.SettingsActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LensActivity extends AppCompatActivity implements OCRProcessor.OCRCallback {
    private TextInputEditText ocrResultEditText;
    private MaterialButton captureButton, galleryButton,redrawCircleButton;
    private static final int CAMERA_PERMISSION_REQUEST_CODE = 100;
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private OCRProcessor ocrProcessor;// Use the new OCRProcessor class
    private Bitmap originalImage;
    private Dialog croppingDialog;
    private Uri originalUri;
    private LinearProgressIndicator progressIndicator;
    private ShapeableImageView settingsImage;

    private final ActivityResultLauncher<String> pickImageLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), new ActivityResultCallback<Uri>() {
                @Override
                public void onActivityResult(Uri uri) {

                    if (uri != null) {
                        Log.d("LensActivity", "Image URI: " + uri);
                        originalUri = uri;
                        showCircleToSearchDialog(uri);

                    }
                }
            });

    private final ActivityResultLauncher<Intent> captureImageLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), new ActivityResultCallback<androidx.activity.result.ActivityResult>() {
                @Override
                public void onActivityResult(androidx.activity.result.ActivityResult result) {

                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri imageUri = result.getData().getData();
                        if (imageUri != null) {
                            Log.d("LensActivity", "Captured image URI: " + imageUri);
                            originalUri = imageUri;
                            showCircleToSearchDialog(imageUri);
                        } else {
                            Toast.makeText(LensActivity.this,"Uri is empty",Toast.LENGTH_SHORT).show();
                        }
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lens);
        captureButton = findViewById(R.id.capture_image_button);
        galleryButton = findViewById(R.id.pick_from_gallery_button);
        redrawCircleButton = findViewById(R.id.redraw_circle);
        ocrResultEditText= findViewById(R.id.ocr_result_text_view);
        ocrProcessor = new OCRProcessor(this,this);
        progressIndicator = findViewById(R.id.progress_indicator_lens);
        settingsImage = findViewById(R.id.lens_settings_icon);
        settingsImage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchLensSettings();
            }
        });


        captureButton.setOnClickListener(v -> {
            if(!tessDataExists()){
                ocrResultEditText.setText("Please set up lens first.");
               launchLensSettings();
                return;
            }
            if (ContextCompat.checkSelfPermission(LensActivity.this, android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                launchCaptureImageActivity();
            } else {
                ActivityCompat.requestPermissions(LensActivity.this, new String[]{android.Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST_CODE);
            }
        });

        galleryButton.setOnClickListener(v -> openGallery());
        redrawCircleButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCircleToSearchDialog(originalUri);
                
            }
        });

        if (getIntent().hasExtra("IMAGE_URI_RECEVIED_FROM_ASSIST")){


            String uriString = getIntent().getStringExtra("IMAGE_URI_RECEVIED_FROM_ASSIST");
            originalUri = Uri.parse(uriString);
            if(!tessDataExists()){
                ocrResultEditText.setText("Please set up lens first.");
                launchLensSettings();
                return;
            }
            showCircleToSearchDialog(originalUri);
        };
    }

    private void launchCaptureImageActivity() {
        progressIndicator.setVisibility(View.VISIBLE);
        Intent intent = new Intent(this, CaptureImageActivity.class);
        captureImageLauncher.launch(intent);
    }

    private void openGallery() {
        if(!tessDataExists()){
            ocrResultEditText.setText("Please set up lens first.");
            launchLensSettings();
            return;
        }


        pickImageLauncher.launch("image/*");
    }
    private void showCircleToSearchDialog(Uri imageUri) {
        progressIndicator.setVisibility(View.VISIBLE);
        Toast.makeText(LensActivity.this, "Draw a circle over the interested area.", Toast.LENGTH_SHORT).show();
        try {
            originalImage = BitmapFactory.decodeStream(getContentResolver().openInputStream(imageUri));
        } catch (Exception e) {
            Log.d("Image setting error", e.toString());
        }
        if (originalImage == null) {
            Toast.makeText(this, "Image not available", Toast.LENGTH_SHORT).show();
            return;
        }

        croppingDialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        View circleToSearchView = getLayoutInflater().inflate(R.layout.layout_cicle_to_search, null);

        DrawingView drawingView = new DrawingView(this, originalImage, new DrawingView.OnDrawingFinishedListener() {
            @Override
            public void onDrawingFinished(Bitmap extractedBitmap) {
                croppingDialog.dismiss();
                processCroppedImage(extractedBitmap);
            }
        });

        // Set the layout parameters for DrawingView
        FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        drawingView.setLayoutParams(layoutParams);

        // Add the DrawingView to the layout
        FrameLayout layout = circleToSearchView.findViewById(R.id.drawing_layout);
        layout.addView(drawingView);
        croppingDialog.setContentView(circleToSearchView);
        croppingDialog.show();
    }

    private void processCroppedImage(Bitmap bitmap) {

        executorService.submit(() -> {
            ocrProcessor.processImage(bitmap);
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (ocrProcessor != null) {
            ocrProcessor.recycle();
        }
        if (executorService != null && !executorService.isShutdown()) {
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
            findViewById(R.id.progress_indicator_lens).setVisibility(View.GONE);
            if (extractedText.trim().isEmpty()) {
                ocrResultEditText.setText("No text could be extracted. Try again.");
                redrawCircleButton.setVisibility(View.VISIBLE);

            } else {
                ocrResultEditText.setText(extractedText);
                redrawCircleButton.setVisibility(View.VISIBLE);
            }

        });
    }

    private boolean tessDataExists() {
        String langDataPath = getFilesDir() + "/tesseract/";
        File languageFile = new File(langDataPath, "tessdata/eng.traineddata");
        return languageFile.exists();
    }
    private void launchLensSettings() {
        Intent settingsIntent = new Intent(LensActivity.this, LensSettings.class);
        startActivity(settingsIntent);
    }
}


