package com.miqu.android.reader.settings;

import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.miqu.android.reader.R;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;

public class SettingsActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "settings";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_PAGE_THEME_MODE = "page_theme_mode";
    private static final String KEY_PAGE_RENDER_MODE = "page_render_mode";

    private MaterialTextView tvThemeSummary, tvPageThemeSummary,tvPageRenderSummary;
    private MaterialToolbar toolbar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_settings);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });
        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        getSupportActionBar().setHomeButtonEnabled(true);
        MaterialCardView itemTheme = findViewById(R.id.itemTheme);
        MaterialCardView itemPageTheme = findViewById(R.id.itemPdfNightMode);
        MaterialCardView itemPageRenderMode = findViewById(R.id.itemPageRenderMode);

        tvThemeSummary = findViewById(R.id.tvThemeSummary);
        tvPageThemeSummary = findViewById(R.id.pageThemeSummary);
        tvPageRenderSummary = findViewById(R.id.pageRenderSummary);


        // Load current theme choice
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        int savedMode = prefs.getInt(KEY_THEME_MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        boolean savedPageTheme = prefs.getBoolean(KEY_PAGE_THEME_MODE,false);
        int savedPageRenderMode = prefs.getInt(KEY_PAGE_RENDER_MODE,0); //0 is continuous page and 1 is page by page.
        updateThemeSummary(savedMode);
        updatePageThemeSummary(savedPageTheme);
        updatePageRenderMode(savedPageRenderMode);

        itemTheme.setOnClickListener(v -> showThemeDialog(prefs));

        itemPageTheme.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPageThemeDialog(prefs);
            }
        });
        itemPageRenderMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPageRenderDialog(prefs);
            }
        });



    }

    private void showPageRenderDialog(SharedPreferences prefs) {
        final String[] options = {"Continuous Scrolling", "Single Page"};
        int savedMode = prefs.getInt(KEY_PAGE_RENDER_MODE, 0); // Default to 0 (Continuous)
        int checkedItem = (savedMode == 1) ? 1 : 0;

        new MaterialAlertDialogBuilder(this)
                .setTitle("Page Render Mode")
                .setSingleChoiceItems(options, checkedItem, (dialog, which) -> {
                    prefs.edit().putInt(KEY_PAGE_RENDER_MODE, which).apply();
                    updatePageRenderMode(which);
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void updatePageRenderMode(int mode) {
        if (mode == 1) {
            tvPageRenderSummary.setText("Single Page");
        } else {
            tvPageRenderSummary.setText("Continuous Scrolling");
        }
    }

    private void updatePageThemeSummary(boolean mode) {
        if(mode){
            tvPageThemeSummary.setText("Dark Page.");
        } else {
            tvPageThemeSummary.setText("Light/Original Page.");
        }
    }
    private void showPageThemeDialog(SharedPreferences prefs) {
        final String[] options = {"Light/Original Page", "Dark Page"};
        boolean savedMode = prefs.getBoolean(KEY_PAGE_THEME_MODE, false);
        int checkedItem = savedMode ? 1 : 0;

        new MaterialAlertDialogBuilder(this)
                .setTitle("Page Theme (Default)")
                .setSingleChoiceItems(options, checkedItem, (dialog, which) -> {
                    boolean isDarkMode = (which == 1);
                    prefs.edit().putBoolean(KEY_PAGE_THEME_MODE, isDarkMode).apply();
                    updatePageThemeSummary(isDarkMode);
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showThemeDialog(SharedPreferences prefs) {
        String[] options;
        int[] modes;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            options = new String[]{"Light", "Dark", "Follow System"};
            modes = new int[]{
                    AppCompatDelegate.MODE_NIGHT_NO,
                    AppCompatDelegate.MODE_NIGHT_YES,
                    AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            };
        } else {
            options = new String[]{"Light", "Dark"};
            modes = new int[]{
                    AppCompatDelegate.MODE_NIGHT_NO,
                    AppCompatDelegate.MODE_NIGHT_YES
            };
        }

        int savedMode = prefs.getInt(KEY_THEME_MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        int checkedItem = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == savedMode) {
                checkedItem = i;
                break;
            }
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Choose Theme")
                .setSingleChoiceItems(options, checkedItem, (dialog, which) -> {
                    int mode = modes[which];
                    prefs.edit().putInt(KEY_THEME_MODE, mode).apply();
                    AppCompatDelegate.setDefaultNightMode(mode);
                    updateThemeSummary(mode);
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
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
