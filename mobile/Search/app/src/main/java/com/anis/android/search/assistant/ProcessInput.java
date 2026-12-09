package com.anis.android.search.assistant;

import android.app.PendingIntent;
import android.app.Service;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;

import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import android.util.Log;
import android.widget.Toast;

import com.android.volley.RequestQueue;
import com.android.volley.VolleyError;
import com.android.volley.toolbox.StringRequest;
import com.android.volley.toolbox.Volley;

import com.android.volley.Request;
import com.android.volley.Response;
import com.anis.android.search.ai.AiApiClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;



public class ProcessInput extends Service {
    private static final String PREFS_NAME = "AssistantSavedData";
    private static final String KEY_REMAINING_TEXT_TO_SPEAK = "remaining_text_to_speak";
    private String outputText;
    private JSONObject queryResponse;
    private static final int SOME_THRESHOLD = 5;
    private String broadcastName = "com.anis.android.search.assistant.RESPONSE_TO_ASSIST";
    private String myPackageName ="com.anis.android.search";
    private PowerManager powerManager;

    private boolean voiceMode = false;
    private TextToSpeech textToSpeech;
    private boolean currentlySpeakingRemainingText =false;
    private int cutOffForFirstSpeak = 200;
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (intent != null) {
            Bundle extras = intent.getExtras();
            String stdout = "";
            if(extras!=null) {
                if (extras.containsKey("result")) {
                    Bundle resultBundle = extras.getBundle("result");
                    if (resultBundle != null) {
                        stdout = resultBundle.getString("stdout");
                        processOutPutText(stdout);

                    }
                }
            }

            loadQueryResponseJSON();
            //get all possible extras.
            String userReply = intent.getStringExtra("USER_REPLY");
            String questionToUser = intent.getStringExtra("QUESTION_TO_USER");
            String query = intent.getStringExtra("MAIN_QUERY");

            if(!Objects.equals(userReply, "") && userReply!=null && questionToUser != null ) {
                processCommands(userReply,questionToUser);
            }
            if(!Objects.equals(query, "") && query!=null) {
                processQuery(query);
            }
        }
        return START_NOT_STICKY;
    }

    private void processCommands(String command, String questionToUser) {
        if (questionToUser.equals("do you want me to continue")) {
            if (command.equals("yes")||command.equals("yes please")||command.equals("ok")) {
                SharedPreferences preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
                String remainedTextToSpeak = preferences.getString(KEY_REMAINING_TEXT_TO_SPEAK, "No remaining");
                currentlySpeakingRemainingText = true;
                say(remainedTextToSpeak);
            }
        }
    }


    public void processQuery(String encodedQuery) {
        byte[] decodedBytes = Base64.decode(encodedQuery, Base64.DEFAULT);
        String query = new String(decodedBytes, StandardCharsets.UTF_8);
        Log.d("ProcessInput:Query Received",query);
        try {
            if (queryResponse == null) {
                return;
            }
            if (runLaunchApp(query)) {
                return;
            }
            if(query.contains("termux")) {
                runTermux(query);
                return;
            }
            if(query.equals("clear")) {
                sendBroadcastToVoicePlate("CLEAR_CHAT","VOICE_PLATE_COMMAND");
                return;
            }
            if(query.toLowerCase().contains("dolphin")) {
                runOllama(query.toLowerCase().replace("dolphin","").trim());
                return;
            }

            if (!patternMatch(query)) {
                String closestMatch = findClosestMatch(query, queryResponse.keys());
                if (closestMatch != null) {
                    JSONArray responses = queryResponse.getJSONArray(closestMatch);
                    int randomIndex = (int) (Math.random() * responses.length());
                    String outputText = responses.getString(randomIndex);
                    processOutPutText(outputText);
                } else {

                    AiApiClient apiClient = new AiApiClient(this);
                    apiClient.askAI(query + ". Please answer briefly.", new AiApiClient.AiChatCallback() {
                        @Override
                        public void onSuccess(String response) {
                            processOutPutText("AI Assistant:\n" + response);

                        }

                        @Override
                        public void onError(String error) {
                            processOutPutText("AI Assistant:\n"  + error);
                        }
                    });
                }
            }
        } catch (JSONException e) {
            e.printStackTrace();
        }
    }

    private void runOllama(String aiQuery) {
        // Default model (if no override is specified)
        String modelName = "tinydolphin";
        String processedQuery = aiQuery; // Query without model prefix

//        Log.d("ProcessInput:RunOllamaMethod",processedQuery);
        // Check if the query starts with "@model_name"
        if (aiQuery.trim().startsWith("@")) {
            // Split into parts: [0] = model, [1] = rest of the query
            String[] parts = aiQuery.split("\\s+", 2); // Split on first whitespace
            if (parts.length > 0) {
                modelName = parts[0].substring(1); // Remove "@" prefix
                processedQuery = (parts.length > 1) ? parts[1] : ""; // Handle empty queries
            }
        }

        // Stream response with the detected model
        StringBuilder response = new StringBuilder();
        OllamaStreamer.streamResponse(
                modelName,
                processedQuery,
                new OllamaStreamer.OllamaCallback() {
                    @Override
                    public void onChunkReceived(String chunk) {
                        processOutPutText(chunk + "@stream_on");
                    }

                    @Override
                    public void onError(String error) {
                        processOutPutText("Error: " + error);
                    }

                    @Override
                    public void onDone() {
                        processOutPutText("@stream_off");
                    }
                }
        );
    }

    public boolean runLaunchApp(String arguments) {
        try {
            PackageManager packageManager = this.getPackageManager();
            List<ApplicationInfo> appsList = packageManager.getInstalledApplications(PackageManager.GET_META_DATA);
            for (ApplicationInfo appInfo : appsList) {
                CharSequence appLabel = packageManager.getApplicationLabel(appInfo);
                if (appLabel.toString().equalsIgnoreCase(arguments)) {
                    String packageName = appInfo.packageName;
                    Intent launchIntent = packageManager.getLaunchIntentForPackage(packageName);
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        this.startActivity(launchIntent);
                        return true;
                    }
                }
            }
        } catch (Exception e) {
            return false;
        }
        return false;
    }





    private void runTermux(String query) {

        //keep the .sh file in ~/search. in chatbox type: termux-test.sh-hello-how-are-you.
        String[] parts = query.trim().split("-");
        String executable = parts[1];
        String pathOfexecutable = "/data/data/com.termux/files/home/search/" + executable;
        String[] argumentToTheExecutable = Arrays.copyOfRange(parts, 2, parts.length);
        String workingDirectory =  "/data/data/com.termux/files/home/search";


        Intent resultIntent = new Intent(this,ProcessInput.class);
        PendingIntent pendingIntent = PendingIntent.getService(this,0,resultIntent,PendingIntent.FLAG_MUTABLE|PendingIntent.FLAG_ONE_SHOT);


        Intent intent = new Intent();
        intent.setClassName("com.termux", "com.termux.app.RunCommandService");
        intent.setAction("com.termux.RUN_COMMAND");
        intent.putExtra("com.termux.RUN_COMMAND_WORKDIR", workingDirectory);
        intent.putExtra("com.termux.RUN_COMMAND_PATH", pathOfexecutable);
        intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", argumentToTheExecutable);
        intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
        intent.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0");
        intent.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT",pendingIntent);
        startService(intent);
    }
    private boolean patternMatch(String query) {

        if (query.contains("voice on")) {
            outputText = "Voice mode is turned on!";
            processOutPutText(outputText);
            VoiceModePreferenceManager.setVoiceMode(getApplicationContext(), true);
            return true;
        }
        if (query.contains("voice off")) {
            outputText = "Voice mode is turned off!";
            processOutPutText(outputText);
            VoiceModePreferenceManager.setVoiceMode(getApplicationContext(), false);
            return true;
        }
        if (query.contains("car mode off")) {
            outputText = "Turning off car mode!";
            UiModeManager uiModeManager = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);

            uiModeManager.disableCarMode(UiModeManager.DISABLE_CAR_MODE_GO_HOME);
            processOutPutText(outputText);
            return true;
        }
        if (query.contains("car mode on")) {
            outputText = "Turning on car mode!";
            UiModeManager uiModeManager = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
            uiModeManager.enableCarMode(UiModeManager.ENABLE_CAR_MODE_GO_CAR_HOME);
            processOutPutText(outputText);
            return true;
        }
        if (query.contains("play")){
            String processedQuery = query.replace("play","");
            if (processedQuery.contains("video")) {
                processedQuery.replace("video","");
            }
            if (processedQuery.contains("music")) {
                processedQuery.replace("music","");
            }
            searchForVideoId(processedQuery, new VideoIdCallback() {
                @Override
                public void onVideoIdFound(String videoId) {
                    if(videoId!=null) {
                        if(query.contains("music")) {
                            playYoutubeMusic(videoId);
                        } else {
                            playInYoutube(videoId);
                        }
                    }


                }
            });

            return true;
        }

        return false;
    }

    private void playInYoutube(String videoId) {
        String youtubeLink = "https://m.youtube.com/watch?v=" + videoId;
        Log.d("Final Lin",youtubeLink);

        Intent browserIntent = new Intent(Intent.ACTION_VIEW);
        browserIntent.setData(Uri.parse(youtubeLink));
        browserIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ;
        this.startActivity(browserIntent);
        Toast.makeText(this,"Playing",Toast.LENGTH_SHORT).show();
    }

    private void playYoutubeMusic(String videoId) {
        String youtubeLink = "https://music.youtube.com/watch?v=" + videoId;
        Intent browserIntent = new Intent(Intent.ACTION_VIEW);
        browserIntent.setData(Uri.parse(youtubeLink));
        browserIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        this.startActivity(browserIntent);
    }

    private void processOutPutText(String outputText) {
        if (!powerManager.isInteractive()) {
            if(outputText.contains("@stream_off")){
              outputText = outputText.replace("@stream_off","");
            }
            if(outputText.contains("@stream_on")){
                outputText = outputText.replace("@stream_on","");
            }
            say(outputText);
        } else {
            sendBroadcastToVoicePlate(outputText,"VOICE_PLATE_RESPONSE");
            voiceMode = VoiceModePreferenceManager.getVoiceMode(this);
            voiceMode= VoiceModePreferenceManager.getVoiceMode(getApplicationContext());
            if (voiceMode) {
                Looper looper = Looper.myLooper();
                if (looper == null) {
                    looper = Looper.getMainLooper();
                }
                Handler handler = new Handler(looper);

                if(outputText.contains("@stream_off")){
                    outputText = outputText.replace("@stream_off","");
                }
                if(outputText.contains("@stream_on")){
                    outputText = outputText.replace("@stream_on","");
                }
                say(outputText);
                String finalOutputText = outputText;
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        say(finalOutputText);
                    }
                }, 1000);
            }
        }
    }


    private void sendBroadcastToVoicePlate(String text,String type) {
        Intent broadcastIntent = new Intent(broadcastName);
        if(type.equals("VOICE_PLATE_RESPONSE")) {
            broadcastIntent.putExtra("RESPONSE", text);
        }
        if (type.equals("VOICE_PLATE_COMMAND")){
            broadcastIntent.putExtra("COMMAND", text);
        }
        broadcastIntent.setPackage(myPackageName);
        sendBroadcast(broadcastIntent);
    }
    private void say(String text) {


        try {
            textToSpeech = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS) {
                        int langStatus = textToSpeech.setLanguage(Locale.getDefault());
                        if (langStatus == TextToSpeech.LANG_MISSING_DATA
                                || langStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
                        } else {
                            String part1 = "";
                            String part2 = "";

                            if(currentlySpeakingRemainingText) {
                                textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "whole_text");
                            } else {
                                if (text.length() > cutOffForFirstSpeak) {
                                    part1 = text.substring(0, cutOffForFirstSpeak);
                                    textToSpeech.speak(part1, TextToSpeech.QUEUE_FLUSH, null, "part1");
                                    part2 = text.substring(cutOffForFirstSpeak);
                                    saveToSharedPreference(KEY_REMAINING_TEXT_TO_SPEAK,part2);
                                } else {
                                    textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "whole_text");
                                }
                            }



                        }
                    } else {
                        Log.e("TextToSpeech", "Initialization failed");
                    }
                }
            });
            textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    // Optionally, handle when speaking starts
                }

                @Override
                public void onDone(String utteranceId) {
                    if (utteranceId.equals("part1")) {
                        textToSpeech.speak("Do you want to continue?",TextToSpeech.QUEUE_FLUSH, null,"user_question");
                    } else if (utteranceId.equals("whole_text")) {
                        if(textToSpeech != null) {
                            textToSpeech.stop();
                            textToSpeech.shutdown();
                        }
                    } else if (utteranceId.equals("user_question")){
                        if(textToSpeech != null) {
                            textToSpeech.stop();
                            textToSpeech.shutdown();
                        }
                        Intent getVoiceIntent = new Intent(getApplicationContext(), GetVoice.class);
                        getVoiceIntent.putExtra("INTERACTION_MODE",true);
                        getVoiceIntent.putExtra("QUESTION_TO_USER","do you want me to continue");
                        startService(getVoiceIntent);

                    }

                }

                @Override
                public void onError(String utteranceId) {
                    Log.e("TextToSpeech", "Error occurred while speaking: " + utteranceId);
                }
            });
        } catch (Exception e) {
            Log.e("TextToSpeech", "Error initializing TTS", e);
        }

    }

    private int computeLevenshteinDistance(String s1, String s2) {
        int[][] dp = new int[s1.length() + 1][s2.length() + 1];
        for (int i = 0; i <= s1.length(); i++) {
            dp[i][0] = i;
        }
        for (int j = 0; j <= s2.length(); j++) {
            dp[0][j] = j;
        }
        for (int i = 1; i <= s1.length(); i++) {
            for (int j = 1; j <= s2.length(); j++) {
                int cost = (s1.charAt(i - 1) == s2.charAt(j - 1)) ? 0 : 1;
                dp[i][j] = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
            }
        }
        return dp[s1.length()][s2.length()];
    }
    private String findClosestMatch(String query, Iterator<String> keys) {
        String closestMatch = null;
        int closestDistance = Integer.MAX_VALUE;

        while (keys.hasNext()) {
            String key = keys.next();
            int distance = computeLevenshteinDistance(query, key);
            if (distance < closestDistance) {
                closestMatch = key;
                closestDistance = distance;
            }
        }
        if (closestDistance < SOME_THRESHOLD) {
            return closestMatch;
        } else {
            return null;
        }
    }


    private void loadQueryResponseJSON() {
        try {
            InputStream is = getAssets().open("query_response.json");
            int size = is.available();
            byte[] buffer = new byte[size];
            is.read(buffer);
            is.close();
            String json = new String(buffer, StandardCharsets.UTF_8);
            queryResponse = new JSONObject(json);
        } catch (IOException | JSONException e) {
            e.printStackTrace();
            throw new RuntimeException("Error loading JSON file", e);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
        }
    }
    public interface VideoIdCallback {
        void onVideoIdFound(String videoId);
    }

    private void searchForVideoId(String query,VideoIdCallback callback ) {
        String url = "https://m.youtube.com/results?sp=mAEA&search_query=" + query;
        StringRequest stringRequest = new StringRequest(Request.Method.GET, url,
                new Response.Listener<String>() {
                    public void onResponse(String response) {
                        List<String> videoIds = extractVideoIds(response);
                        if (!videoIds.isEmpty()) {
                            String firstVideoId = videoIds.get(0);
                            if(!firstVideoId.isEmpty()) {
                                callback.onVideoIdFound(firstVideoId);
                            } else {
                                callback.onVideoIdFound(null);
                            }
                        };
                    }
                },
                new Response.ErrorListener() {
                    @Override
                    public void onErrorResponse(VolleyError error) {
                        callback.onVideoIdFound(null);
                    }
                });
        RequestQueue queue = Volley.newRequestQueue(this);
        queue.add(stringRequest);

    }

    private List<String> extractVideoIds(String response) {
        Log.d("Response", response);
        List<String> videoIds = new ArrayList<>();
        String[] parts = response.split(("/vi\\\\/"));
        for (int i = 1; i < parts.length; i++) {
            String[] subParts = parts[i].split("\\\\");
            if (subParts.length > 0) {
                videoIds.add(subParts[0]);
            }
        }
        return videoIds;
    }
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void saveToSharedPreference(String key,String value){
        SharedPreferences preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit();
        editor.putString(key, value);
        editor.apply();
    }
}