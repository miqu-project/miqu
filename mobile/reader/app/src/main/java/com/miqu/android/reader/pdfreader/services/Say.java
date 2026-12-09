package com.miqu.android.reader.pdfreader.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import androidx.core.app.NotificationCompat;

import java.util.Locale;

public class Say extends Service {
    private TextToSpeech textToSpeech;
    private static final String CHANNEL_ID = "say_service_channel";
    private static final int NOTIFICATION_ID = 1;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createNotificationChannel();

        String text = intent != null ? intent.getStringExtra("SayService") : null;


        // ✅ Use NotificationCompat for backward compatibility
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Speaking")
                .setContentText(text != null ? text : "Text-to-speech in progress")
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode)
                .setOngoing(true)
                .build();

        startForeground(NOTIFICATION_ID, notification);

        // Initialize TextToSpeech
        if (text != null) {
            textToSpeech = new TextToSpeech(getApplicationContext(), new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status != TextToSpeech.ERROR) {
                        textToSpeech.setLanguage(Locale.getDefault());
                        textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "utteranceId");
                    }
                }
            });

            textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                    // Optional: Log or update UI
                }

                @Override
                public void onDone(String utteranceId) {
                    stopForeground(true);
                    stopSelf();
                }

                @Override
                public void onError(String utteranceId) {
                    stopForeground(true);
                    stopSelf();
                }
            });
        } else {
            stopForeground(true);
            stopSelf();
        }

        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            CharSequence name = "Say Service";
            String description = "Text-to-speech service channel";
            int importance = NotificationManager.IMPORTANCE_LOW;

            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, name, importance);
            channel.setDescription(description);

            NotificationManager notificationManager = getSystemService(NotificationManager.class);
            if (notificationManager != null) {
                notificationManager.createNotificationChannel(channel);
            }
        }
    }
}
