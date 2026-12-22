package com.anis.android.watch.settings;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.pipes.PipeMode;
import com.anis.android.watch.pipes.PipeRegistry;
import com.anis.android.watch.pipes.PipesActivity;
import com.anis.android.watch.scrappers.dataapi.YouTubeDataApiClient;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

public class SettingsFragment extends Fragment {

    private interface OnOptionSelected {
        void onSelected(int position);
    }

    private static final String KEY_THEME = "pref_theme";
    private static final String KEY_BACKGROUND_PLAYBACK = "pref_background_playback";
    private static final String KEY_SHORTS_MODE = "pref_shorts_mode";
    private static final String KEY_WATCH_HISTORY = "pref_watch_history";
    private static final String KEY_SEARCH_HISTORY = "pref_search_history";
    private static final String KEY_HOME_FEED = "pref_home_feed";
    private static final String KEY_SHOW_LOG = "pref_show_log";

    private TextView textPipeSummary;
    private TextView textYoutubeApiKeySummary;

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

        // App Theme segmented toggle
        MaterialButtonToggleGroup toggleAppTheme = view.findViewById(R.id.toggleAppTheme);
        TextView textThemeSummary = view.findViewById(R.id.textThemeSummary);
        String themeVal = prefs.getString(KEY_THEME, "system");
        updateThemeSummary(textThemeSummary, themeVal);
        if ("light".equals(themeVal)) {
            toggleAppTheme.check(R.id.btnThemeLight);
        } else if ("dark".equals(themeVal)) {
            toggleAppTheme.check(R.id.btnThemeDark);
        } else {
            toggleAppTheme.check(R.id.btnThemeSystem);
        }
        toggleAppTheme.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            String newVal = "system";
            int nightMode = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
            if (checkedId == R.id.btnThemeLight) {
                newVal = "light";
                nightMode = AppCompatDelegate.MODE_NIGHT_NO;
            } else if (checkedId == R.id.btnThemeDark) {
                newVal = "dark";
                nightMode = AppCompatDelegate.MODE_NIGHT_YES;
            }
            prefs.edit().putString(KEY_THEME, newVal).apply();
            AppCompatDelegate.setDefaultNightMode(nightMode);
            updateThemeSummary(textThemeSummary, newVal);
        });

        // Switches
        bindSwitch(view, prefs, R.id.rowBackgroundPlayback, R.id.switchBackgroundPlayback, KEY_BACKGROUND_PLAYBACK, true);
        bindSwitch(view, prefs, R.id.rowWatchHistory, R.id.switchWatchHistory, KEY_WATCH_HISTORY, true);
        bindSwitch(view, prefs, R.id.rowSearchHistory, R.id.switchSearchHistory, KEY_SEARCH_HISTORY, true);
        bindSwitch(view, prefs, R.id.rowHomeFeed, R.id.switchHomeFeed, KEY_HOME_FEED, true);
        bindSwitch(view, prefs, R.id.rowShowLog, R.id.switchShowLog, KEY_SHOW_LOG, false);

        // Shorts behavior bottom sheet picker
        String[] shortsEntries = getResources().getStringArray(R.array.shorts_mode_entries);
        String[] shortsValues = getResources().getStringArray(R.array.shorts_mode_values);
        TextView textShortsSummary = view.findViewById(R.id.textShortsModeSummary);
        updateListSummary(textShortsSummary, shortsEntries, shortsValues, prefs.getString(KEY_SHORTS_MODE, "shelf"));
        view.findViewById(R.id.rowShortsMode).setOnClickListener(v -> {
            int idx = findIndex(shortsValues, prefs.getString(KEY_SHORTS_MODE, "shelf"));
            showPickerSheet("Shorts behavior", shortsEntries, idx, pos -> {
                prefs.edit().putString(KEY_SHORTS_MODE, shortsValues[pos]).apply();
                updateListSummary(textShortsSummary, shortsEntries, shortsValues, shortsValues[pos]);
            });
        });

        // Pipes (selection + documentation)
        textPipeSummary = view.findViewById(R.id.textPipeSummary);
        updatePipeSummary(prefs);
        view.findViewById(R.id.rowPipes).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), PipesActivity.class)));

        // YouTube Data API v3 key (used by Good Citizen mode)
        textYoutubeApiKeySummary = view.findViewById(R.id.textYoutubeApiKeySummary);
        updateApiKeySummary(prefs);
        view.findViewById(R.id.rowYoutubeApiKey).setOnClickListener(v -> showApiKeyDialog(prefs));
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getContext() != null) {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
            updatePipeSummary(prefs);
            updateApiKeySummary(prefs);
        }
    }

    private void updatePipeSummary(SharedPreferences prefs) {
        if (textPipeSummary == null) return;
        PipeMode activeMode = PipeRegistry.resolveMode(prefs);
        textPipeSummary.setText(activeMode.getPickerLabel());
    }

    private void updateApiKeySummary(SharedPreferences prefs) {
        if (textYoutubeApiKeySummary == null) return;
        String key = YouTubeDataApiClient.getConfiguredApiKey(prefs);
        if (key.isEmpty()) {
            textYoutubeApiKeySummary.setText("Not set (required for Good Citizen feed/search)");
        } else if (key.length() > 8) {
            textYoutubeApiKeySummary.setText(
                    "Configured (" + key.substring(0, 4) + "..." + key.substring(key.length() - 4) + ")");
        } else {
            textYoutubeApiKeySummary.setText("Configured");
        }
    }

    private void showApiKeyDialog(SharedPreferences prefs) {
        EditText input = new EditText(requireContext());
        input.setHint("AIza...");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setSingleLine(true);
        String existing = YouTubeDataApiClient.getConfiguredApiKey(prefs);
        input.setText(existing);
        input.setSelection(existing.length());

        FrameLayout container = new FrameLayout(requireContext());
        int padH = (int) (24 * getResources().getDisplayMetrics().density);
        int padV = (int) (8 * getResources().getDisplayMetrics().density);
        container.setPadding(padH, padV, padH, 0);
        container.addView(input);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("YouTube Data API v3 key")
                .setMessage("Used by Good Citizen mode to search, refresh the home feed, and load video details with zero HTML scraping. No OAuth needed — create a free API key in Google Cloud Console.")
                .setView(container)
                .setPositiveButton("Save", (dialog, which) -> {
                    String value = input.getText() != null ? input.getText().toString().trim() : "";
                    prefs.edit().putString(YouTubeDataApiClient.PREF_KEY_API_KEY, value).apply();
                    updateApiKeySummary(prefs);
                    Toast.makeText(
                            requireContext(),
                            value.isEmpty() ? "API key cleared" : "API key saved",
                            Toast.LENGTH_SHORT
                    ).show();
                })
                .setNeutralButton("Clear", (dialog, which) -> {
                    prefs.edit().remove(YouTubeDataApiClient.PREF_KEY_API_KEY).apply();
                    updateApiKeySummary(prefs);
                    Toast.makeText(requireContext(), "API key cleared", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void bindSwitch(
            View root,
            SharedPreferences prefs,
            int rowId,
            int switchId,
            String key,
            boolean defaultValue) {
        MaterialSwitch materialSwitch = root.findViewById(switchId);
        materialSwitch.setChecked(prefs.getBoolean(key, defaultValue));
        root.findViewById(rowId).setOnClickListener(v -> materialSwitch.toggle());
        materialSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(key, isChecked).apply());
    }

    private void updateThemeSummary(TextView summary, String value) {
        if ("light".equals(value)) {
            summary.setText("Light");
        } else if ("dark".equals(value)) {
            summary.setText("Dark");
        } else {
            summary.setText("System default");
        }
    }

    private void updateListSummary(TextView summary, String[] entries, String[] values, String currentValue) {
        int idx = findIndex(values, currentValue);
        if (idx >= 0 && idx < entries.length) {
            summary.setText(entries[idx]);
        }
    }

    private int findIndex(String[] values, String target) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(target)) return i;
        }
        return 0;
    }

    private void showPickerSheet(String title, String[] options, int selectedIndex, OnOptionSelected listener) {
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        View sheetView = getLayoutInflater().inflate(R.layout.dialog_settings_picker, null);
        dialog.setContentView(sheetView);

        TextView titleView = sheetView.findViewById(R.id.textPickerTitle);
        titleView.setText(title);

        RecyclerView recyclerView = sheetView.findViewById(R.id.recyclerPickerOptions);
        recyclerView.setAdapter(new RecyclerView.Adapter<PickerViewHolder>() {
            @NonNull
            @Override
            public PickerViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                View itemView = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_settings_picker, parent, false);
                return new PickerViewHolder(itemView);
            }

            @Override
            public void onBindViewHolder(@NonNull PickerViewHolder holder, int position) {
                boolean isSelected = position == selectedIndex;
                holder.label.setText(options[position]);
                holder.checkIcon.setVisibility(isSelected ? View.VISIBLE : View.GONE);

                int bgColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorPrimaryContainer)
                        : Color.TRANSPARENT;
                int textColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnPrimaryContainer)
                        : MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurface);

                holder.card.setCardBackgroundColor(bgColor);
                holder.label.setTextColor(textColor);
                holder.card.setOnClickListener(v -> {
                    dialog.dismiss();
                    listener.onSelected(position);
                });
            }

            @Override
            public int getItemCount() {
                return options.length;
            }
        });

        dialog.show();
    }

    private static class PickerViewHolder extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final TextView label;
        final ImageView checkIcon;

        PickerViewHolder(@NonNull View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.cardOption);
            label = itemView.findViewById(R.id.textOptionLabel);
            checkIcon = itemView.findViewById(R.id.iconOptionSelected);
        }
    }
}
