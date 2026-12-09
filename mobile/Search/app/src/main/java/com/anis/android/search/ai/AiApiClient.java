package com.anis.android.search.ai;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

public class AiApiClient {

    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private static final String KEY_SELECTED_AI_PROVIDER = "selected_ai_provider";
    private static final String MISTRAL_API_URL = "https://api.mistral.ai/v1/chat/completions";
    private static final String KEY_API_KEY_MISTRAL = "api_key_mistral";
    private static final String KEY_API_KEY_CHAT_GPT = "api_key_chat_gpt";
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

    public void askAI(String prompt, AiChatCallback callback) {
        SharedPreferences settingsPreferences = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
        selectedAiProvider = settingsPreferences.getString(KEY_SELECTED_AI_PROVIDER,null);
        savedApiKeyChatGpt = settingsPreferences.getString(KEY_API_KEY_CHAT_GPT,null);
        savedApiKeyMistral = settingsPreferences.getString(KEY_API_KEY_MISTRAL, null);
        if (selectedAiProvider==null) {
            callback.onError("Select default AI response provider in settings");
            gotoAiSettings();

            return;
        }


        if(selectedAiProvider.equals("MISTRAL")) {
            preferredModelName = "mistral-large-latest";
            preferredAPiUrl = MISTRAL_API_URL;
            if (savedApiKeyMistral == null) {
                callback.onError("Mistral API key is missing.");
                return;
            }
            preferredApiKey = savedApiKeyMistral;

        } else if (selectedAiProvider.equals("CHAT_GPT")){
            preferredModelName = "gpt-3.5-turbo";
            preferredAPiUrl = OPENAI_API_URL;
            if (savedApiKeyChatGpt == null) {
                callback.onError("Chat gpt API key is missing.");
                return;
            }
            preferredApiKey = savedApiKeyChatGpt;

        }



        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build();

        // Create the JSON request body for Mistral API
        JSONObject requestBody = new JSONObject();
        try {
            JSONArray messages = new JSONArray();
            JSONObject message = new JSONObject();
            message.put("role", "user"); // Or any other required role for Mistral
            message.put("content", prompt);
            messages.put(message);



            requestBody.put("model", preferredModelName); // Update with Mistral model name
            requestBody.put("messages", messages);

        } catch (Exception e) {
            e.printStackTrace();
            callback.onError("Error creating request body: " + e.getMessage());
            return;
        }
        Request request = new Request.Builder()
                .url(preferredAPiUrl)  // Replace with actual Mistral API URL
                .addHeader("Authorization", "Bearer " + preferredApiKey)
                .post(RequestBody.create(MediaType.get("application/json"), requestBody.toString()))
                .build();
        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.e("Ai Chat", "Request failed: " + e.getMessage());
                callback.onError("Request failed: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (response.isSuccessful()) {
                    try {
                        JSONObject responseBody = new JSONObject(response.body().string());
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
        });
    }

    private void gotoAiSettings() {
        Intent settingsIntent = new Intent(context, AiSettings.class);
        context.startActivity(settingsIntent);
    }


    public interface AiChatCallback {
        void onSuccess(String response);
        void onError(String error);
    }
}
