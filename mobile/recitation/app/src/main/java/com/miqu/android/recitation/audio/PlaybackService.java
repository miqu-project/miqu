package com.miqu.android.recitation.audio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.media.MediaBrowserServiceCompat;
import androidx.media.session.MediaButtonReceiver;
import androidx.media.utils.MediaConstants;

import com.miqu.android.recitation.R;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.ReciterCatalogRepository;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.util.QuranAudioPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class PlaybackService extends MediaBrowserServiceCompat {

    private static final String ROOT_ID = "__ROOT__";
    private static final String SURAHS_ID = "__SURAHS__";
    private static final String RECITERS_ID = "__RECITERS__";
    private static final String AUDIO_MODE_ID = "__AUDIO_MODE__";
    private static final String TEXT_DISPLAY_ID = "__TEXT_DISPLAY__";
    private static final String MEDIA_CONTINUE_PREFIX = "continue:";
    private static final String MEDIA_SURAH_PREFIX = "surah:";
    private static final String MEDIA_RECITER_PREFIX = "reciter:";
    private static final String MEDIA_MODE_PREFIX = "mode:";
    private static final String MEDIA_TEXT_PREFIX = "text:";
    private static final String TEXT_ARABIC = "arabic";
    private static final String TEXT_TRANSLATION = "translation";
    private static final String TEXT_BOTH = "both";
    private static final String TEXT_NONE = "none";

    public static final String ACTION_PLAY_SURAH = "com.miqu.android.recitation.action.PLAY_SURAH";
    public static final String ACTION_PLAY_SINGLE = "com.miqu.android.recitation.action.PLAY_SINGLE";
    public static final String ACTION_PAUSE = "com.miqu.android.recitation.action.PAUSE";
    public static final String ACTION_RESUME = "com.miqu.android.recitation.action.RESUME";
    public static final String ACTION_NEXT = "com.miqu.android.recitation.action.NEXT";
    public static final String ACTION_PREV = "com.miqu.android.recitation.action.PREV";
    public static final String ACTION_NEXT_SURAH = "com.miqu.android.recitation.action.NEXT_SURAH";
    public static final String ACTION_PREV_SURAH = "com.miqu.android.recitation.action.PREV_SURAH";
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
    private QuranDatabaseHelper quranDb;
    private QuranAudioPlayer audioPlayer;
    private MediaSessionCompat mediaSession;
    private AudioManager audioManager;
    private UiModeManager uiModeManager;
    private AudioFocusRequest audioFocusRequest;
    private volatile boolean carClientConnected = false;
    private boolean continuousRequested = false;
    private boolean isForeground = false;
    private boolean resumeOnAudioFocusGain = false;
    private int cachedVerseSurahId = -1;
    private int cachedVerseNum = -1;
    private Verse cachedVerse;
    private Bitmap cachedArtBitmap;
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean notifyPending = false;
    private boolean lastNotifiedPlaying = false;
    private int lastNotifiedSurahId = -1;
    private String lastNotifiedArtist = "";
    private String lastMetadataKey = "";
    private final Runnable notifyRunnable = () -> {
        notifyPending = false;
        updateMediaSessionState();
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        String artistName = getCurrentArtistLabel();
        boolean notificationChanged = (lastNotifiedPlaying != sIsPlaying)
                || (lastNotifiedSurahId != sSurahId)
                || !artistName.equals(lastNotifiedArtist);
        if (nm != null && isForeground && notificationChanged && (sIsPlaying || sIsBuffering || sVerseNumber > 0)) {
            nm.notify(NOTIFICATION_ID, buildNotification(sIsPlaying));
            lastNotifiedPlaying = sIsPlaying;
            lastNotifiedSurahId = sSurahId;
            lastNotifiedArtist = artistName;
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

    @Override
    public void onCreate() {
        super.onCreate();
        userSettings = new UserSettings(this);
        surahRepo = new SurahRepository(this);
        quranDb = QuranDatabaseHelper.getInstance(this);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        uiModeManager = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        createNotificationChannel();
        initMediaSession();
        setSessionToken(mediaSession.getSessionToken());
        initAudioPlayer();
    }

    private void initMediaSession() {
        mediaSession = new MediaSessionCompat(this, "RecitationMediaSession");
        mediaSession.setCallback(new MediaSessionCompat.Callback() {
            @Override
            public void onPlay() {
                if (sSurahId <= 0 || sVerseNumber <= 0) {
                    int lastSurah = userSettings.getLastPlayedSurah();
                    int lastVerse = userSettings.getLastPlayedVerse();
                    continuousRequested = true;
                    startPlay(lastSurah, lastVerse, null, true);
                } else {
                    ensureForeground(true);
                    handleResume();
                }
            }

            @Override
            public void onPause() {
                handlePause();
            }

            @Override
            public void onSkipToNext() {
                skipToNextSurah();
            }

            @Override
            public void onSkipToPrevious() {
                skipToPreviousSurah();
            }

            @Override
            public void onStop() {
                handleStop();
            }

            @Override
            public void onPlayFromMediaId(String mediaId, Bundle extras) {
                handlePlayFromMediaId(mediaId);
            }

            @Override
            public void onPlayFromSearch(String query, Bundle extras) {
                handlePlayFromSearch(query);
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
        if (intent == null) return START_NOT_STICKY;
        if (Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) {
            MediaButtonReceiver.handleIntent(mediaSession, intent);
            return START_NOT_STICKY;
        }
        if (intent.getAction() == null) return START_NOT_STICKY;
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
            case ACTION_NEXT_SURAH:
                ensureForeground(true);
                skipToNextSurah();
                break;
            case ACTION_PREV_SURAH:
                ensureForeground(true);
                skipToPreviousSurah();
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

    private void skipToNextSurah() {
        int currentSurah = sSurahId > 0 ? sSurahId : userSettings.getLastPlayedSurah();
        int nextSurah = currentSurah < 114 ? currentSurah + 1 : 1;
        continuousRequested = true;
        startPlay(nextSurah, 1, null, true);
    }

    private void skipToPreviousSurah() {
        int currentSurah = sSurahId > 0 ? sSurahId : userSettings.getLastPlayedSurah();
        int prevSurah = currentSurah > 1 ? currentSurah - 1 : 1;
        continuousRequested = true;
        startPlay(prevSurah, 1, null, true);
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
        carClientConnected = false;
        lastNotifiedSurahId = -1;
        lastMetadataKey = "";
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
                        | PlaybackStateCompat.ACTION_PLAY_PAUSE
                        | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                        | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackStateCompat.ACTION_STOP
                        | PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID
                        | PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH)
                .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .build());

        String artistName = getCurrentArtistLabel();
        boolean carMode = isCarModeActive();

        String displayTitle;
        String displaySubtitle;
        String displayAlbum;
        String metadataKey;
        if (!carMode) {
            Surah surah = surahRepo.getSurahById(sSurahId);
            displayTitle = surah != null
                    ? (surah.id + ". " + surah.transliteration)
                    : (sSurahName.isEmpty() ? "Surah " + sSurahId : sSurahName);
            displaySubtitle = artistName;
            displayAlbum = surah != null
                    ? (surah.english + " • " + surah.totalVerses + " verses")
                    : "The Noble Quran";
            metadataKey = "mobile:" + displayTitle + ":" + displaySubtitle + ":" + displayAlbum;
        } else {
            String surahTitle = (sSurahName.isEmpty() ? "Surah " + sSurahId : sSurahName)
                    + (sVerseNumber > 0 ? " • Ayah " + sVerseNumber : "");
            boolean showArabic = userSettings.isShowArabic();
            boolean showTranslation = userSettings.isShowTranslation();
            Verse verse = getCurrentVerse(sSurahId, sVerseNumber);
            String arabicText = (verse != null && verse.arabic != null) ? verse.arabic.trim() : "";
            String translationKey = userSettings.getTranslation();
            String translationText = (verse != null) ? verse.getTranslation(translationKey) : "";
            if (translationText == null) translationText = "";
            translationText = translationText.trim();

            if (showArabic && showTranslation) {
                displayTitle = !arabicText.isEmpty() ? arabicText : surahTitle;
                displaySubtitle = !translationText.isEmpty() ? translationText : artistName;
                displayAlbum = surahTitle + " • " + artistName;
            } else if (showArabic) {
                displayTitle = !arabicText.isEmpty() ? arabicText : surahTitle;
                displaySubtitle = surahTitle + " • " + artistName;
                displayAlbum = "The Noble Quran";
            } else if (showTranslation) {
                displayTitle = !translationText.isEmpty() ? translationText : surahTitle;
                displaySubtitle = surahTitle + " • " + artistName;
                displayAlbum = "The Noble Quran";
            } else {
                displayTitle = surahTitle;
                displaySubtitle = artistName;
                displayAlbum = "The Noble Quran";
            }
            metadataKey = "car:" + sSurahId + ":" + sVerseNumber + ":"
                    + displayTitle + ":" + displaySubtitle + ":" + displayAlbum;
        }

        if (metadataKey.equals(lastMetadataKey)) {
            return;
        }
        lastMetadataKey = metadataKey;

        MediaMetadataCompat.Builder metaBuilder = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, displayTitle)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, displaySubtitle)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, displaySubtitle)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, displayAlbum)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_DESCRIPTION, displayAlbum);

        if (!carMode) {
            Bitmap artwork = getAppArtworkBitmap();
            if (artwork != null) {
                metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artwork);
            }
        }
        mediaSession.setMetadata(metaBuilder.build());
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

        PendingIntent prevIntent = serviceActionIntent(ACTION_PREV_SURAH, 1);
        PendingIntent toggleIntent = serviceActionIntent(isPlaying ? ACTION_PAUSE : ACTION_RESUME, 2);
        PendingIntent nextIntent = serviceActionIntent(ACTION_NEXT_SURAH, 3);
        PendingIntent stopIntent = serviceActionIntent(ACTION_STOP, 4);

        String artistName = getCurrentArtistLabel();
        Surah surah = surahRepo.getSurahById(sSurahId);
        String title = surah != null
                ? (surah.id + ". " + surah.transliteration)
                : (sSurahName.isEmpty() ? "Surah " + sSurahId : sSurahName);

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

    private boolean isCarModeActive() {
        if (carClientConnected) return true;
        return uiModeManager != null
                && uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_CAR;
    }

    private static boolean isCarClientPackage(@Nullable String clientPackageName) {
        if (clientPackageName == null) return false;
        String pkg = clientPackageName.toLowerCase(Locale.ROOT);
        return pkg.contains("gearhead")
                || pkg.contains("automotive")
                || pkg.contains(".car.")
                || pkg.endsWith(".car");
    }

    @Nullable
    @Override
    public BrowserRoot onGetRoot(
            @NonNull String clientPackageName,
            int clientUid,
            @Nullable Bundle rootHints) {
        if (isCarClientPackage(clientPackageName)) {
            carClientConnected = true;
            updateNotificationAndBroadcast();
        }
        Bundle extras = new Bundle();
        extras.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true);
        extras.putInt(
                MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
                MediaConstants.DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM);
        extras.putInt(
                MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
                MediaConstants.DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM);
        return new BrowserRoot(ROOT_ID, extras);
    }

    @Override
    public void onLoadChildren(
            @NonNull String parentId,
            @NonNull Result<List<MediaBrowserCompat.MediaItem>> result) {
        List<MediaBrowserCompat.MediaItem> items = new ArrayList<>();
        switch (parentId) {
            case ROOT_ID:
                loadRootItems(items);
                break;
            case SURAHS_ID:
                loadSurahItems(items);
                break;
            case RECITERS_ID:
                loadReciterItems(items);
                break;
            case AUDIO_MODE_ID:
                loadAudioModeItems(items);
                break;
            case TEXT_DISPLAY_ID:
                loadTextDisplayItems(items);
                break;
            default:
                break;
        }
        result.sendResult(items);
    }

    private void loadRootItems(List<MediaBrowserCompat.MediaItem> items) {
        int lastSurah = sSurahId > 0 ? sSurahId : userSettings.getLastPlayedSurah();
        int lastVerse = sSurahId > 0 && sVerseNumber > 0 ? sVerseNumber : userSettings.getLastPlayedVerse();
        String lastSurahName = !sSurahName.isEmpty() ? sSurahName : userSettings.getLastPlayedSurahName();
        String continueLabel = userSettings.hasLastPlayed() || sSurahId > 0
                ? "Continue: " + lastSurahName
                : "Play Al-Fatihah";
        String continueSubtitle = "Ayah " + Math.max(1, lastVerse) + " • " + getCurrentArtistLabel();
        items.add(buildPlayableItem(
                MEDIA_CONTINUE_PREFIX + lastSurah + ":" + Math.max(1, lastVerse),
                continueLabel,
                continueSubtitle));
        items.add(buildBrowsableItem(SURAHS_ID, "Surahs", "All 114 chapters of the Quran"));
        items.add(buildBrowsableItem(
                RECITERS_ID,
                "Reciters",
                ReciterCatalogRepository.findReciterById(this, userSettings.getReciterIdentifier()).name));
        items.add(buildBrowsableItem(
                AUDIO_MODE_ID,
                "Audio Mode",
                getAudioModeLabel(userSettings.getAudioRecitationMode())));
        items.add(buildBrowsableItem(
                TEXT_DISPLAY_ID,
                "Text Display",
                getTextDisplayLabel(userSettings.isShowArabic(), userSettings.isShowTranslation())));
    }

    private void loadSurahItems(List<MediaBrowserCompat.MediaItem> items) {
        for (Surah surah : surahRepo.getSurahs()) {
            String title = surah.id + ". " + surah.transliteration;
            String subtitle = surah.english + " • " + surah.totalVerses + " verses";
            items.add(buildPlayableItem(MEDIA_SURAH_PREFIX + surah.id, title, subtitle));
        }
    }

    private void loadReciterItems(List<MediaBrowserCompat.MediaItem> items) {
        String currentId = userSettings.getReciterIdentifier();
        for (Reciter reciter : ReciterCatalogRepository.getArabicReciters(this)) {
            String subtitle = reciter.identifier.equals(currentId) ? "Selected" : "Tap to select";
            items.add(buildPlayableItem(MEDIA_RECITER_PREFIX + reciter.identifier, reciter.name, subtitle));
        }
    }

    private void loadAudioModeItems(List<MediaBrowserCompat.MediaItem> items) {
        int currentMode = userSettings.getAudioRecitationMode();
        int[] modes = {
                QuranAudioPlayer.MODE_ARABIC_ONLY,
                QuranAudioPlayer.MODE_TRANSLATION_ONLY,
                QuranAudioPlayer.MODE_BOTH
        };
        for (int mode : modes) {
            items.add(buildPlayableItem(
                    MEDIA_MODE_PREFIX + mode,
                    getAudioModeLabel(mode),
                    mode == currentMode ? "Selected" : "Tap to select"));
        }
    }

    private void loadTextDisplayItems(List<MediaBrowserCompat.MediaItem> items) {
        boolean showArabic = userSettings.isShowArabic();
        boolean showTranslation = userSettings.isShowTranslation();
        items.add(buildPlayableItem(
                MEDIA_TEXT_PREFIX + TEXT_ARABIC,
                "Arabic Only",
                (showArabic && !showTranslation) ? "Selected" : "Tap to select"));
        items.add(buildPlayableItem(
                MEDIA_TEXT_PREFIX + TEXT_TRANSLATION,
                "Translation Only",
                (!showArabic && showTranslation) ? "Selected" : "Tap to select"));
        items.add(buildPlayableItem(
                MEDIA_TEXT_PREFIX + TEXT_BOTH,
                "Arabic + Translation",
                (showArabic && showTranslation) ? "Selected" : "Tap to select"));
        items.add(buildPlayableItem(
                MEDIA_TEXT_PREFIX + TEXT_NONE,
                "Surah Title Only",
                (!showArabic && !showTranslation) ? "Selected" : "Tap to select"));
    }

    private MediaBrowserCompat.MediaItem buildBrowsableItem(String mediaId, String title, String subtitle) {
        MediaDescriptionCompat desc = new MediaDescriptionCompat.Builder()
                .setMediaId(mediaId)
                .setTitle(title)
                .setSubtitle(subtitle)
                .build();
        return new MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE);
    }

    private MediaBrowserCompat.MediaItem buildPlayableItem(String mediaId, String title, String subtitle) {
        MediaDescriptionCompat desc = new MediaDescriptionCompat.Builder()
                .setMediaId(mediaId)
                .setTitle(title)
                .setSubtitle(subtitle)
                .build();
        return new MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE);
    }

    private void handlePlayFromMediaId(@Nullable String mediaId) {
        if (mediaId == null || mediaId.isEmpty()) return;
        if (mediaId.startsWith(MEDIA_SURAH_PREFIX)) {
            int surahId = parsePositiveInt(mediaId.substring(MEDIA_SURAH_PREFIX.length()), 1);
            continuousRequested = true;
            startPlay(surahId, 1, null, true);
        } else if (mediaId.startsWith(MEDIA_CONTINUE_PREFIX)) {
            String[] parts = mediaId.substring(MEDIA_CONTINUE_PREFIX.length()).split(":");
            int surahId = parts.length > 0 ? parsePositiveInt(parts[0], 1) : 1;
            int verse = parts.length > 1 ? parsePositiveInt(parts[1], 1) : 1;
            continuousRequested = true;
            startPlay(surahId, verse, null, true);
        } else if (mediaId.startsWith(MEDIA_RECITER_PREFIX)) {
            String reciterId = mediaId.substring(MEDIA_RECITER_PREFIX.length());
            userSettings.setReciterIdentifier(reciterId);
            ensureCompatibleBitrateForAuto(reciterId);
            notifyChildrenChanged(ROOT_ID);
            notifyChildrenChanged(RECITERS_ID);
            int targetSurah = sSurahId > 0 ? sSurahId : userSettings.getLastPlayedSurah();
            int targetVerse = sSurahId > 0 && sVerseNumber > 0 ? sVerseNumber : userSettings.getLastPlayedVerse();
            continuousRequested = true;
            startPlay(targetSurah, targetVerse, null, true);
        } else if (mediaId.startsWith(MEDIA_MODE_PREFIX)) {
            int mode = parsePositiveInt(mediaId.substring(MEDIA_MODE_PREFIX.length()), 0);
            userSettings.setAudioRecitationMode(Math.min(2, mode));
            notifyChildrenChanged(ROOT_ID);
            notifyChildrenChanged(AUDIO_MODE_ID);
            int targetSurah = sSurahId > 0 ? sSurahId : userSettings.getLastPlayedSurah();
            int targetVerse = sSurahId > 0 && sVerseNumber > 0 ? sVerseNumber : userSettings.getLastPlayedVerse();
            continuousRequested = true;
            startPlay(targetSurah, targetVerse, null, true);
        } else if (mediaId.startsWith(MEDIA_TEXT_PREFIX)) {
            String textMode = mediaId.substring(MEDIA_TEXT_PREFIX.length());
            switch (textMode) {
                case TEXT_ARABIC:
                    userSettings.setShowArabic(true);
                    userSettings.setShowTranslation(false);
                    break;
                case TEXT_TRANSLATION:
                    userSettings.setShowArabic(false);
                    userSettings.setShowTranslation(true);
                    break;
                case TEXT_BOTH:
                    userSettings.setShowArabic(true);
                    userSettings.setShowTranslation(true);
                    break;
                default:
                    userSettings.setShowArabic(false);
                    userSettings.setShowTranslation(false);
                    break;
            }
            notifyChildrenChanged(ROOT_ID);
            notifyChildrenChanged(TEXT_DISPLAY_ID);
            updateNotificationAndBroadcast();
        }
    }

    private void ensureCompatibleBitrateForAuto(String reciterId) {
        Reciter reciter = ReciterCatalogRepository.findReciterById(this, reciterId);
        int current = userSettings.getArabicBitrate();
        int resolved = ReciterCatalogRepository.resolveBitrateForPlayback(
                this, reciterId, current, reciter.bitrate);
        if (resolved != current) {
            userSettings.setArabicBitrate(resolved);
        }
        ReciterCatalogRepository.probeBitratesStrict(this, reciterId, available -> {
            if (available.isEmpty()) return;
            if (!reciterId.equals(userSettings.getReciterIdentifier())) return;
            int latest = userSettings.getArabicBitrate();
            if (!available.contains(latest)) {
                int best = ReciterCatalogRepository.pickBestBitrate(available, latest, reciter.bitrate);
                userSettings.setArabicBitrate(best);
            }
        });
    }

    private void handlePlayFromSearch(@Nullable String query) {
        if (query == null || query.trim().isEmpty()) {
            continuousRequested = true;
            startPlay(userSettings.getLastPlayedSurah(), userSettings.getLastPlayedVerse(), null, true);
            return;
        }
        String normalized = normalizeQuery(query);
        Surah matched = null;
        int numericId = parsePositiveInt(normalized, -1);
        for (Surah surah : surahRepo.getSurahs()) {
            if (numericId == surah.id) {
                matched = surah;
                break;
            }
            if (normalizeQuery(surah.transliteration).contains(normalized)
                    || normalizeQuery(surah.english).contains(normalized)) {
                matched = surah;
                break;
            }
        }
        if (matched != null) {
            continuousRequested = true;
            startPlay(matched.id, 1, matched.transliteration, true);
        } else {
            continuousRequested = true;
            startPlay(userSettings.getLastPlayedSurah(), userSettings.getLastPlayedVerse(), null, true);
        }
    }

    private static String normalizeQuery(String raw) {
        return raw.toLowerCase(Locale.ROOT)
                .replace("surah", "")
                .replace("sura", "")
                .replaceAll("[^a-z0-9]", "");
    }

    private static int parsePositiveInt(String value, int fallback) {
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed >= 0 ? parsed : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String getAudioModeLabel(int mode) {
        switch (mode) {
            case QuranAudioPlayer.MODE_TRANSLATION_ONLY:
                return "Translation Only";
            case QuranAudioPlayer.MODE_BOTH:
                return "Arabic + Translation";
            default:
                return "Arabic Only";
        }
    }

    private static String getTextDisplayLabel(boolean showArabic, boolean showTranslation) {
        if (showArabic && showTranslation) return "Arabic + Translation";
        if (showArabic) return "Arabic Only";
        if (showTranslation) return "Translation Only";
        return "Surah Title Only";
    }

    @Nullable
    private Verse getCurrentVerse(int surahId, int verseNumber) {
        if (surahId <= 0 || verseNumber <= 0 || quranDb == null) return null;
        if (cachedVerseSurahId == surahId && cachedVerseNum == verseNumber && cachedVerse != null) {
            return cachedVerse;
        }
        try {
            cachedVerse = quranDb.getVerseBySurahAndNumber(surahId, verseNumber);
            cachedVerseSurahId = surahId;
            cachedVerseNum = verseNumber;
        } catch (Exception e) {
            return null;
        }
        return cachedVerse;
    }

    @Nullable
    private Bitmap getAppArtworkBitmap() {
        if (cachedArtBitmap != null && !cachedArtBitmap.isRecycled()) {
            return cachedArtBitmap;
        }
        cachedArtBitmap = BitmapFactory.decodeResource(getResources(), R.drawable.ic_recitation_logo);
        return cachedArtBitmap;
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
