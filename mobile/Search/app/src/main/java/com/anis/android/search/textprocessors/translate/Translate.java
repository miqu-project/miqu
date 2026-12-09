package com.anis.android.search.textprocessors.translate;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.anis.android.search.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.IOException;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;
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
    private ShapeableImageView settingsIcon;
    private  String targetLang;
    private String translationEngine;

    private LinearLayout sendBackLl;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_traslate);
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        sendBackLl = findViewById(R.id.send_back_section);


        settingsIcon = findViewById(R.id.language_settings_icon);
        settingsIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openLanguageSettingsActivity();
            }
        });
        inputET = findViewById(R.id.inputET);
        responseTv = findViewById(R.id.response_tv);
//        translationTV.setOnLongClickListener(new View.OnLongClickListener() {
//            @Override
//            public boolean onLongClick(View v) {
//                String myText = translationTV.getText().toString();
//                if (!myText.isEmpty()) {
//                    copyToClipboard(myText);
//                }
//
//                return true;
//            }
//        });
        progressIndicator = findViewById(R.id.progress_bar);
        sendBackButton = findViewById(R.id.sendBackButton);
        submitButton = findViewById(R.id.submit_button);


        sendBackButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendBack(translation);
            }
        });
        getSavedSettings();
        text = getInputTextFromIntent();
        if (text != null && text.length() > 0) {
            inputET.setText(text.toString());
            performTranslation(text.toString(), targetLang, translationEngine);
        }
        submitButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                progressIndicator.setVisibility(View.VISIBLE);
                if (inputET.getText()!= null){
                    getSavedSettings();
                    performTranslation(inputET.getText().toString(), targetLang, translationEngine);
                }
            }
        });
        responseTv.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                if (responseTv.getText() !=null){
                    copyToClipboard(responseTv.getText().toString());
                }
                return true;
            }
        });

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

    }

    private CharSequence getInputTextFromIntent() {
        if (getIntent().getAction() == null) {
            return null;
        }
        switch (getIntent().getAction()) {

            case Intent.ACTION_PROCESS_TEXT:
                sendBackLl.setVisibility(View.VISIBLE);
                return getIntent().getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            case Intent.ACTION_TRANSLATE:
                sendBackLl.setVisibility(View.GONE);
                return getIntent().getCharSequenceExtra(Intent.EXTRA_TEXT);

            default:
                return null;
        }
    }


    private void performTranslation(String text, String targetLang, String translationEngine) {
        progressIndicator.setVisibility(View.VISIBLE);
        SimplyTranslateClient client = new SimplyTranslateClient();

        client.translate(text, "auto", targetLang, translationEngine, new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                progressIndicator.setVisibility(View.GONE);
                // Update UI with error message on the main thread
                runOnUiThread(() ->  responseTv.setText(e.toString()));
            }

            @Override
            public void onResponse(Call call, Response response) {
                // Parse translation and update UI
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    try {
                        translation = extractTranslationFromResponse(response);

                        Log.d("Trasnlation",translation);
                        responseTv.setText(translation);
                    } catch (IOException e) {
                        responseTv.setText("Error parsing response: " + e.getMessage());
                    }
                });
            }
        });
    }


    private String extractTranslationFromResponse(Response response) throws IOException {
        Document document = Jsoup.parse(response.body().string());
        return document.select("#output").text(); // Extract translation from parsed HTML
    }

    private void sendBack(String processedText){
        Intent resultIntent = new Intent();
        resultIntent.putExtra(Intent.EXTRA_PROCESS_TEXT, processedText);
        setResult(Activity.RESULT_OK, resultIntent);
        finish();
    }
    private void openLanguageSettingsActivity() {
        Intent langSetIntent = new Intent(Translate.this, TranslationSettingsActivity.class);
        langSetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(langSetIntent);

    }
}
