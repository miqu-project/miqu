package com.miqu.android.search.textprocessors.translate;

import com.miqu.android.search.EdgeToEdgeHelper;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;
import com.miqu.android.search.R;

public class Translate extends AppCompatActivity {

    // Constants for SharedPreferences keys
    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private static final String KEY_SAVED_TRANSLATE_TARGET_LANGUAGE_CODE = "saved_translate_target_lang_code";
    private static final String KEY_SAVED_TRANSLATION_ENGINE = "saved_translation_engine";

    // UI Components
    private TextInputEditText inputET;
    private MaterialTextView responseTv;
    private MaterialButton sendBackButton, submitButton;

    // Text to be translated
    private CharSequence text;
    private LinearProgressIndicator progressIndicator;
    private String translation;
    private String targetLang;
    private String translationEngine;

    private View sendBackLl, resultContainer, outputActions;
    private Chip configChip;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_traslate);
        EdgeToEdgeHelper.applyToolbarScreen(
                this,
                findViewById(R.id.main),
                findViewById(R.id.app_bar),
                findViewById(R.id.translate_scroll_view),
                null
        );

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        sendBackLl = findViewById(R.id.send_back_section);
        resultContainer = findViewById(R.id.translate_result_container);
        outputActions = findViewById(R.id.translate_output_actions);
        configChip = findViewById(R.id.translate_config_chip);
        configChip.setOnClickListener(v -> openLanguageSettingsActivity());

        inputET = findViewById(R.id.inputET);
        responseTv = findViewById(R.id.response_tv);
        progressIndicator = findViewById(R.id.progress_bar);
        sendBackButton = findViewById(R.id.sendBackButton);
        submitButton = findViewById(R.id.submit_button);

        findViewById(R.id.btn_clear_translate).setOnClickListener(v -> {
            inputET.setText("");
            responseTv.setText("");
            resultContainer.setVisibility(View.GONE);
            outputActions.setVisibility(View.GONE);
        });
        findViewById(R.id.btn_copy_translation).setOnClickListener(v -> {
            if (responseTv.getText() != null) {
                copyToClipboard(responseTv.getText().toString());
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btn_share_translation).setOnClickListener(v -> {
            String translated = responseTv.getText() != null ? responseTv.getText().toString() : "";
            if (!translated.isEmpty()) {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT, translated);
                startActivity(Intent.createChooser(share, "Share translation"));
            }
        });

        sendBackButton.setOnClickListener(v -> {
            if (translation != null && !translation.isEmpty()) {
                sendBack(translation);
            } else {
                Toast.makeText(this, "No translation ready yet.", Toast.LENGTH_SHORT).show();
            }
        });
        getSavedSettings();
        handleIntent(getIntent());
        submitButton.setOnClickListener(v -> {
            if (inputET.getText() != null && !inputET.getText().toString().trim().isEmpty()) {
                progressIndicator.setVisibility(View.VISIBLE);
                getSavedSettings();
                performTranslation(inputET.getText().toString(), targetLang, translationEngine);
            }
        });
        responseTv.setOnLongClickListener(v -> {
            if (responseTv.getText() != null) {
                copyToClipboard(responseTv.getText().toString());
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
            }
            return true;
        });

    }

    @Override
    protected void onNewIntent(@androidx.annotation.NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        getSavedSettings();
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        getSavedSettings();
    }


    private void copyToClipboard(String message) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            ClipData clip = ClipData.newPlainText("Message", message);
            clipboard.setPrimaryClip(clip);
        }
    }

    private void getSavedSettings() {
        SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        targetLang = preferences.getString(KEY_SAVED_TRANSLATE_TARGET_LANGUAGE_CODE, "as");
        translationEngine = preferences.getString(KEY_SAVED_TRANSLATION_ENGINE, "google");
        String targetName = preferences.getString("saved_translate_target_lang_name", "Assamese");
        if (configChip != null) {
            configChip.setText(translationEngine + " • " + targetName);
        }
    }

    private void handleIntent(Intent intent) {
        text = getInputTextFromIntent(intent);
        if (text != null && text.toString().trim().length() > 0) {
            String trimmed = text.toString().trim();
            inputET.setText(trimmed);
            progressIndicator.setVisibility(View.VISIBLE);
            performTranslation(trimmed, targetLang, translationEngine);
        }
    }

    private CharSequence getInputTextFromIntent(Intent intent) {
        if (intent == null) {
            return null;
        }
        String action = intent.getAction();
        if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
            boolean readOnly = intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false);
            sendBackLl.setVisibility(readOnly ? View.GONE : View.VISIBLE);
            return intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        }
        sendBackLl.setVisibility(View.GONE);
        CharSequence extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (extraText != null && extraText.length() > 0) {
            return extraText;
        }
        return intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
    }


    private void performTranslation(String text, String targetLang, String translationEngine) {
        progressIndicator.setVisibility(View.VISIBLE);
        SimplyTranslateClient client = new SimplyTranslateClient();

        client.translateText(text, "auto", targetLang, translationEngine, new SimplyTranslateClient.TranslateCallback() {
            @Override
            public void onSuccess(String translatedText) {
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    translation = translatedText;
                    resultContainer.setVisibility(View.VISIBLE);
                    responseTv.setText(translatedText);
                    outputActions.setVisibility(View.VISIBLE);
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    resultContainer.setVisibility(View.VISIBLE);
                    outputActions.setVisibility(View.GONE);
                    responseTv.setText(message);
                    Toast.makeText(Translate.this, message, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void sendBack(String processedText){
        Intent resultIntent = new Intent();
        resultIntent.putExtra(Intent.EXTRA_PROCESS_TEXT, processedText);
        setResult(Activity.RESULT_OK, resultIntent);
        finish();
    }
    private void openLanguageSettingsActivity() {
        Intent langSetIntent = new Intent(Translate.this, com.miqu.android.search.main.SettingsActivity.class);
        langSetIntent.putExtra(com.miqu.android.search.main.SettingsActivity.EXTRA_SECTION,
                com.miqu.android.search.main.SettingsActivity.SECTION_TRANSLATE);
        langSetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(langSetIntent);

    }
}
