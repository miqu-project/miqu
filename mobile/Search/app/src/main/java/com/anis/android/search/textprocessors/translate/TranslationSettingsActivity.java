package com.anis.android.search.textprocessors.translate;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatSpinner;

import com.anis.android.search.R;
import com.google.android.material.imageview.ShapeableImageView;

import java.util.Arrays;

public class TranslationSettingsActivity extends AppCompatActivity {

    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private static final String KEY_SAVED_TRANSLATE_TARGET_LANGUAGE_CODE = "saved_translate_target_lang_code";
    private static final String KEY_SAVED_TRANSLATE_TARGET_LANGUAGE_NAME = "saved_translate_target_lang_name";
    private static final String KEY_SAVED_TRANSLATION_ENGINE = "saved_translation_engine";

    private String[] languageNames;
    private String[] languageCodes;
    private ArrayAdapter<String> languageAdapter;
    private ArrayAdapter<String> engineAdapter;

    private AppCompatSpinner spinnerLanguages;
    private AppCompatSpinner spinnerEngines;
    private ShapeableImageView saveButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_translation_settings);

        // Initialize views
        spinnerLanguages = findViewById(R.id.spinner_languages);
        spinnerEngines = findViewById(R.id.spinner_engines);
        saveButton = findViewById(R.id.button_save);

        // Initialize data arrays
        languageNames = getResources().getStringArray(R.array.language_names);
        languageCodes = getResources().getStringArray(R.array.language_codes);
        String[] engineNames = {"google", "reverso", "iciba"};

        // Set up engine spinner
        engineAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, Arrays.asList(engineNames));
        spinnerEngines.setAdapter(engineAdapter);

        // Restore saved preferences for engine
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        String savedEngine = preferences.getString(KEY_SAVED_TRANSLATION_ENGINE, "google");
        if (!savedEngine.isEmpty()) {
            int enginePosition = Arrays.asList(engineNames).indexOf(savedEngine);
            if (enginePosition >= 0) {
                spinnerEngines.setSelection(enginePosition);
            }
        }

        // Set up language spinner
        languageAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, Arrays.asList(languageNames));
        spinnerLanguages.setAdapter(languageAdapter);

        // Restore saved preferences for language
        String savedLanguageName = preferences.getString(KEY_SAVED_TRANSLATE_TARGET_LANGUAGE_NAME, "Assamese");
        if (!savedLanguageName.isEmpty()) {
            int languagePosition = Arrays.asList(languageNames).indexOf(savedLanguageName);
            if (languagePosition >= 0) {
                spinnerLanguages.setSelection(languagePosition);
            }
        }

        // Set up save button functionality
        saveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String selectedEngine = (String) spinnerEngines.getSelectedItem();
                String selectedLanguageName = (String) spinnerLanguages.getSelectedItem();

                int originalIndex = Arrays.asList(languageNames).indexOf(selectedLanguageName);
                String selectedLanguageCode = languageCodes[originalIndex];

                savePreference(KEY_SAVED_TRANSLATION_ENGINE, selectedEngine);
                savePreference(KEY_SAVED_TRANSLATE_TARGET_LANGUAGE_NAME, selectedLanguageName);
                savePreference(KEY_SAVED_TRANSLATE_TARGET_LANGUAGE_CODE, selectedLanguageCode);

                Toast.makeText(TranslationSettingsActivity.this, "Preferences saved!", Toast.LENGTH_SHORT).show();
                finish();
            }
        });
    }

    private void savePreference(String key, String value) {
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit();
        editor.putString(key, value);
        editor.apply();
    }
}