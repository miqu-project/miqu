package com.miqu.android.recitation.ui.more;

import android.content.Context;
import android.os.Bundle;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.viewpager2.widget.ViewPager2;

import com.miqu.android.recitation.databinding.ActivityTestBinding;

public class TestActivty extends AppCompatActivity {

    public static final int TOTAL_PAGES = 615;
    public static final double TARGET_ASPECT_RATIO = 500.0 / 820.0;
    private static final String PREFS_NAME = "test_quran_mushaf_prefs";
    private static final String KEY_LAST_PAGE = "key_last_page";
    public static final String EXTRA_PAGE_NUMBER = "extra_page_number";

    private ActivityTestBinding binding;
    private QuranPageAdapter pageAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityTestBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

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

        binding.rootContainer.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                updateAspectRatio());
        binding.rootContainer.post(this::updateAspectRatio);
    }

    private void setupViewPager() {
        pageAdapter = new QuranPageAdapter(this, TOTAL_PAGES);

        binding.viewPager.setAdapter(pageAdapter);
        binding.viewPager.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        binding.viewPager.setOffscreenPageLimit(1);
        binding.viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);
                saveLastPage(position + 1);
            }
        });

        int defaultPage = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_LAST_PAGE, 4);
        int rawPage = getIntent().getIntExtra(EXTRA_PAGE_NUMBER, defaultPage);
        int initialPage = Math.max(1, Math.min(TOTAL_PAGES, rawPage));

        binding.viewPager.setCurrentItem(initialPage - 1, false);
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

    private void saveLastPage(int pageNum) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_LAST_PAGE, pageNum)
                .apply();
    }
}
