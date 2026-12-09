package com.miqu.android.gallery.settings;

import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.SwitchPreferenceCompat;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.vault.VaultSetupActivity;

public class SettingsFragment extends PreferenceFragmentCompat {

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.root_preferences, rootKey);

        // Handle Dark Theme preference
        SwitchPreferenceCompat darkPref = findPreference("pref_dark_theme");
        if (darkPref != null) {
            darkPref.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(@NonNull Preference preference, Object newValue) {
                    if ((boolean) newValue) {
                        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
                    } else {
                        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                    }
                    return true;
                }
            });
        }

        // Handle Vault Setup preference
        Preference vaultPref = findPreference("pref_vault_setup");
        if (vaultPref != null) {
            vaultPref.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(@NonNull Preference preference) {

                    Intent intent = new Intent(getActivity(), VaultSetupActivity.class);
                    startActivity(intent);
                    return true;
                }
            });


        }
    }




}