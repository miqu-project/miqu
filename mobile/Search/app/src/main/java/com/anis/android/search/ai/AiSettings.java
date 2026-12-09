package com.anis.android.search.ai;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;

import com.anis.android.search.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.radiobutton.MaterialRadioButton;

public class AiSettings extends AppCompatActivity {
    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private static final String KEY_SELECTED_AI_PROVIDER = "selected_ai_provider";
    private static final String KEY_API_KEY_CHAT_GPT = "api_key_chat_gpt";
    private static final String KEY_API_KEY_MISTRAL = "api_key_mistral";
    private MaterialRadioButton radioChatGpt,radioMistral;
    private CardView chatGptConfigurationCard, mistralConfigurationCard;
    private com.google.android.material.textfield.TextInputEditText apiKeyEtChatGpt,apiKeyMistralEt;
    private MaterialButton buttonSaveApiDetailsChatGPT,buttonSavedApiDetailsMistral;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_settings);
        findView();
        setUpListeners();
        loadPreferences();
    }

    private void findView() {
        radioChatGpt = findViewById(R.id.radio_chat_gpt);
        radioMistral = findViewById(R.id.radio_mistral);
        chatGptConfigurationCard = findViewById(R.id.card_chat_gpt_configuration);
        mistralConfigurationCard = findViewById(R.id.card_mistral_configuration);
        apiKeyEtChatGpt = findViewById(R.id.chat_gpt_api_key_et);
        apiKeyMistralEt = findViewById(R.id.mistral_api_key_et);
        buttonSaveApiDetailsChatGPT = findViewById(R.id.save_api_key_chat_gpt);
        buttonSavedApiDetailsMistral = findViewById(R.id.save_api_key_mistral);
    }

    private void setUpListeners() {
        radioMistral.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (isChecked) {
                    mistralConfigurationCard.setVisibility(View.VISIBLE);
                } else {
                    mistralConfigurationCard.setVisibility(View.GONE);
                }
            }
        });
        radioChatGpt.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (isChecked) {
                    chatGptConfigurationCard.setVisibility(View.VISIBLE);
                } else {
                    chatGptConfigurationCard.setVisibility(View.GONE);
                }
            }
        });
        buttonSaveApiDetailsChatGPT.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if(!apiKeyEtChatGpt.getText().toString().isEmpty()){
                    savePreferenceStrings(KEY_API_KEY_CHAT_GPT,apiKeyEtChatGpt.getText().toString());
                    savePreferenceStrings(KEY_SELECTED_AI_PROVIDER,"CHAT_GPT");
                    showToast("Saved");

                } else {
                    showToast("Please fill the fields");
                }
            }
        });
        buttonSavedApiDetailsMistral.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if(!apiKeyMistralEt.getText().toString().isEmpty()){
                    savePreferenceStrings(KEY_API_KEY_MISTRAL,apiKeyMistralEt.getText().toString());
                    savePreferenceStrings(KEY_SELECTED_AI_PROVIDER,"MISTRAL");
                    showToast("Saved");

                } else {
                    showToast("Please fill the fields");
                }
            }
        });

    }
    private void loadPreferences() {
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        String chatGptApiKey = preferences.getString(KEY_API_KEY_CHAT_GPT,null);
        String mistralApiKey = preferences.getString(KEY_API_KEY_MISTRAL,null);
        String selectedAiProvider = preferences.getString(KEY_SELECTED_AI_PROVIDER,null);
        if (selectedAiProvider==null) {
            radioChatGpt.setChecked(false);
            radioMistral.setChecked(false);
        } else {
            if (selectedAiProvider.equals("CHAT_GPT")) {
                radioChatGpt.setChecked(true);
            } else if (selectedAiProvider.equals("MISTRAL")) {
                radioMistral.setChecked(true);
            }
        }
        apiKeyEtChatGpt.setText(chatGptApiKey);
        apiKeyMistralEt.setText(mistralApiKey);
    }
    private void savePreferenceStrings(String key, String value) {
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit();
        editor.putString(key, value);
        editor.apply();
    }
    private void showToast(String message) {
        Toast.makeText(AiSettings.this, message, Toast.LENGTH_SHORT).show();
    }

}