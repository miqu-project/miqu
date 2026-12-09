package com.miqu.android.recitation.util;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.model.Reciter;

public class QuranAudioPlayer {

    public interface OnVerseStartedListener {
        void onVerseStarted(int verseNumber);
    }

    public interface OnSegmentChangedListener {
        void onSegmentChanged(boolean isTranslation);
    }

    public interface OnStateChangedListener {
        void onStateChanged(boolean isPlaying, boolean isBuffering);
    }

    public interface OnPlaybackCompletedListener {
        void onPlaybackCompleted();
    }

    public interface OnErrorListener {
        void onError(String message);
    }

    private static final String TAG = "QuranAudioPlayer";
    private static final long PREPARE_TIMEOUT_MS = 25_000L;

    public static final int MODE_ARABIC_ONLY = 0;
    public static final int MODE_TRANSLATION_ONLY = 1;
    public static final int MODE_BOTH = 2;

    public static final int[] SURAH_TOTAL_VERSES = {
            7, 286, 200, 176, 120, 165, 206, 75, 129, 109, 123, 111, 43, 52, 99, 128, 111, 110,
            98, 135, 112, 78, 118, 64, 77, 227, 93, 88, 69, 60, 34, 30, 73, 54, 45, 83, 182,
            88, 75, 85, 54, 53, 89, 59, 37, 35, 38, 29, 18, 45, 60, 49, 62, 55, 78, 96, 29, 22,
            24, 13, 14, 11, 11, 18, 12, 12, 30, 52, 52, 44, 28, 28, 20, 56, 40, 31, 50, 40, 46,
            42, 29, 19, 36, 25, 22, 17, 19, 26, 30, 20, 15, 21, 11, 8, 8, 19, 5, 8, 8, 11, 11,
            8, 3, 9, 5, 4, 7, 3, 6, 3, 5, 4, 5, 6
    };

    public static int getGlobalVerseIndex(int surahNumber, int verseNumber) {
        int sum = 0;
        int validSurah = Math.max(1, Math.min(114, surahNumber));
        for (int i = 0; i < validSurah - 1; i++) {
            sum += SURAH_TOTAL_VERSES[i];
        }
        return sum + verseNumber;
    }

    private final Context context;
    private final UserSettings userSettings;
    private MediaPlayer mediaPlayer;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private int currentSurah = 1;
    private int currentVerse = 1;
    private boolean isPlayingContinuous = false;
    private boolean isSubSegmentTranslation = false;
    private boolean isPrepared = false;
    private boolean pauseRequested = false;
    private int playbackGeneration = 0;
    private Runnable prepareTimeoutRunnable;

    public OnVerseStartedListener onVerseStarted;
    public OnSegmentChangedListener onSegmentChanged;
    public OnStateChangedListener onStateChanged;
    public OnPlaybackCompletedListener onPlaybackCompleted;
    public OnErrorListener onError;

    public QuranAudioPlayer(Context context, UserSettings userSettings) {
        this.context = context;
        this.userSettings = userSettings;
    }

    public boolean isPlaying() {
        try {
            return isPrepared && mediaPlayer != null && mediaPlayer.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isTranslationSubSegment() {
        return isSubSegmentTranslation;
    }

    public Integer getCurrentlyPlayingVerse() {
        return (isPlaying() || mediaPlayer != null) ? currentVerse : null;
    }

    public int getCurrentSurah() {
        return currentSurah;
    }

    public boolean isPlayingContinuous() {
        return isPlayingContinuous;
    }

    public void playSingleVerse(int surahNumber, int verseNumber) {
        if (currentSurah == surahNumber && currentVerse == verseNumber && isPlaying()) {
            pause();
            return;
        }
        safeReleasePlayer();
        playbackGeneration++;
        pauseRequested = false;
        isPlayingContinuous = false;
        currentSurah = surahNumber;
        currentVerse = verseNumber;
        isSubSegmentTranslation = (userSettings.getAudioRecitationMode() == MODE_TRANSLATION_ONLY);
        playCurrentVerseAudio();
    }

    public void playFullSurah(int surahNumber, int startVerse) {
        safeReleasePlayer();
        playbackGeneration++;
        pauseRequested = false;
        isPlayingContinuous = true;
        currentSurah = surahNumber;
        currentVerse = startVerse;
        isSubSegmentTranslation = (userSettings.getAudioRecitationMode() == MODE_TRANSLATION_ONLY);
        playCurrentVerseAudio();
    }

    public void pause() {
        pauseRequested = true;
        cancelPrepareTimeout();
        try {
            if (isPrepared && mediaPlayer != null && mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
            }
            mainHandler.post(() -> {
                if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
            });
        } catch (Exception e) {
            Log.e(TAG, "Error pausing", e);
        }
    }

    public void resume() {
        pauseRequested = false;
        try {
            if (isPrepared && mediaPlayer != null) {
                mediaPlayer.start();
                mainHandler.post(() -> {
                    if (onStateChanged != null) onStateChanged.onStateChanged(true, false);
                });
            } else if (mediaPlayer != null) {
                // Still buffering from an earlier prepareAsync(): keep waiting and notify UI.
                schedulePrepareTimeout(playbackGeneration);
                mainHandler.post(() -> {
                    if (onStateChanged != null) onStateChanged.onStateChanged(false, true);
                });
            } else {
                playCurrentVerseAudio();
            }
        } catch (Exception e) {
            Log.e(TAG, "Error resuming", e);
            playCurrentVerseAudio();
        }
    }

    public void nextVerse() {
        int idx = currentSurah - 1;
        if (idx < 0 || idx >= SURAH_TOTAL_VERSES.length) return;
        int totalVerses = SURAH_TOTAL_VERSES[idx];
        if (currentVerse < totalVerses) {
            currentVerse++;
            pauseRequested = false;
            isSubSegmentTranslation = (userSettings.getAudioRecitationMode() == MODE_TRANSLATION_ONLY);
            playCurrentVerseAudio();
        } else {
            stop();
            mainHandler.post(() -> {
                if (onPlaybackCompleted != null) onPlaybackCompleted.onPlaybackCompleted();
            });
        }
    }

    public void previousVerse() {
        if (currentVerse > 1) {
            currentVerse--;
            pauseRequested = false;
            isSubSegmentTranslation = (userSettings.getAudioRecitationMode() == MODE_TRANSLATION_ONLY);
            playCurrentVerseAudio();
        }
    }

    private void cancelPrepareTimeout() {
        if (prepareTimeoutRunnable != null) {
            mainHandler.removeCallbacks(prepareTimeoutRunnable);
            prepareTimeoutRunnable = null;
        }
    }

    private void schedulePrepareTimeout(int gen) {
        cancelPrepareTimeout();
        prepareTimeoutRunnable = () -> {
            if (gen != playbackGeneration || isPrepared || pauseRequested) return;
            Log.w(TAG, "Audio stream prepare timed out for " + currentSurah + ":" + currentVerse);
            safeReleasePlayer();
            if (onError != null) onError.onError("Network too slow: audio stream timed out");
            if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
        };
        mainHandler.postDelayed(prepareTimeoutRunnable, PREPARE_TIMEOUT_MS);
    }

    private void safeReleasePlayer() {
        cancelPrepareTimeout();
        if (mediaPlayer != null) {
            try {
                mediaPlayer.setOnPreparedListener(null);
                mediaPlayer.setOnCompletionListener(null);
                mediaPlayer.setOnErrorListener(null);
                mediaPlayer.setOnInfoListener(null);
                mediaPlayer.reset();
                mediaPlayer.release();
            } catch (Exception e) {
                Log.w(TAG, "Error releasing MediaPlayer", e);
            }
        }
        mediaPlayer = null;
        isPrepared = false;
    }

    public void stop() {
        playbackGeneration++;
        pauseRequested = false;
        safeReleasePlayer();
        mainHandler.post(() -> {
            if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
        });
    }

    public void release() {
        stop();
        onVerseStarted = null;
        onSegmentChanged = null;
        onStateChanged = null;
        onPlaybackCompleted = null;
        onError = null;
    }

    private void playCurrentVerseAudio() {
        final int gen = ++playbackGeneration;
        final int verseAtStart = currentVerse;
        final boolean segmentAtStart = isSubSegmentTranslation;
        int globalVerse = getGlobalVerseIndex(currentSurah, verseAtStart);
        int mode = userSettings.getAudioRecitationMode();

        String reciterId;
        if (mode == MODE_TRANSLATION_ONLY || (mode == MODE_BOTH && segmentAtStart)) {
            reciterId = userSettings.getTranslationReciterIdentifier();
        } else {
            reciterId = userSettings.getReciterIdentifier();
        }

        Reciter reciter = Reciter.getReciter(reciterId);
        int bitrate = reciter.isTranslation
                ? userSettings.getTranslationBitrate()
                : userSettings.getArabicBitrate();
        if (bitrate <= 0) bitrate = reciter.bitrate;
        String url = "https://cdn.islamic.network/quran/audio/" + bitrate + "/" + reciterId + "/" + globalVerse + ".mp3";
        Log.d(TAG, "Streaming audio from: " + url);

        try {
            safeReleasePlayer();

            mainHandler.post(() -> {
                if (gen != playbackGeneration) return;
                if (onVerseStarted != null) onVerseStarted.onVerseStarted(verseAtStart);
                if (onSegmentChanged != null) onSegmentChanged.onSegmentChanged(segmentAtStart);
                if (onStateChanged != null) onStateChanged.onStateChanged(false, true);
            });

            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build());
            mp.setDataSource(url);
            mp.setOnPreparedListener(preparedMp -> {
                cancelPrepareTimeout();
                if (gen != playbackGeneration) {
                    try {
                        preparedMp.release();
                    } catch (Exception ignored) {
                    }
                    return;
                }
                isPrepared = true;
                if (pauseRequested) {
                    mainHandler.post(() -> {
                        if (gen != playbackGeneration) return;
                        if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
                    });
                    return;
                }
                preparedMp.start();
                mainHandler.post(() -> {
                    if (gen != playbackGeneration) return;
                    if (onStateChanged != null) onStateChanged.onStateChanged(true, false);
                });
            });
            mp.setOnInfoListener((infoMp, what, extra) -> {
                if (gen != playbackGeneration) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    mainHandler.post(() -> {
                        if (gen != playbackGeneration) return;
                        if (onStateChanged != null) onStateChanged.onStateChanged(false, true);
                    });
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    mainHandler.post(() -> {
                        if (gen != playbackGeneration) return;
                        if (onStateChanged != null) onStateChanged.onStateChanged(isPlaying(), false);
                    });
                }
                return false;
            });
            mp.setOnCompletionListener(completedMp -> {
                if (gen != playbackGeneration) return;
                handleVerseCompleted();
            });
            mp.setOnErrorListener((errorMp, what, extra) -> {
                cancelPrepareTimeout();
                if (gen != playbackGeneration) return true;
                Log.e(TAG, "MediaPlayer error: what=" + what + " extra=" + extra);
                isPrepared = false;
                mainHandler.post(() -> {
                    if (gen != playbackGeneration) return;
                    if (onError != null) onError.onError("Audio stream unavailable (code " + what + ")");
                    if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
                });
                return true;
            });
            schedulePrepareTimeout(gen);
            mp.prepareAsync();
            mediaPlayer = mp;
        } catch (Exception e) {
            cancelPrepareTimeout();
            Log.e(TAG, "Failed to start audio stream", e);
            mainHandler.post(() -> {
                if (gen != playbackGeneration) return;
                String msg = e.getLocalizedMessage() != null
                        ? e.getLocalizedMessage()
                        : "Failed to connect to audio stream";
                if (onError != null) onError.onError(msg);
                if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
            });
        }
    }

    private void handleVerseCompleted() {
        int mode = userSettings.getAudioRecitationMode();

        if (mode == MODE_BOTH && !isSubSegmentTranslation) {
            isSubSegmentTranslation = true;
            playCurrentVerseAudio();
            return;
        }

        isSubSegmentTranslation = (mode == MODE_TRANSLATION_ONLY);
        if (isPlayingContinuous) {
            int idx = currentSurah - 1;
            int totalVerses = (idx >= 0 && idx < SURAH_TOTAL_VERSES.length) ? SURAH_TOTAL_VERSES[idx] : 0;
            if (currentVerse < totalVerses) {
                currentVerse++;
                playCurrentVerseAudio();
            } else {
                stop();
                mainHandler.post(() -> {
                    if (onPlaybackCompleted != null) onPlaybackCompleted.onPlaybackCompleted();
                });
            }
        } else {
            stop();
            mainHandler.post(() -> {
                if (onPlaybackCompleted != null) onPlaybackCompleted.onPlaybackCompleted();
            });
        }
    }
}
