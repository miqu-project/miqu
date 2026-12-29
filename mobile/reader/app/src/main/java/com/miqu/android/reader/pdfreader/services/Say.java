package com.miqu.android.reader.pdfreader.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import com.miqu.android.services.client.MiquServicesClient;

/**
 * Reader Speak Aloud foreground service — delegates all TTS synthesis to Miqu Services
 * (sherpa-onnx KittenTTS micro primary, Android system TTS fallback encapsulated inside Miqu Services).
 */
public class Say extends Service {
    private static final String CHANNEL_ID = "say_service_channel";
    private static final int NOTIFICATION_ID = 1;
    private static final String REQ_ID = "reader_say_page";

    private MiquServicesClient.VoiceConnection voiceConn;
    private String pendingText;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createNotificationChannel();
        String text = intent != null ? intent.getStringExtra("SayService") : null;

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Speaking")
                .setContentText(text != null ? text : "Text-to-speech in progress")
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode)
                .setOngoing(true)
                .build();
        startForeground(NOTIFICATION_ID, notification);

        if (text == null || text.trim().isEmpty()) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }

        if (!MiquServicesClient.isInstalled(this)) {
            MiquServicesClient.toastInstallRequired(this);
            stopSelfCleanly();
            return START_NOT_STICKY;
        }

        pendingText = text;
        if (voiceConn != null) {
            voiceConn.close();
        }
        voiceConn = new MiquServicesClient.VoiceConnection(this, new MiquServicesClient.VoiceListener() {
            @Override
            public void onConnected() {
                if (pendingText != null && voiceConn != null) {
                    voiceConn.speak(REQ_ID, pendingText, "", true);
                }
            }

            @Override
            public void onServiceMissing() {
                MiquServicesClient.toastInstallRequired(Say.this);
                stopSelfCleanly();
            }

            @Override
            public void onDisconnected() {
                stopSelfCleanly();
            }

            @Override
            public void onSpeakDone(String requestId) {
                if (REQ_ID.equals(requestId)) stopSelfCleanly();
            }

            @Override
            public void onSpeakError(String requestId, String message) {
                stopSelfCleanly();
            }
        });
        voiceConn.bind();
        return START_NOT_STICKY;
    }

    private void stopSelfCleanly() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (voiceConn != null) {
            voiceConn.stopSpeaking();
            voiceConn.close();
            voiceConn = null;
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Say Service", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Text-to-speech service channel");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }
}
