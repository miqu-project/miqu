package com.miqu.android.gallery.storage;

import android.app.PendingIntent;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.galleryview.GalleryMediaItem;
import com.miqu.android.gallery.utils.MediaConfirmDialogs;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.miqu.android.gallery.viewers.ViewerActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Storage Manager screen: inspects MediaStore footprint, app attribution, large files, and metadata.
 */
public class StorageManagerActivity extends AppCompatActivity implements StorageManagerAdapter.Listener {

    private static final long LARGE_FILE_THRESHOLD_BYTES = 10L * 1024L * 1024L; // 10 MB
    private static final String STORAGE_POOL_ID = "storage_manager";
    private static final int MAX_APP_CHIPS = 15;

    private enum SortOrder { LARGEST, SMALLEST, NEWEST, OLDEST, NAME_ASC, NAME_DESC }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final StorageScanner scanner = new StorageScanner();

    private MaterialToolbar toolbar;
    private LinearProgressIndicator progressIndicator;
    private TextView textTotalSize;
    private TextView textTotalBreakdown;
    private TextView textFilteredCount;
    private View barPhotos;
    private View barVideos;
    private Chip chipAll;
    private Chip chipLarge;
    private Chip chipVideos;
    private Chip chipPhotos;
    private View appChipsScroll;
    private ChipGroup appChipGroup;
    private RecyclerView recyclerView;
    private TextView textEmpty;
    private View selectionBar;
    private TextView textSelectionSummary;
    private OnBackPressedCallback selectionBackCallback;
    private View btnTrashSelected;

    private StorageManagerAdapter adapter;
    private StorageScanResult latestResult;
    private List<StorageMediaItem> currentFiltered = new ArrayList<>();

    private boolean filterLarge = false;
    private boolean filterVideos = false;
    private boolean filterPhotos = false;
    private SortOrder currentSort = SortOrder.LARGEST;
    private String selectedAppKey = null; // null = All Apps
    private long knownMediaVersion = -1L;

    private final ActivityResultLauncher<IntentSenderRequest> mediaActionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    onMediaModified();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_storage_manager);

        bindViews();
        applyWindowInsets();
        setupToolbar();
        setupFilters();
        setupRecyclerView();
        setupSelectionActions();
        setupBackHandling();

        startScan();
    }

    private void bindViews() {
        toolbar = findViewById(R.id.toolbar);
        progressIndicator = findViewById(R.id.progressIndicator);
        textTotalSize = findViewById(R.id.textTotalSize);
        textTotalBreakdown = findViewById(R.id.textTotalBreakdown);
        textFilteredCount = findViewById(R.id.textFilteredCount);
        barPhotos = findViewById(R.id.barPhotos);
        barVideos = findViewById(R.id.barVideos);
        chipAll = findViewById(R.id.chipAll);
        chipLarge = findViewById(R.id.chipLarge);
        chipVideos = findViewById(R.id.chipVideos);
        chipPhotos = findViewById(R.id.chipPhotos);
        appChipsScroll = findViewById(R.id.appChipsScroll);
        appChipGroup = findViewById(R.id.appChipGroup);
        recyclerView = findViewById(R.id.recyclerView);
        textEmpty = findViewById(R.id.textEmpty);
        selectionBar = findViewById(R.id.selectionBar);
        textSelectionSummary = findViewById(R.id.textSelectionSummary);
        btnTrashSelected = findViewById(R.id.btnTrashSelected);
    }

    private void applyWindowInsets() {
        View appBarLayout = findViewById(R.id.appBarLayout);
        ViewCompat.setOnApplyWindowInsetsListener(appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        final int baseBottomPad = Math.round(96 * getResources().getDisplayMetrics().density);
        ViewCompat.setOnApplyWindowInsetsListener(recyclerView, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), baseBottomPad + navBars.bottom);
            return insets;
        });

        final int baseMargin = Math.round(16 * getResources().getDisplayMetrics().density);
        ViewCompat.setOnApplyWindowInsetsListener(selectionBar, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            lp.bottomMargin = baseMargin + navBars.bottom;
            v.setLayoutParams(lp);
            return insets;
        });
    }

    private void setupToolbar() {
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }
    }

    private void setupFilters() {
        chipAll.setOnClickListener(v -> {
            filterLarge = false;
            filterVideos = false;
            filterPhotos = false;
            syncFilterChips();
            applyFilterAndSort();
        });

        chipLarge.setOnClickListener(v -> {
            filterLarge = chipLarge.isChecked();
            syncFilterChips();
            applyFilterAndSort();
        });

        chipVideos.setOnClickListener(v -> {
            filterVideos = chipVideos.isChecked();
            syncFilterChips();
            applyFilterAndSort();
        });

        chipPhotos.setOnClickListener(v -> {
            filterPhotos = chipPhotos.isChecked();
            syncFilterChips();
            applyFilterAndSort();
        });
    }

    private void syncFilterChips() {
        boolean anyActive = filterLarge || filterVideos || filterPhotos;
        chipAll.setChecked(!anyActive);
        chipLarge.setChecked(filterLarge);
        chipVideos.setChecked(filterVideos);
        chipPhotos.setChecked(filterPhotos);
    }

    private void setupRecyclerView() {
        adapter = new StorageManagerAdapter(this);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);
    }

    private void setupSelectionActions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            btnTrashSelected.setVisibility(View.GONE);
        }
        btnTrashSelected.setOnClickListener(v -> performTrashSelected());
        findViewById(R.id.btnDeleteSelected).setOnClickListener(v -> performDeleteSelected());
    }

    private void setupBackHandling() {
        selectionBackCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (adapter.isSelectionMode()) {
                    adapter.clearSelection();
                    updateSelectionUi();
                } else {
                    setEnabled(false);
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, selectionBackCallback);
    }

    @Override
    protected void onResume() {
        super.onResume();
        long ver = SharedMediaPool.getMediaVersion();
        if (knownMediaVersion != -1L && ver != knownMediaVersion) {
            startScan();
        }
    }

    private void startScan() {
        knownMediaVersion = SharedMediaPool.getMediaVersion();
        progressIndicator.setVisibility(View.VISIBLE);

        executor.execute(() -> {
            StorageScanResult result = scanner.scan(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                progressIndicator.setVisibility(View.GONE);
                latestResult = result;
                renderSummary(result);
                renderAppChips(result.appStats);
                applyFilterAndSort();
            });
        });
    }

    private void renderSummary(StorageScanResult result) {
        textTotalSize.setText(Formatter.formatFileSize(this, result.totalBytes));
        String photosStr = result.photoCount + " photos (" + Formatter.formatFileSize(this, result.photoBytes) + ")";
        String videosStr = result.videoCount + " videos (" + Formatter.formatFileSize(this, result.videoBytes) + ")";
        textTotalBreakdown.setText(photosStr + " • " + videosStr);

        LinearLayout.LayoutParams photoLp = (LinearLayout.LayoutParams) barPhotos.getLayoutParams();
        LinearLayout.LayoutParams videoLp = (LinearLayout.LayoutParams) barVideos.getLayoutParams();
        if (result.totalBytes > 0) {
            photoLp.weight = Math.max(0.05f, (float) result.photoBytes / result.totalBytes);
            videoLp.weight = Math.max(0.05f, (float) result.videoBytes / result.totalBytes);
            if (result.photoBytes == 0) photoLp.weight = 0f;
            if (result.videoBytes == 0) videoLp.weight = 0f;
        } else {
            photoLp.weight = 1f;
            videoLp.weight = 1f;
        }
        barPhotos.setLayoutParams(photoLp);
        barVideos.setLayoutParams(videoLp);
    }

    private void renderAppChips(List<StorageScanResult.AppStorageStat> appStats) {
        appChipGroup.setOnCheckedStateChangeListener(null);
        appChipGroup.removeAllViews();

        if (appStats.isEmpty()) {
            appChipsScroll.setVisibility(View.GONE);
            selectedAppKey = null;
            return;
        }

        appChipsScroll.setVisibility(View.VISIBLE);
        boolean matchedSelected = false;

        Chip allChip = createAppChip("All apps", null);
        appChipGroup.addView(allChip);
        if (selectedAppKey == null) {
            allChip.setChecked(true);
            matchedSelected = true;
        }

        int limit = Math.min(appStats.size(), MAX_APP_CHIPS);
        for (int i = 0; i < limit; i++) {
            StorageScanResult.AppStorageStat stat = appStats.get(i);
            String label = stat.appLabel + " • " + Formatter.formatFileSize(this, stat.totalBytes);
            Chip chip = createAppChip(label, stat.packageKey);
            appChipGroup.addView(chip);
            if (stat.packageKey.equals(selectedAppKey)) {
                chip.setChecked(true);
                matchedSelected = true;
            }
        }

        if (!matchedSelected) {
            selectedAppKey = null;
            allChip.setChecked(true);
        }

        appChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            Chip checked = group.findViewById(checkedIds.get(0));
            selectedAppKey = checked != null ? (String) checked.getTag() : null;
            applyFilterAndSort();
        });
    }

    private Chip createAppChip(String text, String packageKey) {
        Chip chip = new Chip(this);
        chip.setId(View.generateViewId());
        chip.setText(text);
        chip.setTag(packageKey);
        chip.setCheckable(true);
        chip.setClickable(true);
        return chip;
    }

    private void applyFilterAndSort() {
        if (latestResult == null) return;

        List<StorageMediaItem> filtered = new ArrayList<>();
        long filteredBytes = 0L;

        for (StorageMediaItem item : latestResult.items) {
            if (selectedAppKey != null) {
                String itemKey = item.ownerPackage == null || item.ownerPackage.isEmpty()
                        ? StorageScanner.UNKNOWN_APP_KEY
                        : item.ownerPackage;
                if (!selectedAppKey.equals(itemKey)) continue;
            }

            if (filterLarge && item.sizeBytes < LARGE_FILE_THRESHOLD_BYTES) {
                continue;
            }
            if (filterPhotos || filterVideos) {
                if (item.isVideo && !filterVideos) continue;
                if (!item.isVideo && !filterPhotos) continue;
            }

            filtered.add(item);
            filteredBytes += item.sizeBytes;
        }

        Collections.sort(filtered, (a, b) -> {
            switch (currentSort) {
                case SMALLEST:
                    return Long.compare(a.sizeBytes, b.sizeBytes);
                case NEWEST:
                    return Long.compare(b.getBestDateMillis(), a.getBestDateMillis());
                case OLDEST:
                    return Long.compare(a.getBestDateMillis(), b.getBestDateMillis());
                case NAME_ASC:
                    return a.displayName.compareToIgnoreCase(b.displayName);
                case NAME_DESC:
                    return b.displayName.compareToIgnoreCase(a.displayName);
                case LARGEST:
                default:
                    return Long.compare(b.sizeBytes, a.sizeBytes);
            }
        });

        currentFiltered = filtered;
        adapter.retainVisibleSelections(filtered);
        adapter.submitList(filtered);

        textFilteredCount.setText(filtered.size() + " items • " + Formatter.formatFileSize(this, filteredBytes));
        textEmpty.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
        updateSelectionUi();
    }

    private void updateSelectionUi() {
        int count = adapter.getSelectedCount();
        if (selectionBackCallback != null) {
            selectionBackCallback.setEnabled(adapter.isSelectionMode());
        }
        if (count > 0) {
            selectionBar.setVisibility(View.VISIBLE);
            String sizeStr = Formatter.formatFileSize(this, adapter.getSelectedBytes());
            textSelectionSummary.setText(count + " selected • " + sizeStr);
        } else {
            selectionBar.setVisibility(View.GONE);
        }
        invalidateOptionsMenu();
    }

    @Override
    public void onItemClick(StorageMediaItem item, int position) {
        if (adapter.isSelectionMode()) {
            adapter.toggleSelection(item.id);
            updateSelectionUi();
            return;
        }
        openInViewer(item, position);
    }

    @Override
    public void onItemLongClick(StorageMediaItem item, int position) {
        adapter.toggleSelection(item.id);
        updateSelectionUi();
    }

    @Override
    public void onInspectMetadata(StorageMediaItem item) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View sheetView = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_storage_metadata, null);
        dialog.setContentView(sheetView);

        TextView sheetTitle = sheetView.findViewById(R.id.sheetTitle);
        LinearLayout container = sheetView.findViewById(R.id.metadataContainer);
        View btnOpen = sheetView.findViewById(R.id.btnSheetOpen);

        sheetTitle.setText(item.displayName.isEmpty() ? "File Metadata" : item.displayName);
        addMetadataRow(container, "Loading metadata…", "Reading file & EXIF tags");

        btnOpen.setOnClickListener(v -> {
            dialog.dismiss();
            int idx = currentFiltered.indexOf(item);
            if (idx >= 0) {
                openInViewer(item, idx);
            }
        });

        dialog.show();

        executor.execute(() -> {
            List<StorageScanner.MetadataRow> rows = scanner.inspectMetadata(this, item);
            runOnUiThread(() -> {
                if (!dialog.isShowing()) return;
                container.removeAllViews();
                for (StorageScanner.MetadataRow row : rows) {
                    addMetadataRow(container, row.label, row.value);
                }
            });
        });
    }

    private void addMetadataRow(LinearLayout container, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        int vPad = Math.round(6 * getResources().getDisplayMetrics().density);
        row.setPadding(0, vPad, 0, vPad);

        TextView tvLabel = new TextView(this);
        tvLabel.setText(label);
        tvLabel.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall);
        tvLabel.setAlpha(0.7f);

        TextView tvValue = new TextView(this);
        tvValue.setText(value);
        tvValue.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        tvValue.setTextIsSelectable(true);

        row.addView(tvLabel);
        row.addView(tvValue);
        container.addView(row);
    }

    private void openInViewer(StorageMediaItem item, int position) {
        ArrayList<GalleryMediaItem> pool = SharedMediaPool.getPool(STORAGE_POOL_ID);
        pool.clear();
        for (StorageMediaItem m : currentFiltered) {
            pool.add(m.toGalleryMediaItem());
        }

        Intent intent = new Intent(this, ViewerActivity.class);
        intent.putExtra("clicked_position", position);
        intent.putExtra("clicked_id", item.id);
        intent.putExtra("album_id", STORAGE_POOL_ID);
        startActivity(intent);
    }

    private void performTrashSelected() {
        List<Uri> uris = getSelectedUris();
        if (uris.isEmpty()) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaConfirmDialogs.confirmTrash(this, uris.size(), () -> {
                PendingIntent req = MediaStore.createTrashRequest(getContentResolver(), uris, true);
                mediaActionLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
            });
        }
    }

    private void performDeleteSelected() {
        List<Uri> uris = getSelectedUris();
        if (uris.isEmpty()) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaConfirmDialogs.confirmPermanentDelete(this, uris.size(), () -> {
                PendingIntent req = MediaStore.createDeleteRequest(getContentResolver(), uris);
                mediaActionLauncher.launch(new IntentSenderRequest.Builder(req.getIntentSender()).build());
            });
        } else {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Delete permanently?")
                    .setMessage("Delete " + uris.size() + " selected items from your device?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete", (d, w) -> executor.execute(() -> {
                        int deleted = 0;
                        for (Uri uri : uris) {
                            try {
                                if (getContentResolver().delete(uri, null, null) > 0) {
                                    deleted++;
                                }
                            } catch (Exception ignored) {
                            }
                        }
                        int finalDeleted = deleted;
                        runOnUiThread(() -> {
                            if (finalDeleted > 0) {
                                onMediaModified();
                            } else {
                                Toast.makeText(this, "Could not delete selected files", Toast.LENGTH_SHORT).show();
                            }
                        });
                    }))
                    .show();
        }
    }

    private List<Uri> getSelectedUris() {
        List<StorageMediaItem> selected = adapter.getSelectedItems();
        List<Uri> uris = new ArrayList<>(selected.size());
        for (StorageMediaItem item : selected) {
            uris.add(item.uri);
        }
        return uris;
    }

    private void onMediaModified() {
        SharedMediaPool.notifyMediaChanged();
        adapter.clearSelection();
        updateSelectionUi();
        startScan();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_storage_manager, menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        boolean selecting = adapter != null && adapter.isSelectionMode();
        MenuItem selectAll = menu.findItem(R.id.action_select_all);
        MenuItem clear = menu.findItem(R.id.action_clear_selection);
        if (selectAll != null) selectAll.setVisible(selecting);
        if (clear != null) clear.setVisible(selecting);
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        } else if (id == R.id.action_select_all) {
            adapter.selectAllCurrent();
            updateSelectionUi();
            return true;
        } else if (id == R.id.action_clear_selection) {
            adapter.clearSelection();
            updateSelectionUi();
            return true;
        } else if (id == R.id.action_sort) {
            showSortBottomSheet();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void showSortBottomSheet() {
        BottomSheetDialog sortSheet = new BottomSheetDialog(this);
        View view = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_storage_sort, null);
        sortSheet.setContentView(view);

        RadioGroup radioGroup = view.findViewById(R.id.radioGroup);
        switch (currentSort) {
            case SMALLEST: radioGroup.check(R.id.rbSmallest); break;
            case NEWEST: radioGroup.check(R.id.rbNewest); break;
            case OLDEST: radioGroup.check(R.id.rbOldest); break;
            case NAME_ASC: radioGroup.check(R.id.rbNameAsc); break;
            case NAME_DESC: radioGroup.check(R.id.rbNameDesc); break;
            case LARGEST:
            default: radioGroup.check(R.id.rbLargest); break;
        }

        int[] optionIds = {
                R.id.rbLargest,
                R.id.rbSmallest,
                R.id.rbNewest,
                R.id.rbOldest,
                R.id.rbNameAsc,
                R.id.rbNameDesc
        };
        SortOrder[] orders = {
                SortOrder.LARGEST,
                SortOrder.SMALLEST,
                SortOrder.NEWEST,
                SortOrder.OLDEST,
                SortOrder.NAME_ASC,
                SortOrder.NAME_DESC
        };
        for (int i = 0; i < optionIds.length; i++) {
            final SortOrder targetOrder = orders[i];
            View option = view.findViewById(optionIds[i]);
            if (option != null) {
                option.setOnClickListener(v -> {
                    if (currentSort != targetOrder) {
                        currentSort = targetOrder;
                        applyFilterAndSort();
                    }
                    sortSheet.dismiss();
                });
            }
        }

        sortSheet.show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        SharedMediaPool.clearPool(STORAGE_POOL_ID);
        executor.shutdownNow();
    }
}
