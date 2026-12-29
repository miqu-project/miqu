package com.miqu.android.services.voice;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.services.R;
import com.miqu.android.services.aidl.IMiquVoiceCallback;
import com.miqu.android.services.aidl.IMiquVoiceService;

import org.json.JSONObject;

public class ModelManagerActivity extends AppCompatActivity {
    private static final int REQ_MIC = 101;
    private static final String TEST_STT_ID = "services_test_stt";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextView statusText;
    private TextView pathText;
    private TextView kokoroState;
    private TextView zipformerState;
    private TextView sttResultText;
    private LinearProgressIndicator kokoroProgress;
    private LinearProgressIndicator zipformerProgress;
    private MaterialButton kokoroBtn;
    private MaterialButton zipformerBtn;
    private MaterialButton testSttBtn;
    private MaterialButton grantMicBtn;

    private ModelDownloadManager downloader;
    private IMiquVoiceService voiceService;
    private boolean bound = false;
    private boolean kittenInstalled = false;
    private boolean kokoroLegacyPresent = false;
    private boolean moonshineInstalled = false;
    private boolean zipformerInstalled = false;
    private boolean busyDownload = false;
    private boolean testListening = false;

    private final IMiquVoiceCallback voiceCallback = new IMiquVoiceCallback.Stub() {
        @Override public void onSpeakStart(String requestId) {}
        @Override public void onSpeakDone(String requestId) {}
        @Override public void onSpeakError(String requestId, String message) {
            mainHandler.post(() -> Toast.makeText(ModelManagerActivity.this, message, Toast.LENGTH_LONG).show());
        }
        @Override public void onListenReady(String requestId) {
            if (!TEST_STT_ID.equals(requestId)) return;
            mainHandler.post(() -> {
                sttResultText.setVisibility(View.VISIBLE);
                sttResultText.setText("Listening... speak now");
            });
        }
        @Override public void onListenPartial(String requestId, String text) {
            if (!TEST_STT_ID.equals(requestId)) return;
            mainHandler.post(() -> {
                sttResultText.setVisibility(View.VISIBLE);
                sttResultText.setText("Hearing: " + text);
            });
        }
        @Override public void onListenFinal(String requestId, String text) {
            if (!TEST_STT_ID.equals(requestId)) return;
            mainHandler.post(() -> {
                testListening = false;
                testSttBtn.setText("Test Voice Recognition");
                sttResultText.setVisibility(View.VISIBLE);
                sttResultText.setText("Result: " + (text == null || text.isEmpty() ? "(empty)" : text));
            });
        }
        @Override public void onListenError(String requestId, String message) {
            if (!TEST_STT_ID.equals(requestId)) return;
            mainHandler.post(() -> {
                testListening = false;
                testSttBtn.setText("Test Voice Recognition");
                sttResultText.setVisibility(View.VISIBLE);
                sttResultText.setText("Error: " + message);
            });
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            voiceService = IMiquVoiceService.Stub.asInterface(service);
            bound = true;
            try {
                voiceService.registerCallback(voiceCallback);
            } catch (Exception ignored) {}
            refreshStatus();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            voiceService = null;
            bound = false;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_model_manager);

        downloader = new ModelDownloadManager(this);

        statusText = findViewById(R.id.text_models_status);
        pathText = findViewById(R.id.text_models_path);
        kokoroState = findViewById(R.id.text_kokoro_state);
        zipformerState = findViewById(R.id.text_zipformer_state);
        sttResultText = findViewById(R.id.text_stt_result);
        kokoroProgress = findViewById(R.id.progress_kokoro);
        zipformerProgress = findViewById(R.id.progress_zipformer);
        kokoroBtn = findViewById(R.id.btn_kokoro_action);
        zipformerBtn = findViewById(R.id.btn_zipformer_action);
        grantMicBtn = findViewById(R.id.btn_grant_mic);
        MaterialButton btnTestTts = findViewById(R.id.btn_test_tts);
        testSttBtn = findViewById(R.id.btn_test_stt);
        MaterialButton btnRefresh = findViewById(R.id.btn_refresh_models);

        kokoroBtn.setOnClickListener(v -> onKokoroClicked());
        zipformerBtn.setOnClickListener(v -> onZipformerClicked());

        grantMicBtn.setOnClickListener(v -> {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            } else {
                Toast.makeText(this, "Microphone permission already granted", Toast.LENGTH_SHORT).show();
            }
        });

        btnTestTts.setOnClickListener(v -> {
            if (voiceService == null) {
                Toast.makeText(this, "Voice service not connected", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                voiceService.speak("test_utt", "Miqu Services voice engine is working.", "", true);
            } catch (Exception e) {
                Toast.makeText(this, "TTS test failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        testSttBtn.setOnClickListener(v -> onTestSttClicked());
        btnRefresh.setOnClickListener(v -> refreshStatus());

        bindService(new Intent(this, MiquVoiceService.class), conn, Context.BIND_AUTO_CREATE);
    }

    private void onTestSttClicked() {
        if (voiceService == null) {
            Toast.makeText(this, "Voice service not connected", Toast.LENGTH_SHORT).show();
            return;
        }
        if (testListening) {
            testListening = false;
            testSttBtn.setText("Test Voice Recognition");
            try {
                voiceService.stopListening();
            } catch (Exception ignored) {}
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        testListening = true;
        testSttBtn.setText("Stop Listening");
        sttResultText.setVisibility(View.VISIBLE);
        sttResultText.setText("Starting recognizer...");
        try {
            voiceService.startListening(TEST_STT_ID, "");
        } catch (Exception e) {
            testListening = false;
            testSttBtn.setText("Test Voice Recognition");
            sttResultText.setText("Error: " + e.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC) {
            refreshStatus();
        }
    }

    private void onKokoroClicked() {
        if (busyDownload) return;
        if (kittenInstalled) {
            downloader.deleteDir(downloader.getKittenDir());
            Toast.makeText(this, "Removed KittenTTS micro model", Toast.LENGTH_SHORT).show();
            refreshStatus();
            return;
        }
        busyDownload = true;
        kokoroBtn.setEnabled(false);
        zipformerBtn.setEnabled(false);
        kokoroProgress.setVisibility(View.VISIBLE);
        kokoroProgress.setProgress(0);
        kokoroState.setText("Starting download...");

        downloader.downloadKitten(new ModelDownloadManager.Callback() {
            @Override
            public void onProgress(String stage, int percent) {
                kokoroState.setText(stage);
                kokoroProgress.setProgress(percent);
            }

            @Override
            public void onSuccess() {
                busyDownload = false;
                kokoroProgress.setVisibility(View.GONE);
                kokoroBtn.setEnabled(true);
                zipformerBtn.setEnabled(true);
                Toast.makeText(ModelManagerActivity.this, "KittenTTS micro installed!", Toast.LENGTH_SHORT).show();
                refreshStatus();
            }

            @Override
            public void onError(String message) {
                busyDownload = false;
                kokoroProgress.setVisibility(View.GONE);
                kokoroBtn.setEnabled(true);
                zipformerBtn.setEnabled(true);
                kokoroState.setText("Failed: " + message);
                Toast.makeText(ModelManagerActivity.this, "KittenTTS download failed: " + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void onZipformerClicked() {
        if (busyDownload) return;
        if (moonshineInstalled) {
            downloader.deleteDir(downloader.getMoonshineDir());
            Toast.makeText(this, "Removed Moonshine Base STT model", Toast.LENGTH_SHORT).show();
            refreshStatus();
            return;
        }
        busyDownload = true;
        kokoroBtn.setEnabled(false);
        zipformerBtn.setEnabled(false);
        zipformerProgress.setVisibility(View.VISIBLE);
        zipformerProgress.setProgress(0);
        zipformerState.setText("Starting download...");

        downloader.downloadMoonshine(new ModelDownloadManager.Callback() {
            @Override
            public void onProgress(String stage, int percent) {
                zipformerState.setText(stage);
                zipformerProgress.setProgress(percent);
            }

            @Override
            public void onSuccess() {
                busyDownload = false;
                zipformerProgress.setVisibility(View.GONE);
                kokoroBtn.setEnabled(true);
                zipformerBtn.setEnabled(true);
                Toast.makeText(ModelManagerActivity.this, "Moonshine Base STT installed!", Toast.LENGTH_SHORT).show();
                refreshStatus();
            }

            @Override
            public void onError(String message) {
                busyDownload = false;
                zipformerProgress.setVisibility(View.GONE);
                kokoroBtn.setEnabled(true);
                zipformerBtn.setEnabled(true);
                zipformerState.setText("Failed: " + message);
                Toast.makeText(ModelManagerActivity.this, "Moonshine download failed: " + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void refreshStatus() {
        pathText.setText("Models directory: " + downloader.getModelsRoot().getAbsolutePath()
                + "\nAndroid system TTS/STT is used automatically as fallback until packs are downloaded.");

        boolean micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        grantMicBtn.setText(micOk ? "Microphone Permission Granted" : "Grant Microphone Permission");

        if (voiceService == null) {
            statusText.setText("Connecting to MiquVoiceService...");
            return;
        }
        try {
            JSONObject o = new JSONObject(voiceService.getStatusJson());
            kittenInstalled = o.optBoolean("kitten_installed", false);
            kokoroLegacyPresent = o.optBoolean("kokoro_legacy_present", false);
            moonshineInstalled = o.optBoolean("moonshine_installed", false);
            zipformerInstalled = o.optBoolean("zipformer_installed", false);

            statusText.setText(
                    "Active TTS: " + o.optString("tts_backend", "unknown") + "\n"
                    + "Active STT: " + o.optString("stt_backend", "unknown") + "\n"
                    + "Embeddings: MiniLM ONNX Runtime (bundled)\n"
                    + "Mic Permission: " + (micOk ? "Granted" : "NOT GRANTED (required for STT)"));

            if (!busyDownload) {
                kokoroState.setText(kittenInstalled
                        ? "Installed · ~49 MB · Apache-2.0 · Active for TTS"
                        : (kokoroLegacyPresent
                            ? "Old Kokoro (342 MB) found — upgrade to KittenTTS micro (~49 MB, faster)"
                            : "Not installed · ~49 MB · Apache-2.0 (using Android fallback)"));
                kokoroBtn.setText(kittenInstalled ? "Delete KittenTTS micro" : "Download KittenTTS micro");

                zipformerState.setText(moonshineInstalled
                        ? "Installed · MIT · Active high-accuracy offline STT"
                        : (zipformerInstalled
                            ? "Old 20M Zipformer installed — upgrade to Moonshine Base (~106 MB)"
                            : "Not installed · ~106 MB · MIT (using Android fallback)"));
                zipformerBtn.setText(moonshineInstalled ? "Delete Moonshine Base STT" : "Download Moonshine Base STT");
            }
        } catch (Exception e) {
            statusText.setText("Error reading status: " + e.getMessage());
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (downloader != null) {
            downloader.shutdown();
        }
        if (voiceService != null) {
            try {
                voiceService.unregisterCallback(voiceCallback);
            } catch (Exception ignored) {}
        }
        if (bound) {
            unbindService(conn);
            bound = false;
        }
    }
}
