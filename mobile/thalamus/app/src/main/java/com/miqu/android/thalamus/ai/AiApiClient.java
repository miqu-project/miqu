package com.miqu.android.thalamus.ai;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import com.miqu.android.thalamus.HttpClientProvider;
import com.miqu.android.thalamus.ThalamusContract;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

public class AiApiClient {

    private static final String MISTRAL_API_URL = "https://api.mistral.ai/v1/chat/completions";
    private static final String OPENAI_API_URL = "https://api.openai.com/v1/chat/completions";

    private Context context;
    private String savedApiKeyMistral;
    private String savedApiKeyChatGpt;
    private String selectedAiProvider;
    private String preferredModelName;
    private String preferredApiKey;
    private String preferredAPiUrl;



    public AiApiClient(Context context) {
        this.context = context;
    }

    public static boolean isCloudConfigured(Context context) {
        SharedPreferences settingsPreferences =
                context.getSharedPreferences(ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String provider = settingsPreferences.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, null);
        if ("MISTRAL".equals(provider)) {
            String key = settingsPreferences.getString(ThalamusContract.KEY_API_KEY_MISTRAL, null);
            return key != null && !key.trim().isEmpty();
        }
        if ("CHAT_GPT".equals(provider)) {
            String key = settingsPreferences.getString(ThalamusContract.KEY_API_KEY_CHAT_GPT, null);
            return key != null && !key.trim().isEmpty();
        }
        return false;
    }

    public Call askAI(String prompt, AiChatCallback callback) {
        SharedPreferences settingsPreferences = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        selectedAiProvider = settingsPreferences.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, null);
        savedApiKeyChatGpt = settingsPreferences.getString(ThalamusContract.KEY_API_KEY_CHAT_GPT, null);
        savedApiKeyMistral = settingsPreferences.getString(ThalamusContract.KEY_API_KEY_MISTRAL, null);
        if (selectedAiProvider==null || selectedAiProvider.trim().isEmpty()) {
            callback.onError("No LLM is configured. Open Settings > AI Provider to pick a provider and add your API key — or select the Search chip to search the web.");
            return null;
        }


        if ("MISTRAL".equals(selectedAiProvider)) {
            preferredModelName = "mistral-large-latest";
            preferredAPiUrl = MISTRAL_API_URL;
            if (savedApiKeyMistral == null || savedApiKeyMistral.trim().isEmpty()) {
                callback.onError("Mistral API key is missing.");
                return null;
            }
            preferredApiKey = savedApiKeyMistral;

        } else if ("CHAT_GPT".equals(selectedAiProvider)) {
            preferredModelName = "gpt-3.5-turbo";
            preferredAPiUrl = OPENAI_API_URL;
            if (savedApiKeyChatGpt == null || savedApiKeyChatGpt.trim().isEmpty()) {
                callback.onError("ChatGPT API key is missing.");
                return null;
            }
            preferredApiKey = savedApiKeyChatGpt;

        } else {
            callback.onError("Unsupported AI provider: " + selectedAiProvider);
            return null;
        }



        JSONObject requestBody = new JSONObject();
        try {
            JSONArray messages = new JSONArray();
            JSONObject message = new JSONObject();
            message.put("role", "user");
            message.put("content", prompt);
            messages.put(message);

            requestBody.put("model", preferredModelName);
            requestBody.put("messages", messages);
        } catch (Exception e) {
            e.printStackTrace();
            callback.onError("Error creating request body: " + e.getMessage());
            return null;
        }

        Request request = new Request.Builder()
                .url(preferredAPiUrl)
                .addHeader("Authorization", "Bearer " + preferredApiKey)
                .post(RequestBody.create(MediaType.get("application/json"), requestBody.toString()))
                .build();
        Call call = HttpClientProvider.getClient().newCall(request);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                if (call.isCanceled()) {
                    return;
                }
                Log.e("Ai Chat", "Request failed: " + e.getMessage());
                callback.onError("Request failed: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (call.isCanceled()) {
                    return;
                }
                try (ResponseBody body = response.body()) {
                    if (response.isSuccessful() && body != null) {
                        try {
                            JSONObject responseBody = new JSONObject(body.string());
                            JSONArray choices = responseBody.optJSONArray("choices");
                            if (choices != null && choices.length() > 0) {
                                JSONObject choice = choices.getJSONObject(0);
                                String reply = choice.getJSONObject("message").optString("content", "No response content");
                                callback.onSuccess(reply);
                            } else {
                                callback.onError("No choices in the response.");
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                            callback.onError("Error parsing response: " + e.getMessage());
                        }
                    } else {
                        Log.e("AiChat", "Request failed with code: " + response.code());
                        new Handler(Looper.getMainLooper()).post(() -> callback.onError("Request failed with code: " + response.code()));
                    }
                }
            }
        });
        return call;
    }

    public interface AiChatCallback {
        void onSuccess(String response);
        void onError(String error);
    }
}
