package com.miqu.android.gallery.wallpaper;

import android.app.WallpaperManager;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.miqu.android.gallery.R;
import com.bumptech.glide.Glide;
import com.github.chrisbanes.photoview.PhotoView;
import com.google.android.material.appbar.MaterialToolbar;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SetWallpaperActivity extends AppCompatActivity {

    private PhotoView photoView;
    private MaterialToolbar toolbar;
    private WallpaperManager wallpaperManager;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_set_wallpaper);

        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.toolbar), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0);
            return insets;
        });

        wallpaperManager = WallpaperManager.getInstance(this);

        setupViews();

        Uri imageUri = getIntent().getData();
        loadImage(imageUri);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_set_wallpaper_activity, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        } else if (item.getItemId() == R.id.action_set_wallpaper) {
            Bitmap bitmap = getVisibleBitmap(photoView);
            if (bitmap != null) {
                executor.execute(() -> applyWallpaper(bitmap));
            } else {
                Toast.makeText(this, "Failed to get image", Toast.LENGTH_SHORT).show();
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /**
     * Extracts the portion of the bitmap currently visible in the PhotoView after zoom/pan
     */
    private Bitmap getVisibleBitmap(PhotoView photoView) {
        if (photoView.getDrawable() == null) return null;

        Bitmap originalBitmap = ((BitmapDrawable) photoView.getDrawable()).getBitmap();
        if (originalBitmap == null) return null;

        // Get current display matrix
        Matrix displayMatrix = new Matrix();
        photoView.getDisplayMatrix(displayMatrix);

        // Invert the matrix to map view coordinates to bitmap coordinates
        Matrix inverse = new Matrix();
        if (!displayMatrix.invert(inverse)) return originalBitmap;

        // Define visible rectangle in PhotoView coordinates
        float[] topLeft = new float[]{0, 0};
        float[] bottomRight = new float[]{photoView.getWidth(), photoView.getHeight()};
        inverse.mapPoints(topLeft);
        inverse.mapPoints(bottomRight);

        // Compute bitmap rectangle
        int x = (int) Math.max(0, topLeft[0]);
        int y = (int) Math.max(0, topLeft[1]);
        int width = (int) Math.min(originalBitmap.getWidth() - x, bottomRight[0] - topLeft[0]);
        int height = (int) Math.min(originalBitmap.getHeight() - y, bottomRight[1] - topLeft[1]);

        // Crop the bitmap
        return Bitmap.createBitmap(originalBitmap, x, y, width, height);
    }

    private void setupViews() {
        photoView = findViewById(R.id.photo_view);
        photoView.setMaximumScale(20f);

    }

    private void loadImage(Uri uri) {
        if (uri == null) return;


        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int screenWidth = metrics.widthPixels;
        int screenHeight = metrics.heightPixels;

        Glide.with(this)
                .load(uri)
                .override(screenWidth, screenHeight) // use full screen
                .centerCrop()
                .into(photoView);
    }

    private void applyWallpaper(Bitmap bitmap) {
        try {
            wallpaperManager.setBitmap(bitmap, null, true,
                    WallpaperManager.FLAG_LOCK | WallpaperManager.FLAG_SYSTEM);

            runOnUiThread(() -> Toast.makeText(this, "Wallpaper set successfully!", Toast.LENGTH_SHORT).show());
        } catch (IOException e) {
            runOnUiThread(() -> Toast.makeText(this, "Failed to set wallpaper", Toast.LENGTH_LONG).show());
        }
    }
}
