package com.miqu.android.recitation.ui.reader;

import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.databinding.ActivityVerseSharePreviewBinding;
import com.miqu.android.recitation.util.VerseBitmapHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class VerseSharePreviewActivity extends AppCompatActivity {

    public static final String EXTRA_REFERENCE = "extra_reference";
    public static final String EXTRA_ARABIC = "extra_arabic";
    public static final String EXTRA_TRANSLATION = "extra_translation";
    public static final String EXTRA_INCLUDE_REF = "extra_include_ref";
    public static final String EXTRA_INCLUDE_ARABIC = "extra_include_arabic";
    public static final String EXTRA_INCLUDE_TRANS = "extra_include_trans";

    private static final int[] PRESET_COLORS = {
            0, // Sentinel for dynamic Theme surface
            0xFFFFFFFF, // Pure White
            0xFFFAF4E8, // Warm Parchment
            0xFFEBF3EC, // Soft Sage
            0xFFEDF2FA, // Soft Sky
            0xFF1A1D21, // Deep Slate
            0xFF0F172A, // Midnight Navy
            0xFF0E241C, // Emerald Night
            0xFF121212  // Charcoal
    };

    private ActivityVerseSharePreviewBinding binding;
    private String reference;
    private String arabic;
    private String translation;
    private boolean includeRef;
    private boolean includeArabic;
    private boolean includeTrans;

    private int selectedIndex = 0;
    private Bitmap currentBitmap;
    private final List<MaterialCardView> swatchCards = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityVerseSharePreviewBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });
        ViewCompat.setOnApplyWindowInsetsListener(binding.contentContainer, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            int pad = Math.round(16 * getResources().getDisplayMetrics().density);
            v.setPadding(pad, pad, pad, pad + navBars.bottom);
            return insets;
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        reference = getIntent().getStringExtra(EXTRA_REFERENCE);
        arabic = getIntent().getStringExtra(EXTRA_ARABIC);
        translation = getIntent().getStringExtra(EXTRA_TRANSLATION);
        includeRef = getIntent().getBooleanExtra(EXTRA_INCLUDE_REF, true);
        includeArabic = getIntent().getBooleanExtra(EXTRA_INCLUDE_ARABIC, true);
        includeTrans = getIntent().getBooleanExtra(EXTRA_INCLUDE_TRANS, true);

        buildColorSwatches();
        renderPreview();

        binding.btnShareNow.setOnClickListener(v -> shareCurrentBitmap());
    }

    private void buildColorSwatches() {
        float density = getResources().getDisplayMetrics().density;
        int size = Math.round(44 * density);
        int margin = Math.round(8 * density);
        int themeSurface = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorSurface, Color.WHITE);

        for (int i = 0; i < PRESET_COLORS.length; i++) {
            final int index = i;
            int swatchColor = (i == 0) ? themeSurface : PRESET_COLORS[i];

            MaterialCardView card = new MaterialCardView(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
            params.setMarginEnd(margin);
            card.setLayoutParams(params);
            card.setRadius(size / 2f);
            card.setCardElevation(0f);
            card.setCardBackgroundColor(swatchColor);
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(v -> {
                selectedIndex = index;
                updateSwatchSelection();
                renderPreview();
            });
            swatchCards.add(card);
            binding.colorSwatchesContainer.addView(card);
        }
        updateSwatchSelection();
    }

    private void updateSwatchSelection() {
        int primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0xFF1B5E20);
        int outline = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant, Color.GRAY);
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < swatchCards.size(); i++) {
            MaterialCardView card = swatchCards.get(i);
            boolean selected = i == selectedIndex;
            card.setStrokeWidth(Math.round((selected ? 3 : 1) * density));
            card.setStrokeColor(selected ? primary : outline);
        }
    }

    private void renderPreview() {
        boolean useTheme = selectedIndex == 0;
        int bgColor = useTheme
                ? MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface, Color.WHITE)
                : PRESET_COLORS[selectedIndex];
        currentBitmap = VerseBitmapHelper.createVerseBitmap(
                this,
                reference,
                arabic,
                translation,
                includeRef,
                includeArabic,
                includeTrans,
                bgColor,
                useTheme);
        binding.imagePreview.setImageBitmap(currentBitmap);
    }

    private void shareCurrentBitmap() {
        if (currentBitmap == null) return;
        try {
            File dir = new File(getCacheDir(), "shared_verses");
            if (!dir.exists()) dir.mkdirs();
            File file = new File(dir, "verse_" + System.currentTimeMillis() + ".png");
            try (FileOutputStream fos = new FileOutputStream(file)) {
                currentBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("image/png");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.setClipData(ClipData.newUri(getContentResolver(), "Shared Verse", uri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, getString(R.string.share_as_image)));
        } catch (IOException e) {
            Toast.makeText(this, "Failed to export image: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }
}
