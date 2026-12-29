package com.miqu.android.services.voice;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteCallbackList;
import android.os.RemoteException;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.k2fsa.sherpa.onnx.EndpointConfig;
import com.k2fsa.sherpa.onnx.EndpointRule;
import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.GenerationConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import com.miqu.android.services.aidl.IMiquVoiceCallback;
import com.miqu.android.services.aidl.IMiquVoiceService;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared Android voice host owned by Miqu Services.
 *
 * Engine priority:
 * - TTS: sherpa-onnx KittenTTS micro v0.8 (Apache-2.0, lexicon, zero espeak-ng) -> Android System TTS fallback.
 * - STT: sherpa-onnx Moonshine Base (MIT, highest accuracy) -> sherpa-onnx Zipformer/Kroko
 *        (streaming) -> Android SpeechRecognizer fallback.
 */
public class MiquVoiceService extends Service {
    private static final String TAG = "MiquVoiceService";
    private static final String CHANNEL_ID = "miqu_voice_channel";
    private static final int NOTIFICATION_ID = 4201;
    private static final long IDLE_UNLOAD_MS = 3L * 60L * 1000L;
    private static final int MAX_TTS_CHUNK_CHARS = 180;
    private static final String[] TTS_ONES = {
        "", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
        "seventeen", "eighteen", "nineteen"
    };
    private static final String[] TTS_TENS = {
        "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
    };
    private static final String[] TTS_DIGITS = {
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"
    };
    private static final int STT_SAMPLE_RATE = 16000;
    private static final int MAX_OFFLINE_RECORD_SAMPLES = STT_SAMPLE_RATE * 20;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ttsExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService sttExecutor = Executors.newSingleThreadExecutor();
    private final RemoteCallbackList<IMiquVoiceCallback> callbacks = new RemoteCallbackList<>();

    private final AtomicBoolean stopTtsFlag = new AtomicBoolean(false);
    private final AtomicBoolean stopSttFlag = new AtomicBoolean(false);
    private final AtomicBoolean cancelSttFlag = new AtomicBoolean(false);
    private final AtomicBoolean ttsActive = new AtomicBoolean(false);
    private final AtomicBoolean sttActive = new AtomicBoolean(false);

    // Offline sherpa-onnx engines (lazy-loaded)
    private OfflineTts sherpaTts;
    private OfflineRecognizer moonshineStt;
    private OnlineRecognizer zipformerStt;
    private volatile AudioTrack activeTrack;
    private volatile AudioRecord activeRecord;

    // Zero-overlay PCM session streamed from caller UID (Watch, Thalamus)
    private final Object pcmLock = new Object();
    private ByteArrayOutputStream pcmBuffer;
    private String pcmRequestId;
    private static final int MAX_PCM_BYTES = MAX_OFFLINE_RECORD_SAMPLES * 2;

    // Platform fallback engines (strictly encapsulated inside Miqu Services)
    private TextToSpeech systemTts;
    private boolean systemTtsReady = false;
    private SpeechRecognizer systemRecognizer;
    private String pendingSystemSpeakId;
    private String pendingSystemSpeakText;
    private String pendingSystemSpeakLang;
    private boolean pendingSystemSpeakFlush;
    private String activeListenRequestId;

    private final Runnable idleUnloadRunnable = () -> {
        ttsExecutor.execute(() -> {
            if (sherpaTts != null) {
                sherpaTts.release();
                sherpaTts = null;
                Log.i(TAG, "Unloaded idle KittenTTS");
            }
        });
        sttExecutor.execute(() -> {
            if (moonshineStt != null) {
                moonshineStt.release();
                moonshineStt = null;
                Log.i(TAG, "Unloaded idle Moonshine STT");
            }
            if (zipformerStt != null) {
                zipformerStt.release();
                zipformerStt = null;
                Log.i(TAG, "Unloaded idle Zipformer STT");
            }
        });
    };

    private final IMiquVoiceService.Stub binder = new IMiquVoiceService.Stub() {
        @Override
        public void registerCallback(IMiquVoiceCallback callback) {
            if (callback != null) callbacks.register(callback);
        }

        @Override
        public void unregisterCallback(IMiquVoiceCallback callback) {
            if (callback != null) callbacks.unregister(callback);
        }

        @Override
        public void speak(String requestId, String text, String languageTag, boolean flush) {
            if (text == null || text.trim().isEmpty()) {
                dispatchSpeakError(requestId, "Empty text");
                return;
            }
            touchIdleTimer();
            String safeId = requestId != null ? requestId : ("utt_" + System.nanoTime());
            if (hasKittenModel()) {
                speakWithSherpa(safeId, text, flush);
            } else {
                speakWithSystemFallback(safeId, text, languageTag, flush);
            }
        }

        @Override
        public void stopSpeaking() {
            stopTtsFlag.set(true);
            ttsActive.set(false);
            updateForegroundState();
            AudioTrack t = activeTrack;
            if (t != null) {
                try {
                    t.pause();
                    t.flush();
                } catch (Exception ignored) {}
            }
            mainHandler.post(() -> {
                pendingSystemSpeakText = null;
                if (systemTts != null) {
                    try {
                        systemTts.stop();
                    } catch (Exception ignored) {}
                }
            });
        }

        @Override
        public void startListening(String requestId, String languageTag) {
            touchIdleTimer();
            String safeId = requestId != null ? requestId : ("stt_" + System.nanoTime());
            if (ContextCompat.checkSelfPermission(MiquVoiceService.this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                dispatchListenError(safeId, "Grant Microphone permission inside Miqu Services -> Voice & AI Models");
                return;
            }
            if (hasMoonshineModel()) {
                listenWithMoonshine(safeId);
            } else if (hasZipformerModel()) {
                listenWithZipformer(safeId);
            } else {
                listenWithSystemFallback(safeId, languageTag);
            }
        }

        @Override
        public void stopListening() {
            cancelSttFlag.set(false);
            stopSttFlag.set(true);
            sttActive.set(false);
            updateForegroundState();
            AudioRecord r = activeRecord;
            if (r != null) {
                try {
                    r.stop();
                } catch (Exception ignored) {}
            }
            mainHandler.post(() -> {
                if (systemRecognizer != null) {
                    try {
                        systemRecognizer.stopListening();
                    } catch (Exception ignored) {}
                }
            });
        }

        @Override
        public void cancelListening() {
            cancelSttFlag.set(true);
            stopSttFlag.set(true);
            sttActive.set(false);
            updateForegroundState();
            synchronized (pcmLock) {
                pcmBuffer = null;
                pcmRequestId = null;
            }
            AudioRecord r = activeRecord;
            if (r != null) {
                try {
                    r.stop();
                } catch (Exception ignored) {}
            }
            final String cancelledId = activeListenRequestId;
            mainHandler.post(() -> {
                if (systemRecognizer != null) {
                    try {
                        systemRecognizer.cancel();
                    } catch (Exception ignored) {}
                }
                if (cancelledId != null) {
                    dispatchListenError(cancelledId, "");
                }
            });
        }

        @Override
        public void startPcmSession(String requestId, String languageTag) {
            touchIdleTimer();
            String safeId = requestId != null ? requestId : ("pcm_" + System.nanoTime());
            if (!hasMoonshineModel() && !hasZipformerModel()) {
                dispatchListenError(safeId, "Download Moonshine Base STT in Miqu Services -> Voice & AI Models");
                return;
            }
            cancelSttFlag.set(false);
            stopSttFlag.set(false);
            activeListenRequestId = safeId;
            synchronized (pcmLock) {
                pcmRequestId = safeId;
                pcmBuffer = new ByteArrayOutputStream(STT_SAMPLE_RATE * 2 * 6);
            }
            dispatchListenReady(safeId);
        }

        @Override
        public void pushPcmChunk(String requestId, byte[] pcm16Le) {
            if (pcm16Le == null || pcm16Le.length == 0 || cancelSttFlag.get()) return;
            synchronized (pcmLock) {
                if (pcmBuffer == null || requestId == null || !requestId.equals(pcmRequestId)) return;
                int remaining = MAX_PCM_BYTES - pcmBuffer.size();
                if (remaining <= 0) return;
                pcmBuffer.write(pcm16Le, 0, Math.min(pcm16Le.length, remaining));
            }
        }

        @Override
        public void finishPcmSession(String requestId) {
            String safeId = requestId != null ? requestId : "";
            byte[] raw;
            synchronized (pcmLock) {
                if (pcmBuffer == null || !safeId.equals(pcmRequestId)) {
                    return;
                }
                raw = pcmBuffer.toByteArray();
                pcmBuffer = null;
                pcmRequestId = null;
            }
            decodePcmSession(safeId, raw);
        }

        @Override
        public String getStatusJson() {
            try {
                JSONObject o = new JSONObject();
                boolean kittenOk = hasKittenModel();
                boolean oldKokoro = new File(getModelsRoot(), "kokoro").isDirectory();
                o.put("tts_backend", kittenOk
                        ? "sherpa-onnx (KittenTTS micro)"
                        : "Android System TTS (fallback)");
                String sttName = hasMoonshineModel()
                        ? "sherpa-onnx (Moonshine Base)"
                        : (hasZipformerModel() ? "sherpa-onnx (Zipformer/Kroko)" : "Android SpeechRecognizer (fallback)");
                o.put("stt_backend", sttName);
                o.put("kitten_installed", kittenOk);
                o.put("kokoro_legacy_present", oldKokoro);
                o.put("moonshine_installed", hasMoonshineModel());
                o.put("zipformer_installed", hasZipformerModel());
                o.put("models_dir", getModelsRoot().getAbsolutePath());
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(idleUnloadRunnable);
        stopTtsFlag.set(true);
        stopSttFlag.set(true);
        ttsActive.set(false);
        sttActive.set(false);
        ttsExecutor.shutdownNow();
        sttExecutor.shutdownNow();
        if (sherpaTts != null) {
            sherpaTts.release();
            sherpaTts = null;
        }
        if (moonshineStt != null) {
            moonshineStt.release();
            moonshineStt = null;
        }
        if (zipformerStt != null) {
            zipformerStt.release();
            zipformerStt = null;
        }
        if (systemTts != null) {
            systemTts.stop();
            systemTts.shutdown();
            systemTts = null;
        }
        if (systemRecognizer != null) {
            systemRecognizer.destroy();
            systemRecognizer = null;
        }
        callbacks.kill();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Miqu Voice Service", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Active voice playback and speech recognition");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void updateForegroundState() {
        mainHandler.post(() -> {
            boolean wantMic = sttActive.get();
            boolean wantTts = ttsActive.get();
            if (!wantMic && !wantTts) {
                stopForeground(STOP_FOREGROUND_REMOVE);
                return;
            }
            String text = wantMic ? "Listening..." : "Speaking aloud...";
            Notification notif = new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle("Miqu Voice")
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setOngoing(true)
                    .build();
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    int type = 0;
                    if (wantTts) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
                    if (wantMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                    }
                    startForeground(NOTIFICATION_ID, notif, type);
                } else {
                    startForeground(NOTIFICATION_ID, notif);
                }
            } catch (Exception e) {
                Log.w(TAG, "Unable to promote MiquVoiceService to foreground", e);
            }
        });
    }

    public File getModelsRoot() {
        File base = getExternalFilesDir(null);
        return new File(base != null ? base : getFilesDir(), "models");
    }

    private File getKittenDir() {
        return new File(getModelsRoot(), "kitten");
    }

    private File getMoonshineDir() {
        return new File(getModelsRoot(), "moonshine");
    }

    private File getZipformerDir() {
        return new File(getModelsRoot(), "zipformer");
    }

    private boolean hasKittenModel() {
        File d = getKittenDir();
        return d.isDirectory()
                && new File(d, "model.onnx").isFile()
                && new File(d, "voices.bin").isFile()
                && new File(d, "tokens.txt").isFile()
                && (new File(d, "lexicon-en-us.txt").isFile() || new File(d, "lexicon.txt").isFile());
    }

    private boolean hasMoonshineModel() {
        File d = getMoonshineDir();
        return d.isDirectory()
                && new File(d, "encoder_model.ort").isFile()
                && new File(d, "decoder_model_merged.ort").isFile()
                && new File(d, "tokens.txt").isFile();
    }

    private boolean hasZipformerModel() {
        File d = getZipformerDir();
        return d.isDirectory()
                && findPreferredOnnx(d, "encoder") != null
                && findPreferredOnnx(d, "decoder") != null
                && findPreferredOnnx(d, "joiner") != null
                && new File(d, "tokens.txt").isFile();
    }

    @Nullable
    private static File findPreferredOnnx(File dir, String prefix) {
        File exact = new File(dir, prefix + ".onnx");
        if (exact.isFile()) return exact;
        File[] files = dir.listFiles();
        if (files == null) return null;
        File fallback = null;
        for (File f : files) {
            String n = f.getName();
            if (!f.isFile() || !n.startsWith(prefix) || !n.endsWith(".onnx")) continue;
            if (n.endsWith(".int8.onnx")) return f;
            fallback = f;
        }
        return fallback;
    }

    private void touchIdleTimer() {
        mainHandler.removeCallbacks(idleUnloadRunnable);
        mainHandler.postDelayed(idleUnloadRunnable, IDLE_UNLOAD_MS);
    }

    // -------------------------------------------------------------------------
    // TTS (KittenTTS micro primary, Android System TTS fallback)
    // -------------------------------------------------------------------------

    private void ensureSherpaTtsLoaded() {
        if (sherpaTts != null) return;
        File dir = getKittenDir();
        File model = new File(dir, "model.onnx");
        File lexicon = new File(dir, "lexicon-en-us.txt").isFile()
                ? new File(dir, "lexicon-en-us.txt") : new File(dir, "lexicon.txt");

        OfflineTtsKittenModelConfig kitten = new OfflineTtsKittenModelConfig();
        kitten.setModel(model.getAbsolutePath());
        kitten.setVoices(new File(dir, "voices.bin").getAbsolutePath());
        kitten.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
        kitten.setLexicon(lexicon.getAbsolutePath());
        kitten.setLengthScale(1.0f);

        Log.i(TAG, "Loading KittenTTS micro model=" + model.getName() + " threads=2");
        OfflineTtsModelConfig modelCfg = new OfflineTtsModelConfig();
        modelCfg.setKitten(kitten);
        modelCfg.setNumThreads(2);
        modelCfg.setProvider("cpu");

        OfflineTtsConfig cfg = new OfflineTtsConfig();
        cfg.setModel(modelCfg);
        cfg.setMaxNumSentences(1);
        cfg.setSilenceScale(0.2f);

        sherpaTts = new OfflineTts(null, cfg);
    }

    private static String intUnder1000ToWords(int n) {
        StringBuilder sb = new StringBuilder();
        if (n >= 100) {
            sb.append(TTS_ONES[n / 100]).append(" hundred");
            n %= 100;
            if (n > 0) sb.append(' ');
        }
        if (n >= 20) {
            sb.append(TTS_TENS[n / 10]);
            n %= 10;
            if (n > 0) sb.append(' ').append(TTS_ONES[n]);
        } else if (n > 0) {
            sb.append(TTS_ONES[n]);
        }
        return sb.toString();
    }

    private static String digitsToWords(String digits) {
        StringBuilder sb = new StringBuilder(digits.length() * 6);
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0) sb.append(' ');
            sb.append(TTS_DIGITS[digits.charAt(i) - '0']);
        }
        return sb.toString();
    }

    private static String integerDigitsToWords(String digits) {
        if (digits.isEmpty()) return "";
        if (digits.length() == 1) return digitsToWords(digits);
        if (digits.charAt(0) == '0' || digits.length() > 4) {
            return digitsToWords(digits);
        }
        int n = Integer.parseInt(digits);
        if (digits.length() == 4 && n >= 1900 && n <= 2099) {
            if (n == 2000) return "two thousand";
            if (n < 2000) {
                int rem = n % 100;
                if (rem == 0) return "nineteen hundred";
                if (rem < 10) return "nineteen oh " + intUnder1000ToWords(rem);
                return "nineteen " + intUnder1000ToWords(rem);
            }
            int rem = n % 100;
            if (rem < 10) return "two thousand " + intUnder1000ToWords(rem);
            return "twenty " + intUnder1000ToWords(rem);
        }
        if (n >= 1000) {
            int thousands = n / 1000;
            int rem = n % 1000;
            String out = intUnder1000ToWords(thousands) + " thousand";
            if (rem > 0) out += " " + intUnder1000ToWords(rem);
            return out;
        }
        return intUnder1000ToWords(n);
    }

    private static String normalizeTextForTts(String input) {
        StringBuilder out = new StringBuilder(input.length() + input.length() / 4);
        int len = input.length();
        int i = 0;
        while (i < len) {
            char c = input.charAt(i);
            if (c == '\r') {
                if (i + 1 < len && input.charAt(i + 1) == '\n') i++;
                out.append('\n');
                i++;
                continue;
            }
            if (c == '\n') {
                out.append('\n');
                i++;
                continue;
            }
            if ((c == '/' || c == '-') && i > 0 && i + 1 < len
                    && isAsciiDigit(input.charAt(i - 1)) && isAsciiDigit(input.charAt(i + 1))) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != ' '
                        && out.charAt(out.length() - 1) != '\n') {
                    out.append(' ');
                }
                i++;
                continue;
            }
            if (isAsciiDigit(c)) {
                if (out.length() > 0 && isAsciiLetter(out.charAt(out.length() - 1))) {
                    out.append(' ');
                }
                int start = i;
                while (i < len && isAsciiDigit(input.charAt(i))) i++;
                out.append(integerDigitsToWords(input.substring(start, i)));

                if (i + 1 < len && input.charAt(i) == '.' && isAsciiDigit(input.charAt(i + 1))) {
                    i++;
                    int fracStart = i;
                    while (i < len && isAsciiDigit(input.charAt(i))) i++;
                    out.append(" point ").append(digitsToWords(input.substring(fracStart, i)));
                }
                if (i < len && input.charAt(i) == '%') {
                    out.append(" percent");
                    i++;
                }
                if (i < len && isAsciiLetter(input.charAt(i))) {
                    out.append(' ');
                }
                continue;
            }
            if (c == ' ' || c == '\t' || c == '\f' || c == '\u000b') {
                if (out.length() > 0 && out.charAt(out.length() - 1) != ' '
                        && out.charAt(out.length() - 1) != '\n') {
                    out.append(' ');
                }
                i++;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean hasAsciiLetter(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (isAsciiLetter(s.charAt(i))) return true;
        }
        return false;
    }

    private static void pushBoundedChunk(List<String> out, String raw, int maxChars) {
        String s = raw.trim();
        if (s.isEmpty() || !hasAsciiLetter(s)) return;
        if (s.length() <= maxChars) {
            out.add(s);
            return;
        }
        int pos = 0;
        while (pos < s.length()) {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
            if (pos >= s.length()) break;
            if (s.length() - pos <= maxChars) {
                String tail = s.substring(pos).trim();
                if (hasAsciiLetter(tail)) out.add(tail);
                break;
            }
            int limit = pos + maxChars;
            int split = -1;
            for (int j = limit; j > pos + maxChars / 3; j--) {
                char prev = s.charAt(j - 1);
                if ((prev == ',' || prev == ':') && j < s.length() && s.charAt(j) == ' ') {
                    split = j;
                    break;
                }
            }
            if (split < 0) {
                for (int j = limit; j > pos; j--) {
                    if (Character.isWhitespace(s.charAt(j - 1))) {
                        split = j - 1;
                        break;
                    }
                }
            }
            if (split < 0 || split <= pos) {
                split = limit;
            }
            String piece = s.substring(pos, split).trim();
            if (hasAsciiLetter(piece)) out.add(piece);
            pos = split;
        }
    }

    private static List<String> splitForTts(String normalized, int maxChars) {
        List<String> chunks = new ArrayList<>();
        String[] lines = normalized.split("\n", -1);
        for (String line : lines) {
            StringBuilder cur = new StringBuilder();
            for (int i = 0; i < line.length(); i++) {
                char ch = line.charAt(i);
                cur.append(ch);
                boolean isSentEnd = (ch == '.' || ch == '!' || ch == '?' || ch == ';');
                boolean nextIsBoundary = (i + 1 >= line.length()
                        || Character.isWhitespace(line.charAt(i + 1)));
                if (isSentEnd && nextIsBoundary) {
                    pushBoundedChunk(chunks, cur.toString(), maxChars);
                    cur.setLength(0);
                }
            }
            if (cur.length() > 0) {
                pushBoundedChunk(chunks, cur.toString(), maxChars);
            }
        }
        return chunks;
    }

    private void speakWithSherpa(String requestId, String text, boolean flush) {
        if (flush) {
            stopTtsFlag.set(true);
            AudioTrack prev = activeTrack;
            if (prev != null) {
                try {
                    prev.pause();
                    prev.flush();
                } catch (Exception ignored) {}
            }
        }
        ttsExecutor.execute(() -> {
            stopTtsFlag.set(false);
            ttsActive.set(true);
            updateForegroundState();
            AudioTrack track = null;
            try {
                ensureSherpaTtsLoaded();
                int rate = sherpaTts.sampleRate();
                int minBuf = AudioTrack.getMinBufferSize(
                        rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
                AudioTrack.Builder trackBuilder = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(rate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                                .build())
                        .setBufferSizeInBytes(Math.max(minBuf, rate * 4 / 2))
                        .setTransferMode(AudioTrack.MODE_STREAM);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    trackBuilder.setContext(createAttributionContext("voice"));
                }
                track = trackBuilder.build();
                activeTrack = track;
                track.play();
                dispatchSpeakStart(requestId);

                GenerationConfig genCfg = new GenerationConfig();
                genCfg.setSpeed(1.0f);
                genCfg.setSid(0);
                genCfg.setSilenceScale(0.2f);

                List<String> chunks = splitForTts(normalizeTextForTts(text), MAX_TTS_CHUNK_CHARS);
                if (chunks.isEmpty()) {
                    dispatchSpeakDone(requestId);
                    return;
                }
                if (chunks.size() > 1) {
                    Log.i(TAG, "KittenTTS speaking in " + chunks.size() + " chunks");
                }

                final long synthStartMs = System.currentTimeMillis();
                final AtomicBoolean loggedFirstChunk = new AtomicBoolean(false);
                final AtomicLong framesWritten = new AtomicLong(0);
                final AudioTrack outTrack = track;
                for (String chunk : chunks) {
                    if (stopTtsFlag.get()) break;
                    sherpaTts.generateWithConfigAndCallback(chunk, genCfg, samples -> {
                        if (stopTtsFlag.get()) return 0;
                        if (samples != null && samples.length > 0) {
                            if (loggedFirstChunk.compareAndSet(false, true)) {
                                Log.i(TAG, "KittenTTS first chunk in " + (System.currentTimeMillis() - synthStartMs)
                                        + "ms (" + samples.length + " samples)");
                            }
                            int written = outTrack.write(samples, 0, samples.length, AudioTrack.WRITE_BLOCKING);
                            if (written > 0) {
                                framesWritten.addAndGet(written);
                            }
                        }
                        return 1;
                    });
                }

                // Drain buffered tail before releasing AudioTrack or firing onSpeakDone,
                // otherwise the final syllable sitting in the 500 ms ring buffer gets clipped.
                long targetFrames = framesWritten.get();
                if (!stopTtsFlag.get() && targetFrames > 0) {
                    try {
                        track.stop();
                        long played = track.getPlaybackHeadPosition() & 0xffffffffL;
                        long remainingMs = played < targetFrames
                                ? ((targetFrames - played) * 1000L) / Math.max(1, rate)
                                : 0L;
                        long deadlineMs = System.currentTimeMillis() + remainingMs + 600L;
                        while (!stopTtsFlag.get() && System.currentTimeMillis() < deadlineMs) {
                            long head = track.getPlaybackHeadPosition() & 0xffffffffL;
                            if (head >= targetFrames) break;
                            Thread.sleep(15);
                        }
                        if (!stopTtsFlag.get()) {
                            Thread.sleep(50);
                        }
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    } catch (IllegalStateException ignored) {}
                }

                dispatchSpeakDone(requestId);
            } catch (Exception e) {
                Log.e(TAG, "sherpa-onnx TTS failed", e);
                dispatchSpeakError(requestId, "sherpa-onnx TTS error: " + e.getMessage());
            } finally {
                activeTrack = null;
                ttsActive.set(false);
                updateForegroundState();
                if (track != null) {
                    try {
                        track.stop();
                        track.release();
                    } catch (Exception ignored) {}
                }
            }
        });
    }

    private void speakWithSystemFallback(String requestId, String text, String languageTag, boolean flush) {
        mainHandler.post(() -> {
            ttsActive.set(true);
            updateForegroundState();
            if (systemTts == null) {
                pendingSystemSpeakId = requestId;
                pendingSystemSpeakText = text;
                pendingSystemSpeakLang = languageTag;
                pendingSystemSpeakFlush = flush;
                systemTts = new TextToSpeech(getApplicationContext(), status -> mainHandler.post(() -> {
                    systemTtsReady = (status == TextToSpeech.SUCCESS);
                    if (!systemTtsReady) {
                        ttsActive.set(false);
                        updateForegroundState();
                        dispatchSpeakError(requestId, "System TTS unavailable");
                        return;
                    }
                    systemTts.setAudioAttributes(new AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build());
                    systemTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String utteranceId) { dispatchSpeakStart(utteranceId); }
                        @Override public void onDone(String utteranceId) {
                            ttsActive.set(false);
                            updateForegroundState();
                            dispatchSpeakDone(utteranceId);
                        }
                        @Override public void onError(String utteranceId) {
                            ttsActive.set(false);
                            updateForegroundState();
                            dispatchSpeakError(utteranceId, "System TTS error");
                        }
                    });
                    if (pendingSystemSpeakText != null) {
                        String id = pendingSystemSpeakId;
                        String t = pendingSystemSpeakText;
                        String lang = pendingSystemSpeakLang;
                        boolean fl = pendingSystemSpeakFlush;
                        pendingSystemSpeakText = null;
                        enqueueSystemSpeak(id, t, lang, fl);
                    }
                }));
                return;
            }
            if (!systemTtsReady) {
                pendingSystemSpeakId = requestId;
                pendingSystemSpeakText = text;
                pendingSystemSpeakLang = languageTag;
                pendingSystemSpeakFlush = flush;
                return;
            }
            enqueueSystemSpeak(requestId, text, languageTag, flush);
        });
    }

    private void enqueueSystemSpeak(String requestId, String text, @Nullable String languageTag, boolean flush) {
        if (systemTts == null) return;
        Locale locale = (languageTag != null && !languageTag.trim().isEmpty())
                ? Locale.forLanguageTag(languageTag.trim())
                : Locale.getDefault();
        int avail = systemTts.setLanguage(locale);
        if (avail == TextToSpeech.LANG_MISSING_DATA || avail == TextToSpeech.LANG_NOT_SUPPORTED) {
            systemTts.setLanguage(Locale.getDefault());
        }
        int mode = flush ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
        systemTts.speak(text, mode, null, requestId);
    }

    // -------------------------------------------------------------------------
    // STT (Moonshine Base primary -> Zipformer/Kroko -> Android fallback)
    // -------------------------------------------------------------------------

    private void decodePcmSession(String requestId, byte[] pcm16Le) {
        sttExecutor.execute(() -> {
            if (cancelSttFlag.get()) {
                return;
            }
            int sampleCount = pcm16Le.length / 2;
            if (sampleCount < 1600) {
                if (requestId.equals(activeListenRequestId)) activeListenRequestId = null;
                dispatchListenFinal(requestId, "");
                return;
            }
            float[] samples = new float[sampleCount];
            for (int i = 0; i < sampleCount; i++) {
                int lo = pcm16Le[i * 2] & 0xff;
                int hi = pcm16Le[i * 2 + 1];
                short s = (short) ((hi << 8) | lo);
                samples[i] = s / 32768.0f;
            }
            long t0 = System.currentTimeMillis();
            try {
                String cleaned;
                if (hasMoonshineModel()) {
                    ensureMoonshineLoaded();
                    OfflineStream stream = moonshineStt.createStream();
                    stream.acceptWaveform(samples, STT_SAMPLE_RATE);
                    moonshineStt.decode(stream);
                    String text = moonshineStt.getResult(stream).getText();
                    stream.release();
                    cleaned = text != null ? text.trim() : "";
                    Log.i(TAG, "Moonshine PCM result (" + sampleCount + " samples, "
                            + (System.currentTimeMillis() - t0) + "ms): '" + cleaned + "'");
                } else if (hasZipformerModel()) {
                    ensureZipformerLoaded();
                    OnlineStream stream = zipformerStt.createStream("");
                    stream.acceptWaveform(samples, STT_SAMPLE_RATE);
                    stream.inputFinished();
                    while (zipformerStt.isReady(stream)) {
                        zipformerStt.decode(stream);
                    }
                    String text = zipformerStt.getResult(stream).getText();
                    stream.release();
                    cleaned = text != null ? text.trim() : "";
                    Log.i(TAG, "Zipformer PCM result (" + sampleCount + " samples, "
                            + (System.currentTimeMillis() - t0) + "ms): '" + cleaned + "'");
                } else {
                    dispatchListenError(requestId, "Download Moonshine Base STT in Miqu Services -> Voice & AI Models");
                    return;
                }
                if (cancelSttFlag.get()) {
                    return;
                }
                dispatchListenFinal(requestId, cleaned);
            } catch (Exception e) {
                if (!cancelSttFlag.get()) {
                    Log.e(TAG, "PCM STT decode error", e);
                    dispatchListenError(requestId, "STT error: " + e.getMessage());
                }
            } finally {
                if (requestId.equals(activeListenRequestId)) {
                    activeListenRequestId = null;
                }
            }
        });
    }

    private AudioRecord buildAudioRecord(int bufferBytes) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new AudioRecord.Builder()
                    .setContext(createAttributionContext("voice"))
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(STT_SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build())
                    .setBufferSizeInBytes(bufferBytes)
                    .build();
        }
        return new AudioRecord(MediaRecorder.AudioSource.MIC,
                STT_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes);
    }

    private void ensureMoonshineLoaded() {
        if (moonshineStt != null) return;
        File dir = getMoonshineDir();
        Log.i(TAG, "Loading Moonshine Base STT from " + dir.getAbsolutePath());

        OfflineMoonshineModelConfig ms = new OfflineMoonshineModelConfig();
        ms.setEncoder(new File(dir, "encoder_model.ort").getAbsolutePath());
        ms.setMergedDecoder(new File(dir, "decoder_model_merged.ort").getAbsolutePath());

        OfflineModelConfig mc = new OfflineModelConfig();
        mc.setMoonshine(ms);
        mc.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
        mc.setNumThreads(2);
        mc.setProvider("cpu");

        FeatureConfig fc = new FeatureConfig();
        fc.setSampleRate(STT_SAMPLE_RATE);

        OfflineRecognizerConfig cfg = new OfflineRecognizerConfig();
        cfg.setFeatConfig(fc);
        cfg.setModelConfig(mc);
        cfg.setDecodingMethod("greedy_search");

        moonshineStt = new OfflineRecognizer(null, cfg);
    }

    private void listenWithMoonshine(String requestId) {
        stopSttFlag.set(true);
        activeListenRequestId = requestId;
        sttExecutor.execute(() -> {
            cancelSttFlag.set(false);
            stopSttFlag.set(false);
            sttActive.set(true);
            updateForegroundState();
            AudioRecord record = null;
            try {
                ensureMoonshineLoaded();
                int minBuf = AudioRecord.getMinBufferSize(
                        STT_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                record = buildAudioRecord(Math.max(minBuf, STT_SAMPLE_RATE));
                if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                    dispatchListenError(requestId, "Microphone failed to initialize");
                    return;
                }
                activeRecord = record;
                record.startRecording();
                dispatchListenReady(requestId);

                short[] pcm16 = new short[1600];
                float[] captured = new float[MAX_OFFLINE_RECORD_SAMPLES];
                int totalSamples = 0;
                boolean speechStarted = false;
                int silenceChunks = 0;
                int maxInitialSilenceChunks = 60; // ~6s waiting for speech
                int trailingSilenceChunks = 14;   // ~1.4s after speech ends
                int waitChunks = 0;

                while (!stopSttFlag.get() && totalSamples < MAX_OFFLINE_RECORD_SAMPLES) {
                    int n = record.read(pcm16, 0, pcm16.length);
                    if (n <= 0) continue;

                    double sumSq = 0.0;
                    int copyCount = Math.min(n, MAX_OFFLINE_RECORD_SAMPLES - totalSamples);
                    for (int i = 0; i < copyCount; i++) {
                        float sample = pcm16[i] / 32768.0f;
                        captured[totalSamples + i] = sample;
                        sumSq += sample * sample;
                    }
                    totalSamples += copyCount;
                    double rms = Math.sqrt(sumSq / Math.max(1, copyCount));

                    if (rms > 0.015) {
                        speechStarted = true;
                        silenceChunks = 0;
                    } else if (speechStarted) {
                        silenceChunks++;
                        if (silenceChunks >= trailingSilenceChunks) {
                            break;
                        }
                    } else {
                        waitChunks++;
                        if (waitChunks >= maxInitialSilenceChunks) {
                            break;
                        }
                    }
                }

                if (cancelSttFlag.get()) {
                    Log.i(TAG, "Moonshine STT cancelled");
                    return;
                }

                if (!speechStarted || totalSamples < 1600) {
                    dispatchListenFinal(requestId, "");
                    return;
                }

                float[] exact = Arrays.copyOf(captured, totalSamples);
                OfflineStream stream = moonshineStt.createStream();
                stream.acceptWaveform(exact, STT_SAMPLE_RATE);
                moonshineStt.decode(stream);
                String text = moonshineStt.getResult(stream).getText();
                stream.release();
                if (cancelSttFlag.get()) {
                    Log.i(TAG, "Moonshine STT cancelled during decode");
                    return;
                }
                String cleaned = text != null ? text.trim() : "";
                Log.i(TAG, "Moonshine STT result (" + totalSamples + " samples): '" + cleaned + "'");
                dispatchListenFinal(requestId, cleaned);
            } catch (Exception e) {
                if (!cancelSttFlag.get()) {
                    Log.e(TAG, "Moonshine STT error", e);
                    dispatchListenError(requestId, "Moonshine STT error: " + e.getMessage());
                }
            } finally {
                if (requestId.equals(activeListenRequestId)) {
                    activeListenRequestId = null;
                }
                activeRecord = null;
                sttActive.set(false);
                updateForegroundState();
                if (record != null) {
                    try {
                        record.stop();
                        record.release();
                    } catch (Exception ignored) {}
                }
            }
        });
    }

    private void ensureZipformerLoaded() {
        if (zipformerStt != null) return;
        File dir = getZipformerDir();
        File enc = findPreferredOnnx(dir, "encoder");
        File dec = findPreferredOnnx(dir, "decoder");
        File joi = findPreferredOnnx(dir, "joiner");
        Log.i(TAG, "Loading Zipformer/Kroko STT: enc=" + enc.getName() + " dec=" + dec.getName() + " joiner=" + joi.getName());

        OnlineTransducerModelConfig tr = new OnlineTransducerModelConfig();
        tr.setEncoder(enc.getAbsolutePath());
        tr.setDecoder(dec.getAbsolutePath());
        tr.setJoiner(joi.getAbsolutePath());

        OnlineModelConfig mc = new OnlineModelConfig();
        mc.setTransducer(tr);
        mc.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
        mc.setNumThreads(2);
        mc.setProvider("cpu");

        FeatureConfig fc = new FeatureConfig();
        fc.setSampleRate(STT_SAMPLE_RATE);

        EndpointConfig ep = new EndpointConfig();
        ep.setRule1(new EndpointRule(false, 3.0f, 0.0f));
        ep.setRule2(new EndpointRule(true, 1.6f, 0.0f));
        ep.setRule3(new EndpointRule(false, 0.0f, 20.0f));

        OnlineRecognizerConfig cfg = new OnlineRecognizerConfig();
        cfg.setFeatConfig(fc);
        cfg.setModelConfig(mc);
        cfg.setEndpointConfig(ep);
        cfg.setEnableEndpoint(true);
        cfg.setDecodingMethod("greedy_search");

        zipformerStt = new OnlineRecognizer(null, cfg);
    }

    private void listenWithZipformer(String requestId) {
        stopSttFlag.set(true);
        activeListenRequestId = requestId;
        sttExecutor.execute(() -> {
            cancelSttFlag.set(false);
            stopSttFlag.set(false);
            sttActive.set(true);
            updateForegroundState();
            AudioRecord record = null;
            OnlineStream stream = null;
            try {
                ensureZipformerLoaded();
                int minBuf = AudioRecord.getMinBufferSize(
                        STT_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                record = buildAudioRecord(Math.max(minBuf, STT_SAMPLE_RATE));
                if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                    dispatchListenError(requestId, "Microphone failed to initialize");
                    return;
                }
                activeRecord = record;
                stream = zipformerStt.createStream("");
                record.startRecording();
                dispatchListenReady(requestId);

                short[] pcm16 = new short[1600];
                float[] pcmF32 = new float[1600];
                String lastText = "";

                while (!stopSttFlag.get()) {
                    int n = record.read(pcm16, 0, pcm16.length);
                    if (n <= 0) continue;
                    for (int i = 0; i < n; i++) {
                        pcmF32[i] = pcm16[i] / 32768.0f;
                    }
                    // Fix partial-buffer bug: never pass stale tail samples from previous read.
                    float[] chunk = (n == pcm16.length) ? pcmF32 : Arrays.copyOf(pcmF32, n);
                    stream.acceptWaveform(chunk, STT_SAMPLE_RATE);
                    while (zipformerStt.isReady(stream)) {
                        zipformerStt.decode(stream);
                    }
                    String text = zipformerStt.getResult(stream).getText();
                    if (text != null && !text.equals(lastText)) {
                        lastText = text;
                        dispatchListenPartial(requestId, text);
                    }
                    if (zipformerStt.isEndpoint(stream) && !lastText.isEmpty()) {
                        Log.i(TAG, "Zipformer endpoint result: '" + lastText + "'");
                        dispatchListenFinal(requestId, lastText);
                        zipformerStt.reset(stream);
                        return;
                    }
                }
                if (cancelSttFlag.get()) {
                    Log.i(TAG, "Zipformer STT cancelled");
                    return;
                }
                stream.inputFinished();
                while (zipformerStt.isReady(stream)) {
                    zipformerStt.decode(stream);
                }
                String finalText = zipformerStt.getResult(stream).getText();
                String cleaned = (finalText != null && !finalText.isEmpty()) ? finalText : lastText;
                Log.i(TAG, "Zipformer final result: '" + cleaned + "'");
                dispatchListenFinal(requestId, cleaned);
            } catch (Exception e) {
                if (!cancelSttFlag.get()) {
                    Log.e(TAG, "Zipformer STT error", e);
                    dispatchListenError(requestId, "Zipformer STT error: " + e.getMessage());
                }
            } finally {
                if (requestId.equals(activeListenRequestId)) {
                    activeListenRequestId = null;
                }
                activeRecord = null;
                sttActive.set(false);
                updateForegroundState();
                if (stream != null) stream.release();
                if (record != null) {
                    try {
                        record.stop();
                        record.release();
                    } catch (Exception ignored) {}
                }
            }
        });
    }

    private void listenWithSystemFallback(String requestId, @Nullable String languageTag) {
        mainHandler.post(() -> {
            activeListenRequestId = requestId;
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                dispatchListenError(requestId, "Speech recognition unavailable");
                return;
            }
            sttActive.set(true);
            updateForegroundState();
            if (systemRecognizer != null) {
                systemRecognizer.destroy();
            }
            systemRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            systemRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) { dispatchListenReady(activeListenRequestId); }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onError(int error) {
                    sttActive.set(false);
                    updateForegroundState();
                    dispatchListenError(activeListenRequestId, formatSystemSpeechError(error));
                }
                @Override public void onResults(Bundle results) {
                    sttActive.set(false);
                    updateForegroundState();
                    ArrayList<String> list = results != null
                            ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                    String text = (list != null && !list.isEmpty()) ? list.get(0) : "";
                    dispatchListenFinal(activeListenRequestId, text);
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> list = partialResults != null
                            ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                    if (list != null && !list.isEmpty()) {
                        dispatchListenPartial(activeListenRequestId, list.get(0));
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });

            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            if (languageTag != null && !languageTag.trim().isEmpty() && !"device".equals(languageTag)) {
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag.trim());
            }
            systemRecognizer.startListening(intent);
        });
    }

    private static String formatSystemSpeechError(int code) {
        switch (code) {
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_NETWORK:
                return "Network required for Android speech fallback (download Moonshine STT in Miqu Services for offline use)";
            case SpeechRecognizer.ERROR_AUDIO:
                return "Microphone recording error";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "No speech heard";
            case SpeechRecognizer.ERROR_NO_MATCH:
                return "No speech detected (if using fallback, check internet or download Moonshine STT)";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "Grant Microphone permission inside Miqu Services";
            default:
                return "System speech error: " + code;
        }
    }

    private interface CallbackAction {
        void run(IMiquVoiceCallback cb) throws RemoteException;
    }

    private void broadcast(CallbackAction action) {
        mainHandler.post(() -> {
            int n = callbacks.beginBroadcast();
            try {
                for (int i = 0; i < n; i++) {
                    try {
                        action.run(callbacks.getBroadcastItem(i));
                    } catch (RemoteException ignored) {}
                }
            } finally {
                callbacks.finishBroadcast();
            }
        });
    }

    private void dispatchSpeakStart(String id) { broadcast(cb -> cb.onSpeakStart(id)); }
    private void dispatchSpeakDone(String id) { broadcast(cb -> cb.onSpeakDone(id)); }
    private void dispatchSpeakError(String id, String msg) { broadcast(cb -> cb.onSpeakError(id, msg)); }
    private void dispatchListenReady(String id) { broadcast(cb -> cb.onListenReady(id)); }
    private void dispatchListenPartial(String id, String text) { broadcast(cb -> cb.onListenPartial(id, text)); }
    private void dispatchListenFinal(String id, String text) { broadcast(cb -> cb.onListenFinal(id, text)); }
    private void dispatchListenError(String id, String msg) { broadcast(cb -> cb.onListenError(id, msg)); }
}
