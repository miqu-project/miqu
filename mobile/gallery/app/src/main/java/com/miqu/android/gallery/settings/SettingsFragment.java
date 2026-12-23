package com.miqu.android.gallery.settings;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.miqu.android.gallery.R;
import com.miqu.android.gallery.galleryview.GalleryPreferences;
import com.miqu.android.gallery.vault.VaultSetupActivity;

public class SettingsFragment extends Fragment {

    private static final String KEY_DARK_THEME = "pref_dark_theme";
    private static final String KEY_FOLDERS_ON_START = "pref_folders_on_start";
    private static final String KEY_SHOW_FOLDERS_IN_SEARCH = "pref_show_folders_in_search";
    private static final String KEY_COLUMN_COUNT = "gallery_column_count";

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        View scrollSettings = view.findViewById(R.id.scrollSettings);
        final int baseBottom = scrollSettings.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(scrollSettings, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), baseBottom + navBars.bottom);
            return insets;
        });

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());

        // Dark Theme
        MaterialSwitch switchDarkTheme = view.findViewById(R.id.switchDarkTheme);
        TextView textDarkThemeSummary = view.findViewById(R.id.textDarkThemeSummary);
        boolean isDark = prefs.getBoolean(KEY_DARK_THEME, false);
        switchDarkTheme.setChecked(isDark);
        textDarkThemeSummary.setText(isDark ? "On" : "Automatic");
        view.findViewById(R.id.rowDarkTheme).setOnClickListener(v -> switchDarkTheme.toggle());
        switchDarkTheme.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(KEY_DARK_THEME, isChecked).apply();
            textDarkThemeSummary.setText(isChecked ? "On" : "Automatic");
            if (isChecked) {
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
            } else {
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
            }
        });

        // Initial Screen (Folders on start)
        MaterialSwitch switchFoldersOnStart = view.findViewById(R.id.switchFoldersOnStart);
        switchFoldersOnStart.setChecked(prefs.getBoolean(KEY_FOLDERS_ON_START, false));
        view.findViewById(R.id.rowFoldersOnStart).setOnClickListener(v -> switchFoldersOnStart.toggle());
        switchFoldersOnStart.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(KEY_FOLDERS_ON_START, isChecked).apply());

        // Grid Density segmented toggle
        MaterialButtonToggleGroup toggleGridDensity = view.findViewById(R.id.toggleGridDensity);
        TextView textGridDensitySummary = view.findViewById(R.id.textGridDensitySummary);
        String currentCols = prefs.getString(KEY_COLUMN_COUNT, "3");
        updateGridSummary(textGridDensitySummary, currentCols);
        if ("2".equals(currentCols)) {
            toggleGridDensity.check(R.id.btnGridComfortable);
        } else if ("5".equals(currentCols)) {
            toggleGridDensity.check(R.id.btnGridMonth);
        } else {
            toggleGridDensity.check(R.id.btnGridDay);
        }
        toggleGridDensity.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            String value = "3";
            if (checkedId == R.id.btnGridComfortable) {
                value = "2";
            } else if (checkedId == R.id.btnGridMonth) {
                value = "5";
            }
            prefs.edit().putString(KEY_COLUMN_COUNT, value).apply();
            updateGridSummary(textGridDensitySummary, value);
        });

        // Show Date Headers
        GalleryPreferences galleryPrefs = new GalleryPreferences(requireContext());
        MaterialSwitch switchShowDateHeaders = view.findViewById(R.id.switchShowDateHeaders);
        TextView textShowDateHeadersSummary = view.findViewById(R.id.textShowDateHeadersSummary);
        boolean showDateHeaders = galleryPrefs.shouldShowDateHeaders();
        switchShowDateHeaders.setChecked(showDateHeaders);
        textShowDateHeadersSummary.setText(showDateHeaders
                ? "Group photos with inline date and month headers"
                : "Show photos in a continuous grid without date headers");
        view.findViewById(R.id.rowShowDateHeaders).setOnClickListener(v -> switchShowDateHeaders.toggle());
        switchShowDateHeaders.setOnCheckedChangeListener((buttonView, isChecked) -> {
            galleryPrefs.setShowDateHeaders(isChecked);
            textShowDateHeadersSummary.setText(isChecked
                    ? "Group photos with inline date and month headers"
                    : "Show photos in a continuous grid without date headers");
        });

        // Show Folders in Search
        MaterialSwitch switchShowFoldersInSearch = view.findViewById(R.id.switchShowFoldersInSearch);
        TextView textShowFoldersSearchSummary = view.findViewById(R.id.textShowFoldersSearchSummary);
        boolean showFoldersSearch = prefs.getBoolean(KEY_SHOW_FOLDERS_IN_SEARCH, false);
        switchShowFoldersInSearch.setChecked(showFoldersSearch);
        textShowFoldersSearchSummary.setText(showFoldersSearch
                ? "Folders will be shown in search."
                : "Folders will not be shown in search.");
        view.findViewById(R.id.rowShowFoldersInSearch).setOnClickListener(v -> switchShowFoldersInSearch.toggle());
        switchShowFoldersInSearch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(KEY_SHOW_FOLDERS_IN_SEARCH, isChecked).apply();
            textShowFoldersSearchSummary.setText(isChecked
                    ? "Folders will be shown in search."
                    : "Folders will not be shown in search.");
        });

        // Vault Setup
        view.findViewById(R.id.rowVaultSetup).setOnClickListener(v -> {
            Intent intent = new Intent(getActivity(), VaultSetupActivity.class);
            startActivity(intent);
        });
    }

    private void updateGridSummary(TextView summaryView, String colValue) {
        if ("2".equals(colValue)) {
            summaryView.setText("Comfortable");
        } else if ("5".equals(colValue)) {
            summaryView.setText("Month");
        } else {
            summaryView.setText("Day");
        }
    }
}
