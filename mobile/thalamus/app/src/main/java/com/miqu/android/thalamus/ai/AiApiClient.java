package com.miqu.android.thalamus.ai;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.core.HttpClientProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * OpenAI-compatible cloud chat client supporting OpenAI, Mistral, Gemini, and DeepSeek.
 */
public class AiApiClient {

    private static final String TAG = "AiChat";

    private static final String MISTRAL_API_URL = "https://api.mistral.ai/v1/chat/completions";
    private static final String OPENAI_API_URL = "https://api.openai.com/v1/chat/completions";
    private static final String GEMINI_API_URL = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions";
    private static final String DEEPSEEK_API_URL = "https://api.deepseek.com/chat/completions";

    public interface AiChatCallback {
        void onSuccess(String response);
        void onError(String error);
    }

    private static final class ProviderConfig {
        final String displayName;
        final String url;
        final String apiKey;
        final String model;

        ProviderConfig(String displayName, String url, String apiKey, String model) {
            this.displayName = displayName;
            this.url = url;
            this.apiKey = apiKey;
            this.model = model;
        }
    }

    private final Context context;

    public AiApiClient(Context context) {
        this.context = context;
    }

    public static boolean isCloudConfigured(Context context) {
        SharedPreferences prefs =
                context.getSharedPreferences(ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String provider = prefs.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, null);
        ProviderConfig config = resolveProviderConfig(prefs, provider);
        return config != null && !config.apiKey.isEmpty();
    }

    public Call askAI(String prompt, AiChatCallback callback) {
        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String selectedProvider = prefs.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, null);
        if (selectedProvider == null || selectedProvider.trim().isEmpty()) {
            callback.onError("No LLM is configured. Open Settings > AI Provider to pick a provider and add your API key — or use \"search <query>\" to search the web.");
            return null;
        }

        ProviderConfig config = resolveProviderConfig(prefs, selectedProvider);
        if (config == null) {
            callback.onError("Unsupported AI provider: " + selectedProvider);
            return null;
        }
        if (config.apiKey.isEmpty()) {
            callback.onError(config.displayName + " API key is missing.");
            return null;
        }

        JSONObject requestBody = buildRequestBody(config.model, prompt, callback);
        if (requestBody == null) {
            return null;
        }

        Request request = new Request.Builder()
                .url(config.url)
                .addHeader("Authorization", "Bearer " + config.apiKey)
                .post(RequestBody.create(
                        MediaType.get("application/json; charset=utf-8"),
                        requestBody.toString()))
                .build();

        Call call = HttpClientProvider.getClient().newCall(request);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                if (call.isCanceled()) {
                    return;
                }
                Log.e(TAG, "Request failed: " + e.getMessage());
                callback.onError("Request failed: " + e.getMessage());
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                if (call.isCanceled()) {
                    return;
                }
                handleResponse(response, config, callback);
            }
        });
        return call;
    }

    @Nullable
    private static JSONObject buildRequestBody(
            @NonNull String model,
            @NonNull String prompt,
            @NonNull AiChatCallback callback) {
        try {
            JSONObject message = new JSONObject()
                    .put("role", "user")
                    .put("content", prompt);
            return new JSONObject()
                    .put("model", model)
                    .put("messages", new JSONArray().put(message));
        } catch (Exception e) {
            Log.e(TAG, "Error creating request body", e);
            callback.onError("Error creating request body: " + e.getMessage());
            return null;
        }
    }

    private static void handleResponse(
            @NonNull Response response,
            @NonNull ProviderConfig config,
            @NonNull AiChatCallback callback) throws IOException {
        try (ResponseBody body = response.body()) {
            String rawBody = body != null ? body.string() : "";
            if (response.isSuccessful() && !rawBody.isEmpty()) {
                try {
                    JSONArray choices = new JSONObject(rawBody).optJSONArray("choices");
                    if (choices != null && choices.length() > 0) {
                        String reply = choices.getJSONObject(0)
                                .getJSONObject("message")
                                .optString("content", "No response content");
                        callback.onSuccess(reply);
                    } else {
                        callback.onError("No choices in the response.");
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error parsing response", e);
                    callback.onError("Error parsing response: " + e.getMessage());
                }
                return;
            }

            String detail = extractErrorMessage(rawBody);
            String errorText = (detail != null && !detail.isEmpty())
                    ? "Request failed (" + response.code() + ", model: " + config.model + "): " + detail
                    : "Request failed with code: " + response.code() + " (model: " + config.model + ")";
            Log.e(TAG, errorText);
            new Handler(Looper.getMainLooper()).post(() -> callback.onError(errorText));
        }
    }

    @Nullable
    private static ProviderConfig resolveProviderConfig(
            @NonNull SharedPreferences prefs,
            @Nullable String provider) {
        if (provider == null) {
            return null;
        }
        switch (provider) {
            case "MISTRAL":
                return buildConfig(prefs, "Mistral", MISTRAL_API_URL,
                        ThalamusContract.KEY_API_KEY_MISTRAL,
                        ThalamusContract.KEY_MODEL_MISTRAL,
                        ThalamusContract.DEFAULT_MODEL_MISTRAL);
            case "CHAT_GPT":
                return buildConfig(prefs, "ChatGPT", OPENAI_API_URL,
                        ThalamusContract.KEY_API_KEY_CHAT_GPT,
                        ThalamusContract.KEY_MODEL_CHAT_GPT,
                        ThalamusContract.DEFAULT_MODEL_CHAT_GPT);
            case "GEMINI":
                return buildConfig(prefs, "Gemini", GEMINI_API_URL,
                        ThalamusContract.KEY_API_KEY_GEMINI,
                        ThalamusContract.KEY_MODEL_GEMINI,
                        ThalamusContract.DEFAULT_MODEL_GEMINI);
            case "DEEPSEEK":
                return buildConfig(prefs, "DeepSeek", DEEPSEEK_API_URL,
                        ThalamusContract.KEY_API_KEY_DEEPSEEK,
                        ThalamusContract.KEY_MODEL_DEEPSEEK,
                        ThalamusContract.DEFAULT_MODEL_DEEPSEEK);
            default:
                return null;
        }
    }

    private static ProviderConfig buildConfig(
            @NonNull SharedPreferences prefs,
            @NonNull String displayName,
            @NonNull String url,
            @NonNull String apiKeyPref,
            @NonNull String modelPref,
            @NonNull String defaultModel) {
        String apiKey = getTrimmed(prefs, apiKeyPref);
        String model = getTrimmed(prefs, modelPref);
        return new ProviderConfig(displayName, url, apiKey, model.isEmpty() ? defaultModel : model);
    }

    @NonNull
    private static String getTrimmed(@NonNull SharedPreferences prefs, @NonNull String key) {
        String value = prefs.getString(key, null);
        return value != null ? value.trim() : "";
    }

    @Nullable
    private static String extractErrorMessage(@Nullable String rawBody) {
        if (rawBody == null || rawBody.trim().isEmpty()) {
            return null;
        }
        String trimmed = rawBody.trim();
        try {
            JSONObject obj = trimmed.startsWith("[")
                    ? new JSONArray(trimmed).optJSONObject(0)
                    : new JSONObject(trimmed);
            if (obj != null) {
                JSONObject err = obj.optJSONObject("error");
                if (err != null && !err.optString("message").isEmpty()) {
                    return err.optString("message");
                }
                if (!obj.optString("message").isEmpty()) {
                    return obj.optString("message");
                }
            }
        } catch (Exception ignored) {
            // Fall through to truncated raw body.
        }
        return trimmed.length() > 200 ? trimmed.substring(0, 200) + "..." : trimmed;
    }
}
