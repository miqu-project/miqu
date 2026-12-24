package com.miqu.android.thalamus.assistant.service;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;

import com.miqu.android.thalamus.ThalamusContract;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * Captures one-shot speech input using Android's SpeechRecognizer and forwards it to {@link ProcessInputService}.
 */
public class VoiceInputService extends Service {

    private SpeechRecognizer speechRecognizer;
    private PowerManager powerManager;
    private boolean interactionMode = false;
    private String questionToUser;

    @Override
    public void onCreate() {
        super.onCreate();
        powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(createRecognitionListener());
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        interactionMode = intent != null && intent.getBooleanExtra("INTERACTION_MODE", false);
        questionToUser = intent != null
                ? intent.getStringExtra(ThalamusContract.EXTRA_QUESTION_TO_USER)
                : null;
        if (speechRecognizer == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        SharedPreferences prefs = getSharedPreferences(ThalamusContract.PREFS_SETTINGS, MODE_PRIVATE);
        String lang = prefs.getString(
                ThalamusContract.KEY_VOICE_RECOGNITION_LANG,
                ThalamusContract.DEFAULT_VOICE_RECOGNITION_LANG);

        Intent recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        if (lang != null && !lang.trim().isEmpty() && !"device".equals(lang)) {
            recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang.trim());
        }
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

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private RecognitionListener createRecognitionListener() {
        return new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (isInteractive()) {
                    sendBroadcastToVoicePlate(ThalamusContract.CMD_GET_VOICE_READY, true);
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
                if (isInteractive()) {
                    sendBroadcastToVoicePlate(ThalamusContract.CMD_GET_VOICE_ERROR, true);
                }
                stopSelf();
            }

            @Override
            public void onResults(Bundle results) {
                ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()) {
                    String recognizedText = matches.get(0);
                    startProcessInput(recognizedText);
                    if (isInteractive()) {
                        sendBroadcastToVoicePlate(ThalamusContract.CMD_GET_VOICE_SUCCESS, true);
                        sendBroadcastToVoicePlate(recognizedText, false);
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
        };
    }

    private boolean isInteractive() {
        return powerManager != null && powerManager.isInteractive();
    }

    private void sendBroadcastToVoicePlate(String payload, boolean isCommand) {
        Intent broadcastIntent = new Intent(ThalamusContract.ACTION_RESPONSE_TO_ASSIST);
        if (isCommand) {
            broadcastIntent.putExtra(ThalamusContract.EXTRA_COMMAND, payload);
        } else {
            broadcastIntent.putExtra(ThalamusContract.EXTRA_VOICE_QUERY, payload);
        }
        broadcastIntent.setPackage(ThalamusContract.PACKAGE_NAME);
        sendBroadcast(broadcastIntent);
    }

    private void startProcessInput(String text) {
        Intent processIntent = new Intent(getApplicationContext(), ProcessInputService.class);
        if (!interactionMode) {
            processIntent.putExtra(
                    ThalamusContract.EXTRA_MAIN_QUERY,
                    Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        } else {
            processIntent.putExtra(ThalamusContract.EXTRA_USER_REPLY, text);
            processIntent.putExtra(ThalamusContract.EXTRA_QUESTION_TO_USER, questionToUser);
        }
        startService(processIntent);
    }
}
