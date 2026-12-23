package com.miqu.android.recitation.util;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.ReciterCatalogRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.model.TranslationEdition;
import com.miqu.android.recitation.model.Verse;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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

    public interface OnMemoriseVerseCompletedListener {
        void onMemoriseVerseCompleted(int surahId, int verseNumber, long durationMs);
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

    private static final class AudioSourceSpec {
        final String reciterId;
        final boolean useTranslation;
        final int bitrate;
        final int reciterDefaultBitrate;
        final String url;

        AudioSourceSpec(
                String reciterId,
                boolean useTranslation,
                int bitrate,
                int reciterDefaultBitrate,
                String url) {
            this.reciterId = reciterId;
            this.useTranslation = useTranslation;
            this.bitrate = bitrate;
            this.reciterDefaultBitrate = reciterDefaultBitrate;
            this.url = url;
        }
    }

    private static final class NextSegmentSpec {
        final int surah;
        final int verse;
        final boolean isTranslation;
        final AudioSourceSpec source;

        NextSegmentSpec(int surah, int verse, boolean isTranslation, AudioSourceSpec source) {
            this.surah = surah;
            this.verse = verse;
            this.isTranslation = isTranslation;
            this.source = source;
        }
    }

    private final Context context;
    private final UserSettings userSettings;
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();
    private MediaPlayer mediaPlayer;
    private MediaPlayer standbyPlayer;
    private NextSegmentSpec standbySpec;
    private boolean standbyPrepared = false;
    private int standbyGeneration = -1;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private TextToSpeech tts;
    private boolean ttsInitialized = false;
    private boolean ttsInitializing = false;
    private boolean isTtsSegment = false;
    private boolean isTtsSpeaking = false;
    private int pendingTtsGen = -1;
    private String pendingTtsText;
    private Locale pendingTtsLocale;

    private int currentSurah = 1;
    private int currentVerse = 1;
    private boolean isPlayingContinuous = false;
    private boolean isSubSegmentTranslation = false;
    private boolean isPrepared = false;
    private boolean pauseRequested = false;
    private boolean forceArabicOnly = false;
    private boolean memoriseMode = false;
    private long segmentStartElapsedMs = 0L;
    private int lastPreparedDurationMs = -1;
    private int playbackGeneration = 0;
    private Runnable prepareTimeoutRunnable;

    private final Set<Integer> failedBitratesForAttempt = new HashSet<>();
    private String activeAttemptReciterId = "";
    private boolean activeAttemptIsTranslation = false;
    private int activeAttemptBitrate = -1;
    private int activeAttemptReciterDefault = 64;

    public OnVerseStartedListener onVerseStarted;
    public OnSegmentChangedListener onSegmentChanged;
    public OnStateChangedListener onStateChanged;
    public OnPlaybackCompletedListener onPlaybackCompleted;
    public OnErrorListener onError;
    public OnMemoriseVerseCompletedListener onMemoriseVerseCompleted;

    public QuranAudioPlayer(Context context, UserSettings userSettings) {
        this.context = context;
        this.userSettings = userSettings;
    }

    public boolean isPlaying() {
        try {
            return (isPrepared && mediaPlayer != null && mediaPlayer.isPlaying()) || isTtsSpeaking;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isTranslationSubSegment() {
        return isSubSegmentTranslation;
    }

    public boolean isUsingTtsForCurrentSegment() {
        return isTtsSegment;
    }

    public Integer getCurrentlyPlayingVerse() {
        return (isPlaying() || mediaPlayer != null || isTtsSegment) ? currentVerse : null;
    }

    public int getCurrentSurah() {
        return currentSurah;
    }

    public boolean isPlayingContinuous() {
        return isPlayingContinuous;
    }

    public void playSingleVerse(int surahNumber, int verseNumber) {
        if (currentSurah == surahNumber && currentVerse == verseNumber && isPlaying() && !memoriseMode) {
            pause();
            return;
        }
        memoriseMode = false;
        forceArabicOnly = false;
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
        memoriseMode = false;
        forceArabicOnly = false;
        safeReleasePlayer();
        playbackGeneration++;
        pauseRequested = false;
        isPlayingContinuous = true;
        currentSurah = surahNumber;
        currentVerse = startVerse;
        isSubSegmentTranslation = (userSettings.getAudioRecitationMode() == MODE_TRANSLATION_ONLY);
        playCurrentVerseAudio();
    }

    public void setMemoriseMode(boolean enabled) {
        this.memoriseMode = enabled;
        this.forceArabicOnly = enabled;
    }

    public void playVerseForMemorise(int surahNumber, int verseNumber) {
        this.memoriseMode = true;
        this.forceArabicOnly = true;
        this.isPlayingContinuous = false;
        this.pauseRequested = false;
        this.isSubSegmentTranslation = false;

        if (standbyPlayer != null
                && standbySpec != null
                && standbyGeneration == playbackGeneration
                && standbySpec.surah == surahNumber
                && standbySpec.verse == verseNumber
                && !standbySpec.isTranslation) {
            promoteStandbyPlayer(standbySpec);
            return;
        }

        safeReleasePlayer();
        playbackGeneration++;
        currentSurah = surahNumber;
        currentVerse = verseNumber;
        playCurrentVerseAudio();
    }

    public void prewarmVerseForMemorise(int surahNumber, int verseNumber) {
        if (!memoriseMode || pauseRequested) return;
        int expectedGen = playbackGeneration;
        AudioSourceSpec source = resolveAudioSource(surahNumber, verseNumber, false, -1);
        NextSegmentSpec spec = new NextSegmentSpec(surahNumber, verseNumber, false, source);
        if (standbyPlayer != null
                && standbySpec != null
                && standbyGeneration == expectedGen
                && source.url.equals(standbySpec.source.url)) {
            return;
        }

        releaseStandbyPlayer();
        MediaPlayer nextMp = null;
        try {
            nextMp = createConfiguredPlayer(source.url);
            final MediaPlayer candidate = nextMp;
            nextMp.setOnPreparedListener(preparedMp -> {
                if (expectedGen != playbackGeneration || candidate != standbyPlayer) {
                    releaseMediaPlayerSafely(preparedMp);
                    return;
                }
                standbyPrepared = true;
                Log.d(TAG, "Prewarmed memorise audio: " + source.url);
            });
            nextMp.setOnErrorListener((errorMp, what, extra) -> {
                if (candidate == standbyPlayer) {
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
        }
    }

    public void pause() {
        final int gen = playbackGeneration;
        pauseRequested = true;
        cancelPrepareTimeout();
        try {
            if (isTtsSegment) {
                stopTtsUtterance();
                postStateChanged(gen, false, false);
                return;
            }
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
            if (isTtsSegment) {
                playCurrentVerseAudio();
                return;
            }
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
        stopTtsUtterance();
        isTtsSegment = false;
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
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception e) {
                Log.w(TAG, "Error shutting down TTS", e);
            }
            tts = null;
            ttsInitialized = false;
            ttsInitializing = false;
        }
        onVerseStarted = null;
        onSegmentChanged = null;
        onStateChanged = null;
        onPlaybackCompleted = null;
        onError = null;
        onMemoriseVerseCompleted = null;
    }

    private boolean isTranslationSegment(boolean isTranslation) {
        if (forceArabicOnly) return false;
        int mode = userSettings.getAudioRecitationMode();
        return (mode == MODE_TRANSLATION_ONLY) || (mode == MODE_BOTH && isTranslation);
    }

    /**
     * When "Speak displayed translation" (TTS fallback) is enabled, checks whether a recorded
     * translation voice exists for the user's selected written translation.
     * Returns the matching reciter identifier, or null if device TTS should be used instead.
     */
    private String resolveMatchingRecordedTranslationReciter(String transKey) {
        TranslationEdition edition = TranslationEdition.findByKey(transKey);
        if (edition == null || edition.audioReciterId == null) {
            return null;
        }
        List<Reciter> reciters = ReciterCatalogRepository.getTranslationReciters(context);
        for (Reciter r : reciters) {
            if (edition.audioReciterId.equalsIgnoreCase(r.identifier)) {
                return r.identifier;
            }
        }
        return null;
    }

    private boolean shouldUseTtsForSegment(boolean isTranslation) {
        if (!isTranslationSegment(isTranslation)) return false;
        if (!userSettings.isTranslationTtsEnabled()) return false;
        return resolveMatchingRecordedTranslationReciter(userSettings.getTranslation()) == null;
    }

    private AudioSourceSpec resolveAudioSource(int surah, int verse, boolean isTranslation, int overrideBitrate) {
        int globalVerse = getGlobalVerseIndex(surah, verse);
        boolean useTranslation = isTranslationSegment(isTranslation);
        String reciterId;
        if (useTranslation) {
            if (userSettings.isTranslationTtsEnabled()) {
                String matched = resolveMatchingRecordedTranslationReciter(userSettings.getTranslation());
                reciterId = matched != null ? matched : userSettings.getTranslationReciterIdentifier();
            } else {
                reciterId = userSettings.getTranslationReciterIdentifier();
            }
        } else {
            reciterId = userSettings.getReciterIdentifier();
        }
        Reciter reciter = ReciterCatalogRepository.findReciterById(context, reciterId);
        String resolvedReciterId = reciter.identifier;
        int preferred = useTranslation
                ? userSettings.getTranslationBitrate()
                : userSettings.getArabicBitrate();
        int bitrate = overrideBitrate > 0
                ? overrideBitrate
                : ReciterCatalogRepository.resolveBitrateForPlayback(context, resolvedReciterId, preferred, reciter.bitrate);
        if (overrideBitrate <= 0 && bitrate != preferred) {
            if (useTranslation) {
                userSettings.setTranslationBitrate(bitrate);
            } else {
                userSettings.setArabicBitrate(bitrate);
            }
        }
        String url = "https://cdn.islamic.network/quran/audio/" + bitrate + "/" + resolvedReciterId + "/" + globalVerse + ".mp3";
        return new AudioSourceSpec(resolvedReciterId, useTranslation, bitrate, reciter.bitrate, url);
    }

    private void recordActiveAttempt(AudioSourceSpec source) {
        activeAttemptReciterId = source.reciterId;
        activeAttemptIsTranslation = source.useTranslation;
        activeAttemptBitrate = source.bitrate;
        activeAttemptReciterDefault = source.reciterDefaultBitrate;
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
                    resolveAudioSource(currentSurah, currentVerse, true, -1));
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
                    resolveAudioSource(currentSurah, nextVerse, nextIsTrans, -1));
        }

        if (userSettings.isAutoplayNextSurah() && currentSurah > 0 && currentSurah < 114) {
            int nextSurah = currentSurah + 1;
            return new NextSegmentSpec(
                    nextSurah,
                    1,
                    nextIsTrans,
                    resolveAudioSource(nextSurah, 1, nextIsTrans, -1));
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
            try {
                lastPreparedDurationMs = preparedMp.getDuration();
            } catch (Exception ignored) {
                lastPreparedDurationMs = -1;
            }
            segmentStartElapsedMs = android.os.SystemClock.elapsedRealtime();
            preparedMp.start();
            postStateChanged(gen, true, false);
            if (!memoriseMode) {
                prewarmNextSegment(gen);
            }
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
            Log.e(TAG, "MediaPlayer error: what=" + what + " extra=" + extra
                    + " reciter=" + activeAttemptReciterId + " bitrate=" + activeAttemptBitrate);
            handlePlaybackErrorWithFallback(gen, what);
            return true;
        });
    }

    private void handlePlaybackErrorWithFallback(int gen, int what) {
        if (activeAttemptBitrate > 0) {
            failedBitratesForAttempt.add(activeAttemptBitrate);
        }
        safeReleasePlayer();
        final String reciterId = activeAttemptReciterId;
        final boolean isTrans = activeAttemptIsTranslation;
        final int reciterDefault = activeAttemptReciterDefault;
        final int verseAtStart = currentVerse;
        final boolean segmentAtStart = isSubSegmentTranslation;

        if (reciterId == null || reciterId.isEmpty()) {
            mainHandler.post(() -> {
                if (gen != playbackGeneration) return;
                if (onError != null) onError.onError("Audio stream unavailable (code " + what + ")");
                if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
            });
            return;
        }

        mainHandler.post(() -> {
            if (gen != playbackGeneration) return;
            if (onStateChanged != null) onStateChanged.onStateChanged(false, true);
        });

        ReciterCatalogRepository.probeBitratesStrict(context, reciterId, available -> {
            if (gen != playbackGeneration || pauseRequested) return;
            int preferred = isTrans
                    ? userSettings.getTranslationBitrate()
                    : userSettings.getArabicBitrate();
            int nextBitrate = ReciterCatalogRepository.pickNextFallbackBitrate(
                    preferred,
                    reciterDefault,
                    available,
                    failedBitratesForAttempt);
            if (nextBitrate > 0) {
                Log.i(TAG, "Falling back to bitrate " + nextBitrate + " kbps for " + reciterId);
                if (isTrans) {
                    userSettings.setTranslationBitrate(nextBitrate);
                } else {
                    userSettings.setArabicBitrate(nextBitrate);
                }
                startStreamingVerse(gen, currentSurah, verseAtStart, segmentAtStart, nextBitrate);
            } else {
                if (onError != null) onError.onError("Audio stream unavailable (code " + what + ")");
                if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
            }
        });
    }

    private void prewarmNextSegment(int expectedGen) {
        if (expectedGen != playbackGeneration || pauseRequested) return;
        NextSegmentSpec spec = resolveNextSegmentSpec();
        if (spec == null || shouldUseTtsForSegment(spec.isTranslation)) return;
        if (standbyPlayer != null
                && standbySpec != null
                && standbyGeneration == expectedGen
                && spec.source.url.equals(standbySpec.source.url)) {
            return;
        }

        releaseStandbyPlayer();
        MediaPlayer nextMp = null;
        try {
            nextMp = createConfiguredPlayer(spec.source.url);
            final MediaPlayer candidate = nextMp;
            nextMp.setOnPreparedListener(preparedMp -> {
                if (expectedGen != playbackGeneration || candidate != standbyPlayer) {
                    releaseMediaPlayerSafely(preparedMp);
                    return;
                }
                standbyPrepared = true;
                Log.d(TAG, "Prewarmed next audio: " + spec.source.url);
            });
            nextMp.setOnErrorListener((errorMp, what, extra) -> {
                if (candidate == standbyPlayer) {
                    Log.w(TAG, "Standby prewarm error: what=" + what + " url=" + spec.source.url);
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
        failedBitratesForAttempt.clear();
        recordActiveAttempt(spec.source);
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
                try {
                    lastPreparedDurationMs = promoted.getDuration();
                } catch (Exception ignored) {
                    lastPreparedDurationMs = -1;
                }
                segmentStartElapsedMs = android.os.SystemClock.elapsedRealtime();
                promoted.start();
                postStateChanged(gen, true, false);
                if (!memoriseMode) {
                    prewarmNextSegment(gen);
                }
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
        failedBitratesForAttempt.clear();

        if (shouldUseTtsForSegment(segmentAtStart)) {
            playTranslationViaTts(gen, currentSurah, verseAtStart, segmentAtStart);
            return;
        }

        mainHandler.post(() -> {
            if (gen != playbackGeneration) return;
            if (onVerseStarted != null) onVerseStarted.onVerseStarted(verseAtStart);
            if (onSegmentChanged != null) onSegmentChanged.onSegmentChanged(segmentAtStart);
            if (onStateChanged != null) onStateChanged.onStateChanged(false, true);
        });

        startStreamingVerse(gen, currentSurah, verseAtStart, segmentAtStart, -1);
    }

    private void startStreamingVerse(
            int gen,
            int surah,
            int verseAtStart,
            boolean segmentAtStart,
            int overrideBitrate) {
        if (gen != playbackGeneration) return;
        AudioSourceSpec source = resolveAudioSource(surah, verseAtStart, segmentAtStart, overrideBitrate);
        recordActiveAttempt(source);
        Log.d(TAG, "Streaming audio from: " + source.url);

        MediaPlayer mp = null;
        try {
            safeReleasePlayer();
            mp = createConfiguredPlayer(source.url);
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
        if (memoriseMode && onMemoriseVerseCompleted != null) {
            long durationMs = lastPreparedDurationMs > 0
                    ? lastPreparedDurationMs
                    : Math.max(0L, android.os.SystemClock.elapsedRealtime() - segmentStartElapsedMs);
            lastPreparedDurationMs = -1;
            int completedSurah = currentSurah;
            int completedVerse = currentVerse;
            releaseActivePlayerOnly();
            onMemoriseVerseCompleted.onMemoriseVerseCompleted(completedSurah, completedVerse, durationMs);
            return;
        }

        NextSegmentSpec spec = resolveNextSegmentSpec();
        if (spec == null) {
            stop();
            postPlaybackCompleted(playbackGeneration);
            return;
        }

        if (standbyPlayer != null
                && standbySpec != null
                && standbyGeneration == playbackGeneration
                && spec.source.url.equals(standbySpec.source.url)) {
            promoteStandbyPlayer(spec);
            return;
        }

        releaseStandbyPlayer();
        currentSurah = spec.surah;
        currentVerse = spec.verse;
        isSubSegmentTranslation = spec.isTranslation;
        playCurrentVerseAudio();
    }

    private void stopTtsUtterance() {
        isTtsSpeaking = false;
        pendingTtsGen = -1;
        pendingTtsText = null;
        pendingTtsLocale = null;
        if (tts != null) {
            try {
                tts.stop();
            } catch (Exception e) {
                Log.w(TAG, "Error stopping TTS", e);
            }
        }
    }

    private Locale resolveLocaleForTranslation(String transKey) {
        TranslationEdition edition = TranslationEdition.findByKey(transKey);
        return (edition != null && edition.ttsLocale != null) ? edition.ttsLocale : Locale.US;
    }

    private void playTranslationViaTts(int gen, int surah, int verseNumber, boolean segmentAtStart) {
        safeReleasePlayer();
        isTtsSegment = true;

        mainHandler.post(() -> {
            if (gen != playbackGeneration) return;
            if (onVerseStarted != null) onVerseStarted.onVerseStarted(verseNumber);
            if (onSegmentChanged != null) onSegmentChanged.onSegmentChanged(segmentAtStart);
            if (onStateChanged != null) onStateChanged.onStateChanged(false, true);
        });

        final String transKey = userSettings.getTranslation();
        dbExecutor.execute(() -> {
            Verse verse = QuranDatabaseHelper.getInstance(context)
                    .getVerseBySurahAndNumber(surah, verseNumber);
            String text = verse != null ? verse.getTranslation(transKey) : "";
            Locale locale = resolveLocaleForTranslation(transKey);
            mainHandler.post(() -> {
                if (gen != playbackGeneration || pauseRequested) return;
                if (text == null || text.trim().isEmpty()) {
                    if (onError != null) onError.onError("No translation text available for TTS");
                    if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
                    return;
                }
                dispatchTtsUtterance(gen, text, locale);
            });
        });
    }

    private void dispatchTtsUtterance(int gen, String text, Locale locale) {
        if (tts != null && ttsInitialized) {
            speakWithInitializedTts(gen, text, locale);
            return;
        }
        pendingTtsGen = gen;
        pendingTtsText = text;
        pendingTtsLocale = locale;
        if (ttsInitializing) return;

        ttsInitializing = true;
        tts = new TextToSpeech(context.getApplicationContext(), status -> mainHandler.post(() -> {
            ttsInitializing = false;
            if (status == TextToSpeech.SUCCESS && tts != null) {
                ttsInitialized = true;
                tts.setAudioAttributes(new AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build());
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {
                        int uttGen = parseUtteranceGen(utteranceId);
                        mainHandler.post(() -> {
                            if (uttGen != playbackGeneration || pauseRequested) return;
                            isTtsSpeaking = true;
                            if (onStateChanged != null) onStateChanged.onStateChanged(true, false);
                            prewarmNextSegment(uttGen);
                        });
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        int uttGen = parseUtteranceGen(utteranceId);
                        mainHandler.post(() -> {
                            if (uttGen != playbackGeneration) return;
                            isTtsSpeaking = false;
                            handleVerseCompleted();
                        });
                    }

                    @Override
                    public void onError(String utteranceId) {
                        int uttGen = parseUtteranceGen(utteranceId);
                        mainHandler.post(() -> {
                            if (uttGen != playbackGeneration) return;
                            isTtsSpeaking = false;
                            if (onError != null) onError.onError("Device TTS failed to speak translation");
                            if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
                        });
                    }
                });
                if (pendingTtsGen == playbackGeneration && !pauseRequested && pendingTtsText != null) {
                    String pText = pendingTtsText;
                    Locale pLocale = pendingTtsLocale;
                    int pGen = pendingTtsGen;
                    pendingTtsText = null;
                    pendingTtsLocale = null;
                    pendingTtsGen = -1;
                    speakWithInitializedTts(pGen, pText, pLocale);
                }
            } else {
                ttsInitialized = false;
                if (gen == playbackGeneration) {
                    if (onError != null) onError.onError("Device TTS engine unavailable");
                    if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
                }
            }
        }));
    }

    private void speakWithInitializedTts(int gen, String text, Locale locale) {
        if (tts == null || gen != playbackGeneration || pauseRequested) return;
        try {
            int langResult = tts.setLanguage(locale);
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.w(TAG, "TTS language not fully supported for locale " + locale + ", using default");
            }
            String utteranceId = "verse_tts_" + gen;
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId);
        } catch (Exception e) {
            Log.e(TAG, "TTS speak failed", e);
            isTtsSpeaking = false;
            if (onError != null) onError.onError("Device TTS failed to speak translation");
            if (onStateChanged != null) onStateChanged.onStateChanged(false, false);
        }
    }

    private static int parseUtteranceGen(String utteranceId) {
        if (utteranceId == null || !utteranceId.startsWith("verse_tts_")) return -1;
        try {
            return Integer.parseInt(utteranceId.substring("verse_tts_".length()));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
