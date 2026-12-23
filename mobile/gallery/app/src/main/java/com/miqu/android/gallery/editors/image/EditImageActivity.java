package com.miqu.android.gallery.editors.image;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.*;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.alexvasilkov.gestures.GestureController;
import com.alexvasilkov.gestures.State;
import com.alexvasilkov.gestures.views.GestureImageView;
import com.miqu.android.gallery.R;
import com.canhub.cropper.CropImageView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.slider.Slider;
import com.google.android.material.slider.LabelFormatter;
import com.miqu.android.gallery.utils.SharedMediaPool;
import com.miqu.android.gallery.vault.VaultDatabase;
import com.miqu.android.gallery.vault.VaultItem;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.*;
import java.util.concurrent.*;

public class EditImageActivity extends AppCompatActivity {


    // ==================== ENUMS ====================
    private enum UIState { ACTIONS, SUBACTIONS }
    private enum Mode { FILTER, ADJUST, CROP, TEXT }
    private enum AdjustmentType { BRIGHTNESS, CONTRAST, SATURATION, NONE }

    // ==================== UI COMPONENTS ====================
    private GestureImageView imageView;
    private CropImageView cropImageView;
    private LinearLayout actionPanel;
    private LinearLayout subActionPanel;
    private Slider slider;
    private LinearLayout editTextContainer;
    private AppCompatEditText editText;
    private MaterialButton editTextSubmitBtn;
    private TextView previewText;

    private LinearLayout colorPicker;
    private RecyclerView subActionsRecyclerView;
    private MaterialToolbar toolbar;

    // ==================== STATE MANAGEMENT ====================
    private UIState currentUIState = UIState.ACTIONS;
    private OnBackPressedCallback subActionBackCallback;
    private Mode currentMode;
    private int selectedFilterIndex = -1;
    private int selectedCropIndex = -1;
    private int selectedAdjustmentIndex = -1;
    private int selectedTextItemIndex = -1;
    private boolean isCropModeActive = false;

    // Adjustment state
    private AdjustmentType currentAdjustmentType = AdjustmentType.NONE;
    private float currentBrightness = 0f;
    private float currentContrast = 1f;
    private float currentSaturation = 1f;
    private float currentStraightenAngle = 0f;

    // Text state
    private float currentTextSize = 48f;
    private int currentTextColor = Color.WHITE;

    // Preview bitmaps
    private Bitmap straightenPreviewBitmap = null;
    private Bitmap adjustmentPreviewBitmap = null;

    // ==================== BITMAP MANAGEMENT ====================
    private Bitmap originalBitmap;
    private Bitmap workingBitmap;
    private Bitmap previewBitmap;

    // Memory optimization
    private static final int PREVIEW_SIZE = 300;
    private static final int MAX_BITMAP_DIMENSION = 2048;

    private Uri sourceUri;
    private boolean isSaving = false;

    // ==================== THREADING ====================
    private ExecutorService executorService;
    private final Object bitmapLock = new Object();

    // ==================== DATA MODELS ====================
    private List<ActionItem> adjustmentItems = new ArrayList<>();
    private List<ActionItem> cropActionItems = new ArrayList<>();
    private List<ActionItem> textActionItems = new ArrayList<>();
    private List<FilterItem> filterItems = new ArrayList<>();

    // ==================== LIFECYCLE ====================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);

        setContentView(R.layout.activity_edit_image);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });





        initThreading();
        initViews();
        supportPostponeEnterTransition();
        setupRecyclerView();
        setupClickListeners();
        setupSlider();
        setupEditText();
        loadImageFromIntent();

        subActionBackCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (currentUIState == UIState.SUBACTIONS) {
                    discardChanges();
                } else {
                    setEnabled(false);
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, subActionBackCallback);

        imageView.getController().addOnStateChangeListener(new GestureController.OnStateChangeListener() {
            @Override
            public void onStateChanged(State state) {
                if (currentUIState != UIState.ACTIONS) return;
                float currentZoom = state.getZoom();

                // Use a tiny buffer (1.01f) to account for float precision.
                // If it's at base scale (1.0), show the panel.
                if (currentZoom <= 1.01f) {
                    if (actionPanel.getVisibility() == View.GONE) {
                        actionPanel.setVisibility(View.VISIBLE);
                    }
                }
                // If it's zoomed in, hide the panel so the user can see the image.
                else {
                    if (actionPanel.getVisibility() == View.VISIBLE) {
                        actionPanel.setVisibility(View.GONE);
                    }
                }
            }

            @Override
            public void onStateReset(State oldState, State newState) {
                if (currentUIState != UIState.ACTIONS) return;
                // This handles when the user double-taps to instantly zoom back out.
                if (actionPanel.getVisibility() == View.GONE) {
                    actionPanel.setVisibility(View.VISIBLE);
                }
            }
        });


    }

    private void initThreading() {
        executorService = Executors.newFixedThreadPool(
                Math.max(2, Runtime.getRuntime().availableProcessors() - 1)
        );
    }

    private void initViews() {
        imageView = findViewById(R.id.imageView);

        imageView.setTransitionName("viewer_edit_transition");

        cropImageView = findViewById(R.id.cropImageView);
        actionPanel = findViewById(R.id.actionPanel);
        subActionPanel = findViewById(R.id.subActionPanel);
        slider = findViewById(R.id.slider);
        editTextContainer = findViewById(R.id.editTextContainer);
        editText = findViewById(R.id.editText);
        editTextSubmitBtn = findViewById(R.id.addTextDone);
        previewText = findViewById(R.id.previewText);
        subActionsRecyclerView = findViewById(R.id.recyclerView);
    }

    private void setupRecyclerView() {
        subActionsRecyclerView.setLayoutManager(
                new LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        );
    }

    private void setupClickListeners() {
        findViewById(R.id.btnFilter).setOnClickListener(v -> openFilterMode());
        findViewById(R.id.btnAdjust).setOnClickListener(v -> openAdjustMode());
        findViewById(R.id.btnCrop).setOnClickListener(v -> openCropMode());
        findViewById(R.id.btnText).setOnClickListener(v -> openTextMode());

        findViewById(R.id.btnDone).setOnClickListener(v -> applyAndConfirm());
        findViewById(R.id.btnDiscard).setOnClickListener(v -> discardChanges());


        findViewById(R.id.close_editor).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        findViewById(R.id.finish_editing).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finishEditing();
            }
        });
    }

    private void finishEditing() {
        if (isSaving) return;
        if (currentUIState == UIState.SUBACTIONS) {
            applyAndConfirm();
        }

        final Bitmap bitmapToSave;
        synchronized (bitmapLock) {
            if (workingBitmap == null || workingBitmap.isRecycled()) {
                Toast.makeText(this, "Nothing to save", Toast.LENGTH_SHORT).show();
                return;
            }
            bitmapToSave = workingBitmap.copy(Bitmap.Config.ARGB_8888, false);
        }

        isSaving = true;
        Toast.makeText(this, "Saving...", Toast.LENGTH_SHORT).show();

        executorService.execute(() -> {
            try {
                if (isVaultUri(sourceUri)) {
                    saveEditedToVault(bitmapToSave);
                } else {
                    saveEditedToMediaStore(bitmapToSave);
                }
                SharedMediaPool.notifyMediaChanged();
                runOnUiThread(() -> {
                    isSaving = false;
                    Toast.makeText(this, "Image saved", Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                });
            } catch (Exception e) {
                e.printStackTrace();
                runOnUiThread(() -> {
                    isSaving = false;
                    Toast.makeText(this, "Failed to save image", Toast.LENGTH_SHORT).show();
                });
            } finally {
                if (!bitmapToSave.isRecycled()) {
                    bitmapToSave.recycle();
                }
            }
        });
    }

    private boolean isVaultUri(Uri uri) {
        if (uri == null) return false;
        String path = uri.getPath();
        return "file".equals(uri.getScheme()) && path != null && path.contains(".miqu_vault");
    }

    private void saveEditedToVault(Bitmap bitmap) throws Exception {
        File vaultDir = new File(getFilesDir(), ".miqu_vault");
        if (!vaultDir.exists()) vaultDir.mkdirs();

        String fileName = "edited_" + System.currentTimeMillis() + ".jpg";
        File destFile = new File(vaultDir, fileName);
        try (FileOutputStream out = new FileOutputStream(destFile)) {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                throw new IllegalStateException("Bitmap compression failed");
            }
            out.flush();
        }

        long now = System.currentTimeMillis();
        VaultItem vaultItem = new VaultItem(
                0,
                Uri.fromFile(destFile).toString(),
                destFile.getAbsolutePath(),
                fileName,
                now,
                false,
                0,
                bitmap.getWidth(),
                bitmap.getHeight()
        );
        VaultDatabase.getInstance(this).insert(vaultItem);
    }

    private void saveEditedToMediaStore(Bitmap bitmap) throws Exception {
        String fileName = "edited_" + System.currentTimeMillis() + ".jpg";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MiquEditor");
            values.put(MediaStore.Images.Media.WIDTH, bitmap.getWidth());
            values.put(MediaStore.Images.Media.HEIGHT, bitmap.getHeight());
            values.put(MediaStore.Images.Media.IS_PENDING, 1);

            Uri outUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (outUri == null) throw new IllegalStateException("Failed to create MediaStore entry");
            try {
                try (OutputStream out = getContentResolver().openOutputStream(outUri)) {
                    if (out == null || !bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                        throw new IllegalStateException("Failed to write edited bitmap");
                    }
                    out.flush();
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                getContentResolver().update(outUri, done, null, null);
            } catch (Exception e) {
                getContentResolver().delete(outUri, null, null);
                throw e;
            }
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MiquEditor");
            if (!dir.exists()) dir.mkdirs();
            File destFile = new File(dir, fileName);
            try (FileOutputStream out = new FileOutputStream(destFile)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                    throw new IllegalStateException("Failed to write edited bitmap");
                }
                out.flush();
            }
            MediaScannerConnection.scanFile(this, new String[]{destFile.getAbsolutePath()}, new String[]{"image/jpeg"}, null);
        }
    }

    private void setupEditText(){
        editText.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable editable) {}

            @Override
            public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {}

            @Override
            public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                previewText.setText(charSequence);
                updateTextPreview();
            }
        });
        editTextSubmitBtn.setOnClickListener(view -> {
            editText.clearFocus();
            hideEditContainerAndCo();
            updateTextPreview();
        });

        previewText.setOnTouchListener(new View.OnTouchListener() {
            private float dX, dY;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (currentMode != Mode.TEXT) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dX = v.getX() - event.getRawX();
                        dY = v.getY() - event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        v.setX(event.getRawX() + dX);
                        v.setY(event.getRawY() + dY);
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void setupSlider() {
        slider.addOnChangeListener(new Slider.OnChangeListener() {
            @Override
            public void onValueChange(@NonNull Slider slider, float value, boolean fromUser) {
                if (!fromUser) return;

                if (currentMode == Mode.ADJUST) {
                    handleAdjustmentValueChange(value);
                } else if (currentMode == Mode.CROP && selectedCropIndex >= 0) {
                    ActionItem selectedAction = cropActionItems.get(selectedCropIndex);
                    if ("Straighten".equals(selectedAction.name)) {
                        currentStraightenAngle = value;
                        applyStraightenPreview(currentStraightenAngle);
                    }
                } else if (currentMode == Mode.TEXT && selectedTextItemIndex >= 0) {
                    ActionItem selectedAction = textActionItems.get(selectedTextItemIndex);
                    if ("Size".equals(selectedAction.name)) {
                        currentTextSize = value;
                        updateTextPreview();
                    }
                }
            }
        });

        slider.setLabelFormatter(new LabelFormatter() {
            @NonNull
            @Override
            public String getFormattedValue(float value) {
                if (currentMode == Mode.ADJUST) {
                    switch (currentAdjustmentType) {
                        case BRIGHTNESS:
                            return String.format(Locale.US, "%.0f%%", value);
                        case CONTRAST:
                            return String.format(Locale.US, "%.0f%%", value - 100);
                        case SATURATION:
                            return String.format(Locale.US, "%.0f%%", value - 100);
                        default:
                            return String.format(Locale.US, "%.0f", value);
                    }
                } else if (currentMode == Mode.CROP) {
                    return String.format(Locale.US, "%.0f°", value);
                } else if (currentMode == Mode.TEXT) {
                    return String.format(Locale.US, "%.0fpx", value);
                }
                return String.format(Locale.US, "%.0f", value);
            }
        });
    }

    private void handleAdjustmentValueChange(float value) {
        switch (currentAdjustmentType) {
            case BRIGHTNESS:
                currentBrightness = value;
                break;
            case CONTRAST:
                currentContrast = value / 100f;
                break;
            case SATURATION:
                currentSaturation = value / 100f;
                break;
        }
        applyAdjustmentPreview();
    }

    // ==================== IMAGE LOADING ====================
    private void loadImageFromIntent() {
        try {
            sourceUri = getIntent().getData();
            if (sourceUri == null) {
                finish();
                return;
            }

            InputStream inputStream = getContentResolver().openInputStream(sourceUri);

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(inputStream, null, options);
            inputStream.close();

            options.inSampleSize = calculateInSampleSize(options, MAX_BITMAP_DIMENSION, MAX_BITMAP_DIMENSION);
            options.inJustDecodeBounds = false;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;

            inputStream = getContentResolver().openInputStream(sourceUri);
            originalBitmap = BitmapFactory.decodeStream(inputStream, null, options);
            inputStream.close();

            workingBitmap = originalBitmap.copy(Bitmap.Config.ARGB_8888, true);
            updatePreviewBitmap();
            imageView.setImageBitmap(workingBitmap);

            supportStartPostponedEnterTransition();

        } catch (Exception e) {
            e.printStackTrace();
            finish();
        }
    }

    private int calculateInSampleSize(BitmapFactory.Options options, int reqWidth, int reqHeight) {
        final int height = options.outHeight;
        final int width = options.outWidth;
        int inSampleSize = 1;

        if (height > reqHeight || width > reqWidth) {
            final int halfHeight = height / 2;
            final int halfWidth = width / 2;

            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }
        return inSampleSize;
    }

    private void updatePreviewBitmap() {
        synchronized (bitmapLock) {
            if (workingBitmap != null && !workingBitmap.isRecycled()) {
                int width = PREVIEW_SIZE;
                int height = (int) ((float) workingBitmap.getHeight() / workingBitmap.getWidth() * PREVIEW_SIZE);

                if (previewBitmap != null && !previewBitmap.isRecycled()) {
                    previewBitmap.recycle();
                }
                previewBitmap = Bitmap.createScaledBitmap(workingBitmap, width, height, true);
            }
        }
    }

    // ==================== MODE SWITCHING ====================
    private void openFilterMode() {
        currentMode = Mode.FILTER;
        currentUIState = UIState.SUBACTIONS;
        if (subActionBackCallback != null) subActionBackCallback.setEnabled(true);
        selectedFilterIndex = -1;

        slider.setVisibility(View.GONE);
        hideEditContainerAndCo();
        actionPanel.setVisibility(View.GONE);
        subActionPanel.setVisibility(View.VISIBLE);
        imageView.setVisibility(View.VISIBLE);
        cropImageView.setVisibility(View.GONE);

        setupFilterItems();
        generateFilterPreviews();
    }

    private void openAdjustMode() {
        currentMode = Mode.ADJUST;
        currentUIState = UIState.SUBACTIONS;
        if (subActionBackCallback != null) subActionBackCallback.setEnabled(true);
        selectedAdjustmentIndex = -1;
        currentAdjustmentType = AdjustmentType.NONE;

        slider.setVisibility(View.GONE);
        hideEditContainerAndCo();
        actionPanel.setVisibility(View.GONE);
        subActionPanel.setVisibility(View.VISIBLE);
        imageView.setVisibility(View.VISIBLE);
        cropImageView.setVisibility(View.GONE);

        setupAdjustmentItems();
    }

    private void openCropMode() {
        currentMode = Mode.CROP;
        currentUIState = UIState.SUBACTIONS;
        if (subActionBackCallback != null) subActionBackCallback.setEnabled(true);
        isCropModeActive = true;
        selectedCropIndex = -1;
        currentStraightenAngle = 0f;

        slider.setVisibility(View.GONE);
        hideEditContainerAndCo();
        resetSliderToDefault();

        if (straightenPreviewBitmap != null && !straightenPreviewBitmap.isRecycled()) {
            straightenPreviewBitmap.recycle();
            straightenPreviewBitmap = null;
        }

        actionPanel.setVisibility(View.GONE);
        subActionPanel.setVisibility(View.VISIBLE);
        imageView.setVisibility(View.GONE);
        cropImageView.setVisibility(View.VISIBLE);

        cropImageView.setImageBitmap(workingBitmap);
        setupCropActions();
    }

    private void openTextMode() {
        currentMode = Mode.TEXT;
        currentUIState = UIState.SUBACTIONS;
        if (subActionBackCallback != null) subActionBackCallback.setEnabled(true);
        selectedTextItemIndex = -1;

        slider.setVisibility(View.GONE);
        hideEditContainerAndCo();
        actionPanel.setVisibility(View.GONE);
        subActionPanel.setVisibility(View.VISIBLE);
        imageView.setVisibility(View.VISIBLE);
        cropImageView.setVisibility(View.GONE);

        setupTextItems();
    }

    // ==================== FILTER METHODS ====================
    private void setupFilterItems() {
        filterItems.clear();

        List<FiltersRepo.FilterDefinition> allFilters = FiltersRepo.getAllFilters();

        for (FiltersRepo.FilterDefinition filterDef : allFilters) {
            filterItems.add(new FilterItem(filterDef.name, R.drawable.ic_gallery));
        }

        subActionsRecyclerView.setAdapter(new FilterAdapter(this, filterItems, (filterName, position) -> {
            selectedFilterIndex = position;
            applyFilter(filterName);
        }));

        generateFilterPreviews();
    }

    private void generateFilterPreviews() {
        if (previewBitmap == null || previewBitmap.isRecycled()) return;

        for (int i = 0; i < filterItems.size(); i++) {
            final int position = i;
            final FilterItem item = filterItems.get(i);

            executorService.execute(() -> {
                Bitmap preview = applyFilterToBitmap(previewBitmap, item.name);
                runOnUiThread(() -> {
                    if (item.previewBitmap != null && !item.previewBitmap.isRecycled()) {
                        item.previewBitmap.recycle();
                    }
                    item.previewBitmap = preview;
                    RecyclerView.Adapter adapter = subActionsRecyclerView.getAdapter();
                    if (adapter != null) {
                        adapter.notifyItemChanged(position);
                    }
                });
            });
        }
    }

    private void regenerateFilterPreviews() {
        if (currentMode == Mode.FILTER && previewBitmap != null && !previewBitmap.isRecycled()) {
            for (FilterItem item : filterItems) {
                if (item.previewBitmap != null && !item.previewBitmap.isRecycled()) {
                    item.previewBitmap.recycle();
                    item.previewBitmap = null;
                }
            }
            generateFilterPreviews();
        }
    }

    private void applyFilter(String filterName) {
        synchronized (bitmapLock) {
            if (originalBitmap == null || originalBitmap.isRecycled()) return;

            Bitmap filtered = applyFilterToBitmap(originalBitmap, filterName);

            if (workingBitmap != null && workingBitmap != originalBitmap && !workingBitmap.isRecycled()) {
                workingBitmap.recycle();
            }

            workingBitmap = filtered;
            imageView.setImageBitmap(workingBitmap);
            updatePreviewBitmap();
        }
    }

    private Bitmap applyFilterToBitmap(Bitmap source, String filterName) {
        FiltersRepo.FilterDefinition filterDef = FiltersRepo.getFilter(filterName);

        if (filterDef == null || "Normal".equals(filterName)) {
            return source.copy(source.getConfig(), true);
        }

        Bitmap result = Bitmap.createBitmap(source.getWidth(), source.getHeight(), source.getConfig());
        Canvas canvas = new Canvas(result);
        Paint paint = new Paint();
        paint.setColorFilter(new ColorMatrixColorFilter(filterDef.colorMatrix));
        canvas.drawBitmap(source, 0, 0, paint);

        return result;
    }

    // ==================== ADJUSTMENT METHODS ====================
    private void setupAdjustmentItems() {
        hideEditContainerAndCo();
        adjustmentItems.clear();
        adjustmentItems.add(new ActionItem("Brightness", true, R.drawable.ic_brightness));
        adjustmentItems.add(new ActionItem("Contrast", true, R.drawable.ic_contrast));
        adjustmentItems.add(new ActionItem("Saturation", true, R.drawable.ic_saturation));

        subActionsRecyclerView.setAdapter(new CropStyleAdapter(this, adjustmentItems, (item, position) -> {
            selectedAdjustmentIndex = position;

            switch (item.name) {
                case "Brightness":
                    currentAdjustmentType = AdjustmentType.BRIGHTNESS;
                    slider.setValueFrom(-100);
                    slider.setValueTo(100);
                    slider.setValue(currentBrightness);
                    slider.setStepSize(1);
                    break;
                case "Contrast":
                    currentAdjustmentType = AdjustmentType.CONTRAST;
                    slider.setValueFrom(0);
                    slider.setValueTo(200);
                    slider.setValue(currentContrast * 100);
                    slider.setStepSize(1);
                    break;
                case "Saturation":
                    currentAdjustmentType = AdjustmentType.SATURATION;
                    slider.setValueFrom(0);
                    slider.setValueTo(200);
                    slider.setValue(currentSaturation * 100);
                    slider.setStepSize(1);
                    break;
            }
            slider.setVisibility(View.VISIBLE);

        }));
    }

    private void applyAdjustmentPreview() {
        if (workingBitmap == null || workingBitmap.isRecycled()) return;

        if (adjustmentPreviewBitmap != null && !adjustmentPreviewBitmap.isRecycled()) {
            adjustmentPreviewBitmap.recycle();
        }

        adjustmentPreviewBitmap = applyAdjustmentsToBitmap(workingBitmap);
        imageView.setImageBitmap(adjustmentPreviewBitmap);
    }

    private Bitmap applyAdjustmentsToBitmap(Bitmap source) {
        ColorMatrix colorMatrix = new ColorMatrix();

        float brightnessFactor = 1f + (currentBrightness / 100f);
        colorMatrix.setScale(brightnessFactor, brightnessFactor, brightnessFactor, 1);

        ColorMatrix contrastMatrix = new ColorMatrix();
        contrastMatrix.setScale(currentContrast, currentContrast, currentContrast, 1);
        colorMatrix.postConcat(contrastMatrix);

        ColorMatrix saturationMatrix = new ColorMatrix();
        saturationMatrix.setSaturation(currentSaturation);
        colorMatrix.postConcat(saturationMatrix);

        Bitmap result = Bitmap.createBitmap(source.getWidth(), source.getHeight(), source.getConfig());
        Canvas canvas = new Canvas(result);
        Paint paint = new Paint();
        paint.setColorFilter(new ColorMatrixColorFilter(colorMatrix));
        canvas.drawBitmap(source, 0, 0, paint);

        return result;
    }

    private void applyAdjustmentsAndConfirm() {
        synchronized (bitmapLock) {
            Bitmap adjusted = applyAdjustmentsToBitmap(workingBitmap);

            if (originalBitmap != null && !originalBitmap.isRecycled()) {
                originalBitmap.recycle();
            }
            if (workingBitmap != null && workingBitmap != originalBitmap && !workingBitmap.isRecycled()) {
                workingBitmap.recycle();
            }

            workingBitmap = adjusted;
            originalBitmap = adjusted.copy(Bitmap.Config.ARGB_8888, true);
            imageView.setImageBitmap(workingBitmap);
            updatePreviewBitmap();
        }

        currentBrightness = 0f;
        currentContrast = 1f;
        currentSaturation = 1f;

        if (adjustmentPreviewBitmap != null && !adjustmentPreviewBitmap.isRecycled()) {
            adjustmentPreviewBitmap.recycle();
            adjustmentPreviewBitmap = null;
        }
    }

    // ==================== TEXT METHODS ====================


    private void setupTextItems() {
        slider.setVisibility(View.GONE);
        hideEditContainerAndCo();
        textActionItems.clear();
        textActionItems.add(new ActionItem("New", false, R.drawable.ic_add_text));
        textActionItems.add(new ActionItem("Size", true, R.drawable.ic_text_size));
        textActionItems.add(new ActionItem("Color", false, R.drawable.ic_text_color));


        subActionsRecyclerView.setAdapter(new CropStyleAdapter(this, textActionItems, (item, position) -> {
            selectedTextItemIndex = position;
            if ("New".equals(item.name)) {
                slider.setVisibility(View.GONE);
                editTextContainer.setVisibility(View.VISIBLE);
                editText.requestFocus();
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT);
            } else if ("Size".equals(item.name)) {
                hideEditContainerAndCo();
                slider.setValueFrom(12f);
                slider.setValueTo(120f);
                slider.setStepSize(1f);
                slider.setValue(Math.max(12f, Math.min(120f, currentTextSize)));
                slider.setVisibility(View.VISIBLE);
            } else if ("Color".equals(item.name)) {
                slider.setVisibility(View.GONE);
                hideEditContainerAndCo();
                showColorPicker();
            }
        }));
    }

    private void hideEditContainerAndCo(){
        editTextContainer.setVisibility(View.GONE);
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(editText.getWindowToken(), 0);

    }
    private void showColorPicker() {
        // Create a simple color picker dialog
        final int[] colors = {
                Color.WHITE, Color.BLACK, Color.RED, Color.GREEN, Color.BLUE,
                Color.YELLOW, Color.CYAN, Color.MAGENTA, Color.GRAY
        };

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setTitle("Choose Text Color");

        String[] colorNames = {"White", "Black", "Red", "Green", "Blue",
                "Yellow", "Cyan", "Magenta", "Gray"};

        builder.setItems(colorNames, (dialog, which) -> {
            currentTextColor = colors[which];
            updateTextPreview();
        });

        builder.show();
    }
    private void updateTextPreview() {
        if (previewText == null) return;
        CharSequence text = editText != null ? editText.getText() : null;
        if (text != null && text.length() > 0) {
            previewText.setText(text);
            previewText.setTextSize(TypedValue.COMPLEX_UNIT_PX, currentTextSize);
            previewText.setTextColor(currentTextColor);
            previewText.setVisibility(View.VISIBLE);
        } else {
            previewText.setVisibility(View.GONE);
        }
    }




    // ==================== CROP METHODS ====================
    private void setupCropActions() {
        cropActionItems.clear();
        cropActionItems.add(new ActionItem("Rotate", false, R.drawable.ic_rotate));
        cropActionItems.add(new ActionItem("Straighten", true, R.drawable.ic_straighten));
        cropActionItems.add(new ActionItem("Flip H", false, R.drawable.ic_flip));
        cropActionItems.add(new ActionItem("Flip V", false, R.drawable.ic_flip_v));
        cropActionItems.add(new ActionItem("Free", false, R.drawable.ic_crop_free));
        cropActionItems.add(new ActionItem("1:1", false, R.drawable.ic_crop_square));
        cropActionItems.add(new ActionItem("16:9", false, R.drawable.ic_crop_16_9));

        subActionsRecyclerView.setAdapter(new CropStyleAdapter(this, cropActionItems, (item, position) -> {
            selectedCropIndex = position;

            if ("Straighten".equals(item.name)) {
                slider.setValueFrom(-45);
                slider.setValueTo(45);
                slider.setValue(currentStraightenAngle);
                slider.setStepSize(1);
                slider.setVisibility(View.VISIBLE);
                cropImageView.setImageBitmap(workingBitmap);
            } else {
                slider.setVisibility(View.GONE);
            }
            editTextContainer.setVisibility(View.GONE);
            executeCropAction(item.name);
        }));
    }

    private void executeCropAction(String actionName) {
        switch (actionName) {
            case "Rotate":
                applyRotate();
                break;
            case "Flip H":
                applyFlipHorizontal();
                break;
            case "Flip V":
                applyFlipVertical();
                break;
            case "Free":
                cropImageView.clearAspectRatio();
                cropImageView.setFixedAspectRatio(false);
                break;
            case "1:1":
                cropImageView.setAspectRatio(1, 1);
                cropImageView.setFixedAspectRatio(true);
                break;
            case "16:9":
                cropImageView.setAspectRatio(16, 9);
                cropImageView.setFixedAspectRatio(true);
                break;
        }
    }

    private void applyRotate() {
        Bitmap currentBitmap = workingBitmap;
        if (currentBitmap == null || currentBitmap.isRecycled()) return;

        Matrix matrix = new Matrix();
        matrix.postRotate(90);

        Bitmap rotatedBitmap = Bitmap.createBitmap(
                currentBitmap, 0, 0,
                currentBitmap.getWidth(),
                currentBitmap.getHeight(),
                matrix, true
        );

        synchronized (bitmapLock) {
            if (workingBitmap != null && workingBitmap != originalBitmap && !workingBitmap.isRecycled()) {
                workingBitmap.recycle();
            }
            workingBitmap = rotatedBitmap;
        }

        cropImageView.setImageBitmap(workingBitmap);
        imageView.setImageBitmap(workingBitmap);
        updatePreviewBitmap();

        if (straightenPreviewBitmap != null && !straightenPreviewBitmap.isRecycled()) {
            straightenPreviewBitmap.recycle();
            straightenPreviewBitmap = null;
        }
        currentStraightenAngle = 0f;
        slider.setValue(0f);
    }

    private void applyFlipHorizontal() {
        Bitmap currentBitmap = workingBitmap;
        if (currentBitmap == null || currentBitmap.isRecycled()) return;

        Matrix matrix = new Matrix();
        matrix.setScale(-1, 1);
        matrix.postTranslate(currentBitmap.getWidth(), 0);

        Bitmap flippedBitmap = Bitmap.createBitmap(
                currentBitmap, 0, 0,
                currentBitmap.getWidth(),
                currentBitmap.getHeight(),
                matrix, true
        );

        synchronized (bitmapLock) {
            if (workingBitmap != null && workingBitmap != originalBitmap && !workingBitmap.isRecycled()) {
                workingBitmap.recycle();
            }
            workingBitmap = flippedBitmap;
        }

        cropImageView.setImageBitmap(workingBitmap);
        imageView.setImageBitmap(workingBitmap);
        updatePreviewBitmap();
    }

    private void applyFlipVertical() {
        Bitmap currentBitmap = workingBitmap;
        if (currentBitmap == null || currentBitmap.isRecycled()) return;

        Matrix matrix = new Matrix();
        matrix.setScale(1, -1);
        matrix.postTranslate(0, currentBitmap.getHeight());

        Bitmap flippedBitmap = Bitmap.createBitmap(
                currentBitmap, 0, 0,
                currentBitmap.getWidth(),
                currentBitmap.getHeight(),
                matrix, true
        );

        synchronized (bitmapLock) {
            if (workingBitmap != null && workingBitmap != originalBitmap && !workingBitmap.isRecycled()) {
                workingBitmap.recycle();
            }
            workingBitmap = flippedBitmap;
        }

        cropImageView.setImageBitmap(workingBitmap);
        imageView.setImageBitmap(workingBitmap);
        updatePreviewBitmap();
    }

    private void applyStraightenPreview(float angle) {
        if (workingBitmap == null || workingBitmap.isRecycled()) return;

        if (straightenPreviewBitmap != null && !straightenPreviewBitmap.isRecycled()) {
            straightenPreviewBitmap.recycle();
        }

        Matrix matrix = new Matrix();
        matrix.postRotate(angle);

        straightenPreviewBitmap = Bitmap.createBitmap(
                workingBitmap, 0, 0,
                workingBitmap.getWidth(),
                workingBitmap.getHeight(),
                matrix, true
        );

        cropImageView.setImageBitmap(straightenPreviewBitmap);
    }

    // ==================== CONFIRM/DISCARD ====================
    private void applyAndConfirm() {
        if (currentMode == Mode.CROP) {
            applyCropChanges();
            exitCropMode();
        } else if (currentMode == Mode.ADJUST) {
            applyAdjustmentsAndConfirm();
        } else if (currentMode == Mode.FILTER) {
            applyFilterChanges();
        } else if (currentMode == Mode.TEXT) {
            applyTextChanges();
        }

        updatePreviewBitmap();

        if (currentMode == Mode.FILTER) {
            regenerateFilterPreviews();
        }

        resetAllSelections();
        showActionPanel();
    }

    private void applyCropChanges() {
        Bitmap croppedBitmap = cropImageView.getCroppedImage();

        if (croppedBitmap != null && !croppedBitmap.isRecycled()) {
            synchronized (bitmapLock) {
                if (originalBitmap != null && !originalBitmap.isRecycled()) {
                    originalBitmap.recycle();
                }
                if (workingBitmap != null && workingBitmap != originalBitmap && !workingBitmap.isRecycled()) {
                    workingBitmap.recycle();
                }

                originalBitmap = croppedBitmap.copy(Bitmap.Config.ARGB_8888, true);
                workingBitmap = croppedBitmap;
            }

            imageView.setImageBitmap(workingBitmap);
            updatePreviewBitmap();
        }

        if (straightenPreviewBitmap != null && !straightenPreviewBitmap.isRecycled()) {
            straightenPreviewBitmap.recycle();
            straightenPreviewBitmap = null;
        }
        currentStraightenAngle = 0f;
    }

    private void applyFilterChanges() {
        synchronized (bitmapLock) {
            if (originalBitmap != null && !originalBitmap.isRecycled() && originalBitmap != workingBitmap) {
                originalBitmap.recycle();
            }
            originalBitmap = workingBitmap.copy(Bitmap.Config.ARGB_8888, true);
        }
    }

    private void applyTextChanges() {
        hideEditContainerAndCo();
        if (previewText == null || previewText.getVisibility() != View.VISIBLE
                || previewText.getText() == null || previewText.getText().length() == 0) {
            clearTextOverlay();
            return;
        }

        synchronized (bitmapLock) {
            if (workingBitmap == null || workingBitmap.isRecycled()) {
                clearTextOverlay();
                return;
            }
            Bitmap result = workingBitmap.copy(Bitmap.Config.ARGB_8888, true);
            Canvas canvas = new Canvas(result);

            int viewW = imageView.getWidth();
            int viewH = imageView.getHeight();
            int bmpW = result.getWidth();
            int bmpH = result.getHeight();

            if (viewW > 0 && viewH > 0) {
                float scale = Math.min((float) viewW / bmpW, (float) viewH / bmpH);
                float drawnW = bmpW * scale;
                float drawnH = bmpH * scale;
                float offsetX = (viewW - drawnW) / 2f;
                float offsetY = (viewH - drawnH) / 2f;

                float textCenterX = previewText.getX() + previewText.getWidth() / 2f;
                float textCenterY = previewText.getY() + previewText.getHeight() / 2f;

                float bmpX = (textCenterX - offsetX) / scale;
                float bmpY = (textCenterY - offsetY) / scale;

                Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paint.setColor(currentTextColor);
                paint.setTextSize(currentTextSize / scale);
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextAlign(Paint.Align.CENTER);

                Paint.FontMetrics fm = paint.getFontMetrics();
                float baselineY = bmpY - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(previewText.getText().toString(), bmpX, baselineY, paint);
            }

            if (originalBitmap != null && !originalBitmap.isRecycled() && originalBitmap != workingBitmap) {
                originalBitmap.recycle();
            }
            if (workingBitmap != null && !workingBitmap.isRecycled()) {
                workingBitmap.recycle();
            }
            workingBitmap = result;
            originalBitmap = result.copy(Bitmap.Config.ARGB_8888, true);
            imageView.setImageBitmap(workingBitmap);
        }
        clearTextOverlay();
    }

    private void clearTextOverlay() {
        if (editText != null) editText.setText("");
        if (previewText != null) {
            previewText.setText("");
            previewText.setVisibility(View.GONE);
            previewText.setTranslationX(0f);
            previewText.setTranslationY(0f);
        }
        currentTextSize = 48f;
        currentTextColor = Color.WHITE;
    }

    private void resetSliderToDefault() {
        if (slider == null) return;
        slider.setStepSize(0f);
        slider.setValueFrom(-50f);
        slider.setValueTo(50f);
        slider.setValue(0f);
    }

    private void discardChanges() {
        if (isCropModeActive) {
            exitCropMode();
        }

        synchronized (bitmapLock) {
            if (workingBitmap != null && workingBitmap != originalBitmap && !workingBitmap.isRecycled()) {
                workingBitmap.recycle();
            }
            workingBitmap = originalBitmap.copy(Bitmap.Config.ARGB_8888, true);
            imageView.setImageBitmap(workingBitmap);
            updatePreviewBitmap();
        }

        currentBrightness = 0f;
        currentContrast = 1f;
        currentSaturation = 1f;
        currentStraightenAngle = 0f;

        if (straightenPreviewBitmap != null && !straightenPreviewBitmap.isRecycled()) {
            straightenPreviewBitmap.recycle();
            straightenPreviewBitmap = null;
        }

        if (adjustmentPreviewBitmap != null && !adjustmentPreviewBitmap.isRecycled()) {
            adjustmentPreviewBitmap.recycle();
            adjustmentPreviewBitmap = null;
        }

        if (slider != null) {
            resetSliderToDefault();
            slider.setVisibility(View.GONE);
        }
        hideEditContainerAndCo();
        clearTextOverlay();

        if (currentMode == Mode.FILTER) {
            regenerateFilterPreviews();
        }

        resetAllSelections();
        showActionPanel();
    }

    private void exitCropMode() {
        cropImageView.setVisibility(View.GONE);
        imageView.setVisibility(View.VISIBLE);
        isCropModeActive = false;
        currentStraightenAngle = 0f;
        slider.setVisibility(View.GONE);
        resetSliderToDefault();

        if (straightenPreviewBitmap != null && !straightenPreviewBitmap.isRecycled()) {
            straightenPreviewBitmap.recycle();
            straightenPreviewBitmap = null;
        }
    }

    private void showActionPanel() {
        currentUIState = UIState.ACTIONS;
        if (subActionBackCallback != null) subActionBackCallback.setEnabled(false);
        actionPanel.setVisibility(View.VISIBLE);
        subActionPanel.setVisibility(View.GONE);
        slider.setVisibility(View.GONE);
    }

    private void resetAllSelections() {
        selectedFilterIndex = -1;
        selectedCropIndex = -1;
        selectedAdjustmentIndex = -1;
        selectedTextItemIndex = -1;
        currentAdjustmentType = AdjustmentType.NONE;

        RecyclerView.Adapter adapter = subActionsRecyclerView.getAdapter();
        if (adapter instanceof CropStyleAdapter) {
            ((CropStyleAdapter) adapter).clearSelection();
        }
    }

    // ==================== COMMON ADAPTER FOR CROP-STYLE ITEMS ====================
    private static class CropStyleAdapter extends RecyclerView.Adapter<CropStyleViewHolder> {
        private List<ActionItem> items;
        private int selectedPosition = -1;
        private OnItemClickListener listener;
        private Context context;

        interface OnItemClickListener {
            void onClick(ActionItem item, int position);
        }

        CropStyleAdapter(Context context, List<ActionItem> items, OnItemClickListener listener) {
            this.context = context;
            this.items = items;
            this.listener = listener;
        }

        @NonNull
        @Override
        public CropStyleViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(context)
                    .inflate(R.layout.item_crop, parent, false);
            return new CropStyleViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull CropStyleViewHolder holder, int position) {
            ActionItem item = items.get(position);
            holder.bind(item, position == selectedPosition);

            holder.itemView.setOnClickListener(v -> {
                updateSelection(position);
                if (listener != null) {
                    listener.onClick(item, position);
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        void updateSelection(int position) {
            int previousSelected = selectedPosition;
            selectedPosition = position;

            if (previousSelected >= 0) {
                notifyItemChanged(previousSelected);
            }
            notifyItemChanged(position);
        }

        void clearSelection() {
            if (selectedPosition >= 0) {
                int oldPosition = selectedPosition;
                selectedPosition = -1;
                notifyItemChanged(oldPosition);
            }
        }
    }

    private static class CropStyleViewHolder extends RecyclerView.ViewHolder {
        TextView nameTextView;
        AppCompatImageView iconImageView;
        MaterialCardView imageCard;

        CropStyleViewHolder(@NonNull View itemView) {
            super(itemView);
            nameTextView = itemView.findViewById(R.id.txt);
            iconImageView = itemView.findViewById(R.id.icon);
            imageCard = itemView.findViewById(R.id.image_card);
        }

        void bind(ActionItem item, boolean isSelected) {
            if(isSelected) {
                imageCard.setStrokeWidth(10);
            } else {
                imageCard.setStrokeWidth(0);
            }
            nameTextView.setText(item.name);
            iconImageView.setImageResource(item.iconRes);


        }
    }

    // ==================== FILTER ADAPTER (KEPT SEPARATE) ====================
    private static class FilterAdapter extends RecyclerView.Adapter<FilterViewHolder> {
        private List<FilterItem> items;
        private int selectedPosition = -1;
        private Context context;
        private OnFilterClickListener listener;

        interface OnFilterClickListener {
            void onFilterClick(String filterName, int position);
        }

        FilterAdapter(Context context, List<FilterItem> items, OnFilterClickListener listener) {
            this.context = context;
            this.items = items;
            this.listener = listener;
        }

        @NonNull
        @Override
        public FilterViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(context)
                    .inflate(R.layout.item_filter, parent, false);
            return new FilterViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull FilterViewHolder holder, int position) {
            FilterItem item = items.get(position);
            holder.bind(item, position, position == selectedPosition);

            holder.itemView.setOnClickListener(v -> {
                updateSelection(position);
                if (listener != null) {
                    listener.onFilterClick(item.name, position);
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        void updateSelection(int position) {
            int previousSelected = selectedPosition;
            selectedPosition = position;

            if (previousSelected >= 0) {
                notifyItemChanged(previousSelected);
            }
            notifyItemChanged(position);
        }
    }

    private static class FilterViewHolder extends RecyclerView.ViewHolder {
        ImageView previewImageView;
        TextView nameTextView;
        MaterialCardView imageCard;

        FilterViewHolder(@NonNull View itemView) {
            super(itemView);
            previewImageView = itemView.findViewById(R.id.img);
            nameTextView = itemView.findViewById(R.id.txt);
            imageCard = itemView.findViewById(R.id.image_card);
        }

        void bind(FilterItem item, int position, boolean isSelected) {
            nameTextView.setText(item.name);

            if (item.previewBitmap != null && !item.previewBitmap.isRecycled()) {
                previewImageView.setImageBitmap(item.previewBitmap);
            }

            if(isSelected) {
                imageCard.setStrokeWidth(10);
            } else {
                imageCard.setStrokeWidth(2);
            }
        }
    }

    // ==================== DATA CLASSES ====================
    private static class ActionItem {
        String name;
        boolean hasSlider;
        int iconRes;

        ActionItem(String name, boolean hasSlider, int iconRes) {
            this.name = name;
            this.hasSlider = hasSlider;
            this.iconRes = iconRes;
        }
    }

    private static class FilterItem {
        String name;
        int iconRes;
        Bitmap previewBitmap;

        FilterItem(String name, int iconRes) {
            this.name = name;
            this.iconRes = iconRes;
        }
    }

    // ==================== CLEANUP ====================
    @Override
    protected void onDestroy() {
        super.onDestroy();

        if (executorService != null && !executorService.isShutdown()) {
            executorService.shutdown();
        }

        recycleBitmap(originalBitmap);
        recycleBitmap(workingBitmap);
        recycleBitmap(previewBitmap);

        if (straightenPreviewBitmap != null && !straightenPreviewBitmap.isRecycled()) {
            straightenPreviewBitmap.recycle();
        }

        if (adjustmentPreviewBitmap != null && !adjustmentPreviewBitmap.isRecycled()) {
            adjustmentPreviewBitmap.recycle();
        }

        for (FilterItem item : filterItems) {
            if (item.previewBitmap != null && !item.previewBitmap.isRecycled()) {
                item.previewBitmap.recycle();
            }
        }
    }

    private void recycleBitmap(Bitmap bitmap) {
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

}