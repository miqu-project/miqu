package com.anis.android.search.websearch;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatSpinner;
import androidx.cardview.widget.CardView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.anis.android.search.R;
import com.anis.android.search.main.FileIndexer;
import com.anis.android.search.main.SettingsActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.radiobutton.MaterialRadioButton;

public class WebSearchSettingsActivity extends AppCompatActivity {
    private MaterialButton buttonSaveSearchInBrowserSettings, buttonSaveAPIDetails,buttonSaveCustomUrl;
    private AppCompatSpinner webSearchEngineSpinner;
    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private static final String KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER = "open_search_in_default_browser";
    private static final String KEY_OPEN_SEARCH_IN_SELF_ACTIVITY = "open_search_in_self_activity";
    private static final String KEY_CREATE_CUSTOM_LINK_FOR_SEARCH = "create_custom_link_for_search";
    private static final String KEY_SELECTED_SEARCH_ENGINE_BROWSER = "selected_search_engine_browser";
    private static final String KEY_CUSTOM_TEMPLATE_URL = "custom_url_template";
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_ENGINE_ID = "engine_key";
    private MaterialRadioButton radioBrowser, radioCustom, radioActivity;
    private CardView browserConfigurationCard, apiConfigurationCard,customLinkConfigurationCard;
    private com.google.android.material.textfield.TextInputEditText customUrlEt,apiKeyEt,engineIdEt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_web_search_settings);
        findView();
        initializeNeedFulls();
        setUpListeners();
        loadPreferences();

    }

    private void loadPreferences() {
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        boolean openInBrowser = preferences.getBoolean(KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER,true);
        boolean openInSelfActivity = preferences.getBoolean(KEY_OPEN_SEARCH_IN_SELF_ACTIVITY,false);
        boolean createCustomUrlForSearch = preferences.getBoolean(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH,false);
        String savedWebEngine = preferences.getString(KEY_SELECTED_SEARCH_ENGINE_BROWSER,"duck");
        String savedApiKey = preferences.getString(KEY_API_KEY,null);
        String savedEngineId = preferences.getString(KEY_ENGINE_ID,null);
        String savedCustomUrl = preferences.getString(KEY_CUSTOM_TEMPLATE_URL,null);


        radioBrowser.setChecked(openInBrowser);
        radioActivity.setChecked(openInSelfActivity);
        radioCustom.setChecked(createCustomUrlForSearch);
        radioBrowser.setChecked(openInBrowser);
        radioActivity.setChecked(openInSelfActivity);
        radioCustom.setChecked(createCustomUrlForSearch);

        if (savedWebEngine.equals("google")) {
            webSearchEngineSpinner.setSelection(0);
        } else if (savedWebEngine.equals("duck")) {
            webSearchEngineSpinner.setSelection(1);
        }
        apiKeyEt.setText(savedApiKey);
        engineIdEt.setText(savedEngineId);
        customUrlEt.setText(savedCustomUrl);



    }

    private void findView() {
        webSearchEngineSpinner = findViewById(R.id.web_search_engine_spinner);
        radioBrowser = findViewById(R.id.radio_button_browser);
        radioActivity = findViewById(R.id.radio_button_activity);
        radioCustom = findViewById(R.id.radio_button_custom_link);
        browserConfigurationCard = findViewById(R.id.card_browser_configuration);
        apiConfigurationCard = findViewById(R.id.card_api_configuration);
        customLinkConfigurationCard = findViewById(R.id.card_custom_link_configuration);
        customLinkConfigurationCard = findViewById(R.id.card_custom_link_configuration);
        buttonSaveSearchInBrowserSettings = findViewById(R.id.save_search_in_browser_settings);
        buttonSaveAPIDetails = findViewById(R.id.save_api_details);
        buttonSaveCustomUrl = findViewById(R.id.save_custom_link);
        customUrlEt = findViewById(R.id.custom_url_et);
        apiKeyEt = findViewById(R.id.api_key_et);
        engineIdEt = findViewById(R.id.engine_id_et);
    }
    private void initializeNeedFulls() {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,getResources().getStringArray(R.array.web_search_engines));
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        webSearchEngineSpinner.setAdapter(adapter);
    }

    private void setUpListeners() {
        radioBrowser.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (isChecked) {
                    browserConfigurationCard.setVisibility(View.VISIBLE);
                } else {
                    browserConfigurationCard.setVisibility(View.GONE);

                }
            }
        });
        radioActivity.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (isChecked) {
                    apiConfigurationCard.setVisibility(View.VISIBLE);
                } else {
                    apiConfigurationCard.setVisibility(View.GONE);
                }

            }
        });
        radioCustom.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (isChecked) {
                    customLinkConfigurationCard.setVisibility(View.VISIBLE);
                } else {
                    customLinkConfigurationCard.setVisibility(View.GONE);
                }

            }
        });

        buttonSaveSearchInBrowserSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                savePreferenceBooleans(KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER,true);
                if (webSearchEngineSpinner.getSelectedItemPosition()==0) {
                    savePreferenceStrings(KEY_SELECTED_SEARCH_ENGINE_BROWSER,"google");
                } else if (webSearchEngineSpinner.getSelectedItemPosition()==1) {
                    savePreferenceStrings(KEY_SELECTED_SEARCH_ENGINE_BROWSER,"duck");
                }

                savePreferenceBooleans(KEY_OPEN_SEARCH_IN_SELF_ACTIVITY,false);
                savePreferenceBooleans(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH,false);
                showToast("saved");


            }
        });
        buttonSaveAPIDetails.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                savePreferenceBooleans(KEY_OPEN_SEARCH_IN_SELF_ACTIVITY,true);
                saveApiGoogleDetails();

                savePreferenceBooleans(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH,false);
                savePreferenceBooleans(KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER,false);



            }
        });
        buttonSaveCustomUrl.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                savePreferenceBooleans(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH,true);
                savePreferenceBooleans(KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER,false);
                savePreferenceBooleans(KEY_OPEN_SEARCH_IN_SELF_ACTIVITY,false);
                saveCustomUrl();
            }
        });

    }
    private void saveCustomUrl() {
        if (!customUrlEt.getText().toString().isEmpty()) {
            savePreferenceStrings(KEY_CUSTOM_TEMPLATE_URL,customUrlEt.getText().toString());
            showToast("saved");
        } else {
            showToast("Fill all fields");
        }

    }
    private void saveApiGoogleDetails() {
        if(!apiKeyEt.getText().toString().isEmpty()||!engineIdEt.getText().toString().isEmpty()) {
            savePreferenceStrings(KEY_API_KEY,apiKeyEt.getText().toString());
            savePreferenceStrings(KEY_ENGINE_ID,engineIdEt.getText().toString());
            showToast("saved");
        } else {
            showToast("Fill all fields");
        }

    }
    private void savePreferenceStrings(String key, String value) {
        // Save the preference for the given key and value
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit();
        editor.putString(key, value);
        editor.apply();

    }
    private void showToast(String message) {
        Toast.makeText(WebSearchSettingsActivity.this, message, Toast.LENGTH_SHORT).show();

    }
    private void savePreferenceBooleans(String key, boolean value) {
        // Save the preference for the given key and value
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean(key, value);
        editor.apply();
    }
}