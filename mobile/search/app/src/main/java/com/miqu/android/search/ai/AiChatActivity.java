package com.miqu.android.search.ai;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;
import com.miqu.android.search.EdgeToEdgeHelper;
import com.miqu.android.search.R;
import com.miqu.android.search.main.SettingsActivity;

public class AiChatActivity extends AppCompatActivity {

    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private static final String KEY_SELECTED_AI_PROVIDER = "selected_ai_provider";

    private TextInputEditText inputET;
    private MaterialTextView responseTV;
    private LinearProgressIndicator progressIndicator;
    private View resultContainer, responseActions;
    private Chip providerChip;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_chat);
        EdgeToEdgeHelper.applyToolbarScreen(
                this,
                findViewById(R.id.main),
                findViewById(R.id.app_bar),
                findViewById(R.id.ai_scroll_view),
                findViewById(R.id.ai_input_bar)
        );

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        providerChip = findViewById(R.id.ai_provider_chip);
        providerChip.setOnClickListener(v -> openAiSettingsActivity());

        inputET = findViewById(R.id.inputET);
        responseTV = findViewById(R.id.response_tv);
        resultContainer = findViewById(R.id.ai_result_container);
        responseActions = findViewById(R.id.ai_response_actions);
        progressIndicator = findViewById(R.id.progress_bar);

        MaterialButton sendBtn = findViewById(R.id.btn_send_ai);
        sendBtn.setOnClickListener(v -> submitPrompt());

        findViewById(R.id.btn_copy_response).setOnClickListener(v -> {
            copyToClipboard(responseTV.getText().toString());
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_share_response).setOnClickListener(v -> {
            String reply = responseTV.getText().toString();
            if (!reply.isEmpty()) {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT, reply);
                startActivity(Intent.createChooser(share, "Share AI response"));
            }
        });

        setupQuickPromptChip(R.id.chip_prompt_summarize, "Summarize this: ");
        setupQuickPromptChip(R.id.chip_prompt_explain, "Explain simply: ");
        setupQuickPromptChip(R.id.chip_prompt_draft, "Draft a polite reply to: ");

        inputET.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_GO) {
                submitPrompt();
                return true;
            }
            return false;
        });

        updateProviderChip();

        if (savedInstanceState != null) {
            String savedResponse = savedInstanceState.getString("ai_response_text", "");
            boolean showResult = savedInstanceState.getBoolean("ai_result_visible", false);
            boolean showActions = savedInstanceState.getBoolean("ai_actions_visible", false);
            if (showResult && !savedResponse.isEmpty()) {
                resultContainer.setVisibility(View.VISIBLE);
                responseTV.setText(savedResponse);
                responseActions.setVisibility(showActions ? View.VISIBLE : View.GONE);
            }
        } else {
            String initialText = getIntent().getStringExtra("INPUT");
            if (initialText != null && !initialText.trim().isEmpty()) {
                performChat(initialText.trim());
            }
        }
    }

    @Override
    protected void onSaveInstanceState(@androidx.annotation.NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (responseTV != null && resultContainer != null) {
            outState.putString("ai_response_text", responseTV.getText().toString());
            outState.putBoolean("ai_result_visible", resultContainer.getVisibility() == View.VISIBLE);
            outState.putBoolean("ai_actions_visible", responseActions != null && responseActions.getVisibility() == View.VISIBLE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateProviderChip();
    }

    private void setupQuickPromptChip(int chipId, String prefix) {
        Chip chip = findViewById(chipId);
        chip.setOnClickListener(v -> {
            inputET.setText(prefix);
            inputET.setSelection(prefix.length());
            inputET.requestFocus();
        });
    }

    private void updateProviderChip() {
        SharedPreferences prefs = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        String provider = prefs.getString(KEY_SELECTED_AI_PROVIDER, null);
        if ("CHAT_GPT".equals(provider)) {
            providerChip.setText("Provider: OpenAI (ChatGPT)");
        } else if ("MISTRAL".equals(provider)) {
            providerChip.setText("Provider: Mistral AI");
        } else {
            providerChip.setText("Configure AI provider");
        }
    }

    private void submitPrompt() {
        if (inputET.getText() == null) {
            return;
        }
        String prompt = inputET.getText().toString().trim();
        if (prompt.isEmpty()) {
            return;
        }
        inputET.setText("");
        performChat(prompt);
    }

    private void copyToClipboard(String message) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Message", message));
        }
    }

    private void performChat(String text) {
        progressIndicator.setVisibility(View.VISIBLE);
        AiApiClient client = new AiApiClient(this);
        client.askAI(text, new AiApiClient.AiChatCallback() {
            @Override
            public void onSuccess(String response) {
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    resultContainer.setVisibility(View.VISIBLE);
                    responseTV.setText(response);
                    responseActions.setVisibility(View.VISIBLE);
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    resultContainer.setVisibility(View.VISIBLE);
                    responseTV.setText(error);
                    responseActions.setVisibility(View.GONE);
                });
            }
        });
    }

    private void openAiSettingsActivity() {
        Intent settingsIntent = new Intent(AiChatActivity.this, SettingsActivity.class);
        settingsIntent.putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_AI);
        startActivity(settingsIntent);
    }
}
