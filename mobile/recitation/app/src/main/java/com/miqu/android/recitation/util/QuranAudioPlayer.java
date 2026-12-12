package com.miqu.android.recitation.util;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.miqu.android.recitation.data.ReciterCatalogRepository;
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

    private static final class NextSegmentSpec {
        final int surah;
        final int verse;
        final boolean isTranslation;
        final String url;

        NextSegmentSpec(int surah, int verse, boolean isTranslation, String url) {
            this.surah = surah;
            this.verse = verse;
            this.isTranslation = isTranslation;
            this.url = url;
        }
    }

    private final Context context;
    private final UserSettings userSettings;
    private MediaPlayer mediaPlayer;
    private MediaPlayer standbyPlayer;
    private NextSegmentSpec standbySpec;
    private boolean standbyPrepared = false;
    private int standbyGeneration = -1;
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
        final int gen = playbackGeneration;
        pauseRequested = true;
        cancelPrepareTimeout();
        try {
            if (isPrepared && mediaPlayer != null && mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
            }
            postStateChanged(gen, false, false);
        } catch (Exception e) {
            Log.e(TAG, "Error pausing", e);
        }
    }

    public void resume() {
        final int gen = playbackGeneration;
        pauseRequested = false;
        try {
            if (isPrepared && mediaPlayer != null) {
                mediaPlayer.start();
                postStateChanged(gen, true, false);
            } else if (mediaPlayer != null) {
                // Still buffering from an earlier prepareAsync(): keep waiting and notify UI.
                schedulePrepareTimeout(gen);
                postStateChanged(gen, false, true);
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
            postPlaybackCompleted(playbackGeneration);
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
        releaseActivePlayerOnly();
        releaseStandbyPlayer();
    }

    private void releaseActivePlayerOnly() {
        cancelPrepareTimeout();
        releaseMediaPlayerSafely(mediaPlayer);
        mediaPlayer = null;
        isPrepared = false;
    }

    private void releaseStandbyPlayer() {
        releaseMediaPlayerSafely(standbyPlayer);
        standbyPlayer = null;
        standbySpec = null;
        standbyPrepared = false;
        standbyGeneration = -1;
    }

    private void releaseMediaPlayerSafely(MediaPlayer mp) {
        if (mp == null) return;
        try {
            mp.setOnPreparedListener(null);
            mp.setOnCompletionListener(null);
            mp.setOnErrorListener(null);
            mp.setOnInfoListener(null);
            mp.reset();
            mp.release();
        } catch (Exception e) {
            Log.w(TAG, "Error releasing MediaPlayer", e);
        }
    }

    private void postStateChanged(int gen, boolean isPlaying, boolean isBuffering) {
        mainHandler.post(() -> {
            if (gen != playbackGeneration) return;
            if (onStateChanged != null) onStateChanged.onStateChanged(isPlaying, isBuffering);
        });
    }

    private void postPlaybackCompleted(int gen) {
        mainHandler.post(() -> {
            if (gen != playbackGeneration) return;
            if (onPlaybackCompleted != null) onPlaybackCompleted.onPlaybackCompleted();
        });
    }

    public void stop() {
        final int gen = ++playbackGeneration;
        pauseRequested = false;
        safeReleasePlayer();
        postStateChanged(gen, false, false);
    }

    public void release() {
        stop();
        onVerseStarted = null;
        onSegmentChanged = null;
        onStateChanged = null;
        onPlaybackCompleted = null;
        onError = null;
    }

    private String buildAudioUrl(int surah, int verse, boolean isTranslation) {
        int globalVerse = getGlobalVerseIndex(surah, verse);
        int mode = userSettings.getAudioRecitationMode();
        boolean useTranslation = (mode == MODE_TRANSLATION_ONLY) || (mode == MODE_BOTH && isTranslation);

        String reciterId = useTranslation
                ? userSettings.getTranslationReciterIdentifier()
                : userSettings.getReciterIdentifier();
        Reciter reciter = ReciterCatalogRepository.findReciterById(context, reciterId);
        int bitrate = useTranslation
                ? userSettings.getTranslationBitrate()
                : userSettings.getArabicBitrate();
        if (bitrate <= 0) bitrate = reciter.bitrate;
        return "https://cdn.islamic.network/quran/audio/" + bitrate + "/" + reciterId + "/" + globalVerse + ".mp3";
    }

    private int getSurahTotalVerses(int surah) {
        int idx = surah - 1;
        return (idx >= 0 && idx < SURAH_TOTAL_VERSES.length) ? SURAH_TOTAL_VERSES[idx] : 0;
    }

    private NextSegmentSpec resolveNextSegmentSpec() {
        int mode = userSettings.getAudioRecitationMode();
        if (mode == MODE_BOTH && !isSubSegmentTranslation) {
            return new NextSegmentSpec(
                    currentSurah,
                    currentVerse,
                    true,
                    buildAudioUrl(currentSurah, currentVerse, true));
        }

        if (!isPlayingContinuous) {
            return null;
        }

        boolean nextIsTrans = (mode == MODE_TRANSLATION_ONLY);
        int totalVerses = getSurahTotalVerses(currentSurah);
        if (currentVerse < totalVerses) {
            int nextVerse = currentVerse + 1;
            return new NextSegmentSpec(
                    currentSurah,
                    nextVerse,
                    nextIsTrans,
                    buildAudioUrl(currentSurah, nextVerse, nextIsTrans));
        }

        if (userSettings.isAutoplayNextSurah() && currentSurah > 0 && currentSurah < 114) {
            int nextSurah = currentSurah + 1;
            return new NextSegmentSpec(
                    nextSurah,
                    1,
                    nextIsTrans,
                    buildAudioUrl(nextSurah, 1, nextIsTrans));
        }
        return null;
    }

    private MediaPlayer createConfiguredPlayer(String url) throws Exception {
        MediaPlayer mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .build());
        mp.setDataSource(url);
        return mp;
    }

    private void attachActiveListeners(MediaPlayer mp, int gen) {
        mp.setOnPreparedListener(preparedMp -> {
            if (gen != playbackGeneration) {
                releaseMediaPlayerSafely(preparedMp);
                return;
            }
            cancelPrepareTimeout();
            isPrepared = true;
            if (pauseRequested) {
                postStateChanged(gen, false, false);
                return;
            }
            preparedMp.start();
            postStateChanged(gen, true, false);
            prewarmNextSegment(gen);
        });
        mp.setOnInfoListener((infoMp, what, extra) -> {
            if (gen != playbackGeneration) return false;
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                postStateChanged(gen, false, true);
            } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                postStateChanged(gen, isPlaying(), false);
            }
            return false;
        });
        mp.setOnCompletionListener(completedMp -> {
            if (gen != playbackGeneration) return;
            handleVerseCompleted();
        });
        mp.setOnErrorListener((errorMp, what, extra) -> {
            if (gen != playbackGeneration) return true;
            cancelPrepareTimeout();
            Log.e(TAG, "MediaPlayer error: what=" + what + " extra=" + extra);
            safeReleasePlayer();
            mainHandler.post(() -> {
                if (gen != playbackGeneration) return;
                if (onError != null) onError.onError("Audio stream unavailable (code " + what + ")");
                if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
            });
            return true;
        });
    }

    private void prewarmNextSegment(int expectedGen) {
        if (expectedGen != playbackGeneration || pauseRequested) return;
        NextSegmentSpec spec = resolveNextSegmentSpec();
        if (spec == null) return;
        if (standbyPlayer != null
                && standbySpec != null
                && standbyGeneration == expectedGen
                && spec.url.equals(standbySpec.url)) {
            return;
        }

        releaseStandbyPlayer();
        MediaPlayer nextMp = null;
        try {
            nextMp = createConfiguredPlayer(spec.url);
            final MediaPlayer candidate = nextMp;
            nextMp.setOnPreparedListener(preparedMp -> {
                if (expectedGen != playbackGeneration || candidate != standbyPlayer) {
                    releaseMediaPlayerSafely(preparedMp);
                    return;
                }
                standbyPrepared = true;
                Log.d(TAG, "Prewarmed next audio: " + spec.url);
            });
            nextMp.setOnErrorListener((errorMp, what, extra) -> {
                if (candidate == standbyPlayer) {
                    Log.w(TAG, "Standby prewarm error: what=" + what + " url=" + spec.url);
                    releaseStandbyPlayer();
                } else {
                    releaseMediaPlayerSafely(errorMp);
                }
                return true;
            });
            standbyPlayer = nextMp;
            standbySpec = spec;
            standbyPrepared = false;
            standbyGeneration = expectedGen;
            nextMp.prepareAsync();
        } catch (Exception e) {
            if (nextMp != null && nextMp != standbyPlayer) {
                releaseMediaPlayerSafely(nextMp);
            }
            releaseStandbyPlayer();
            Log.w(TAG, "Failed to prewarm next audio", e);
        }
    }

    private void promoteStandbyPlayer(NextSegmentSpec spec) {
        MediaPlayer promoted = standbyPlayer;
        boolean ready = standbyPrepared;
        standbyPlayer = null;
        standbySpec = null;
        standbyPrepared = false;
        standbyGeneration = -1;

        releaseActivePlayerOnly();
        final int gen = ++playbackGeneration;
        currentSurah = spec.surah;
        currentVerse = spec.verse;
        isSubSegmentTranslation = spec.isTranslation;
        mediaPlayer = promoted;

        final int verseAtStart = currentVerse;
        final boolean segmentAtStart = isSubSegmentTranslation;
        mainHandler.post(() -> {
            if (gen != playbackGeneration) return;
            if (onVerseStarted != null) onVerseStarted.onVerseStarted(verseAtStart);
            if (onSegmentChanged != null) onSegmentChanged.onSegmentChanged(segmentAtStart);
        });

        try {
            attachActiveListeners(promoted, gen);
            if (ready) {
                isPrepared = true;
                if (pauseRequested) {
                    postStateChanged(gen, false, false);
                    return;
                }
                promoted.start();
                postStateChanged(gen, true, false);
                prewarmNextSegment(gen);
            } else {
                isPrepared = false;
                postStateChanged(gen, false, true);
                schedulePrepareTimeout(gen);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to promote standby player, falling back to fresh load", e);
            safeReleasePlayer();
            playCurrentVerseAudio();
        }
    }

    private void playCurrentVerseAudio() {
        final int gen = ++playbackGeneration;
        final int verseAtStart = currentVerse;
        final boolean segmentAtStart = isSubSegmentTranslation;
        String url = buildAudioUrl(currentSurah, verseAtStart, segmentAtStart);
        Log.d(TAG, "Streaming audio from: " + url);

        MediaPlayer mp = null;
        try {
            safeReleasePlayer();

            mainHandler.post(() -> {
                if (gen != playbackGeneration) return;
                if (onVerseStarted != null) onVerseStarted.onVerseStarted(verseAtStart);
                if (onSegmentChanged != null) onSegmentChanged.onSegmentChanged(segmentAtStart);
                if (onStateChanged != null) onStateChanged.onStateChanged(false, true);
            });

            mp = createConfiguredPlayer(url);
            attachActiveListeners(mp, gen);
            schedulePrepareTimeout(gen);
            mp.prepareAsync();
            mediaPlayer = mp;
        } catch (Exception e) {
            cancelPrepareTimeout();
            if (mp != null && mediaPlayer != mp) {
                releaseMediaPlayerSafely(mp);
            }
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
        NextSegmentSpec spec = resolveNextSegmentSpec();
        if (spec == null) {
            stop();
            postPlaybackCompleted(playbackGeneration);
            return;
        }

        if (standbyPlayer != null
                && standbySpec != null
                && standbyGeneration == playbackGeneration
                && spec.url.equals(standbySpec.url)) {
            promoteStandbyPlayer(spec);
            return;
        }

        releaseStandbyPlayer();
        currentSurah = spec.surah;
        currentVerse = spec.verse;
        isSubSegmentTranslation = spec.isTranslation;
        playCurrentVerseAudio();
    }
}
