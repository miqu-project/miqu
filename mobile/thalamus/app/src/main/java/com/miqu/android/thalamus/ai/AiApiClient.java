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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * OpenAI-compatible chat client supporting OpenAI, Mistral, Gemini, DeepSeek,
 * and local/custom OpenAI-compatible servers (e.g. Ollama, llama-server, LM Studio).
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

    public static final class ModelInfo {
        @NonNull public final String source;
        @NonNull public final String model;
        public final boolean isLocal;

        public ModelInfo(@NonNull String source, @NonNull String model, boolean isLocal) {
            this.source = source;
            this.model = model;
            this.isLocal = isLocal;
        }
    }

    public interface AiStreamCallback {
        default void onModelResolved(@NonNull ModelInfo modelInfo) {}
        void onChunk(@NonNull String delta);
        void onDone();
        void onError(@NonNull String error);
    }

    private static final class ProviderConfig {
        final String displayName;
        final String url;
        final String apiKey;
        final String model;
        final boolean requiresApiKey;
        final boolean isLocal;

        ProviderConfig(
                String displayName,
                String url,
                String apiKey,
                String model,
                boolean requiresApiKey,
                boolean isLocal) {
            this.displayName = displayName;
            this.url = url;
            this.apiKey = apiKey;
            this.model = model;
            this.requiresApiKey = requiresApiKey;
            this.isLocal = isLocal;
        }
    }

    private final Context context;

    public AiApiClient(Context context) {
        this.context = context;
    }

    @NonNull
    public static ModelInfo getActiveModelInfo(@NonNull Context context) {
        SharedPreferences prefs =
                context.getSharedPreferences(ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String provider = prefs.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, null);
        ProviderConfig config = resolveProviderConfig(prefs, provider);
        if (config == null) {
            return new ModelInfo("AI Assistant", "", false);
        }
        return buildModelInfo(config, null);
    }

    @NonNull
    private static ModelInfo buildModelInfo(@NonNull ProviderConfig config, @Nullable String serverModel) {
        String model = (serverModel != null && !serverModel.trim().isEmpty())
                ? serverModel.trim()
                : config.model;
        String source = config.isLocal
                ? (model.isEmpty() ? config.displayName : "Local")
                : config.displayName;
        return new ModelInfo(source, model, config.isLocal);
    }

    public static boolean isConfigured(Context context) {
        SharedPreferences prefs =
                context.getSharedPreferences(ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String provider = prefs.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, null);
        ProviderConfig config = resolveProviderConfig(prefs, provider);
        if (config == null || config.url.isEmpty()) {
            return false;
        }
        return !config.requiresApiKey || !config.apiKey.isEmpty();
    }

    public Call askAI(String prompt, AiChatCallback callback) {
        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String selectedProvider = prefs.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, null);
        if (selectedProvider == null || selectedProvider.trim().isEmpty()) {
            callback.onError("No LLM is configured. Open Settings > AI Provider to pick a cloud provider or Local / Custom — or use \"search <query>\" to search the web.");
            return null;
        }

        ProviderConfig config = resolveProviderConfig(prefs, selectedProvider);
        if (config == null) {
            callback.onError("Unsupported AI provider: " + selectedProvider);
            return null;
        }
        if (config.url.isEmpty() || !(config.url.startsWith("http://") || config.url.startsWith("https://"))) {
            callback.onError(config.displayName + " endpoint URL must start with http:// or https://.");
            return null;
        }
        if (config.requiresApiKey && config.apiKey.isEmpty()) {
            callback.onError(config.displayName + " API key is missing.");
            return null;
        }

        JSONObject requestBody = buildRequestBody(config.model, prompt, callback);
        if (requestBody == null) {
            return null;
        }

        Request.Builder requestBuilder = new Request.Builder()
                .url(config.url)
                .post(RequestBody.create(
                        MediaType.get("application/json; charset=utf-8"),
                        requestBody.toString()));
        if (!config.apiKey.isEmpty()) {
            requestBuilder.addHeader("Authorization", "Bearer " + config.apiKey);
        }

        okhttp3.OkHttpClient client = config.isLocal
                ? HttpClientProvider.getLocalClient()
                : HttpClientProvider.getClient();
        Call call = client.newCall(requestBuilder.build());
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

    public Call streamAI(String prompt, AiStreamCallback callback) {
        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String selectedProvider = prefs.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, null);
        if (selectedProvider == null || selectedProvider.trim().isEmpty()) {
            callback.onError("No LLM is configured. Open Settings > AI Provider to pick a cloud provider or Local / Custom — or use \"search <query>\" to search the web.");
            return null;
        }

        ProviderConfig config = resolveProviderConfig(prefs, selectedProvider);
        if (config == null) {
            callback.onError("Unsupported AI provider: " + selectedProvider);
            return null;
        }
        if (config.url.isEmpty() || !(config.url.startsWith("http://") || config.url.startsWith("https://"))) {
            callback.onError(config.displayName + " endpoint URL must start with http:// or https://.");
            return null;
        }
        if (config.requiresApiKey && config.apiKey.isEmpty()) {
            callback.onError(config.displayName + " API key is missing.");
            return null;
        }

        JSONObject requestBody = buildRequestBody(config.model, prompt, true, callback::onError);
        if (requestBody == null) {
            return null;
        }

        Request.Builder requestBuilder = new Request.Builder()
                .url(config.url)
                .post(RequestBody.create(
                        MediaType.get("application/json; charset=utf-8"),
                        requestBody.toString()));
        if (!config.apiKey.isEmpty()) {
            requestBuilder.addHeader("Authorization", "Bearer " + config.apiKey);
        }

        okhttp3.OkHttpClient client = config.isLocal
                ? HttpClientProvider.getLocalClient()
                : HttpClientProvider.getClient();
        Call call = client.newCall(requestBuilder.build());
        call.enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                if (call.isCanceled()) {
                    return;
                }
                Log.e(TAG, "Stream request failed: " + e.getMessage());
                callback.onError("Request failed: " + e.getMessage());
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                if (call.isCanceled()) {
                    return;
                }
                handleStreamResponse(call, response, config, callback);
            }
        });
        return call;
    }

    @Nullable
    private static JSONObject buildRequestBody(
            @NonNull String model,
            @NonNull String prompt,
            boolean stream,
            @NonNull ErrorConsumer onError) {
        try {
            JSONObject message = new JSONObject()
                    .put("role", "user")
                    .put("content", prompt);
            JSONObject body = new JSONObject()
                    .put("messages", new JSONArray().put(message));
            if (!model.isEmpty()) {
                body.put("model", model);
            }
            if (stream) {
                body.put("stream", true);
            }
            return body;
        } catch (Exception e) {
            Log.e(TAG, "Error creating request body", e);
            onError.onError("Error creating request body: " + e.getMessage());
            return null;
        }
    }

    private interface ErrorConsumer {
        void onError(@NonNull String error);
    }

    @Nullable
    private static JSONObject buildRequestBody(
            @NonNull String model,
            @NonNull String prompt,
            @NonNull AiChatCallback callback) {
        return buildRequestBody(model, prompt, false, callback::onError);
    }

    private static void handleStreamResponse(
            @NonNull Call call,
            @NonNull Response response,
            @NonNull ProviderConfig config,
            @NonNull AiStreamCallback callback) throws IOException {
        try (ResponseBody body = response.body()) {
            if (!response.isSuccessful() || body == null) {
                String rawBody = body != null ? body.string() : "";
                String detail = extractErrorMessage(rawBody);
                String modelSuffix = config.model.isEmpty() ? "" : ", model: " + config.model;
                String errorText = (detail != null && !detail.isEmpty())
                        ? "Request failed (" + response.code() + modelSuffix + "): " + detail
                        : "Request failed with code: " + response.code()
                                + (config.model.isEmpty() ? "" : " (model: " + config.model + ")");
                Log.e(TAG, errorText);
                new Handler(Looper.getMainLooper()).post(() -> callback.onError(errorText));
                return;
            }

            boolean doneSent = false;
            boolean modelReported = false;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(body.byteStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!call.isCanceled() && (line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith(":")) {
                        continue;
                    }
                    if (trimmed.startsWith("data:")) {
                        String payload = trimmed.substring(5).trim();
                        if ("[DONE]".equals(payload)) {
                            doneSent = true;
                            if (!call.isCanceled()) {
                                callback.onDone();
                            }
                            break;
                        }
                        if (payload.isEmpty()) {
                            continue;
                        }
                        try {
                            JSONObject obj = new JSONObject(payload);
                            if (!modelReported) {
                                String serverModel = obj.optString("model", "").trim();
                                if (!serverModel.isEmpty() && !call.isCanceled()) {
                                    modelReported = true;
                                    callback.onModelResolved(buildModelInfo(config, serverModel));
                                }
                            }
                            JSONArray choices = obj.optJSONArray("choices");
                            if (choices != null && choices.length() > 0) {
                                JSONObject choice = choices.getJSONObject(0);
                                JSONObject delta = choice.optJSONObject("delta");
                                if (delta != null && delta.has("content") && !delta.isNull("content")) {
                                    String content = delta.optString("content", "");
                                    if (!content.isEmpty() && !call.isCanceled()) {
                                        callback.onChunk(content);
                                    }
                                }
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "Skipping malformed SSE chunk: " + e.getMessage());
                        }
                    } else if (trimmed.startsWith("{")) {
                        // Fallback if server ignores stream=true and returns a single JSON object.
                        try {
                            JSONObject obj = new JSONObject(trimmed);
                            if (!modelReported) {
                                String serverModel = obj.optString("model", "").trim();
                                if (!serverModel.isEmpty() && !call.isCanceled()) {
                                    modelReported = true;
                                    callback.onModelResolved(buildModelInfo(config, serverModel));
                                }
                            }
                            JSONArray choices = obj.optJSONArray("choices");
                            if (choices != null && choices.length() > 0) {
                                JSONObject message = choices.getJSONObject(0).optJSONObject("message");
                                if (message != null) {
                                    String content = message.optString("content", "");
                                    if (!content.isEmpty() && !call.isCanceled()) {
                                        callback.onChunk(content);
                                    }
                                }
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            if (!doneSent && !call.isCanceled()) {
                callback.onDone();
            }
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
            String modelSuffix = config.model.isEmpty() ? "" : ", model: " + config.model;
            String errorText = (detail != null && !detail.isEmpty())
                    ? "Request failed (" + response.code() + modelSuffix + "): " + detail
                    : "Request failed with code: " + response.code()
                            + (config.model.isEmpty() ? "" : " (model: " + config.model + ")");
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
            case "LOCAL": {
                String url = getTrimmed(prefs, ThalamusContract.KEY_LOCAL_AI_URL);
                if (url.isEmpty()) {
                    url = ThalamusContract.DEFAULT_LOCAL_AI_URL;
                }
                String apiKey = getTrimmed(prefs, ThalamusContract.KEY_API_KEY_LOCAL);
                String model = getTrimmed(prefs, ThalamusContract.KEY_MODEL_LOCAL);
                return new ProviderConfig("Local / Custom", url, apiKey, model, false, true);
            }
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
        return new ProviderConfig(displayName, url, apiKey, model.isEmpty() ? defaultModel : model, true, false);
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
