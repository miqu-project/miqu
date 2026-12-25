package com.miqu.android.news;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class BriefingSettingsActivity extends AppCompatActivity {

    public static final String ACTION_BRIEFING_SETTINGS =
            "com.miqu.android.news.ACTION_BRIEFING_SETTINGS";

    private static final String PREFS_NAME = "SettingsPrefs";
    private static final int[] COUNT_OPTIONS = {3, 5, 8, 10, 15};

    private SharedPreferences prefs;
    private TextView sourceSummary;
    private TextView countSummary;
    private TextView lengthSummary;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_briefing_settings);

        AppBarLayout appBar = findViewById(R.id.app_bar);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        ViewGroup scroll = findViewById(R.id.briefing_settings_scroll);
        sourceSummary = findViewById(R.id.briefing_source_summary);
        countSummary = findViewById(R.id.briefing_count_summary);
        lengthSummary = findViewById(R.id.briefing_length_summary);

        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        ViewCompat.setOnApplyWindowInsetsListener(
                findViewById(R.id.briefing_settings_root), (v, windowInsets) -> {
                    Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
                    appBar.setPadding(bars.left, bars.top, bars.right, 0);
                    scroll.setPadding(bars.left, 0, bars.right, bars.bottom);
                    return windowInsets;
                });

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        findViewById(R.id.briefing_source_row).setOnClickListener(v -> showSourcePicker());
        findViewById(R.id.briefing_count_row).setOnClickListener(v -> showCountPicker());
        findViewById(R.id.briefing_length_row).setOnClickListener(v -> showLengthPicker());

        updateSummaries();
    }

    private void showSourcePicker() {
        NewsFetcher.NewsSource[] sources = NewsFetcher.ALL_SOURCES;
        String[] labels = new String[sources.length + 1];
        String[] ids = new String[sources.length + 1];
        labels[0] = "All enabled sources";
        ids[0] = NewsFetcher.BRIEFING_SOURCE_ALL;

        String currentId = NewsFetcher.getBriefingSourceId(this);
        int checkedItem = 0;
        for (int i = 0; i < sources.length; i++) {
            labels[i + 1] = sources[i].label;
            ids[i + 1] = sources[i].id;
            if (sources[i].id.equals(currentId)) {
                checkedItem = i + 1;
            }
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Briefing feed")
                .setSingleChoiceItems(labels, checkedItem, (dialog, which) -> {
                    prefs.edit().putString(NewsFetcher.KEY_BRIEFING_SOURCE_ID, ids[which]).apply();
                    updateSummaries();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCountPicker() {
        String[] labels = new String[COUNT_OPTIONS.length];
        int current = NewsFetcher.getBriefingCount(this);
        int checkedItem = 1;
        for (int i = 0; i < COUNT_OPTIONS.length; i++) {
            labels[i] = COUNT_OPTIONS[i] + " headlines";
            if (COUNT_OPTIONS[i] == current) {
                checkedItem = i;
            }
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Number of headlines")
                .setSingleChoiceItems(labels, checkedItem, (dialog, which) -> {
                    prefs.edit().putInt(NewsFetcher.KEY_BRIEFING_COUNT, COUNT_OPTIONS[which]).apply();
                    updateSummaries();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showLengthPicker() {
        String[] labels = {"Headlines only", "Headlines + short summary"};
        int checkedItem = NewsFetcher.isBriefingIncludeSummary(this) ? 1 : 0;

        new MaterialAlertDialogBuilder(this)
                .setTitle("Briefing length")
                .setSingleChoiceItems(labels, checkedItem, (dialog, which) -> {
                    prefs.edit()
                            .putBoolean(NewsFetcher.KEY_BRIEFING_INCLUDE_SUMMARY, which == 1)
                            .apply();
                    updateSummaries();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void updateSummaries() {
        sourceSummary.setText(NewsFetcher.getBriefingSourceLabel(this));
        int count = NewsFetcher.getBriefingCount(this);
        countSummary.setText(count + (count == 1 ? " headline" : " headlines"));
        lengthSummary.setText(NewsFetcher.isBriefingIncludeSummary(this)
                ? "Headlines + short summary"
                : "Headlines only");
    }
}
