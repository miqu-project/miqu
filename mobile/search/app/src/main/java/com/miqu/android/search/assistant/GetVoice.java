package com.miqu.android.search.assistant;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

public class GetVoice extends Service {
    private String broadcastName = "com.miqu.android.search.assistant.RESPONSE_TO_ASSIST";
    private String myPackageName ="com.miqu.android.search";
    private static final String TAG = "GetVoiceService";
    private SpeechRecognizer speechRecognizer;
    private PowerManager powerManager;
    private boolean interactionMode=false;
    private String questionToUser;

    @Override
    public void onCreate() {
        super.onCreate();
        powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (powerManager.isInteractive()) {
                    sendBroadcastToVoicePlate("GET_VOICE_READY","VOICE_PLATE_COMMAND");


                }
            }

            @Override
            public void onBeginningOfSpeech() {
            }

            @Override
            public void onRmsChanged(float rmsdB) {
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
            }

            @Override
            public void onEndOfSpeech() {
            }

            @Override
            public void onError(int error) {
                if (powerManager.isInteractive()) {
                    sendBroadcastToVoicePlate("GET_VOICE_ERROR","VOICE_PLATE_COMMAND");
                }
                stopSelf();
            }
            @Override
            public void onResults(Bundle results) {
                ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && matches.size() > 0) {
                    String recognizedText = matches.get(0);
                    startProcessInput(recognizedText);
                    if (powerManager.isInteractive()) {
                        sendBroadcastToVoicePlate("GET_VOICE_SUCCESS","VOICE_PLATE_COMMAND");
                        sendBroadcastToVoicePlate(recognizedText,"USER_VOICE_QUERY");
                    }
                }
                stopSelf();
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
            }

            @Override
            public void onEvent(int eventType, Bundle params) {
            }
        });
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        interactionMode = intent != null && intent.getBooleanExtra("INTERACTION_MODE", false);
        questionToUser = intent != null ? intent.getStringExtra("QUESTION_TO_USER") : null;
        if (speechRecognizer == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Intent recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US"); // Change language if needed
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        speechRecognizer.startListening(recognizerIntent);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (speechRecognizer != null) {
            try {
                speechRecognizer.cancel();
            } catch (Exception ignored) {
            }
            speechRecognizer.destroy();
            speechRecognizer = null;
        }
    }

    private void sendBroadcastToVoicePlate(String text,String type) {
        Intent broadcastIntent = new Intent(broadcastName);
        if (type.equals("VOICE_PLATE_COMMAND")){
            broadcastIntent.putExtra("COMMAND", text);
        }
        if(type.equals("USER_VOICE_QUERY")){
            broadcastIntent.putExtra("VOICE_QUERY", text);
        }
        broadcastIntent.setPackage(myPackageName);
        sendBroadcast(broadcastIntent);
    }


    private void startProcessInput(String text){
        Intent processIntent = new Intent(getApplicationContext(), ProcessInput.class);
        if(!interactionMode) {
            processIntent.putExtra("MAIN_QUERY", Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        }
        if (interactionMode){
            processIntent.putExtra("USER_REPLY", text);
            processIntent.putExtra("QUESTION_TO_USER",questionToUser);
        }
        startService(processIntent);
    }


    @Override
    public IBinder onBind(Intent intent) {
        // Return null since we don't need to bind to this service
        return null;
    }
}
