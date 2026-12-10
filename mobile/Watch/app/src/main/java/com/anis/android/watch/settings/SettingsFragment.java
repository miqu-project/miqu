package com.anis.android.watch.settings;

import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.SwitchPreferenceCompat;

import com.anis.android.watch.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;


public class SettingsFragment extends PreferenceFragmentCompat {

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.root_preferences, rootKey);

        ListPreference themePref = findPreference("pref_theme");
        if (themePref != null) {
            themePref.setOnPreferenceChangeListener((preference, newValue) -> {
                String themeValue = (String) newValue;
                switch (themeValue) {
                    case "light":
                        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
                        break;
                    case "dark":
                        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
                        break;
                    default:
                        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                        break;
                }
                return true; // Returning true saves it automatically
            });
        }

    }

    @Override
    public void onDisplayPreferenceDialog(@NonNull Preference preference) {
        if (preference instanceof ListPreference) {
            ListPreference listPreference = (ListPreference) preference;
            CharSequence[] entries = listPreference.getEntries();
            CharSequence[] entryValues = listPreference.getEntryValues();
            int checkedIndex = listPreference.findIndexOfValue(listPreference.getValue());
            CharSequence title = listPreference.getDialogTitle() != null
                    ? listPreference.getDialogTitle()
                    : listPreference.getTitle();
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(title)
                    .setSingleChoiceItems(entries, checkedIndex, (dialog, which) -> {
                        if (which >= 0 && entryValues != null && which < entryValues.length) {
                            String value = entryValues[which].toString();
                            if (listPreference.callChangeListener(value)) {
                                listPreference.setValue(value);
                            }
                        }
                        dialog.dismiss();
                    })
                    .setNegativeButton(listPreference.getNegativeButtonText(), null)
                    .show();
            return;
        }
        super.onDisplayPreferenceDialog(preference);
    }

}
