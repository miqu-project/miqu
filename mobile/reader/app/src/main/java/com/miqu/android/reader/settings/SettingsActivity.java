package com.miqu.android.reader.settings;

import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.miqu.android.reader.R;

public class SettingsActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "settings";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_PAGE_THEME_MODE = "page_theme_mode";
    private static final String KEY_PAGE_RENDER_MODE = "page_render_mode";

    private TextView tvThemeSummary;
    private TextView tvPageThemeSummary;
    private TextView tvPageRenderSummary;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        AppBarLayout appBarLayout = findViewById(R.id.appBarLayout);
        ViewCompat.setOnApplyWindowInsetsListener(appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        View scrollSettings = findViewById(R.id.scrollSettings);
        final int baseBottom = scrollSettings.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(scrollSettings, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), baseBottom + navBars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }

        tvThemeSummary = findViewById(R.id.tvThemeSummary);
        tvPageThemeSummary = findViewById(R.id.pageThemeSummary);
        tvPageRenderSummary = findViewById(R.id.pageRenderSummary);

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        // App Theme segmented toggle
        MaterialButtonToggleGroup toggleAppTheme = findViewById(R.id.toggleAppTheme);
        View btnSystem = findViewById(R.id.btnThemeSystem);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            btnSystem.setVisibility(View.GONE);
        }
        int savedMode = prefs.getInt(KEY_THEME_MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        updateThemeSummary(savedMode);
        if (savedMode == AppCompatDelegate.MODE_NIGHT_NO) {
            toggleAppTheme.check(R.id.btnThemeLight);
        } else if (savedMode == AppCompatDelegate.MODE_NIGHT_YES) {
            toggleAppTheme.check(R.id.btnThemeDark);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            toggleAppTheme.check(R.id.btnThemeSystem);
        } else {
            toggleAppTheme.check(R.id.btnThemeLight);
        }
        toggleAppTheme.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int mode;
            if (checkedId == R.id.btnThemeLight) {
                mode = AppCompatDelegate.MODE_NIGHT_NO;
            } else if (checkedId == R.id.btnThemeDark) {
                mode = AppCompatDelegate.MODE_NIGHT_YES;
            } else {
                mode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
            }
            prefs.edit().putInt(KEY_THEME_MODE, mode).apply();
            AppCompatDelegate.setDefaultNightMode(mode);
            updateThemeSummary(mode);
        });

        // Page Theme switch
        boolean savedPageTheme = prefs.getBoolean(KEY_PAGE_THEME_MODE, false);
        updatePageThemeSummary(savedPageTheme);
        MaterialSwitch switchPageTheme = findViewById(R.id.switchPageTheme);
        switchPageTheme.setChecked(savedPageTheme);
        findViewById(R.id.itemPdfNightMode).setOnClickListener(v -> switchPageTheme.toggle());
        switchPageTheme.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(KEY_PAGE_THEME_MODE, isChecked).apply();
            updatePageThemeSummary(isChecked);
        });

        // Page Render Mode segmented toggle
        int savedPageRenderMode = prefs.getInt(KEY_PAGE_RENDER_MODE, 0);
        updatePageRenderMode(savedPageRenderMode);
        MaterialButtonToggleGroup togglePageRenderMode = findViewById(R.id.togglePageRenderMode);
        togglePageRenderMode.check(savedPageRenderMode == 1 ? R.id.btnRenderSingle : R.id.btnRenderContinuous);
        togglePageRenderMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int mode = (checkedId == R.id.btnRenderSingle) ? 1 : 0;
            prefs.edit().putInt(KEY_PAGE_RENDER_MODE, mode).apply();
            updatePageRenderMode(mode);
        });
    }

    private void updatePageRenderMode(int mode) {
        if (mode == 1) {
            tvPageRenderSummary.setText("Single Page");
        } else {
            tvPageRenderSummary.setText("Continuous Scrolling");
        }
    }

    private void updatePageThemeSummary(boolean isDark) {
        if (isDark) {
            tvPageThemeSummary.setText("Dark Page (invert colors for night reading)");
        } else {
            tvPageThemeSummary.setText("Light / Original Page");
        }
    }

    private void updateThemeSummary(int mode) {
        switch (mode) {
            case AppCompatDelegate.MODE_NIGHT_NO:
                tvThemeSummary.setText("Light");
                break;
            case AppCompatDelegate.MODE_NIGHT_YES:
                tvThemeSummary.setText("Dark");
                break;
            default:
                tvThemeSummary.setText("Follow System");
                break;
        }
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
