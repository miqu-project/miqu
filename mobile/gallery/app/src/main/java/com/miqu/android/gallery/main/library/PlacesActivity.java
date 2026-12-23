package com.miqu.android.gallery.main.library;

import android.Manifest;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.db.PlacesDatabase;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PlacesActivity extends AppCompatActivity {

    private ExecutorService executorService;
    private LibraryAdapter adapter;
    private LinearProgressIndicator progressBar;
    private TextView emptyText;
    private View permissionPrompt;
    private RecyclerView recyclerView;

    private final ActivityResultLauncher<String> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    loadPlaces();
                } else {
                    showPermissionPrompt();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_places);

        AppBarLayout appBarLayout = findViewById(R.id.appBarLayout);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        progressBar = findViewById(R.id.progressBar);
        emptyText = findViewById(R.id.emptyText);
        permissionPrompt = findViewById(R.id.permissionPrompt);
        recyclerView = findViewById(R.id.recyclerPlaces);
        MaterialButton btnGrant = findViewById(R.id.btnGrantLocation);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            appBarLayout.setPadding(0, bars.top, 0, 0);
            recyclerView.setPadding(
                    recyclerView.getPaddingLeft(),
                    recyclerView.getPaddingTop(),
                    recyclerView.getPaddingRight(),
                    bars.bottom + dp(24)
            );
            return insets;
        });

        executorService = Executors.newSingleThreadExecutor();
        adapter = new LibraryAdapter(this);
        adapter.setOnPlaceLongClickListener(this::showRenamePlaceDialog);
        recyclerView.setLayoutManager(new GridLayoutManager(this, 2));
        recyclerView.setAdapter(adapter);

        btnGrant.setOnClickListener(v -> requestLocationPermission());

        if (PlacesLoader.hasMediaLocationPermission(this)) {
            loadPlaces();
        } else {
            showPermissionPrompt();
        }
    }

    private void requestLocationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            permissionLauncher.launch(Manifest.permission.ACCESS_MEDIA_LOCATION);
        } else {
            loadPlaces();
        }
    }

    private void showPermissionPrompt() {
        progressBar.setVisibility(View.GONE);
        emptyText.setVisibility(View.GONE);
        recyclerView.setVisibility(View.GONE);
        permissionPrompt.setVisibility(View.VISIBLE);
    }

    private void loadPlaces() {
        permissionPrompt.setVisibility(View.GONE);
        emptyText.setVisibility(View.GONE);
        recyclerView.setVisibility(View.VISIBLE);
        progressBar.setVisibility(View.VISIBLE);

        executorService.execute(() -> {
            try {
                List<Album> places = new PlacesLoader().loadPlaces(this);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progressBar.setVisibility(View.GONE);
                    adapter.updatePlaces(places);
                    if (places.isEmpty()) {
                        emptyText.setText("No geotagged photos or videos found");
                        emptyText.setVisibility(View.VISIBLE);
                    } else {
                        emptyText.setVisibility(View.GONE);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    progressBar.setVisibility(View.GONE);
                    emptyText.setText("Error loading places");
                    emptyText.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private void showRenamePlaceDialog(Album placeAlbum) {
        String cellKey = PlacesDatabase.parseCellKey(placeAlbum.id);
        if (cellKey == null) return;

        EditText input = new EditText(this);
        input.setText(placeAlbum.name);
        input.setSelection(input.getText().length());
        int pad = dp(20);
        input.setPadding(pad, dp(12), pad, dp(12));

        new MaterialAlertDialogBuilder(this)
                .setTitle("Rename place")
                .setView(input)
                .setPositiveButton("Save", (dialog, which) -> {
                    String newName = input.getText().toString().trim();
                    if (!newName.isEmpty()) {
                        executorService.execute(() -> {
                            PlacesDatabase db = PlacesDatabase.getInstance(this);
                            PlacesDatabase.PlaceLabel existing = db.getAllLabels().get(cellKey);
                            double lat = existing != null ? existing.lat : 0;
                            double lon = existing != null ? existing.lon : 0;
                            db.upsertLabel(cellKey, newName, lat, lon, true);
                            runOnUiThread(this::loadPlaces);
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (executorService != null) {
            executorService.shutdown();
        }
    }
}
