package com.miqu.android.search.textprocessors.define;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;
import com.miqu.android.search.EdgeToEdgeHelper;
import com.miqu.android.search.R;

public class Define extends AppCompatActivity {
    private TextInputEditText inputET;
    private MaterialTextView wordTitleTv, responseTv;
    private LinearProgressIndicator progressIndicator;
    private View resultContainer, outputActions;
    private final DictionaryApiClient dictionaryClient = new DictionaryApiClient();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_define);
        EdgeToEdgeHelper.applyToolbarScreen(
                this,
                findViewById(R.id.main),
                findViewById(R.id.app_bar),
                findViewById(R.id.define_scroll_view),
                null
        );

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        inputET = findViewById(R.id.inputET);
        wordTitleTv = findViewById(R.id.define_word_title);
        responseTv = findViewById(R.id.response_tv);
        resultContainer = findViewById(R.id.define_result_container);
        outputActions = findViewById(R.id.define_output_actions);
        progressIndicator = findViewById(R.id.progress_bar);

        findViewById(R.id.btn_define_lookup).setOnClickListener(v -> lookupCurrentWord());

        inputET.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO) {
                lookupCurrentWord();
                return true;
            }
            return false;
        });

        findViewById(R.id.btn_copy_definition).setOnClickListener(v -> {
            if (responseTv.getText() != null) {
                copyToClipboard(responseTv.getText().toString());
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.btn_share_definition).setOnClickListener(v -> {
            String def = responseTv.getText() != null ? responseTv.getText().toString() : "";
            if (!def.isEmpty()) {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT, def);
                startActivity(Intent.createChooser(share, "Share definition"));
            }
        });

        responseTv.setOnLongClickListener(v -> {
            if (responseTv.getText() != null) {
                copyToClipboard(responseTv.getText().toString());
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
            }
            return true;
        });

        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(@androidx.annotation.NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        if (text == null || text.length() == 0) {
            text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        }
        if (text != null) {
            String trimmed = text.toString().trim();
            if (!trimmed.isEmpty()) {
                inputET.setText(trimmed);
                getDefinition(trimmed);
            }
        }
    }

    private void lookupCurrentWord() {
        if (inputET.getText() == null) {
            return;
        }
        String word = inputET.getText().toString().trim();
        if (!word.isEmpty()) {
            getDefinition(word);
        }
    }

    private void copyToClipboard(String message) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Message", message));
        }
    }

    private void getDefinition(String word) {
        progressIndicator.setVisibility(View.VISIBLE);
        wordTitleTv.setText(word);
        wordTitleTv.setVisibility(View.VISIBLE);

        android.content.SharedPreferences prefs = getSharedPreferences("SettingsPrefs", MODE_PRIVATE);
        boolean showPhonetics = prefs.getBoolean("define_show_phonetics", true);
        boolean showExamples = prefs.getBoolean("define_show_examples", true);
        boolean showSynonyms = prefs.getBoolean("define_show_synonyms", true);

        dictionaryClient.fetchFullData(word, showPhonetics, showExamples, showSynonyms, new DictionaryApiClient.DictionaryApiCallback() {
            @Override
            public void onSuccess(String result) {
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    resultContainer.setVisibility(View.VISIBLE);
                    responseTv.setText(result);
                    outputActions.setVisibility(result != null && !result.trim().isEmpty() ? View.VISIBLE : View.GONE);
                });
            }

            @Override
            public void onFailure(String errorMessage) {
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    resultContainer.setVisibility(View.VISIBLE);
                    responseTv.setText(errorMessage);
                    outputActions.setVisibility(View.GONE);
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        dictionaryClient.cancel();
    }
}
