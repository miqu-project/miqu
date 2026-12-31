package com.miqu.android.services.client;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicBoolean;

import com.miqu.android.services.aidl.IMiquAiCallback;
import com.miqu.android.services.aidl.IMiquAiService;
import com.miqu.android.services.aidl.IMiquOcrService;
import com.miqu.android.services.aidl.IMiquOnnxService;
import com.miqu.android.services.aidl.IMiquVoiceCallback;
import com.miqu.android.services.aidl.IMiquVoiceService;

/**
 * Shared client helper binding to Miqu Services (voice TTS/STT, generic ONNX Runtime, and OCR).
 * All Android apps use this instead of calling platform TextToSpeech, SpeechRecognizer,
 * or bundling ONNX Runtime / Tesseract directly.
 */
public final class MiquServicesClient {

    public static final String SERVICES_PACKAGE = "com.miqu.android.services";
    public static final String ACTION_VOICE_SERVICE = "com.miqu.android.services.action.VOICE_SERVICE";
    public static final String ACTION_ONNX_SERVICE = "com.miqu.android.services.action.ONNX_SERVICE";
    public static final String ACTION_OCR_SERVICE = "com.miqu.android.services.action.OCR_SERVICE";
    public static final String ACTION_AI_SERVICE = "com.miqu.android.services.action.AI_SERVICE";
    public static final String PERMISSION_USE_SERVICES = "com.miqu.android.services.permission.USE_SERVICES";
    public static final String MSG_INSTALL_REQUIRED = "Install Miqu Services to enable this feature.";
    public static final String ONNX_ERR_MODEL_NOT_LOADED = "MODEL_NOT_LOADED";
    public static final String OCR_ERR_DATA_MISSING = "OCR_DATA_MISSING";

    public interface VoiceListener {
        default void onConnected() {}
        default void onDisconnected() {}
        default void onServiceMissing() {}
        default void onSpeakStart(String requestId) {}
        default void onSpeakDone(String requestId) {}
        default void onSpeakError(String requestId, String message) {}
        default void onListenReady(String requestId) {}
        default void onListenPartial(String requestId, String text) {}
        default void onListenFinal(String requestId, String text) {}
        default void onListenError(String requestId, String message) {}
    }

    public static boolean isInstalled(@NonNull Context context) {
        try {
            context.getPackageManager().getPackageInfo(SERVICES_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public static void toastInstallRequired(@NonNull Context context) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(context.getApplicationContext(), MSG_INSTALL_REQUIRED, Toast.LENGTH_LONG).show());
    }

    public static boolean openServicesApp(@NonNull Context context) {
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(SERVICES_PACKAGE);
        if (launch == null) {
            toastInstallRequired(context);
            return false;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(launch);
        return true;
    }

    public static final class VoiceConnection {
        private static final int CAPTURE_SAMPLE_RATE = 16000;
        private static final int CAPTURE_MAX_SAMPLES = CAPTURE_SAMPLE_RATE * 20;

        private final Context appContext;
        private final VoiceListener listener;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());
        private final AtomicBoolean stopCaptureFlag = new AtomicBoolean(false);
        private final AtomicBoolean cancelCaptureFlag = new AtomicBoolean(false);
        private volatile AudioRecord activeCaptureRecord;
        private IMiquVoiceService service;
        private boolean bound = false;
        private boolean closed = false;

        private final IMiquVoiceCallback callback = new IMiquVoiceCallback.Stub() {
            @Override public void onSpeakStart(String id) { mainHandler.post(() -> listener.onSpeakStart(id)); }
            @Override public void onSpeakDone(String id) { mainHandler.post(() -> listener.onSpeakDone(id)); }
            @Override public void onSpeakError(String id, String msg) { mainHandler.post(() -> listener.onSpeakError(id, msg)); }
            @Override public void onListenReady(String id) { mainHandler.post(() -> listener.onListenReady(id)); }
            @Override public void onListenPartial(String id, String text) { mainHandler.post(() -> listener.onListenPartial(id, text)); }
            @Override public void onListenFinal(String id, String text) { mainHandler.post(() -> listener.onListenFinal(id, text)); }
            @Override public void onListenError(String id, String msg) { mainHandler.post(() -> listener.onListenError(id, msg)); }
        };

        private final ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                if (closed) return;
                service = IMiquVoiceService.Stub.asInterface(binder);
                try {
                    service.registerCallback(callback);
                } catch (RemoteException ignored) {}
                mainHandler.post(listener::onConnected);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                service = null;
                if (!closed) {
                    mainHandler.post(listener::onDisconnected);
                }
            }
        };

        public VoiceConnection(@NonNull Context context, @NonNull VoiceListener listener) {
            this.appContext = context.getApplicationContext();
            this.listener = listener;
        }

        public boolean bind() {
            if (closed) return false;
            if (!isInstalled(appContext)) {
                listener.onServiceMissing();
                return false;
            }
            if (bound) return true;
            Intent intent = new Intent(ACTION_VOICE_SERVICE);
            intent.setPackage(SERVICES_PACKAGE);
            try {
                bound = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE);
                if (!bound) {
                    listener.onServiceMissing();
                }
                return bound;
            } catch (SecurityException se) {
                listener.onSpeakError("", "Miqu Services signature permission denied");
                return false;
            }
        }

        public boolean isConnected() {
            return service != null;
        }

        public void speak(@NonNull String requestId, @NonNull String text, @Nullable String langTag, boolean flush) {
            IMiquVoiceService s = service;
            if (s == null) {
                listener.onSpeakError(requestId, MSG_INSTALL_REQUIRED);
                return;
            }
            try {
                s.speak(requestId, text, langTag != null ? langTag : "", flush);
            } catch (RemoteException e) {
                listener.onSpeakError(requestId, "Voice service error: " + e.getMessage());
            }
        }

        public void stopSpeaking() {
            IMiquVoiceService s = service;
            if (s != null) {
                try {
                    s.stopSpeaking();
                } catch (RemoteException ignored) {}
            }
        }

        public void startListening(@NonNull String requestId, @Nullable String langTag) {
            IMiquVoiceService s = service;
            if (s == null) {
                listener.onListenError(requestId, MSG_INSTALL_REQUIRED);
                return;
            }
            try {
                s.startListening(requestId, langTag != null ? langTag : "");
            } catch (RemoteException e) {
                listener.onListenError(requestId, "Voice service error: " + e.getMessage());
            }
        }

        /**
         * Opens Miqu Services' translucent foreground listening sheet so Android 14–16
         * grants foreground microphone access even when called from Watch / Thalamus.
         */
        /**
         * Captures 16 kHz mono PCM16 directly in the caller's foreground UID (zero overlay UI)
         * and streams chunks over AIDL to Miqu Services for Moonshine / Zipformer decoding.
         */
        public void startCapturing(@NonNull String requestId, @Nullable String langTag) {
            IMiquVoiceService s = service;
            if (s == null) {
                listener.onListenError(requestId, MSG_INSTALL_REQUIRED);
                return;
            }
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                listener.onListenError(requestId, "Microphone permission required");
                return;
            }
            AudioRecord prev = activeCaptureRecord;
            if (prev != null) {
                cancelCaptureFlag.set(true);
                stopCaptureFlag.set(true);
                try { prev.stop(); } catch (Exception ignored) {}
            }
            cancelCaptureFlag.set(false);
            stopCaptureFlag.set(false);

            Thread captureThread = new Thread(() -> {
                AudioRecord record = null;
                boolean sessionStarted = false;
                try {
                    s.startPcmSession(requestId, langTag != null ? langTag : "");
                    sessionStarted = true;

                    int minBuf = AudioRecord.getMinBufferSize(
                            CAPTURE_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                    record = new AudioRecord(
                            MediaRecorder.AudioSource.MIC,
                            CAPTURE_SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            Math.max(minBuf, CAPTURE_SAMPLE_RATE));
                    if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                        s.cancelListening();
                        mainHandler.post(() -> listener.onListenError(requestId, "Microphone failed to initialize"));
                        return;
                    }
                    activeCaptureRecord = record;
                    record.startRecording();

                    short[] pcm16 = new short[1600]; // 100 ms chunks
                    ArrayDeque<byte[]> preRoll = new ArrayDeque<>(4);
                    int totalSamples = 0;
                    boolean speechStarted = false;
                    int silenceChunks = 0;
                    int waitChunks = 0;
                    final int maxInitialSilenceChunks = 60; // ~6.0 s
                    final int trailingSilenceChunks = 14;   // ~1.4 s

                    while (!stopCaptureFlag.get() && !cancelCaptureFlag.get() && totalSamples < CAPTURE_MAX_SAMPLES) {
                        int n = record.read(pcm16, 0, pcm16.length);
                        if (n <= 0) continue;

                        double sumSq = 0.0;
                        byte[] chunkBytes = new byte[n * 2];
                        for (int i = 0; i < n; i++) {
                            short sample = pcm16[i];
                            chunkBytes[i * 2] = (byte) (sample & 0xff);
                            chunkBytes[i * 2 + 1] = (byte) ((sample >> 8) & 0xff);
                            float f = sample / 32768.0f;
                            sumSq += f * f;
                        }
                        double rms = Math.sqrt(sumSq / n);

                        if (!speechStarted) {
                            if (rms > 0.015) {
                                speechStarted = true;
                                silenceChunks = 0;
                                while (!preRoll.isEmpty()) {
                                    byte[] pr = preRoll.pollFirst();
                                    if (pr != null) {
                                        s.pushPcmChunk(requestId, pr);
                                        totalSamples += pr.length / 2;
                                    }
                                }
                                s.pushPcmChunk(requestId, chunkBytes);
                                totalSamples += n;
                            } else {
                                if (preRoll.size() >= 3) preRoll.pollFirst();
                                preRoll.addLast(chunkBytes);
                                waitChunks++;
                                if (waitChunks >= maxInitialSilenceChunks) break;
                            }
                        } else {
                            s.pushPcmChunk(requestId, chunkBytes);
                            totalSamples += n;
                            if (rms > 0.015) {
                                silenceChunks = 0;
                            } else {
                                silenceChunks++;
                                if (silenceChunks >= trailingSilenceChunks) break;
                            }
                        }
                    }

                    if (cancelCaptureFlag.get()) {
                        s.cancelListening();
                    } else if (speechStarted && totalSamples >= 1600) {
                        s.finishPcmSession(requestId);
                    } else {
                        s.cancelListening();
                        mainHandler.post(() -> listener.onListenFinal(requestId, ""));
                    }
                } catch (Exception e) {
                    if (sessionStarted && !cancelCaptureFlag.get()) {
                        try { s.cancelListening(); } catch (RemoteException ignored) {}
                    }
                    if (!cancelCaptureFlag.get()) {
                        String msg = e.getMessage() != null ? e.getMessage() : "Microphone capture error";
                        mainHandler.post(() -> listener.onListenError(requestId, msg));
                    }
                } finally {
                    activeCaptureRecord = null;
                    if (record != null) {
                        try { record.stop(); } catch (Exception ignored) {}
                        try { record.release(); } catch (Exception ignored) {}
                    }
                }
            }, "miqu-pcm-capture");
            captureThread.start();
        }

        public void stopCapturing() {
            stopCaptureFlag.set(true);
            AudioRecord r = activeCaptureRecord;
            if (r != null) {
                try { r.stop(); } catch (Exception ignored) {}
            }
        }

        public void cancelCapturing() {
            cancelCaptureFlag.set(true);
            stopCaptureFlag.set(true);
            AudioRecord r = activeCaptureRecord;
            if (r != null) {
                try { r.stop(); } catch (Exception ignored) {}
            }
            IMiquVoiceService s = service;
            if (s != null) {
                try { s.cancelListening(); } catch (RemoteException ignored) {}
            }
        }

        public void stopListening() {
            stopCapturing();
            IMiquVoiceService s = service;
            if (s != null) {
                try {
                    s.stopListening();
                } catch (RemoteException ignored) {}
            }
        }

        public void cancelListening() {
            cancelCapturing();
        }

        public void close() {
            closed = true;
            cancelCaptureFlag.set(true);
            stopCaptureFlag.set(true);
            AudioRecord r = activeCaptureRecord;
            if (r != null) {
                try { r.stop(); } catch (Exception ignored) {}
            }
            IMiquVoiceService s = service;
            if (s != null) {
                try {
                    s.unregisterCallback(callback);
                } catch (RemoteException ignored) {}
                service = null;
            }
            if (bound) {
                try {
                    appContext.unbindService(conn);
                } catch (IllegalArgumentException ignored) {}
                bound = false;
            }
        }
    }

    public static final class OnnxConnection {
        public static final String KEY_DTYPE = "dtype";
        public static final String KEY_SHAPE = "shape";
        public static final String KEY_DATA = "data";

        public static final String DTYPE_FLOAT32 = "float32";
        public static final String DTYPE_INT64 = "int64";
        public static final String DTYPE_INT32 = "int32";
        public static final String DTYPE_BOOL = "bool";

        private final Context appContext;
        private volatile IMiquOnnxService service;
        private boolean bound = false;

        private final ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                service = IMiquOnnxService.Stub.asInterface(binder);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                service = null;
            }
        };

        public OnnxConnection(@NonNull Context context) {
            this.appContext = context.getApplicationContext();
        }

        public static Bundle int64Tensor(@NonNull long[] shape, @NonNull long[] data) {
            Bundle b = new Bundle();
            b.putString(KEY_DTYPE, DTYPE_INT64);
            b.putLongArray(KEY_SHAPE, shape);
            b.putLongArray(KEY_DATA, data);
            return b;
        }

        public static Bundle float32Tensor(@NonNull long[] shape, @NonNull float[] data) {
            Bundle b = new Bundle();
            b.putString(KEY_DTYPE, DTYPE_FLOAT32);
            b.putLongArray(KEY_SHAPE, shape);
            b.putFloatArray(KEY_DATA, data);
            return b;
        }

        public static Bundle int32Tensor(@NonNull long[] shape, @NonNull int[] data) {
            Bundle b = new Bundle();
            b.putString(KEY_DTYPE, DTYPE_INT32);
            b.putLongArray(KEY_SHAPE, shape);
            b.putIntArray(KEY_DATA, data);
            return b;
        }

        public static Bundle boolTensor(@NonNull long[] shape, @NonNull boolean[] data) {
            Bundle b = new Bundle();
            b.putString(KEY_DTYPE, DTYPE_BOOL);
            b.putLongArray(KEY_SHAPE, shape);
            b.putBooleanArray(KEY_DATA, data);
            return b;
        }

        public boolean bind() {
            if (!isInstalled(appContext)) return false;
            if (bound) return true;
            Intent intent = new Intent(ACTION_ONNX_SERVICE);
            intent.setPackage(SERVICES_PACKAGE);
            try {
                bound = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE);
                return bound;
            } catch (SecurityException se) {
                return false;
            }
        }

        private IMiquOnnxService awaitService(long timeoutMs) throws Exception {
            if (!isInstalled(appContext)) {
                throw new IllegalStateException(MSG_INSTALL_REQUIRED);
            }
            if (!bind() && service == null) {
                throw new IllegalStateException("Unable to bind to Miqu Services ONNX runtime");
            }
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (service == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(25);
            }
            IMiquOnnxService s = service;
            if (s == null) {
                throw new IllegalStateException("Unable to connect to Miqu Services ONNX runtime");
            }
            return s;
        }

        public boolean loadAssetModel(
                @NonNull String sessionId,
                @NonNull Context assetContext,
                @NonNull String assetPath,
                int intraOpThreads,
                long timeoutMs) throws Exception {
            IMiquOnnxService s = awaitService(timeoutMs);
            try (AssetFileDescriptor afd = assetContext.getAssets().openFd(assetPath)) {
                return s.loadModel(
                        sessionId,
                        afd.getParcelFileDescriptor(),
                        afd.getStartOffset(),
                        afd.getLength(),
                        intraOpThreads);
            }
        }

        public boolean isModelLoaded(@NonNull String sessionId, long timeoutMs) throws Exception {
            IMiquOnnxService s = awaitService(timeoutMs);
            return s.isModelLoaded(sessionId);
        }

        public void unloadModel(@NonNull String sessionId) {
            IMiquOnnxService s = service;
            if (s != null) {
                try {
                    s.unloadModel(sessionId);
                } catch (RemoteException ignored) {}
            }
        }

        @NonNull
        public Bundle run(
                @NonNull String sessionId,
                @NonNull Bundle inputs,
                @Nullable String outputName,
                long timeoutMs) throws Exception {
            IMiquOnnxService s = awaitService(timeoutMs);
            Bundle out = s.run(sessionId, inputs, outputName);
            if (out == null) {
                throw new IllegalStateException("Miqu Services ONNX runtime returned null output");
            }
            return out;
        }

        public void close() {
            service = null;
            if (bound) {
                try {
                    appContext.unbindService(conn);
                } catch (IllegalArgumentException ignored) {}
                bound = false;
            }
        }
    }

    public static final class OcrConnection {
        private final Context appContext;
        private volatile IMiquOcrService service;
        private boolean bound = false;

        private final ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                service = IMiquOcrService.Stub.asInterface(binder);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                service = null;
            }
        };

        public OcrConnection(@NonNull Context context) {
            this.appContext = context.getApplicationContext();
        }

        public boolean bind() {
            if (!isInstalled(appContext)) return false;
            if (bound) return true;
            Intent intent = new Intent(ACTION_OCR_SERVICE);
            intent.setPackage(SERVICES_PACKAGE);
            try {
                bound = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE);
                return bound;
            } catch (SecurityException se) {
                return false;
            }
        }

        private IMiquOcrService awaitService(long timeoutMs) throws Exception {
            if (!isInstalled(appContext)) {
                throw new IllegalStateException(MSG_INSTALL_REQUIRED);
            }
            if (!bind() && service == null) {
                throw new IllegalStateException("Unable to bind to Miqu Services OCR");
            }
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (service == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(25);
            }
            IMiquOcrService s = service;
            if (s == null) {
                throw new IllegalStateException("Unable to connect to Miqu Services OCR");
            }
            return s;
        }

        public boolean isReady(long timeoutMs) throws Exception {
            return awaitService(timeoutMs).isReady();
        }

        @NonNull
        public String getStatusSummary(long timeoutMs) throws Exception {
            String summary = awaitService(timeoutMs).getStatusSummary();
            return summary != null ? summary : "";
        }

        @NonNull
        public String recognizeUri(
                @NonNull String requestId,
                @NonNull Uri imageUri,
                @Nullable String lang,
                long timeoutMs) throws Exception {
            IMiquOcrService s = awaitService(timeoutMs);
            try (ParcelFileDescriptor pfd = appContext.getContentResolver().openFileDescriptor(imageUri, "r")) {
                if (pfd == null) {
                    throw new IllegalStateException("Could not open image for OCR");
                }
                String text = s.recognizeFd(requestId, pfd, lang != null ? lang : "eng");
                return text != null ? text : "";
            }
        }

        @NonNull
        public String recognizeFile(
                @NonNull String requestId,
                @NonNull File imageFile,
                @Nullable String lang,
                long timeoutMs) throws Exception {
            IMiquOcrService s = awaitService(timeoutMs);
            try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(imageFile, ParcelFileDescriptor.MODE_READ_ONLY)) {
                String text = s.recognizeFd(requestId, pfd, lang != null ? lang : "eng");
                return text != null ? text : "";
            }
        }

        public void cancel(@NonNull String requestId) {
            IMiquOcrService s = service;
            if (s != null) {
                try {
                    s.cancel(requestId);
                } catch (RemoteException ignored) {}
            }
        }

        public void close() {
            service = null;
            if (bound) {
                try {
                    appContext.unbindService(conn);
                } catch (IllegalArgumentException ignored) {}
                bound = false;
            }
        }
    }

    public interface AiStreamListener {
        default void onModelResolved(String source, String model, boolean isLocal) {}
        void onChunk(String delta);
        void onDone();
        void onError(String error);
    }

    public static final class AiConnection {
        private final Context appContext;
        private volatile IMiquAiService service;
        private volatile boolean bound = false;

        private final ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                service = IMiquAiService.Stub.asInterface(binder);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                service = null;
            }

            @Override
            public void onBindingDied(ComponentName name) {
                service = null;
                close();
            }

            @Override
            public void onNullBinding(ComponentName name) {
                service = null;
                close();
            }
        };

        public AiConnection(@NonNull Context context) {
            this.appContext = context.getApplicationContext();
        }

        public synchronized boolean bind() {
            if (!isInstalled(appContext)) return false;
            if (service != null) return true;
            if (bound) {
                try {
                    appContext.unbindService(conn);
                } catch (IllegalArgumentException ignored) {}
                bound = false;
            }
            Intent intent = new Intent(ACTION_AI_SERVICE);
            intent.setPackage(SERVICES_PACKAGE);
            try {
                bound = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE);
                return bound;
            } catch (SecurityException se) {
                return false;
            }
        }

        @NonNull
        public IMiquAiService awaitService(long timeoutMs) throws Exception {
            if (service == null && !bind()) {
                throw new IllegalStateException(MSG_INSTALL_REQUIRED);
            }
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (service == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(25);
            }
            IMiquAiService s = service;
            if (s == null) {
                throw new IllegalStateException("Unable to connect to Miqu Services AI");
            }
            return s;
        }

        @NonNull
        public String getStatusJson(long timeoutMs) throws Exception {
            String json = awaitService(timeoutMs).getStatusJson();
            return json != null ? json : "{}";
        }

        public void chatStream(
                @NonNull String requestId,
                @NonNull String messagesJson,
                @Nullable String systemPrompt,
                long timeoutMs,
                @NonNull AiStreamListener listener) {
            try {
                IMiquAiService s = awaitService(timeoutMs);
                s.chatStream(requestId, messagesJson, systemPrompt != null ? systemPrompt : "",
                        new IMiquAiCallback.Stub() {
                            @Override
                            public void onModelResolved(String id, String source, String model, boolean isLocal) {
                                listener.onModelResolved(source != null ? source : "", model != null ? model : "", isLocal);
                            }

                            @Override
                            public void onChunk(String id, String delta) {
                                if (delta != null && !delta.isEmpty()) {
                                    listener.onChunk(delta);
                                }
                            }

                            @Override
                            public void onDone(String id) {
                                listener.onDone();
                            }

                            @Override
                            public void onError(String id, String error) {
                                listener.onError(error != null ? error : "AI request failed");
                            }
                        });
            } catch (Exception e) {
                listener.onError(e.getMessage() != null ? e.getMessage() : "Unable to reach Miqu Services AI");
            }
        }

        public void cancel(@NonNull String requestId) {
            IMiquAiService s = service;
            if (s != null) {
                try {
                    s.cancel(requestId);
                } catch (RemoteException ignored) {}
            }
        }

        public void close() {
            service = null;
            if (bound) {
                try {
                    appContext.unbindService(conn);
                } catch (IllegalArgumentException ignored) {}
                bound = false;
            }
        }
    }

    private MiquServicesClient() {}
}
