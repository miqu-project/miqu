package com.miqu.android.recitation.audio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.IBinder;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.miqu.android.recitation.R;
import com.miqu.android.recitation.data.ReciterCatalogRepository;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.ui.reader.ReaderActivity;
import com.miqu.android.recitation.util.QuranAudioPlayer;

public class PlaybackService extends Service {

    public static final String ACTION_PLAY_SURAH = "com.miqu.android.recitation.action.PLAY_SURAH";
    public static final String ACTION_PLAY_SINGLE = "com.miqu.android.recitation.action.PLAY_SINGLE";
    public static final String ACTION_PAUSE = "com.miqu.android.recitation.action.PAUSE";
    public static final String ACTION_RESUME = "com.miqu.android.recitation.action.RESUME";
    public static final String ACTION_NEXT = "com.miqu.android.recitation.action.NEXT";
    public static final String ACTION_PREV = "com.miqu.android.recitation.action.PREV";
    public static final String ACTION_STOP = "com.miqu.android.recitation.action.STOP";
    public static final String ACTION_STATE_CHANGED = "com.miqu.android.recitation.action.STATE_CHANGED";

    public static final String EXTRA_SURAH_ID = "surah_id";
    public static final String EXTRA_VERSE_NUMBER = "verse_number";
    public static final String EXTRA_SURAH_NAME = "surah_name";
    public static final String EXTRA_IS_PLAYING = "is_playing";
    public static final String EXTRA_IS_BUFFERING = "is_buffering";
    public static final String EXTRA_IS_TRANSLATION = "is_translation";
    public static final String EXTRA_ERROR = "error";

    private static final String CHANNEL_ID = "recitation_playback_channel";
    private static final int NOTIFICATION_ID = 4101;

    public static volatile boolean sIsPlaying = false;
    public static volatile boolean sIsBuffering = false;
    public static volatile int sSurahId = -1;
    public static volatile int sVerseNumber = -1;
    public static volatile String sSurahName = "";
    public static volatile boolean sIsTranslation = false;

    private UserSettings userSettings;
    private SurahRepository surahRepo;
    private QuranAudioPlayer audioPlayer;
    private MediaSessionCompat mediaSession;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private boolean continuousRequested = false;
    private boolean isForeground = false;
    private boolean resumeOnAudioFocusGain = false;
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean notifyPending = false;
    private final Runnable notifyRunnable = () -> {
        notifyPending = false;
        updateMediaSessionState();
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && isForeground && (sIsPlaying || sIsBuffering || sVerseNumber > 0)) {
            nm.notify(NOTIFICATION_ID, buildNotification(sIsPlaying));
        }

        Intent intent = new Intent(ACTION_STATE_CHANGED);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_SURAH_ID, sSurahId);
        intent.putExtra(EXTRA_VERSE_NUMBER, sVerseNumber);
        intent.putExtra(EXTRA_SURAH_NAME, sSurahName);
        intent.putExtra(EXTRA_IS_PLAYING, sIsPlaying);
        intent.putExtra(EXTRA_IS_BUFFERING, sIsBuffering);
        intent.putExtra(EXTRA_IS_TRANSLATION, sIsTranslation);
        sendBroadcast(intent);
    };

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        userSettings = new UserSettings(this);
        surahRepo = new SurahRepository(this);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        createNotificationChannel();
        initMediaSession();
        initAudioPlayer();
    }

    private void initMediaSession() {
        mediaSession = new MediaSessionCompat(this, "RecitationMediaSession");
        mediaSession.setCallback(new MediaSessionCompat.Callback() {
            @Override
            public void onPlay() {
                handleResume();
            }

            @Override
            public void onPause() {
                handlePause();
            }

            @Override
            public void onSkipToNext() {
                audioPlayer.nextVerse();
            }

            @Override
            public void onSkipToPrevious() {
                audioPlayer.previousVerse();
            }

            @Override
            public void onStop() {
                handleStop();
            }
        });
        mediaSession.setActive(true);
    }

    private void initAudioPlayer() {
        audioPlayer = new QuranAudioPlayer(getApplicationContext(), userSettings);
        audioPlayer.onVerseStarted = verseNumber -> {
            sSurahId = audioPlayer.getCurrentSurah();
            sVerseNumber = verseNumber;
            Surah s = surahRepo.getSurahById(sSurahId);
            if (s != null) sSurahName = s.transliteration;
            userSettings.setLastPlayed(sSurahId, sVerseNumber, sSurahName);
            updateNotificationAndBroadcast();
        };
        audioPlayer.onSegmentChanged = isTranslation -> {
            sIsTranslation = isTranslation;
            updateNotificationAndBroadcast();
        };
        audioPlayer.onStateChanged = (isPlaying, isBuffering) -> {
            sIsPlaying = isPlaying;
            sIsBuffering = isBuffering;
            updateNotificationAndBroadcast();
        };
        audioPlayer.onPlaybackCompleted = () -> {
            if (continuousRequested && userSettings.isAutoplayNextSurah() && sSurahId > 0 && sSurahId < 114) {
                int nextSurah = sSurahId + 1;
                Surah s = surahRepo.getSurahById(nextSurah);
                sSurahId = nextSurah;
                sVerseNumber = 1;
                sSurahName = s != null ? s.transliteration : ("Surah " + nextSurah);
                audioPlayer.playFullSurah(nextSurah, 1);
            } else {
                handleStop();
            }
        };
        audioPlayer.onError = msg -> {
            cancelPendingNotificationUpdate();
            sIsPlaying = false;
            sIsBuffering = false;
            Intent intent = new Intent(ACTION_STATE_CHANGED);
            intent.setPackage(getPackageName());
            intent.putExtra(EXTRA_SURAH_ID, sSurahId);
            intent.putExtra(EXTRA_VERSE_NUMBER, sVerseNumber);
            intent.putExtra(EXTRA_SURAH_NAME, sSurahName);
            intent.putExtra(EXTRA_IS_PLAYING, false);
            intent.putExtra(EXTRA_IS_BUFFERING, false);
            intent.putExtra(EXTRA_ERROR, msg);
            sendBroadcast(intent);
            stopForeground(STOP_FOREGROUND_REMOVE);
            isForeground = false;
        };
    }

    private void ensureForeground(boolean isPlaying) {
        if (!isForeground) {
            startForeground(NOTIFICATION_ID, buildNotification(isPlaying));
            isForeground = true;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        String action = intent.getAction();
        switch (action) {
            case ACTION_PLAY_SURAH: {
                int surah = intent.getIntExtra(EXTRA_SURAH_ID, 1);
                int verse = intent.getIntExtra(EXTRA_VERSE_NUMBER, 1);
                String name = intent.getStringExtra(EXTRA_SURAH_NAME);
                continuousRequested = true;
                startPlay(surah, verse, name, true);
                break;
            }
            case ACTION_PLAY_SINGLE: {
                int surah = intent.getIntExtra(EXTRA_SURAH_ID, 1);
                int verse = intent.getIntExtra(EXTRA_VERSE_NUMBER, 1);
                String name = intent.getStringExtra(EXTRA_SURAH_NAME);
                continuousRequested = false;
                startPlay(surah, verse, name, false);
                break;
            }
            case ACTION_PAUSE:
                if (!isForeground && sVerseNumber <= 0) {
                    ensureForeground(false);
                    handleStop();
                } else {
                    ensureForeground(false);
                    handlePause();
                }
                break;
            case ACTION_RESUME:
                if (sSurahId <= 0 && intent.getIntExtra(EXTRA_SURAH_ID, -1) > 0) {
                    int surah = intent.getIntExtra(EXTRA_SURAH_ID, 1);
                    int verse = Math.max(1, intent.getIntExtra(EXTRA_VERSE_NUMBER, 1));
                    String name = intent.getStringExtra(EXTRA_SURAH_NAME);
                    continuousRequested = true;
                    startPlay(surah, verse, name, true);
                } else {
                    ensureForeground(true);
                    handleResume();
                }
                break;
            case ACTION_NEXT:
                if (sSurahId <= 0 && intent.getIntExtra(EXTRA_SURAH_ID, -1) > 0) {
                    int surah = intent.getIntExtra(EXTRA_SURAH_ID, 1);
                    int verse = Math.max(1, intent.getIntExtra(EXTRA_VERSE_NUMBER, 1));
                    String name = intent.getStringExtra(EXTRA_SURAH_NAME);
                    continuousRequested = true;
                    startPlay(surah, verse, name, true);
                } else {
                    ensureForeground(true);
                    if (requestAudioFocus()) audioPlayer.nextVerse();
                }
                break;
            case ACTION_PREV:
                if (sSurahId <= 0 && intent.getIntExtra(EXTRA_SURAH_ID, -1) > 0) {
                    int surah = intent.getIntExtra(EXTRA_SURAH_ID, 1);
                    int verse = Math.max(1, intent.getIntExtra(EXTRA_VERSE_NUMBER, 1));
                    String name = intent.getStringExtra(EXTRA_SURAH_NAME);
                    continuousRequested = true;
                    startPlay(surah, verse, name, true);
                } else {
                    ensureForeground(true);
                    if (requestAudioFocus()) audioPlayer.previousVerse();
                }
                break;
            case ACTION_STOP:
                ensureForeground(false);
                handleStop();
                break;
        }
        return START_NOT_STICKY;
    }

    private void startPlay(int surah, int verse, String name, boolean fullSurah) {
        resumeOnAudioFocusGain = false;
        if (!requestAudioFocus()) {
            ensureForeground(false);
            handleStop();
            return;
        }
        sSurahId = surah;
        sVerseNumber = verse;
        sIsPlaying = false;
        sIsBuffering = true;
        if (name != null && !name.isEmpty()) {
            sSurahName = name;
        } else {
            Surah s = surahRepo.getSurahById(surah);
            sSurahName = s != null ? s.transliteration : ("Surah " + surah);
        }
        startForeground(NOTIFICATION_ID, buildNotification(true));
        isForeground = true;
        if (fullSurah) {
            audioPlayer.playFullSurah(surah, verse);
        } else {
            audioPlayer.playSingleVerse(surah, verse);
        }
    }

    private void handlePause() {
        resumeOnAudioFocusGain = false;
        pausePlaybackOnly();
    }

    private void pausePlaybackOnly() {
        audioPlayer.pause();
        sIsPlaying = false;
        sIsBuffering = false;
        updateNotificationAndBroadcast();
    }

    private void handleResume() {
        resumeOnAudioFocusGain = false;
        if (!requestAudioFocus()) return;
        audioPlayer.resume();
    }

    private void handleStop() {
        resumeOnAudioFocusGain = false;
        cancelPendingNotificationUpdate();
        continuousRequested = false;
        audioPlayer.stop();
        abandonAudioFocus();
        sIsPlaying = false;
        sIsBuffering = false;
        sVerseNumber = -1;
        Intent intent = new Intent(ACTION_STATE_CHANGED);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_SURAH_ID, sSurahId);
        intent.putExtra(EXTRA_VERSE_NUMBER, -1);
        intent.putExtra(EXTRA_SURAH_NAME, sSurahName);
        intent.putExtra(EXTRA_IS_PLAYING, false);
        intent.putExtra(EXTRA_IS_BUFFERING, false);
        sendBroadcast(intent);
        stopForeground(STOP_FOREGROUND_REMOVE);
        isForeground = false;
        stopSelf();
    }

    private boolean requestAudioFocus() {
        if (audioManager == null) return true;
        if (audioFocusRequest == null) {
            audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setOnAudioFocusChangeListener(focusChange -> {
                        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                            resumeOnAudioFocusGain = false;
                            pausePlaybackOnly();
                        } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                            if (sIsPlaying || sIsBuffering) {
                                resumeOnAudioFocusGain = true;
                                pausePlaybackOnly();
                            }
                        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                            if (resumeOnAudioFocusGain) {
                                resumeOnAudioFocusGain = false;
                                ensureForeground(true);
                                audioPlayer.resume();
                            }
                        }
                    })
                    .build();
        }
        return audioManager.requestAudioFocus(audioFocusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonAudioFocus() {
        if (audioManager != null && audioFocusRequest != null) {
            audioManager.abandonAudioFocusRequest(audioFocusRequest);
        }
    }

    private void cancelPendingNotificationUpdate() {
        notifyPending = false;
        mainHandler.removeCallbacks(notifyRunnable);
    }

    private void updateNotificationAndBroadcast() {
        if (notifyPending) return;
        notifyPending = true;
        mainHandler.post(notifyRunnable);
    }

    private void updateMediaSessionState() {
        int state = sIsPlaying
                ? PlaybackStateCompat.STATE_PLAYING
                : (sIsBuffering ? PlaybackStateCompat.STATE_BUFFERING : PlaybackStateCompat.STATE_PAUSED);
        mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY
                        | PlaybackStateCompat.ACTION_PAUSE
                        | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                        | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackStateCompat.ACTION_STOP)
                .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .build());

        String artistName = getCurrentArtistLabel();
        String title = (sSurahName.isEmpty() ? "Surah " + sSurahId : sSurahName)
                + (sVerseNumber > 0 ? " • Ayah " + sVerseNumber : "");
        mediaSession.setMetadata(new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artistName)
                .build());
    }

    private String getCurrentArtistLabel() {
        if (sIsTranslation) {
            if (audioPlayer != null && audioPlayer.isUsingTtsForCurrentSegment()) {
                return "Device TTS • " + UserSettings.getTranslationDisplayName(userSettings.getTranslation());
            }
            return ReciterCatalogRepository.findReciterById(
                    this, userSettings.getTranslationReciterIdentifier()).name;
        }
        return ReciterCatalogRepository.findReciterById(
                this, userSettings.getReciterIdentifier()).name;
    }

    private Notification buildNotification(boolean isPlaying) {
        Intent openIntent = new Intent(this, com.miqu.android.recitation.ui.player.PlayerActivity.class);
        openIntent.putExtra(com.miqu.android.recitation.ui.player.PlayerActivity.EXTRA_SURAH_ID, Math.max(1, sSurahId));
        if (sVerseNumber > 0) {
            openIntent.putExtra(com.miqu.android.recitation.ui.player.PlayerActivity.EXTRA_VERSE_NUMBER, sVerseNumber);
        }
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent prevIntent = serviceActionIntent(ACTION_PREV, 1);
        PendingIntent toggleIntent = serviceActionIntent(isPlaying ? ACTION_PAUSE : ACTION_RESUME, 2);
        PendingIntent nextIntent = serviceActionIntent(ACTION_NEXT, 3);
        PendingIntent stopIntent = serviceActionIntent(ACTION_STOP, 4);

        String artistName = getCurrentArtistLabel();
        String title = (sSurahName.isEmpty() ? "Surah " + sSurahId : sSurahName)
                + (sVerseNumber > 0 ? " • Ayah " + sVerseNumber : "");

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_quran)
                .setContentTitle(title)
                .setContentText(artistName)
                .setContentIntent(contentIntent)
                .setDeleteIntent(stopIntent)
                .setOngoing(isPlaying)
                .addAction(R.drawable.ic_skip_previous, "Previous", prevIntent)
                .addAction(isPlaying ? R.drawable.ic_pause : R.drawable.ic_play_arrow,
                        isPlaying ? "Pause" : "Play", toggleIntent)
                .addAction(R.drawable.ic_skip_next, "Next", nextIntent)
                .setStyle(new androidx.media.app.NotificationCompat.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2))
                .build();
    }

    private PendingIntent serviceActionIntent(String action, int requestCode) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(action);
        return PendingIntent.getService(
                this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Quran Playback",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Background Quran recitation controls");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        audioPlayer.release();
        mediaSession.release();
        abandonAudioFocus();
    }
}
