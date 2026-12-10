package com.miqu.android.search.lens;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import androidx.camera.core.Camera;
import androidx.camera.core.CameraControl;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.FileProvider;

import com.miqu.android.search.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CaptureImageActivity extends AppCompatActivity {

    private static final String TAG = "CaptureImageActivity";
    private PreviewView previewView;
    private ImageCapture imageCapture;
    private ExecutorService cameraExecutor;
    private CircularProgressIndicator progressIndicator;
    private MaterialButton captureButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_capture_image);

        previewView = findViewById(R.id.previewView);
        captureButton = findViewById(R.id.captureButton);
        progressIndicator = findViewById(R.id.progress_indicator);
        com.google.android.material.appbar.MaterialToolbar toolbar = findViewById(R.id.capture_toolbar);
        if (toolbar != null) {
            toolbar.setNavigationOnClickListener(v -> finish());
        }
        cameraExecutor = Executors.newSingleThreadExecutor();
        startCamera();
        captureButton.setOnClickListener(v -> takePhoto());
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture = ProcessCameraProvider.getInstance(this);
        cameraProviderFuture.addListener(() -> {
            try {
                ProcessCameraProvider cameraProvider = cameraProviderFuture.get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());
                imageCapture = new ImageCapture.Builder().build();
                CameraSelector cameraSelector = new CameraSelector.Builder()
                        .requireLensFacing(CameraSelector.LENS_FACING_BACK)
                        .build();
                cameraProvider.unbindAll();
                Camera camera =  cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageCapture);
                CameraControl cameraControl = camera.getCameraControl();
                cameraControl.setLinearZoom((float)0.3);

            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Camera initialization failed", e);
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(this));
    }

    private void takePhoto() {
        if (imageCapture == null) {
            Toast.makeText(this, "Camera is still initializing.", Toast.LENGTH_SHORT).show();
            return;
        }
        File photoFile = new File(getExternalFilesDir(null), new SimpleDateFormat("yyyy-MM-dd-HH-mm-ss-SSS", java.util.Locale.US).format(new Date()) + ".jpg");
        ImageCapture.OutputFileOptions outputOptions = new ImageCapture.OutputFileOptions.Builder(photoFile).build();
        progressIndicator.setVisibility(View.VISIBLE);
        imageCapture.takePicture(outputOptions, cameraExecutor, new ImageCapture.OnImageSavedCallback() {
            @Override
            public void onImageSaved(ImageCapture.OutputFileResults outputFileResults) {
                Uri savedUri = FileProvider.getUriForFile(
                        CaptureImageActivity.this,
                         "com.miqu.android.search.fileprovider",
                        photoFile
                );


                Log.d(TAG, "Photo saved successfully: " + savedUri);
                Intent resultIntent = new Intent();
                resultIntent.setData(savedUri);
                setResult(RESULT_OK, resultIntent);
                finish();
            }

            @Override
            public void onError(ImageCaptureException exception) {
                Log.e(TAG, "Error capturing image", exception);
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    Toast.makeText(CaptureImageActivity.this, "Failed to capture image", Toast.LENGTH_SHORT).show();
                });
            }
        });

    }


    @Override
    protected void onDestroy() {
        super.onDestroy();
        cameraExecutor.shutdown();
    }
}
