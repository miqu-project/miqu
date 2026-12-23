package com.miqu.android.search.assistant;

import com.miqu.android.search.main.LocationFeatureHelper;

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

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import com.miqu.android.search.HttpClientProvider;
import com.miqu.android.search.ai.AiApiClient;
import com.miqu.android.search.textprocessors.define.DictionaryApiClient;
import com.miqu.android.search.textprocessors.translate.SimplyTranslateClient;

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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;

public class ProcessInput extends Service {
    public static final String ACTION_CANCEL_REQUEST = "com.miqu.android.search.assistant.ACTION_CANCEL_REQUEST";
    public static final String ACTION_DELIVER_FEEDBACK = "com.miqu.android.search.assistant.ACTION_DELIVER_FEEDBACK";
    private boolean awaitingExternalFeedback = false;
    private static final int WATCH_LAUNCH_NONE = 0;
    private static final int WATCH_LAUNCH_ACTIVITY = 1;
    private static final int WATCH_LAUNCH_HEADLESS = 2;
    private static final String WATCH_PACKAGE = "com.anis.android.watch";
    private static final String WATCH_ACTION_SEARCH_AND_PLAY = "com.anis.android.watch.ACTION_SEARCH_AND_PLAY";
    private static final String WATCH_SERVICE_CLASS = "com.anis.android.watch.nativeplayer.NativePlaybackService";
    private static final String WATCH_ACTION_PLAY_HEADLESS = "com.anis.android.watch.ACTION_PLAY_HEADLESS";
    private static final String WATCH_EXTRA_QUERY = "query";
    private static final String PREFS_NAME = "AssistantSavedData";
    private static final String KEY_REMAINING_TEXT_TO_SPEAK = "remaining_text_to_speak";
    private String outputText;
    private JSONObject queryResponse;
    private static final int SOME_THRESHOLD = 5;
    private String broadcastName = "com.miqu.android.search.assistant.RESPONSE_TO_ASSIST";
    private String myPackageName ="com.miqu.android.search";
    private PowerManager powerManager;

    private boolean voiceMode = false;
    private TextToSpeech textToSpeech;
    private boolean currentlySpeakingRemainingText =false;
    private int cutOffForFirstSpeak = 200;
    private Call activeCall;
    private volatile long activeRequestToken = 0L;

    private void cancelActiveCall() {
        activeRequestToken++;
        if (activeCall != null) {
            activeCall.cancel();
            activeCall = null;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (intent != null) {
            if (ACTION_CANCEL_REQUEST.equals(intent.getAction())) {
                cancelActiveCall();
                if (textToSpeech != null) {
                    try {
                        textToSpeech.stop();
                    } catch (Exception ignored) {
                    }
                }
                sendBroadcastToVoicePlate("REQUEST_CANCELLED", "VOICE_PLATE_COMMAND");
                return START_NOT_STICKY;
            }
            if (ACTION_DELIVER_FEEDBACK.equals(intent.getAction())) {
                awaitingExternalFeedback = false;
                String source = intent.getStringExtra(EcosystemFeedbackReceiver.EXTRA_SOURCE);
                String message = intent.getStringExtra(EcosystemFeedbackReceiver.EXTRA_MESSAGE);
                boolean closeAssistant = intent.getBooleanExtra(EcosystemFeedbackReceiver.EXTRA_CLOSE_ASSISTANT, false);
                if (message != null && !message.trim().isEmpty()) {
                    processOutPutText(EcosystemFeedbackReceiver.formatFeedbackMessage(source, message));
                }
                if (closeAssistant) {
                    sendBroadcastToVoicePlate("CLOSE_VOICE_PLATE", "VOICE_PLATE_COMMAND");
                }
                return START_NOT_STICKY;
            }
            Bundle extras = intent.getExtras();
            if (extras != null && extras.containsKey("result")) {
                Bundle resultBundle = extras.getBundle("result");
                if (resultBundle != null) {
                    String stdout = resultBundle.getString("stdout");
                    String stderr = resultBundle.getString("stderr");
                    if (stdout != null && !stdout.trim().isEmpty()) {
                        processOutPutText(stdout);
                    } else if (stderr != null && !stderr.trim().isEmpty()) {
                        processOutPutText(stderr);
                    } else {
                        processOutPutText("Termux command finished with no output.");
                    }
                }
            }

            loadQueryResponseJSON();
            //get all possible extras.
            String userReply = intent.getStringExtra("USER_REPLY");
            String questionToUser = intent.getStringExtra("QUESTION_TO_USER");
            String query = intent.getStringExtra("MAIN_QUERY");

            if (!Objects.equals(userReply, "") && userReply != null && questionToUser != null) {
                processCommands(userReply, questionToUser);
            }
            if (!Objects.equals(query, "") && query != null) {
                processQuery(query);
            }
        }
        return START_NOT_STICKY;
    }

    private void processCommands(String command, String questionToUser) {
        if ("do you want me to continue".equals(questionToUser)) {
            String normalized = command.toLowerCase(Locale.ROOT).trim();
            if (normalized.equals("yes") || normalized.equals("yes please") || normalized.equals("ok")) {
                SharedPreferences preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
                String remainedTextToSpeak = preferences.getString(KEY_REMAINING_TEXT_TO_SPEAK, "No remaining");
                currentlySpeakingRemainingText = true;
                say(remainedTextToSpeak);
            }
        }
    }


    public void processQuery(String encodedQuery) {
        cancelActiveCall();
        final long requestToken = activeRequestToken;
        byte[] decodedBytes = Base64.decode(encodedQuery, Base64.DEFAULT);
        String query = new String(decodedBytes, StandardCharsets.UTF_8).trim();
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        currentlySpeakingRemainingText = false;
        awaitingExternalFeedback = false;
        Log.d("ProcessInput:Query Received", query);
        try {
            if (queryResponse == null) {
                sendBroadcastToVoicePlate("REQUEST_COMPLETED", "VOICE_PLATE_COMMAND");
                return;
            }
            if (runLaunchApp(query)) {
                if (!awaitingExternalFeedback) {
                    sendBroadcastToVoicePlate("REQUEST_COMPLETED", "VOICE_PLATE_COMMAND");
                }
                return;
            }
            if (lowerQuery.contains("termux")) {
                runTermux(query);
                return;
            }
            if (lowerQuery.equals("clear")) {
                sendBroadcastToVoicePlate("CLEAR_CHAT", "VOICE_PLATE_COMMAND");
                return;
            }
            if (lowerQuery.contains("dolphin")) {
                String ollamaQuery = query.replaceAll("(?i)dolphin", "").trim();
                runOllama(ollamaQuery, requestToken);
                return;
            }

            if (!patternMatch(query)) {
                String closestMatch = findClosestMatch(lowerQuery, queryResponse.keys());
                if (closestMatch != null) {
                    JSONArray responses = queryResponse.getJSONArray(closestMatch);
                    int randomIndex = (int) (Math.random() * responses.length());
                    String outputText = responses.getString(randomIndex);
                    processOutPutText(outputText);
                } else {

                    AiApiClient apiClient = new AiApiClient(this);
                    activeCall = apiClient.askAI(query + ". Please answer briefly.", new AiApiClient.AiChatCallback() {
                        @Override
                        public void onSuccess(String response) {
                            if (requestToken != activeRequestToken) {
                                return;
                            }
                            activeCall = null;
                            processOutPutText("AI Assistant:\n" + response);

                        }

                        @Override
                        public void onError(String error) {
                            if (requestToken != activeRequestToken) {
                                return;
                            }
                            activeCall = null;
                            processOutPutText("AI Assistant:\n"  + error);
                        }
                    });
                }
            }
        } catch (JSONException e) {
            e.printStackTrace();
            sendBroadcastToVoicePlate("REQUEST_COMPLETED", "VOICE_PLATE_COMMAND");
        }
    }

    private void runOllama(String aiQuery, long requestToken) {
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
        activeCall = OllamaStreamer.streamResponse(
                modelName,
                processedQuery,
                new OllamaStreamer.OllamaCallback() {
                    @Override
                    public void onChunkReceived(String chunk) {
                        if (requestToken != activeRequestToken) {
                            return;
                        }
                        if (chunk != null) {
                            if (response.length() > 0) {
                                response.append(" ");
                            }
                            response.append(chunk.trim());
                            if (powerManager != null && powerManager.isInteractive()) {
                                sendBroadcastToVoicePlate(chunk + "@stream_on", "VOICE_PLATE_RESPONSE");
                            }
                        }
                    }

                    @Override
                    public void onError(String error) {
                        if (requestToken != activeRequestToken) {
                            return;
                        }
                        activeCall = null;
                        processOutPutText("Error: " + error);
                    }

                    @Override
                    public void onDone() {
                        if (requestToken != activeRequestToken) {
                            return;
                        }
                        activeCall = null;
                        if (powerManager != null && powerManager.isInteractive()) {
                            sendBroadcastToVoicePlate("@stream_off", "VOICE_PLATE_RESPONSE");
                        }
                        String fullResponse = response.toString().trim();
                        if (!fullResponse.isEmpty() && ((powerManager != null && !powerManager.isInteractive())
                                || VoiceModePreferenceManager.getVoiceMode(getApplicationContext()))) {
                            say(fullResponse);
                        }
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
        if (parts.length < 2 || parts[1].trim().isEmpty()) {
            processOutPutText("Termux format: termux-<script>-<arg1>-...");
            return;
        }
        String executable = parts[1].trim();
        String pathOfexecutable = "/data/data/com.termux/files/home/search/" + executable;
        String[] argumentToTheExecutable = Arrays.copyOfRange(parts, 2, parts.length);
        String workingDirectory = "/data/data/com.termux/files/home/search";


        Intent resultIntent = new Intent(this, ProcessInput.class);
        PendingIntent pendingIntent = PendingIntent.getService(this, 0, resultIntent, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT);


        Intent intent = new Intent();
        intent.setClassName("com.termux", "com.termux.app.RunCommandService");
        intent.setAction("com.termux.RUN_COMMAND");
        intent.putExtra("com.termux.RUN_COMMAND_WORKDIR", workingDirectory);
        intent.putExtra("com.termux.RUN_COMMAND_PATH", pathOfexecutable);
        intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", argumentToTheExecutable);
        intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
        intent.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0");
        intent.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pendingIntent);
        try {
            startService(intent);
        } catch (Exception e) {
            Log.e("ProcessInput", "Failed to start Termux command", e);
            processOutPutText("Unable to run Termux command: " + e.getMessage());
        }
    }

    private boolean patternMatch(String query) {
        String lowerQuery = query.toLowerCase(Locale.ROOT).trim();

        if (lowerQuery.contains("sunrise") || lowerQuery.contains("sunset")) {
            boolean wantSunrise = lowerQuery.contains("sunrise");
            boolean wantSunset = lowerQuery.contains("sunset");
            String sunResult = LocationFeatureHelper.formatSunQueryResponse(
                    getApplicationContext(), wantSunrise, wantSunset);
            outputText = sunResult != null
                    ? sunResult
                    : "Location is not configured. Please set latitude and longitude or enable GPS in Settings under Location relevant features.";
            processOutPutText(outputText);
            return true;
        }
        if (lowerQuery.contains("voice on")) {
            VoiceModePreferenceManager.setVoiceMode(getApplicationContext(), true);
            outputText = "Voice mode is turned on!";
            processOutPutText(outputText);
            return true;
        }
        if (lowerQuery.contains("voice off")) {
            outputText = "Voice mode is turned off!";
            processOutPutText(outputText);
            VoiceModePreferenceManager.setVoiceMode(getApplicationContext(), false);
            return true;
        }
        if (lowerQuery.contains("car mode off")) {
            outputText = "Turning off car mode!";
            UiModeManager uiModeManager = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
            if (uiModeManager != null) {
                uiModeManager.disableCarMode(UiModeManager.DISABLE_CAR_MODE_GO_HOME);
            }
            processOutPutText(outputText);
            return true;
        }
        if (lowerQuery.contains("car mode on")) {
            outputText = "Turning on car mode!";
            UiModeManager uiModeManager = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
            if (uiModeManager != null) {
                uiModeManager.enableCarMode(UiModeManager.ENABLE_CAR_MODE_GO_CAR_HOME);
            }
            processOutPutText(outputText);
            return true;
        }
        if (lowerQuery.contains("play")) {
            final boolean isMusic = lowerQuery.contains("music");
            final String processedQuery = query
                    .replaceAll("(?i)\\bplay\\b", "")
                    .replaceAll("(?i)\\bvideo\\b", "")
                    .replaceAll("(?i)\\bmusic\\b", "")
                    .trim();
            if (processedQuery.isEmpty()) {
                processOutPutText("Please specify what to play.");
                return true;
            }
            int launchMode = tryLaunchWatchApp(processedQuery);
            if (launchMode == WATCH_LAUNCH_HEADLESS) {
                // Keep Assistant open and loading until Watch sends real feedback ("Playing..." or error).
                awaitingExternalFeedback = true;
                processOutPutText("Asking Watch to play \"" + processedQuery + "\"...", true);
                return true;
            } else if (launchMode == WATCH_LAUNCH_ACTIVITY) {
                sendBroadcastToVoicePlate("CLOSE_VOICE_PLATE", "VOICE_PLATE_COMMAND");
                return true;
            }
            searchForVideoId(processedQuery, new VideoIdCallback() {
                @Override
                public void onVideoIdFound(String videoId) {
                    if (videoId != null) {
                        if (isMusic) {
                            playYoutubeMusic(videoId);
                        } else {
                            playInYoutube(videoId);
                        }
                    } else {
                        processOutPutText("Could not find a video for " + processedQuery);
                    }
                }
            });

            return true;
        }

        Matcher callMatcher = Pattern.compile("(?i)^(?:please\\s+)?(?:make\\s+a\\s+)?call(?:\\s+to)?\\s+(.+)$")
                .matcher(query.trim());
        if (callMatcher.matches()) {
            AssistantActionHelper.handleCall(getApplicationContext(), callMatcher.group(1), createActionCallback());
            return true;
        }

        Matcher whatsappMatcher = Pattern.compile(
                        "(?i)^(?:send\\s+(?:a\\s+)?)?whatsapp\\s+(?:message\\s+)?to\\s+(.+?)\\s+saying\\s+(.+)$")
                .matcher(query.trim());
        if (!whatsappMatcher.matches()) {
            whatsappMatcher = Pattern.compile(
                            "(?i)^message\\s+(.+?)\\s+on\\s+whatsapp\\s+saying\\s+(.+)$")
                    .matcher(query.trim());
        }
        if (whatsappMatcher.matches()) {
            AssistantActionHelper.handleWhatsApp(
                    getApplicationContext(),
                    whatsappMatcher.group(1),
                    whatsappMatcher.group(2),
                    createActionCallback());
            return true;
        }

        Matcher torchMatcher = Pattern.compile(
                        "(?i)^(?:turn\\s+)?(?:(on|off)\\s+(?:the\\s+)?(?:flashlight|torch)|(?:the\\s+)?(?:flashlight|torch)\\s+(on|off))$")
                .matcher(query.trim());
        if (torchMatcher.matches()) {
            String state = torchMatcher.group(1) != null ? torchMatcher.group(1) : torchMatcher.group(2);
            boolean enable = "on".equalsIgnoreCase(state);
            AssistantActionHelper.setTorch(getApplicationContext(), enable, createActionCallback());
            return true;
        }

        Matcher defineMatcher = Pattern.compile(
                        "(?i)^(?:what\\s+is\\s+the\\s+meaning\\s+of|meaning\\s+of|define)\\s+([\\w-]+)\\??$")
                .matcher(query.trim());
        if (defineMatcher.matches()) {
            String word = defineMatcher.group(1);
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
            boolean showPhonetics = prefs.getBoolean("define_show_phonetics", true);
            boolean showExamples = prefs.getBoolean("define_show_examples", true);
            boolean showSynonyms = prefs.getBoolean("define_show_synonyms", true);
            new DictionaryApiClient().fetchFullData(
                    word, showPhonetics, showExamples, showSynonyms, createDictionaryCallback());
            return true;
        }

        Matcher synonymMatcher = Pattern.compile("(?i)^synonyms?\\s+(?:of|for)\\s+([\\w-]+)\\??$")
                .matcher(query.trim());
        if (synonymMatcher.matches()) {
            String word = synonymMatcher.group(1);
            new DictionaryApiClient().fetchSynonyms(word, createDictionaryCallback());
            return true;
        }

        Matcher translateMatcher = Pattern.compile(
                        "(?is)^translate\\s+(.+?)(?:\\s+to\\s+([a-z]{2}))?$")
                .matcher(query.trim());
        if (translateMatcher.matches()) {
            String textToTranslate = translateMatcher.group(1) != null ? translateMatcher.group(1).trim() : "";
            String explicitLang = translateMatcher.group(2);
            SharedPreferences prefs = getSharedPreferences("SettingsPrefs", MODE_PRIVATE);
            String targetLang = (explicitLang != null && !explicitLang.isEmpty())
                    ? explicitLang.toLowerCase(Locale.ROOT)
                    : prefs.getString("saved_translate_target_lang_code", "as");
            String engine = prefs.getString("saved_translation_engine", "google");
            new SimplyTranslateClient().translateText(
                    textToTranslate,
                    "auto",
                    targetLang,
                    engine,
                    new SimplyTranslateClient.TranslateCallback() {
                        @Override
                        public void onSuccess(String translatedText) {
                            processOutPutText(translatedText);
                        }

                        @Override
                        public void onError(String message) {
                            processOutPutText(message);
                        }
                    });
            return true;
        }

        return false;
    }

    private AssistantActionHelper.ActionCallback createActionCallback() {
        return new AssistantActionHelper.ActionCallback() {
            @Override
            public void onLaunched(String feedback) {
                sendBroadcastToVoicePlate("CLOSE_VOICE_PLATE", "VOICE_PLATE_COMMAND");
                processOutPutText(feedback);
            }

            @Override
            public void onMessage(String message) {
                processOutPutText(message);
            }
        };
    }

    private DictionaryApiClient.DictionaryApiCallback createDictionaryCallback() {
        return new DictionaryApiClient.DictionaryApiCallback() {
            @Override
            public void onSuccess(String result) {
                processOutPutText(result);
            }

            @Override
            public void onFailure(String errorMessage) {
                processOutPutText(errorMessage);
            }
        };
    }

    private int tryLaunchWatchApp(String query) {
        // 1. Prefer covert headless playback via Watch's foreground MediaSessionService (no UI needed).
        Intent serviceIntent = new Intent(WATCH_ACTION_PLAY_HEADLESS);
        serviceIntent.setClassName(WATCH_PACKAGE, WATCH_SERVICE_CLASS);
        serviceIntent.putExtra(WATCH_EXTRA_QUERY, query);
        if (getPackageManager().resolveService(serviceIntent, 0) != null) {
            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent);
                } else {
                    startService(serviceIntent);
                }
                return WATCH_LAUNCH_HEADLESS;
            } catch (Exception e) {
                Log.w("ProcessInput", "Headless Watch service failed, falling back to activity", e);
            }
        }
        // 2. Fall back to Watch's MainActivity intent if headless service is unavailable or blocked.
        Intent watchIntent = new Intent(WATCH_ACTION_SEARCH_AND_PLAY);
        watchIntent.setPackage(WATCH_PACKAGE);
        watchIntent.putExtra(WATCH_EXTRA_QUERY, query);
        watchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (watchIntent.resolveActivity(getPackageManager()) != null) {
            try {
                startActivity(watchIntent);
                return WATCH_LAUNCH_ACTIVITY;
            } catch (Exception e) {
                Log.w("ProcessInput", "Failed to launch Watch app, falling back", e);
            }
        }
        return WATCH_LAUNCH_NONE;
    }

    private void playInYoutube(String videoId) {
        String youtubeLink = "https://m.youtube.com/watch?v=" + videoId;
        Log.d("Final Lin",youtubeLink);

        Intent browserIntent = new Intent(Intent.ACTION_VIEW);
        browserIntent.setData(Uri.parse(youtubeLink));
        browserIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ;
        this.startActivity(browserIntent);
        Toast.makeText(this,"Playing",Toast.LENGTH_SHORT).show();
        sendBroadcastToVoicePlate("CLOSE_VOICE_PLATE", "VOICE_PLATE_COMMAND");
    }

    private void playYoutubeMusic(String videoId) {
        String youtubeLink = "https://music.youtube.com/watch?v=" + videoId;
        Intent browserIntent = new Intent(Intent.ACTION_VIEW);
        browserIntent.setData(Uri.parse(youtubeLink));
        browserIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        this.startActivity(browserIntent);
        sendBroadcastToVoicePlate("CLOSE_VOICE_PLATE", "VOICE_PLATE_COMMAND");
    }

    private void processOutPutText(String outputText) {
        processOutPutText(outputText, false);
    }

    private void processOutPutText(String outputText, boolean keepLoading) {
        if (outputText == null) {
            return;
        }
        if (powerManager != null && !powerManager.isInteractive()) {
            String cleanText = outputText.replace("@stream_off", "").replace("@stream_on", "");
            say(cleanText);
        } else {
            sendBroadcastToVoicePlate(outputText, "VOICE_PLATE_RESPONSE", keepLoading);
            voiceMode = VoiceModePreferenceManager.getVoiceMode(getApplicationContext());
            if (voiceMode) {
                String cleanText = outputText.replace("@stream_off", "").replace("@stream_on", "");
                say(cleanText);
            }
        }
    }


    private void sendBroadcastToVoicePlate(String text, String type) {
        sendBroadcastToVoicePlate(text, type, false);
    }

    private void sendBroadcastToVoicePlate(String text, String type, boolean keepLoading) {
        Intent broadcastIntent = new Intent(broadcastName);
        if (type.equals("VOICE_PLATE_RESPONSE")) {
            broadcastIntent.putExtra("RESPONSE", text);
            if (keepLoading) {
                broadcastIntent.putExtra("KEEP_LOADING", true);
            }
        }
        if (type.equals("VOICE_PLATE_COMMAND")) {
            broadcastIntent.putExtra("COMMAND", text);
        }
        broadcastIntent.setPackage(myPackageName);
        sendBroadcast(broadcastIntent);
    }
    private void say(String text) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                if (textToSpeech != null) {
                    textToSpeech.stop();
                    textToSpeech.shutdown();
                    textToSpeech = null;
                }
                textToSpeech = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                    @Override
                    public void onInit(int status) {
                        if (status == TextToSpeech.SUCCESS && textToSpeech != null) {
                            int langStatus = textToSpeech.setLanguage(Locale.getDefault());
                            if (langStatus != TextToSpeech.LANG_MISSING_DATA
                                    && langStatus != TextToSpeech.LANG_NOT_SUPPORTED) {
                                if (currentlySpeakingRemainingText) {
                                    currentlySpeakingRemainingText = false;
                                    textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "whole_text");
                                } else if (text.length() > cutOffForFirstSpeak) {
                                    String part1 = text.substring(0, cutOffForFirstSpeak);
                                    String part2 = text.substring(cutOffForFirstSpeak);
                                    saveToSharedPreference(KEY_REMAINING_TEXT_TO_SPEAK, part2);
                                    textToSpeech.speak(part1, TextToSpeech.QUEUE_FLUSH, null, "part1");
                                } else {
                                    textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "whole_text");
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
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        if ("part1".equals(utteranceId)) {
                            if (textToSpeech != null) {
                                textToSpeech.speak("Do you want to continue?", TextToSpeech.QUEUE_FLUSH, null, "user_question");
                            }
                        } else if ("whole_text".equals(utteranceId)) {
                            if (textToSpeech != null) {
                                textToSpeech.stop();
                                textToSpeech.shutdown();
                                textToSpeech = null;
                            }
                        } else if ("user_question".equals(utteranceId)) {
                            if (textToSpeech != null) {
                                textToSpeech.stop();
                                textToSpeech.shutdown();
                                textToSpeech = null;
                            }
                            try {
                                Intent getVoiceIntent = new Intent(getApplicationContext(), GetVoice.class);
                                getVoiceIntent.putExtra("INTERACTION_MODE", true);
                                getVoiceIntent.putExtra("QUESTION_TO_USER", "do you want me to continue");
                                startService(getVoiceIntent);
                            } catch (IllegalStateException e) {
                                Log.e("ProcessInput", "Unable to start GetVoice for continuation", e);
                            }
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
        });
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
        cancelActiveCall();
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
        }
    }
    public interface VideoIdCallback {
        void onVideoIdFound(String videoId);
    }

    private void searchForVideoId(String query, VideoIdCallback callback) {
        String url = "https://m.youtube.com/results?sp=mAEA&search_query=" + Uri.encode(query);
        okhttp3.Request request = new okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build();
        HttpClientProvider.getClient().newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(@NonNull okhttp3.Call call, @NonNull java.io.IOException e) {
                new Handler(Looper.getMainLooper()).post(() -> callback.onVideoIdFound(null));
            }

            @Override
            public void onResponse(@NonNull okhttp3.Call call, @NonNull okhttp3.Response response) {
                String videoId = null;
                try (okhttp3.ResponseBody body = response.body()) {
                    if (response.isSuccessful() && body != null) {
                        List<String> videoIds = extractVideoIds(body.string());
                        if (!videoIds.isEmpty() && !videoIds.get(0).isEmpty()) {
                            videoId = videoIds.get(0);
                        }
                    }
                } catch (Exception ignored) {
                }
                final String foundId = videoId;
                new Handler(Looper.getMainLooper()).post(() -> callback.onVideoIdFound(foundId));
            }
        });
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