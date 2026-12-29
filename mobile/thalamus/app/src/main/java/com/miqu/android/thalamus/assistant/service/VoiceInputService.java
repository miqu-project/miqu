package com.miqu.android.thalamus.assistant.service;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Base64;

import com.miqu.android.services.client.MiquServicesClient;
import com.miqu.android.thalamus.ThalamusContract;

import java.nio.charset.StandardCharsets;

/**
 * Captures speech input via Miqu Services (sherpa-onnx Zipformer streaming primary,
 * Android SpeechRecognizer fallback encapsulated inside Miqu Services) and forwards
 * recognized text to {@link ProcessInputService}.
 */
public class VoiceInputService extends Service {
    private static final String REQ_ID = "thalamus_stt";

    private MiquServicesClient.VoiceConnection voiceConn;
    private PowerManager powerManager;
    private boolean interactionMode = false;
    private boolean deliveredResult = false;
    private String questionToUser;
    private String targetLang;

    @Override
    public void onCreate() {
        super.onCreate();
        powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        interactionMode = intent != null && intent.getBooleanExtra("INTERACTION_MODE", false);
        questionToUser = intent != null
                ? intent.getStringExtra(ThalamusContract.EXTRA_QUESTION_TO_USER)
                : null;

        if (!MiquServicesClient.isInstalled(this)) {
            MiquServicesClient.toastInstallRequired(this);
            if (isInteractive()) {
                sendBroadcastToVoicePlate(ThalamusContract.CMD_GET_VOICE_ERROR, true);
            }
            stopSelf();
            return START_NOT_STICKY;
        }

        SharedPreferences prefs = getSharedPreferences(ThalamusContract.PREFS_SETTINGS, MODE_PRIVATE);
        String lang = prefs.getString(
                ThalamusContract.KEY_VOICE_RECOGNITION_LANG,
                ThalamusContract.DEFAULT_VOICE_RECOGNITION_LANG);
        targetLang = (lang != null && !lang.trim().isEmpty() && !"device".equals(lang)) ? lang.trim() : "";

        deliveredResult = false;
        if (voiceConn != null) {
            voiceConn.close();
        }
        voiceConn = new MiquServicesClient.VoiceConnection(this, new MiquServicesClient.VoiceListener() {
            @Override
            public void onConnected() {
                if (voiceConn != null) {
                    // Zero-overlay: capture PCM inside Thalamus's foreground UID and stream to Miqu Services.
                    voiceConn.startCapturing(REQ_ID, targetLang);
                }
            }

            @Override
            public void onServiceMissing() {
                MiquServicesClient.toastInstallRequired(VoiceInputService.this);
                if (isInteractive()) {
                    sendBroadcastToVoicePlate(ThalamusContract.CMD_GET_VOICE_ERROR, true);
                }
                stopSelf();
            }

            @Override
            public void onListenReady(String requestId) {
                if (!REQ_ID.equals(requestId)) return;
                if (isInteractive()) {
                    sendBroadcastToVoicePlate(ThalamusContract.CMD_GET_VOICE_READY, true);
                }
            }

            @Override
            public void onListenFinal(String requestId, String recognizedText) {
                if (!REQ_ID.equals(requestId)) return;
                deliveredResult = true;
                if (recognizedText != null && !recognizedText.trim().isEmpty()) {
                    startProcessInput(recognizedText);
                    if (isInteractive()) {
                        sendBroadcastToVoicePlate(ThalamusContract.CMD_GET_VOICE_SUCCESS, true);
                        sendBroadcastToVoicePlate(recognizedText, false);
                    }
                }
                stopSelf();
            }

            @Override
            public void onListenError(String requestId, String message) {
                if (!REQ_ID.equals(requestId)) return;
                deliveredResult = true;
                if (isInteractive() && message != null && !message.isEmpty()) {
                    sendBroadcastToVoicePlate(ThalamusContract.CMD_GET_VOICE_ERROR, true);
                }
                stopSelf();
            }
        });
        voiceConn.bind();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (voiceConn != null) {
            if (!deliveredResult) {
                voiceConn.cancelListening();
            }
            voiceConn.close();
            voiceConn = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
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
