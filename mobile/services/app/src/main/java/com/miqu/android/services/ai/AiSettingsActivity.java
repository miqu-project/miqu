package com.miqu.android.services.ai;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.RadioGroup;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.services.R;

/**
 * Shared AI Provider settings screen owned by Miqu Services.
 */
public class AiSettingsActivity extends AppCompatActivity {

    private RadioGroup radioProvider;
    private TextInputLayout layoutUrl;
    private TextInputLayout layoutModel;
    private TextInputLayout layoutApiKey;
    private TextInputEditText editUrl;
    private TextInputEditText editModel;
    private TextInputEditText editApiKey;
    private MaterialSwitch switchBrief;

    private String currentProvider = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_ai_settings);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        radioProvider = findViewById(R.id.radio_provider);
        layoutUrl = findViewById(R.id.layout_url);
        layoutModel = findViewById(R.id.layout_model);
        layoutApiKey = findViewById(R.id.layout_api_key);
        editUrl = findViewById(R.id.edit_url);
        editModel = findViewById(R.id.edit_model);
        editApiKey = findViewById(R.id.edit_api_key);
        switchBrief = findViewById(R.id.switch_brief);

        String saved = AiProviderPrefs.getSelectedProvider(this);
        currentProvider = saved != null ? saved : "";
        switchBrief.setChecked(AiProviderPrefs.isBriefAnswersEnabled(this));

        radioProvider.check(radioIdForProvider(currentProvider));
        loadFieldsForProvider(currentProvider);

        radioProvider.setOnCheckedChangeListener((group, checkedId) -> {
            currentProvider = providerForRadioId(checkedId);
            loadFieldsForProvider(currentProvider);
        });

        findViewById(R.id.btn_save).setOnClickListener(v -> save());
    }

    private int radioIdForProvider(@NonNull String p) {
        switch (p) {
            case "LOCAL": return R.id.rb_local;
            case "CHAT_GPT": return R.id.rb_openai;
            case "GEMINI": return R.id.rb_gemini;
            case "MISTRAL": return R.id.rb_mistral;
            case "DEEPSEEK": return R.id.rb_deepseek;
            default: return R.id.rb_none;
        }
    }

    @NonNull
    private String providerForRadioId(int id) {
        if (id == R.id.rb_local) return "LOCAL";
        if (id == R.id.rb_openai) return "CHAT_GPT";
        if (id == R.id.rb_gemini) return "GEMINI";
        if (id == R.id.rb_mistral) return "MISTRAL";
        if (id == R.id.rb_deepseek) return "DEEPSEEK";
        return "";
    }

    private void loadFieldsForProvider(@NonNull String p) {
        SharedPreferences prefs = AiProviderPrefs.prefs(this);
        if (p.isEmpty()) {
            layoutUrl.setVisibility(View.GONE);
            layoutModel.setVisibility(View.GONE);
            layoutApiKey.setVisibility(View.GONE);
            return;
        }

        layoutModel.setVisibility(View.VISIBLE);
        layoutApiKey.setVisibility(View.VISIBLE);

        if ("LOCAL".equals(p)) {
            layoutUrl.setVisibility(View.VISIBLE);
            String url = AiProviderPrefs.trimmed(prefs, AiProviderPrefs.KEY_LOCAL_URL);
            editUrl.setText(url.isEmpty() ? AiProviderPrefs.DEFAULT_LOCAL_URL : url);
            editModel.setText(AiProviderPrefs.trimmed(prefs, AiProviderPrefs.KEY_MODEL_LOCAL));
            editApiKey.setText(AiProviderPrefs.trimmed(prefs, AiProviderPrefs.KEY_API_KEY_LOCAL));
            layoutApiKey.setHint("API Key (optional for local)");
        } else {
            layoutUrl.setVisibility(View.GONE);
            layoutApiKey.setHint("API Key");
            String keyPref = keyPrefFor(p);
            String modelPref = modelPrefFor(p);
            String defModel = defaultModelFor(p);
            String model = modelPref != null ? AiProviderPrefs.trimmed(prefs, modelPref) : "";
            editModel.setText(model.isEmpty() ? defModel : model);
            editApiKey.setText(keyPref != null ? AiProviderPrefs.trimmed(prefs, keyPref) : "");
        }
    }

    private void save() {
        SharedPreferences.Editor ed = AiProviderPrefs.prefs(this).edit();
        ed.putBoolean(AiProviderPrefs.KEY_BRIEF_ANSWERS, switchBrief.isChecked());

        if (currentProvider.isEmpty()) {
            ed.remove(AiProviderPrefs.KEY_PROVIDER);
        } else {
            ed.putString(AiProviderPrefs.KEY_PROVIDER, currentProvider);
            String model = textOf(editModel);
            String apiKey = textOf(editApiKey);
            if ("LOCAL".equals(currentProvider)) {
                String url = textOf(editUrl);
                if (url.isEmpty()) url = AiProviderPrefs.DEFAULT_LOCAL_URL;
                if (!(url.startsWith("http://") || url.startsWith("https://"))) {
                    Toast.makeText(this, "Endpoint URL must start with http:// or https://", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (url.startsWith("http://")
                        && !(url.startsWith("http://localhost")
                                || url.startsWith("http://127.0.0.1")
                                || url.startsWith("http://10.0.2.2"))) {
                    Toast.makeText(this,
                            "Warning: Cleartext HTTP is only allowed for localhost/127.0.0.1. Use https:// for remote servers.",
                            Toast.LENGTH_LONG).show();
                }
                ed.putString(AiProviderPrefs.KEY_LOCAL_URL, url);
                ed.putString(AiProviderPrefs.KEY_MODEL_LOCAL, model);
                ed.putString(AiProviderPrefs.KEY_API_KEY_LOCAL, apiKey);
            } else {
                String keyPref = keyPrefFor(currentProvider);
                String modelPref = modelPrefFor(currentProvider);
                if (keyPref != null) ed.putString(keyPref, apiKey);
                if (modelPref != null) ed.putString(modelPref, model);
            }
        }
        ed.apply();
        Toast.makeText(this, "AI settings saved", Toast.LENGTH_SHORT).show();
        finish();
    }

    @NonNull
    private static String textOf(@Nullable TextInputEditText et) {
        return et != null && et.getText() != null ? et.getText().toString().trim() : "";
    }

    @Nullable
    private static String keyPrefFor(String p) {
        switch (p) {
            case "MISTRAL": return AiProviderPrefs.KEY_API_KEY_MISTRAL;
            case "CHAT_GPT": return AiProviderPrefs.KEY_API_KEY_OPENAI;
            case "GEMINI": return AiProviderPrefs.KEY_API_KEY_GEMINI;
            case "DEEPSEEK": return AiProviderPrefs.KEY_API_KEY_DEEPSEEK;
            default: return null;
        }
    }

    @Nullable
    private static String modelPrefFor(String p) {
        switch (p) {
            case "MISTRAL": return AiProviderPrefs.KEY_MODEL_MISTRAL;
            case "CHAT_GPT": return AiProviderPrefs.KEY_MODEL_OPENAI;
            case "GEMINI": return AiProviderPrefs.KEY_MODEL_GEMINI;
            case "DEEPSEEK": return AiProviderPrefs.KEY_MODEL_DEEPSEEK;
            default: return null;
        }
    }

    @NonNull
    private static String defaultModelFor(String p) {
        switch (p) {
            case "MISTRAL": return AiProviderPrefs.DEFAULT_MODEL_MISTRAL;
            case "CHAT_GPT": return AiProviderPrefs.DEFAULT_MODEL_OPENAI;
            case "GEMINI": return AiProviderPrefs.DEFAULT_MODEL_GEMINI;
            case "DEEPSEEK": return AiProviderPrefs.DEFAULT_MODEL_DEEPSEEK;
            default: return "";
        }
    }
}
