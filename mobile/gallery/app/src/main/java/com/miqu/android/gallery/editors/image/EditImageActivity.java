package com.miqu.android.gallery.editors.image;

import android.content.Context;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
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

import java.io.InputStream;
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

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                discardChanges();
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });

        imageView.getController().addOnStateChangeListener(new GestureController.OnStateChangeListener() {
            @Override
            public void onStateChanged(State state) {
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

        //TODO
    }

    private void setupEditText(){
        editText.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable editable) {

            }

            @Override
            public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {

            }

            @Override
            public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                previewText.setText(charSequence);


            }
        });
        editTextSubmitBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                editText.clearFocus();
                hideEditContainerAndCo();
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
                        // TODO: Update text preview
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
            Uri imageUri = getIntent().getData();
            if (imageUri == null) {
                finish();
                return;
            }

            InputStream inputStream = getContentResolver().openInputStream(imageUri);

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(inputStream, null, options);
            inputStream.close();

            options.inSampleSize = calculateInSampleSize(options, MAX_BITMAP_DIMENSION, MAX_BITMAP_DIMENSION);
            options.inJustDecodeBounds = false;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;

            inputStream = getContentResolver().openInputStream(imageUri);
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
        isCropModeActive = true;
        selectedCropIndex = -1;
        currentStraightenAngle = 0f;

        slider.setVisibility(View.GONE);
      hideEditContainerAndCo();
        slider.setValue(0f);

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

            if (workingBitmap != null && workingBitmap != originalBitmap && !workingBitmap.isRecycled()) {
                workingBitmap.recycle();
            }

            workingBitmap = adjusted;
            imageView.setImageBitmap(workingBitmap);
            updatePreviewBitmap();
        }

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
            if ("New".equals(item.name)) {
                // Start inline text editing on the image
                slider.setVisibility(View.GONE);
                editTextContainer.setVisibility(View.VISIBLE);
                editText.requestFocus();
            } else if ("Size".equals(item.name)) {
                hideEditContainerAndCo();
                // Show slider for size
                slider.setVisibility(View.VISIBLE);
                // Configure slider...
            } else if("Color".equals(item.name)){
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

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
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
//        if (previewText != null && !currentText.isEmpty()) {
//            previewText.setTextSize(currentTextSize / 3); // Scale down for preview
//            previewText.setTextColor(currentTextColor);
//            previewText.setVisibility(View.VISIBLE);
//        } else if (previewText != null) {
//            previewText.setVisibility(View.GONE);
//        }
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
            // TODO: Apply text changes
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
            slider.setValue(0f);
            slider.setVisibility(View.GONE);
        }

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
        slider.setValue(0f);

        if (straightenPreviewBitmap != null && !straightenPreviewBitmap.isRecycled()) {
            straightenPreviewBitmap.recycle();
            straightenPreviewBitmap = null;
        }
    }

    private void showActionPanel() {
        currentUIState = UIState.ACTIONS;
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