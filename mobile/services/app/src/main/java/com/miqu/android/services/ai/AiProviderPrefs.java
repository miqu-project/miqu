package com.miqu.android.services.ai;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

/**
 * Centralized AI provider configuration owned by Miqu Services.
 * Stored in app-private SharedPreferences (excluded from cloud backup).
 */
public final class AiProviderPrefs {

    public static final String PREFS_NAME = "miqu_ai_settings";

    public static final String KEY_PROVIDER = "selected_ai_provider";
    public static final String KEY_BRIEF_ANSWERS = "ai_brief_answers";

    public static final String KEY_API_KEY_OPENAI = "api_key_chat_gpt";
    public static final String KEY_MODEL_OPENAI = "model_chat_gpt";
    public static final String DEFAULT_MODEL_OPENAI = "gpt-4o-mini";

    public static final String KEY_API_KEY_MISTRAL = "api_key_mistral";
    public static final String KEY_MODEL_MISTRAL = "model_mistral";
    public static final String DEFAULT_MODEL_MISTRAL = "mistral-small-latest";

    public static final String KEY_API_KEY_GEMINI = "api_key_gemini";
    public static final String KEY_MODEL_GEMINI = "model_gemini";
    public static final String DEFAULT_MODEL_GEMINI = "gemini-2.5-flash";

    public static final String KEY_API_KEY_DEEPSEEK = "api_key_deepseek";
    public static final String KEY_MODEL_DEEPSEEK = "model_deepseek";
    public static final String DEFAULT_MODEL_DEEPSEEK = "deepseek-chat";

    public static final String KEY_LOCAL_URL = "local_ai_url";
    public static final String KEY_API_KEY_LOCAL = "api_key_local";
    public static final String KEY_MODEL_LOCAL = "model_local";
    public static final String DEFAULT_LOCAL_URL = "http://127.0.0.1:11434/v1/chat/completions";

    public static final String URL_MISTRAL = "https://api.mistral.ai/v1/chat/completions";
    public static final String URL_OPENAI = "https://api.openai.com/v1/chat/completions";
    public static final String URL_GEMINI = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions";
    public static final String URL_DEEPSEEK = "https://api.deepseek.com/chat/completions";

    public static final class ProviderConfig {
        public final String id;
        public final String displayName;
        public final String url;
        public final String apiKey;
        public final String model;
        public final boolean requiresApiKey;
        public final boolean isLocal;

        public ProviderConfig(
                @NonNull String id,
                @NonNull String displayName,
                @NonNull String url,
                @NonNull String apiKey,
                @NonNull String model,
                boolean requiresApiKey,
                boolean isLocal) {
            this.id = id;
            this.displayName = displayName;
            this.url = url;
            this.apiKey = apiKey;
            this.model = model;
            this.requiresApiKey = requiresApiKey;
            this.isLocal = isLocal;
        }

        public boolean isReady() {
            if (url.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) {
                return false;
            }
            return !requiresApiKey || !apiKey.isEmpty();
        }
    }

    private AiProviderPrefs() {}

    @NonNull
    public static SharedPreferences prefs(@NonNull Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @Nullable
    public static String getSelectedProvider(@NonNull Context context) {
        String p = prefs(context).getString(KEY_PROVIDER, null);
        return (p == null || p.trim().isEmpty()) ? null : p.trim();
    }

    public static boolean isBriefAnswersEnabled(@NonNull Context context) {
        return prefs(context).getBoolean(KEY_BRIEF_ANSWERS, true);
    }

    @Nullable
    public static ProviderConfig resolve(@NonNull Context context) {
        return resolve(prefs(context), getSelectedProvider(context));
    }

    @Nullable
    public static ProviderConfig resolve(@NonNull SharedPreferences p, @Nullable String provider) {
        if (provider == null) return null;
        switch (provider) {
            case "MISTRAL":
                return cloud(p, provider, "Mistral", URL_MISTRAL,
                        KEY_API_KEY_MISTRAL, KEY_MODEL_MISTRAL, DEFAULT_MODEL_MISTRAL);
            case "CHAT_GPT":
                return cloud(p, provider, "ChatGPT", URL_OPENAI,
                        KEY_API_KEY_OPENAI, KEY_MODEL_OPENAI, DEFAULT_MODEL_OPENAI);
            case "GEMINI":
                return cloud(p, provider, "Gemini", URL_GEMINI,
                        KEY_API_KEY_GEMINI, KEY_MODEL_GEMINI, DEFAULT_MODEL_GEMINI);
            case "DEEPSEEK":
                return cloud(p, provider, "DeepSeek", URL_DEEPSEEK,
                        KEY_API_KEY_DEEPSEEK, KEY_MODEL_DEEPSEEK, DEFAULT_MODEL_DEEPSEEK);
            case "LOCAL": {
                String url = trimmed(p, KEY_LOCAL_URL);
                if (url.isEmpty()) url = DEFAULT_LOCAL_URL;
                return new ProviderConfig(
                        "LOCAL",
                        "Local / Custom",
                        url,
                        trimmed(p, KEY_API_KEY_LOCAL),
                        trimmed(p, KEY_MODEL_LOCAL),
                        false,
                        true);
            }
            default:
                return null;
        }
    }

    private static ProviderConfig cloud(
            @NonNull SharedPreferences p,
            @NonNull String id,
            @NonNull String displayName,
            @NonNull String url,
            @NonNull String keyPref,
            @NonNull String modelPref,
            @NonNull String defaultModel) {
        String model = trimmed(p, modelPref);
        return new ProviderConfig(id, displayName, url, trimmed(p, keyPref),
                model.isEmpty() ? defaultModel : model, true, false);
    }

    @NonNull
    public static String trimmed(@NonNull SharedPreferences p, @NonNull String key) {
        String v = p.getString(key, null);
        return v != null ? v.trim() : "";
    }

    @NonNull
    public static String buildStatusJson(@NonNull Context context) {
        ProviderConfig cfg = resolve(context);
        JSONObject obj = new JSONObject();
        try {
            boolean configured = cfg != null && cfg.isReady();
            obj.put("configured", configured);
            obj.put("provider", cfg != null ? cfg.id : "");
            obj.put("source", cfg != null ? (cfg.isLocal ? "Local" : cfg.displayName) : "");
            obj.put("model", cfg != null ? cfg.model : "");
            obj.put("isLocal", cfg != null && cfg.isLocal);
            obj.put("briefAnswers", isBriefAnswersEnabled(context));
        } catch (Exception ignored) {}
        return obj.toString();
    }
}
