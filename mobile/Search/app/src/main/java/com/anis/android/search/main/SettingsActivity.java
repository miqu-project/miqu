package com.anis.android.search.main;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioGroup;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.AppCompatSpinner;
import androidx.cardview.widget.CardView;

import com.anis.android.search.R;
import com.anis.android.search.ai.AiSettings;
import com.anis.android.search.lens.LensSettings;
import com.anis.android.search.textprocessors.translate.TranslationSettingsActivity;
import com.anis.android.search.websearch.WebSearchSettingsActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.radiobutton.MaterialRadioButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textview.MaterialTextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class SettingsActivity extends AppCompatActivity {
    private MaterialButton fileSync;
    private FileIndexer fileIndexer;

    private SwitchMaterial directSearchFocusSwitch;
    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private static final String KEY_DIRECT_SEARCH_FOCUS = "direct_search_focus";
    private ListView listView;
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        findView();
        initializeNeedFulls();
        setUpListeners();
        loadPreferences();
    }

    private void findView() {
        fileSync = findViewById(R.id.refresh_files_now);
        directSearchFocusSwitch = findViewById(R.id.search_view_direct_focus_switch);
        listView = findViewById(R.id.listView);

    }
    private void initializeNeedFulls() {
        fileIndexer = new FileIndexer(this);
        String[] subSettings = getResources().getStringArray(R.array.sub_settings_list);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, subSettings);
        listView.setAdapter(adapter);
    }

    private void loadPreferences() {
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        boolean directSearchFocus = preferences.getBoolean(KEY_DIRECT_SEARCH_FOCUS, false);
        directSearchFocusSwitch.setChecked(directSearchFocus);
    }

    private void setUpListeners() {
        fileSync.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(SettingsActivity.this, "Check Notification", Toast.LENGTH_LONG).show();
                fileIndexer.startIndexing();
            }
        });

        directSearchFocusSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            savePreferenceBooleans(KEY_DIRECT_SEARCH_FOCUS, isChecked);
        });


        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                switch (position) {
                    case 0:
                       launchAiSettings();
                        break;
                    case 1:
                        launchTranslationSettingsActivity();
                        break;
                    case 2:
                        launchLensSettings();
                        break;
                    case 3:
                       launchSearchEngineSettings();
                        break;
                }
            }
        });

    }

    private void launchSearchEngineSettings() {
        startActivity(new Intent(SettingsActivity.this, WebSearchSettingsActivity.class));
    }

    private void launchLensSettings() {
        Intent settingsIntent = new Intent(SettingsActivity.this, LensSettings.class);
        startActivity(settingsIntent);
    }

    private void launchAiSettings() {
        Intent settingsIntent = new Intent(SettingsActivity.this, AiSettings.class);
        startActivity(settingsIntent);
    }

    private void launchTranslationSettingsActivity() {
        Intent langSetIntent = new Intent(SettingsActivity.this, TranslationSettingsActivity.class);
        startActivity(langSetIntent);
    }

    private void savePreferenceBooleans(String key, boolean value) {
        // Save the preference for the given key and value
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean(key, value);
        editor.apply();
    }
}
