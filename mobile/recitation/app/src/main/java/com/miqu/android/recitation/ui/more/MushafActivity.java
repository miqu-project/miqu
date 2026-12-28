package com.miqu.android.recitation.ui.more;

import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.recitation.databinding.ActivityTestBinding;

public class MushafActivity extends AppCompatActivity {

    public static final int TOTAL_PAGES = 610;
    public static final double TARGET_ASPECT_RATIO = 500.0 / 820.0;
    private static final String PREFS_NAME = "test_quran_mushaf_prefs";
    private static final String KEY_LAST_PAGE = "key_last_page";

    public static final String EXTRA_MUSHAF_ID = "extra_mushaf_id";
    public static final String MUSHAF_INDOPAK_15_HIFZ = "indopak_15_hifz";
    public static final String EXTRA_PAGE_NUMBER = "extra_page_number";
    public static final String EXTRA_SURAH_ID = "extra_surah_id";
    public static final String EXTRA_VERSE_NUMBER = "extra_verse_number";

    private ActivityTestBinding binding;
    private QuranPageAdapter pageAdapter;
    private String mushafId = MUSHAF_INDOPAK_15_HIFZ;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityTestBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        String requestedMushaf = getIntent().getStringExtra(EXTRA_MUSHAF_ID);
        if (requestedMushaf != null && !requestedMushaf.isEmpty()) {
            mushafId = requestedMushaf;
        }

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        setupViewPager();
        binding.btnJumpTo.setOnClickListener(v -> showJumpDialog());

        binding.rootContainer.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                updateAspectRatio());
        binding.rootContainer.post(this::updateAspectRatio);
    }

    private void setupViewPager() {
        pageAdapter = new QuranPageAdapter(this, TOTAL_PAGES);
        pageAdapter.setOnVerseSelectedListener(verse -> {
            if (verse == null) {
                binding.cardVerseBadge.setVisibility(View.GONE);
            } else {
                binding.textVerseBadge.setText("Surah " + verse.surah + " · Ayah " + verse.ayah);
                binding.cardVerseBadge.setVisibility(View.VISIBLE);
            }
        });

        binding.viewPager.setAdapter(pageAdapter);
        binding.viewPager.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        binding.viewPager.setOffscreenPageLimit(1);
        binding.viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);
                saveLastPage(position + 1);
                binding.cardVerseBadge.setVisibility(View.GONE);
            }
        });

        int defaultPage = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_LAST_PAGE, 4);
        int rawPage = getIntent().getIntExtra(EXTRA_PAGE_NUMBER, defaultPage);
        int initialPage = Math.max(1, Math.min(TOTAL_PAGES, rawPage));

        int targetSurah = getIntent().getIntExtra(EXTRA_SURAH_ID, -1);
        int targetVerse = getIntent().getIntExtra(EXTRA_VERSE_NUMBER, -1);
        if (targetSurah >= 1 && targetSurah <= 114 && !getIntent().hasExtra(EXTRA_PAGE_NUMBER)) {
            pageAdapter.setOnSegmentsLoadedListener(() -> {
                if (isFinishing() || isDestroyed()) return;
                int targetPage = resolveTargetPage(targetSurah, targetVerse);
                int resolvedPage = (targetPage >= 1 && targetPage <= TOTAL_PAGES) ? targetPage : initialPage;
                binding.viewPager.setCurrentItem(resolvedPage - 1, false);
                saveLastPage(resolvedPage);
            });
        } else {
            binding.viewPager.setCurrentItem(initialPage - 1, false);
        }
    }

    private void updateAspectRatio() {
        View container = binding.rootContainer;
        if (container.getWidth() <= 0 || container.getHeight() <= 0) return;

        int marginPx = (int) (8 * getResources().getDisplayMetrics().density) * 2;
        int availableW = container.getWidth() - marginPx;
        int availableH = container.getHeight() - marginPx;

        if (availableW <= 0 || availableH <= 0) return;

        int frameW;
        int frameH;
        if ((double) availableW / availableH > TARGET_ASPECT_RATIO) {
            frameH = availableH;
            frameW = (int) (frameH * TARGET_ASPECT_RATIO);
        } else {
            frameW = availableW;
            frameH = (int) (frameW / TARGET_ASPECT_RATIO);
        }

        if (pageAdapter.targetFrameWidth != frameW || pageAdapter.targetFrameHeight != frameH) {
            pageAdapter.targetFrameWidth = frameW;
            pageAdapter.targetFrameHeight = frameH;
            pageAdapter.notifyDataSetChanged();
        }
    }

    private void showJumpDialog() {
        float density = getResources().getDisplayMetrics().density;
        int padH = (int) (20 * density);
        int padV = (int) (8 * density);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padH, padV, padH, 0);

        EditText etSurah = new EditText(this);
        etSurah.setHint("Surah number (1–114)");
        etSurah.setInputType(InputType.TYPE_CLASS_NUMBER);
        container.addView(etSurah);

        EditText etAyah = new EditText(this);
        etAyah.setHint("Verse number (optional)");
        etAyah.setInputType(InputType.TYPE_CLASS_NUMBER);
        container.addView(etAyah);

        EditText etPage = new EditText(this);
        etPage.setHint("Or page (1–" + TOTAL_PAGES + ")");
        etPage.setInputType(InputType.TYPE_CLASS_NUMBER);
        container.addView(etPage);

        new MaterialAlertDialogBuilder(this)
                .setTitle("Jump to")
                .setView(container)
                .setPositiveButton("Go", (dialog, which) -> {
                    String surahStr = etSurah.getText().toString().trim();
                    String ayahStr = etAyah.getText().toString().trim();
                    String pageStr = etPage.getText().toString().trim();

                    if (!surahStr.isEmpty()) {
                        int surah = parseIntSafe(surahStr, -1);
                        int ayah = parseIntSafe(ayahStr, -1);
                        int targetPage = resolveTargetPage(surah, ayah);
                        if (targetPage >= 1 && targetPage <= TOTAL_PAGES) {
                            binding.viewPager.setCurrentItem(targetPage - 1, false);
                            binding.btnJumpTo.setText("P" + targetPage);
                        } else {
                            Toast.makeText(this, "Surah/verse not found", Toast.LENGTH_SHORT).show();
                        }
                    } else if (!pageStr.isEmpty()) {
                        int p = Math.max(1, Math.min(TOTAL_PAGES, parseIntSafe(pageStr, 1)));
                        binding.viewPager.setCurrentItem(p - 1, false);
                        binding.btnJumpTo.setText("P" + p);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private int resolveTargetPage(int surah, int ayah) {
        if (ayah > 0) {
            int page = pageAdapter.findPageForVerse(surah, ayah);
            if (page >= 1 && page <= TOTAL_PAGES) {
                return page;
            }
        }
        return pageAdapter.findPageForSurah(surah);
    }

    private static int parseIntSafe(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void saveLastPage(int pageNum) {
        if (binding != null) {
            binding.btnJumpTo.setText("P" + pageNum);
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_LAST_PAGE, pageNum)
                .apply();
    }
}
